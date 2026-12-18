import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { branchTime } from './digital-carrier-model'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { catalog, masterText, optionName, transportMasterUrl } from './master-data-catalog'
import { MasterPicker, useMasterChoices } from './master-data-picker'
import { TransportEntryHeading } from './transport-entry-heading'
import { MultimodalTracking } from './transport-multimodal'
import { ShipmentCosting } from './transport-shipment-costing'
import {
  body, choiceLabel, conditions, displayBranchTime, errorText, formattedNumber, label, signatures, textOf, units,
} from './transport-model'
import type { Locale, Order, Pod, Tracking, Trip } from './transport-model'
import { TransportBoard, TransportRegister, transportRegisterColumns } from './transport-orders'
import type { WorkspaceActions } from './transport-orders'
import { RouteStopMap } from './transport-route-preview'
import { useServerRegister } from './server-register'
import type { ServerRegisterPage } from './server-register'
import { TripTimeline } from './transport-trips'
import { Block, Empty, Facts, Metrics, SearchBar, SelectField, Status, TextArea, TextField, choices } from './transport-ui'

const moving = ['DISPATCHED', 'IN_TRANSIT', 'DELAYED']
const delivered = ['DELIVERED', 'CLOSED']

type ShipmentCostAccess = {
  canEditEstimate: boolean
  canEditActual: boolean
  onOpenTripCosting?: (tripId: string) => void
}

