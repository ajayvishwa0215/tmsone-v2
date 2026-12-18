import { useState, type FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { branchNow, json, nullable, number, text } from './fleet-management-model'
import { label, type Locale } from './transport-model'
import { SelectField, TextArea, TextField } from './transport-ui'
import { depotActions, depotError, depotFuelTypes, depotNumber } from './fleet-fuel-depot-model'
import type { DepotEditor, DepotLookups, DepotWorkspaceData } from './fleet-fuel-depot-model'

type Props = { base: string; locale: Locale; editor: DepotEditor; data: DepotWorkspaceData; lookups: DepotLookups | null
  close: () => void; saved: (activity: boolean) => void }

const litreStep = '0.001'
const maxLitres = '999999999.999'
const maxMeter = '999999999999.999'

export function FuelDepotForm({ base, locale, editor, data, lookups, close, saved }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [requestId] = useState(() => editor.kind === 'activity' ? window.crypto.randomUUID() : '')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [vehicleId, setVehicleId] = useState('')
  const [tripId, setTripId] = useState('')
  const [driverId, setDriverId] = useState('')
  const [meter, setMeter] = useState('')
  const tank = editor.kind === 'tank' || editor.kind === 'activity' ? editor.tank : undefined
  const pump = editor.kind === 'pump' || editor.kind === 'activity' ? editor.pump : undefined
  const activity = editor.kind === 'activity' ? editor.activity : undefined
  const issue = activity === 'ISSUE'
  const vehicles = lookups?.vehicles.filter(asset => asset.kind === 'VEHICLE') ?? []
  const vehicle = vehicles.find(asset => asset.id === vehicleId)
  const trips = lookups?.trips.filter(trip => trip.vehicleId === vehicleId) ?? []
  const trip = trips.find(trip => trip.id === tripId)
  const drivers = lookups?.drivers.filter(driver => !trip || driver.id === trip.driverId || driver.id === trip.helperId) ?? []
  const measured = pump && meter ? Math.round((Number(meter) - pump.meterLitres) * 1000) / 1000 : null
  const invalidIssue = issue && (measured == null || measured <= 0 || measured > (tank?.stockLitres ?? 0) || measured > 1000000)
  const now = branchNow(data.timezone)
  const title = activity ? depotActions[activity][locale === 'ar' ? 1 : 0] : editor.kind === 'tank'
    ? tank ? l('Edit fuel tank', 'تعديل خزان الوقود') : l('Add fuel tank', 'إضافة خزان وقود')
    : pump ? l('Edit fuel pump', 'تعديل مضخة الوقود') : l('Add fuel pump', 'إضافة مضخة وقود')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || invalidIssue) return
    const form = new FormData(event.currentTarget)
    let path: string
    let method = 'POST'
    let payload: unknown
    if (editor.kind === 'tank') {
      const settings = { name: text(form, 'name'), location: nullable(form, 'location'), capacityLitres: number(form, 'capacityLitres') }
      path = '/tanks'
      if (editor.tank) {
        path += '/' + editor.tank.id
        method = 'PUT'
        payload = { ...settings, version: editor.tank.version, active: text(form, 'state') === 'ACTIVE' }
      } else payload = { ...settings, code: text(form, 'code'), fuelType: text(form, 'fuelType') }
    } else if (editor.kind === 'pump') {
      path = '/pumps'
      if (editor.pump) {
        path += '/' + editor.pump.id
        method = 'PUT'
        payload = { name: text(form, 'name'), version: editor.pump.version, active: text(form, 'state') === 'ACTIVE' }
      } else payload = { name: text(form, 'name'), code: text(form, 'code'), tankId: text(form, 'tankId'),
        meterLitres: number(form, 'openingMeter') }
    } else {
      path = '/events'
      const action = editor.activity
      payload = {
        requestId, eventType: action, tankId: editor.tank.id, pumpId: editor.pump?.id,
        occurredAt: text(form, 'occurredAt'), reference: text(form, 'reference'), notes: nullable(form, 'notes'),
        receiptLitres: number(form, 'receiptLitres'), unitPrice: number(form, 'unitPrice'),
        expectedStock: action === 'STOCK_RECONCILIATION' ? editor.tank.stockLitres : undefined, observedStock: number(form, 'observedStock'),
        expectedMeter: editor.pump?.meterLitres, meterReading: number(form, 'meterReading'),
        vehicleId: vehicleId || undefined, tripId: tripId || undefined, driverId: driverId || undefined,
        odometerKm: number(form, 'odometerKm'), fillLevel: nullable(form, 'fillLevel'),
      }
    }
    setError('')
    setBusy(true)
    try {
      await api(base + path, json(method, payload))
      saved(editor.kind === 'activity')
    } catch (failure) {
      setError(depotError(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  function status(active: boolean) {
    return <SelectField title={l('Status', 'الحالة')} name="state" defaultValue={active ? 'ACTIVE' : 'INACTIVE'}>
      <option value="ACTIVE">{l('Active', 'نشط')}</option><option value="INACTIVE">{l('Inactive', 'معطّل')}</option>
    </SelectField>
  }

  return <EntryDrawer title={title} busy={busy} onClose={close} wide>
    <form onSubmit={submit} aria-busy={busy}>
      <fieldset className="tr-grid fleet-fieldset" disabled={busy}>
        {editor.kind === 'tank' && <>
          <TextField title={l('Tank code', 'رمز الخزان')} name="code" maxLength={40} defaultValue={tank?.code} required readOnly={!!tank} />
          <TextField title={l('Tank name', 'اسم الخزان')} name="name" maxLength={180} defaultValue={tank?.name} required />
          <TextField title={l('Location', 'الموقع')} name="location" maxLength={180} defaultValue={tank?.location ?? ''} />
          {tank ? <TextField title={l('Fuel type', 'نوع الوقود')} value={depotFuelTypes[tank.fuelType][locale === 'ar' ? 1 : 0]} readOnly />
            : <SelectField title={l('Fuel type', 'نوع الوقود')} name="fuelType">
              {Object.entries(depotFuelTypes).map(([value, names]) => <option key={value} value={value}>{names[locale === 'ar' ? 1 : 0]}</option>)}
            </SelectField>}
          <TextField title={l('Capacity (L)', 'السعة (لتر)')} name="capacityLitres" type="number"
            min={Math.max(tank?.stockLitres ?? 0, 0.001)} max={maxLitres} step={litreStep} defaultValue={tank?.capacityLitres} required />
          {tank && status(tank.active)}
        </>}
        {editor.kind === 'pump' && <>
          <TextField title={l('Pump code', 'رمز المضخة')} name="code" maxLength={40} defaultValue={pump?.code} required readOnly={!!pump} />
          <TextField title={l('Pump name', 'اسم المضخة')} name="name" maxLength={180} defaultValue={pump?.name} required />
          {pump ? <TextField title={l('Linked tank', 'الخزان المرتبط')} value={data.tanks.find(item => item.id === pump.tankId)?.code ?? '—'} readOnly />
            : <SelectField title={l('Linked tank', 'الخزان المرتبط')} name="tankId" defaultValue="" required>
              <option value="">{l('Select tank', 'اختر الخزان')}</option>
              {data.tanks.filter(item => item.active).map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
            </SelectField>}
          {pump ? <TextField title={l('Current meter (L)', 'قراءة العداد الحالية (لتر)')} value={depotNumber(pump.meterLitres, locale)} readOnly />
            : <TextField title={l('Opening meter (L)', 'قراءة العداد الافتتاحية (لتر)')} name="openingMeter" type="number"
              min="0" max={maxMeter} step={litreStep} required />}
          {pump && status(pump.active)}
        </>}
        {editor.kind === 'activity' && <>
          <TextField title={l('Tank', 'الخزان')} value={editor.tank.code + ' · ' + editor.tank.name} readOnly />
          {pump && <TextField title={l('Pump', 'المضخة')} value={pump.code + ' · ' + pump.name} readOnly />}
          <TextField title={l('Recorded stock (L)', 'المخزون المسجل (لتر)')} value={depotNumber(editor.tank.stockLitres, locale)} readOnly />
          <TextField title={l('Reference', 'المرجع')} name="reference" maxLength={100} required />
          <TextField title={l('Transaction date and time', 'تاريخ ووقت المعاملة')} name="occurredAt" type="datetime-local"
            max={now} defaultValue={now} required />
          {activity === 'RECEIPT' && <>
            <TextField title={l('Litres received', 'اللترات المستلمة')} name="receiptLitres" type="number"
              min={litreStep} step={litreStep} max={maxLitres} required />
            <TextField title={l('Unit cost', 'تكلفة اللتر') + ' (' + data.currency + ')'} name="unitPrice" type="number"
              min="0" max="100000" step="0.0001" required />
          </>}
          {activity === 'STOCK_RECONCILIATION' && <TextField title={l('Measured stock (L)', 'المخزون المقاس (لتر)')}
            name="observedStock" type="number" min="0" max={editor.tank.capacityLitres} step={litreStep} required />}
          {pump && <>
            <TextField title={l('Previous meter (L)', 'قراءة العداد السابقة (لتر)')} value={depotNumber(pump.meterLitres, locale)} readOnly />
            <TextField title={issue ? l('Meter after dispensing (L)', 'قراءة العداد بعد الصرف (لتر)') : l('Verified meter (L)', 'قراءة العداد المتحققة (لتر)')}
              name="meterReading" type="number" min={pump.meterLitres} max={maxMeter} step={litreStep} required
              value={meter} onChange={event => setMeter(event.target.value)} />
          </>}
          {issue && <>
            <TextField title={l('Litres dispensed', 'اللترات المصروفة')} value={depotNumber(measured, locale)} readOnly />
            <TextField title={l('Stock value per litre', 'قيمة المخزون للتر') + ' (' + data.currency + ')'}
              value={depotNumber(editor.tank.averageUnitCost, locale, 4)} readOnly />
            <SelectField searchable={locale} title={l('Vehicle', 'المركبة')} value={vehicleId} required onChange={event => {
              setVehicleId(event.target.value); setTripId(''); setDriverId('')
            }}>
              <option value="">{l('Select powered vehicle', 'اختر مركبة بمحرك')}</option>
              {vehicles.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
            </SelectField>
            <SelectField searchable={locale} title={l('Trip', 'الرحلة')} value={tripId} onChange={event => { setTripId(event.target.value); setDriverId('') }} disabled={!vehicleId}>
              <option value="">{l('No trip', 'دون رحلة')}</option>{trips.map(item => <option key={item.id} value={item.id}>{item.reference}</option>)}
            </SelectField>
            <SelectField searchable={locale} title={l('Driver', 'السائق')} value={driverId} onChange={event => setDriverId(event.target.value)} disabled={!vehicleId}>
              <option value="">{trip ? l('Assigned trip driver', 'سائق الرحلة المعين') : l('No driver recorded', 'دون تسجيل سائق')}</option>
              {drivers.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
            </SelectField>
            <TextField key={vehicleId} title={l('Vehicle odometer (km)', 'عداد مسافة المركبة (كم)')} name="odometerKm" type="number"
              min="0" max="100000000" step="1" defaultValue={vehicle?.odometerKm ?? ''} required />
            <SelectField title={l('Vehicle fill level', 'مستوى التعبئة بالمركبة')} name="fillLevel" defaultValue="UNKNOWN">
              <option value="UNKNOWN">{l('Unknown', 'غير معروف')}</option>
              <option value="PARTIAL">{l('Partial fill', 'تعبئة جزئية')}</option>
              <option value="FULL">{l('Full tank', 'تعبئة كاملة')}</option>
            </SelectField>
            {measured != null && invalidIssue && <p className="tr-note tr-wide" role="status">
              {l('Meter increase must be positive and within the available tank stock and per-fill limit.',
                'يجب أن تكون زيادة العداد موجبة وألا تتجاوز المخزون المتاح أو حد التعبئة الواحدة.')}
            </p>}
          </>}
          <TextArea title={activity === 'STOCK_RECONCILIATION' || activity === 'METER_RECONCILIATION'
            ? l('Reconciliation reason', 'سبب التسوية') : l('Notes', 'ملاحظات')} name="notes" maxLength={2000}
            required={activity === 'STOCK_RECONCILIATION' || activity === 'METER_RECONCILIATION'} />
        </>}
      </fieldset>
      {error && <p role="alert" className="tr-error">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" onClick={close} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy || invalidIssue}>{busy ? l('Saving…', 'جارٍ الحفظ…')
          : activity ? l('Post activity', 'ترحيل الحركة') : l('Save record', 'حفظ السجل')}</button>
      </div>
    </form>
  </EntryDrawer>
}
