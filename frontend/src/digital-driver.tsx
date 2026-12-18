import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import { api } from './api'
import { WorkspaceRegister } from './commercial-register'
import { EntryDrawer } from './entry-drawer'
import { digitalPermission, digitalUrl } from './digital-shared'
import type { DigitalWorkspaceProps } from './digital-shared'
import { RecordHistoryButton } from './record-history'
import {
  choiceLabel, conditions, documentKinds, equipmentOptions, errorText, eventTypes, formattedNumber, label, money, signatures, stopTypes,
  tripAttendanceEvents,
} from './transport-model'
import { Block, Empty, Facts, Metrics, SearchBar, Status } from './transport-ui'
import {
  actionNames, activeDriverStatuses, deliveryComplete, driverStatuses, driverTime, expenseTypes, incidentTypes,
  inspectionStatuses, severityChoices,
} from './digital-driver-model'
import type { DriverAction, DriverDetail, DriverForm, DriverWorkspaceData } from './digital-driver-model'
import { DriverRecordForm } from './digital-driver-forms'
import { DriverAssignmentNotifications } from './driver-assignment-notifications'
import { DigitalDriverSchedule } from './digital-driver-schedule'
import './digital-driver.css'

const additionalEvents = [
  ...tripAttendanceEvents,
  { value: 'PLANNED', en: 'Trip planned', ar: 'تم تخطيط الرحلة' },
  { value: 'DISPATCHED', en: 'Trip dispatched', ar: 'تم إرسال الرحلة' },
  { value: 'DEPARTED', en: 'Trip started', ar: 'بدأت الرحلة' },
  { value: 'STOP_ARRIVED', en: 'Arrived at stop', ar: 'تم الوصول إلى المحطة' },
  { value: 'STOP_COMPLETED', en: 'Stop completed', ar: 'تم إكمال المحطة' },
  { value: 'POD_RECORDED', en: 'Proof of delivery recorded', ar: 'تم تسجيل إثبات التسليم' },
  { value: 'PARTIAL_DELIVERY_RECORDED', en: 'Partial delivery recorded', ar: 'تم تسجيل تسليم جزئي' },
  { value: 'ASSIGNMENT_CHANGED', en: 'Trip assignment changed', ar: 'تم تغيير تعيين الرحلة' },
  { value: 'CARRIER_RECOVERY_APPROVED', en: 'Carrier recovery approved', ar: 'تم اعتماد استرداد الرحلة من الناقل' },
  { value: 'CARGO_HANDED_OFF', en: 'Cargo handed off', ar: 'تم نقل عهدة البضاعة' },
  { value: 'CARGO_HANDOFF_PLANNED', en: 'Cargo handoff planned', ar: 'تم تخطيط نقل عهدة البضاعة' },
  { value: 'DELIVERED', en: 'Trip delivered', ar: 'تم تسليم الرحلة' },
  { value: 'CLOSED', en: 'Trip closed', ar: 'تم إغلاق الرحلة' },
]
type DriverTab = 'route' | 'dispatch' | 'expenses'
const tabs: { key: DriverTab; en: string; ar: string }[] = [
  { key: 'route', en: 'Stops & delivery', ar: 'المحطات والتسليم' },
  { key: 'dispatch', en: 'Safety & dispatch', ar: 'السلامة والتنسيق' },
  { key: 'expenses', en: 'Expenses & documents', ar: 'المصاريف والمستندات' },
]

