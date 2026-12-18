import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { Amount, CommercialLoad, commercialDate, commercialUrl, hasCommercialPermission, selectedPeriod, updateCommercial } from './commercial-shared'
import type { CommercialContext, CommercialProps, CostFocus } from './commercial-shared'
import { errorText, formatLocale, formattedNumber, label, numberOf, optionalText, textOf } from './transport-model'
import type { Locale } from './transport-model'
import type { MasterCharge } from './commercial-rates-model'
import { Block, Empty, Metrics, SelectField, TextArea, TextField } from './transport-ui'
import { WorkspaceRegister } from './commercial-register'
import './commercial-cost-breakdown.css'

type Trip = { id: string; reference: string; vehicleId?: string; vehicleCode?: string; trailerId?: string; serviceOn: string; status: string }
type Vehicle = { id: string; code: string; name: string; kind: string }
type Context = CommercialContext & { categories: string[]; trips: Trip[]; vehicles: Vehicle[]; expenseCodes: MasterCharge[] }
type Fact = {
  sourceId: string; sourceType: string; tripId?: string; tripReference?: string; vehicleCode?: string
  category: string; incurredOn: string; amount: number; kind: 'ACTUAL' | 'ESTIMATE'
  bucket: 'TRIP' | 'TRUCK' | 'UNASSIGNED'; method: string; reference?: string; notes?: string; reversible: boolean
}
type Mode = 'TRIP_ONLY' | 'TRUCK_ONLY' | 'SPLIT'
type Basis = 'NONE' | 'DISTANCE' | 'EQUAL'
type Rule = { category: string; mode: Mode; tripShare: number; unlinkedBasis: Basis }
type Editor = { kind: 'actual' | 'estimate' } | { kind: 'reverse'; fact: Fact }
type CostGroup = 'maintenance' | 'fuel' | 'insurance' | 'other'
type CostDrill = CostGroup | 'all'

const categories: Record<string, [string, string]> = {
  FUEL: ['Fuel', 'الوقود'], DRIVER: ['Driver wages and allowances', 'أجور وبدلات السائق'],
  MAINTENANCE: ['Maintenance & repairs', 'الصيانة والإصلاحات'], PARTS: ['Spare parts', 'قطع الغيار'],
  LABOUR: ['Workshop labour', 'عمالة الورشة'], TYRES: ['Tyres', 'الإطارات'], TOLLS: ['Road tolls', 'رسوم الطرق'],
  SUBCONTRACTOR: ['Subcontractor', 'المقاول من الباطن'], LOADING: ['Loading', 'التحميل'], UNLOADING: ['Unloading', 'التفريغ'],
  INSURANCE: ['Insurance', 'التأمين'], LEASE_DEPRECIATION: ['Lease / depreciation', 'الإيجار / الإهلاك'],
  OWNERSHIP: ['Other ownership costs', 'تكاليف ملكية أخرى'], OTHER: ['Other operating costs', 'تكاليف تشغيلية أخرى'],
}
const buckets: Record<Fact['bucket'], [string, string]> = {
  TRIP: ['Trip', 'الرحلة'], TRUCK: ['Truck only', 'الشاحنة فقط'], UNASSIGNED: ['Unassigned', 'غير مخصص'],
}
const sources: Record<string, [string, string]> = {
  FUEL_FILL: ['Fuel fill', 'تعبئة الوقود'], WORKSHOP_LABOUR: ['Workshop labour', 'عمالة الورشة'],
  WORKSHOP_EXPENSE: ['Workshop expense', 'مصروف الورشة'], PART_ISSUE: ['Parts issue', 'صرف قطع الغيار'],
  PART_RETURN: ['Parts return', 'إرجاع قطع الغيار'], TYRE_PURCHASE: ['Tyre purchase', 'شراء إطار'],
  TYRE_RETREAD: ['Retread receipt', 'استلام إطار مجدد'], MANUAL_ASSET_COST: ['Asset expense', 'مصروف أصل'],
  SETTLEMENT: ['Approved settlement', 'تسوية معتمدة'], TRIP_PLAN: ['Trip sheet estimate', 'تقدير ورقة الرحلة'],
  COMMERCIAL_ESTIMATE: ['Costing estimate', 'تقدير التكاليف'], MANUAL_COST: ['Manual cost', 'تكلفة يدوية'],
  MANUAL_REVERSAL: ['Cost reversal', 'عكس تكلفة'],
}
const modes: Record<Mode, [string, string]> = {
  TRIP_ONLY: ['Trip when matched', 'الرحلة عند المطابقة'], TRUCK_ONLY: ['Truck only', 'الشاحنة فقط'],
  SPLIT: ['Split trip and truck', 'توزيع بين الرحلة والشاحنة'],
}
const spread: Record<Basis, [string, string]> = {
  NONE: ['Keep with truck', 'إبقاء التكلفة على الشاحنة'], DISTANCE: ['Share by route kilometres', 'التوزيع حسب كيلومترات المسار'],
  EQUAL: ['Share equally', 'التوزيع بالتساوي'],
}
const translate = (value: string, locale: Locale, map: Record<string, [string, string]>) =>
  map[value]?.[locale === 'ar' ? 1 : 0] ?? value.replaceAll('_', ' ')