function ProofEditor({ locale, order, trip, base, remaining, timeZone, onSaved, onCancel }: {
  locale: Locale
  order: Order
  trip: Trip
  base: string
  remaining: number
  timeZone: string
  onSaved: () => void
  onCancel: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const receiver = order.masterSnapshot?.consignee
  const method = masterText(receiver, 'podMethod')
  const digitalProof = method === 'OTP' || method === 'DIGITAL_CONFIRMATION'
  const signedProof = method === 'SIGNATURE' || method === 'RECEIVER_SIGNED'
  const attachmentProof = method === 'STAMP' || method === 'PHOTO'
  const [condition, setCondition] = useState('GOOD')
  const [signature, setSignature] = useState(digitalProof ? 'DIGITAL_CONFIRMATION' : 'RECEIVER_SIGNED')
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [requestKey] = useState(() => crypto.randomUUID())
  const contexts = condition === 'PART_DELIVERY' ? ['PARTIAL_DELIVERY', 'DAMAGE']
    : condition === 'DAMAGE' ? ['DAMAGE'] : condition === 'SHORTAGE' ? ['FAILED_DELIVERY', 'PARTIAL_DELIVERY', 'DAMAGE'] : ['FAILED_DELIVERY']
  const reasons = useMasterChoices(transportMasterUrl(base), 'REASON_CODE').filter(item => contexts.includes(masterText(item, 'context')))
  const shouldExplain = condition !== 'GOOD' || signature === 'UNAVAILABLE'

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    form.set('requestKey', requestKey)
    form.set('expectedRemainingQuantity', String(remaining))
    const file = form.get('file')
    setError('')
    if (file instanceof File && file.size > 8 * 1024 * 1024) {
      setError(l('The file must be no larger than 8 MB.', 'يجب ألا يتجاوز الملف 8 ميغابايت.'))
      return
    }
    if (!(file instanceof File) || !file.size) form.delete('file')
    for (const field of ['deliveredQuantity', 'reference', 'notes', 'reasonCodeId']) {
      if (!textOf(form, field)) form.delete(field)
    }
    if (condition === 'PART_DELIVERY' && Number(form.get('deliveredQuantity')) >= remaining) {
      setError(l('For a partial delivery, enter a quantity below the remaining quantity.', 'في التسليم الجزئي، أدخل كمية أقل من الكمية المتبقية.'))
      return
    }
    setSaving(true)
    try {
      await api<Pod>(`${base}/trips/${trip.id}/orders/${order.id}/pod`, { method: 'POST', body: form })
      onSaved()
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }

  return <div className="transport-pod-editor">
  <TransportEntryHeading title={l('Proof of delivery', 'إثبات التسليم')} eyebrow={l('SHIPMENT VISIBILITY', 'رؤية الشحنة')}
    description={`${trip.reference} · ${order.reference} · ${l('Capture the receiver, delivery condition and evidence.', 'سجل المستلم وحالة التسليم والدليل.')}`}
    backLabel={l('Tracking & POD', 'التتبع وإثبات التسليم')} navLabel={l('Proof of delivery navigation', 'التنقل في إثبات التسليم')}
    busy={saving} onBack={onCancel} />
  <form className="panel transport-trip-form transport-pod-form" onSubmit={submit} aria-busy={saving}>
    <fieldset className="tr-grid" disabled={saving}>
      <legend>{l('Delivery details', 'تفاصيل التسليم')}</legend>
      <TextField title={l('Linked trip', 'الرحلة المرتبطة')} value={trip.reference} readOnly />
      <TextField title={l('Receiver name', 'اسم المستلم')} name="receiver" maxLength={180} required
        defaultValue={masterText(receiver, 'contactName') || order.deliveryContact || ''} />
      <TextField title={`${l('Delivery date and time', 'تاريخ ووقت التسليم')} (${timeZone})`} name="deliveredAt"
        type="datetime-local" defaultValue={branchTime(timeZone)} required />
      <SelectField title={l('Delivery condition', 'حالة التسليم')} name="condition" value={condition} onChange={event => setCondition(event.target.value)}>{choices(conditions, locale)}</SelectField>
      <SelectField title={l('Signature', 'التوقيع')} name="signature" value={signature} onChange={event => setSignature(event.target.value)}>
        {choices(signatures.filter(item => digitalProof ? item.value === 'DIGITAL_CONFIRMATION' : !signedProof || item.value === 'RECEIVER_SIGNED'), locale)}
      </SelectField>
      <TextField title={`${l('Quantity received on this attempt', 'الكمية المستلمة في هذه المحاولة')} (${choiceLabel(units, order.unit, locale)})`} name="deliveredQuantity" type="number"
        min={condition === 'PART_DELIVERY' ? '0.001' : '0'} max={remaining} step="0.001" required={condition === 'PART_DELIVERY'} />
      <TextField title={digitalProof ? l('Digital confirmation reference', 'مرجع التأكيد الرقمي') : l('Delivery reference', 'مرجع التسليم')}
        name="reference" maxLength={100} required={digitalProof} />
    </fieldset>
    <fieldset className="tr-grid" disabled={saving}>
      <legend>{l('Evidence and remarks', 'الدليل والملاحظات')}</legend>
      {receiver && method && method !== 'NONE' && <p className="tr-note master-default-note">
        {l('Evidence requirement for', 'متطلبات إثبات التسليم للمرسل إليه')} {optionName(receiver, locale)}
        {' · '}{digitalProof ? l('Digital confirmation and reference', 'تأكيد رقمي ومرجع') : signedProof ? l('Receiver signature', 'توقيع المستلم') :
          l('Attach stamped proof', 'أرفق إثباتاً مختوماً')}
      </p>}
      <TextField title={l('Signed document / photo (up to 8 MB)', 'مستند موقّع / صورة (حتى 8 ميغابايت)')} name="file" type="file"
        accept=".pdf,.jpg,.jpeg,.png,.webp,.gif" required={attachmentProof} wide />
      {condition !== 'GOOD' && reasons.length > 0 && <MasterPicker key={condition} locale={locale} title={l('Delivery reason code', 'رمز سبب التسليم')}
        name="reasonCodeId" items={reasons} empty={l('Enter a reason in notes', 'أدخل السبب في الملاحظات')} />}
      <TextArea title={l('Delivery notes', 'ملاحظات التسليم')} name="notes" required={shouldExplain} maxLength={4000} />
    </fieldset>
    {error && <p className="tr-error" role="alert">{error}</p>}
    <div className="tr-actions transport-builder-actions">
      <button type="button" className="secondary" onClick={onCancel} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
      <button type="submit" className="primary" disabled={saving}>{saving ? l('Saving…', 'جارٍ الحفظ…') : l('Save delivery proof', 'حفظ إثبات التسليم')}</button>
    </div>
  </form>
  </div>
}

function HandoffDrawer({ tracking, base, locale, start, timeZone, onClose, onSaved }: {
  tracking: Tracking
  base: string
  locale: Locale
  start: boolean
  timeZone: string
  onClose: () => void
  onSaved: (trip: Trip) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [requestKey] = useState(() => crypto.randomUUID())
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const leg = tracking.trip?.incomingHandoff?.kind
  const isHub = leg === 'PRIMARY' || leg === 'SECONDARY'
  const title = start ? l('Plan primary hub', 'خطط للمحطة الرئيسية')
    : isHub ? l('Hand off at hub', 'انقل العهدة في المحطة') : l('Plan redelivery', 'خطط لإعادة التسليم')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      const path = `${base}/trips/${tracking.trip?.id}/orders/${tracking.order.id}`
      const reason = textOf(fields, 'reason')
      const request = start ? { hub: textOf(fields, 'hub'), reason } : {
        requestKey, action: isHub ? 'NEXT_LEG' : 'REDELIVERY', expectedRemainingQuantity: tracking.remainingQuantity,
        pickupLocation: textOf(fields, 'pickupLocation') || undefined, nextHub: textOf(fields, 'nextHub') || undefined,
        plannedDispatchAt: textOf(fields, 'plannedDispatchAt'), reason,
      }
      const trip = await api<Trip>(path + (start ? '/consignment' : '/handoffs'), body('POST', request))
      onSaved(trip)
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }
  return <EntryDrawer title={title} description={tracking.order.reference} onClose={onClose} busy={busy}>
    <form onSubmit={submit}>
      <fieldset disabled={busy} className="tr-grid">
        <legend>{title}</legend>
        <TextField title={l('Remaining quantity', 'الكمية المتبقية')} value={tracking.remainingQuantity ?? ''} readOnly />
        {start && <TextField title={l('Primary hub', 'المحطة الرئيسية')} name="hub" maxLength={240} required />}
        {!start && !isHub && <TextField title={l('New pickup location', 'موقع الاستلام الجديد')} name="pickupLocation" maxLength={240} required />}
        {!start && leg === 'PRIMARY' && <TextField title={l('Secondary destination hub', 'وجهة المحطة الثانوية')} name="nextHub" maxLength={240} required />}
        {!start && <TextField title={l('Planned dispatch', 'الإرسال المخطط')} name="plannedDispatchAt" type="datetime-local" defaultValue={branchTime(timeZone)} required />}
        <TextArea title={l('Reason and cargo custody', 'السبب وتسليم عهدة البضاعة')} name="reason" maxLength={2000} required />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions tr-submit entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{start ? l('Save primary hub', 'احفظ المحطة الرئيسية') : l('Create linked trip', 'إنشاء رحلة مرتبطة')}</button>
      </div>
    </form>
  </EntryDrawer>
}

function ShipmentDetail({ tracking, base, locale, canUpdate, canDispatch, canViewHistory, refresh, onNavigate, timeZone, onOpenBilling,
  shipmentCostAccess, revision }: WorkspaceActions & {
  tracking: Tracking
  canDispatch: boolean
  timeZone: string
  onOpenBilling?: (orderId: string) => void
  shipmentCostAccess?: ShipmentCostAccess
  revision: number
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [enterProof, setEnterProof] = useState(false)
  const [handoff, setHandoff] = useState<'start' | 'transfer' | null>(null)
  const [copyValue, setCopyValue] = useState('')
  const [copied, setCopied] = useState('')
  const podButton = useRef<HTMLButtonElement>(null)
  const restorePodFocus = useRef(false)
  const { order, trip, multimodal } = tracking
  const proof = tracking.pod
  const multimodalTransfer = Boolean(multimodal && !multimodal.outboundTripId)
  const latestEta = multimodalTransfer ? null : order.latestEta ?? trip?.latestEta
  const deliveryLocation = (trip?.incomingHandoff?.deliveryLocation ?? order.deliveryLocation).trim().toLocaleLowerCase()
  const pickupLocation = (trip?.incomingHandoff?.pickupLocation ?? order.pickupLocation).trim().toLocaleLowerCase()
  const pickupIndex = trip?.stops.findIndex(stop => stop.type === 'PICKUP' && stop.location.trim().toLocaleLowerCase() === pickupLocation) ?? -1
  const deliveryStops = pickupIndex < 0 ? [] : trip?.stops.slice(pickupIndex + 1)
    .filter(stop => stop.type === 'DELIVERY' && stop.location.trim().toLocaleLowerCase() === deliveryLocation) ?? []
  const deliveryStop = deliveryStops.find(stop => stop.status === 'COMPLETED') ?? deliveryStops[0]
  const pickupStop = trip?.stops.find(stop => stop.type === 'PICKUP' && stop.location.trim().toLocaleLowerCase() === pickupLocation)
  const intermediate = multimodalTransfer || ['PRIMARY', 'SECONDARY'].includes(trip?.incomingHandoff?.kind ?? '')
  const canHandoff = Boolean(canDispatch && !multimodalTransfer && trip && moving.includes(trip.status) && tracking.mayHandoff)
  const canRecord = Boolean(canUpdate && trip && !intermediate && moving.includes(trip.status) && deliveryStop?.status === 'COMPLETED' && !proof)
  const trackingTime = (value?: string | null) => displayBranchTime(value, locale, timeZone)

  useEffect(() => {
    if (enterProof || !restorePodFocus.current) return
    restorePodFocus.current = false
    podButton.current?.focus()
  }, [enterProof])

  const defaultMilestones = [
    { name: l('Order confirmed', 'تم تأكيد الطلب'), done: !['DRAFT', 'CANCELLED'].includes(order.status), time: null },
    { name: l('Truck assigned', 'تم تعيين الشاحنة'), done: Boolean(trip?.vehicleId), time: null },
    { name: l('Arrived at pickup', 'الوصول للاستلام'), done: Boolean(pickupStop?.arrivedAt), time: pickupStop?.arrivedAt },
    { name: l('Loaded and departed', 'تم التحميل والمغادرة'), done: pickupStop?.status === 'COMPLETED', time: pickupStop?.completedAt },
    { name: l('In transit', 'في الطريق'), done: Boolean(trip && [...moving, ...delivered].includes(trip.status)), time: null },
    { name: l('Arrival at delivery', 'الوصول للتسليم'), done: Boolean(deliveryStop?.arrivedAt), time: deliveryStop?.arrivedAt },
    { name: l('Proof of delivery', 'إثبات التسليم'), done: Boolean(proof), time: proof?.deliveredAt },
    { name: l('Trip closed', 'أغلقت الرحلة'), done: trip?.status === 'CLOSED', time: null },
  ]
  const milestoneTemplate = order.masterSnapshot?.milestoneTemplate
  const configuredSteps = milestoneTemplate?.details.steps
  const statusMilestone = (code: string) => {
    const event = trip?.events.find(item => item.eventType === code)
    return { done: Boolean(event || trip?.status === code || order.status === code), time: event?.occurredAt ?? null }
  }
  const steps = {
    ORDER_CREATED: { done: true, time: null },
    BOOKED: defaultMilestones[0],
    DISPATCHED: statusMilestone('DISPATCHED'),
    ARRIVED_PICKUP: defaultMilestones[2],
    PICKUP_COMPLETED: defaultMilestones[3],
    IN_TRANSIT: { done: Boolean(trip && ['IN_TRANSIT', 'DELAYED', ...delivered].includes(trip.status)), time: statusMilestone('DEPARTED').time },
    ARRIVED_DELIVERY: defaultMilestones[5],
    POD_RECORDED: defaultMilestones[6],
    PARTIAL_DELIVERY_RECORDED: { done: Boolean(tracking.partialDeliveries?.length), time: tracking.partialDeliveries?.[0]?.deliveredAt },
    DELIVERED: statusMilestone('DELIVERED'),
    CLOSED: defaultMilestones[7],
  }
  const milestones = Array.isArray(configuredSteps) && configuredSteps.length
    ? configuredSteps.flatMap(code => {
      const state = steps[code as keyof typeof steps]
      const translation = catalog.MILESTONE_TEMPLATE.fields.find(field => field.key === 'steps')?.options?.find(step => step[0] === code)
      return state && translation ? [{ ...state, name: l(translation[1], translation[2]) }] : []
    })
    : defaultMilestones

  async function copy(value: string) {
    setCopied('')
    try {
      await navigator.clipboard.writeText(value)
      setCopyValue('')
      setCopied(l('Copied to clipboard.', 'تم النسخ إلى الحافظة.'))
    } catch {
      setCopyValue(value)
    }
  }

  if (enterProof && canRecord && trip) return <ProofEditor locale={locale} order={order} trip={trip} base={base} timeZone={timeZone}
    remaining={tracking.remainingQuantity ?? order.quantity} onCancel={() => {
      restorePodFocus.current = true
      setEnterProof(false)
    }} onSaved={() => { setEnterProof(false); refresh() }} />

  return <>
    <TransportBoard title={`${l('Selected shipment', 'الشحنة المحددة')} · ${order.reference}`} actions={<>
      {onOpenBilling && delivered.includes(order.status) && proof &&
        <button type="button" className="primary" onClick={() => onOpenBilling(order.id)}>{l('Review billing', 'مراجعة الفوترة')}</button>}
      <RecordHistoryButton base={base} kind="ORDER" id={order.id} title={order.reference} locale={locale} enabled={canViewHistory} />
      <button type="button" className="secondary" onClick={() => onNavigate('orders', order.id)}>{l('Open customer order', 'فتح طلب العميل')}</button>
      {trip && <button type="button" className="secondary" onClick={() => onNavigate('trips', trip.id)}>{l('Open trip / update event', 'فتح الرحلة / تحديث الحدث')}</button>}
      {canDispatch && !multimodal && tracking.mayStartConsignment && <button type="button" className="secondary" onClick={() => setHandoff('start')}>{l('Plan primary hub', 'خطط للمحطة الرئيسية')}</button>}
    </>}>
      <Metrics entries={[
        { label: l('Customer / order', 'العميل / الطلب'), value: <>{order.customerName} · <bdi>{order.reference}</bdi></> },
        { label: l('Current status', 'الحالة الحالية'), value: <Status value={order.status} locale={locale} /> },
        { label: l('Linked trip / vehicle', 'الرحلة / المركبة'), value: trip ? <><bdi>{trip.reference}</bdi> · <bdi>{trip.vehicleName || '—'}</bdi></> : l('Unassigned', 'غير معين') },
        { label: `${l('Latest ETA', 'آخر وقت وصول متوقع')} (${timeZone})`, value: trackingTime(latestEta) },
      ]} />
    </TransportBoard>
    <MultimodalTracking endpoint={`${base}/orders/${order.id}/multimodal`} order={order} shipment={multimodal} proof={proof}
      canPlan={canDispatch && tracking.mayStartMultimodal === true} canDispatch={canDispatch} locale={locale} timeZone={timeZone}
      refresh={refresh} onOpenTrip={id => onNavigate('trips', id)} />
    {multimodal && shipmentCostAccess && <ShipmentCosting endpoint={`${base}/orders/${order.id}/multimodal/costs`}
      locale={locale} revision={revision} {...shipmentCostAccess} />}
    <div className="transport-shipment-layout">
      <Block title={`${l('Milestone timeline', 'التسلسل الزمني للمراحل')} · ${order.reference}`} actions={
        <button type="button" className="secondary" onClick={() => void copy(`${window.location.origin}${window.location.pathname}#transport-tracking/${order.id}`)}>{l('Copy tracking link', 'نسخ رابط التتبع')}</button>
      }>
        {milestoneTemplate && <p className="tr-note">
          {optionName(milestoneTemplate, locale)} · <bdi>{milestoneTemplate.code}</bdi>
        </p>}
        <ol className="tr-milestones">{milestones.map(milestone => <li key={milestone.name} data-done={milestone.done}>
          <span aria-hidden="true">{milestone.done ? '✓' : '○'}</span>
          <div><b>{milestone.name}</b><small className="tr-secondary">{milestone.time ? trackingTime(milestone.time) : milestone.done ? l('Recorded', 'مسجّل') : l('Pending', 'قيد الانتظار')}</small></div>
        </li>)}</ol>
        {copied && <p className="tr-success" role="status">{copied}</p>}
        {copyValue && <TextArea title={l('Copy this text', 'انسخ هذا النص')} value={copyValue} readOnly onFocus={event => event.target.select()} />}
      </Block>
      <Block title={l('Route & customer visibility', 'المسار وبيانات العميل')} text={l('Scheduled stops and recorded progress.', 'المحطات المجدولة والتقدم المسجل.')}>
        {trip ? <RouteStopMap stops={trip.stops} locale={locale} />
          : <Empty locale={locale}>{l('The order has no linked trip.', 'لا توجد رحلة مرتبطة بهذا الطلب.')}</Empty>}
        <Facts entries={[
          { label: l('Route', 'المسار'), value: <><bdi>{order.pickupLocation}</bdi> {l('→', '←')} <bdi>{order.deliveryLocation}</bdi></> },
          { label: l('Pickup window', 'نافذة الاستلام'), value: trackingTime(order.pickupAt) },
          { label: l('Delivery deadline', 'موعد التسليم النهائي'), value: trackingTime(order.deliveryAt) },
          { label: l('Customer reference', 'مرجع العميل'), value: order.customerReference },
        ]} />
        <div className="tr-actions">
          {latestEta && <button type="button" className="secondary" onClick={() => void copy(l(
            `tmsOne.ai delivery update: order ${order.reference} for ${order.customerName} is expected at ${order.deliveryLocation} on ${trackingTime(latestEta)} (${timeZone}).`,
            `تحديث التسليم: الوصول المتوقع للطلب ${order.reference} للعميل ${order.customerName} إلى ${order.deliveryLocation} في ${trackingTime(latestEta)} (${timeZone}).`,
          ))}>{l('Copy customer ETA draft', 'نسخ مسودة موعد الوصول للعميل')}</button>}
          {canRecord && <button ref={podButton} type="button" className="primary" data-tracking-action="POD" onClick={() => setEnterProof(true)}>{l('Attach POD', 'إرفاق إثبات التسليم')}</button>}
        </div>
      </Block>
    </div>
    <Block title={l('Proof of delivery', 'إثبات التسليم')} actions={<>
      {proof && <RecordHistoryButton base={base} kind="POD" id={proof.id} title={order.reference} locale={locale} enabled={canViewHistory} />}
      {canHandoff && <button type="button" className="secondary" onClick={() => setHandoff('transfer')}>{intermediate
        ? l('Hand off at hub', 'انقل العهدة في المحطة') : l('Plan redelivery', 'خطط لإعادة التسليم')}</button>}
    </>}>
      {!!tracking.partialDeliveries?.length && <ul className="tr-linked">
        {tracking.partialDeliveries.map(attempt => <li key={attempt.id}>
          <div><b>{attempt.tripReference} · {formattedNumber(attempt.deliveredQuantity ?? 0, locale)} {order.unit}</b>
            <small className="tr-secondary">{attempt.receiver} · {trackingTime(attempt.deliveredAt)}</small>
            <p>{attempt.notes}</p></div>
          <div className="tr-actions">
            <RecordHistoryButton base={base} kind="PARTIAL_POD" id={attempt.id} title={attempt.tripReference} locale={locale} enabled={canViewHistory} />
            {attempt.fileName && <a className="secondary" href={`${base}/trips/${attempt.tripId}/orders/${order.id}/delivery-attempts/${attempt.id}/file`} download>{l('Download partial evidence', 'تنزيل إثبات التسليم الجزئي')}</a>}
          </div>
        </li>)}
        {tracking.remainingQuantity != null && <li><b>{l('Remaining quantity', 'الكمية المتبقية')} · {formattedNumber(tracking.remainingQuantity, locale)} {order.unit}</b></li>}
      </ul>}
      {proof ? <>
        <Facts entries={[
          { label: l('Received by', 'تم الاستلام بواسطة'), value: proof.receiver },
          { label: `${l('Delivered at', 'تم التسليم في')} (${timeZone})`, value: trackingTime(proof.deliveredAt) },
          { label: l('Delivery condition', 'حالة التسليم'), value: choiceLabel(conditions, proof.condition, locale) },
          { label: l('Signature', 'التوقيع'), value: choiceLabel(signatures, proof.signature, locale) },
          { label: l('Delivered quantity', 'الكمية المسلّمة'), value: proof.deliveredQuantity == null ? null : `${formattedNumber(proof.deliveredQuantity, locale)} ${choiceLabel(units, order.unit, locale)}` },
          { label: l('Delivery reference', 'مرجع التسليم'), value: proof.reference },
          { label: l('Delivery notes', 'ملاحظات التسليم'), value: proof.notes },
        ]} />
        {proof.fileName && trip && <a className="secondary" href={`${base}/trips/${trip.id}/orders/${order.id}/pod`} download>{l('Download evidence', 'تنزيل الدليل')} · {proof.fileName}</a>}
      </> : <Empty locale={locale}>{multimodalTransfer
        ? l('Record proof of delivery after the final road delivery. Terminal receipts appear in the multimodal journey.',
          'سجّل إثبات التسليم بعد إتمام التسليم البري الأخير. تظهر إيصالات المحطات في الرحلة متعددة الوسائط.')
        : intermediate
        ? l('The next trip receives custody at the hub. Capture customer proof on the final leg.', 'تنتقل عهدة البضاعة إلى الرحلة التالية. سجل إثبات العميل في المحطة الأخيرة.')
        : canRecord
        ? l('Delivery stop complete. Record the receiver and evidence for this order.', 'اكتملت محطة التسليم. سجّل المستلم والدليل لهذا الطلب.')
        : l('Proof can be recorded after completing this order’s delivery stop.', 'يمكن تسجيل الإثبات بعد إكمال محطة تسليم هذا الطلب.')}</Empty>}
    </Block>
    {!!tracking.handoffs?.length && <Block title={l('Linked trips', 'الرحلات المرتبطة')}>
      <ul className="tr-linked">{tracking.handoffs.map(item => <li key={item.id}>
        <div><b><bdi>{item.sourceTripReference}</bdi> {l('→', '←')} <bdi>{item.targetTripReference}</bdi></b>
          {item.kind === 'BORDER' && <small className="tr-secondary">{l('Border carrier handoff', 'تسليم العهدة إلى الناقل عند المعبر')}</small>}
          {item.targetTripId === multimodal?.outboundTripId && <small className="tr-secondary">{l('Multimodal handoff to final road leg', 'نقل العهدة إلى مرحلة النقل البري الأخيرة')}</small>}
          <small className="tr-secondary"><bdi>{item.pickupLocation}</bdi> {l('→', '←')} <bdi>{item.deliveryLocation}</bdi> · {formattedNumber(item.quantity, locale)} {order.unit}</small>
          <p>{item.reason}</p></div>
        <button type="button" className="secondary" onClick={() => onNavigate('trips', item.targetTripId)}>{l('Open linked trip', 'فتح الرحلة المرتبطة')}</button>
      </li>)}</ul>
    </Block>}
    {handoff && <HandoffDrawer tracking={tracking} locale={locale} base={base} start={handoff === 'start'} timeZone={timeZone} onClose={() => setHandoff(null)}
      onSaved={next => { setHandoff(null); refresh(); onNavigate('trips', next.id) }} />}
    {trip && <Block title={l('Latest trip updates', 'آخر تحديثات الرحلة')}>
      <TripTimeline locale={locale} events={trip.events} trip={trip} />
    </Block>}
  </>
}

type TrackingRow = Pick<Order, 'id' | 'reference' | 'customerName' | 'pickupLocation' | 'deliveryLocation'
  | 'tripReference' | 'vehicleName' | 'latestEta' | 'status'>
type TrackingPage = ServerRegisterPage<TrackingRow> & {
  statusCounts: Record<string, number>
  summary: { awaitingAssignment: number }
}

export function TrackingWorkspace({ initialId, revision, ...actions }: WorkspaceActions & {
  initialId?: string
  revision: number
  canDispatch: boolean
  timeZone: string
  onOpenBilling?: (orderId: string) => void
  shipmentCostAccess?: ShipmentCostAccess
}) {
  const { base, locale, refresh, timeZone } = actions
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [selectedId, setSelectedId] = useState(initialId ?? '')
  const [tracking, setTracking] = useState<{ selectedId: string; result: Tracking } | null>(null)
  const [failure, setFailure] = useState<{ selectedId: string; message: string } | null>(null)
  const register = useServerRegister<TrackingRow, TrackingPage>({
    endpoint: `${base}/tracking/register`, filename: 'tracking.xlsx', locale, revision,
  })
  const statusCounts = register.data?.statusCounts ?? {}
  const columns = transportRegisterColumns(locale, [
    ['reference', 'Order', 'الطلب'], ['customerName', 'Customer', 'العميل'], ['route', 'Route', 'المسار'],
    ['tripReference', 'Linked trip', 'الرحلة المرتبطة'], ['vehicleName', 'Vehicle', 'المركبة'],
    ['latestEta', 'Latest ETA', 'آخر وقت وصول متوقع', 'date'], ['status', 'Status', 'الحالة', 'choice'],
  ], statusCounts)
  const keys = columns.map(column => column.key)
  const order = tracking?.selectedId === selectedId ? tracking.result.order : register.rows.find(item => item.id === selectedId)

  useEffect(() => {
    if (!selectedId) return
    const controller = new AbortController()
    void api<Tracking>(`${base}/orders/${selectedId}/tracking`, { signal: controller.signal })
      .then(result => {
        if (!controller.signal.aborted) {
          setTracking({ selectedId, result })
          setFailure(null)
        }
      })
      .catch(error => {
        if (!controller.signal.aborted) setFailure({ selectedId, message: errorText(error, locale) })
      })
    return () => controller.abort()
  }, [selectedId, base, locale, revision])

  function select(id: string) {
    setSelectedId(id)
    if (window.location.hash.startsWith('#transport-tracking/')) {
      history.replaceState(null, '', id ? `#transport-tracking/${id}` : '#transport-tracking')
    }
  }

  return <>
    <Metrics entries={[
      { label: l('Branch orders', 'طلبات الفرع'), value: formattedNumber(Object.values(statusCounts).reduce((total, count) => total + count, 0), locale) },
      { label: l('Dispatched / in transit', 'تم الإرسال / في الطريق'), value: formattedNumber(moving.reduce((total, code) => total + (statusCounts[code] ?? 0), 0), locale) },
      { label: l('Delivered / closed', 'تم التسليم / مغلق'), value: formattedNumber(delivered.reduce((total, code) => total + (statusCounts[code] ?? 0), 0), locale) },
      { label: l('Awaiting assignment', 'بانتظار التعيين'), value: formattedNumber(register.data?.summary.awaitingAssignment ?? 0, locale) },
    ]} />
    <TransportBoard title={l('Shipment tracking board', 'لوحة تتبع الشحنات')}>
      <SearchBar locale={locale} text={register.search} setText={register.setSearch} status={register.status} setStatus={register.setStatus}
        values={Object.keys(statusCounts)} onRefresh={refresh} />
      <TransportRegister gridId="shipment-tracking-register" locale={locale} rows={register.rows}
        columnQueryKeys={keys} remote={register.grid(columns, keys)} error={register.error}
        empty={register.filtersActive ? l('No shipments match the current filters.', 'لا توجد شحنات تطابق عوامل التصفية الحالية.') : l('No shipments in this branch.', 'لا توجد شحنات في هذا الفرع.')}
        columns={[...columns.map(column => column.label), l('Action', 'الإجراء')]}
        row={order => <tr key={order.id}>
          <td><bdi><b>{order.reference}</b></bdi></td><td>{order.customerName}</td>
          <td><bdi>{order.pickupLocation}</bdi> {locale === 'ar' ? '←' : '→'} <bdi>{order.deliveryLocation}</bdi></td>
          <td><bdi>{order.tripReference || '—'}</bdi></td><td>{order.vehicleName || '—'}</td>
          <td data-grid-value={order.latestEta || ''}>{displayBranchTime(order.latestEta, locale, timeZone)}</td><td><Status value={order.status} locale={locale} /></td>
          <td><button type="button" className={selectedId === order.id ? 'primary' : 'small-button'} aria-pressed={selectedId === order.id} onClick={() => select(order.id)}>{l('Track order', 'تتبع الطلب')}</button></td>
        </tr>} />
    </TransportBoard>
    {selectedId && <EntryDrawer title={l('Shipment tracking', 'تتبع الشحنة') + (order ? ` · ${order.reference}` : '')} onClose={() => select('')} wide>
      {failure?.selectedId === selectedId ? <p className="tr-error" role="alert">{failure.message}</p>
        : tracking?.selectedId === selectedId ? <ShipmentDetail key={selectedId} tracking={tracking.result} revision={revision} {...actions} />
        : <p className="tr-note" role="status">{l('Loading shipment details…', 'جارٍ تحميل تفاصيل الشحنة…')}</p>}
    </EntryDrawer>}
  </>
}
