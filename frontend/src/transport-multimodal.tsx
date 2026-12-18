import { useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, api } from './api'
import { branchTime } from './digital-carrier-model'
import { EntryDrawer } from './entry-drawer'
import { body, displayBranchTime, label, optionalText, textOf } from './transport-model'
import type { Locale, MultimodalShipment, MultimodalAction, Order, Pod } from './transport-model'
import { Block, Facts, SelectField, Status, TextArea, TextField } from './transport-ui'
import './transport-multimodal.css'

const shipmentStatuses: Record<MultimodalShipment['status'], [string, string]> = {
  PLANNED: ['Journey planned', 'تم تخطيط الرحلة'],
  AT_ORIGIN_TERMINAL: ['In terminal custody', 'في عهدة محطة الانطلاق'],
  IN_TRANSIT: ['Main leg in transit', 'مرحلة النقل الرئيسية جارية'],
  AT_DESTINATION_TERMINAL: ['At destination terminal', 'وصلت إلى محطة الوجهة'],
  ONWARD_ROAD: ['Final road leg', 'مرحلة النقل البري الأخيرة'],
  COMPLETE: ['Final POD recorded', 'تم تسجيل إثبات التسليم النهائي'],
}

const actionLabels: Record<MultimodalAction, [string, string]> = {
  HANDOFF_TO_MAIN: ['Record handoff to terminal', 'تسجيل تسليم العهدة للمحطة'],
  DEPART_MAIN: ['Record main leg departure', 'تسجيل مغادرة مرحلة النقل الرئيسية'],
  ARRIVE_MAIN: ['Record main leg arrival', 'تسجيل وصول مرحلة النقل الرئيسية'],
  HANDOFF_TO_ROAD: ['Record handoff to truck', 'تسجيل تسليم العهدة للشاحنة'],
}

const milestoneLabels: Record<MultimodalAction, [string, string]> = {
  HANDOFF_TO_MAIN: ['Terminal accepted custody', 'استلمت المحطة عهدة الشحنة'],
  DEPART_MAIN: ['Main leg departed', 'غادرت مرحلة النقل الرئيسية'],
  ARRIVE_MAIN: ['Main leg arrived', 'وصلت مرحلة النقل الرئيسية'],
  HANDOFF_TO_ROAD: ['Cargo released to final road leg', 'تم تسليم البضاعة لمرحلة النقل البري الأخيرة'],
}

const evidenceLabels: Record<MultimodalAction, [string, string]> = {
  HANDOFF_TO_MAIN: ['Terminal receipt reference', 'مرجع إيصال استلام المحطة'],
  DEPART_MAIN: ['Departure confirmation reference', 'مرجع تأكيد المغادرة'],
  ARRIVE_MAIN: ['Arrival confirmation reference', 'مرجع تأكيد الوصول'],
  HANDOFF_TO_ROAD: ['Gate-out or handoff receipt reference', 'مرجع إذن الخروج أو إيصال نقل العهدة'],
}

function nextAction(shipment: MultimodalShipment): MultimodalAction | null {
  switch (shipment.status) {
    case 'PLANNED': return shipment.mayHandoffToMain ? 'HANDOFF_TO_MAIN' : null
    case 'AT_ORIGIN_TERMINAL': return 'DEPART_MAIN'
    case 'IN_TRANSIT': return 'ARRIVE_MAIN'
    case 'AT_DESTINATION_TERMINAL': return 'HANDOFF_TO_ROAD'
    default: return null
  }
}