export const costCategoryLabel = (value: string, locale: Locale) => translate(value, locale, categories)
export const costSourceLabel = (value: string, locale: Locale) => translate(value, locale, sources)

function costGroup(category: string): CostGroup {
  if (category === 'FUEL') return 'fuel'
  if (category === 'INSURANCE') return 'insurance'
  return ['MAINTENANCE', 'PARTS', 'LABOUR'].includes(category) ? 'maintenance' : 'other'
}

function costGroupNames(locale: Locale): Record<CostDrill, string> {
  return {
    all: appText(locale, 'Net posted cost', 'صافي التكاليف المرحّلة', 'Coût net comptabilisé'),
    maintenance: appText(locale, 'Maintenance, parts and labour', 'الصيانة وقطع الغيار والعمالة', 'Entretien, pièces et main-d’œuvre'),
    fuel: appText(locale, 'Fuel', 'الوقود', 'Carburant'),
    insurance: appText(locale, 'Insurance', 'التأمين', 'Assurance'),
    other: appText(locale, 'Other posted costs', 'تكاليف أخرى مرحّلة', 'Autres coûts comptabilisés'),
  }
}

export function CommercialCostingWorkspace(props: CommercialProps & { focus?: CostFocus }) {
  const path = commercialUrl(props) + '/costing'
  const [context, setContext] = useState<Context>()
  const [failure, setFailure] = useState<unknown>()
  const [retry, setRetry] = useState(0)
  useEffect(() => {
    let active = true
    api<Context>(path + '/context')
      .then(result => { if (active) { setContext(result); setFailure(null) } })
      .catch(error => { if (active) setFailure(error) })
    return () => { active = false }
  }, [path, retry])
  if (!context) return <CommercialLoad locale={props.locale} error={failure} retry={() => setRetry(value => value + 1)} />
  return <CostingRegister {...props} context={context} path={path} />
}

