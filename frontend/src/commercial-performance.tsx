import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import { RecordHistoryButton } from './record-history'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { Amount, CommercialLoad, commercialDate, commercialUrl, hasCommercialPermission, selectedPeriod, updateCommercial } from './commercial-shared'
import type { CommercialContext, CommercialProps, CostFocus } from './commercial-shared'
import { displayTime, choiceLabel, errorText, formattedNumber, label, textOf } from './transport-model'
import type { Choice, Locale } from './transport-model'
import { Block, Empty, Metrics, SelectField, TextArea, TextField, choices } from './transport-ui'
import { WorkspaceRegister } from './commercial-register'
import { ShipmentProfitabilityRegister, type ShipmentProfitabilityReport } from './commercial-shipment-profitability'
import { useTransportRead } from './transport-server-register'
import './commercial.css'

const dimensions = [
  { value: 'TRIP', en: 'Trip / job', ar: 'الرحلة / المهمة' },
  { value: 'TRUCK', en: 'Truck / asset', ar: 'الشاحنة / الأصل' },
  { value: 'CUSTOMER', en: 'Customer', ar: 'العميل' },
  { value: 'ROUTE', en: 'Route', ar: 'المسار' },
  { value: 'CONTRACT', en: 'Contract', ar: 'العقد' },
  { value: 'SHIPMENT', en: 'Shipment', ar: 'الشحنة' },
] satisfies Choice[]

const issueTypes = [
  { value: 'DELIVERED_UNBILLED', en: 'Delivered and unbilled', ar: 'تم التسليم ولم تتم الفوترة' },
  { value: 'MISSING_POD', en: 'Missing proof of delivery', ar: 'إثبات التسليم مفقود' },
  { value: 'PENDING_INVOICE', en: 'Invoice awaiting issue', ar: 'فاتورة بانتظار الإصدار' },
  { value: 'UNDERBILLED', en: 'Billed below expected', ar: 'المبلغ المفوتر أقل من المتوقع' },
  { value: 'COST_OVERRUN', en: 'Cost overrun', ar: 'تجاوز التكلفة' },
  { value: 'MISSING_ESTIMATE', en: 'Actual cost without estimate', ar: 'تكلفة فعلية دون تقدير' },
] satisfies Choice[]

type Period = { from: string; to: string }
type ReportFilter = Period & { dimension: string }
type CostNumbers = { expectedRevenue: number; revenue: number; estimatedCost: number; actualCost: number }
type Row = CostNumbers & { key: string; label: string; jobs: number; costVariance: number; profit: number; marginPercent: number | null }
type Detail = CostNumbers & {
  tripId?: string; jobReference: string; orderId?: string; orderReference?: string; invoiceId?: string; customer?: string
  route?: string; contract?: string; serviceOn: string
}
type SignedPeriod = Period & { id: string; signedBy: string; signedAt: string; note?: string }
type RuleSnapshot = { category: string; mode: string; tripShare: number; unlinkedBasis: string; updatedAt?: string }
type Profitability = Period & { currency: string; dimension: string; total: Row; rows: Row[]; details: Detail[]; detailsTruncated: boolean; signedPeriods: SignedPeriod[] }
type Issue = {
  issue: string; orderId?: string; tripId?: string; reference: string; customer?: string; serviceOn: string
  invoiceId?: string; invoiceReference?: string; expected: number; actual: number; difference: number
}
type Leakage = Period & { currency: string; revenueAtRisk: number; costOverrun: number; issues: Issue[] }

type WorkspaceProps = CommercialProps & {
  page: 'profitability' | 'leakage'
  onCosting: (focus: CostFocus) => void
  onBilling: (id?: string, orderId?: string) => void
  onTracking?: (orderId: string) => void
}

export function CommercialPerformanceWorkspace(props: WorkspaceProps) {
  const { locale, page } = props
  const path = commercialUrl(props)
  const [context, setContext] = useState<CommercialContext>()
  const [error, setError] = useState<unknown>()
  const [retry, setRetry] = useState(0)

  useEffect(() => {
    let active = true
    api<CommercialContext>(path + '/performance/context')
      .then(result => { if (active) { setContext(result); setError(null) } })
      .catch(reason => { if (active) setError(reason) })
    return () => { active = false }
  }, [path, retry])

  if (!context) return <CommercialLoad locale={locale} error={error} retry={() => setRetry(value => value + 1)} />
  return page === 'profitability'
    ? <ProfitabilityPage {...props} context={context} path={path} />
    : <LeakagePage {...props} context={context} path={path} />
}

