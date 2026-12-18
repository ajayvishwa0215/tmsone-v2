import { branchTimeLabel } from './regional'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { CancellationDrawer } from './cancellation-drawer'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { TransactionPrintButton } from './transaction-print'
import { masterText, optionName, transportMasterUrl } from './master-data-catalog'
import { MasterPicker, useMasterChoices } from './master-data-picker'
import {
  body, choiceLabel, displayTime, documentKinds, equipmentOptions, errorText, eventTypes, formattedNumber, label,
  money, nowInBranch, objectives, optionalText, purposes, stopTypes, textOf, tripAttendanceEvents, units,
} from './transport-model'
import type { Load, Locale, Lookups, Order, Trip, TripEvent } from './transport-model'
import { RecordReadFeedback, TransportBoard, TransportRegister, transportRegisterColumns } from './transport-orders'
import type { WorkspaceActions } from './transport-orders'
import { useTransportRead, useTransportRegister } from './transport-server-register'
import { ResourceEditor, TripEditor } from './transport-trip-editor'
import { CarrierRecoveryDrawer } from './transport-carrier-recovery'
import { BorderClearance } from './transport-border-clearance'
import type { BorderCheckpoint } from './transport-border-clearance'
import { TripDispatchPolicy } from './dispatch-policy-trip'
import { Block, Empty, Facts, Metrics, SearchBar, SelectField, Status, TextArea, TextField, choices } from './transport-ui'

type TripAction = {
  action: 'PLAN' | 'DISPATCH' | 'DEPART' | 'ARRIVE_STOP' | 'COMPLETE_STOP' | 'ADD_EVENT' | 'CLOSE' | 'ADJUST_ETA'
  stopId?: string | null
  eventType?: string
  occurredAt?: string | null
  eta?: string | null
  note?: string | null
  reasonCodeId?: string | null
}

const activeStatuses = ['DISPATCHED', 'IN_TRANSIT', 'DELAYED', 'DELIVERED']
const inMotion = ['DISPATCHED', 'IN_TRANSIT', 'DELAYED']
type TripRegisterRow = Pick<Trip, 'id' | 'reference' | 'status' | 'cargoDescription' | 'vehicleName' | 'trailerName' | 'driverName' | 'plannedDispatchAt' | 'latestEta'> & {
  firstOrderReference: string | null; orderCount: number; firstStopLocation: string | null; lastStopLocation: string | null;
  stopCount: number; routeName: string | null;
}

const lifecycleEvents = [
  ...eventTypes,
  ...tripAttendanceEvents,
  { value: 'DRAFT_SAVED', en: 'Draft trip saved', ar: 'تم حفظ مسودة الرحلة' },
  { value: 'PLANNED', en: 'Trip planned', ar: 'تم تخطيط الرحلة' },
  { value: 'ROUTE_SELECTED', en: 'Route selected', ar: 'تم اختيار المسار' },
  { value: 'DISPATCHED', en: 'Trip dispatched', ar: 'تم إرسال الرحلة' },
  { value: 'DEPARTED', en: 'Trip departed', ar: 'انطلقت الرحلة' },
  { value: 'STOP_ARRIVED', en: 'Arrived at stop', ar: 'وصول إلى المحطة' },
  { value: 'STOP_COMPLETED', en: 'Stop completed', ar: 'اكتملت المحطة' },
  { value: 'POD_RECORDED', en: 'Proof of delivery recorded', ar: 'تم تسجيل إثبات التسليم' },
  { value: 'PARTIAL_DELIVERY_RECORDED', en: 'Partial delivery recorded', ar: 'تم تسجيل تسليم جزئي' },
  { value: 'ASSIGNMENT_CHANGED', en: 'Trip assignment changed', ar: 'تم تغيير تعيين الرحلة' },
  { value: 'CARRIER_RECOVERY_APPROVED', en: 'Carrier recovery approved', ar: 'تم اعتماد استرداد الرحلة من الناقل' },
  { value: 'PRIMARY_HUB_PLANNED', en: 'Primary hub planned', ar: 'تم تخطيط المحطة الرئيسية' },
  { value: 'CARGO_HANDED_OFF', en: 'Cargo handed off', ar: 'تم نقل عهدة البضاعة' },
  { value: 'CARGO_HANDOFF_PLANNED', en: 'Cargo handoff planned', ar: 'تم تخطيط نقل عهدة البضاعة' },
  { value: 'BORDER_REGISTERED', en: 'Border crossing registered', ar: 'تم تسجيل المعبر الحدودي' },
  { value: 'CUSTOMS_HELD', en: 'Customs hold recorded', ar: 'تم تسجيل الإيقاف الجمركي' },
  { value: 'CUSTOMS_RELEASED', en: 'Customs release recorded', ar: 'تم تسجيل الإفراج الجمركي' },
  { value: 'BORDER_CONTINUED', en: 'Continued with same truck', ar: 'تمت المتابعة بالشاحنة نفسها' },
  { value: 'BORDER_HANDOFF', en: 'Border carrier handoff', ar: 'تم تسليم العهدة إلى الناقل عند المعبر' },
  { value: 'BORDER_HANDOFF_PLANNED', en: 'Onward trip drafted after border handoff', ar: 'أُعدت مسودة الرحلة التالية بعد تسليم العهدة عند المعبر' },
  { value: 'MULTIMODAL_TERMINAL_HANDOFF', en: 'Terminal accepted custody', ar: 'استلمت المحطة عهدة الشحنة' },
  { value: 'MULTIMODAL_ROAD_HANDOFF', en: 'Cargo released to final road leg', ar: 'تم تسليم البضاعة لمرحلة النقل البري الأخيرة' },
  { value: 'DELIVERED', en: 'Trip delivered', ar: 'تم تسليم الرحلة' },
  { value: 'CLOSED', en: 'Trip closed', ar: 'أغلقت الرحلة' },
  { value: 'CANCELLED', en: 'Trip cancelled', ar: 'ألغيت الرحلة' },
  { value: 'DOCUMENT_ATTACHED', en: 'Document attached', ar: 'تم إرفاق المستند' },
]