export function DigitalDriverWorkspace(props: DigitalWorkspaceProps) {
  const { locale, actor } = props
  const l = (en: string, ar: string) => label(locale, en, ar)
  const base = digitalUrl(props) + '/drivers'
  const [workspace, setWorkspace] = useState<DriverWorkspaceData>()
  const [selected, setSelected] = useState<string>()
  const selection = useRef<string | undefined>(undefined)
  const [detail, setDetail] = useState<DriverDetail>()
  const [workspaceError, setWorkspaceError] = useState('')
  const [detailError, setDetailError] = useState('')
  const [search, setSearch] = useState('')
  const [status, setStatus] = useState('')
  const [tab, setTab] = useState<DriverTab>('route')
  const [version, setVersion] = useState(0)
  const [form, setForm] = useState<DriverForm>()
  const [notice, setNotice] = useState('')
  const [driverView, setDriverView] = useState<'schedule' | 'assignments'>('schedule')

  useEffect(() => {
    let active = true
    api<DriverWorkspaceData>(base).then(result => {
      if (active) setWorkspace(result)
    }).catch(error => {
      if (active) {
        setWorkspace(undefined)
        setWorkspaceError(errorText(error, locale))
      }
    })
    return () => { active = false }
  }, [base, locale, version])

  useEffect(() => {
    if (!selected) return
    let active = true
    api<DriverDetail>(base + '/trips/' + selected).then(result => {
      if (active) setDetail(result)
    }).catch(error => {
      if (active) {
        setDetail(undefined)
        setDetailError(errorText(error, locale))
      }
    })
    return () => { active = false }
  }, [base, locale, selected, version])

  function open(id?: string) {
    selection.current = id
    setSelected(id)
    setForm(undefined)
    setDetail(undefined)
    setDetailError('')
    setNotice('')
    setTab('route')
    if (id === selected && id) setVersion(value => value + 1)
  }
  function saved(result: DriverDetail) {
    if (result.id === selection.current) {
      setDetail(result)
      setForm(undefined)
      setNotice(l('Trip update saved.', 'تم حفظ تحديث الرحلة.'))
    }
    setVersion(value => value + 1)
  }

  if (!workspace) return <Block title={l('Driver Workspace', 'مساحة عمل السائق')}>
    {workspaceError ? <><p className="tr-error" role="alert">{workspaceError}</p><button type="button" className="secondary" onClick={() => {
      setWorkspaceError('')
      setVersion(value => value + 1)
    }}>{l('Retry', 'إعادة المحاولة')}</button></> : <Empty locale={locale}>{l('Loading assigned trips…', 'جارٍ تحميل الرحلات المعينة…')}</Empty>}
  </Block>

  const needle = search.trim().toLocaleLowerCase()
  const trips = workspace.trips.filter(row => (!status || row.status === status) &&
    (!needle || [row.reference, row.driverName, row.helperName, row.vehicleCode, row.cargoDescription]
      .some(field => field?.toLocaleLowerCase().includes(needle))))
  const refresh = () => {
    setWorkspaceError('')
    setDetailError('')
    setVersion(value => value + 1)
  }

  return <div className="tr-workspace driver-workspace" dir={locale === 'ar' ? 'rtl' : 'ltr'}>
    {actor.kind === 'DRIVER' && <DriverAssignmentNotifications key={base + actor.subjectId} base={base} locale={locale} onOpenTrip={open} />}
    {(actor.kind !== 'DRIVER' || driverView === 'assignments') && <Metrics entries={[
      { label: l('Active assignments', 'التكليفات النشطة'), value: formattedNumber(workspace.trips.filter(row => activeDriverStatuses.includes(row.status)).length, locale) },
      { label: l('Planned', 'مخطط لها'), value: formattedNumber(workspace.trips.filter(row => row.status === 'PLANNED').length, locale) },
      { label: l('Delivered, awaiting closure', 'تم التسليم وبانتظار الإغلاق'), value: formattedNumber(workspace.trips.filter(row => row.status === 'DELIVERED').length, locale) },
      { label: l('Closed', 'مغلقة'), value: formattedNumber(workspace.trips.filter(row => row.status === 'CLOSED').length, locale) },
    ]} />}
    {actor.kind === 'DRIVER' && <>
      <div className="driver-workspace__views" role="group" aria-label={l('Driver workspace view', 'طريقة عرض مساحة عمل السائق')}>
        <button className={driverView === 'schedule' ? 'primary' : 'secondary'} type="button"
          aria-pressed={driverView === 'schedule'} onClick={() => setDriverView('schedule')}>{l('Schedule', 'الجدول')}</button>
        <button className={driverView === 'assignments' ? 'primary' : 'secondary'} type="button"
          aria-pressed={driverView === 'assignments'} onClick={() => setDriverView('assignments')}>{l('All assignments', 'جميع التكليفات')}</button>
      </div>
      {driverView === 'schedule' && <DigitalDriverSchedule base={base} locale={locale} businessDate={workspace.businessDate}
        driverId={actor.subjectId} version={version} selectedTrip={selected} onOpen={open} />}
    </>}
    {(actor.kind !== 'DRIVER' || driverView === 'assignments') && <WorkspaceRegister title={actor.kind === 'DRIVER' ? l('My assigned trips', 'رحلاتي المعيّنة') : l('Driver assignments', 'تكليفات السائقين')}
      text={actor.kind === 'DRIVER' ? actor.displayName : undefined}>
      <SearchBar locale={locale} text={search} setText={setSearch} status={status} setStatus={setStatus}
        values={[...new Set(workspace.trips.map(row => row.status))]} onRefresh={refresh} />
      {!trips.length ? <Empty locale={locale} /> : actor.kind === 'DRIVER' ? <div className="driver-trip-list">
        {trips.map(row => <button className="driver-trip" type="button" key={row.id} onClick={() => open(row.id)}
          aria-haspopup="dialog" aria-expanded={selected === row.id} aria-controls={selected === row.id ? 'driver-trip-detail' : undefined}>
          <span><strong>{row.reference}</strong><small>{[row.driverName, row.vehicleCode, row.cargoDescription].filter(Boolean).join(' · ')}</small>
            <small>{driverTime(row.plannedDispatchAt, locale)}</small></span>
          <Status locale={locale} value={row.status} />
        </button>)}
      </div> : <div className="table-scroll driver-trip-table"><GridTable gridId="driver-trip-list">
        <thead><tr>{[l('Trip', 'الرحلة'), l('Driver', 'السائق'), l('Vehicle', 'المركبة'), l('Planned dispatch', 'الإرسال المخطط'),
          l('Status', 'الحالة'), l('Action', 'الإجراء')].map(title => <th key={title} scope="col">{title}</th>)}</tr></thead>
        <tbody>{trips.map(row => <tr key={row.id} data-selected={row.id === selected}>
          <td><strong><bdi>{row.reference}</bdi></strong>{row.cargoDescription && <small className="tr-secondary">{row.cargoDescription}</small>}</td>
          <td>{row.driverName ?? '—'}{row.helperName && <small className="tr-secondary">{row.helperName}</small>}</td>
          <td><bdi>{row.vehicleCode ?? '—'}</bdi></td>
          <td>{driverTime(row.plannedDispatchAt, locale)}</td><td><Status locale={locale} value={row.status} /></td>
          <td><button className="small-button" type="button" onClick={() => open(row.id)}
            aria-haspopup="dialog" aria-expanded={selected === row.id} aria-controls={selected === row.id ? 'driver-trip-detail' : undefined}>{l('Open trip', 'فتح الرحلة')}</button></td>
        </tr>)}</tbody>
      </GridTable></div>}
    </WorkspaceRegister>}
    {selected && <EntryDrawer wide title={detail?.reference ?? workspace.trips.find(row => row.id === selected)?.reference ?? l('Trip details','تفاصيل الرحلة')}
      description={detail?.cargoDescription ?? undefined} onClose={() => open(undefined)}>
      <div id="driver-trip-detail" className="driver-detail">
      {detailError && <Block title={l('Trip details', 'تفاصيل الرحلة')}>
        <p className="tr-error" role="alert">{detailError}</p>
        <button type="button" className="secondary" onClick={refresh}>{l('Retry', 'إعادة المحاولة')}</button>
      </Block>}
      {!detail && !detailError && <Block title={l('Trip details', 'تفاصيل الرحلة')}><Empty locale={locale}>{l('Loading trip…', 'جارٍ تحميل الرحلة…')}</Empty></Block>}
      {detail?.id === selected && <>
        <DriverTripHeader detail={detail} props={props} onForm={next => { setNotice(''); setForm(next) }} />
        {notice && <p className="tr-success" role="status">{notice}</p>}
        {form && <DriverRecordForm key={form.kind === 'action' ? form.action + (form.stop?.id ?? '') : form.kind}
            form={form} locale={locale} path={base + '/trips/' + detail.id} workspace={workspace} trip={detail}
            onSaved={saved} onCancel={() => setForm(undefined)} />}
        <nav className="driver-tabs" aria-label={l('Trip workspace', 'مساحة عمل الرحلة')}>
          {tabs.map(item => <button className={tab === item.key ? 'primary' : 'secondary'} type="button" aria-pressed={tab === item.key}
            key={item.key} onClick={() => setTab(item.key)}>{label(locale, item.en, item.ar)}</button>)}
        </nav>
        <DriverTripSections tab={tab} detail={detail} props={props} workspace={workspace} path={base + '/trips/' + detail.id}
          onForm={next => { setNotice(''); setForm(next) }} />
      </>}
      </div>
    </EntryDrawer>}
  </div>
}

