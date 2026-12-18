import { regionalDate } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useRef, useState, type FormEvent } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { BulkExcelImport } from './bulk-excel-import'
import { useCsvImportVisibility } from './csv-import-visibility'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { FuelDepotWorkspace } from './fleet-fuel-depot'
import { FuelConsumptionChart, type FuelConsumptionRange } from './fuel-consumption-chart'
import { downloadGridExcel, GridExcelButton, useGridFeatureAccess } from './grid-advanced-controls'
import { branchNow, fleetError, humanTime, json, nullable, number, text } from './fleet-management-model'
import { formatLocale, formattedNumber, label, money, type Locale } from './transport-model'
import { Block, Empty, Facts, Metrics, SelectField, TextArea, TextField } from './transport-ui'
import { FleetFilters, FleetWorkflow } from './fleet-workbench'

export type FleetBranchProps = { tenantId: string; branchId: string; locale: Locale; permissions: string[] }
type Asset = { id: string; code: string; name: string; kind: string; odometerKm: number | null }
type Driver = { id: string; code: string; name: string }
type Trip = { id: string; reference: string; vehicleId: string; driverId: string | null; helperId: string | null }
type Context = { vehicles: Asset[]; drivers: Driver[]; trips: Trip[]; timezone: string; currency: string; lowEfficiency: number; highEfficiency: number }
type Fill = {
  id: string; vehicleId: string; vehicleCode: string; vehicleName: string; driverName: string | null; tripReference: string | null
  filledAt: string; fuelType: string; fillLevel: string; litres: number; pricePerLitre: number; totalAmount: number
  odometerKm: number; distanceKm: number | null; intervalLitres: number | null; kmPerLitre: number | null; source: string; receiptReference: string | null
  notes: string | null; analysis: string; reviewState: string | null; reviewNotes: string | null
}
type ConsumptionFill = Pick<Fill, 'id' | 'filledAt' | 'litres' | 'fuelType' | 'totalAmount' | 'receiptReference' | 'vehicleCode' | 'tripReference'>
type ConsumptionPage = { rows: ConsumptionFill[]; hasNext: boolean }
type Meter = { id: string; measuredAt: string; kilometres: number; source: string; reference: string | null; notes: string | null }
type ImportReceipt = { id: string; provider: string; statementReference: string; fromDate: string; toDate: string; filename: string; postedCount: number; duplicateCount: number; createdAt: string }
type Editor = { mode: 'fill' | 'import' | 'meter' } | { mode: 'review'; fill: Fill }
type Period = { from: string; to: string; vehicleId: string }

const fuelTypes = [['DIESEL','Diesel','ديزل'],['PETROL','Petrol','بنزين'],['ADBLUE','AdBlue','أدبلو'],['OTHER','Other','أخرى']]
const levels = [['FULL','Full tank','خزان ممتلئ'],['PARTIAL','Partial fill','تعبئة جزئية'],['UNKNOWN','Unknown','غير معروف']]
const sources = [['FUEL_CARD','Fuel card','بطاقة وقود'],['DRIVER_APP','Driver app','تطبيق السائق'],['WORKSHOP','Workshop','الورشة'],['MANUAL_VERIFIED','Manual verified','يدوي موثق']]
const csvColumns = 'vehicle_registration,transaction_at,fuel_type,litres,price_per_litre,odometer_km,receipt_reference,trip_reference,driver_code,fill_level,notes\r\n'
const todayAt = (zone: string) => branchNow(zone).slice(0, 10)

export function daysBefore(day: string, days: number) {
  const date = new Date(`${day}T12:00:00Z`)
  date.setUTCDate(date.getUTCDate() - days)
  return date.toISOString().slice(0, 10)
}

const enumOptions = (values: string[][], locale: Locale) => values.map(([id, en, ar]) => <option key={id} value={id}>{label(locale, en, ar)}</option>)
const assetOptions = (assets: Asset[]) => assets.map(asset => <option key={asset.id} value={asset.id}>{asset.code} · {asset.name}</option>)

