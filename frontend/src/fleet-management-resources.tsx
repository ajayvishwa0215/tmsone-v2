import { workspaceCountry } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useRef, useState, type ChangeEvent, type FormEvent, type ReactNode } from 'react'
import { api } from './api'
import { formatLocale, choiceLabel, equipmentOptions, formattedNumber, label, money, statuses } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, Metrics, SelectField, TextArea, TextField, choices } from './transport-ui'
import {
  branchNow, dateField, fleetClasses, fleetError, fleetKinds, fleetOwnership, fleetPay, fleetReadiness,
  fleetReasons, fleetStateLabel, fleetStates, humanTime, json, nullable, number, text,
} from './fleet-management-model'
import type { FleetContext, FleetResource, FleetResourceDetail } from './fleet-management-model'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory, RecordHistoryButton } from './record-history'
import { FleetFilters, FleetWorkflow } from './fleet-workbench'
import { FleetPerformanceDrawer } from './fleet-performance'
import { VehiclePhotos } from './vehicle-photos'
import { DriverAvailabilityCalendar } from './driver-availability-calendar'

type Task = { kind: 'add' | 'edit' | 'availability' | 'calendar' | 'lifecycle' | 'performance'; id?: string } | null
type Shared = { base: string; locale: Locale; context: FleetContext; onSaved: (id: string) => void; onCancel: () => void }

const fuels = [
  {value:'DIESEL',en:'Diesel',ar:'ديزل'}, {value:'PETROL',en:'Petrol',ar:'بنزين'},
  {value:'ELECTRIC',en:'Electric',ar:'كهربائي'}, {value:'HYBRID',en:'Hybrid',ar:'هجين'},
  {value:'CNG',en:'Natural gas',ar:'غاز طبيعي'}, {value:'OTHER',en:'Other',ar:'أخرى'},
]
const licenceClasses = [
  {value:'LIGHT',en:'Light vehicle',ar:'مركبة خفيفة'}, {value:'HEAVY',en:'Heavy vehicle',ar:'مركبة ثقيلة'},
  {value:'OTHER',en:'Other',ar:'أخرى'},
]
const assetMeasures = [
  {key:'cargoVolumeCbm', en:'Cargo volume (m³)', ar:'حجم الحمولة (م³)', min:.001, max:99999.999, step:.001},
  {key:'heightM', en:'Overall height (m)', ar:'الارتفاع الكلي (م)', min:.5, max:10, step:.01},
  {key:'widthM', en:'Overall width (m)', ar:'العرض الكلي (م)', min:.5, max:8, step:.01},
  {key:'lengthM', en:'Overall length (m)', ar:'الطول الكلي (م)', min:1, max:40, step:.01},
  {key:'grossTonnes', en:'Gross loaded weight (t)', ar:'الوزن الإجمالي مع الحمولة (طن)', min:1, max:100, step:.01},
  {key:'maxAxleTonnes', en:'Maximum axle load (t)', ar:'أقصى حمل على المحور (طن)', min:.5, max:40, step:.01},
  {key:'axles', en:'Number of axles', ar:'عدد المحاور', min:2, max:20, step:1},
  {key:'insideLengthCm', en:'Interior length (cm)', ar:'الطول الداخلي (سم)', min:1, max:1700, step:1},
  {key:'insideWidthCm', en:'Interior width (cm)', ar:'العرض الداخلي (سم)', min:1, max:300, step:1},
  {key:'insideHeightCm', en:'Interior height (cm)', ar:'الارتفاع الداخلي (سم)', min:1, max:380, step:1},
  {key:'doorWidthCm', en:'Loading door width (cm)', ar:'عرض باب التحميل (سم)', min:1, max:300, step:1},
  {key:'doorHeightCm', en:'Loading door height (cm)', ar:'ارتفاع باب التحميل (سم)', min:1, max:380, step:1},
] as const

export function FleetBadge({ value, locale }: { value: string; locale: Locale }) {
  return <span className="tr-status fleet-badge" data-status={value}>{fleetStateLabel(value, locale)}</span>
}

export function FleetPicker({ items, locale, title, ...props }: {
  items: FleetResource[]; locale: Locale; title?: string; name?: string; value?: string; defaultValue?: string; disabled?: boolean
  onChange?: (event: ChangeEvent<HTMLSelectElement>) => void
}) {
  return <SelectField searchable={locale} {...props} required title={title ?? label(locale, 'Driver or vehicle', 'السائق أو المركبة')}>
    <option value="">{label(locale, 'Choose a resource', 'اختر موردًا')}</option>
    {items.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name} · {choiceLabel(fleetKinds, item.kind, locale)}</option>)}
  </SelectField>
}