function ProfitabilityPage({ path, context, locale, permissions, onCosting, onBilling, onTracking }: WorkspaceProps & { path: string; context: CommercialContext }) {
  const [applied, setApplied] = useState<ReportFilter>({ ...selectedPeriod(context.businessDate), dimension: 'TRIP' })
  const [report, setReport] = useState<Profitability>()
  const [selected, setSelected] = useState<Row>()
  const [detail, setDetail] = useState<Profitability>()
  const [search, setSearch] = useState('')
  const [busy, setBusy] = useState(true)
  const [error, setError] = useState('')
  const [detailError, setDetailError] = useState('')
  const [retry, setRetry] = useState(0)
  const l = (en: string, ar: string) => label(locale, en, ar)
  const query = new URLSearchParams(applied).toString()
  const byShipment = applied.dimension === 'SHIPMENT'
  const shipmentQuery = new URLSearchParams({ from: applied.from, to: applied.to }).toString()
  const shipments = useTransportRead<ShipmentProfitabilityReport>(byShipment ? `${path}/profitability/shipments?${shipmentQuery}` : undefined, retry)
  const periodBusy = byShipment ? shipments.loading : busy

  useEffect(() => {
    if (byShipment) return
    let active = true
    setBusy(true)
    api<Profitability>(path + '/profitability?' + query)
      .then(result => { if (active) { setReport(result); setError('') } })
      .catch(reason => { if (active) { setReport(undefined); setError(errorText(reason, locale)) } })
      .finally(() => { if (active) setBusy(false) })
    return () => { active = false }
  }, [path, query, locale, retry, byShipment])

  useEffect(() => {
    if (!selected || byShipment) return
    let active = true
    const group = encodeURIComponent(selected.key)
    api<Profitability>(path + '/profitability?' + query + '&group=' + group)
      .then(result => { if (active) setDetail(result) })
      .catch(reason => { if (active) setDetailError(errorText(reason, locale)) })
    return () => { active = false }
  }, [path, query, selected, locale, byShipment])

  async function exportReport() {
    try {
      const response = await fetch(path + '/profitability/export?' + query, { credentials: 'same-origin' })
      if (!response.ok) throw new Error(l('Could not export this report.', 'تعذر تصدير التقرير.'))
      const url = URL.createObjectURL(await response.blob())
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = 'tmsOne.ai-profitability.csv'
      anchor.click()
      setTimeout(() => URL.revokeObjectURL(url), 1000)
    } catch (reason) {
      setError(errorText(reason, locale))
    }
  }

  const currency = report?.currency ?? context.currency
  const amount = (value: number, signed = false) => <Amount value={value} currency={currency} locale={locale} signed={signed} />
  const rows = report?.rows.filter(row => row.label.toLowerCase().includes(search.trim().toLowerCase())) ?? []
  return <div className="tr-workspace commercial">
    {!byShipment && !busy && report && <Metrics entries={[
      { label: l('Issued net revenue', 'صافي الإيراد الصادر'), value: amount(report.total.revenue) },
      { label: l('Actual cost', 'التكلفة الفعلية'), value: amount(report.total.actualCost) },
      { label: l('Contribution', 'المساهمة'), value: amount(report.total.profit, true) },
      { label: l('Actual less estimate', 'الفعلي ناقص التقديري'), value: amount(report.total.costVariance) },
    ]} />}
    <Block title={byShipment ? l('Reporting period', 'فترة التقرير') : l('Operating profitability', 'الربحية التشغيلية')}
      text={byShipment ? undefined : l('Issued revenue excludes tax and includes issued credits. Contribution is issued net revenue less posted cost.', 'الإيراد الصادر يستبعد الضريبة ويشمل الإشعارات الدائنة الصادرة. المساهمة تساوي صافي الإيراد الصادر ناقص التكلفة المسجلة.')}
      actions={!byShipment && hasCommercialPermission(permissions, 'export') && <button type="button" className="secondary" disabled={!report || busy} onClick={exportReport}>{l('Export CSV', 'تصدير CSV')}</button>}>
      <PeriodForm locale={locale} initial={applied} busy={periodBusy} onApply={period => {
        setSelected(undefined)
        setDetail(undefined)
        setApplied({ ...period, dimension: period.dimension ?? 'TRIP' })
        setRetry(value => value + 1)
      }} />
    </Block>
    {byShipment && !!shipments.failure && <div className="tr-error" role="alert">{errorText(shipments.failure, locale)}</div>}
    {!byShipment && error && <div className="tr-error" role="alert">{error}</div>}
    {periodBusy && <Empty locale={locale}>{l('Calculating profitability…', 'جارٍ احتساب الربحية…')}</Empty>}
    {byShipment && !periodBusy && shipments.data && <ShipmentProfitabilityRegister report={shipments.data} locale={locale}
      onCosting={onCosting} onBilling={onBilling} onTracking={onTracking} />}
    {!byShipment && !busy && report && <>
      <ProfitabilitySignoff key={report.from + report.to} path={path} report={report} businessDate={context.businessDate}
        locale={locale} maySign={hasCommercialPermission(permissions,'approve')} canViewHistory={permissions.includes('audit.history')} onSign={() => {
          setSelected(undefined); setDetail(undefined); setRetry(value => value + 1)
        }} />
      <WorkspaceRegister title={l('Profitability by', 'الربحية حسب') + ' · ' + choiceLabel(dimensions, report.dimension, locale)}
        text={report.dimension === 'TRUCK'
          ? l('Includes vehicle costs held at truck level and costs allocated to trips. Rows with no vehicle are shown as unassigned.', 'يشمل تكاليف الأصول وتكاليف الرحلات. تظهر التكاليف دون مركبة ضمن بند غير مخصص.')
          : l('Shared trip costs are split equally across its orders for customer, route and contract views.', 'توزع تكاليف الرحلة المشتركة بالتساوي بين طلباتها في طرق عرض العميل والمسار والعقد.')}
        actions={<TextField title={l('Find group', 'البحث عن مجموعة')} type="search" value={search} onChange={event => setSearch(event.target.value)} />}>
        {rows.length ? <div className="table-scroll"><GridTable gridId="profitability-groups"><thead><tr>
          <th>{choiceLabel(dimensions, report.dimension, locale)}</th><th>{l('Jobs', 'المهام')}</th>
          <th>{l('Expected revenue', 'الإيراد المتوقع')}</th><th>{l('Issued net', 'الصادر الصافي')}</th>
          <th>{l('Estimated cost', 'التكلفة المقدرة')}</th><th>{l('Actual cost', 'التكلفة الفعلية')}</th>
          <th>{l('Variance', 'الفرق')}</th><th>{l('Contribution', 'المساهمة')}</th><th>{l('Margin', 'الهامش')}</th>
        </tr></thead><tbody>{rows.map(row => <tr key={row.key}>
          <td><button type="button" className="text-button" onClick={() => {
            setDetail(undefined)
            setDetailError('')
            setSelected({ ...row })
          }}>{groupLabel(row.label, locale)}</button></td>
          <td data-grid-value={row.jobs}>{formattedNumber(row.jobs, locale)}</td>
          <td data-grid-value={row.expectedRevenue}>{amount(row.expectedRevenue)}</td><td data-grid-value={row.revenue}>{amount(row.revenue)}</td>
          <td data-grid-value={row.estimatedCost}>{amount(row.estimatedCost)}</td><td data-grid-value={row.actualCost}>{amount(row.actualCost)}</td>
          <td data-grid-value={row.costVariance}>{amount(row.costVariance)}</td>
          <td data-grid-value={row.profit}>{amount(row.profit, true)}</td>
          <td data-grid-value={row.marginPercent ?? undefined}>{row.marginPercent == null ? '—' : formattedNumber(row.marginPercent, locale) + '%'}</td>
        </tr>)}</tbody></GridTable></div> : <Empty locale={locale} />}
      </WorkspaceRegister>
      {selected && <EntryDrawer title={l('Supporting records', 'السجلات المؤيدة') + ' · ' + groupLabel(selected.label, locale)}
        wide onClose={() => setSelected(undefined)}>
        {report.dimension === 'TRUCK' && selected.key !== 'UNASSIGNED' && <div className="tr-actions">
          <button type="button" className="secondary" onClick={() => onCosting({ vehicleId: selected.key, from: report.from, to: report.to })}>
            {l('Open vehicle cost ledger', 'فتح سجل تكاليف المركبة')}
          </button>
        </div>}
        {detailError ? <p role="alert">{detailError}</p> : !detail ? <Empty locale={locale}>{l('Loading details…', 'جارٍ تحميل التفاصيل…')}</Empty> : <>
          {detail.detailsTruncated && <p className="tr-note">{l('The most recent 500 detail lines are shown. Narrow the date range to see the rest.', 'تعرض أحدث 500 سطر تفصيلي. قلل نطاق التاريخ لرؤية السجلات المتبقية.')}</p>}
          <div className="table-scroll"><GridTable gridId="profitability-detail"><thead><tr>
            <th>{l('Job / date', 'المهمة / التاريخ')}</th><th>{l('Order / contract', 'الطلب / العقد')}</th>
            <th>{l('Customer / route', 'العميل / المسار')}</th><th>{l('Issued net', 'الصادر الصافي')}</th>
            <th>{l('Estimated cost', 'التكلفة المقدرة')}</th><th>{l('Actual cost', 'التكلفة الفعلية')}</th><th>{l('Open', 'فتح')}</th>
          </tr></thead><tbody>{detail.details.map((item, index) => <tr key={item.jobReference + index}>
            <td data-grid-value={item.serviceOn}>{item.jobReference}<small className="commercial-cell-secondary">{commercialDate(item.serviceOn, locale)}</small></td>
            <td>{item.orderReference ?? '—'}<small className="commercial-cell-secondary">{item.contract}</small></td>
            <td>{item.customer ?? '—'}<small className="commercial-cell-secondary">{item.route}</small></td>
            <td data-grid-value={item.revenue}>{amount(item.revenue)}</td>
            <td data-grid-value={item.estimatedCost}>{amount(item.estimatedCost)}</td><td data-grid-value={item.actualCost}>{amount(item.actualCost)}</td>
            <td><div className="tr-actions">
              {item.tripId && <button type="button" className="small-button" onClick={() => onCosting({ tripId: item.tripId })}>{l('Costing', 'التكاليف')}</button>}
              {item.orderId && <button type="button" className="small-button" onClick={() => onBilling(item.invoiceId, item.orderId)}>{l('Billing', 'الفوترة')}</button>}
            </div></td>
          </tr>)}</tbody></GridTable></div>
        </>}
      </EntryDrawer>}
    </>}
  </div>
}