function DriverTripHeader({ detail, props, onForm }: {
  detail: DriverDetail; props: DigitalWorkspaceProps; onForm: (form: DriverForm) => void
}) {
  const { locale, actor, permissions } = props
  const l = (en: string, ar: string) => label(locale, en, ar)
  const internal = actor.kind === 'INTERNAL'
  const update = !internal || digitalPermission(permissions, 'update')
  const create = !internal || digitalPermission(permissions, 'create')
  const approve = internal && digitalPermission(permissions, 'approve')
  const driverId = internal ? detail.driverId : actor.subjectId
  const changedAt = detail.assignmentChangedAt
  const accepted = detail.acknowledgements.some(row => row.driverId === driverId && (!changedAt || row.acknowledgedAt >= changedAt))
  const lastInspection = detail.inspections.find(row => row.driverId === driverId && (!changedAt || row.recordedAt >= changedAt))
  const active = activeDriverStatuses.includes(detail.status)
  const checkedInAt = detail.attendance?.checkedInAt || undefined
  const checkedOutAt = detail.attendance?.checkedOutAt || undefined
  const inspectionOpen = inspectionStatuses.includes(detail.status) || (active && Boolean(changedAt))
  const action = (name: DriverAction, enabled = true) => <button type="button" className="secondary"
    disabled={!enabled} onClick={() => onForm({ kind: 'action', action: name })}>{l(...actionNames[name])}</button>

  return <Block title={l('Assignment','التكليف')}
    actions={<><Status value={detail.status} locale={locale} />
      <RecordHistoryButton base={digitalUrl(props)} kind="TRIP" id={detail.id} locale={locale}
        enabled={internal && permissions.includes('audit.history') && permissions.includes('transport.view')} title={detail.reference} /></>}>
    <Facts entries={[
      { label: l('Driver', 'السائق'), value: detail.driverName },
      { label: l('Helper', 'مساعد السائق'), value: detail.helperName },
      { label: l('Vehicle', 'المركبة'), value: [detail.vehicleCode, detail.vehicleName].filter(Boolean).join(' · ') || null },
      { label: l('Equipment', 'المعدات'), value: choiceLabel(equipmentOptions, detail.equipment, locale) },
      { label: l('Planned dispatch', 'إرسال مخطط'), value: driverTime(detail.plannedDispatchAt, locale) },
      { label: l('Latest ETA', 'آخر وقت وصول متوقع'), value: driverTime(detail.latestEta, locale) },
      { label: l('Route', 'المسار'), value: detail.route?.routeName },
      { label: l('Distance (km)', 'المسافة (كم)'), value: formattedNumber(detail.route?.distanceKm, locale) },
      { label: l('Acceptance', 'القبول'), value: accepted ? l('Accepted', 'تم القبول') : l('Awaiting acceptance', 'بانتظار القبول') },
      { label: l('Pre-trip inspection', 'الفحص قبل الرحلة'), value: lastInspection ?
        (lastInspection.passed ? l('Passed', 'ناجح') : l('Needs attention', 'يتطلب الانتباه')) : l('Pending', 'معلق') },
      { label: l('Check-in time', 'وقت تسجيل بدء الرحلة'), value: driverTime(checkedInAt, locale) },
      { label: l('Check-out time', 'وقت تسجيل انتهاء الرحلة'), value: driverTime(checkedOutAt, locale) },
    ]} />
    {detail.notes && <p className="driver-note">{detail.notes}</p>}
    <div className="tr-actions driver-actions">
      {update && active && !checkedInAt && action('TRIP_CHECK_IN')}
      {update && detail.status === 'DELIVERED' && checkedInAt && !checkedOutAt && action('TRIP_CHECK_OUT')}
      {update && !accepted && (active || inspectionOpen) && action('ACKNOWLEDGE')}
      {update && inspectionOpen && <button type="button" className="secondary" onClick={() => onForm({ kind: 'inspection' })}>
        {l('Pre-trip inspection', 'الفحص قبل الرحلة')}</button>}
      {update && ['DISPATCHED', 'DELAYED'].includes(detail.status) && action('DEPART', (!changedAt && detail.status === 'DELAYED') || (accepted && lastInspection?.passed === true))}
      {update && active && action('CHECK_IN')}
      {update && active && action('DELAY')}
      {update && active && action('UPDATE_ETA')}
      {create && active && <button type="button" className="secondary" onClick={() => onForm({ kind: 'incident' })}>{l('Report incident', 'الإبلاغ عن حادث')}</button>}
      {update && detail.status === 'DELIVERED' && (!detail.closure || detail.closure.status === 'RETURNED') && action('REQUEST_CLOSE')}
      {approve && detail.status === 'DELIVERED' && detail.closure?.status === 'REQUESTED' && <>{action('CLOSE')}{action('RETURN_CLOSE')}</>}
    </div>
    {(detail.status === 'DISPATCHED' || (active && changedAt)) && update && (!accepted || !lastInspection?.passed) && <p className="tr-note">
      {l('Accept the trip and pass the pre-trip inspection to enable departure.', 'اقبل الرحلة واجتز الفحص قبل الرحلة لتمكين المغادرة.')}
    </p>}
    {detail.closure && <p className="tr-note">
      <b>{choiceLabel(driverStatuses, detail.status === 'CLOSED' ? 'CLOSED' : detail.closure.status, locale)}</b>
      {' · ' + driverTime(detail.closure.requestedAt, locale)}
      {detail.closure.requestNote && ' · ' + detail.closure.requestNote}
      {detail.closure.reviewNote && ' · ' + detail.closure.reviewNote}
    </p>}
  </Block>
}