function FleetEdit({ base, context, locale, resource, driver, onSaved, onCancel, canHistory }: Shared & {
  resource?: FleetResource; driver: boolean; canHistory: boolean
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [kind, setKind] = useState(resource?.kind === 'TRAILER' ? 'TRAILER' : 'VEHICLE')
  const [vehicles, setVehicles] = useState<FleetResource[]>()
  const [vehiclesFailed, setVehiclesFailed] = useState(false)
  useEffect(() => {
    if (!driver) return
    const abort=new AbortController()
    api<FleetResource[]>(base+'/resources?kind=VEHICLE',{signal:abort.signal}).then(setVehicles)
      .catch(()=>{if(!abort.signal.aborted)setVehiclesFailed(true)})
    return ()=>abort.abort()
  },[base,driver])
  const editing = !!resource
  const heading = driver ? editing ? l('Edit driver', 'تعديل السائق') : l('Add driver / resource', 'إضافة سائق أو مورد')
    : editing ? l('Edit vehicle', 'تعديل المركبة') : l('Add vehicle', 'إضافة مركبة')
  const endpoint = base + (driver ? '/drivers' : '/assets') + (resource ? '/' + resource.id : '')
  const branch = context.code + ' · ' + (locale === 'ar' && context.nameAr ? context.nameAr : context.name)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving) return
    const f = new FormData(event.currentTarget)
    const common = { code: text(f, 'code'), name: text(f, 'name'), expiryDate: nullable(f, 'expiryDate'), notes: nullable(f, 'notes') }
    const payload = driver ? {
      ...common, licenseNumber: text(f, 'licenseNumber'), qualification: nullable(f, 'qualification'), phone: nullable(f, 'phone'),
      email: nullable(f, 'email'), medicalExpiry: nullable(f, 'medicalExpiry'), payBasis: text(f, 'payBasis'), payRate: number(f, 'payRate'),
      emergencyContact: nullable(f, 'emergencyContact'),
      profile:{ licenseClass:nullable(f,'licenseClass'),shiftStart:nullable(f,'shiftStart'),shiftEnd:nullable(f,'shiftEnd'),
        defaultVehicleId:vehicles?nullable(f,'defaultVehicleId'):resource?.defaultVehicleId ?? null },
    } : {
      ...common, kind, vehicleClass: text(f, 'vehicleClass'), ownership: text(f, 'ownership'), equipment: text(f, 'equipment'),
      vin: nullable(f, 'vin'), configuration: nullable(f, 'configuration'), capacityTonnes: number(f, 'capacityTonnes'),
      capacityPallets: number(f, 'capacityPallets'), tyreCount: number(f, 'tyreCount'), inServiceDate: nullable(f, 'inServiceDate'),
      acquisitionCost: number(f, 'acquisitionCost'), odometerKm: editing ? null : number(f, 'odometerKm'), insuranceExpiry: nullable(f, 'insuranceExpiry'),
      registration: {
        make: nullable(f, 'make'), model: nullable(f, 'model'), engineNumber: nullable(f, 'engineNumber'),
        country: nullable(f, 'country')?.toUpperCase() ?? null, state: nullable(f, 'state'),
        accountReference: nullable(f, 'accountReference'), insurancePolicy: nullable(f, 'insurancePolicy'),
        depreciationPct: number(f, 'depreciationPct'), compartments: number(f, 'compartments'),
        fittings: nullable(f, 'fittings'), productDescription: nullable(f, 'productDescription'),
      },
      profile:{ fuelType:kind==='VEHICLE'?nullable(f,'fuelType'):null,
        ...Object.fromEntries(assetMeasures.map(({key})=>[key,number(f,key)])) },
    }
    setSaving(true)
    setError('')
    try {
      const saved = await api<FleetResource>(endpoint, json(editing ? 'PUT' : 'POST', payload))
      onSaved(saved.id)
    } catch (failure) { setError(fleetError(failure, locale)) }
    finally { setSaving(false) }
  }

  return <EntryDrawer title={heading} busy={saving} onClose={onCancel} wide>
    <RecordDrawerHistory base={base} kind={resource?.kind ?? ''} id={resource?.id} locale={locale}
      timeZone={context.timezone} enabled={canHistory} busy={saving}>
    <form onSubmit={submit} aria-busy={saving}>
      <fieldset className="tr-grid fleet-fieldset" disabled={saving}>
        {driver ? <>
          <h3 className="entry-section tr-wide">{l('Driver and contact details', 'بيانات السائق والاتصال')}</h3>
          <TextField title={l('Full name', 'الاسم الكامل')} name="name" defaultValue={resource?.name} maxLength={180} required />
          <TextField title={l('Driver code', 'رمز السائق')} name="code" dir="ltr" defaultValue={resource?.code} maxLength={40} required />
          <TextField title={l('Phone', 'الهاتف')} name="phone" type="tel" dir="ltr" defaultValue={resource?.phone ?? ''} maxLength={50} />
          <TextField title={l('Email', 'البريد الإلكتروني')} name="email" type="email" dir="ltr" defaultValue={resource?.email ?? ''} maxLength={254} />
          <TextField title={l('Emergency contact', 'جهة اتصال الطوارئ')} name="emergencyContact" wide defaultValue={resource?.emergencyContact ?? ''} maxLength={180} />
          <h3 className="entry-section tr-wide">{l('Licensing and qualifications', 'التراخيص والمؤهلات')}</h3>
          <TextField title={l('Licence number', 'رقم الرخصة')} name="licenseNumber" dir="ltr" defaultValue={resource?.licenseNumber ?? ''} maxLength={80} required />
          <TextField title={l('Licence expiry', 'انتهاء الرخصة')} name="expiryDate" type="date" defaultValue={dateField(resource?.expiryDate)} required />
          <SelectField title={l('Licence class','فئة الرخصة')} name="licenseClass" defaultValue={resource?.licenseClass ?? ''}>
            <option value="">{l('Choose a class','اختر فئة')}</option>{choices(licenceClasses,locale)}
          </SelectField>
          <TextField title={l('Qualifications', 'المؤهلات')} name="qualification" defaultValue={resource?.qualification ?? ''} placeholder={l('e.g. heavy vehicle, hazmat', 'مثال مركبة ثقيلة أو مواد خطرة')} maxLength={180} />
          <TextField title={l('Medical certificate expiry', 'انتهاء الشهادة الطبية')} name="medicalExpiry" type="date" defaultValue={dateField(resource?.medicalExpiry)} />
          <h3 className="entry-section tr-wide">{l('Shift and vehicle defaults','الوردية وإعدادات المركبة الافتراضية')}</h3>
          <TextField title={l('Shift starts','بداية الوردية')} type="time" name="shiftStart" defaultValue={resource?.shiftStart ?? ''}/>
          <TextField title={l('Shift ends','نهاية الوردية')} type="time" name="shiftEnd" defaultValue={resource?.shiftEnd ?? ''}/>
          {vehicles?<SelectField searchable={locale} title={l('Default vehicle','المركبة الافتراضية')} name="defaultVehicleId" defaultValue={resource?.defaultVehicleId ?? ''}>
            <option value="">{l('No default vehicle','لا توجد مركبة افتراضية')}</option>
            {vehicles.map(vehicle=><option key={vehicle.id} value={vehicle.id}>{vehicle.code} · {vehicle.name}</option>)}
          </SelectField>:<p className="tr-note">{vehiclesFailed?l('Vehicle selection could not be loaded.','تعذّر تحميل المركبات.'):l('Loading vehicles…','جارٍ تحميل المركبات…')}</p>}
          <h3 className="entry-section tr-wide">{l('Pay details', 'بيانات الأجر')}</h3>
          <SelectField title={l('Pay basis', 'أساس الأجر')} name="payBasis" defaultValue={resource?.payBasis ?? context.defaults?.defaultDriverPay ?? 'PER_TRIP'}>{choices(fleetPay, locale)}</SelectField>
          <TextField title={l('Pay rate', 'معدل الأجر') + ' (' + context.currency + ')'} name="payRate" type="number" min="0" step="0.01" defaultValue={resource?.payRate ?? ''} />
        </> : <>
          <h3 className="entry-section tr-wide">{l('Vehicle identity and classification', 'تعريف المركبة وتصنيفها')}</h3>
          <TextField title={l('Registration', 'رقم التسجيل')} name="code" dir="ltr" defaultValue={resource?.code} maxLength={40} required />
          <TextField title={l('Make / model', 'الصانع والطراز')} name="name" defaultValue={resource?.name} maxLength={180} required />
          <SelectField title={l('Asset type', 'نوع الأصل')} value={kind} disabled={editing} onChange={e => setKind(e.target.value)}>
            {choices(fleetKinds.filter(item => item.value !== 'DRIVER'), locale)}
          </SelectField>
          <SelectField key={kind} title={l('Vehicle class', 'فئة المركبة')} name="vehicleClass" defaultValue={resource?.vehicleClass ?? (kind === 'TRAILER' ? 'TRAILER' : 'PRIME_MOVER')}>
            {choices(fleetClasses, locale)}
          </SelectField>
          <TextField title={l('VIN / chassis number', 'رقم الهيكل')} name="vin" dir="ltr" defaultValue={resource?.vin ?? ''} maxLength={40} />
          <TextField title={l('Branch', 'الفرع')} value={branch} readOnly />
          <h3 className="entry-section tr-wide">{l('Ownership and compliance', 'الملكية والامتثال')}</h3>
          <SelectField title={l('Ownership', 'الملكية')} name="ownership" defaultValue={resource?.ownership ?? context.defaults?.defaultOwnership ?? 'OWNED'}>{choices(fleetOwnership, locale)}</SelectField>
          <TextField title={l('Purchase / lease date', 'تاريخ الشراء أو الاستئجار')} name="inServiceDate" type="date" defaultValue={dateField(resource?.inServiceDate)} max={branchNow(context.timezone).slice(0, 10)} />
          <TextField title={l('Purchase / lease value', 'قيمة الشراء أو الاستئجار') + ' (' + context.currency + ')'} name="acquisitionCost" type="number" min="0" step="0.01" defaultValue={resource?.acquisitionCost ?? ''} />
          <TextField title={l('Odometer (km)', 'عداد المسافة (كم)')} name="odometerKm" type="number" min="0" max="99999999" step="1" defaultValue={resource?.odometerKm ?? ''} readOnly={editing} />
          <TextField title={l('Registration expiry', 'انتهاء التسجيل')} name="expiryDate" type="date" defaultValue={dateField(resource?.expiryDate)} />
          <TextField title={l('Insurance expiry', 'انتهاء التأمين')} name="insuranceExpiry" type="date" defaultValue={dateField(resource?.insuranceExpiry)} />
          <h3 className="entry-section tr-wide">{l('Dispatch and capacity', 'الإرسال والحمولة')}</h3>
          <SelectField title={l('Dispatch equipment type', 'نوع معدات الإرسال')} name="equipment" defaultValue={resource?.equipment ?? 'ANY'}>
            {choices(equipmentOptions, locale)}
          </SelectField>
          <TextField title={l('Capacity / configuration', 'السعة أو إعداد المركبة')} name="configuration" defaultValue={resource?.configuration ?? ''} maxLength={240} />
          <TextField title={l('Payload capacity (tonnes)', 'حمولة المركبة (طن)')} name="capacityTonnes" type="number" min="0.001" step="0.001" defaultValue={resource?.capacityTonnes ?? ''} />
          <TextField title={l('Pallet capacity', 'سعة المنصات')} name="capacityPallets" type="number" min="1" max="10000" step="1" defaultValue={resource?.capacityPallets ?? ''} />
          {kind==='VEHICLE'&&<SelectField title={l('Fuel type','نوع الوقود')} name="fuelType" defaultValue={resource?.fuelType ?? ''}>
            <option value="">{l('Choose a fuel type','اختر نوع الوقود')}</option>{choices(fuels,locale)}
          </SelectField>}
          <div className="fleet-tyre-count">
            <TextField title={l('Number of tyres', 'عدد الإطارات')} name="tyreCount" type="number" min="2" max={kind === 'TRAILER' ? 80 : 78} step="2"
              defaultValue={resource?.tyreCount ?? ''} aria-describedby="fleet-tyre-count-help" />
            <small id="fleet-tyre-count-help">{l('Count road tyres only. Track the spare separately.',
              'أدخل عدد إطارات السير فقط. يُسجَّل الإطار الاحتياطي بشكل منفصل.')}</small>
          </div>
          <details className="tr-wide tr-inset">
            <summary>{l('Registration profile', 'ملف التسجيل')}</summary>
            <div className="tr-grid">
              <TextField title={l('Make', 'الشركة المصنّعة')} name="make" maxLength={80} defaultValue={resource?.registration?.make} />
              <TextField title={l('Model', 'الطراز')} name="model" maxLength={80} defaultValue={resource?.registration?.model} />
              {kind === 'VEHICLE' && <TextField title={l('Engine number', 'رقم المحرك')} name="engineNumber"
                dir="ltr" maxLength={80} defaultValue={resource?.registration?.engineNumber} />}
              <TextField title={l('Registration country code', 'رمز بلد التسجيل')} name="country" dir="ltr" maxLength={2}
                pattern="[A-Za-z]{2}" placeholder={workspaceCountry()} defaultValue={resource?.registration?.country} />
              <TextField title={l('Registration state or emirate', 'الولاية أو الإمارة المسجلة')} name="state" maxLength={80} defaultValue={resource?.registration?.state} />
              <TextField title={l('Account reference', 'مرجع الحساب')} name="accountReference" dir="ltr" maxLength={80} defaultValue={resource?.registration?.accountReference} />
              <TextField title={l('Insurance policy number', 'رقم وثيقة التأمين')} name="insurancePolicy" dir="ltr" maxLength={100} defaultValue={resource?.registration?.insurancePolicy} />
              <TextField title={l('Depreciation rate (%)', 'نسبة الإهلاك')} name="depreciationPct" type="number" min="0" max="100" step="0.01"
                defaultValue={resource?.registration?.depreciationPct} />
              {kind === 'TRAILER' && <TextField title={l('Number of compartments', 'عدد المقصورات')} name="compartments"
                type="number" min="1" max="100" step="1" defaultValue={resource?.registration?.compartments} />}
              <TextField title={l('Additional fittings', 'التجهيزات الإضافية')} name="fittings" maxLength={240} defaultValue={resource?.registration?.fittings} />
              <TextField title={l('Cargo / product description', 'وصف الحمولة أو المنتج')} name="productDescription" maxLength={240}
                defaultValue={resource?.registration?.productDescription} />
            </div>
          </details>
          <details className="tr-wide tr-inset">
            <summary>{l('Routing and load packing dimensions','أبعاد التوجيه وتعبئة الحمولة')}</summary>
            <div className="tr-grid">{assetMeasures.map(({key,en,ar,min,max,step})=>
              <TextField key={key} title={l(en,ar)} name={key} type="number" min={min} max={max} step={step} defaultValue={resource?.[key] ?? ''}/>
            )}</div>
          </details>
        </>}
        <TextArea title={l('Reference / notes', 'المرجع أو الملاحظات')} name="notes" defaultValue={resource?.notes ?? ''} maxLength={4000} />
      </fieldset>
      {editing && !driver && <p className="tr-note">{l('Use Fuel → Reconcile odometer to update a current reading.', 'استخدم الوقود ← تسوية عداد المسافة لتحديث القراءة الحالية.')}</p>}
      {!editing && !driver && <p className="tr-note">{l('You can attach photos after saving the asset.', 'يمكنك إرفاق صور بعد حفظ الأصل.')}</p>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{saving ? l('Saving…', 'جارٍ الحفظ…') : l('Save record', 'حفظ السجل')}</button>
      </div>
    </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

function AvailabilityForm({ base, context, locale, items, initialId, onSaved, onCancel }: Shared & { items: FleetResource[]; initialId?: string }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [id, setId] = useState(initialId ?? '')
  const [detail, setDetail] = useState<FleetResourceDetail | null>(null)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [saving, setSaving] = useState(false)
  useEffect(() => {
    let active = true
    setDetail(null)
    setError('')
    setPending(!!id)
    if (!id) return () => { active = false }
    api<FleetResourceDetail>(base + '/resources/' + id)
      .then(result => { if (active) setDetail(result) })
      .catch(failure => { if (active) setError(fleetError(failure, locale)) })
      .finally(() => { if (active) setPending(false) })
    return () => { active = false }
  }, [base, id, locale])
  const selectedDetail = detail?.resource.id === id ? detail : null
  const driver = items[0]?.kind === 'DRIVER'
  const options = fleetStates.filter(item => driver ? item.value !== 'WORKSHOP' : item.value !== 'OFF_DUTY')
  const locked = !selectedDetail || saving

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!selectedDetail || saving) return
    const form = new FormData(event.currentTarget)
    setSaving(true)
    setError('')
    try {
      await api(base + '/resources/' + id + '/availability', json('POST', {
        state: text(form, 'state'), effectiveFrom: text(form, 'effectiveFrom'), reason: text(form, 'reason'),
        relatedTripId: nullable(form, 'relatedTripId'), relatedWorkOrder: nullable(form, 'relatedWorkOrder'), notes: nullable(form, 'notes'),
      }))
      onSaved(id)
    } catch (failure) { setError(fleetError(failure, locale)) }
    finally { setSaving(false) }
  }

  return <EntryDrawer title={l('Change availability', 'تغيير التوفر')} busy={saving} onClose={onCancel}
    description={l('Apply the change now or enter a recent effective time.', 'طبّق التغيير الآن أو حدد وقتًا سابقًا قريبًا.')}>
    <form onSubmit={submit} aria-busy={saving || pending}>
      <fieldset className="tr-grid fleet-fieldset" disabled={saving}>
        <h3 className="entry-section tr-wide">{l('Resource and status', 'المورد والحالة')}</h3>
        <FleetPicker items={items} locale={locale} title={driver ? l('Driver', 'السائق') : l('Vehicle', 'المركبة')}
          value={id} onChange={e => setId(e.target.value)} disabled={saving} />
        <div className="fleet-form-fields" key={selectedDetail?.resource.id ?? 'pending'}>
          <SelectField title={l('New availability status', 'حالة التوفر الجديدة')} name="state" defaultValue={selectedDetail?.resource.manualState ?? ''} required disabled={locked}>
            {!selectedDetail && <option value="">{l('Select status…', 'اختر الحالة…')}</option>}
            {choices(options, locale, selectedDetail?.resource.manualState)}
          </SelectField>
          <TextField title={l('Effective from', 'ساري من') + ' · ' + context.timezone} name="effectiveFrom" type="datetime-local" step="1"
            defaultValue={branchNow(context.timezone) + ':' + String(new Date().getSeconds()).padStart(2, '0')} required disabled={locked} />
          <SelectField title={l('Reason', 'السبب')} name="reason" defaultValue="OTHER" disabled={locked}>
            {choices(fleetReasons, locale)}
          </SelectField>
          <h3 className="entry-section tr-wide">{l('Related records', 'السجلات المرتبطة')}</h3>
          <SelectField searchable={locale} title={l('Related trip', 'الرحلة المرتبطة')} name="relatedTripId" defaultValue="" disabled={locked}>
            <option value="">{l('None', 'لا يوجد')}</option>
            {selectedDetail?.trips.map(trip => <option key={trip.id} value={trip.id}>{trip.reference} · {choiceLabel(statuses, trip.status, locale)}</option>)}
          </SelectField>
          <TextField title={l('Related workshop job or reference', 'أمر العمل أو مرجع الورشة')} name="relatedWorkOrder" maxLength={120} disabled={locked} />
          <TextArea title={l('Availability notes', 'ملاحظات التوفر')} name="notes" maxLength={2000} disabled={locked} />
        </div>
        {pending && <p className="tr-wide" role="status">{l('Loading resource…', 'جارٍ تحميل المورد…')}</p>}
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={locked}>{saving ? l('Saving…', 'جارٍ الحفظ…') : l('Apply change', 'تطبيق التغيير')}</button>
      </div>
    </form>
  </EntryDrawer>
}

