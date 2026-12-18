import { branchTimeLabel } from './regional'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory } from './record-history'
import { masterNumber, masterText, transportMasterUrl } from './master-data-catalog'
import { MasterPicker, useMasterChoices } from './master-data-picker'
import { TransportEntryHeading } from './transport-entry-heading'
import {
  choiceLabel, equipmentOptions, errorText, formattedNumber, inputTime, label, money, numberOf, optionalNumber,
  optionalText, purposes, stopTypes, textOf, units,
} from './transport-model'
import type { Load, Locale, Lookups, Order, StopInput, Trip } from './transport-model'
import { Block, Empty, Metrics, SelectField, Status, TextArea, TextField, choices, resources } from './transport-ui'
import './transport-trip-builder.css'

type LegDraft = StopInput & { key: string }
const blankLeg = (): LegDraft => ({
  key: crypto.randomUUID(), type: 'PICKUP', location: '', appointmentAt: null, dwellMinutes: 30,
  loadAction: '', quantity: null, contact: '', instructions: '',
})

function orderLegs(orders: Order[]): LegDraft[] {
  const stops = new Map<string, LegDraft>()
  for (const type of ['PICKUP', 'DELIVERY'] as const) {
    for (const order of orders) {
      const isPickup = type === 'PICKUP'
      const location = isPickup ? order.pickupLocation : order.deliveryLocation
      const site = isPickup ? order.masterSnapshot?.pickupLocation : order.masterSnapshot?.deliveryLocation
      const locationId = (isPickup ? order.masterData?.pickupLocationId : order.masterData?.deliveryLocationId) ?? null
      const appointmentAt = inputTime(isPickup ? order.pickupAt : order.deliveryAt) || null
      const key = `${type}:${locationId ?? location.trim().toLowerCase()}`
      const existing = stops.get(key)
      if (existing && existing.appointmentAt === appointmentAt) {
        existing.instructions = [existing.instructions, order.reference].filter(Boolean).join(' · ')
        existing.quantity = null
      } else {
        stops.set(existing ? `${key}:${order.id}` : key, {
          ...blankLeg(), type, location, locationId, appointmentAt, quantity: order.quantity,
          dwellMinutes: masterNumber(site, 'dwellMinutes') ?? 30,
          loadAction: `${isPickup ? 'LOAD' : 'UNLOAD'} · ${order.unit}`,
          contact: isPickup ? order.pickupContact : order.deliveryContact,
          instructions: [order.reference, masterText(site, 'dockInstructions'), order.instructions].filter(Boolean).join(' · ').slice(0, 4000),
        })
      }
    }
  }
  return [...stops.values()]
}