function DriverTripSections({ tab, detail, props, workspace, path, onForm }: {
  tab: DriverTab; detail: DriverDetail; props: DigitalWorkspaceProps; workspace: DriverWorkspaceData; path: string; onForm: (form: DriverForm) => void
}) {
  const { locale, actor, permissions } = props
  const l = (en: string, ar: string) => label(locale, en, ar)
  const internal = actor.kind === 'INTERNAL'
  const canHistory = internal && permissions.includes('audit.history')
  const update = !internal || digitalPermission(permissions, 'update')
  const create = !internal || digitalPermission(permissions, 'create')
  const approve = internal && digitalPermission(permissions, 'approve')
  const active = activeDriverStatuses.includes(detail.status)
  if (tab === 'route') {
    const next = detail.stops.find(stop => stop.status !== 'COMPLETED')
    return <>
      <Block title={l('Ordered stops', 'المحطات بالترتيب')}>
        {detail.stops.length ? <ul className="driver-record-list">
          {detail.stops.map(stop => <li key={stop.id}>
            <div className="driver-record-head"><h3>{stop.sequence} · {stop.location}</h3><Status value={stop.status} locale={locale} /></div>
            <p>{choiceLabel(stopTypes, stop.type, locale)} · {driverTime(stop.appointmentAt, locale)}{stop.contact && (' · ' + stop.contact)}</p>
            {stop.loadAction && <p>{stop.loadAction}</p>}
            {stop.instructions && <p>{stop.instructions}</p>}
            {stop.loadedQuantity != null && <p>{l('Actual loaded quantity', 'الكمية المحملة فعلياً')} · {formattedNumber(stop.loadedQuantity, locale)}</p>}
            {stop.arrivedAt && <p>{l('Arrived', 'تم الوصول')} · {driverTime(stop.arrivedAt, locale)}</p>}
            {stop.completedAt && <p>{l('Completed', 'تم الإكمال')} · {driverTime(stop.completedAt, locale)}</p>}
            {update && active && next?.id === stop.id && <div className="tr-actions">
              {stop.status === 'PENDING' && <button type="button" className="secondary"
                onClick={() => onForm({ kind: 'action', action: 'ARRIVE_STOP', stop })}>{l(...actionNames.ARRIVE_STOP)}</button>}
              <button type="button" className="primary" onClick={() => onForm({ kind: 'action', action: 'COMPLETE_STOP', stop })}>
                {stop.type === 'PICKUP' ? l('Confirm pickup quantity', 'تأكيد كمية الاستلام') : l(...actionNames.COMPLETE_STOP)}
              </button>
            </div>}
          </li>)}
        </ul> : <Empty locale={locale} />}
      </Block>
      <Block title={l('Shipment instructions & proof', 'تعليمات الشحنة وإثبات التسليم')}>
        {detail.orders.length ? <ul className="driver-record-list">
          {detail.orders.map(order => <li key={order.id}>
            <div className="driver-record-head"><h3>{order.reference} · {order.customerName}</h3><Status value={order.status} locale={locale} /></div>
            <p>{order.pickupLocation} → {order.deliveryLocation}{order.customerReference && ' · ' + order.customerReference}</p>
            <p>{order.cargoDescription} · {formattedNumber(order.quantity, locale)} {order.unit}</p>
            {order.pickupContact && <p>{l('Pickup contact', 'جهة اتصال الاستلام')} · {order.pickupContact}</p>}
            {order.deliveryContact && <p>{l('Delivery contact', 'جهة اتصال التسليم')} · {order.deliveryContact}</p>}
            {order.instructions && <p>{order.instructions}</p>}
            {!!order.partialQuantity && !order.podId && <p className="tr-note">
              {l('Partial delivery recorded', 'تم تسجيل تسليم جزئي')} · {formattedNumber(order.partialQuantity, locale)} {order.unit}
              {order.currentAssignment !== false && ` · ${l('Remaining', 'المتبقي')}: ${formattedNumber(order.remainingQuantity, locale)} ${order.unit}`}
            </p>}
            {order.podId ? <>
              <p><strong>{l('Proof recorded', 'تم تسجيل الإثبات')}</strong> · {order.receiver} · {driverTime(order.deliveredAt, locale)}</p>
              <p>{choiceLabel(conditions, order.condition, locale)} · {choiceLabel(signatures, order.signature, locale)}</p>
              {order.proofNotes && <p>{order.proofNotes}</p>}
              {order.proofFileName && <a className="small-button" href={path + '/orders/' + order.id + '/proof'}>
                {l('Download evidence', 'تنزيل الإثبات')} · {order.proofFileName}</a>}
            </> : order.intermediateLeg ?
              <p className="tr-note">{l('Dispatch records the next trip handoff after the hub stop.', 'يسجل المرسل نقل العهدة إلى الرحلة التالية بعد المحطة.')}</p>
              : update && active && order.currentAssignment !== false && deliveryComplete(detail, order) ? <button type="button" className="primary"
              onClick={() => onForm({ kind: 'proof', order })}>{l('Capture proof of delivery', 'تسجيل إثبات التسليم')}</button>
              : <p className="tr-note">{l('Proof can be captured after the delivery stop is completed.', 'يمكن تسجيل الإثبات بعد إكمال محطة التسليم.')}</p>}
          </li>)}
        </ul> : <Empty locale={locale} />}
      </Block>
      <Block title={l('Trip milestones', 'مراحل الرحلة')}>
        {detail.timeline.length ? <ol className="tr-timeline">{detail.timeline.map(event => <li key={event.id}>
          <b>{choiceLabel([...eventTypes, ...additionalEvents], event.eventType, locale)}</b>
          <time className="tr-secondary">{driverTime(event.occurredAt, locale)}</time>
          {event.driverName && <small className="tr-secondary">{event.driverName}</small>}
          {event.note && <p>{event.note}</p>}
        </li>)}</ol> : <Empty locale={locale} />}
      </Block>
    </>
  }
  if (tab === 'dispatch') return <>
    <Block title={l('Trip conversation', 'محادثة الرحلة')} actions={create &&
      <button type="button" className="primary" onClick={() => onForm({ kind: 'message' })}>
        {internal ? l('Reply to driver', 'الرد على السائق') : l('Message dispatch', 'مراسلة التنسيق')}
      </button>}>
      {detail.messages.length ? <ul className="driver-record-list">{detail.messages.map(message => <li key={message.id}>
        <h3>{message.senderName} · {message.senderKind === 'DRIVER' ? l('Driver', 'السائق') : l('Dispatch', 'التنسيق')}</h3>
        <small>{driverTime(message.sentAt, locale)}</small><p className="driver-note">{message.message}</p>
      </li>)}</ul> : <Empty locale={locale} />}
    </Block>
    <Block title={l('Safety incidents', 'حوادث السلامة')}>
      {detail.incidents.length ? <ul className="driver-record-list">{detail.incidents.map(incident => <li key={incident.id}>
        <div className="driver-record-head"><h3>{choiceLabel(incidentTypes, incident.incidentType, locale)} · {incident.location}</h3>
          <span className="tr-status" data-status={incident.status}>{choiceLabel(driverStatuses, incident.status, locale)}</span></div>
        <p>{choiceLabel(severityChoices, incident.severity, locale)} · {driverTime(incident.occurredAt, locale)}</p>
        <p className="driver-note">{incident.details}</p>
        {incident.resolutionNote && <p>{l('Resolution', 'الإجراء المتخذ')} · {incident.resolutionNote}</p>}
        <div className="tr-actions">
          <RecordHistoryButton base={path} kind="DRIVER_INCIDENT" id={incident.id} locale={locale}
            enabled={canHistory} timeZone={workspace.timezone} title={choiceLabel(incidentTypes, incident.incidentType, locale)}
            className="small-button" />
          {approve && incident.status === 'OPEN' && <button type="button" className="secondary"
            onClick={() => onForm({ kind: 'resolveIncident', incident })}>{l('Resolve incident', 'معالجة الحادث')}</button>}
        </div>
      </li>)}</ul> : <Empty locale={locale} />}
    </Block>
    <Block title={l('Readiness history', 'سجل الجاهزية')}>
      {[...detail.acknowledgements.map(row => ({ ...row, date: row.acknowledgedAt, title: l('Accepted', 'تم القبول') })),
        ...detail.inspections.map(row => ({ ...row, date: row.recordedAt,
          title: row.passed ? l('Inspection passed', 'تم اجتياز الفحص') : l('Inspection needs attention', 'الفحص يتطلب الانتباه') }))]
        .sort((a, b) => b.date.localeCompare(a.date)).map(row => <p className="driver-note" key={row.id}>
          <b>{row.title}</b> · {row.driverName} · {driverTime(row.date, locale)}{row.note && ' · ' + row.note}
        </p>)}
      {!detail.acknowledgements.length && !detail.inspections.length && <Empty locale={locale} />}
    </Block>
  </>
  return <>
    <Block title={l('Trip paperwork', 'مستندات الرحلة')}>
      {detail.documents.length ? <ul className="driver-record-list">{detail.documents.map(document => <li key={document.id}>
        <strong>{choiceLabel(documentKinds, document.kind, locale)}</strong>
        <p>{document.fileName} · {driverTime(document.createdAt, locale)}</p>
        <a className="small-button" href={path + '/documents/' + document.id}>{l('Download document', 'تنزيل المستند')}</a>
      </li>)}</ul> : <Empty locale={locale} />}
    </Block>
    <Block title={l('Fuel and road toll claims', 'مطالبات الوقود ورسوم الطرق')}
      actions={create && detail.status !== 'PLANNED' && <button type="button" className="primary"
        onClick={() => onForm({ kind: 'expense' })}>{l('Submit expense', 'تقديم مصروف')}</button>}>
      {detail.expenses.length ? <ul className="driver-record-list">{detail.expenses.map(expense => <li key={expense.id}>
        <div className="driver-record-head"><h3>{choiceLabel(expenseTypes, expense.category, locale)} · {expense.reference}</h3>
          <span className="tr-status" data-status={expense.status}>{choiceLabel(driverStatuses, expense.status, locale)}</span></div>
        <p>{expense.driverName} · {expense.incurredOn} · {money(expense.amount, locale, workspace.currency)}</p>
        {expense.notes && <p>{expense.notes}</p>}
        {expense.reviewNote && <p>{l('Review note', 'ملاحظة المراجعة')} · {expense.reviewNote}</p>}
        <div className="tr-actions">
          <RecordHistoryButton base={path} kind="DRIVER_EXPENSE" id={expense.id} locale={locale}
            enabled={canHistory} timeZone={workspace.timezone} title={expense.reference} className="small-button" />
          {expense.fileName && <a className="small-button" href={path + '/expenses/' + expense.id + '/receipt'}>{l('Download receipt', 'تنزيل الإيصال')}</a>}
          {approve && expense.status === 'SUBMITTED' && <>
            {(expense.category === 'FUEL' || permissions.includes('finance.create')) &&
              <button type="button" className="secondary" onClick={() => onForm({ kind: 'reviewExpense', expense, decision: 'VERIFY' })}>
                {l('Verify expense', 'التحقق من المصروف')}</button>}
            <button type="button" className="secondary" onClick={() => onForm({ kind: 'reviewExpense', expense, decision: 'RETURN' })}>
              {l('Return for correction', 'إعادة للتصحيح')}</button>
          </>}
        </div>
      </li>)}</ul> : <Empty locale={locale} />}
    </Block>
  </>
}