function FuelEditor({ editor, context, base, locale, initialVehicleId, onComplete, onCancel }: {
  editor: Editor; context: Context; base: string; locale: Locale; initialVehicleId: string
  onComplete: (message: string) => void; onCancel: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const now = branchNow(context.timezone)
  const assets = editor.mode === 'fill' ? context.vehicles.filter(asset => asset.kind === 'VEHICLE') : context.vehicles
  const [vehicleId, setVehicle] = useState(assets.some(asset => asset.id === initialVehicleId) ? initialVehicleId : assets[0]?.id ?? '')
  const [tripId, setTrip] = useState('')
  const [driverId, setDriver] = useState('')
  const [litres, setLitres] = useState('')
  const [price, setPrice] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const asset = assets.find(item => item.id === vehicleId)
  const trip = context.trips.find(item => item.id === tripId)
  const drivers = trip ? context.drivers.filter(driver => driver.id === trip.driverId || driver.id === trip.helperId) : context.drivers
  const latestReading = <TextField title={l('Latest recorded odometer', 'آخر قراءة للعداد')}
    value={asset?.odometerKm == null ? '' : `${formattedNumber(asset.odometerKm, locale)} ${l('km', 'كم')}`} readOnly />
  const names = {
    fill: l('Record fuel fill', 'تسجيل تعبئة الوقود'), import: l('Import fuel card', 'استيراد كشف بطاقة الوقود'),
    meter: l('Reconcile odometer', 'مطابقة عداد المسافة'), review: l('Review fuel variance', 'مراجعة فرق الوقود'),
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      if (editor.mode === 'import') {
        const receipt = await api<ImportReceipt>(`${base}/imports`, { method: 'POST', body: form })
        onComplete(l(`${receipt.postedCount} posted and ${receipt.duplicateCount} duplicate receipts skipped.`, `تم تسجيل ${receipt.postedCount} وتخطي ${receipt.duplicateCount} إيصالات مكررة.`))
        return
      }
      if (editor.mode === 'review') {
        await api(`${base}/fills/${editor.fill.id}/review`, json('POST', { state: text(form, 'state'), notes: text(form, 'notes') }))
      } else if (editor.mode === 'meter') {
        await api(`${base}/odometers`, json('POST', { vehicleId, measuredAt: text(form, 'measuredAt'),
          previousOdometerKm: number(form, 'previousOdometerKm'), odometerKm: number(form, 'odometerKm'), source: text(form, 'source'),
          reference: text(form, 'reference'), notes: nullable(form, 'notes') }))
      } else {
        await api(`${base}/fills`, json('POST', { vehicleId, tripId: tripId || null, driverId: driverId || null, filledAt: text(form, 'filledAt'),
          fuelType: text(form, 'fuelType'), fillLevel: text(form, 'fillLevel'), litres: Number(litres), pricePerLitre: Number(price),
          odometerKm: number(form, 'odometerKm'), source: text(form, 'source'), receiptReference: nullable(form, 'receiptReference'), notes: nullable(form, 'notes') }))
      }
      onComplete(l('Record saved.', 'تم حفظ السجل.'))
    } catch (failure) {
      setError(fleetError(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={names[editor.mode]} onClose={onCancel} busy={busy}>
    <form onSubmit={save}>
      <div className="tr-grid">
        {(editor.mode === 'fill' || editor.mode === 'meter') &&
          <SelectField searchable={locale} title={editor.mode === 'fill' ? l('Vehicle', 'المركبة') : l('Vehicle or asset', 'المركبة أو الأصل')} value={vehicleId} required onChange={event => {
            setVehicle(event.target.value); setTrip(''); setDriver('')
          }}><option value="">{l('Select vehicle', 'اختر المركبة')}</option>{assetOptions(assets)}</SelectField>
        }
        {editor.mode === 'fill' && <>
          <SelectField searchable={locale} title={l('Trip reference', 'مرجع الرحلة')} value={tripId} onChange={event => { setTrip(event.target.value); setDriver('') }}>
            <option value="">{l('Optional trip', 'رحلة اختيارية')}</option>
            {context.trips.filter(item => item.vehicleId === vehicleId).map(item => <option key={item.id} value={item.id}>{item.reference}</option>)}
          </SelectField>
          <SelectField searchable={locale} title={l('Driver', 'السائق')} value={driverId} onChange={event => setDriver(event.target.value)}>
            <option value="">{trip ? l('Use assigned driver', 'استخدم السائق المعيّن') : l('Optional driver', 'سائق اختياري')}</option>
            {drivers.map(driver => <option key={driver.id} value={driver.id}>{driver.code} · {driver.name}</option>)}
          </SelectField>
          <TextField title={l('Transaction date and time', 'تاريخ ووقت العملية')} type="datetime-local" name="filledAt" defaultValue={now} max={now} required />
          <SelectField title={l('Fuel type', 'نوع الوقود')} name="fuelType">{enumOptions(fuelTypes, locale)}</SelectField>
          <TextField title={l('Quantity (litres)', 'الكمية باللتر')} type="number" min="0.001" max="1000000" step="0.001" value={litres} onChange={event => setLitres(event.target.value)} required />
          <TextField title={l(`Price per litre (${context.currency})`, `سعر اللتر (${context.currency})`)} type="number" min="0" max="100000" step="0.0001" value={price} onChange={event => setPrice(event.target.value)} required />
          <label className="tr-field"><span>{l('Total amount', 'المبلغ الإجمالي')}</span>
            <output className="field" data-readonly>{money(Number(litres) * Number(price), locale, context.currency)}</output>
          </label>
          <TextField title={l('Odometer (km)', 'عداد المسافة (كم)')} type="number" name="odometerKm" min="0" max="100000000" step="1" required />
          <TextField title={l('Fuel source or card provider', 'مصدر الوقود أو مزود البطاقة')} name="source" maxLength={120} required />
          <TextField title={l('Receipt reference', 'مرجع الإيصال')} name="receiptReference" maxLength={120} />
          <SelectField title={l('Fill level', 'مستوى التعبئة')} name="fillLevel" defaultValue="FULL">{enumOptions(levels, locale)}</SelectField>
          {latestReading}
        </>}
        {editor.mode === 'meter' && <>
          <TextField title={l('Previous odometer to verify (optional)', 'قراءة العداد السابقة للتحقق (اختياري)')} type="number" name="previousOdometerKm" min="0" max="100000000" step="1" />
          <TextField title={l('New odometer (km)', 'قراءة العداد الجديدة (كم)')} type="number" name="odometerKm" min="0" max="100000000" step="1" required />
          <TextField title={l('Reading date and time', 'تاريخ ووقت القراءة')} type="datetime-local" name="measuredAt" defaultValue={now} max={now} required />
          <SelectField title={l('Reading source', 'مصدر القراءة')} name="source" defaultValue="MANUAL_VERIFIED">{enumOptions(sources, locale)}</SelectField>
          <TextField title={l('Evidence or reference', 'الدليل أو المرجع')} name="reference" maxLength={180} required />
          {latestReading}
        </>}
        {editor.mode === 'import' && <>
          <TextField title={l('Fuel card provider', 'مزود بطاقة الوقود')} name="provider" maxLength={120} required />
          <TextField title={l('Statement period start', 'بداية فترة الكشف')} type="date" name="from" required />
          <TextField title={l('Statement period end', 'نهاية فترة الكشف')} type="date" name="to" required />
          <TextField title={l('Statement reference', 'مرجع الكشف')} name="reference" maxLength={120} required />
          <TextField title={l('Choose CSV file', 'اختر ملف CSV')} type="file" name="file" accept=".csv,text/csv" required wide />
          <div className="tr-field tr-wide">
            <a className="small-button" href={`data:text/csv;charset=utf-8,${encodeURIComponent(csvColumns)}`} download="tmsOne.ai-fuel-template.csv">{l('Download CSV template', 'تنزيل قالب CSV')}</a>
            <small>{l('Use UTF-8, branch local timestamps (YYYY-MM-DDTHH:mm), and a unique receipt reference per transaction.', 'استخدم UTF-8 وتوقيت الفرع المحلي ومرجع إيصال فريد لكل عملية.')}</small>
          </div>
        </>}
        {editor.mode === 'review' && <>
          <div className="tr-field"><span>{l('Transaction', 'العملية')}</span><strong>{editor.fill.vehicleCode} · {editor.fill.receiptReference ?? editor.fill.source}</strong></div>
          <SelectField title={l('Disposition', 'نتيجة المراجعة')} name="state" defaultValue={editor.fill.reviewState ?? 'INVESTIGATE'}>
            <option value="INVESTIGATE">{l('Investigate', 'يتطلب التحقيق')}</option><option value="ACCEPTED">{l('Verified and accepted', 'تم التحقق والقبول')}</option>
          </SelectField>
        </>}
        {editor.mode !== 'import' && <TextArea title={l('Notes', 'ملاحظات')} name="notes" defaultValue={editor.mode === 'review' ? editor.fill.reviewNotes ?? '' : ''} maxLength={2000} required={editor.mode === 'review'} />}
      </div>
      {error && <p className="tr-error tr-wide" role="alert">{error}</p>}
      <div className="entry-actions">
        <button className="secondary" type="button" disabled={busy} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
        <button className="primary" type="submit" disabled={busy}>{busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save record', 'حفظ السجل')}</button>
      </div>
    </form>
  </EntryDrawer>
}

function FuelExcelImport({ base, locale, initialPeriod, csvVisibility, onClose, onImported }: {
  base: string; locale: Locale; initialPeriod: Period
  csvVisibility: { visible: boolean; onChange: (visible: boolean) => void }
  onClose: () => void; onImported: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [statement, setStatement] = useState({ provider: '', reference: '', from: initialPeriod.from, to: initialPeriod.to })
  const parameters = { ...statement, provider: statement.provider.trim(), reference: statement.reference.trim() }
  return <BulkExcelImport base={base + '/import/excel'} locale={locale}
    title={l('Upload fuel statement from Excel', 'رفع كشف الوقود من Excel')}
    description={l('Review the statement before posting fuel fills and odometer readings.',
      'راجع الكشف قبل ترحيل تعبئات الوقود وقراءات العداد.')}
    parameters={parameters} csvVisibility={csvVisibility}
    canValidate={Boolean(parameters.provider && parameters.reference && parameters.from && parameters.to) && parameters.to >= parameters.from}
    onClose={onClose} onImported={onImported}
    fields={<div className="tr-grid fuel-excel-metadata">
      <TextField title={l('Fuel card provider', 'مزود بطاقة الوقود')} name="provider" maxLength={120} required
        value={statement.provider} onChange={event => setStatement({ ...statement, provider: event.target.value })} />
      <TextField title={l('Statement reference', 'مرجع الكشف')} name="reference" maxLength={120} required
        value={statement.reference} onChange={event => setStatement({ ...statement, reference: event.target.value })} />
      <TextField title={l('Statement period start', 'بداية فترة الكشف')} name="from" type="date" required
        max={statement.to} value={statement.from} onChange={event => setStatement({ ...statement, from: event.target.value })} />
      <TextField title={l('Statement period end', 'نهاية فترة الكشف')} name="to" type="date" required
        min={statement.from} value={statement.to} onChange={event => setStatement({ ...statement, to: event.target.value })} />
      {statement.from && statement.to && statement.to < statement.from && <p className="tr-error tr-wide" role="alert">
        {l('The end date must be on or after the start date.', 'يجب أن يكون تاريخ النهاية في تاريخ البدء أو بعده.')}
      </p>}
    </div>} />
}

export function FuelWorkspace({ tenantId, branchId, locale, permissions }: FleetBranchProps) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [tab, setTab] = useState<'vehicle' | 'depot'>('vehicle')
  const [depotRevision, refreshVehicleFills] = useState(0)
  const base = '/api/v1/tenants/' + tenantId + '/branches/' + branchId + '/fleet-care/fuel'
  return <>
    <nav className="tr-steps fuel-tabs" aria-label={l('Fuel workspace sections', 'أقسام مساحة عمل الوقود')}>
      <button type="button" className="small-button" aria-current={tab === 'vehicle' ? 'page' : undefined}
        onClick={() => setTab('vehicle')}>{l('Vehicle fuel', 'وقود المركبات')}</button>
      <button type="button" className="small-button" aria-current={tab === 'depot' ? 'page' : undefined}
        onClick={() => setTab('depot')}>{l('Tanks and pumps', 'الخزانات والمضخات')}</button>
    </nav>
    <div className="fuel-tab-panel" hidden={tab !== 'vehicle'}>
      <VehicleFuelWorkspace tenantId={tenantId} branchId={branchId} locale={locale} permissions={permissions} depotRevision={depotRevision} />
    </div>
    {tab === 'depot' && <FuelDepotWorkspace base={base} locale={locale} permissions={permissions}
      onPosted={() => refreshVehicleFills(value => value + 1)} />}
  </>
}

function VehicleFuelWorkspace({ tenantId, branchId, locale, permissions, depotRevision }: FleetBranchProps & { depotRevision: number }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const base = `/api/v1/tenants/${tenantId}/branches/${branchId}/fleet-care/fuel`
  const [context, setContext] = useState<Context | null>(null)
  const [fills, setFills] = useState<Fill[]>([])
  const [imports, setImports] = useState<ImportReceipt[]>([])
  const [meters, setMeters] = useState<Meter[]>([])
  const [editing, setEditing] = useState<Editor | null>(null)
  const [excelOpen, setExcelOpen] = useState(false)
  const [showCsv, setShowCsv] = useCsvImportVisibility()
  const [detail, setDetail] = useState<Fill | null>(null)
  const [consumptionDrill, setConsumptionDrill] = useState<FuelConsumptionRange>()
  const [filter, setFilter] = useState<Period | null>(null)
  const [applied, setApplied] = useState<Period | null>(null)
  const [onlyVariance, setOnlyVariance] = useState(false)
  const [history, setHistory] = useState('')
  const [error, setError] = useState('')
  const [message, setMessage] = useState('')
  const [revision, refresh] = useState(0)
  const canCreate = permissions.includes('fleet_care.create')
  const canUpdate = permissions.includes('fleet_care.update')

  useEffect(() => {
    let current = true
    const query = applied ? `?${new URLSearchParams(Object.entries(applied).filter(([, value]) => value))}` : ''
    Promise.all([api<Context>(`${base}/context`), api<Fill[]>(`${base}/fills${query}`), api<ImportReceipt[]>(`${base}/imports`)])
      .then(([next, transactions, statements]) => {
        if (!current) return
        setContext(next); setFills(transactions); setImports(statements); setError('')
        const to = todayAt(next.timezone)
        setFilter(previous => previous ?? { from: daysBefore(to, 29), to, vehicleId: '' })
        setDetail(previous => previous ? transactions.find(row => row.id === previous.id) ?? null : null)
      }).catch(failure => { if (current) setError(fleetError(failure, locale)) })
    return () => { current = false }
  }, [applied, base, locale, revision, depotRevision])

  useEffect(() => {
    if (!history) return
    let current = true
    api<Meter[]>(`${base}/odometers?vehicleId=${encodeURIComponent(history)}`)
      .then(rows => { if (current) setMeters(rows) }).catch(failure => { if (current) setError(fleetError(failure, locale)) })
    return () => { current = false }
  }, [base, history, locale, revision, depotRevision])

  if (!context || !filter) return <Block title={l('Fuel transactions', 'معاملات الوقود')}>
    {error ? <p className="tr-error" role="alert">{error}</p> : <Empty locale={locale}>{l('Loading fuel controls…', 'جارٍ تحميل الوقود…')}</Empty>}
    {error && <button className="secondary" onClick={() => refresh(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>}
  </Block>

  const eligible = fills.filter(row => row.kmPerLitre != null)
  const baselineLitres = eligible.reduce((sum, row) => sum + (row.intervalLitres ?? row.litres), 0)
  const efficiency = baselineLitres > 0 ? eligible.reduce((sum, row) => sum + (row.distanceKm ?? 0), 0) / baselineLitres : null
  const amount = (value: number) => money(value, locale, context.currency)
  const visible = onlyVariance ? fills.filter(fill => fill.analysis === 'VARIANCE') : fills
  const unresolved = fills.filter(fill => fill.analysis === 'VARIANCE' && fill.reviewState !== 'ACCEPTED').length
  const fuelLabel = (options: readonly (readonly string[])[], value: string) => {
    const option = options.find(item => item[0] === value)
    return option ? l(option[1], option[2]) : value
  }
  const sourceName = (fill: Fill) => fill.source === 'OWNED_DEPOT' ? l('Owned fuel pump', 'مضخة وقود داخلية')
    : fuelLabel(sources, fill.source)
  const status = (fill: Fill) => fill.reviewState === 'ACCEPTED' ? l('Accepted', 'مقبول') : fill.reviewState === 'INVESTIGATE' ? l('Investigating', 'قيد التحقيق')
    : fill.analysis === 'VARIANCE' ? l('Variance', 'فرق') : fill.analysis === 'WITHIN_RANGE' ? l('Within range', 'ضمن النطاق') : l('No full-fill baseline', 'لا يوجد أساس تعبئة كاملة')

  return <div className="tr-workspace" lang={locale}>
    <Metrics entries={[
      { label: l('Fuel in period', 'الوقود في الفترة'), value: `${formattedNumber(fills.reduce((sum, item) => sum + item.litres, 0), locale)} ${l('L', 'لتر')}` },
      { label: l('Weighted efficiency', 'الكفاءة المرجحة'), value: efficiency == null ? '—' : `${formattedNumber(efficiency, locale)} ${l('km/L', 'كم/لتر')}` },
      { label: l('Unresolved variances', 'فروق مفتوحة'), value: formattedNumber(unresolved, locale) },
      { label: l('Fuel cost', 'تكلفة الوقود'), value: amount(fills.reduce((sum, item) => sum + item.totalAmount, 0)) },
    ]} />
    <FuelConsumptionChart base={base} vehicleId={applied?.vehicleId} revision={revision} depotRevision={depotRevision} locale={locale}
      onOpenFills={setConsumptionDrill} />
    {consumptionDrill && <FuelConsumptionFillsDrawer base={base} locale={locale} context={context} permissions={permissions}
      range={consumptionDrill} onClose={() => setConsumptionDrill(undefined)} />}
    <Block title={l('Fuel Control & Efficiency workbench', 'لوحة مراقبة الوقود والكفاءة')}
      className="fleet-workbench-register fleet-workbench-register--action-row" actions={<>
      {canCreate && <><button className="primary" onClick={() => setEditing({ mode: 'fill' })} disabled={!context.vehicles.some(asset => asset.kind === 'VEHICLE')}>{l('+ Record fuel fill', '+ تسجيل تعبئة')}</button>
        <button type="button" className="small-button" onClick={() => setExcelOpen(true)}>{l('Excel Upload', 'رفع Excel')}</button>
        {showCsv && <button className="secondary" onClick={() => setEditing({ mode: 'import' })}>
          {l('Import fuel card CSV', 'استيراد كشف الوقود CSV')}
        </button>}</>}
      {canUpdate && <button className="secondary" onClick={() => setEditing({ mode: 'meter' })} disabled={!context.vehicles.length}>{l('Reconcile odometer', 'مطابقة العداد')}</button>}
    </>}>
      <FleetFilters locale={locale} active={Boolean(applied || onlyVariance)}>
        <form className="tr-filters" onSubmit={event => { event.preventDefault(); setApplied(filter) }}>
          <SelectField searchable={locale} title={l('Vehicle filter', 'تصفية المركبة')} value={filter.vehicleId} onChange={event => setFilter({ ...filter, vehicleId: event.target.value })}>
            <option value="">{l('All vehicles', 'كل المركبات')}</option>{assetOptions(context.vehicles.filter(asset => asset.kind === 'VEHICLE'))}
          </SelectField>
          <TextField title={l('From date', 'من تاريخ')} type="date" value={filter.from} onChange={event => setFilter({ ...filter, from: event.target.value })} required />
          <TextField title={l('To date', 'إلى تاريخ')} type="date" value={filter.to} min={filter.from} onChange={event => setFilter({ ...filter, to: event.target.value })} required />
          <button type="submit" className="small-button">{l('Apply filters', 'تطبيق عوامل التصفية')}</button>
          <label><input type="checkbox" checked={onlyVariance} onChange={event => setOnlyVariance(event.target.checked)} /> {l('Variances only', 'الفروق فقط')}</label>
          {applied && <button type="button" className="small-button" onClick={() => {
            const to = todayAt(context.timezone)
            setFilter({ from: daysBefore(to, 29), to, vehicleId: '' })
            setApplied(null)
            setOnlyVariance(false)
          }}>{l('Clear filters', 'مسح عوامل التصفية')}</button>}
        </form>
      </FleetFilters>
      <p className="tr-note">{l(`Efficiency uses consecutive full fills. The review band is ${context.lowEfficiency}–${context.highEfficiency} km/L.`, `تُحسب الكفاءة بين تعبئتين كاملتين متتاليتين. نطاق المراجعة ${context.lowEfficiency}–${context.highEfficiency} كم/لتر.`)}</p>
      {message && <p className="tr-success" role="status">{message}</p>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      {visible.length ? <div className="table-wrap"><GridTable gridId="fuel-transactions"><thead><tr>
        {[l('Reference','المرجع'),l('Vehicle / trip','المركبة / الرحلة'),l('Litres / amount','اللترات / المبلغ'),l('Odometer / km per litre','العداد / كم لكل لتر'),l('Source','المصدر'),l('Analysis','التحليل'),l('Actions','الإجراءات')].map(title => <th key={title}>{title}</th>)}
      </tr></thead><tbody>{visible.map(fill => <tr key={fill.id}>
        <td><bdi>{fill.receiptReference ?? '—'}</bdi><small className="fleet-row-subtitle">{humanTime(fill.filledAt, locale, context.timezone)}</small></td>
        <td><bdi>{fill.vehicleCode}</bdi><small className="fleet-row-subtitle"><bdi>{fill.tripReference ?? '—'}</bdi></small></td>
        <td>{formattedNumber(fill.litres, locale)} {l('L', 'لتر')}<small className="fleet-row-subtitle">{amount(fill.totalAmount)}</small></td>
        <td>{formattedNumber(fill.odometerKm, locale)} {l('km', 'كم')}<small className="fleet-row-subtitle">{fill.kmPerLitre == null ? '—' : `${formattedNumber(fill.kmPerLitre, locale)} ${l('km/L', 'كم/لتر')}`}</small></td>
        <td>{sourceName(fill)}</td>
        <td><span className="tr-status wp-state" data-wp-state={fill.reviewState === 'ACCEPTED' ? 'APPROVED' : fill.analysis === 'VARIANCE' ? 'WAITING_PARTS' : 'OPEN'}>{status(fill)}</span></td>
        <td><div className="tr-actions"><button className="small-button" onClick={() => setDetail(fill)}>{l('View','عرض')}</button>
          {canUpdate && fill.analysis === 'VARIANCE' && <button className="small-button" onClick={() => setEditing({ mode: 'review', fill })}>{l('Review','مراجعة')}</button>}</div></td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale} />}
    </Block>
    {excelOpen && canCreate && <FuelExcelImport base={base} locale={locale} initialPeriod={applied ?? filter}
      csvVisibility={{ visible: showCsv, onChange: setShowCsv }} onClose={() => setExcelOpen(false)} onImported={() => {
        setMessage(l('Fuel statement posted. Review it in Fuel card statements.', 'تم ترحيل كشف الوقود. راجعه في قائمة كشوف بطاقات الوقود.'))
        refresh(previous => previous + 1)
      }} />}
    {editing && <FuelEditor key={editing.mode === 'review' ? editing.fill.id : editing.mode} editor={editing} context={context} base={base} locale={locale}
      initialVehicleId={filter.vehicleId} onCancel={() => setEditing(null)} onComplete={value => { setEditing(null); setMessage(value); refresh(previous => previous + 1) }} />}
    {detail && <EntryDrawer title={l('Fuel transaction details','تفاصيل معاملة الوقود')}
      description={detail.receiptReference ?? detail.vehicleCode} onClose={() => setDetail(null)} wide>
      <FuelFillDetails base={base} locale={locale} fill={detail} context={context} permissions={permissions} />
    </EntryDrawer>}
    <FleetWorkflow title={l('Fuel reconciliation workflow', 'سير عمل مطابقة الوقود')}
      description={l('Record a fill or import a fuel-card statement. Match the odometer reading and review variances before accepting the transaction.',
        'سجّل تعبئة أو استورد كشف بطاقة الوقود. طابق قراءة العداد وراجع الفروق قبل قبول المعاملة.')}
      insight={<Block title={l('Fuel anomaly watch', 'مراقبة فروق الوقود')}>
        <p>{formattedNumber(unresolved, locale)} {l('transactions have a variance awaiting resolution in the selected period.',
          'معاملات تتضمن فرقًا في انتظار المعالجة خلال الفترة المحددة.')}</p>
        <button type="button" className="secondary" onClick={() => { setOnlyVariance(true); window.scrollTo(0, 0) }}>
          {l('Review fuel variances', 'مراجعة فروق الوقود')}
        </button>
      </Block>} />
    <Block title={l('Fuel card statements','كشوف بطاقات الوقود')}>
      {imports.length ? <div className="table-wrap"><GridTable gridId="fuel-import-history"><thead><tr>{[l('Provider / statement','المزود / الكشف'),l('Period','الفترة'),l('File','الملف'),l('Posted','مرحّل'),l('Duplicates','مكرر')].map(title => <th key={title}>{title}</th>)}
        {permissions.includes('audit.history') && <th>{l('Actions','الإجراءات')}</th>}</tr></thead>
        <tbody>{imports.map(item => <tr key={item.id}><td>{item.provider} · <b>{item.statementReference}</b></td><td>{item.fromDate} → {item.toDate}</td><td>{item.filename}</td><td>{item.postedCount}</td><td>{item.duplicateCount}</td>
          {permissions.includes('audit.history') && <td><RecordHistoryButton base={base} kind="FUEL_IMPORT" id={item.id} locale={locale}
            timeZone={context.timezone} title={item.statementReference} /></td>}
        </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{l('No statements imported yet.','لا توجد كشوف مستوردة بعد.')}</Empty>}
    </Block>
    <Block title={l('Odometer history','سجل عداد المسافة')}>
      <SelectField searchable={locale} title={l('Select asset','اختر الأصل')} value={history} onChange={event => { setMeters([]); setHistory(event.target.value) }}>
        <option value="">{l('Choose vehicle or trailer','اختر المركبة أو المقطورة')}</option>{assetOptions(context.vehicles)}
      </SelectField>
      {history && (meters.length ? <div className="table-wrap"><GridTable gridId="odometer-history"><thead><tr>{[l('Reading time','وقت القراءة'),l('Odometer (km)','عداد المسافة (كم)'),l('Source','المصدر'),l('Reference','المرجع')].map(title => <th key={title}>{title}</th>)}
        {permissions.includes('audit.history') && <th>{l('Actions','الإجراءات')}</th>}</tr></thead>
        <tbody>{meters.map(item => <tr key={item.id}>
          <td>{humanTime(item.measuredAt,locale,context.timezone)}</td><td>{formattedNumber(item.kilometres,locale)}</td>
          <td>{item.source.replaceAll('_',' ')}</td><td>{item.reference ?? item.notes ?? '—'}</td>
          {permissions.includes('audit.history') && <td><RecordHistoryButton base={base} kind="FLEET_ODOMETER" id={item.id}
            locale={locale} timeZone={context.timezone} title={item.reference ?? l('Odometer reading','قراءة عداد المسافة')}
            className="small-button" /></td>}
        </tr>)}</tbody></GridTable></div> : <Empty locale={locale} />)}
    </Block>
  </div>
}

function FuelConsumptionFillsDrawer({ base, context, locale, permissions, range, onClose }: {
  base: string; context: Context; locale: Locale; permissions: string[]; range: FuelConsumptionRange; onClose: () => void
}) {
  const t = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const { excelExport } = useGridFeatureAccess()
  const [page, setPage] = useState(1)
  const [list, setList] = useState<{ page: number; data?: ConsumptionPage; error?: unknown }>()
  const [selected, setSelected] = useState<ConsumptionFill>()
  const [detail, setDetail] = useState<{ id: string; fill?: Fill; error?: unknown }>()
  const content = useRef<HTMLDivElement>(null)
  const backToList = useRef<HTMLButtonElement>(null)
  const format = formatLocale(locale)
  const dates = regionalDate(format, { dateStyle: 'medium', calendar: 'gregory', timeZone: 'UTC' })
  const numbers = new Intl.NumberFormat(format, { maximumFractionDigits: 3 })
  const listResult = list?.page === page ? list : undefined
  const detailResult = selected && detail?.id === selected.id ? detail : undefined
  const rows = listResult?.data?.rows ?? []
  const vehicle = context.vehicles.find(asset => asset.id === range.vehicleId)
  const selection = dates.formatRange(new Date(range.from + 'T00:00:00Z'), new Date(range.to + 'T00:00:00Z'))
  const description = range.vehicleId
    ? [selection, vehicle?.code ?? range.vehicleId].join(' · ')
    : [selection, t('All vehicles', 'كل المركبات', 'Tous les véhicules')].join(' · ')
  const rangeParams = new URLSearchParams({ from: range.from, to: range.to })
  if (range.vehicleId) rangeParams.set('vehicleId', range.vehicleId)
  const rangeQuery = rangeParams.toString()

  useEffect(() => {
    const controller = new AbortController()
    api<ConsumptionPage>(`${base}/consumption/fills?${rangeQuery}&page=${page}`, { signal: controller.signal })
      .then(data => { if (!controller.signal.aborted) setList({ page, data }) })
      .catch((error: unknown) => { if (!controller.signal.aborted) setList({ page, error }) })
    return () => controller.abort()
  }, [base, rangeQuery, page])

  useEffect(() => {
    if (!selected) return
    backToList.current?.focus({ preventScroll: true })
    const controller = new AbortController()
    const id = selected.id
    api<Fill>(base + '/fills/' + id, { signal: controller.signal })
      .then(fill => { if (!controller.signal.aborted) setDetail({ id, fill }) })
      .catch((error: unknown) => { if (!controller.signal.aborted) setDetail({ id, error }) })
    return () => controller.abort()
  }, [base, selected])

  function openList() {
    const id = selected?.id
    setSelected(undefined)
    if (id) requestAnimationFrame(() => content.current?.querySelector<HTMLButtonElement>(
      `button[data-fuel-fill-record="${CSS.escape(id)}"]`)?.focus({ preventScroll: true }))
  }

  return <EntryDrawer title={selected ? t('Fuel transaction details', 'تفاصيل معاملة الوقود', 'Détails de la transaction de carburant')
    : t('Fuel fills', 'تعبئات الوقود', 'Pleins de carburant')} description={description} wide className="fuel-consumption-fills"
    closeLabel={t('Close fuel fills', 'إغلاق تعبئات الوقود', 'Fermer les pleins de carburant')} onClose={onClose}>
    <div ref={content} data-fuel-drill-from={range.from} data-fuel-drill-to={range.to} data-fuel-drill-vehicle={range.vehicleId ?? ''}>
      {selected ? <>
        <button ref={backToList} type="button" className="secondary" onClick={openList}>
          {t('Back to fuel fills', 'العودة إلى تعبئات الوقود', 'Retour aux pleins')}
        </button>
        {selected.receiptReference && <p className="tr-note"><bdi>{selected.receiptReference}</bdi></p>}
        {detailResult?.fill ? <FuelFillDetails base={base} context={context} locale={locale}
          permissions={permissions} fill={detailResult.fill} />
          : detailResult?.error ? <p className="tr-error" role="alert">{fleetError(detailResult.error, locale)}</p>
          : <Empty locale={locale}>{t('Loading fuel fill…', 'جارٍ تحميل تعبئة الوقود…', 'Chargement du plein…')}</Empty>}
      </> : <>
        {excelExport && <GridExcelButton locale={locale} count={rows.length} onExport={() => downloadGridExcel(
          `${base}/consumption/fills.xlsx?${rangeQuery}&locale=${locale}`, `tmsOne.ai-fuel-fills-${range.from}-${range.to}.xlsx`)} />}
        {!listResult ? <Empty locale={locale}>{t('Loading fuel fills…', 'جارٍ تحميل تعبئات الوقود…', 'Chargement des pleins…')}</Empty>
          : listResult.error ? <p className="tr-error" role="alert">{fleetError(listResult.error, locale)}</p>
          : !rows.length ? <Empty locale={locale}>{t('No fuel fills recorded for this selection.',
            'لا توجد تعبئات وقود مسجلة لهذا التحديد.', 'Aucun plein enregistré pour cette sélection.')}</Empty>
          : <div className="table-scroll"><table>
            <thead><tr>{[
              t('Reference', 'المرجع', 'Référence'), t('Vehicle / trip', 'المركبة / الرحلة', 'Véhicule / trajet'),
              t('Recorded at', 'وقت التسجيل', 'Date de saisie'), t('Litres / amount', 'اللترات / المبلغ', 'Litres / montant'),
            ].map(title => <th key={title} scope="col">{title}</th>)}</tr></thead>
            <tbody>{rows.map(fill => <tr key={fill.id} data-fuel-fill-id={fill.id}>
              <td><button type="button" className="text-button" data-fuel-fill-record={fill.id} onClick={() => setSelected(fill)}>
                <bdi>{fill.receiptReference || t('View fuel fill', 'عرض تعبئة الوقود', 'Voir le plein')}</bdi>
              </button></td>
              <td><bdi>{fill.vehicleCode}</bdi><small className="fleet-row-subtitle"><bdi>{fill.tripReference ?? '—'}</bdi></small></td>
              <td>{humanTime(fill.filledAt, locale, context.timezone)}</td>
              <td>{numbers.format(fill.litres)} {t('L', 'لتر', 'L')}
                <small className="fleet-row-subtitle">{money(fill.totalAmount, locale, context.currency)}</small></td>
            </tr>)}</tbody>
          </table></div>}
        {listResult?.data && (page > 1 || listResult.data.hasNext) && <div className="tr-actions">
          <button type="button" className="small-button" disabled={page === 1} onClick={() => setPage(page - 1)}>
            {t('Previous page', 'الصفحة السابقة', 'Page précédente')}
          </button>
          <span>{t('Page', 'صفحة', 'Page')} {numbers.format(page)}</span>
          <button type="button" className="small-button" disabled={!listResult.data.hasNext} onClick={() => setPage(page + 1)}>
            {t('Next page', 'الصفحة التالية', 'Page suivante')}
          </button>
        </div>}
      </>}
    </div>
  </EntryDrawer>
}

function FuelFillDetails({ base, locale, fill, context, permissions }: {
  base: string; locale: Locale; fill: Fill; context: Context; permissions: string[]
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const option = fuelTypes.find(item => item[0] === fill.fuelType)
  const fuel = option ? l(option[1], option[2]) : fill.fuelType
  return <Block title={l('Fill details', 'تفاصيل التعبئة')} actions={
    <RecordHistoryButton base={base} kind="FUEL_FILL" id={fill.id} locale={locale}
      enabled={permissions.includes('audit.history')} timeZone={context.timezone} title={fill.receiptReference ?? fill.vehicleCode} />
  }>
    <Facts entries={[
      { label: l('Vehicle','المركبة'), value: `${fill.vehicleCode} · ${fill.vehicleName}` }, { label: l('Driver','السائق'), value: fill.driverName },
      { label: l('Fuel','الوقود'), value: `${fuel} · ${money(fill.pricePerLitre, locale, context.currency)}/L` },
      { label: l('Full-to-full distance','المسافة بين التعبئتين الكاملتين'), value: fill.distanceKm == null ? null : `${formattedNumber(fill.distanceKm,locale)} km` },
      { label: l('Fuel used in interval','الوقود المستخدم خلال الفترة'), value: fill.intervalLitres == null ? null : `${formattedNumber(fill.intervalLitres,locale)} L` },
      { label: l('Notes','ملاحظات'), value: fill.notes }, { label: l('Review notes','ملاحظات المراجعة'), value: fill.reviewNotes },
    ]} />
  </Block>
}