function MultimodalEditor({ endpoint, order, locale, timeZone, action, onClose, onSaved }: {
  endpoint: string
  order: Order
  locale: Locale
  timeZone: string
  action: MultimodalAction | 'PLAN'
  onClose: () => void
  onSaved: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [mode, setMode] = useState<MultimodalShipment['mode']>('RAIL')
  const [requestKey] = useState(() => crypto.randomUUID())
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const title = action === 'PLAN' ? l('Plan multimodal shipment', 'خطط لشحنة متعددة الوسائط') : l(...actionLabels[action])
  const scheduledTime = (en: string, ar: string) => `${l(en, ar)} (${timeZone})`

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = new FormData(event.currentTarget)
    const originTerminal = textOf(form, 'originTerminal')
    const destinationTerminal = textOf(form, 'destinationTerminal')
    const plannedDepartureAt = textOf(form, 'plannedDepartureAt')
    const plannedArrivalAt = textOf(form, 'plannedArrivalAt')
    if (action === 'PLAN') {
      if (originTerminal.toLocaleLowerCase() === destinationTerminal.toLocaleLowerCase()) {
        setError(l('Enter different terminals for departure and arrival.', 'أدخل محطتين مختلفتين للمغادرة والوصول.'))
        return
      }
      if (plannedArrivalAt <= plannedDepartureAt) {
        setError(l('Schedule arrival after departure.', 'حدّد موعد الوصول بعد موعد المغادرة.'))
        return
      }
    }
    const data = action === 'PLAN' ? {
      mode, originTerminal, destinationTerminal, plannedDepartureAt, plannedArrivalAt,
      operatorName: textOf(form, 'operatorName'), bookingReference: textOf(form, 'bookingReference'),
      serviceReference: textOf(form, 'serviceReference'), equipmentReference: optionalText(form, 'equipmentReference'),
    } : {
      action, requestKey, evidenceReference: textOf(form, 'evidenceReference'), notes: optionalText(form, 'notes'),
      occurredAt: optionalText(form, 'occurredAt'), plannedDispatchAt: optionalText(form, 'plannedDispatchAt'),
    }
    setBusy(true)
    setError('')
    try {
      await api<MultimodalShipment>(action === 'PLAN' ? endpoint : `${endpoint}/actions`, body('POST', data))
      onSaved()
    } catch (failure) {
      setError(failure instanceof ApiError && failure.status === 409
        ? l('The shipment state changed or a prior step is incomplete. Refresh tracking and review the completed steps.',
          'تغيّرت حالة الشحنة أو لم تكتمل خطوة سابقة. حدّث التتبع وراجع الخطوات المكتملة.')
        : failure instanceof ApiError && failure.status === 400
          ? l('Check the required references and the sequence of the times entered.', 'تحقق من المراجع المطلوبة وتسلسل الأوقات المدخلة.')
          : l('Could not save the shipment update. Please try again.', 'تعذّر حفظ تحديث الشحنة. يرجى المحاولة مرة أخرى.'))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={title} description={order.reference} className="tr-multimodal-editor" busy={busy} onClose={onClose}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{action === 'PLAN' ? l('Main leg booking', 'حجز مرحلة النقل الرئيسية') : l('Milestone evidence', 'إثبات المرحلة')}</legend>
        {action === 'PLAN' ? <>
          <SelectField title={l('Transport mode', 'وسيلة النقل')} name="mode" value={mode} wide
            onChange={event => setMode(event.target.value === 'WATER' ? 'WATER' : 'RAIL')}>
            <option value="RAIL">{l('Rail', 'السكك الحديدية')}</option>
            <option value="WATER">{l('Water', 'النقل المائي')}</option>
          </SelectField>
          <TextField title={l('Origin terminal', 'محطة الانطلاق')} name="originTerminal" required maxLength={240} />
          <TextField title={l('Destination terminal', 'محطة الوجهة')} name="destinationTerminal" required maxLength={240} />
          <TextField title={l('Operator', 'المشغّل')} name="operatorName" required maxLength={180} />
          <TextField title={l('Booking reference', 'مرجع الحجز')} name="bookingReference" required maxLength={120} />
          <TextField title={mode === 'RAIL' ? l('Train service', 'خدمة القطار') : l('Vessel and voyage', 'السفينة والرحلة البحرية')}
            name="serviceReference" required maxLength={120} />
          <TextField title={mode === 'RAIL' ? l('Container or wagon reference', 'مرجع الحاوية أو العربة') : l('Container reference', 'مرجع الحاوية')}
            name="equipmentReference" maxLength={120} />
          <TextField title={scheduledTime('Planned departure', 'المغادرة المخططة')} name="plannedDepartureAt" type="datetime-local" required />
          <TextField title={scheduledTime('Planned arrival', 'الوصول المخطط')} name="plannedArrivalAt" type="datetime-local" required />
        </> : <>
          <TextField title={l(...evidenceLabels[action])} name="evidenceReference" required maxLength={120} />
          <TextField title={scheduledTime('Actual event time', 'الوقت الفعلي للحدث')} name="occurredAt" type="datetime-local" />
          <TextArea title={l('Custody and cargo notes', 'ملاحظات العهدة والبضاعة')} name="notes" maxLength={2000} />
          {action === 'HANDOFF_TO_ROAD' && <TextField title={scheduledTime('Planned final road dispatch', 'موعد إرسال رحلة النقل البري الأخيرة')}
            name="plannedDispatchAt" type="datetime-local" required defaultValue={branchTime(timeZone, 60)} />}
        </>}
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions tr-submit entry-actions">
        <button className="secondary" type="button" onClick={onClose} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button className="primary" type="submit" disabled={busy}>{action === 'PLAN' ? l('Save journey', 'احفظ الرحلة') : l('Save milestone', 'احفظ المرحلة')}</button>
      </div>
    </form>
  </EntryDrawer>
}

export function MultimodalTracking({ endpoint, order, shipment, proof, canPlan, canDispatch, locale, timeZone, refresh, onOpenTrip }: {
  endpoint: string
  order: Order
  shipment?: MultimodalShipment | null
  proof: Pod | null
  canPlan: boolean
  canDispatch: boolean
  locale: Locale
  timeZone: string
  refresh: () => void
  onOpenTrip: (id: string) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [editing, setEditing] = useState<MultimodalAction | 'PLAN'>()
  if (!shipment && !canPlan) return null

  const action = canDispatch && shipment ? nextAction(shipment) : null
  const tripButton = (kind: 'inbound' | 'outbound', id: string, reference: string) => <button type="button" className="small-button"
    data-multimodal-open-trip={kind} onClick={() => onOpenTrip(id)}>{l('Open road trip', 'افتح رحلة النقل البري')} · <bdi>{reference}</bdi></button>
  const legRoute = (origin: string, destination: string) => <dl className="tr-multimodal-route">
    <dt>{l('From', 'من')}</dt><dd><bdi>{origin}</bdi></dd>
    <dt>{l('To', 'إلى')}</dt><dd><bdi>{destination}</bdi></dd>
  </dl>

  return <>
    <Block title={l('Multimodal journey', 'رحلة متعددة الوسائط')} className="tr-multimodal" actions={<>
      {!shipment && <button type="button" className="secondary" data-multimodal-action="PLAN" onClick={() => setEditing('PLAN')}>
        {l('Plan multimodal shipment', 'خطط لشحنة متعددة الوسائط')}
      </button>}
      {action && <button type="button" className="primary" data-multimodal-action={action} onClick={() => setEditing(action)}>
        {l(...actionLabels[action])}
      </button>}
    </>}>
      {shipment ? <div data-multimodal-status={shipment.status}>
        <div className="tr-multimodal-summary">
          <p>{l('Shipment reference', 'مرجع الشحنة')} <strong><bdi>{shipment.shipmentReference}</bdi></strong></p>
          <span className="tr-status" data-status={shipment.status === 'COMPLETE' ? 'COMPLETED' : shipment.status}>
            {l(...shipmentStatuses[shipment.status])}
          </span>
        </div>
        <ol className="tr-multimodal-legs">
          <li>
            <h3>{l('Pickup by truck', 'الاستلام بالشاحنة')}</h3>
            {legRoute(order.pickupLocation, shipment.originTerminal)}
            <Status value={shipment.inboundTripStatus} locale={locale} />
            {tripButton('inbound', shipment.inboundTripId, shipment.inboundTripReference)}
          </li>
          <li>
            <h3>{shipment.mode === 'RAIL' ? l('Rail leg', 'مرحلة النقل بالسكك الحديدية') : l('Water leg', 'مرحلة النقل المائي')}</h3>
            {legRoute(shipment.originTerminal, shipment.destinationTerminal)}
            <small className="tr-secondary"><bdi>{shipment.operatorName}</bdi> · <bdi>{shipment.serviceReference}</bdi></small>
          </li>
          <li>
            <h3>{l('Delivery by truck', 'التسليم بالشاحنة')}</h3>
            {legRoute(shipment.destinationTerminal, order.deliveryLocation)}
            {shipment.outboundTripStatus ? <Status value={shipment.outboundTripStatus} locale={locale} />
              : <span className="tr-status" data-status="PENDING">{l('Awaiting handoff', 'بانتظار تسليم العهدة')}</span>}
            {shipment.outboundTripId && shipment.outboundTripReference && tripButton('outbound', shipment.outboundTripId, shipment.outboundTripReference)}
          </li>
        </ol>
        <Facts entries={[
          { label: l('Booking reference', 'مرجع الحجز'), value: <bdi>{shipment.bookingReference}</bdi> },
          { label: l('Equipment reference', 'مرجع المعدات'), value: shipment.equipmentReference && <bdi>{shipment.equipmentReference}</bdi> },
          { label: l('Planned departure', 'المغادرة المخططة'), value: displayBranchTime(shipment.plannedDepartureAt, locale, timeZone) },
          { label: l('Planned arrival', 'الوصول المخطط'), value: displayBranchTime(shipment.plannedArrivalAt, locale, timeZone) },
        ]} />
        {shipment.status === 'PLANNED' && !shipment.mayHandoffToMain && canDispatch && <p className="tr-note">
          {l('Complete pickup and terminal delivery on the first road trip to record the terminal handoff.',
            'أكمل الاستلام والتسليم للمحطة على رحلة النقل البري الأولى لتسجيل تسليم العهدة للمحطة.')}
        </p>}
        {!!shipment.events.length && <ol className="tr-timeline tr-multimodal-events" aria-label={l('Journey milestones', 'مراحل الرحلة')}>
          {shipment.events.map(event => <li key={event.action} data-multimodal-event={event.action}>
            <b>{l(...milestoneLabels[event.action])}</b>
            <small className="tr-secondary"><bdi>{event.evidenceReference}</bdi> · <time dateTime={event.occurredAt}>
              {displayBranchTime(event.occurredAt, locale, timeZone)}
            </time></small>
            {event.notes && <p dir="auto">{event.notes}</p>}
          </li>)}
          {proof && <li data-multimodal-event="POD">
            <b>{l('Final POD recorded', 'تم تسجيل إثبات التسليم النهائي')}</b>
            <small className="tr-secondary"><bdi>{proof.reference ?? proof.receiver}</bdi> · <time dateTime={proof.deliveredAt}>
              {displayBranchTime(proof.deliveredAt, locale, timeZone)}
            </time></small>
          </li>}
        </ol>}
      </div> : <p className="tr-note">{l('Add a rail or water leg and a final road trip under this shipment reference.',
        'أضف مرحلة نقل بالسكك الحديدية أو عبر المياه ورحلة برية أخيرة تحت مرجع الشحنة نفسه.')}</p>}
    </Block>
    {editing && <MultimodalEditor endpoint={endpoint} order={order} locale={locale} timeZone={timeZone} action={editing}
      onClose={() => setEditing(undefined)} onSaved={() => { setEditing(undefined); refresh() }} />}
  </>
}