export function TripTimeline({ locale, events, trip }: { locale: Locale; events: TripEvent[]; trip?: Trip }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return events.length ? <ol className="tr-timeline">
    {[...events].sort((first, second) => second.occurredAt.localeCompare(first.occurredAt)).map(event => {
      const stop = trip?.stops.find(item => item.id === event.stopId)
      return <li key={event.id}>
        <b>{choiceLabel(lifecycleEvents, event.eventType, locale)}{stop ? ` · ${stop.location}` : ''}</b>
        <time className="tr-secondary">{displayTime(event.occurredAt, locale)}</time>
        {event.eta && <small className="tr-secondary">{l('ETA', 'وقت الوصول المتوقع')} · {displayTime(event.eta, locale)}</small>}
        {event.reasonSnapshot && <p><bdi>{event.reasonSnapshot.code}</bdi> · {optionName(event.reasonSnapshot, locale)}</p>}
        {event.note && <p>{event.note}</p>}
      </li>
    })}
  </ol> : <Empty locale={locale}>{l('No execution events recorded yet.', 'لم تُسجّل أحداث تنفيذ بعد.')}</Empty>
}

function EventEditor({ base, locale, trip, mode, onCancel, onSubmit }: {
  base: string
  locale: Locale
  trip: Trip
  mode: 'event' | 'eta'
  onCancel: () => void
  onSubmit: (action: TripAction) => Promise<void>
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [eventType, setEventType] = useState(mode === 'eta' ? 'ETA' : 'NOTE')
  const reasons = useMasterChoices(transportMasterUrl(base), 'REASON_CODE').filter(item => masterText(item, 'context') === 'DELAY')
  const executionActive = inMotion.includes(trip.status)
  const availableEvents = eventTypes.filter(item => executionActive
    ? item.value !== 'RESUME' || trip.status === 'DELAYED'
    : ['ETA', 'NOTE'].includes(item.value))
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    setSaving(true)
    setError('')
    try {
      await onSubmit({
        action: mode === 'eta' ? 'ADJUST_ETA' : 'ADD_EVENT',
        occurredAt: optionalText(form, 'occurredAt'),
        eventType,
        stopId: optionalText(form, 'stopId'),
        eta: optionalText(form, 'eta'),
        note: optionalText(form, 'note'),
        reasonCodeId: eventType === 'DELAY' ? optionalText(form, 'reasonCodeId') : null,
      })
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }
  return <EntryDrawer title={mode === 'eta' ? l('Update estimated arrival', 'تحديث الوصول المتوقع') : l('Record trip event', 'سجّل حدث الرحلة')}
    description={trip.reference} onClose={onCancel} busy={saving}>
  <form onSubmit={submit} className="tr-no-print">
    <fieldset disabled={saving} className="tr-grid">
      <legend>{mode === 'eta' ? l('Arrival estimate', 'تقدير الوصول') : l('Event details', 'تفاصيل الحدث')}</legend>
      {mode === 'event' && <SelectField title={l('Event type', 'نوع الحدث')} value={eventType} onChange={event => setEventType(event.target.value)}>{choices(availableEvents, locale, eventType)}</SelectField>}
      {executionActive && <SelectField title={l('Related stop', 'المحطة المرتبطة')} name="stopId">
        <option value="">{l('Whole trip', 'الرحلة كاملة')}</option>
        {trip.stops.map(stop => <option value={stop.id} key={stop.id}>{stop.sequence} · {stop.location}</option>)}
      </SelectField>}
      <TextField title={branchTimeLabel(l('Recorded date and time', 'تاريخ ووقت التسجيل'))} name="occurredAt" type="datetime-local" defaultValue={nowInBranch()} required />
      <TextField title={branchTimeLabel(l('New ETA', 'موعد الوصول المتوقع الجديد'))} name="eta" type="datetime-local" required={mode === 'eta' || eventType === 'ETA'} />
      {eventType === 'DELAY' && reasons.length > 0 && <MasterPicker title={l('Delay reason code', 'رمز سبب التأخير')}
        locale={locale} name="reasonCodeId" items={reasons} empty={l('Enter a reason in notes', 'أدخل السبب في الملاحظات')} />}
      <TextArea title={l('Notes / reason / reference', 'ملاحظات / سبب / مرجع')} name="note" maxLength={4000} required={eventType === 'DELAY' || eventType === 'NOTE'} />
    </fieldset>
    {error && <p className="tr-error" role="alert">{error}</p>}
    <div className="tr-actions tr-submit entry-actions">
      <button type="button" className="secondary" onClick={onCancel} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
      <button type="submit" className="primary" disabled={saving}>{mode === 'eta' ? l('Save ETA', 'حفظ موعد الوصول') : l('Save event', 'حفظ الحدث')}</button>
    </div>
  </form>
  </EntryDrawer>
}

function DocumentEditor({ locale, base, trip, onClose, onSaved }: {
  locale: Locale
  base: string
  trip: Trip
  onClose: () => void
  onSaved: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [saved, setSaved] = useState(false)
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const element = event.currentTarget
    const form = new FormData(element)
    const file = form.get('file')
    setError('')
    setSaved(false)
    if (!(file instanceof File) || !file.size || file.size > 8 * 1024 * 1024) {
      setError(l('Select a file up to 8 MB.', 'اختر ملفاً لا يتجاوز 8 ميغابايت.'))
      return
    }
    setSaving(true)
    try {
      await api(`${base}/trips/${trip.id}/documents`, { method: 'POST', body: form })
      setSaved(true)
      element.reset()
      onSaved()
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }
  return <EntryDrawer title={l('Attach trip document', 'إرفاق مستند رحلة')} description={trip.reference} busy={saving} onClose={onClose}>
  <form onSubmit={submit} className="tr-no-print">
    <fieldset className="tr-grid" disabled={saving}>
      <legend>{l('Document details', 'تفاصيل المستند')}</legend>
      <SelectField title={l('Document kind', 'نوع المستند')} name="kind" defaultValue="SUPPORTING">{choices(documentKinds, locale)}</SelectField>
      <TextField title={l('Signed document or photo (up to 8 MB)', 'مستند موقّع أو صورة (حتى 8 ميغابايت)')} type="file"
        accept=".pdf,.jpg,.jpeg,.png,.webp,.gif" name="file" required />
    </fieldset>
    {saved && <p className="tr-success" role="status">{l('Document attached.', 'تم إرفاق المستند.')}</p>}
    {error && <p className="tr-error" role="alert">{error}</p>}
    <div className="tr-actions tr-submit entry-actions">
      <button className="secondary" type="button" onClick={onClose} disabled={saving}>{l('Close', 'إغلاق')}</button>
      <button className="primary" type="submit" disabled={saving}>{l('Attach document', 'إرفاق المستند')}</button>
    </div>
  </form>
  </EntryDrawer>
}

function ReassignmentDrawer({ trip, base, locale, lookups, onClose, onSaved }: {
  trip: Trip; base: string; locale: Locale; lookups: Lookups; onClose: () => void; onSaved: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [requestKey] = useState(() => crypto.randomUUID())
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      await api(`${base}/trips/${trip.id}/reassign`, body('POST', {
        requestKey, expectedVehicleId: trip.vehicleId, expectedDriverId: trip.driverId,
        vehicleId: textOf(fields, 'vehicleId'), driverId: textOf(fields, 'driverId'),
        reason: textOf(fields, 'reason'), safetyConfirmed: fields.has('safetyConfirmed'),
      }))
      onSaved()
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }
  return <EntryDrawer title={l('Reassign active trip', 'أعد تعيين الرحلة النشطة')} description={trip.reference} onClose={onClose} busy={busy}>
    <form onSubmit={submit}>
      <fieldset disabled={busy} className="tr-grid">
        <legend>{l('Replacement vehicle or primary driver', 'المركبة البديلة أو السائق الرئيسي')}</legend>
        <SelectField searchable={locale} name="vehicleId" title={l('Vehicle', 'المركبة')} defaultValue={trip.vehicleId ?? ''} required>
          <option value={trip.vehicleId ?? ''}>{trip.vehicleName}</option>
          {lookups.vehicles.filter(item => item.id !== trip.vehicleId && item.availability === 'AVAILABLE')
            .map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
        </SelectField>
        <SelectField searchable={locale} name="driverId" title={l('Primary driver', 'السائق الرئيسي')} defaultValue={trip.driverId ?? ''} required>
          <option value={trip.driverId ?? ''}>{trip.driverName}</option>
          {lookups.drivers.filter(item => item.id !== trip.driverId && item.id !== trip.helperId && item.availability === 'AVAILABLE')
            .map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
        </SelectField>
        <TextArea name="reason" title={l('Reason and transfer details', 'السبب وتفاصيل النقل')} required maxLength={2000} />
        <label className="tr-wide"><input name="safetyConfirmed" type="checkbox" required /> {l('I confirm safe transfer and have arranged the renewed inspection.', 'أؤكد النقل الآمن وترتيب الفحص الجديد.')}</label>
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions tr-submit entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={onClose}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l('Save reassignment', 'احفظ إعادة التعيين')}</button>
      </div>
    </form>
  </EntryDrawer>
}

function TripDetails({ trip, base, locale, currency, canUpdate, canDispatch, canApprovePolicy, canViewHistory, refresh, onNavigate,
  onEdit, onClose, activeOnly, lookups, revision, timeZone, countryCode }: WorkspaceActions & {
  trip: Trip
  canDispatch: boolean
  canApprovePolicy: boolean
  activeOnly: boolean
  onEdit: () => void
  lookups: Lookups
  revision: number
  timeZone: string
  countryCode?: string
  onClose: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [editorMode, setEditorMode] = useState<'event' | 'eta' | null>(null)
  const [cancelling, setCancelling] = useState(false)
  const [costing, setCosting] = useState(false)
  const [stopEventId, setStopEventId] = useState('')
  const [showAttachment, setShowAttachment] = useState(false)
  const [reassigning, setReassigning] = useState(false)
  const [carrierRecovering, setCarrierRecovering] = useState(false)
  const [showPolicy, setShowPolicy] = useState(false)
  const [policyRevision, setPolicyRevision] = useState(0)
  const nextStop = trip.stops.find(stop => stop.status !== 'COMPLETED')
  const hasBorder = trip.stops.some(stop => stop.type === 'BORDER_CHECKPOINT')
  const borderEndpoint = `${base}/trips/${trip.id}/border-checkpoints`
  const border = useTransportRead<BorderCheckpoint[]>(hasBorder ? borderEndpoint : undefined, revision)
  const borderBlocksDeparture = border.data?.some(checkpoint => checkpoint.stopStatus === 'ARRIVED' && checkpoint.history.length > 0)
  const editable = ['DRAFT', 'PLANNED'].includes(trip.status)
  const mayRecordEvent = !['CANCELLED', 'CLOSED'].includes(trip.status)
  const pendingOrders = trip.orders.filter(order => !['DELIVERED', 'CLOSED'].includes(order.status))
  const trackingOrder = pendingOrders[0] ?? trip.orders[0]

  async function runAction(payload: TripAction) {
    await api(`${base}/trips/${trip.id}/actions`, body('POST', payload))
    setNotice(l('Trip updated.', 'تم تحديث الرحلة.'))
    refresh()
  }
  async function action(payload: TripAction) {
    setBusy(true)
    setError('')
    setNotice('')
    try {
      await runAction(payload)
    } catch (failure) {
      const message=errorText(failure,locale)
      setError(message.startsWith('Dispatch is blocked.') ? l('Dispatch is blocked. Review the findings below.', 'الإرسال محظور. راجع النتائج أدناه.') : message)
      if (payload.action==='DISPATCH') setShowPolicy(true)
    } finally {
      if (payload.action==='DISPATCH') setPolicyRevision(value=>value+1)
      setBusy(false)
    }
  }
  const actionButton = (value: TripAction['action'], title: string, primary = false) => <button type="button"
    className={primary ? 'primary' : 'secondary'}
    disabled={busy} onClick={() => void action({ action: value })}>{title}</button>

  return <EntryDrawer title={`${l('Trip control sheet', 'ورقة التحكم بالرحلة')} · ${trip.reference}`} onClose={onClose} busy={busy} wide>
    <article className="tr-stack tr-printable" aria-label={`${l('Trip control sheet', 'ورقة التحكم بالرحلة')} ${trip.reference}`}>
    <Block title={l('Trip details', 'تفاصيل الرحلة')} actions={<div className="tr-actions tr-no-print">
      <RecordHistoryButton base={base} kind="TRIP" id={trip.id} title={trip.reference} locale={locale} enabled={canViewHistory} />
      <TransactionPrintButton base={base} type="TRIP_SHEET" id={trip.id} locale={locale}
        caption={l('Print trip sheet', 'طباعة ورقة الرحلة')} reference={trip.reference} />
      <button type="button" className="secondary" onClick={() => window.print()}>{l('Print screen', 'طباعة الشاشة')}</button>
      {trackingOrder && <button type="button" className="secondary" onClick={() => onNavigate('tracking', trackingOrder.id)}>{l('Track shipment', 'تتبع الشحنة')}</button>}
      {editable && canUpdate && <button type="button" className="secondary" onClick={onEdit}>{l('Edit trip sheet', 'تعديل ورقة الرحلة')}</button>}
      {!activeOnly && <button type="button" className="secondary" onClick={() => onNavigate('routes', trip.id)}>{l('Route comparison', 'مقارنة المسارات')}</button>}
      <button type="button" className="secondary" aria-expanded={showPolicy} onClick={()=>setShowPolicy(value=>!value)}>
        {l('Dispatch policy','سياسة الإرسال')}
      </button>
    </div>}>
      <Facts entries={[
        { label: l('Status', 'الحالة'), value: <Status value={trip.status} locale={locale} /> },
        { label: l('Truck / tractor', 'الشاحنة / القاطرة'), value: trip.vehicleName },
        { label: l('Trailer', 'المقطورة'), value: trip.trailerName },
        { label: l('Driver / helper', 'السائق / المساعد'), value: [trip.driverName, trip.helperName].filter(Boolean).join(' / ') || '—' },
        ...(trip.awardedCarrierName ? [{ label: l('Awarded carrier', 'الناقل الفائز'), value: [trip.awardedCarrierName, trip.carrierTenderReference].filter(Boolean).join(' · ') }] : []),
        { label: l('Cargo', 'البضاعة'), value: trip.cargoDescription },
        { label: l('Weight / quantity', 'الوزن / الكمية'), value: `${formattedNumber(trip.weightTonnes, locale)} ${l('t', 'طن')} · ${formattedNumber(trip.quantity, locale)} ${choiceLabel(units, trip.unit, locale)}` },
        { label: l('Equipment', 'المعدات'), value: choiceLabel(equipmentOptions, trip.equipment, locale) },
        { label: l('Trip purpose', 'الغرض من الرحلة'), value: choiceLabel(purposes, trip.purpose, locale) },
        { label: branchTimeLabel(l('Planned dispatch', 'الانطلاق المخطط')), value: displayTime(trip.plannedDispatchAt, locale) },
        { label: branchTimeLabel(l('Latest ETA', 'آخر موعد وصول متوقع')), value: displayTime(trip.latestEta, locale) },
        { label: l('Selected route', 'المسار المحدد'), value: trip.route ? `${trip.route.routeName} · ${formattedNumber(trip.route.distanceKm, locale)} ${l('km', 'كم')}` : null },
        { label: l('Dispatch instructions', 'تعليمات الإرسال'), value: trip.notes },
      ]} />
      {notice && <p className="tr-success tr-no-print" role="status">{notice}</p>}
      {error && <p className="tr-error tr-no-print" role="alert">{error}</p>}
      <div className="tr-actions tr-submit tr-no-print">
        {trip.status === 'DRAFT' && canUpdate && actionButton('PLAN', l('Validate and plan', 'التحقق والتخطيط'), true)}
        {trip.status === 'PLANNED' && canDispatch && actionButton('DISPATCH', l('Dispatch trip', 'إرسال الرحلة'), true)}
        {trip.status === 'DISPATCHED' && canUpdate && actionButton('DEPART', l('Record departure', 'تسجيل المغادرة'), true)}
        {trip.status === 'DELAYED' && canUpdate && !borderBlocksDeparture && actionButton('DEPART', l('Resume trip', 'استئناف الرحلة'), true)}
        {canDispatch && inMotion.includes(trip.status) && !trip.awardedCarrierName &&
          <button type="button" className="secondary" onClick={() => setReassigning(true)}>{l('Reassign vehicle or driver', 'أعد تعيين المركبة أو السائق')}</button>}
        {canDispatch && (trip.hasCarrierRecovery || (trip.carrierAwardId && inMotion.includes(trip.status))) &&
          <button type="button" className="secondary" onClick={() => setCarrierRecovering(true)}>{l('Carrier recovery', 'استرداد الرحلة من الناقل')}</button>}
        {mayRecordEvent && canUpdate && <button type="button" className="secondary" onClick={() => setEditorMode('eta')}>{l('Update ETA', 'تحديث موعد الوصول')}</button>}
        {trip.status === 'DELIVERED' && canUpdate && actionButton('CLOSE', l('Close trip', 'إغلاق الرحلة'), true)}
        {editable && canUpdate && !trip.incomingHandoff && <button type="button" className="secondary tr-danger"
          disabled={busy} onClick={() => setCancelling(true)}>{l('Cancel trip', 'إلغاء الرحلة')}</button>}
      </div>
      {cancelling && <CancellationDrawer base={base} endpoint={`${base}/trips/${trip.id}/actions`}
        locale={locale} title={l('Cancel trip', 'إلغاء الرحلة')} reference={trip.reference}
        explanation={l('The trip will be cancelled and its orders released from the trip.', 'ستُلغى الرحلة وتُفكّ ارتباطات الطلبات بها.')}
        onClose={() => setCancelling(false)} onSaved={() => {
          setCancelling(false); setError(''); setNotice(l('Trip cancelled.', 'تم إلغاء الرحلة.')); refresh()
        }} />}
      {editorMode === 'eta' && <EventEditor key="eta" base={base} locale={locale} trip={trip} mode="eta" onCancel={() => setEditorMode(null)}
        onSubmit={async payload => { await runAction(payload); setEditorMode(null) }} />}
    </Block>
    {showPolicy && <TripDispatchPolicy base={base} tripId={trip.id} locale={locale} revision={policyRevision}
      mayRecordEvidence={editable&&canDispatch} mayApprove={trip.status==='PLANNED'&&canDispatch&&canApprovePolicy}/>}
    {reassigning && <ReassignmentDrawer trip={trip} locale={locale} lookups={lookups} base={base} onClose={() => setReassigning(false)}
      onSaved={() => { setReassigning(false); setNotice(l('Trip reassigned.', 'أعيد تعيين الرحلة.')); refresh() }} />}
    {carrierRecovering && <CarrierRecoveryDrawer trip={trip} locale={locale} lookups={lookups} base={base}
      onClose={() => setCarrierRecovering(false)} refresh={refresh} />}
    {!!trip.assignmentHistory?.length && <Block title={l('Assignment history', 'سجل التعيينات')}>
      <ul className="tr-linked">{trip.assignmentHistory.map(item => <li key={item.id}>
        <div><b>{item.previousVehicle} → {item.vehicle} · {item.previousDriver} → {item.driver}</b>
          <small className="tr-secondary">{displayTime(item.createdAt, locale)}</small><p>{item.reason}</p></div>
      </li>)}</ul>
    </Block>}
    {hasBorder && <BorderClearance endpoint={borderEndpoint} trip={trip} locale={locale} timeZone={timeZone}
      countryCode={countryCode} checkpoints={border.data} loading={border.loading} failure={border.failure}
      canDispatch={canDispatch} refresh={refresh} onOpenTrip={id => onNavigate('trips', id)} />}
    <div className="tr-two">
      <Block title={l('Leg sequence and execution', 'تسلسل المحطات والتنفيذ')} actions={mayRecordEvent && canUpdate &&
        <button type="button" className="secondary tr-no-print" onClick={() => setEditorMode('event')}>{l('+ Add event', '+ إضافة حدث')}</button>}>
        {!trip.stops.length && <Empty locale={locale}>{l('No stops are on this draft.', 'لا توجد محطات في هذه المسودة.')}</Empty>}
        <ol className="tr-linked">{trip.stops.map(stop => <li key={stop.id} className="tr-stop-summary">
          <div>
            <b>{stop.sequence} · {choiceLabel(stopTypes, stop.type, locale)} · {stop.location}</b>
            <small className="tr-secondary">{displayTime(stop.appointmentAt, locale)} · {l('Dwell', 'انتظار')} {stop.dwellMinutes} {l('min', 'د')}</small>
            {(stop.loadAction || stop.quantity != null) && <small className="tr-secondary">{stop.loadAction ?? l('Quantity', 'الكمية')} · {stop.quantity == null ? '—' : formattedNumber(stop.quantity, locale)}</small>}
            {stop.contact && <small className="tr-secondary">{l('Contact / reference', 'جهة الاتصال / المرجع')} · {stop.contact}</small>}
            {stop.instructions && <p>{stop.instructions}</p>}
            {stop.arrivedAt && <small className="tr-secondary">{l('Arrived', 'الوصول')} · {displayTime(stop.arrivedAt, locale)}</small>}
            {stop.completedAt && <small className="tr-secondary">{l('Completed', 'الاكتـمال')} · {displayTime(stop.completedAt, locale)}</small>}
          </div>
          <div className="tr-actions">
            <Status value={stop.status} locale={locale} />
            {trip.events.some(event => event.stopId === stop.id) && <button type="button" className="small-button tr-no-print"
              aria-pressed={stopEventId === stop.id} onClick={() => setStopEventId(value => value === stop.id ? '' : stop.id)}>{l('Events', 'الأحداث')}</button>}
            {canUpdate && inMotion.includes(trip.status) && nextStop?.id === stop.id && <>
              {stop.status === 'PENDING' && <button type="button" className="small-button tr-no-print" disabled={busy} onClick={() => void action({ action: 'ARRIVE_STOP', stopId: stop.id })}>{l('Record arrival', 'تسجيل الوصول')}</button>}
              {stop.status === 'ARRIVED' && (stop.type !== 'BORDER_CHECKPOINT' ||
                Boolean(border.data && !border.loading && !border.failure && !border.data.find(item => item.stopId === stop.id)?.history.length)) &&
                <button type="button" className="primary tr-no-print" disabled={busy} onClick={() => void action({ action: 'COMPLETE_STOP', stopId: stop.id })}>{l('Complete stop', 'إكمال المحطة')}</button>}
            </>}
          </div>
        </li>)}</ol>
        {editorMode === 'event' && <EventEditor key="event" base={base} locale={locale} trip={trip} mode="event" onCancel={() => setEditorMode(null)}
          onSubmit={async payload => { await runAction(payload); setEditorMode(null) }} />}
      </Block>
      <Block title={l('Trip P&L estimate', 'ربح وخسارة الرحلة المقدران')} actions={
        <button type="button" className="small-button tr-no-print" aria-expanded={costing} onClick={() => setCosting(value => !value)}>{costing ? l('Hide breakdown', 'إخفاء التفاصيل') : l('View costing breakdown', 'عرض تفاصيل التكلفة')}</button>
      }>
        <Facts entries={[
          { label: l('Revenue', 'الإيرادات'), value: money(trip.rate, locale, currency) },
          { label: l('Estimated total cost', 'إجمالي التكلفة المقدرة'), value: money(trip.costTotal, locale, currency) },
          { label: l('Estimated margin', 'الهامش المقدر'), value: `${money(trip.estimatedMargin, locale, currency)} · ${trip.rate ? formattedNumber(100 * trip.estimatedMargin / trip.rate, locale) : '0'}%` },
        ]} />
        {(costing || trip.route) && <Facts entries={[
          { label: l('Fuel', 'الوقود'), value: money(trip.estimatedFuel, locale, currency) },
          { label: l('Driver and allowance', 'السائق والبدل'), value: money(trip.estimatedDriverPay, locale, currency) },
          { label: l('Tolls and permits', 'الرسوم والتصاريح'), value: money(trip.estimatedTolls, locale, currency) },
          { label: l('Other expenses', 'مصروفات أخرى'), value: money(trip.estimatedOther, locale, currency) },
          ...(trip.route ? [
            { label: l('Route objective', 'هدف المسار'), value: choiceLabel(objectives, trip.route.objective, locale) },
            { label: l('Estimated empty distance', 'المسافة الفارغة المقدرة'), value: `${formattedNumber(trip.route.emptyKm, locale)} ${l('km', 'كم')}` },
          ] : []),
        ]} />}
      </Block>
    </div>
    <div className="tr-two">
      <Block title={stopEventId ? l('Selected stop events', 'أحداث المحطة المحددة') : l('Trip events', 'أحداث الرحلة')}
        actions={stopEventId && <button type="button" className="small-button tr-no-print" onClick={() => setStopEventId('')}>{l('Show all events', 'عرض جميع الأحداث')}</button>}>
        <TripTimeline locale={locale} trip={trip} events={stopEventId ? trip.events.filter(event => event.stopId === stopEventId) : trip.events} />
      </Block>
      <Block title={l('Documents and linked orders', 'المستندات والطلبات المرتبطة')} actions={canUpdate && !['CLOSED', 'CANCELLED'].includes(trip.status) &&
        <button className="secondary tr-no-print" type="button" onClick={() => setShowAttachment(true)}>{l('Attach trip document', 'إرفاق مستند رحلة')}</button>}>
        {showAttachment && canUpdate && !['CLOSED', 'CANCELLED'].includes(trip.status) &&
          <DocumentEditor base={base} trip={trip} locale={locale} onClose={() => setShowAttachment(false)} onSaved={refresh} />}
        <ul className="tr-linked">{trip.documents.map(doc => <li key={doc.id}>
          <div><b>{doc.fileName}</b><small className="tr-secondary">{choiceLabel(documentKinds, doc.kind, locale)} · {displayTime(doc.createdAt, locale)}</small></div>
          <a className="small-button tr-no-print" href={`${base}/trips/${trip.id}/documents/${doc.id}`} download>{l('Download', 'تنزيل')}</a>
        </li>)}</ul>
        <ul className="tr-linked">{trip.orders.map(order => <li key={order.id}>
          <div><b>{order.reference} · {order.customerName}</b>
            <small className="tr-secondary">{order.pickupLocation} → {order.deliveryLocation}</small>
          </div>
          <div className="tr-actions"><Status locale={locale} value={order.status} />
            <button type="button" className="small-button tr-no-print" onClick={() => onNavigate('tracking', order.id)}>{l('Tracking and POD', 'التتبع وإثبات التسليم')}</button>
          </div>
        </li>)}</ul>
      </Block>
    </div>
    </article>
  </EntryDrawer>
}

export function TripsWorkspace({
  base, locale, currency, canCreate, canUpdate, canDispatch, canApprovePolicy, canViewHistory, refresh, onNavigate, revision, lookups,
  initialId, initialMode, activeOnly = false, timeZone, countryCode,
}: WorkspaceActions & {
  revision: number
  lookups: Lookups
  canDispatch: boolean
  canApprovePolicy: boolean
  timeZone: string
  countryCode?: string
  initialId?: string
  initialMode?: 'new'
  activeOnly?: boolean
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const register = useTransportRegister<TripRegisterRow>({ base, kind: 'trips', locale, revision, scope: activeOnly ? { activeOnly: true } : undefined })
  const statusCounts = register.data?.statusCounts ?? {}
  const availableStatuses = Object.keys(statusCounts).filter(status => !activeOnly || activeStatuses.includes(status))
  const columns = transportRegisterColumns(locale, [
    ['reference', 'Trip ID', 'رقم الرحلة'], ['firstOrderReference', 'Orders', 'الطلبات'], ['vehicleName', 'Vehicle', 'المركبة'],
    ['driverName', 'Driver', 'السائق'], ['route', 'Route', 'المسار'], ['status', 'Status', 'الحالة', 'choice'],
  ], Object.fromEntries(availableStatuses.map(status => [status, statusCounts[status]])))
  const columnKeys = columns.map(column => column.key)
  const [openId, setOpenId] = useState(initialMode ? '' : initialId ?? '')
  const [editing, setEditing] = useState<Trip | 'new' | null>(canCreate && initialMode === 'new' ? 'new' : null)
  const [seedLoadId, setSeedLoadId] = useState(initialMode === 'new' ? initialId : undefined)
  const [showResources, setShowResources] = useState(false)
  const [notice, setNotice] = useState('')
  const newTripButton = useRef<HTMLButtonElement>(null)
  const returnToBoard = useRef(false)
  const detail = useTransportRead<Trip>(openId && !editing ? `${base}/trips/${openId}` : undefined, revision)
  const candidateOrders = useTransportRead<Order[]>(editing ? `${base}/orders` : undefined, revision)
  const candidateLoads = useTransportRead<Load[]>(editing ? `${base}/loads` : undefined, revision)
  const selected = detail.data
  const seedLoad = candidateLoads.data?.find(load => load.id === seedLoadId) ?? null

  useEffect(() => {
    if (editing || !returnToBoard.current) return
    returnToBoard.current = false
    window.scrollTo({ top: 0 })
    newTripButton.current?.focus({ preventScroll: true })
  }, [editing])

  function closeEditor() {
    returnToBoard.current = true
    setEditing(null)
    setSeedLoadId(undefined)
  }

  if (editing && (!candidateOrders.data || !candidateLoads.data)) return <div className="tr-feedback">
    {(candidateOrders.loading || candidateLoads.loading) && <p className="tr-note" role="status">{l('Loading branch transport data…', 'جارٍ تحميل بيانات نقل الفرع…')}</p>}
    {!!(candidateOrders.failure || candidateLoads.failure) && <p className="tr-error" role="alert">{errorText(candidateOrders.failure || candidateLoads.failure, locale)}</p>}
    <button type="button" className="secondary" onClick={closeEditor}>{l('Cancel', 'إلغاء')}</button>
  </div>

  if (editing && candidateOrders.data && candidateLoads.data) return <TripEditor key={editing === 'new' ? seedLoad?.id ?? 'new' : editing.id} base={base} locale={locale} currency={currency}
    trip={editing === 'new' ? null : editing} seedLoad={seedLoad} orders={candidateOrders.data} loads={candidateLoads.data} lookups={lookups} canViewHistory={canViewHistory}
    onCancel={closeEditor} onRefresh={refresh} onSave={async record => {
      const path = editing === 'new' ? `${base}/trips` : `${base}/trips/${editing.id}`
      const saved = await api<Trip>(path, body(editing === 'new' ? 'POST' : 'PUT', record))
      closeEditor()
      setOpenId(saved.id)
      setNotice(l('Trip sheet saved.', 'تم حفظ ورقة الرحلة.'))
      refresh()
    }} />

  return <>
    {activeOnly && <Metrics entries={[
      { label: l('Planned and draft', 'مخططة ومسودة'), value: formattedNumber((statusCounts.DRAFT ?? 0) + (statusCounts.PLANNED ?? 0), locale) },
      { label: l('Active trips', 'الرحلات النشطة'), value: formattedNumber(activeStatuses.reduce((total, status) => total + (statusCounts[status] ?? 0), 0), locale) },
      { label: l('Delayed trips', 'الرحلات المتأخرة'), value: formattedNumber(statusCounts.DELAYED ?? 0, locale) },
      { label: l('Ready to close', 'جاهزة للإغلاق'), value: formattedNumber(statusCounts.DELIVERED ?? 0, locale) },
    ]} />}
    {showResources && <ResourceEditor locale={locale} lookups={lookups} canCreate={canCreate} onClose={() => setShowResources(false)}
      onSave={async resource => { await api(`${base}/resources`, body('POST', resource)); refresh() }} />}
    <TransportBoard title={activeOnly ? l('Active trip board', 'لوحة الرحلات النشطة') : l('Trip board', 'لوحة الرحلات')}
      actions={!activeOnly && <>
        <button className="secondary" type="button" onClick={() => setShowResources(true)}>{l('Branch resources', 'موارد الفرع')}</button>
        {canCreate && <button ref={newTripButton} className="primary" type="button" onClick={() => { setSeedLoadId(undefined); setEditing('new') }}>{l('+ New multi-leg trip', '+ رحلة متعددة المحطات')}</button>}
      </>}>
      {notice && <p className="tr-success" role="status">{notice}</p>}
      <SearchBar locale={locale} text={register.search} setText={register.setSearch} status={register.status} setStatus={register.setStatus}
        values={availableStatuses} onRefresh={refresh} />
      <TransportRegister gridId="dispatch-trip-register" columnQueryKeys={columnKeys} locale={locale} rows={register.rows}
        remote={register.grid(columns, columnKeys)} error={register.error}
        empty={register.filtersActive ? l('No trips match the current filters.', 'لا توجد رحلات تطابق عوامل التصفية الحالية.') : l('No trips on this board.', 'لا توجد رحلات في هذه اللوحة.')}
        columns={[...columns.map(column => column.label), l('Trip sheet', 'ورقة الرحلة')]}
        row={trip => <tr key={trip.id}>
          <td><bdi><b>{trip.reference}</b></bdi><small className="tr-secondary">{trip.cargoDescription}</small></td>
          <td><bdi>{trip.firstOrderReference || '—'}</bdi>
            {trip.orderCount > 1 && <small className="tr-secondary">{l('Linked orders', 'الطلبات المرتبطة')} · {formattedNumber(trip.orderCount, locale)}</small>}
          </td>
          <td>{trip.vehicleName || '—'}<small className="tr-secondary">{trip.trailerName}</small></td>
          <td>{trip.driverName || '—'}</td>
          <td>{trip.stopCount > 1 ? <><bdi>{trip.firstStopLocation}</bdi> {locale === 'ar' ? '←' : '→'} <bdi>{trip.lastStopLocation}</bdi></>
            : trip.routeName || '—'}
            <small className="tr-secondary">{formattedNumber(trip.stopCount, locale)} {l('stops', 'محطات')} · {displayTime(trip.plannedDispatchAt, locale)}</small>
            {trip.latestEta && <small className="tr-secondary">{l('ETA', 'الوصول المتوقع')} · {displayTime(trip.latestEta, locale)}</small>}
          </td>
          <td><Status locale={locale} value={trip.status} /></td>
          <td><button className="small-button" type="button" aria-pressed={openId === trip.id} onClick={() => setOpenId(trip.id)}>{l('Open trip sheet', 'فتح ورقة الرحلة')}</button></td>
        </tr>} />
    </TransportBoard>
    {!selected && <RecordReadFeedback locale={locale} loading={detail.loading} error={detail.failure} onClose={() => setOpenId('')} />}
    {selected && <TripDetails key={selected.id} trip={selected} base={base} locale={locale} currency={currency} onClose={() => setOpenId('')}
      canCreate={canCreate} canUpdate={canUpdate} canDispatch={canDispatch} canApprovePolicy={canApprovePolicy} canViewHistory={canViewHistory}
      refresh={refresh} onNavigate={onNavigate} activeOnly={activeOnly} lookups={lookups} revision={revision} timeZone={timeZone} countryCode={countryCode}
      onEdit={() => { setSeedLoadId(undefined); setEditing(selected) }} />}
  </>
}