function ProfitabilitySignoff({ path, report, businessDate, locale, maySign, canViewHistory, onSign }: {
  path: string; report: Profitability; businessDate: string; locale: Locale; maySign: boolean; canViewHistory: boolean; onSign: () => void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [confirming,setConfirming] = useState(false)
  const [saving,setSaving] = useState(false)
  const [error,setError] = useState('')
  const [selectedPeriodId,setSelectedPeriodId] = useState('')
  const [policy,setPolicy] = useState<RuleSnapshot[]>()
  const [policyError,setPolicyError] = useState('')
  const selectedSignoff = report.signedPeriods.find(period => period.id === selectedPeriodId)
  useEffect(() => {
    if (!selectedPeriodId) return
    const abort = new AbortController()
    api<RuleSnapshot[]>(path + '/profitability/periods/' + selectedPeriodId + '/policy', { signal:abort.signal })
      .then(rows => { if (!abort.signal.aborted) setPolicy(rows) })
      .catch(failure => { if (!abort.signal.aborted) setPolicyError(errorText(failure,locale)) })
    return () => abort.abort()
  },[path,selectedPeriodId,locale])
  const overlap = report.signedPeriods.length > 0
  return <Block title={l('Period sign-off','اعتماد الفترة')}
    text={l('Signed periods preserve the reported revenue, costs and allocation policy for operating profitability.','تحفظ الفترات المعتمدة الإيرادات والتكاليف وسياسة التخصيص للربحية التشغيلية.')}
    actions={maySign && !overlap && report.to <= businessDate &&
      <button type="button" className="secondary" aria-haspopup="dialog" aria-expanded={confirming}
        onClick={() => { setError('');setConfirming(true) }}>{l('Sign off period','اعتماد الفترة')}</button>}>
    {report.signedPeriods.map(period => <div className="tr-note" key={period.id}>
      <b>{commercialDate(period.from,locale)} – {commercialDate(period.to,locale)}</b> · {period.signedBy}
      {' · '}{displayTime(period.signedAt,locale)}
      {period.note && <p>{period.note}</p>}
      <RecordHistoryButton base={path} kind="PROFITABILITY_PERIOD" id={period.id} locale={locale} enabled={canViewHistory}
        title={commercialDate(period.from,locale) + ' – ' + commercialDate(period.to,locale)} />{' '}
      <button type="button" className="text-button" aria-haspopup="dialog" onClick={() => {
        setPolicyError(''); setPolicy(undefined); setSelectedPeriodId(period.id)
      }}>{l('View signed policy','عرض السياسة المعتمدة')}</button>
    </div>)}
    {selectedSignoff && <EntryDrawer wide title={l('Signed allocation policy','سياسة التخصيص المعتمدة')}
      description={commercialDate(selectedSignoff.from,locale) + ' – ' + commercialDate(selectedSignoff.to,locale)}
      onClose={() => setSelectedPeriodId('')}>
      {policyError ? <p className="tr-error" role="alert">{policyError}</p>
        : !policy ? <Empty locale={locale}>{l('Loading signed policy…','جارٍ تحميل السياسة المعتمدة…')}</Empty>
        : !policy.length ? <Empty locale={locale} /> : <div className="table-scroll"><GridTable gridId="profitability-policy">
      <thead><tr><th>{l('Cost category','فئة التكلفة')}</th><th>{l('Mode','النمط')}</th>
        <th>{l('Trip share','حصة الرحلة')}</th><th>{l('Method for unlinked costs','طريقة توزيع التكاليف غير المرتبطة')}</th></tr></thead>
      <tbody>{policy.map(rule => <tr key={rule.category}><td>{rule.category.replaceAll('_',' ')}</td>
        <td>{rule.mode.replaceAll('_',' ')}</td><td data-grid-value={rule.tripShare}>{formattedNumber(rule.tripShare,locale)}%</td><td>{rule.unlinkedBasis}</td></tr>)}</tbody>
    </GridTable></div>}
    </EntryDrawer>}
    {confirming && <EntryDrawer title={l('Sign off period','اعتماد الفترة')} busy={saving}
      description={commercialDate(report.from,locale) + ' – ' + commercialDate(report.to,locale)}
      onClose={() => { setConfirming(false);setError('') }}>
      <form className="tr-stack" onSubmit={async event => {
      event.preventDefault()
      if (saving) return
      setSaving(true); setError('')
      const note = String(new FormData(event.currentTarget).get('note') ?? '').trim()
      try {
        await updateCommercial(path + '/profitability/periods','POST',{from:report.from,to:report.to,note})
        setConfirming(false);onSign()
      } catch (failure) { setError(errorText(failure,locale)) }
      finally { setSaving(false) }
    }}>
      <p className="tr-note">{l('The recorded report for these dates will remain fixed after sign-off.','يبقى التقرير المسجل لهذه التواريخ ثابتًا بعد الاعتماد.')}</p>
      <TextArea name="note" title={l('Sign-off note','ملاحظة الاعتماد')} maxLength={1000} />
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions entry-actions"><button type="button" className="secondary" disabled={saving} onClick={() => { setConfirming(false);setError('') }}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{l('Confirm sign-off','تأكيد الاعتماد')}</button></div>
      </form>
    </EntryDrawer>}
    {!overlap && !confirming && <p className="tr-note">{l('Live period','فترة مباشرة')}</p>}
  </Block>
}

function LeakagePage({ path, context, locale, onBilling, onCosting, onTracking }: WorkspaceProps & { path: string; context: CommercialContext }) {
  const [applied, setApplied] = useState(selectedPeriod(context.businessDate))
  const [register, setRegister] = useState<Leakage>()
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(true)
  const [filter, setFilter] = useState('')
  const [retry, setRetry] = useState(0)
  const query = new URLSearchParams(applied).toString()
  const l = (en: string, ar: string) => label(locale, en, ar)

  useEffect(() => {
    let active = true
    setBusy(true)
    api<Leakage>(path + '/leakage?' + query)
      .then(result => { if (active) { setRegister(result); setError('') } })
      .catch(reason => { if (active) { setRegister(undefined); setError(errorText(reason, locale)) } })
      .finally(() => { if (active) setBusy(false) })
    return () => { active = false }
  }, [path, query, locale, retry])

  const amount = (value: number) => <Amount value={value} currency={register?.currency ?? context.currency} locale={locale} />
  const issues = register?.issues.filter(issue => !filter || issue.issue === filter) ?? []
  return <div className="tr-workspace commercial">
    {!busy && register && <Metrics entries={[
      { label: l('Exceptions', 'الاستثناءات'), value: formattedNumber(register.issues.length, locale) },
      { label: l('Potential unbilled revenue', 'إيراد محتمل غير مفوتر'), value: amount(register.revenueAtRisk) },
      { label: l('Cost overrun', 'تجاوز التكلفة'), value: amount(register.costOverrun) },
    ]} />}
    <Block title={l('Revenue and cost exceptions', 'استثناءات الإيرادات والتكاليف')}
      text={l('Review delivery and billing gaps against saved charges, and follow up on unexpected trip costs.', 'راجع الفجوات في التسليم والفوترة مقارنة بالرسوم المحفوظة وتابع تكاليف الرحلات غير المتوقعة.')}>
      <PeriodForm locale={locale} initial={applied} busy={busy} onApply={period => { setApplied(period); setRetry(value => value + 1) }} />
    </Block>
    {error && <div className="tr-error" role="alert">{error}</div>}
    {busy && <Empty locale={locale}>{l('Checking delivery, billing and costs…', 'جارٍ فحص التسليم والفوترة والتكاليف…')}</Empty>}
    {!busy && register && <>
      <WorkspaceRegister title={l('Exception register', 'سجل الاستثناءات')} actions={
        <SelectField title={l('Exception type', 'نوع الاستثناء')} value={filter} onChange={event => setFilter(event.target.value)}>
          <option value="">{l('All exceptions', 'كل الاستثناءات')}</option>{choices(issueTypes, locale)}
        </SelectField>
      }>
        {issues.length ? <div className="table-scroll"><GridTable gridId="revenue-leakage"><thead><tr>
          <th>{l('Exception', 'الاستثناء')}</th><th>{l('Reference', 'المرجع')}</th><th>{l('Service date', 'تاريخ الخدمة')}</th>
          <th>{l('Expected', 'المتوقع')}</th><th>{l('Actual', 'الفعلي')}</th><th>{l('Difference', 'الفرق')}</th><th>{l('Review', 'مراجعة')}</th>
        </tr></thead><tbody>{issues.map(item => <tr key={item.issue + item.reference}>
          <td>{choiceLabel(issueTypes, item.issue, locale)}</td>
          <td>{item.reference}<small className="commercial-cell-secondary">{[item.customer, item.invoiceReference].filter(Boolean).join(' · ')}</small></td>
          <td>{commercialDate(item.serviceOn, locale)}</td><td>{amount(item.expected)}</td><td>{amount(item.actual)}</td><td>{amount(item.difference)}</td>
          <td>{item.issue === 'MISSING_POD' && onTracking && item.orderId
            ? <button type="button" className="small-button" onClick={() => item.orderId && onTracking(item.orderId)}>{l('Open tracking & POD', 'فتح التتبع وإثبات التسليم')}</button>
            : item.orderId
              ? <button type="button" className="small-button" onClick={() => onBilling(item.invoiceId, item.orderId)}>{l('Review billing', 'مراجعة الفوترة')}</button>
              : item.tripId && <button type="button" className="small-button" onClick={() => onCosting({ tripId: item.tripId })}>{l('Review job costs', 'مراجعة تكاليف المهمة')}</button>}</td>
        </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{l('No matching exceptions in this period.', 'لا توجد استثناءات مطابقة في هذه الفترة.')}</Empty>}
      </WorkspaceRegister>
    </>}
  </div>
}

function PeriodForm({ locale, initial, busy, onApply }: { locale: Locale; initial: Period & { dimension?: string }; busy: boolean;
  onApply: (values: Period & { dimension?: string }) => void }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <form className="tr-filters commercial-filters" onSubmit={event => {
    event.preventDefault()
    const data = new FormData(event.currentTarget)
    onApply({ from: textOf(data, 'from'), to: textOf(data, 'to'), dimension: textOf(data, 'dimension') || undefined })
  }}>
    <TextField title={l('From date', 'من تاريخ')} name="from" type="date" defaultValue={initial.from} required />
    <TextField title={l('To date', 'إلى تاريخ')} name="to" type="date" defaultValue={initial.to} required />
    {initial.dimension && <SelectField title={l('Group by', 'تجميع حسب')} name="dimension" defaultValue={initial.dimension}>{choices(dimensions, locale)}</SelectField>}
    <button type="submit" className="primary" disabled={busy}>{l('Run report', 'تشغيل التقرير')}</button>
  </form>
}

function groupLabel(value: string, locale: Locale) {
  if (locale !== 'ar') return label(locale, value, value)
  const localized: Record<string, string> = {
    'Unassigned vehicle': 'مركبة غير مخصصة', 'Unassigned customer': 'عميل غير مخصص', 'Unassigned route': 'مسار غير مخصص',
    'No contract captured': 'لم يسجل عقد',
  }
  return localized[value] ?? value
}