function CostingRegister({ branchId, locale, permissions, focus, path, context }: CommercialProps & { focus?: CostFocus; path: string; context: Context }) {
  const [tab, setTab] = useState<'ledger' | 'rules'>('ledger')
  const [filter, setFilter] = useState<CostFocus>(focus ?? selectedPeriod(context.businessDate))
  const [category, setCategory] = useState('')
  const [bucket, setBucket] = useState('')
  const [facts, setFacts] = useState<Fact[]>([])
  const [editor, setEditor] = useState<Editor>()
  const [source, setSource] = useState<Fact>()
  const [drill, setDrill] = useState<CostDrill>()
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const [busy, setBusy] = useState(true)
  const [retry, setRetry] = useState(0)
  const l = (en: string, ar: string) => label(locale, en, ar)
  const query = new URLSearchParams(Object.entries(filter).filter(([, value]) => !!value)).toString()

  useEffect(() => {
    if (tab !== 'ledger') return
    let active = true
    setBusy(true)
    api<Fact[]>(path + '/ledger?' + query)
      .then(result => { if (active) { setFacts(result); setError('') } })
      .catch(reason => { if (active) { setFacts([]); setError(errorText(reason, locale)) } })
      .finally(() => { if (active) setBusy(false) })
    return () => { active = false }
  }, [path, query, tab, locale, retry])

  const posted = facts.filter(fact => fact.kind === 'ACTUAL')
  const sum = (rows: Fact[]) => rows.reduce((total, row) => total + row.amount, 0)
  const amount = (value: number) => <Amount value={value} locale={locale} currency={context.currency} />
  const rows = facts.filter(fact => (!category || fact.category === category) && (!bucket || fact.bucket === bucket))
  const estimated = sum(facts.filter(fact => fact.kind === 'ESTIMATE'))
  const tripCost = sum(posted.filter(fact => fact.bucket === 'TRIP'))
  function done(text: string) {
    setEditor(undefined)
    setSource(undefined)
    setMessage(text)
    setRetry(value => value + 1)
  }

  return <div className="tr-workspace commercial">
    <div className="commercial-tabs" role="group" aria-label={l('Costing views', 'طرق عرض التكاليف')}>
      <button type="button" className={tab === 'ledger' ? 'primary' : 'secondary'} aria-pressed={tab === 'ledger'}
        onClick={() => setTab('ledger')}>{l('Cost ledger', 'سجل التكاليف')}</button>
      <button type="button" className={tab === 'rules' ? 'primary' : 'secondary'} aria-pressed={tab === 'rules'}
        onClick={() => { setEditor(undefined); setTab('rules') }}>{l('Cost allocation setup', 'إعداد توزيع التكاليف')}</button>
    </div>
    {tab === 'rules' ? <CostRules path={path} branchId={branchId} locale={locale}
      editable={hasCommercialPermission(permissions, 'configure')} canViewHistory={permissions.includes('audit.history')} /> : <>
      {!busy && !error && <Metrics entries={[
        { label: l('Estimated trip cost', 'تكلفة الرحلات المقدرة'), value: amount(estimated) },
        { label: l('Actual trip cost', 'تكلفة الرحلات الفعلية'), value: amount(tripCost) },
        { label: l('Actual less estimate', 'الفعلي ناقص التقديري'), value: amount(tripCost - estimated) },
        { label: l('Truck-only costs', 'تكاليف الشاحنات فقط'), value: amount(sum(posted.filter(fact => fact.bucket === 'TRUCK'))) },
        { label: l('Unassigned costs', 'التكاليف غير المخصصة'), value: amount(sum(posted.filter(fact => fact.bucket === 'UNASSIGNED'))) },
      ]} />}
      <Block title={l('Job and vehicle cost ledger', 'سجل تكاليف المهام والمركبات')}
        text={l('Fuel, workshop, tyres and approved settlements post here from their source modules. Enter other verified costs against the relevant trip or vehicle.', 'تظهر تكاليف الوقود والورشة والإطارات والتسويات المعتمدة من وحداتها الأصلية. سجل التكاليف الأخرى المؤكدة مقابل الرحلة أو المركبة.')}
        actions={<>
          {hasCommercialPermission(permissions, 'update') && <button className="secondary" type="button" onClick={() => { setMessage(''); setEditor({ kind: 'estimate' }) }}>{l('Set cost estimate', 'ضبط تقدير التكلفة')}</button>}
          {hasCommercialPermission(permissions, 'create') && <button className="primary" type="button" onClick={() => { setMessage(''); setEditor({ kind: 'actual' }) }}>{l('Record actual expense', 'تسجيل مصروف فعلي')}</button>}
        </>}>
        <form className="tr-filters commercial-filters" onSubmit={event => {
          event.preventDefault()
          const data = new FormData(event.currentTarget)
          setBusy(true)
          setFilter({ from: textOf(data, 'from'), to: textOf(data, 'to'), tripId: textOf(data, 'tripId'), vehicleId: textOf(data, 'vehicleId') })
          setSource(undefined)
          setDrill(undefined)
          setRetry(value => value + 1)
        }}>
          <TextField title={l('From date', 'من تاريخ')} name="from" type="date" defaultValue={filter.from} />
          <TextField title={l('To date', 'إلى تاريخ')} name="to" type="date" defaultValue={filter.to} />
          <SelectField searchable={locale} title={l('Trip', 'الرحلة')} name="tripId" defaultValue={filter.tripId ?? ''}><option value="">{l('All trips', 'كل الرحلات')}</option>{trips(context)}</SelectField>
          <SelectField searchable={locale} title={l('Vehicle', 'المركبة')} name="vehicleId" defaultValue={filter.vehicleId ?? ''}><option value="">{l('All vehicles', 'كل المركبات')}</option>{vehicles(context.vehicles)}</SelectField>
          <button type="submit" className="primary" disabled={busy}>{l('Apply', 'تطبيق')}</button>
        </form>
      </Block>
      {message && <p role="status" className="tr-success">{message}</p>}
      {error && <p role="alert" className="tr-error">{error}</p>}
      {editor && <CostEntry key={editor.kind} context={context} editor={editor} focus={filter} path={path} locale={locale}
        onCancel={() => setEditor(undefined)} onSaved={done} />}
      {!busy && !error && <>
        <CostBreakdown posted={posted} currency={context.currency} locale={locale} onDrill={setDrill} />
        <WorkspaceRegister title={l('Allocated source transactions', 'المعاملات الأصلية الموزعة')} actions={<>
          <SelectField title={l('Category', 'الفئة')} value={category} onChange={event => setCategory(event.target.value)}>
            <option value="">{l('All cost categories', 'كل فئات التكلفة')}</option>{costCategories(context, locale)}
          </SelectField>
          <SelectField title={l('Allocation', 'التوزيع')} value={bucket} onChange={event => setBucket(event.target.value)}>
            <option value="">{l('All allocations', 'كل التوزيعات')}</option>
            {Object.keys(buckets).map(key => <option value={key} key={key}>{translate(key, locale, buckets)}</option>)}
          </SelectField>
        </>}>
          {rows.length ? <CostPostingTable rows={rows} locale={locale} currency={context.currency}
            gridId="cost-postings" onOpen={setSource} /> : <Empty locale={locale} />}
        </WorkspaceRegister>
        {drill && <CostBreakdownDetail group={drill} filter={filter} context={context} locale={locale}
          rows={drill === 'all' ? posted : posted.filter(fact => costGroup(fact.category) === drill)}
          onOpen={setSource} onClose={() => setDrill(undefined)} />}
        {source && <EntryDrawer title={[l('Cost source', 'مصدر التكلفة'), source.reference].filter(Boolean).join(' · ')}
          onClose={() => setSource(undefined)}>
          <div className="tr-actions">
          {['MANUAL_COST','MANUAL_REVERSAL','SETTLEMENT'].includes(source.sourceType) &&
            <RecordHistoryButton base={path} kind={source.sourceType === 'SETTLEMENT' ? 'SETTLEMENT' : 'COST'} id={source.sourceId}
              title={source.reference ?? l('Cost source', 'مصدر التكلفة')} locale={locale} enabled={permissions.includes('audit.history')} />}
          {!drill && source.reversible && hasCommercialPermission(permissions, 'reverse') && <button className="secondary" type="button"
            onClick={() => { setEditor({ kind: 'reverse', fact: source }); setSource(undefined) }}>{l('Reverse expense', 'عكس المصروف')}</button>}
          </div>
          <p>{translate(source.sourceType, locale, sources)} · {translate(source.category, locale, categories)} · {amount(source.amount)}</p>
          {source.notes && <p className="tr-note">{source.notes}</p>}
        </EntryDrawer>}
      </>}
      {busy && <Empty locale={locale}>{l('Loading posted costs…', 'جارٍ تحميل التكاليف المسجلة…')}</Empty>}
    </>}
  </div>
}