export function ResourceEditor({ locale, lookups, canCreate, onClose, onSave }: {
  locale: Locale
  lookups: Lookups
  canCreate: boolean
  onClose: () => void
  onSave: (resource: unknown) => Promise<void>
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [kind, setKind] = useState('VEHICLE')
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [saved, setSaved] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const element = event.currentTarget
    const form = new FormData(element)
    setSaving(true)
    setError('')
    setSaved(false)
    try {
      await onSave({
        kind,
        code: textOf(form, 'code'),
        name: textOf(form, 'name'),
        equipment: optionalText(form, 'equipment'),
        capacityTonnes: optionalNumber(form, 'capacityTonnes'),
        capacityPallets: optionalNumber(form, 'capacityPallets'),
        expiryDate: optionalText(form, 'expiryDate'),
        availability: textOf(form, 'availability'),
      })
      element.reset()
      setSaved(true)
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }

  const groups = [
    { title: l('Vehicles', 'المركبات'), list: lookups.vehicles },
    { title: l('Trailers', 'المقطورات'), list: lookups.trailers },
    { title: l('Drivers / helpers', 'السائقون / المساعدون'), list: lookups.drivers },
  ]

  return <EntryDrawer title={l('Branch transport resources', 'موارد النقل في الفرع')} onClose={onClose} busy={saving} wide>
    <details className="transport-resource-list" open={!canCreate || undefined}>
      <summary>{l('Resource register', 'سجل الموارد')}</summary>
      <div className="tr-resource-lists">{groups.map(group => <section key={group.title}>
      <h3>{group.title}</h3>
      {group.list.length ? <ul className="tr-linked">{group.list.map(item => <li key={item.id}>
        <div><b>{item.code} · {item.name}</b>
          <small className="tr-secondary">
            {item.expiryDate ? `${l('Expires', 'انتهاء')} ${item.expiryDate}` : item.capacityTonnes == null ? '—' : `${formattedNumber(item.capacityTonnes, locale)} ${l('t', 'طن')}`}
          </small>
        </div>
        {item.availability && <Status value={item.availability} locale={locale} />}
      </li>)}</ul> : <Empty locale={locale} />}
      </section>)}</div>
    </details>
    {canCreate && <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l('Add resource', 'إضافة مورد')}</legend>
        <SelectField title={l('Resource kind', 'نوع المورد')} value={kind} onChange={event => setKind(event.target.value)}>
          <option value="VEHICLE">{l('Truck / tractor', 'شاحنة / قاطرة')}</option>
          <option value="TRAILER">{l('Trailer', 'مقطورة')}</option>
          <option value="DRIVER">{l('Driver / helper', 'سائق / مساعد')}</option>
        </SelectField>
        <TextField title={l('Code / registration', 'الرمز / التسجيل')} name="code" maxLength={60} required />
        <TextField title={l('Name or description', 'الاسم أو الوصف')} name="name" maxLength={180} required />
        <SelectField title={l('Availability', 'التوفر')} name="availability">
          <option value="AVAILABLE">{l('Available', 'متاح')}</option>
          <option value="UNAVAILABLE">{l('Unavailable', 'غير متاح')}</option>
          {kind !== 'DRIVER' && <option value="WORKSHOP">{l('Workshop', 'الورشة')}</option>}
        </SelectField>
        {kind !== 'DRIVER' && <>
          <SelectField title={l('Equipment', 'المعدات')} name="equipment" defaultValue="ANY">{choices(equipmentOptions, locale)}</SelectField>
          <TextField title={l('Capacity (tonnes)', 'السعة (طن)')} name="capacityTonnes" type="number" min="0.001" step="0.001" />
          <TextField title={l('Capacity (pallets)', 'السعة (منصات)')} name="capacityPallets" type="number" min="1" step="1" />
        </>}
        <TextField title={kind === 'DRIVER' ? l('Licence expiry', 'انتهاء الرخصة') : l('Permit expiry', 'انتهاء التصريح')} name="expiryDate" type="date" />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      {saved && <p className="tr-success" role="status">{l('Resource added.', 'تمت إضافة المورد.')}</p>}
      <div className="tr-actions tr-submit entry-actions">
        <button className="secondary" type="button" disabled={saving} onClick={onClose}>{l('Close', 'إغلاق')}</button>
        <button className="primary" type="submit" disabled={saving}>{l('Save resource', 'حفظ المورد')}</button>
      </div>
    </form>}
  </EntryDrawer>
}