function ResourceDetail({ detail, context, locale, actions, base, canUpdate }: {
  detail: FleetResourceDetail; context: FleetContext; locale: Locale; actions: ReactNode; base: string; canUpdate: boolean
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const r = detail.resource
  const photos = useRef<HTMLDivElement>(null)
  const photoLabel = r.kind === 'TRAILER' ? l('Trailer photos', 'صور المقطورة') : l('Vehicle photos', 'صور المركبة')
  const value = (label: string, value: ReactNode) => ({ label, value: value === '' ? '—' : value })
  const list = r.kind === 'DRIVER' ? [
    value(l('Licence number', 'رقم الرخصة'), r.licenseNumber), value(l('Licence expiry', 'انتهاء الرخصة'), dateField(r.expiryDate)),
    value(l('Qualifications', 'المؤهلات'), r.qualification), value(l('Medical expiry', 'انتهاء الشهادة الطبية'), dateField(r.medicalExpiry)),
    value(l('Licence class','فئة الرخصة'),choiceLabel(licenceClasses,r.licenseClass,locale)),
    value(l('Working shift','الوردية'),r.shiftStart&&r.shiftEnd?<bdi>{r.shiftStart} – {r.shiftEnd}</bdi>:null),
    value(l('Phone', 'الهاتف'), r.phone), value(l('Email', 'البريد الإلكتروني'), r.email),
    value(l('Emergency contact', 'جهة اتصال الطوارئ'), r.emergencyContact),
    value(l('Pay basis / rate', 'أساس الأجر ومعدله'), [choiceLabel(fleetPay, r.payBasis, locale), money(r.payRate, locale, context.currency)].join(' · ')),
  ] : [
    value(l('VIN / chassis', 'رقم الهيكل'), r.vin), value(l('Class', 'الفئة'), choiceLabel(fleetClasses, r.vehicleClass, locale)),
    value(l('Ownership', 'الملكية'), choiceLabel(fleetOwnership, r.ownership, locale)),
    value(l('Equipment', 'المعدات'), choiceLabel(equipmentOptions, r.equipment, locale)),
    value(l('Configuration', 'إعداد المركبة'), r.configuration),
    value(l('Fuel type','نوع الوقود'),choiceLabel(fuels,r.fuelType,locale)),
    value(l('Number of tyres', 'عدد الإطارات'), r.tyreCount == null ? l('Not set', 'غير محدد') : formattedNumber(r.tyreCount, locale)),
    value(l('Capacity', 'السعة'), [r.capacityTonnes == null ? null : formattedNumber(r.capacityTonnes, locale) + ' ' + l('t', 'طن'),
      r.capacityPallets == null ? null : formattedNumber(r.capacityPallets, locale) + ' ' + l('pallets', 'منصة'),
      r.cargoVolumeCbm == null ? null : formattedNumber(r.cargoVolumeCbm,locale) + ' ' + l('m³','م³')].filter(Boolean).join(' · ')),
    value(l('Odometer', 'عداد المسافة'), r.odometerKm == null ? null : formattedNumber(r.odometerKm, locale) + ' ' + l('km', 'كم')),
    value(l('Registration expiry', 'انتهاء التسجيل'), dateField(r.expiryDate)), value(l('Insurance expiry', 'انتهاء التأمين'), dateField(r.insuranceExpiry)),
    value(l('Purchase / lease date', 'تاريخ الشراء أو الاستئجار'), dateField(r.inServiceDate)),
    value(l('Purchase / lease value', 'قيمة الشراء أو الاستئجار'), money(r.acquisitionCost, locale, context.currency)),
  ]
  return <>
    <Block title={l('Resource details', 'تفاصيل المورد')}
      text={choiceLabel(fleetReadiness, r.readinessReason, locale)} actions={<>{actions}
        {r.kind !== 'DRIVER' && <button type="button" className="secondary" onClick={() => {
          photos.current?.focus({ preventScroll: true })
          photos.current?.scrollIntoView({ block: 'start' })
        }}>{photoLabel}</button>}
      </>}>
      <Facts entries={[
        value(l('Current availability', 'التوفر الحالي'), <FleetBadge value={r.availability} locale={locale} />),
        value(l('Manual status', 'الحالة اليدوية'), fleetStateLabel(r.manualState, locale)), ...list,
      ]} />
      {r.notes && <p className="tr-note">{r.notes}</p>}
    </Block>
    {r.kind !== 'DRIVER' && <>
      {r.registration && Object.values(r.registration).some(item => item != null) && <Block title={l('Registration profile','ملف التسجيل')}>
        <Facts entries={[
          value(l('Make', 'الشركة المصنّعة'), r.registration.make),value(l('Model', 'الطراز'), r.registration.model),
          value(l('Engine number', 'رقم المحرك'), r.registration.engineNumber),value(l('Country code', 'رمز البلد'), r.registration.country),
          value(l('State or emirate', 'الولاية أو الإمارة'), r.registration.state),value(l('Account reference', 'مرجع الحساب'), r.registration.accountReference),
          value(l('Insurance policy number', 'رقم وثيقة التأمين'), r.registration.insurancePolicy),
          value(l('Depreciation rate (%)', 'نسبة الإهلاك'), r.registration.depreciationPct),
          value(l('Number of compartments', 'عدد المقصورات'), r.registration.compartments),
          value(l('Additional fittings', 'التجهيزات الإضافية'), r.registration.fittings),
          value(l('Cargo / product description', 'وصف الحمولة أو المنتج'), r.registration.productDescription),
        ]} />
      </Block>}
      <div className="fleet-photo-section" ref={photos} tabIndex={-1} role="group" aria-label={photoLabel}>
        <VehiclePhotos key={r.id} base={base} resourceId={r.id} locale={locale} canUpdate={canUpdate} title={photoLabel} />
      </div>
    </>}
    <div className="fleet-detail-grid">
      <Block title={l('Availability history', 'سجل التوفر')}>
        {!detail.availabilityHistory.length ? <Empty locale={locale} /> : <ul className="fleet-timeline">
          {detail.availabilityHistory.map(event => <li key={event.id}>
            <strong>{fleetStateLabel(event.previousState, locale)} → {fleetStateLabel(event.state, locale)}</strong>
            <small>{humanTime(event.effectiveFrom, locale, context.timezone)} · {event.actorName} · {choiceLabel(fleetReasons, event.reason, locale)}</small>
            {(event.relatedTripReference || event.relatedWorkOrder || event.notes) && <p>{[event.relatedTripReference, event.relatedWorkOrder, event.notes].filter(Boolean).join(' · ')}</p>}
          </li>)}
        </ul>}
      </Block>
      <Block title={l('Trip assignments', 'تعيينات الرحلات')}>
        {!detail.trips.length ? <Empty locale={locale} /> : <ul className="fleet-timeline">
          {detail.trips.map(trip => <li key={trip.id}><strong>{trip.reference} · {choiceLabel(statuses, trip.status, locale)}</strong>
            <small>{humanTime(trip.plannedDispatchAt, locale, context.timezone)}</small></li>)}
        </ul>}
      </Block>
    </div>
  </>
}

export function FleetResources({ base, locale, context, items, driver, permissions, onLifecycle, refresh, initialId }: {
  base: string; locale: Locale; context: FleetContext; items: FleetResource[]; driver: boolean; permissions: string[]
  onLifecycle: (vehicleId: string) => void; refresh: () => void; initialId?: string
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const canCreate = permissions.includes('fleet.create')
  const canUpdate = permissions.includes('fleet.update')
  const [task, setTask] = useState<Task>(null)
  const [selected, setSelected] = useState(initialId ?? '')
  const [detail, setDetail] = useState<FleetResourceDetail | null>(null)
  const [detailError, setDetailError] = useState('')
  const [version, setVersion] = useState(0)
  const [query, setQuery] = useState('')
  const [status, setStatus] = useState('')
  const [owner, setOwner] = useState('')
  const [reportId, setReportId] = useState('')
  const [notice, setNotice] = useState('')

  useEffect(() => {
    let enabled = true
    setDetail(null)
    setDetailError('')
    if (selected) api<FleetResourceDetail>(base + '/resources/' + selected)
      .then(result => { if (enabled) setDetail(result) })
      .catch(error => { if (enabled) setDetailError(fleetError(error, locale)) })
    return () => { enabled = false }
  }, [base, locale, selected, version])

  const visible = items.filter(r => (!status || status === r.availability)
    && (!owner || owner === r.ownership)
    && (!query || [r.code, r.name, r.licenseNumber, r.qualification, r.configuration, r.vin].some(v => v?.toLowerCase().includes(query.trim().toLowerCase()))))
  const available = items.filter(r => r.effectiveAvailability === 'AVAILABLE').length
  const onTrip = items.filter(r => r.readinessReason === 'ACTIVE_TRIP').length
  const unavailable = items.length - available - onTrip
  const utilization = new Intl.NumberFormat(formatLocale(locale), { style: 'percent', maximumFractionDigits: 1 })
    .format(items.length > 0 ? onTrip / items.length : 0)
  const editResource = task?.id ? items.find(resource => resource.id === task.id) : undefined
  const selectedResource = items.find(resource => resource.id === selected)
  const visibleDetail = detail?.resource.id === selected ? detail : null
  const current = visibleDetail?.resource
  const performanceItems = items.filter(resource => resource.kind === (driver ? 'DRIVER' : 'VEHICLE'))
  const performanceTitle = driver ? l('Driver performance', 'أداء السائق') : l('Vehicle performance', 'أداء المركبة')
  const show = (id: string) => { setSelected(id); setTask(null); setNotice('') }
  const save = (id: string) => {
    setTask(null); setSelected(id); setVersion(value => value + 1)
    setNotice(l('Record saved.', 'تم حفظ السجل.')); refresh()
  }
  const cancel = () => setTask(null)
  const openReport = (id?: string) => {
    setReportId(id ?? '')
    setTask({ kind: 'lifecycle', id })
    setNotice('')
  }
  const openPerformance = (id?: string) => setTask({ kind: 'performance', id })

  return <>
    <Metrics entries={[
      { label: driver ? l('Drivers', 'السائقون') : l('Fleet assets', 'أصول الأسطول'), value: formattedNumber(items.length, locale) },
      { label: l('Available now', 'متاح الآن'), value: formattedNumber(available, locale) },
      driver ? { label: l('On active trips', 'في رحلات نشطة'), value: formattedNumber(onTrip, locale) }
        : { label: l('Fleet utilization', 'استخدام الأسطول'), value: utilization },
      { label: l('Unavailable or on hold', 'غير متاح أو موقوف'), value: formattedNumber(unavailable, locale) },
    ]} />
    <Block className="fleet-workbench-register"
      title={driver ? l('Driver management workbench', 'لوحة إدارة السائقين') : l('Fleet lifecycle & availability workbench', 'لوحة دورة حياة الأسطول وتوافره')}
      actions={<>
        {canCreate && <button type="button" className="primary" onClick={() => { setNotice(''); setTask({ kind: 'add' }) }}>{driver ? l('Add driver / resource', 'إضافة سائق أو مورد') : l('Add vehicle', 'إضافة مركبة')}</button>}
        {canUpdate && <button type="button" className="secondary" disabled={!items.length} onClick={() => { setNotice(''); setTask({ kind: 'availability', id: selected }) }}>{l('Change availability', 'تغيير التوفر')}</button>}
        {driver && <button type="button" className="secondary" onClick={() => setTask({ kind: 'calendar' })}>{l('Availability calendar', 'تقويم التوفر')}</button>}
        {!driver && <button type="button" className="secondary" disabled={!items.length} onClick={() => openReport(selected)}>{l('View lifecycle cost', 'عرض تكلفة دورة الحياة')}</button>}
        <button type="button" className="secondary" disabled={!performanceItems.length} onClick={() => openPerformance()}>{performanceTitle}</button>
      </>}>
      <FleetFilters locale={locale} active={Boolean(query.trim() || status || owner)}>
        <div className="tr-filters">
          <TextField title={l('Search register', 'البحث في السجل')} type="search" value={query} onChange={e => setQuery(e.target.value)} />
          <SelectField title={l('Availability', 'التوفر')} value={status} onChange={e => setStatus(e.target.value)}>
            <option value="">{l('All statuses', 'كل الحالات')}</option>{choices(fleetStates, locale)}
          </SelectField>
          {!driver && <SelectField title={l('Ownership', 'الملكية')} value={owner} onChange={e => setOwner(e.target.value)}>
            <option value="">{l('All types', 'جميع الأنواع')}</option>{choices(fleetOwnership, locale)}
          </SelectField>}
          <button type="button" className="small-button" onClick={() => { refresh(); setVersion(value => value + 1) }}>{l('↻ Refresh', '↻ تحديث')}</button>
        </div>
      </FleetFilters>
      {notice && <p className="tr-success" role="status">{notice}</p>}
      {!visible.length ? <Empty locale={locale} /> : <div className="table-wrap"><GridTable gridId={driver ? 'driver-register' : 'vehicle-register'}>
        <thead><tr>
          <th>{driver ? l('Driver', 'السائق') : l('Vehicle', 'المركبة')}</th>
          <th>{driver ? l('Qualifications', 'المؤهلات') : l('Ownership', 'الملكية')}</th>
          <th>{l('Availability', 'التوفر')}</th>
          <th>{driver ? l('Licence expiry', 'انتهاء الرخصة') : l('Odometer', 'عداد المسافة')}</th>
          {!driver && <th>{l('Lifecycle cost', 'تكلفة دورة الحياة')}</th>}
          <th>{l('Readiness', 'الجاهزية')}</th><th>{l('Action', 'الإجراء')}</th>
        </tr></thead>
        <tbody>{visible.map(resource => <tr key={resource.id}>
          <td><button type="button" className="text-button" onClick={() => show(resource.id)}><bdi>{resource.code}</bdi></button>
            <small className="fleet-row-subtitle">{resource.name}</small></td>
          <td>{driver ? resource.qualification || '—' : choiceLabel(fleetOwnership, resource.ownership, locale)}</td>
          <td><FleetBadge value={resource.availability} locale={locale} /></td>
          <td>{driver ? dateField(resource.expiryDate) || '—' : resource.odometerKm == null ? '—' : formattedNumber(resource.odometerKm, locale) + ' ' + l('km', 'كم')}</td>
          {!driver && <td><button type="button" className="small-button"
            aria-label={l('View lifecycle cost for', 'عرض تكلفة دورة الحياة لـ') + ' ' + resource.code}
            onClick={() => openReport(resource.id)}>{l('View costs', 'عرض التكاليف')}</button></td>}
          <td>{choiceLabel(fleetReadiness, resource.readinessReason, locale)}</td>
          <td><div className="fleet-resource-row-actions">
            <button type="button" className="small-button" onClick={() => show(resource.id)}>{l('View', 'عرض')}</button>
            {resource.kind !== 'TRAILER' && <button type="button" className="small-button"
              aria-label={performanceTitle + ' · ' + resource.code} onClick={() => openPerformance(resource.id)}>{l('Performance', 'الأداء')}</button>}
          </div></td>
        </tr>)}</tbody>
      </GridTable></div>}
    </Block>
    {selected && <EntryDrawer title={selectedResource ? selectedResource.code + ' · ' + selectedResource.name
      : l('Resource details', 'تفاصيل المورد')} onClose={() => setSelected('')} wide>
      {detailError ? <p className="tr-error" role="alert">{detailError}</p>
        : visibleDetail ? <ResourceDetail detail={visibleDetail} locale={locale} context={context} base={base} canUpdate={canUpdate} actions={<>
          <RecordHistoryButton base={base} kind={visibleDetail.resource.kind} id={visibleDetail.resource.id} locale={locale}
            enabled={permissions.includes('audit.history')} timeZone={context.timezone} title={visibleDetail.resource.code + ' · ' + visibleDetail.resource.name} />
          {canUpdate && current && <button type="button" className="secondary" onClick={() => setTask({ kind: 'edit', id: current.id })}>{l('Edit', 'تعديل')}</button>}
          {canUpdate && current && <button type="button" className="secondary" onClick={() => setTask({ kind: 'availability', id: current.id })}>{l('Change availability', 'تغيير التوفر')}</button>}
          {driver && current && <button type="button" className="secondary" onClick={() => setTask({ kind: 'calendar', id: current.id })}>{l('Availability calendar', 'تقويم التوفر')}</button>}
          {!driver && current && <button type="button" className="secondary" onClick={() => onLifecycle(current.id)}>{l('View lifecycle cost', 'عرض تكلفة دورة الحياة')}</button>}
          {current && current.kind !== 'TRAILER' && <button type="button" className="secondary" onClick={() => openPerformance(current.id)}>{performanceTitle}</button>}
        </>} /> : <p role="status">{l('Loading resource details…', 'جارٍ تحميل تفاصيل المورد…')}</p>}
    </EntryDrawer>}
    {task?.kind === 'add' || (task?.kind === 'edit' && editResource) ? <FleetEdit key={'edit:' + (task.id ?? 'new')} base={base} locale={locale} context={context} canHistory={permissions.includes('audit.history')}
      driver={driver} resource={editResource} onSaved={save} onCancel={cancel} /> : null}
    {task?.kind === 'availability' && <AvailabilityForm key={'availability:' + (task.id ?? 'choose')} base={base} items={items} initialId={task.id}
      locale={locale} context={context} onSaved={save} onCancel={cancel} />}
    {driver && task?.kind === 'calendar' && <DriverAvailabilityCalendar base={base} locale={locale} timeZone={context.timezone}
      initialId={task.id} canUpdate={canUpdate} canViewTrips={permissions.includes('transport.view')} onClose={cancel} />}
    {task?.kind === 'lifecycle' && <EntryDrawer title={l('View lifecycle cost', 'عرض تكلفة دورة الحياة')} onClose={cancel}
      description={l('Select a vehicle or trailer. Choose the reporting dates in Lifecycle Costs.', 'حدد مركبة أو مقطورة. اختر تواريخ التقرير في تكاليف دورة الحياة.')}>
      <form onSubmit={event => { event.preventDefault(); if (reportId) { cancel(); onLifecycle(reportId) } }}>
        <FleetPicker locale={locale} title={l('Vehicle', 'المركبة')} items={items} value={reportId} onChange={e => setReportId(e.target.value)} />
        <div className="entry-actions"><button type="button" className="secondary" onClick={cancel}>{l('Cancel', 'إلغاء')}</button>
          <button className="primary" type="submit">{l('Open lifecycle cost', 'فتح تكلفة دورة الحياة')}</button></div>
      </form>
    </EntryDrawer>}
    {task?.kind === 'performance' && <FleetPerformanceDrawer key={task.id ?? 'choose-performance'} base={base}
      locale={locale} context={context} items={performanceItems} driver={driver} initialId={task.id} onClose={cancel} />}
    <FleetWorkflow
      title={driver ? l('Driver availability workflow', 'سير عمل توافر السائقين') : l('Connected lifecycle workflow', 'سير عمل دورة الحياة المتكاملة')}
      description={driver
        ? l('Maintain driver profiles and qualifications, check duty status before assigning trips, and review assignments from the driver record.',
          'حدّث ملفات السائقين ومؤهلاتهم وتحقق من حالة الدوام قبل تعيين الرحلات وراجع التكليفات من سجل السائق.')
        : l('Trip assignments, inspections and work orders affect dispatch readiness. Open lifecycle costs to see fuel, workshop, tyre and ownership expenses for the selected asset.',
          'تؤثر تعيينات الرحلات والفحوص وأوامر العمل على الجاهزية للإرسال. افتح تكاليف دورة الحياة لعرض نفقات الوقود والورشة والإطارات والملكية للأصل المحدد.')}
      insight={<Block title={l('Dispatch readiness', 'الجاهزية للإرسال')}>
        <p>{l(
          `${formattedNumber(available, locale)} available · ${formattedNumber(onTrip, locale)} on active trips · ${formattedNumber(unavailable, locale)} unavailable or on hold.`,
          `${formattedNumber(available, locale)} متاحة · ${formattedNumber(onTrip, locale)} في رحلات نشطة · ${formattedNumber(unavailable, locale)} غير متاحة أو موقوفة.`,
        )}</p>
      </Block>} />
  </>
}