function CostPostingTable({ rows, locale, currency, gridId, onOpen }: {
  rows: Fact[]; locale: Locale; currency: string; gridId: string; onOpen: (row: Fact) => void
}) {
  const t = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  return <div className="table-scroll"><GridTable gridId={gridId}><thead><tr>
    <th>{t('Date / reference', 'التاريخ / المرجع', 'Date / référence')}</th>
    <th>{t('Source / category', 'المصدر / الفئة', 'Source / catégorie')}</th>
    <th>{t('Trip / vehicle', 'الرحلة / المركبة', 'Trajet / véhicule')}</th>
    <th>{t('Allocation', 'التوزيع', 'Imputation')}</th><th>{t('Amount', 'المبلغ', 'Montant')}</th>
  </tr></thead><tbody>{rows.map((fact, index) => <tr key={fact.sourceId + index}>
    <td data-grid-value={fact.incurredOn}><button className="text-button" type="button" aria-haspopup="dialog"
      aria-label={fact.reference ?? t('Open cost source', 'فتح مصدر التكلفة', 'Ouvrir la source du coût')}
      onClick={() => onOpen(fact)}>{fact.reference ?? '—'}</button>
      <small className="commercial-cell-secondary">{commercialDate(fact.incurredOn, locale)}</small></td>
    <td>{costSourceLabel(fact.sourceType, locale)}<small className="commercial-cell-secondary">{costCategoryLabel(fact.category, locale)}</small></td>
    <td>{fact.tripReference ?? '—'}<small className="commercial-cell-secondary">{fact.vehicleCode}</small></td>
    <td>{fact.kind === 'ESTIMATE' ? t('Estimate', 'تقدير', 'Estimation') : translate(fact.bucket, locale, buckets)}</td>
    <td data-grid-value={fact.amount}><Amount value={fact.amount} currency={currency} locale={locale} /></td>
  </tr>)}</tbody></GridTable></div>
}