export function TripEditor({ base, locale, currency, trip, seedLoad, orders, loads, lookups, canViewHistory, onCancel, onRefresh, onSave }: {
  base: string
  locale: Locale
  currency: string
  trip: Trip | null
  seedLoad: Load | null
  orders: Order[]
  loads: Load[]
  lookups: Lookups
  canViewHistory: boolean
  onCancel: () => void
  onRefresh: () => void
  onSave: (trip: unknown) => Promise<void>
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const locations = useMasterChoices(transportMasterUrl(base), 'LOCATION')
  const [loadId, setLoadId] = useState(trip?.loadId ?? seedLoad?.id ?? '')
  const lockedOrder = Boolean(trip?.incomingHandoff)
  const load = loads.find(item => item.id === loadId)
  const [picked, setPicked] = useState(trip?.orderIds ?? seedLoad?.orderIds ?? [])
  const linkedIds = load?.orderIds ?? picked
  const linked = orders.filter(order => linkedIds.includes(order.id))
  const [stops, setStops] = useState<LegDraft[]>(() =>
    trip?.stops.map(stop => ({
      key: stop.id, type: stop.type, location: stop.location, locationId: stop.locationId, appointmentAt: inputTime(stop.appointmentAt) || null,
      dwellMinutes: stop.dwellMinutes, loadAction: stop.loadAction, quantity: stop.quantity,
      contact: stop.contact, instructions: stop.instructions,
    })) ?? orderLegs(linked))
  const [cargo, setCargo] = useState(trip?.cargoDescription ?? linked.map(order => order.cargoDescription).join(' · '))
  const [quantity, setQuantity] = useState(String(trip?.quantity ?? (linked.reduce((total, order) => total + order.quantity, 0) || '')))
  const [unit, setUnit] = useState(trip?.unit ?? linked[0]?.unit ?? 'LOAD')
  const [equipment, setEquipment] = useState(trip?.equipment ?? seedLoad?.equipment ?? linked[0]?.equipment ?? 'ANY')
  const [weight, setWeight] = useState(String(trip?.weightTonnes ?? (linked.reduce((total, order) => total + order.weightTonnes, 0) || '')))
  const [rate, setRate] = useState(String(trip?.rate ?? linked.reduce((total, order) => total + order.rate, 0)))
  const [vehicleId, setVehicleId] = useState(trip?.vehicleId ?? seedLoad?.vehicleId ?? '')
  const [trailerId, setTrailerId] = useState(trip?.trailerId ?? '')
  const [containerId,setContainerId] = useState(trip?.containerId ?? '')
  const [driverId, setDriverId] = useState(trip?.driverId ?? '')
  const [costs, setCosts] = useState({
    estimatedFuel: String(trip?.estimatedFuel ?? 0),
    estimatedDriverPay: String(trip?.estimatedDriverPay ?? 0),
    estimatedTolls: String(trip?.estimatedTolls ?? 0),
    estimatedOther: String(trip?.estimatedOther ?? 0),
  })
  const [dispatchAt, setDispatchAt] = useState(inputTime(trip?.plannedDispatchAt ?? linked[0]?.pickupAt))
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const subtotal = Object.values(costs).reduce((total, value) => total + Number(value), 0)
  const eligible = orders.filter(order => (order.status === 'BOOKED' && !order.loadId && !order.tripId) || trip?.orderIds.includes(order.id))
  const chosenDriver = lookups.drivers.find(item => item.id === driverId)
  const chosenContainer=lookups.containers?.find(item=>item.id===containerId)
  const containerCapacity=containerId===trip?.containerId?trip?.containerPayloadTonnes:chosenContainer?.maxPayloadTonnes
  const capacities = [lookups.vehicles.find(item => item.id === vehicleId)?.capacityTonnes, lookups.trailers.find(item => item.id === trailerId)?.capacityTonnes,containerCapacity]
    .filter((value): value is number => value != null)
  const tooHeavy = capacities.length > 0 && Number(weight) > Math.min(...capacities)
  const licenceExpired = Boolean(chosenDriver?.expiryDate && dispatchAt && chosenDriver.expiryDate < dispatchAt.slice(0, 10))
  const title = trip ? `${l('Edit trip sheet', 'تعديل ورقة الرحلة')} · ${trip.reference}` : l('Create Trip Sheet', 'إنشاء ورقة الرحلة')

  function changeStop(index: number, patch: Partial<StopInput>) {
    setStops(previous => previous.map((stop, position) => position === index ? { ...stop, ...patch } : stop))
  }

  function moveStop(index: number, delta: number) {
    setStops(previous => {
      const copy = [...previous]
      const target = index + delta
      if (target < 0 || target >= copy.length) return previous
      ;[copy[index], copy[target]] = [copy[target], copy[index]]
      return copy
    })
  }

  function fillFromOrders(linkedOrders: Order[]) {
    setCargo(linkedOrders.map(order => order.cargoDescription).join(' · ').slice(0, 500))
    setQuantity(String(linkedOrders.reduce((total, order) => total + order.quantity, 0)))
    setUnit(new Set(linkedOrders.map(order => order.unit)).size === 1 ? linkedOrders[0].unit : 'LOAD')
    setWeight(String(linkedOrders.reduce((total, order) => total + order.weightTonnes, 0)))
    setEquipment(linkedOrders.find(order => order.equipment !== 'ANY')?.equipment ?? 'ANY')
    setRate(String(linkedOrders.reduce((total, order) => total + order.rate, 0)))
  }

  function chooseLoad(id: string) {
    setLoadId(id)
    const next = loads.find(candidate => candidate.id === id)
    if (!next) return
    const nextOrders = orders.filter(order => next.orderIds.includes(order.id))
    fillFromOrders(nextOrders)
    setVehicleId(next.vehicleId ?? '')
    if (!stops.length) setStops(orderLegs(nextOrders))
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const submitter = (event.nativeEvent as SubmitEvent).submitter
    const status = submitter instanceof HTMLButtonElement && submitter.value === 'DRAFT' ? 'DRAFT' : 'PLANNED'
    if (!linkedIds.length) {
      setError(l('Select one or more orders or a planned load.', 'اختر طلباً واحداً أو أكثر أو حمولة مخططة.'))
      return
    }
    if (status === 'PLANNED' && (stops.length < 2 || !vehicleId || !driverId || !dispatchAt)) {
      setError(l('A planned trip needs a vehicle, primary driver, dispatch time, and at least two stops.', 'تتطلب الرحلة المخططة مركبة وسائقاً أساسياً ووقت انطلاق ومحطتين على الأقل.'))
      return
    }
    setSaving(true)
    setError('')
    try {
      await onSave({
        orderIds: linkedIds,
        loadId: loadId || null,
        cargoDescription: cargo.trim(),
        quantity: Number(quantity),
        unit,
        weightTonnes: Number(weight),
        equipment,
        rate: Number(rate),
        vehicleId: vehicleId || null,
        trailerId: trailerId || null,
        containerId: containerId || null,
        removeContainer: Boolean(trip?.containerId&&!containerId),
        driverId: driverId || null,
        helperId: optionalText(form, 'helperId'),
        plannedDispatchAt: dispatchAt || null,
        purpose: textOf(form, 'purpose'),
        notes: optionalText(form, 'notes'),
        estimatedFuel: numberOf(form, 'estimatedFuel'),
        estimatedDriverPay: numberOf(form, 'estimatedDriverPay'),
        estimatedTolls: numberOf(form, 'estimatedTolls'),
        estimatedOther: numberOf(form, 'estimatedOther'),
        stops: stops.map(({ type, location, locationId, appointmentAt, dwellMinutes, loadAction, quantity: stopQuantity, contact, instructions }) => ({
          type, location: location.trim(), locationId: locationId ?? null, appointmentAt: appointmentAt || null, dwellMinutes,
          loadAction: loadAction?.trim() || null, quantity: stopQuantity, contact: contact?.trim() || null, instructions: instructions?.trim() || null,
        })),
        status,
      })
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }

  return <div className="transport-trip-builder">
    <TransportEntryHeading title={title} eyebrow={l('TRIP PLANNING', 'تخطيط الرحلات')}
      description={l('Build a complete trip with multiple stops, assigned resources, service windows and cost estimates.', 'خطط لرحلة كاملة متعددة المحطات تتضمن الموارد المعينة والمواعيد والتكاليف المقدرة.')}
      backLabel={l('Trips & Dispatch', 'الرحلات والإرسال')} navLabel={l('Trip sheet navigation', 'التنقل في ورقة الرحلة')}
      busy={saving} onBack={onCancel} refresh={{ label: l('⟳ Refresh', '⟳ تحديث'), run: onRefresh }} />
    <RecordDrawerHistory base={base} kind="TRIP" id={trip?.id} locale={locale} enabled={canViewHistory} busy={saving}>
    <form className="tr-stack transport-trip-form" onSubmit={submit} aria-busy={saving}>
    <Metrics entries={[
      { label: l('Trip lifecycle', 'دورة الرحلة'), value: l('Plan → Dispatch → Track → Close', 'تخطيط ← إرسال ← تتبع ← إغلاق') },
      { label: l('Planning checks', 'فحوص التخطيط'), value: l('Capacity · Licence · Availability', 'السعة · الرخصة · التوفر') },
      { label: l('Estimated empty distance', 'المسافة الفارغة المقدرة'), value: trip?.route ? `${formattedNumber(trip.route.emptyKm, locale)} ${l('km', 'كم')}` : '—' },
      { label: l('Estimated trip revenue', 'إيرادات الرحلة المقدرة'), value: money(Number(rate), locale, currency) },
    ]} />
    <Block title={l('① Trip & load details', '① تفاصيل الرحلة والحمولة')} className="transport-builder-section"
      text={l('Commercial and equipment requirements', 'المتطلبات التجارية ومتطلبات المعدات')}>
      <fieldset className="tr-grid" disabled={saving}>
        <div className="tr-field">
          <span>{l('Transport order / customer', 'طلب النقل / العميل')}</span>
          <details className="transport-builder-order-picker">
            <summary className="field" aria-label={l('Select transport orders', 'اختر طلبات النقل')}>
              <span>{linked.length === 1 ? `${linked[0].reference} · ${linked[0].customerName}` : linked.length
                ? l(`${linked.length} orders selected`, `تم تحديد ${linked.length} طلبات`) : l('Select transport orders', 'اختر طلبات النقل')}</span>
            </summary>
            <div className="tr-scroll-options">
              {(load || lockedOrder ? linked : eligible).map(order => <label className="tr-check" key={order.id}>
                <input type="checkbox" checked={linkedIds.includes(order.id)} disabled={Boolean(load) || lockedOrder} onChange={event => {
                  const next = event.target.checked ? [...picked, order.id] : picked.filter(id => id !== order.id)
                  setPicked(next)
                  if (!trip) fillFromOrders(orders.filter(item => next.includes(item.id)))
                }} />
                <span>{order.reference} · {order.customerName}<small className="tr-secondary">{order.pickupLocation} → {order.deliveryLocation}</small></span>
              </label>)}
              {!(load || lockedOrder ? linked : eligible).length && <Empty locale={locale}>{l('No eligible orders. Book an order first.', 'لا توجد طلبات مؤهلة. احجز طلباً أولاً.')}</Empty>}
            </div>
          </details>
        </div>
        <TextField title={l('Commodity / cargo description', 'وصف البضاعة')} value={cargo} onChange={event => setCargo(event.target.value)} maxLength={500} required />
        <div className="transport-builder-quantity">
          <TextField title={l('Load quantity', 'كمية الحمولة')} type="number" min="0" step="0.001" value={quantity} onChange={event => setQuantity(event.target.value)} required readOnly={lockedOrder} />
          <SelectField title={l('Unit', 'الوحدة')} value={unit} onChange={event => setUnit(event.target.value)}>{choices(units, locale, unit)}</SelectField>
        </div>
        <TextField title={l('Gross weight (tonnes)', 'الوزن الإجمالي (طن)')} type="number" min="0" step="0.001" value={weight} onChange={event => setWeight(event.target.value)} required />
        <SelectField title={l('Equipment type', 'نوع المعدات')} value={equipment} onChange={event => setEquipment(event.target.value)}>{choices(equipmentOptions, locale, equipment)}</SelectField>
        <TextField title={`${l('Customer rate', 'سعر العميل')} (${currency})`} type="number" min="0" step="0.01" value={rate} onChange={event => setRate(event.target.value)} required readOnly={lockedOrder && trip?.incomingHandoff?.kind !== 'PRIMARY'} />
        <SelectField searchable={locale} title={l('Consolidated load', 'الحمولة المدمجة')} value={loadId} onChange={event => chooseLoad(event.target.value)} disabled={lockedOrder}>
          <option value="">{l('Select individual orders', 'اختر طلبات فردية')}</option>
          {loads.filter(item => item.status === 'PLANNED' || item.id === trip?.loadId).map(item =>
            <option key={item.id} value={item.id}>{item.reference} · {item.name ?? l('Consolidated load', 'حمولة مدمجة')} · {item.orderIds.length}</option>)}
        </SelectField>
        <div className="tr-actions transport-builder-fill">
          <button type="button" className="small-button" onClick={() => fillFromOrders(linked)} disabled={lockedOrder || !linked.length || saving}>{l('Fill from linked orders', 'تعبئة من الطلبات المرتبطة')}</button>
        </div>
      </fieldset>
    </Block>
    <Block title={l('② Resources & schedule', '② الموارد والجدول')} className="transport-builder-section"
      text={l('Vehicle and crew assignments', 'تعيين المركبة والطاقم')}>
      <fieldset className="tr-grid" disabled={saving}>
        <SelectField searchable={locale} title={l('Truck / tractor', 'الشاحنة / القاطرة')} value={vehicleId} onChange={event => setVehicleId(event.target.value)}>
          <option value="">{l('Select a vehicle', 'اختر مركبة')}</option>{resources(lookups.vehicles, locale)}
        </SelectField>
        <SelectField searchable={locale} title={l('Trailer / asset', 'المقطورة / الأصل')} value={trailerId} onChange={event => setTrailerId(event.target.value)}>
          <option value="">{l('No trailer', 'دون مقطورة')}</option>{resources(lookups.trailers, locale)}
        </SelectField>
        {Boolean(lookups.containers?.length||trip?.containerId)&&
          <SelectField searchable={locale} title={l('Container','الحاوية')} value={containerId} onChange={event=>{
            const selected=event.target.value
            setContainerId(selected)
            const assigned=lookups.containers?.find(item=>item.id===selected)?.trailerId
            if(assigned) setTrailerId(assigned)
          }}>
            <option value="">{l('No container','دون حاوية')}</option>
            {trip?.containerId&&!lookups.containers?.some(item=>item.id===trip.containerId)&&
              <option value={trip.containerId}>{trip.containerCode} · {trip.containerName}</option>}
            {lookups.containers?.map(item=><option key={item.id} value={item.id}>
              {item.code} · {(locale==='ar'&&item.nameAr)||item.name} · {item.sizeFt} {l('ft','قدم')}
            </option>)}
          </SelectField>}
        <SelectField searchable={locale} title={l('Primary driver', 'السائق الأساسي')} value={driverId} onChange={event => {
          const selected=event.target.value
          setDriverId(selected)
          const preferred=lookups.drivers.find(driver=>driver.id===selected)?.defaultVehicleId
          const vehicle=lookups.vehicles.find(item=>item.id===preferred&&item.availability==='AVAILABLE')
          if (!vehicleId&&vehicle&&(!equipment||equipment==='ANY'||vehicle.equipment==='ANY'||vehicle.equipment===equipment)) {
            setVehicleId(vehicle.id)
          }
        }}>
          <option value="">{l('Select a driver', 'اختر سائقاً')}</option>{resources(lookups.drivers, locale)}
        </SelectField>
        <SelectField searchable={locale} title={l('Co-driver / helper', 'سائق إضافي / مساعد')} name="helperId" defaultValue={trip?.helperId ?? ''}>
          <option value="">{l('No helper', 'دون مساعد')}</option>{resources(lookups.drivers, locale)}
        </SelectField>
        <TextField title={branchTimeLabel(l('Planned dispatch date and time', 'تاريخ ووقت الانطلاق المخطط'))} type="datetime-local" value={dispatchAt} onChange={event => setDispatchAt(event.target.value)} />
        <SelectField title={l('Trip purpose / shift', 'الغرض من الرحلة / الوردية')} name="purpose" defaultValue={trip?.purpose ?? lookups.defaults?.defaultPurpose ?? 'CUSTOMER_DELIVERY'}>{choices(purposes, locale, trip?.purpose)}</SelectField>
      </fieldset>
    </Block>
    <section aria-labelledby="transport-builder-legs-heading">
      <div className="transport-builder-toolbar">
        <h2 id="transport-builder-legs-heading">{l('③ Trip legs & stop sequence', '③ مراحل الرحلة وتسلسل المحطات')}</h2>
        <div className="tr-actions">
        <button type="button" className="secondary" disabled={!linked.length || saving} onClick={() => {
          if (!stops.length || window.confirm(l('Replace the current stops with the linked order locations?', 'هل تريد استبدال المحطات الحالية بمواقع الطلبات المرتبطة؟'))) setStops(orderLegs(linked))
        }}>{l('Build stops from orders', 'إنشاء المحطات من الطلبات')}</button>
        <button type="button" className="secondary" onClick={() => setStops(previous => [...previous, blankLeg()])} disabled={saving}>{l('+ Add leg / stop', '+ إضافة مرحلة / محطة')}</button>
        </div>
      </div>
      {!stops.length && <Empty locale={locale}>{l('Add stops or start with the linked order locations.', 'أضف المحطات أو ابدأ بمواقع الطلبات المرتبطة.')}</Empty>}
      <ol className="tr-leg-list">{stops.map((stop, index) => <li className="panel tr-leg" key={stop.key}>
        <div className="tr-leg-header">
          <h3>{l('Leg', 'المرحلة')} {index + 1}<span className="transport-builder-stop-type">{choiceLabel(stopTypes, stop.type, locale)}</span></h3>
          <div className="tr-actions">
            <button type="button" className="small-button" onClick={() => moveStop(index, -1)} disabled={index === 0 || saving} aria-label={l('Move stop up', 'نقل المحطة لأعلى')}>↑</button>
            <button type="button" className="small-button" onClick={() => moveStop(index, 1)} disabled={index === stops.length - 1 || saving} aria-label={l('Move stop down', 'نقل المحطة لأسفل')}>↓</button>
            <button type="button" className="small-button tr-danger" onClick={() => setStops(previous => previous.filter(item => item.key !== stop.key))} disabled={saving}>{l('Remove', 'إزالة')}</button>
          </div>
        </div>
        <fieldset className="tr-grid" disabled={saving}>
          <SelectField title={l('Stop type', 'نوع المحطة')} value={stop.type} onChange={event => changeStop(index, { type: event.target.value })}>{choices(stopTypes, locale, stop.type)}</SelectField>
          {(locations.length > 0 || stop.locationId) && <MasterPicker locale={locale} title={l('Saved site', 'الموقع المحفوظ')}
            items={locations} value={stop.locationId ?? ''} empty={l('Enter a one-off site', 'أدخل موقعاً لمرة واحدة')}
            onChange={id => {
              const site = locations.find(item => item.id === id)
              changeStop(index, site ? { locationId: site.id, location: site.name, dwellMinutes: masterNumber(site, 'dwellMinutes') ?? stop.dwellMinutes,
                contact: masterText(site, 'contactName') || null, instructions: masterText(site, 'dockInstructions') || null } : { locationId: null })
            }} />}
          <TextField title={l('Location / site', 'الموقع')} value={stop.location} readOnly={!!stop.locationId}
            onChange={event => changeStop(index, { location: event.target.value })} maxLength={240} required />
          <TextField title={branchTimeLabel(l('Appointment', 'الموعد'))} type="datetime-local" value={stop.appointmentAt ?? ''} onChange={event => changeStop(index, { appointmentAt: event.target.value })} />
          <TextField title={l('Dwell time (minutes)', 'مدة الانتظار (دقيقة)')} type="number" min="0" step="1" value={stop.dwellMinutes} onChange={event => changeStop(index, { dwellMinutes: Number(event.target.value) })} />
          <TextField title={l('Load action and unit', 'إجراء الحمولة والوحدة')} value={stop.loadAction ?? ''} onChange={event => changeStop(index, { loadAction: event.target.value })} maxLength={240} />
          <TextField title={l('Stop quantity', 'كمية المحطة')} type="number" min="0" step="0.01" value={stop.quantity ?? ''} onChange={event => changeStop(index, { quantity: event.target.value === '' ? null : Number(event.target.value) })} />
          <TextField title={l('Contact / gate reference', 'جهة الاتصال / مرجع البوابة')} value={stop.contact ?? ''} onChange={event => changeStop(index, { contact: event.target.value })} maxLength={240} wide />
          <TextArea title={l('Stop instructions / remarks', 'تعليمات المحطة / ملاحظات')} value={stop.instructions ?? ''} onChange={event => changeStop(index, { instructions: event.target.value })} maxLength={4000} />
        </fieldset>
      </li>)}</ol>
    </section>
    <div className="transport-builder-review">
    <Block title={l('④ Cost estimate & trip notes', '④ التكلفة المقدرة وملاحظات الرحلة')} className="transport-builder-section">
      <fieldset className="tr-grid" disabled={saving}>
        {([
          ['estimatedFuel', l('Estimated fuel', 'الوقود المقدر')],
          ['estimatedDriverPay', l('Driver pay / allowance', 'أجر السائق / البدل')],
          ['estimatedTolls', l('Road tolls / permits', 'رسوم الطرق / التصاريح')],
          ['estimatedOther', l('Other trip costs', 'تكاليف الرحلة الأخرى')],
        ] as const).map(([key, field]) => <TextField key={key} title={`${field} (${currency})`} name={key} type="number" min="0" step="0.01" value={costs[key]} onChange={event => setCosts(previous => ({ ...previous, [key]: event.target.value }))} />)}
        <TextArea title={l('Dispatch notes / customer instructions', 'ملاحظات الإرسال / تعليمات العميل')} name="notes" maxLength={4000} defaultValue={trip?.notes ?? ''} />
      </fieldset>
    </Block>
    <aside className="transport-builder-validation" aria-labelledby="transport-builder-validation-heading">
      <h2 id="transport-builder-validation-heading"><span aria-hidden="true">✧</span>{l('Pre-dispatch validation', 'التحقق قبل الإرسال')}</h2>
      <p>{l('Planning checks vehicle and driver availability, licence and permit validity, equipment capacity and stop appointments.', 'يتحقق التخطيط من توفر المركبة والسائق وصلاحية الرخص والتصاريح وسعة المعدات ومواعيد المحطات.')}</p>
      <dl className="transport-builder-estimates">
        <div><dt>{l('Estimated trip costs', 'تكاليف الرحلة المقدرة')}</dt><dd>{money(subtotal, locale, currency)}</dd></div>
        <div><dt>{l('Estimated margin', 'الهامش المقدر')}</dt><dd>{money(Number(rate) - subtotal, locale, currency)}</dd></div>
      </dl>
      {tooHeavy && <p className="tr-error" role="alert">{l('Trip weight exceeds vehicle or trailer capacity.', 'يتجاوز وزن الرحلة سعة المركبة أو المقطورة.')}</p>}
      {licenceExpired && <p className="tr-error" role="alert">{l('The primary driver’s licence expires before the planned dispatch.', 'تنتهي رخصة السائق الأساسي قبل موعد الانطلاق المخطط.')}</p>}
    </aside>
    </div>
      {error && <p role="alert" className="tr-error">{error}</p>}
      <div className="tr-actions transport-builder-actions">
        <button type="button" className="secondary" onClick={onCancel} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
        {(!trip || trip.status === 'DRAFT') && <button type="submit" value="DRAFT" className="secondary" disabled={saving}>{l('Save as draft', 'حفظ كمسودة')}</button>}
        <button type="submit" value="PLANNED" className="primary" disabled={saving || tooHeavy || licenceExpired}>{saving ? l('Saving…', 'جارٍ الحفظ…') : !trip ? l('Validate & create trip', 'التحقق وإنشاء الرحلة') : trip.status === 'PLANNED' ? l('Validate and save', 'التحقق والحفظ') : l('Validate and plan trip', 'التحقق وتخطيط الرحلة')}</button>
      </div>
    </form>
    </RecordDrawerHistory>
  </div>
}
