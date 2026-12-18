import { useEffect, useState, type FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { FuelDepotForm } from './fleet-fuel-depot-form'
import { depotActions, depotError, depotFuelTypes, depotNumber } from './fleet-fuel-depot-model'
import type { DepotAction, DepotActivity, DepotEditor, DepotLookups, DepotWorkspaceData } from './fleet-fuel-depot-model'
import { humanTime } from './fleet-management-model'
import { GridTable } from './grid-table'
import { label, money, type Locale } from './transport-model'
import { Block, Empty, Facts, Metrics, SelectField, TextField } from './transport-ui'
import './fleet-fuel-depot.css'

type Filters = { from: string; to: string; tankId: string; eventType: string }
type Props = { base: string; locale: Locale; permissions: string[]; onPosted: () => void }

const pageSize = 25

export function FuelDepotWorkspace({ base, locale, permissions, onPosted }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [data, setData] = useState<DepotWorkspaceData>()
  const [lookups, setLookups] = useState<DepotLookups | null>(null)
  const [filters, setFilters] = useState<Filters>()
  const [query, setQuery] = useState<Filters>()
  const [page, setPage] = useState(0)
  const [revision, refresh] = useState(0)
  const [pending, setPending] = useState(true)
  const [error, setError] = useState('')
  const [lookupError, setLookupError] = useState('')
  const [notice, setNotice] = useState('')
  const [editor, setEditor] = useState<DepotEditor>()
  const [detail, setDetail] = useState<DepotActivity>()
  const canCreate = permissions.includes('fleet_care.create')
  const canUpdate = permissions.includes('fleet_care.update')

  useEffect(() => {
    const abort = new AbortController()
    const args = new URLSearchParams({ limit: String(pageSize), offset: String(page * pageSize) })
    if (query) Object.entries(query).forEach(([key, value]) => { if (value) args.set(key, value) })
    setPending(true)
    setError('')
    api<DepotWorkspaceData>(base + '/depot?' + args, { signal: abort.signal }).then(next => {
      if (abort.signal.aborted) return
      setData(next)
      setFilters(previous => previous ?? { from: next.from, to: next.to, tankId: '', eventType: '' })
    }).catch(failure => {
      if (!abort.signal.aborted) setError(depotError(failure, locale))
    }).finally(() => { if (!abort.signal.aborted) setPending(false) })
    return () => abort.abort()
  }, [base, locale, query, page, revision])

  useEffect(() => {
    if (!canCreate) return
    const abort = new AbortController()
    setLookupError('')
    api<DepotLookups>(base + '/context', { signal: abort.signal }).then(next => {
      if (!abort.signal.aborted) setLookups(next)
    }).catch(failure => { if (!abort.signal.aborted) setLookupError(depotError(failure, locale)) })
    return () => abort.abort()
  }, [base, locale, revision, canCreate])

  if (!data || !filters) return <Block title={l('Fuel tanks and pumps', 'خزانات ومضخات الوقود')}>
    {error ? <p className="tr-error" role="alert">{error}</p> : <p role="status">{l('Loading fuel tanks and pumps…', 'جارٍ تحميل خزانات ومضخات الوقود…')}</p>}
    {error && <button type="button" className="secondary" onClick={() => refresh(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>}
  </Block>

  const activeTanks = data.tanks.filter(tank => tank.active)
  const totalStock = activeTanks.reduce((sum, tank) => sum + tank.stockLitres, 0)
  const totalSpace = activeTanks.reduce((sum, tank) => sum + tank.capacityLitres - tank.stockLitres, 0)
  const litres = (value: number | null) => value == null ? '—' : depotNumber(value, locale) + ' ' + l('L', 'لتر')
  const activeLabel = (active: boolean) => active ? l('Active', 'نشط') : l('Inactive', 'معطّل')
  const fuelLabel = (fuelType: keyof typeof depotFuelTypes) => depotFuelTypes[fuelType][locale === 'ar' ? 1 : 0]
  const actionLabel = (kind: DepotAction) => depotActions[kind][locale === 'ar' ? 1 : 0]
  const unit = (value: number | null) => value == null ? '—' : data.currency + ' ' + depotNumber(value, locale, 4)
  const activePumps = data.pumps.filter(pump => pump.active).length
  const hasVehicles = lookups?.vehicles.some(vehicle => vehicle.kind === 'VEHICLE')

  function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setQuery(filters)
    setPage(0)
  }

  function saved(activity: boolean) {
    setEditor(undefined)
    setNotice(activity ? l('Fuel activity posted.', 'رُحلت حركة الوقود.') : l('Fuel asset saved.', 'حُفظ أصل الوقود.'))
    refresh(value => value + 1)
    if (activity) onPosted()
  }

  return <div className="tr-workspace fuel-depot" lang={locale}>
    <Metrics entries={[
      { label: l('Fuel in active tanks', 'الوقود في الخزانات النشطة'), value: litres(totalStock) },
      { label: l('Available tank capacity', 'السعة الفارغة للخزانات'), value: litres(totalSpace) },
      { label: l('Active pumps', 'المضخات النشطة'), value: depotNumber(activePumps, locale, 0) },
    ]} />
    {notice && <p className="tr-success" role="status">{notice}</p>}
    {error && <div><p className="tr-error" role="alert">{error}</p>
      <button type="button" className="secondary" onClick={() => refresh(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button></div>}
    <Block title={l('Fuel tanks', 'خزانات الوقود')} actions={canCreate &&
      <button type="button" className="primary" onClick={() => setEditor({ kind: 'tank' })}>{l('Add tank', 'إضافة خزان')}</button>}>
      {data.tanks.length > 0 ? <div className="table-wrap"><GridTable gridId="fuel-tanks"><thead><tr>
        {[l('Tank / location', 'الخزان / الموقع'), l('Fuel', 'الوقود'), l('Stock / capacity', 'المخزون / السعة'),
          l('Average unit cost', 'متوسط تكلفة اللتر'), l('Status', 'الحالة'), l('Actions', 'الإجراءات')].map(name => <th key={name}>{name}</th>)}
      </tr></thead><tbody>{data.tanks.map(tank => <tr key={tank.id}>
        <td><strong><bdi>{tank.code}</bdi> · {tank.name}</strong>{tank.location && <small className="fleet-row-subtitle">{tank.location}</small>}</td>
        <td>{fuelLabel(tank.fuelType)}</td>
        <td data-grid-value={tank.stockLitres}>
          <span>{litres(tank.stockLitres)} / {litres(tank.capacityLitres)}</span>
          <meter className="depot-stock-meter" min={0} max={tank.capacityLitres} value={tank.stockLitres}
            aria-label={l('Fuel in tank', 'الوقود داخل الخزان') + ' ' + tank.code} />
          <small className="fleet-row-subtitle">{l('Available capacity', 'السعة الفارغة')} {litres(tank.capacityLitres - tank.stockLitres)}</small>
        </td>
        <td data-grid-value={tank.averageUnitCost ?? undefined}>{unit(tank.averageUnitCost)}</td>
        <td>{activeLabel(tank.active)}</td>
        <td><div className="tr-actions">
          {canCreate && tank.active && <button type="button" className="small-button" onClick={() => setEditor({ kind: 'activity', activity: 'RECEIPT', tank })}>
            {actionLabel('RECEIPT')}</button>}
          {canUpdate && tank.active && <button type="button" className="small-button" onClick={() => setEditor({ kind: 'activity', activity: 'STOCK_RECONCILIATION', tank })}>
            {actionLabel('STOCK_RECONCILIATION')}</button>}
          {canUpdate && <button type="button" className="small-button" onClick={() => setEditor({ kind: 'tank', tank })}>{l('Edit tank', 'تعديل الخزان')}</button>}
        </div></td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{l('No fuel tanks have been set up in this branch.', 'لم تُعدّ خزانات وقود في هذا الفرع.')}</Empty>}
    </Block>
    <Block title={l('Fuel pumps', 'مضخات الوقود')} actions={canCreate &&
      <button type="button" className="primary" disabled={!activeTanks.length} onClick={() => setEditor({ kind: 'pump' })}>{l('Add pump', 'إضافة مضخة')}</button>}>
      {lookupError && <p className="tr-error" role="alert">{lookupError}</p>}
      {data.pumps.length > 0 ? <div className="table-wrap"><GridTable gridId="fuel-pumps"><thead><tr>
        {[l('Pump', 'المضخة'), l('Linked tank', 'الخزان المرتبط'), l('Current meter', 'قراءة العداد الحالية'),
          l('Status', 'الحالة'), l('Actions', 'الإجراءات')].map(name => <th key={name}>{name}</th>)}
      </tr></thead><tbody>{data.pumps.map(pump => {
        const tank = data.tanks.find(item => item.id === pump.tankId)
        return <tr key={pump.id}>
          <td><strong><bdi>{pump.code}</bdi> · {pump.name}</strong></td>
          <td>{tank ? <><bdi>{tank.code}</bdi> · {fuelLabel(tank.fuelType)}</> : '—'}</td>
          <td data-grid-value={pump.meterLitres}>{litres(pump.meterLitres)}</td>
          <td>{activeLabel(pump.active)}</td>
          <td><div className="tr-actions">
            {canCreate && tank?.active && pump.active && <button type="button" className="small-button"
              disabled={!hasVehicles || tank.stockLitres <= 0} onClick={() => setEditor({ kind: 'activity', activity: 'ISSUE', tank, pump })}>
              {actionLabel('ISSUE')}</button>}
            {canUpdate && tank?.active && pump.active && <button type="button" className="small-button"
              onClick={() => setEditor({ kind: 'activity', activity: 'METER_RECONCILIATION', tank, pump })}>{actionLabel('METER_RECONCILIATION')}</button>}
            {canUpdate && <button type="button" className="small-button" onClick={() => setEditor({ kind: 'pump', pump })}>{l('Edit pump', 'تعديل المضخة')}</button>}
          </div></td>
        </tr>
      })}</tbody></GridTable></div> : <Empty locale={locale}>{l('No fuel pumps are linked to a tank.', 'لا توجد مضخات وقود مرتبطة بخزان.')}</Empty>}
    </Block>
    <Block title={l('Tank and pump activity', 'حركات الخزانات والمضخات')}>
      <form className="tr-filters" onSubmit={apply}>
        <TextField title={l('From date', 'من تاريخ')} type="date" required max={filters.to} value={filters.from}
          onChange={event => setFilters({ ...filters, from: event.target.value })} />
        <TextField title={l('To date', 'إلى تاريخ')} type="date" required min={filters.from} max={data.businessDate} value={filters.to}
          onChange={event => setFilters({ ...filters, to: event.target.value })} />
        <SelectField title={l('Fuel tank', 'خزان الوقود')} value={filters.tankId} onChange={event => setFilters({ ...filters, tankId: event.target.value })}>
          <option value="">{l('All tanks', 'كل الخزانات')}</option>
          {data.tanks.map(tank => <option key={tank.id} value={tank.id}>{tank.code} · {tank.name}</option>)}
        </SelectField>
        <SelectField title={l('Activity', 'الحركة')} value={filters.eventType} onChange={event => setFilters({ ...filters, eventType: event.target.value })}>
          <option value="">{l('All activities', 'كل الحركات')}</option>
          {(Object.keys(depotActions) as DepotAction[]).map(kind => <option key={kind} value={kind}>{actionLabel(kind)}</option>)}
        </SelectField>
        <button type="submit" className="small-button" disabled={pending}>{l('Apply filters', 'تطبيق عوامل التصفية')}</button>
      </form>
      {data.activity.rows.length > 0 ? <div className="table-wrap"><GridTable gridId="fuel-depot-activity"><thead><tr>
        {[l('Date / reference', 'التاريخ / المرجع'), l('Activity', 'الحركة'), l('Tank / pump', 'الخزان / المضخة'),
          l('Quantity change', 'فرق الكمية'), l('Remaining stock', 'المخزون المتبقي'), l('Vehicle', 'المركبة'), l('Action', 'الإجراء')].map(name => <th key={name}>{name}</th>)}
      </tr></thead><tbody>{data.activity.rows.map(row => <tr key={row.id}>
        <td data-grid-value={row.occurredAt}>{humanTime(row.occurredAt, locale, data.timezone)}<small className="fleet-row-subtitle"><bdi>{row.reference}</bdi></small></td>
        <td>{actionLabel(row.eventType)}</td><td><bdi>{[row.tankCode, row.pumpCode].filter(Boolean).join(' · ')}</bdi></td>
        <td data-grid-value={row.quantityDelta}>{litres(row.quantityDelta)}</td><td data-grid-value={row.afterLitres}>{litres(row.afterLitres)}</td><td><bdi>{row.vehicleCode ?? '—'}</bdi></td>
        <td><button type="button" className="small-button" onClick={() => setDetail(row)}>{l('View activity', 'عرض الحركة')}</button></td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{l('No fuel activity in this period.', 'لا توجد حركات وقود في هذه الفترة.')}</Empty>}
      {data.activity.total > pageSize && <div className="tr-actions depot-page">
        <button type="button" className="small-button" disabled={pending || page === 0} onClick={() => setPage(value => value - 1)}>{l('Previous', 'السابق')}</button>
        <span>{depotNumber(page * pageSize + 1, locale, 0)}–{depotNumber(Math.min((page + 1) * pageSize, data.activity.total), locale, 0)}
          {' / '}{depotNumber(data.activity.total, locale, 0)}</span>
        <button type="button" className="small-button" disabled={pending || (page + 1) * pageSize >= data.activity.total}
          onClick={() => setPage(value => value + 1)}>{l('Next', 'التالي')}</button>
      </div>}
    </Block>
    {editor && <FuelDepotForm base={base + '/depot'} locale={locale} data={data} lookups={lookups} editor={editor}
      close={() => setEditor(undefined)} saved={saved} />}
    {detail && <EntryDrawer title={actionLabel(detail.eventType)} description={detail.reference} onClose={() => setDetail(undefined)} wide>
      <Facts entries={[
        { label: l('Date and time', 'التاريخ والوقت'), value: humanTime(detail.occurredAt, locale, data.timezone) },
        { label: l('Tank / pump', 'الخزان / المضخة'), value: <bdi>{[detail.tankCode, detail.pumpCode].filter(Boolean).join(' · ')}</bdi> },
        { label: l('Fuel type', 'نوع الوقود'), value: fuelLabel(detail.fuelType) },
        { label: l('Stock before', 'المخزون السابق'), value: litres(detail.beforeLitres) },
        { label: l('Stock after', 'المخزون اللاحق'), value: litres(detail.afterLitres) },
        { label: l('Quantity change', 'فرق الكمية'), value: litres(detail.quantityDelta) },
        { label: l('Meter before', 'قراءة العداد السابقة'), value: litres(detail.beforeMeterLitres) },
        { label: l('Meter after', 'قراءة العداد اللاحقة'), value: litres(detail.afterMeterLitres) },
        { label: l('Unit cost', 'تكلفة اللتر'), value: unit(detail.unitPrice) },
        { label: l('Stock value change', 'التغير في قيمة المخزون'), value: money(detail.valueAmount, locale, data.currency) },
        { label: l('Vehicle', 'المركبة'), value: detail.vehicleCode },
        { label: l('Driver', 'السائق'), value: detail.driverName },
        { label: l('Trip', 'الرحلة'), value: detail.tripReference },
        { label: l('Posted by', 'رحّلها'), value: detail.actorName },
      ]} />
      {detail.notes && <p className="tr-note">{detail.notes}</p>}
    </EntryDrawer>}
  </div>
}