function CostBreakdownDetail({ group, filter, context, rows, locale, onOpen, onClose }: {
  group: CostDrill; filter: CostFocus; context: Context; rows: Fact[]; locale: Locale
  onOpen: (row: Fact) => void; onClose: () => void
}) {
  const t = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const end = filter.to || context.businessDate
  const start = filter.from || selectedPeriod(end).from
  const lifetime = Boolean(filter.tripId && !filter.from && !filter.to)
  const trip = context.trips.find(item => item.id === filter.tripId)
  const vehicle = context.vehicles.find(item => item.id === filter.vehicleId)
  const total = rows.reduce((sum, row) => sum + Math.round(row.amount * 100), 0) / 100
  return <EntryDrawer wide className="cost-breakdown-drill" title={t('Posted costs', 'التكاليف المرحّلة', 'Coûts comptabilisés')}
    description={costGroupNames(locale)[group]} closeLabel={t('Close posted costs', 'إغلاق التكاليف المرحّلة', 'Fermer les coûts comptabilisés')} onClose={onClose}>
    <div className="cost-breakdown-drill-context">
      <dl>
        <div><dt>{t('Period', 'الفترة', 'Période')}</dt>
          <dd className="cost-breakdown-period" data-from={lifetime ? undefined : start} data-to={lifetime ? undefined : end}>{lifetime
            ? t('All dates for this trip', 'جميع تواريخ هذه الرحلة', 'Toutes les dates de ce trajet')
            : <><time dateTime={start}>{commercialDate(start, locale)}</time> – <time dateTime={end}>{commercialDate(end, locale)}</time></>}</dd></div>
        {trip && <div><dt>{t('Trip', 'الرحلة', 'Trajet')}</dt><dd><bdi>{trip.reference}</bdi></dd></div>}
        {vehicle && <div><dt>{t('Vehicle', 'المركبة', 'Véhicule')}</dt><dd><bdi>{vehicle.code}</bdi></dd></div>}
        <div><dt>{t('Entries', 'القيود', 'Écritures')}</dt><dd>{formattedNumber(rows.length, locale)}</dd></div>
        <div><dt>{t('Net posted cost', 'صافي التكاليف المرحّلة', 'Coût net comptabilisé')}</dt>
          <dd><Amount value={total} currency={context.currency} locale={locale} /></dd></div>
      </dl>
    </div>
    {rows.length ? <CostPostingTable rows={rows} locale={locale} currency={context.currency} gridId="cost-breakdown-drill" onOpen={onOpen} />
      : <Empty locale={locale}>{t('No postings for this category and period.', 'لا توجد قيود مرحّلة لهذه الفئة والفترة.',
        'Aucune écriture pour cette catégorie et cette période.')}</Empty>}
  </EntryDrawer>
}

function CostBreakdown({ posted, currency, locale, onDrill }: {
  posted: Fact[]; currency: string; locale: Locale; onDrill: (group: CostDrill) => void
}) {
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const names = costGroupNames(locale)
  const groups = {
    maintenance: { cents: 0, entries: 0 },
    fuel: { cents: 0, entries: 0 },
    insurance: { cents: 0, entries: 0 },
    other: { cents: 0, entries: 0 },
  }
  for (const fact of posted) {
    // The ledger splits each source into non-overlapping allocated amounts.
    const group = groups[costGroup(fact.category)]
    group.cents += Math.round(fact.amount * 100)
    group.entries += 1
  }
  const items = Object.entries(groups) as [CostGroup, { cents: number; entries: number }][]
  const total = items.reduce((sum, [, group]) => sum + group.cents, 0)
  const magnitude = items.reduce((sum, [, group]) => sum + Math.abs(group.cents), 0)
  const percent = new Intl.NumberFormat(formatLocale(locale), { style: 'percent', maximumFractionDigits: 1 })
  return <Block className="commercial-cost-breakdown" title={l('Cost breakdown', 'تفصيل التكاليف', 'Ventilation des coûts')}
    text={l('Select an amount to see the posted costs behind it, including reversals.',
      'اختر مبلغًا لعرض قيود التكلفة التي تكوّنه، بما فيها القيود العكسية.',
      'Sélectionnez un montant pour consulter ses écritures, contrepassations comprises.')}
    actions={posted.length > 0 && <button type="button" className="cost-breakdown-total cost-breakdown-link" data-cost-drill="all"
      aria-haspopup="dialog" onClick={() => onDrill('all')}>
      <span>{names.all}</span>
      <strong><Amount value={total / 100} currency={currency} locale={locale} /> <span aria-hidden="true">↗</span></strong>
    </button>}>
    {posted.length ? <>
      <ul className="cost-breakdown-categories">
        {items.map(([key, group]) => {
          const share = magnitude > 0 ? Math.abs(group.cents) / magnitude : 0
          return <li key={key} data-cost-group={key} data-credit={group.cents < 0}>
            <button type="button" className="cost-breakdown-category cost-breakdown-link" data-cost-drill={key}
              aria-haspopup="dialog" onClick={() => onDrill(key)}>
              <span className="cost-breakdown-category-caption">
                <span>{names[key]}</span>
                {group.entries > 0
                  ? <span className="cost-breakdown-amount"><strong><Amount value={group.cents / 100} currency={currency} locale={locale} /></strong>
                    <small>{magnitude > 0 ? percent.format(share) : '—'}</small> <span aria-hidden="true">↗</span></span>
                  : <small>{l('No postings', 'لا توجد قيود مرحّلة', 'Aucune écriture')}</small>}
              </span>
              <span className="cost-breakdown-track" aria-hidden="true"><span style={{ inlineSize: `${share * 100}%` }} /></span>
            </button>
          </li>
        })}
      </ul>
      {items.some(([, group]) => group.cents < 0) && <p className="tr-note">
        {l('For periods with credits, the percentage compares the size of each category balance.',
          'في الفترات التي تتضمن قيوداً دائنة، تقارن النسبة حجم رصيد كل فئة.',
          'Pour les périodes avec crédits, le pourcentage compare la taille du solde de chaque catégorie.')}
      </p>}
    </> : <Empty locale={locale}>{l('No posted actual costs match this selection.', 'لا توجد تكاليف فعلية مرحّلة تطابق هذا الاختيار.',
      'Aucun coût réel comptabilisé ne correspond à cette sélection.')}</Empty>}
  </Block>
}

