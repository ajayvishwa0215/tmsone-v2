import { GridTable } from './grid-table'
import { useEffect, useState, type FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { daysBefore, type FleetBranchProps } from './fleet-fuel'
import { branchNow, fleetError, fleetOwnership, humanTime, json, number, text } from './fleet-management-model'
import { choiceLabel, formattedNumber, label, money } from './transport-model'
import { Block, Empty, Facts, Metrics, SelectField, TextField } from './transport-ui'
import './fleet-workbench.css'

type Asset = { id: string; code: string; name: string; kind: string; odometerKm: number | null; ownership: string | null; inServiceDate: string | null; acquisitionCost: number | null }
type Context = { vehicles: Asset[]; currency: string; timezone: string }
type Reading = { measuredAt: string; kilometres: number; source: string }
type Period = { vehicleId: string; from: string; to: string }
type Cost = { id: string; category: string; incurredOn: string; amount: number; sourceType: string; sourceId: string; reference: string | null; tripReference: string | null }
type Report = {
  vehicle: Asset; from: string; to: string; currency: string; operatingCost: number; acquisitionCost: number; totalRecordedCost: number
  observedKilometres: number | null; operatingCostPerKm: number | null; firstReading: Reading | null; lastReading: Reading | null
  byCategory: Record<string, number>; entries: Cost[]; trips: { active: number; closed: number }
}

export function LifecycleWorkspace({ tenantId, branchId, locale, permissions, vehicleId }: FleetBranchProps & { vehicleId?: string }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const url = `/api/v1/tenants/${tenantId}/branches/${branchId}/fleet/lifecycle`
  const canHistory = permissions.includes('audit.history')
  const [context, setContext] = useState<Context | null>(null)
  const [filter, setFilter] = useState<Period | null>(null)
  const [applied, setApplied] = useState<Period | null>(null)
  const [report, setReport] = useState<Report | null>(null)
  const [editing, setEditing] = useState(false)
  const [busy, setBusy] = useState(false)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [formError, setFormError] = useState('')
  const [message, setMessage] = useState('')
  const [revision, refresh] = useState(0)

  useEffect(() => {
    let current = true
    api<Context>(`${url}/context`).then(next => {
      if (!current) return
      const day = branchNow(next.timezone).slice(0, 10)
      const initial = { vehicleId: next.vehicles.find(asset => asset.id === vehicleId)?.id ?? next.vehicles[0]?.id ?? '', from: daysBefore(day, 29), to: day }
      setContext(next); setFilter(initial); setApplied(initial); setError('')
    }).catch(failure => { if (current) setError(fleetError(failure, locale)) })
    return () => { current = false }
  }, [locale, url, vehicleId])

  useEffect(() => {
    if (!applied?.vehicleId) return
    let current = true
    setBusy(true)
    api<Report>(`${url}?${new URLSearchParams(applied)}`).then(next => {
      if (current) { setReport(next); setError('') }
    }).catch(failure => { if (current) { setReport(null); setError(fleetError(failure, locale)) } })
      .finally(() => { if (current) setBusy(false) })
    return () => { current = false }
  }, [applied, locale, revision, url])

  async function saveExpense(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving || !filter?.vehicleId) return
    const form = new FormData(event.currentTarget)
    setSaving(true)
    setFormError('')
    try {
      await api(`${url}/expenses`, json('POST', { vehicleId: filter.vehicleId, incurredOn: text(form, 'incurredOn'),
        category: text(form, 'category'), amount: number(form, 'amount'), reference: text(form, 'reference') }))
      setMessage(l('Asset cost recorded. It appears in the report for its posting date.', 'تم تسجيل تكلفة الأصل. تظهر في التقرير لتاريخ القيد.'))
      setEditing(false)
      refresh(value => value + 1)
    } catch (failure) { setFormError(fleetError(failure, locale)) }
    finally { setSaving(false) }
  }

  if (!context || !filter) return <Block title={l('Lifecycle costs', 'تكاليف دورة الحياة')}>
    {error ? <p className="tr-error" role="alert">{error}</p> : <Empty locale={locale}>{l('Loading vehicle options…', 'جارٍ تحميل خيارات المركبات…')}</Empty>}
  </Block>
  const amount = (value: number) => money(value, locale, context.currency)
  const categories: Record<string, string> = { FUEL: l('Fuel','الوقود'), PARTS: l('Spare parts','قطع الغيار'), LABOUR: l('Workshop labour','عمالة الورشة'),
    MAINTENANCE: l('Other maintenance','صيانة أخرى'), TYRES: l('Tyres','الإطارات'), OWNERSHIP: l('Ownership and lease charges','رسوم الملكية والتأجير'), OTHER: l('Other costs','تكاليف أخرى') }
  const km = l('km', 'كم')
  const meter = (reading: Reading | null) => reading ? `${formattedNumber(reading.kilometres, locale)} ${km} · ${humanTime(reading.measuredAt, locale, context.timezone)}` : null

  return <div className="tr-workspace" lang={locale}>
    <Block title={l('View lifecycle cost','عرض تكلفة دورة الحياة')} className="fleet-workbench-register" actions={permissions.includes('fleet.update') && filter.vehicleId &&
      <button className="secondary" type="button" onClick={() => { setFormError(''); setEditing(true) }}>{l('Record ownership or other cost','تسجيل تكلفة ملكية أو تكلفة أخرى')}</button>}>
      <form className="tr-filters prototype-form" onSubmit={event => { event.preventDefault(); setApplied({ ...filter }) }}>
        <SelectField searchable={locale} title={l('Vehicle','المركبة')} value={filter.vehicleId} required onChange={event => { setEditing(false); setFilter({ ...filter, vehicleId: event.target.value }) }}>
          <option value="">{l('Choose vehicle or trailer','اختر المركبة أو المقطورة')}</option>
          {context.vehicles.map(asset => <option key={asset.id} value={asset.id}>{asset.code} · {asset.name}</option>)}
        </SelectField>
        <TextField title={l('From date','من تاريخ')} type="date" value={filter.from} onChange={event => setFilter({ ...filter, from: event.target.value })} required />
        <TextField title={l('To date','إلى تاريخ')} type="date" value={filter.to} min={filter.from} onChange={event => setFilter({ ...filter, to: event.target.value })} required />
        <button className="primary" type="submit" disabled={!filter.vehicleId || busy}>{busy ? l('Running…','جارٍ الحساب…') : l('Run report','تشغيل التقرير')}</button>
      </form>
      {error && <p className="tr-error" role="alert">{error}</p>}
      {message && <p className="tr-success" role="status">{message}</p>}
      {!context.vehicles.length && <Empty locale={locale}>{l('Add a vehicle before running a lifecycle report.', 'أضف مركبة قبل تشغيل تقرير دورة الحياة.')}</Empty>}
    </Block>
    {editing && <EntryDrawer title={l('Record asset cost','تسجيل تكلفة أصل')} busy={saving} onClose={() => setEditing(false)}
      description={context.vehicles.find(asset => asset.id === filter.vehicleId)?.name}>
      <form onSubmit={saveExpense}>
        <div className="tr-grid">
          <SelectField title={l('Expense category','فئة المصروف')} name="category"><option value="OWNERSHIP">{categories.OWNERSHIP}</option><option value="OTHER">{categories.OTHER}</option></SelectField>
          <TextField title={l('Posting date','تاريخ القيد')} name="incurredOn" type="date" defaultValue={branchNow(context.timezone).slice(0, 10)} required />
          <TextField title={`${l('Amount','المبلغ')} (${context.currency})`} name="amount" type="number" min="0.01" step="0.01" required />
          <TextField title={l('Invoice or expense reference','مرجع الفاتورة أو المصروف')} name="reference" maxLength={240} required wide />
        </div>
        {formError && <p className="tr-error tr-wide" role="alert">{formError}</p>}
        <div className="entry-actions">
          <button className="secondary" disabled={saving} type="button" onClick={() => setEditing(false)}>{l('Cancel','إلغاء')}</button>
          <button className="primary" disabled={saving} type="submit">{saving ? l('Saving…','جارٍ الحفظ…') : l('Post cost','ترحيل التكلفة')}</button>
        </div>
      </form>
    </EntryDrawer>}
    {report && <>
      <Metrics entries={[
        { label: l('Operating costs','تكاليف التشغيل'), value: amount(report.operatingCost) },
        { label: l('Acquisition or lease value in period','قيمة الشراء أو التأجير في الفترة'), value: amount(report.acquisitionCost) },
        { label: l('Total recorded cost','إجمالي التكلفة المسجلة'), value: amount(report.totalRecordedCost) },
        { label: l('Operating cost per km','تكلفة التشغيل لكل كم'), value: report.operatingCostPerKm == null ? '—' : `${amount(report.operatingCostPerKm)} / ${km}` },
      ]} />
      <Block title={`${report.vehicle.code} · ${report.vehicle.name}`} text={`${report.from} → ${report.to}`}>
        <Facts entries={[
          { label: l('Ownership','الملكية'), value: choiceLabel(fleetOwnership, report.vehicle.ownership, locale) },
          { label: l('In service since','في الخدمة منذ'), value: report.vehicle.inServiceDate },
          { label: l('First reading in period','أول قراءة في الفترة'), value: meter(report.firstReading) },
          { label: l('Last reading in period','آخر قراءة في الفترة'), value: meter(report.lastReading) },
          { label: l('Observed distance','المسافة المرصودة'), value: report.observedKilometres == null ? null : `${formattedNumber(report.observedKilometres, locale)} ${km}` },
          { label: l('Active / closed trips with planned departures in period','رحلات نشطة / مغلقة بموعد مغادرة في الفترة'), value: `${report.trips.active} / ${report.trips.closed}` },
        ]} />
        <p className="tr-note">{l('Cost per kilometre uses operating costs and the distance between the readings shown. It requires two readings and positive distance.', 'تُحسب تكلفة الكيلومتر من تكاليف التشغيل والمسافة بين القراءتين المعروضتين. يلزم قراءتان ومسافة موجبة.')}</p>
      </Block>
      <Block title={l('Cost breakdown and source transactions','تفصيل التكاليف ومعاملات المصدر')}>
        {Object.keys(report.byCategory).length > 0 && <Facts entries={Object.entries(report.byCategory).map(([key, value]) => ({ label: categories[key] ?? key, value: amount(value) }))} />}
        {report.entries.length ? <div className="table-wrap"><GridTable gridId="lifecycle-cost-entries"><thead><tr>{[l('Date','التاريخ'),l('Category','الفئة'),l('Source','المصدر'),l('Reference','المرجع'),l('Trip','الرحلة'),l('Net amount','صافي المبلغ')].map(title => <th key={title}>{title}</th>)}
          {canHistory && <th>{l('Actions','الإجراءات')}</th>}</tr></thead>
            <tbody>{report.entries.map(cost => <tr key={cost.id}><td>{cost.incurredOn}</td><td>{categories[cost.category] ?? cost.category}</td>
              <td>{cost.sourceType.replaceAll('_',' ')}</td><td>{cost.reference ?? cost.sourceId}</td><td>{cost.tripReference ?? '—'}</td><td>{amount(cost.amount)}</td>
              {canHistory && <td><RecordHistoryButton base={url} kind="FLEET_COST" id={cost.id} locale={locale}
                timeZone={context.timezone} title={cost.reference ?? report.vehicle.code} className="small-button" /></td>}
            </tr>)}</tbody></GridTable></div>
          : <Empty locale={locale}>{l('No posted vehicle expenses in this period.', 'لا توجد نفقات مركبة مرحّلة في هذه الفترة.')}</Empty>}
      </Block>
    </>}
  </div>
}