function trips(context: Context) {
  return context.trips.map(row => <option key={row.id} value={row.id}>{[row.reference, row.vehicleCode, row.serviceOn].filter(Boolean).join(' · ')}</option>)
}

function vehicles(options: Vehicle[]) {
  return options.map(row => <option key={row.id} value={row.id}>{row.code} · {row.name}</option>)
}

function costCategories(context: Context, locale: Locale) {
  return context.categories.map(key => <option value={key} key={key}>{costCategoryLabel(key, locale)}</option>)
}

function CostEntry({ path, context, focus, editor, locale, onCancel, onSaved }: {
  path: string; context: Context; focus: CostFocus; editor: Editor; locale: Locale; onCancel: () => void; onSaved: (message: string) => void
}) {
  const [tripId, setTripId] = useState(focus.tripId ?? '')
  const [vehicleId, setVehicleId] = useState(focus.vehicleId ?? '')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const l = (en: string, ar: string) => label(locale, en, ar)
  const trip = context.trips.find(row => row.id === tripId)
  const vehicleOptions = trip ? context.vehicles.filter(vehicle => vehicle.id === trip.vehicleId || vehicle.id === trip.trailerId) : context.vehicles
  const title = editor.kind === 'reverse' ? l('Reverse posted cost', 'عكس التكلفة المسجلة')
    : editor.kind === 'actual' ? l('Record actual expense', 'تسجيل مصروف فعلي') : l('Set cost estimate', 'ضبط تقدير التكلفة')

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    setError('')
    setBusy(true)
    try {
      if (editor.kind === 'reverse') {
        await updateCommercial(path + '/actuals/' + editor.fact.sourceId + '/reverse', 'POST', { reason: textOf(data, 'reason') })
      } else {
        const cost = { tripId: tripId || null, category: textOf(data, 'category'), amount: numberOf(data, 'amount'), notes: optionalText(data, 'notes') }
        if (editor.kind === 'actual') {
          await updateCommercial(path + '/actuals', 'POST', { ...cost, category: null, expenseCode: textOf(data,'expenseCode'), vehicleId: vehicleId || null,
            incurredOn: textOf(data, 'incurredOn'), reference: textOf(data, 'reference') })
        } else await updateCommercial(path + '/estimates', 'PUT', cost)
      }
      onSaved(l('Cost record saved.', 'تم حفظ سجل التكلفة.'))
    } catch (reason) {
      setError(errorText(reason, locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={title} onClose={onCancel} busy={busy}><form className="tr-form" onSubmit={save}>
    {error && <p className="tr-error tr-wide" role="alert">{error}</p>}
    {editor.kind === 'reverse' ? <>
      <p className="tr-note tr-wide">{editor.fact.reference} · {l('A dated credit will offset the original expense and preserve its history.', 'سيعكس قيد دائن مؤرخ المصروف الأصلي مع حفظ سجله.')}</p>
      <TextArea title={l('Reversal reason', 'سبب العكس')} name="reason" required maxLength={1000} />
    </> : <>
      <SelectField searchable={locale} title={l('Trip', 'الرحلة')} value={tripId} required={editor.kind === 'estimate' || !vehicleId} onChange={event => {
        setTripId(event.target.value)
        setVehicleId('')
      }}><option value="">{l('Select trip', 'اختر رحلة')}</option>{trips(context)}</SelectField>
      {editor.kind === 'actual'
        ? <SelectField searchable={locale} title={l('Expense code','رمز المصروف')} name="expenseCode" required>
            <option value="">{l('Select expense code','اختر رمز المصروف')}</option>
            {context.expenseCodes.map(item => <option key={item.code} value={item.code}>{item.code} · {locale==='ar' ? item.nameAr || item.name : item.name}</option>)}
          </SelectField>
        : <SelectField title={l('Cost category', 'فئة التكلفة')} name="category" required><option value="">{l('Select category', 'اختر الفئة')}</option>{costCategories(context, locale)}</SelectField>}
      {editor.kind === 'actual' && <TextField title={l('Receipt / supplier reference', 'مرجع الإيصال / المورد')} name="reference" maxLength={120} required />}
      <TextField title={l('Amount', 'المبلغ') + ' · ' + context.currency} name="amount" type="number" min={editor.kind === 'actual' ? '0.01' : '0'} step="0.01" required />
      {editor.kind === 'actual' && <>
        <SelectField searchable={locale} title={l('Vehicle', 'المركبة')} value={vehicleId} required={!tripId} onChange={event => setVehicleId(event.target.value)}>
          <option value="">{trip?.vehicleCode ?? l('Select vehicle', 'اختر مركبة')}</option>{vehicles(vehicleOptions)}
        </SelectField>
        <TextField title={l('Incurred date', 'تاريخ التكلفة')} name="incurredOn" type="date" defaultValue={context.businessDate} max={context.businessDate} required />
      </>}
      <TextArea title={l('Notes', 'ملاحظات')} name="notes" maxLength={1000} />
    </>}
    <div className="entry-actions">
      <button type="button" className="secondary" disabled={busy} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
      <button type="submit" className="primary" disabled={busy}>{l('Save', 'حفظ')}</button>
    </div>
  </form></EntryDrawer>
}

export function CostAllocationRules(props: CommercialProps & {
  currency: string; afterRules?: ReactNode; onViewProfitability?: () => void
}) {
  return <CostRules path={commercialUrl(props)+'/costing'} branchId={props.branchId} locale={props.locale}
    canViewHistory={props.permissions.includes('audit.history')}
    editable={hasCommercialPermission(props.permissions,'configure')} currency={props.currency}
    afterRules={props.afterRules} onViewProfitability={props.onViewProfitability}/>
}

function CostRules({ path, branchId, locale, editable, canViewHistory, currency, afterRules, onViewProfitability }: {
  path: string; branchId: string; locale: Locale; editable: boolean; canViewHistory: boolean
  currency?: string; afterRules?: ReactNode; onViewProfitability?: () => void
}) {
  const [rules, setRules] = useState<Rule[]>()
  const [error, setError] = useState<unknown>()
  const [notice, setNotice] = useState('')
  const [busy, setBusy] = useState(false)
  const [revision, setRevision] = useState(0)
  const l = (en: string, ar: string) => label(locale, en, ar)
  useEffect(() => {
    let active = true
    api<{ rules: Rule[] }>(path + '/rules')
      .then(result => { if (active) { setRules(result.rules); setError(null) } })
      .catch(reason => { if (active) setError(reason) })
    return () => { active = false }
  }, [path, revision])

  if (!rules) return <><CommercialLoad locale={locale} error={error} retry={() => setRevision(value => value + 1)} />{afterRules}</>

  function update(category: string, patch: Partial<Rule>) {
    setNotice('')
    setRules(current => current?.map(row => row.category === category ? { ...row, ...patch } : row))
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!rules) return
    setBusy(true)
    setError(null)
    try {
      const result = await updateCommercial<{ rules: Rule[] }>(path + '/rules', 'PUT', { rules })
      setRules(result.rules)
      setNotice(l('Allocation rules saved. The ledger and profitability now use them.', 'تم حفظ قواعد التوزيع. يستخدمها السجل وتقارير الربحية الآن.'))
    } catch (reason) {
      setError(reason)
    } finally {
      setBusy(false)
    }
  }

  return <><Block className="allocation-rules" title={currency
    ? l('5 · Cost allocation rules for P&L', '٥ · قواعد توزيع تكاليف الأرباح والخسائر')
    : l('Cost allocation rules for P&L', 'قواعد توزيع تكاليف الأرباح والخسائر')}
    actions={<>
      {currency && <span className="settings-share-total">{l('Trip share + truck share = 100%', 'حصة الرحلة + حصة الشاحنة = ١٠٠٪')}</span>}
      <RecordHistoryButton base={path} kind="COST_POLICY" id={branchId} locale={locale}
        label={l('Allocation history', 'سجل توزيع التكاليف')} enabled={canViewHistory}/>
    </>}
    text={l('A linked trip takes its configured share. For unlinked costs, eligible trips on that asset in the cost month can share by kilometres or equally. Unallocated amounts stay with the truck. Saving recalculates open profitability periods.', 'تأخذ الرحلة المرتبطة حصتها المحددة. للتكاليف غير المرتبطة، توزع الحصة على رحلات الأصل المؤهلة في شهر التكلفة وفق المسافة أو بالتساوي. يبقى المبلغ غير الموزع على الشاحنة. يعيد الحفظ احتساب فترات الربحية المفتوحة.')}>
    <form className="prototype-form" onSubmit={save}>
      {notice && <p role="status" className="tr-success">{notice}</p>}
      {error != null && <p role="alert" className="tr-error">{errorText(error, locale)}</p>}
      <div className="table-scroll"><GridTable gridId="cost-allocation-policies"><thead><tr>
        <th>{l('Cost category', 'فئة التكلفة')}</th><th>{l('Allocation policy', 'سياسة التوزيع')}</th><th>{l('Trip share %', 'حصة الرحلة %')}</th>
        <th>{l('Truck share %', 'حصة الشاحنة %')}</th>
        <th>{l('When no trip is linked', 'عند عدم ربط رحلة')}</th>
      </tr></thead><tbody>{rules.map(row => <tr key={row.category}>
        <th scope="row">{translate(row.category, locale, categories)}</th>
        <td><select className="field" value={row.mode} aria-label={l('Policy', 'السياسة') + ' · ' + translate(row.category, locale, categories)}
          disabled={!editable || busy} onChange={event => {
            const mode = event.target.value as Mode
            update(row.category, { mode, tripShare: mode === 'TRIP_ONLY' ? 100 : mode === 'TRUCK_ONLY' ? 0 : 50,
              unlinkedBasis: mode === 'TRUCK_ONLY' ? 'NONE' : row.unlinkedBasis })
          }}>
          {(Object.keys(modes) as Mode[]).map(key => <option value={key} key={key}>{translate(key, locale, modes)}</option>)}
        </select></td>
        <td><input className="field" type="number" min={0.01} max={99.99} step={0.01} required value={row.tripShare}
          aria-label={l('Trip share %', 'حصة الرحلة %') + ' · ' + translate(row.category, locale, categories)}
          disabled={!editable || busy || row.mode !== 'SPLIT'} onChange={event => update(row.category, { tripShare: Number(event.target.value) })} /></td>
        <td><output>{formattedNumber(100-row.tripShare,locale)}%</output></td>
        <td><select className="field" value={row.unlinkedBasis} aria-label={l('Unlinked cost rule', 'قاعدة التكلفة غير المرتبطة') + ' · ' + translate(row.category, locale, categories)}
          disabled={!editable || busy || row.mode === 'TRUCK_ONLY'} onChange={event => update(row.category, { unlinkedBasis: event.target.value as Basis })}>
          {(Object.keys(spread) as Basis[]).map(key => <option value={key} key={key}>{translate(key, locale, spread)}</option>)}
        </select></td>
      </tr>)}</tbody></GridTable></div>
      {editable && <div className="entry-actions"><button type="submit" className="primary" disabled={busy}>{l('Save allocation rules', 'حفظ قواعد التوزيع')}</button></div>}
    </form>
  </Block>
  {afterRules}
  {currency && rules.length>0 && <AllocationPreview rules={rules} currency={currency} locale={locale} onViewProfitability={onViewProfitability}/>}
  </>
}

function AllocationPreview({ rules,currency,locale,onViewProfitability }: {
  rules: Rule[]; currency: string; locale: Locale; onViewProfitability?: () => void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [category,setCategory]=useState(rules[0].category)
  const [entered,setEntered]=useState('100')
  const rule=rules.find(row=>row.category===category) ?? rules[0]
  const amount=entered.trim() ? Number(entered) : NaN
  const valid=Number.isFinite(amount) && Math.abs(amount)<=1_000_000_000 && rule.tripShare>=0 && rule.tripShare<=100
  const cents=Math.round(Math.abs(amount)*100)*Math.sign(amount)
  const trip=Math.sign(cents)*Math.round(Math.abs(cents)*rule.tripShare/100)
  const render=(value:number)=>valid ? <Amount value={value/100} currency={currency} locale={locale} /> : '—'
  return <Block title={l('P&L allocation preview','معاينة توزيع التكاليف')} className="settings-allocation-preview"
    actions={onViewProfitability && <button type="button" className="secondary" onClick={onViewProfitability}>
      {l('Open profitability','فتح الربحية')}
    </button>}
    text={l('Try an amount against a linked trip. The preview uses the current shares before you save.',
      'جرّب مبلغاً مرتبطاً برحلة. تستخدم المعاينة الحصص الحالية قبل الحفظ.')}>
    <div className="tr-filters prototype-form">
      <SelectField title={l('Cost category','فئة التكلفة')} value={rule.category} onChange={event=>setCategory(event.target.value)}>
        {rules.map(row=><option key={row.category} value={row.category}>{translate(row.category,locale,categories)}</option>)}
      </SelectField>
      <TextField type="number" title={l('Test amount','مبلغ الاختبار')+' · '+currency}
        max={1_000_000_000} min={-1_000_000_000} step={0.01} value={entered} onChange={event=>setEntered(event.target.value)} />
    </div>
    <Metrics entries={[
      {label:l('Trip share','حصة الرحلة'),value:render(trip)},
      {label:l('Truck share','حصة الشاحنة'),value:render(cents-trip)},
      {label:l('Total allocated','إجمالي المبلغ الموزع'),value:render(cents)},
      {label:l('Allocation status','حالة توزيع التكلفة'),value:valid
        ? <span className="commercial-positive">{l('Balanced','متوازن')}</span> : '—'},
    ]} />
  </Block>
}
