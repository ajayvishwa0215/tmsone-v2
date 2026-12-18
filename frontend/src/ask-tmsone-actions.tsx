import { displayTime } from './transport-model'
import { useEffect, useId, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { useControlRead } from './control-tower-detail'
import { localControlTime } from './control-tower-model'
import { EntryDrawer } from './entry-drawer'
import { MasterPicker } from './master-data-picker'
import {
  body, choiceLabel, documentLocale, equipmentOptions, formattedNumber, label, numberOf, optionalText,
  priorities, serviceOptions, stopTypes, textOf, units,
} from './transport-model'
import type { Locale } from './transport-model'
import { choices, Empty, SelectField, TextArea, TextField } from './transport-ui'
import './ask-tmsone-actions.css'

type Kind = 'ORDER_DRAFT' | 'LOAD_CONSOLIDATION' | 'ROUTE_PREVIEW' | 'DELAY_MESSAGE'
export type AssistantAction = { kind: Kind; reference?: string }
type Navigate = (screen: string, id?: string) => void
type Option = { id: string; reference: string; label: string }
type Options = Record<string, Option[] | undefined>
type Input = Record<string, unknown>
type Preview = { reference: string; details: Record<string, unknown>; fingerprint: string }
type Proposal = Omit<Preview, 'fingerprint'> & {
  id: string; kind: Kind; status: 'PENDING' | 'APPROVED' | 'REJECTED'; own: boolean; createdAt: string; createdBy: string
  resultReference?: string; resultScreen?: string; resultId?: string
  expired?: boolean; decidedAt?: string; decidedBy?: string
}
type Register = { canPropose: boolean; canApprove: boolean; proposals: Proposal[] }

const actionTitles: Record<Kind, [string, string]> = {
  ORDER_DRAFT: ['Prepare an order draft', 'إعداد مسودة طلب'],
  LOAD_CONSOLIDATION: ['Consolidate loads', 'تجميع الحمولات'],
  ROUTE_PREVIEW: ['Preview a route', 'معاينة المسار'],
  DELAY_MESSAGE: ['Draft a delay message', 'إعداد مسودة رسالة تأخير'],
}
const effects: Record<Kind, [string, string]> = {
  ORDER_DRAFT: ['Approval creates a draft in Orders for the selected branch.', 'ينشئ الاعتماد مسودة في الطلبات للفرع المحدد.'],
  LOAD_CONSOLIDATION: ['Approval creates a consolidated load for the selected orders and vehicle.', 'ينشئ الاعتماد حمولة مجمّعة للطلبات والمركبة المحددة.'],
  ROUTE_PREVIEW: ['Approval records the reviewed route preview. Trip changes are made separately in Dispatch & Trips.', 'يسجّل الاعتماد معاينة المسار التي تمت مراجعتها. تُجرى تغييرات الرحلة بشكل منفصل في الإرسال والرحلات.'],
  DELAY_MESSAGE: ['Approval makes the draft available to copy for manual follow-up.', 'يتيح الاعتماد نسخ المسودة للمتابعة اليدوية.'],
}
const statusNames: Record<Proposal['status'], [string, string]> = {
  PENDING: ['Awaiting approval', 'بانتظار الاعتماد'], APPROVED: ['Approved', 'معتمد'], REJECTED: ['Rejected', 'مرفوض'],
}

function failureText(failure: unknown, locale: Locale) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (failure instanceof ApiError) {
    if (failure.status === 403) return l('Your role does not allow this action.', 'دورك لا يتيح هذا الإجراء.')
    if (failure.status === 404) return l('The record is no longer available in this branch.', 'السجل لم يعد متاحًا في هذا الفرع.')
    if (failure.status === 409) return l('The proposal or source records changed. Refresh the queue or generate a new preview.',
      'تغيّر الاقتراح أو تغيّرت السجلات المصدر. حدّث قائمة الموافقات أو أنشئ معاينة جديدة.')
    if (failure.status === 400 || failure.status === 422) return locale === 'en' ? failure.message :
      l('Check the values and try again.', 'تحقق من القيم وحاول مرة أخرى.')
  }
  return l('The request could not be completed. Try again.', 'تعذّر إكمال الطلب. حاول مرة أخرى.')
}

function pickerOptions(options: Option[]) {
  return options.map(item => ({ id: item.id, code: item.reference, name: item.label }))
}

function OrderFields({ options, locale }: { options: Options; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const sites = options.locations ?? []
  const [pickupId, setPickupId] = useState('')
  const [deliveryId, setDeliveryId] = useState('')
  const pickup = sites.find(item => item.id === pickupId)?.label
  const delivery = sites.find(item => item.id === deliveryId)?.label
  return <>
    <fieldset className="tr-grid">
      <legend>{l('Customer and service', 'العميل والخدمة')}</legend>
      <MasterPicker locale={locale} title={l('Customer', 'العميل')} items={pickerOptions(options.customers ?? [])} name="customerId" required />
      <TextField title={l('Customer PO / reference', 'أمر الشراء / مرجع العميل')} name="customerReference" maxLength={100} required />
      <SelectField name="serviceType" title={l('Service type', 'نوع الخدمة')} defaultValue="STANDARD">{choices(serviceOptions, locale)}</SelectField>
      <SelectField name="priority" title={l('Priority', 'الأولوية')} defaultValue="STANDARD">{choices(priorities, locale)}</SelectField>
    </fieldset>
    <fieldset className="tr-grid">
      <legend>{l('Pickup and delivery', 'الاستلام والتسليم')}</legend>
      {sites.length > 0 && <>
        <MasterPicker title={l('Pickup location master', 'السجل الرئيسي لموقع الاستلام')} locale={locale} items={pickerOptions(sites)}
          name="pickupLocationId" value={pickupId} onChange={setPickupId} empty={l('Enter a location below', 'أدخل الموقع أدناه')} />
        <MasterPicker title={l('Delivery location master', 'السجل الرئيسي لموقع التسليم')} locale={locale} items={pickerOptions(sites)}
          name="deliveryLocationId" value={deliveryId} onChange={setDeliveryId} empty={l('Enter a location below', 'أدخل الموقع أدناه')} />
      </>}
      <TextField title={l('Pickup location', 'موقع الاستلام')} name="pickupLocation" key={'p'+pickupId} defaultValue={pickup} readOnly={!!pickup} maxLength={160} required />
      <TextField title={l('Delivery location', 'موقع التسليم')} name="deliveryLocation" key={'d'+deliveryId} defaultValue={delivery} readOnly={!!delivery} maxLength={160} required />
      <TextField title={l('Pickup appointment (branch time)', 'موعد الاستلام (توقيت الفرع)')} name="pickupAt" type="datetime-local" required />
      <TextField title={l('Delivery deadline (branch time)', 'مهلة التسليم (توقيت الفرع)')} name="deliveryAt" type="datetime-local" />
      <TextField title={l('Pickup contact', 'جهة اتصال الاستلام')} name="pickupContact" maxLength={120} />
      <TextField title={l('Delivery contact', 'جهة اتصال التسليم')} name="deliveryContact" maxLength={120} />
    </fieldset>
    <fieldset className="tr-grid">
      <legend>{l('Cargo and charges', 'البضائع والرسوم')}</legend>
      <TextField title={l('Cargo description', 'وصف البضائع')} name="cargoDescription" maxLength={300} required wide />
      <TextField title={l('Quantity', 'الكمية')} name="quantity" type="number" min="0.001" step="0.001" required />
      <SelectField title={l('Unit', 'الوحدة')} name="unit" defaultValue="PALLET">{choices(units, locale)}</SelectField>
      <TextField title={l('Weight (tonnes)', 'الوزن (طن)')} name="weightTonnes" type="number" min="0" step="0.001" required />
      <SelectField title={l('Equipment', 'المعدات')} name="equipment" required>
        <option value="">{l('Choose equipment', 'اختر المعدات')}</option>{choices(equipmentOptions, locale)}
      </SelectField>
      <TextField title={l('Transport rate', 'سعر النقل')} name="rate" type="number" min="0" step="0.01" required />
      <TextArea title={l('Instructions', 'التعليمات')} name="instructions" rows={2} maxLength={1000} />
    </fieldset>
  </>
}

function orderInput(form: FormData) {
  return {
    customerId: textOf(form, 'customerId'), customerReference: textOf(form, 'customerReference'),
    pickupLocation: textOf(form, 'pickupLocation'), deliveryLocation: textOf(form, 'deliveryLocation'),
    pickupAt: textOf(form, 'pickupAt'), deliveryAt: optionalText(form, 'deliveryAt'),
    pickupContact: optionalText(form, 'pickupContact'), deliveryContact: optionalText(form, 'deliveryContact'),
    serviceType: textOf(form, 'serviceType'), priority: textOf(form, 'priority'), cargoDescription: textOf(form, 'cargoDescription'),
    quantity: textOf(form, 'quantity'), unit: textOf(form, 'unit'), weightTonnes: textOf(form, 'weightTonnes'),
    equipment: textOf(form, 'equipment'), rate: textOf(form, 'rate'), instructions: optionalText(form, 'instructions'),
    masterData: { pickupLocationId: optionalText(form, 'pickupLocationId'), deliveryLocationId: optionalText(form, 'deliveryLocationId') },
  }
}

function SuggestedOrders({ options, locale }: { options: Option[]; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [search, setSearch] = useState('')
  const [selected, setSelected] = useState<string[]>([])
  const query = search.trim().toLocaleLowerCase()
  const matching = options.filter(item => selected.includes(item.id) || `${item.reference} ${item.label}`.toLocaleLowerCase().includes(query))
  return <fieldset className="ask-action__orders">
    <legend>{l('Select 2–20 booked orders for the same lane', 'اختر من طلبين إلى ٢٠ طلبًا محجوزًا للمسار نفسه')}</legend>
    <TextField title={l('Find orders', 'البحث عن الطلبات')} type="search" value={search} onChange={event => {
      event.stopPropagation()
      setSearch(event.target.value)
    }} />
    <small className="tr-note">{formattedNumber(selected.length, locale)} {l('orders selected', 'طلبات محددة')}</small>
    <div className="ask-action__pick-list">
      {matching.map(item => <label key={item.id}>
        <input type="checkbox" name="orderIds" value={item.id} checked={selected.includes(item.id)}
          disabled={selected.length === 20 && !selected.includes(item.id)} onChange={event => {
            setSelected(event.target.checked ? [...selected, item.id] : selected.filter(id => id !== item.id))
          }} />
        <span><strong><bdi>{item.reference}</bdi></strong> <bdi>{item.label}</bdi></span>
      </label>)}
      {matching.length === 0 && <Empty locale={locale} />}
    </div>
  </fieldset>
}

type Vehicle = { id: string; code: string; name: string; payload: number; loadPercent: number; equipment: string }
type RouteVisit = { id: string; location: string; type: string; arrival: string; leaves: string; legMinutes: number }
type RoutePlan = { distanceKm: number; dutyMinutes: number; finish: string; visits: RouteVisit[] }
type Details = Record<string, unknown>
const detailText = (details: Details, key: string) => typeof details[key] === 'string' ? details[key] : undefined
const detailList = <T,>(details: Details, key: string) => Array.isArray(details[key]) ? details[key] as T[] : []

function statusText(proposal: Proposal, locale: Locale) {
  if (proposal.status === 'PENDING' && proposal.expired) return label(locale, 'Expired', 'منتهي الصلاحية')
  return label(locale, ...statusNames[proposal.status])
}

function ProposalStatus({ proposal, locale }: { proposal: Proposal; locale: Locale }) {
  return <span className="tr-status" data-status={proposal.status}>{statusText(proposal, locale)}</span>
}

export function AssistantActionPanel({ base, version, locale, action, actionRun = 0, onNavigate }: {
  base: string; version: number; locale: Locale; action?: AssistantAction; actionRun?: number; onNavigate?: Navigate
}) {
  return <AssistantActionWorkspace key={base} base={base} version={version} locale={locale} action={action} actionRun={actionRun} onNavigate={onNavigate} />
}

function AssistantActionWorkspace({ base, version, locale, action, actionRun, onNavigate }: {
  base: string; version: number; locale: Locale; action?: AssistantAction; actionRun: number; onNavigate?: Navigate
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const url = base.replace(/\/control-tower$/, '') + '/control-tower/assistant/actions'
  const [dismissedRun, dismiss] = useState<number>()
  const [queue, setQueue] = useState<true | Proposal>()
  const [revision, setRevision] = useState(0)
  const result = useControlRead<Register>(url, version + revision)
  const register = result?.data
  const active = action && dismissedRun !== actionRun ? action : undefined
  const refresh = () => setRevision(value => value + 1)
  const pending = register?.proposals.filter(item => item.status === 'PENDING' && !item.expired).length
  return <>
    {register && (register.canPropose || register.canApprove || register.proposals.length > 0) && <div className="ask-action__queue-bar">
      <button className="small-button" type="button" onClick={() => { refresh(); setQueue(true) }}>{l('Assistant approvals', 'موافقات المساعد')}</button>
      {pending ? <span className="tr-note">{formattedNumber(pending, locale)} {l('awaiting approval', 'بانتظار الاعتماد')}</span> : null}
    </div>}
    {active && !result && <p role="status">{l('Checking action permissions…', 'جارٍ التحقق من صلاحيات الإجراء…')}</p>}
    {active && result?.error && <p className="tr-error" role="alert">{failureText(result.error, locale)}</p>}
    {active && register && !register.canPropose && <p className="tr-error" role="alert">
      {l('Your role does not allow assistant proposals.', 'دورك لا يتيح تقديم اقتراحات المساعد.')}</p>}
    {active && register?.canPropose && <ActionEditor key={`${actionRun}-${locale}`} url={url} version={version} locale={locale} action={active}
      onClose={() => dismiss(actionRun)} onSaved={proposal => { dismiss(actionRun); refresh(); setQueue(proposal) }} />}
    {queue && register && <ApprovalDrawer url={url} locale={locale} register={register} initial={queue === true ? undefined : queue}
      onClose={() => setQueue(undefined)} onRefresh={refresh} openResult={onNavigate && ((screen, id) => { setQueue(undefined); onNavigate(screen, id) })} />}
  </>
}

const factNames: Record<string, [string, string]> = {
  customer: ['Customer', 'العميل'], customerCode: ['Customer code', 'رمز العميل'], currency: ['Currency', 'العملة'],
  timezone: ['Branch timezone', 'المنطقة الزمنية للفرع'], status: ['Status', 'الحالة'],
  customerReference: ['Customer reference', 'مرجع العميل'], pickupLocation: ['Pickup location', 'موقع الاستلام'],
  deliveryLocation: ['Delivery location', 'موقع التسليم'], pickupAt: ['Pickup appointment', 'موعد الاستلام'],
  deliveryAt: ['Delivery deadline', 'مهلة التسليم'], cargoDescription: ['Cargo', 'البضائع'],
  quantity: ['Quantity', 'الكمية'], unit: ['Unit', 'الوحدة'], weightTonnes: ['Weight (tonnes)', 'الوزن (طن)'],
  equipment: ['Equipment', 'المعدات'], serviceType: ['Service', 'الخدمة'], rate: ['Rate', 'السعر'],
  pickupContact: ['Pickup contact', 'جهة اتصال الاستلام'], deliveryContact: ['Delivery contact', 'جهة اتصال التسليم'],
  priority: ['Priority', 'الأولوية'], instructions: ['Instructions', 'التعليمات'], references: ['Orders', 'الطلبات'],
  origin: ['Origin', 'المنشأ'], destination: ['Destination', 'الوجهة'], latestPickup: ['Latest pickup', 'آخر موعد للاستلام'],
  estimatedDelivery: ['Estimated delivery', 'التسليم المتوقع'], weight: ['Total weight (tonnes)', 'إجمالي الوزن (طن)'],
  pallets: ['Pallets', 'المنصات'], departure: ['Departure', 'المغادرة'], speed: ['Assumed speed (km/h)', 'السرعة المفترضة (كم/س)'],
  roadFactor: ['Distance multiplier', 'معامل المسافة'], shiftMinutes: ['Shift limit (minutes)', 'حد الوردية (دقيقة)'],
  breakMinutes: ['Break (minutes)', 'الاستراحة (دقيقة)'], order: ['Order', 'الطلب'], trip: ['Trip', 'الرحلة'],
  eta: ['Current ETA', 'الوصول المتوقع'], promisedAt: ['Promised delivery', 'موعد التسليم المتفق عليه'],
  delayMinutes: ['Estimated delay (minutes)', 'التأخير المتوقع (دقيقة)'],
}
const blockersText: Record<string,[string,string]> = {
  VEHICLE_NOT_AVAILABLE_FOR_LOAD: ['Choose another eligible vehicle.', 'اختر مركبة مؤهلة أخرى.'],
  MISSING_COORDINATES: ['Enter coordinates for each stop listed above.', 'أدخل إحداثيات كل توقف مدرج أعلاه.'],
  DEPARTURE_REQUIRED: ['Enter a departure time.', 'أدخل وقت المغادرة.'],
}

function ActionDetails({ kind, details, locale }: { kind: Kind; details: Details; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const facts = Object.entries(factNames).flatMap(([key, title]) => {
    const value = details[key]
    if (value == null) return []
    const localized = key === 'equipment' ? choiceLabel(equipmentOptions,String(value),locale)
      : key === 'unit' ? choiceLabel(units,String(value),locale)
      : key === 'serviceType' ? choiceLabel(serviceOptions,String(value),locale)
      : key === 'priority' ? choiceLabel(priorities,String(value),locale)
      : typeof value === 'string' && /^\d{4}-\d{2}-\d{2}T/.test(value) ? localControlTime(value,locale)
      : typeof value === 'number' ? formattedNumber(value,locale) : Array.isArray(value) ? value.join(', ') : String(value)
    return [[l(...title), <bdi key={key}>{localized}</bdi>] as const]
  })
  const blockers = detailList<string>(details,'blockers')
  const vehicle = detailList<Vehicle>(details,'vehicles').find(item => item.id === details.vehicleId)
  const route = details.proposal as RoutePlan | undefined
  const baseline = details.baseline as RoutePlan | undefined
  const waypoints = detailList<Waypoint>(details,'waypoints')
  return <>
    <dl className="ask-action__facts">{facts.map(([name,value]) => <div key={name}><dt>{name}</dt><dd>{value}</dd></div>)}
      {vehicle && <div><dt>{l('Selected vehicle','المركبة المحددة')}</dt><dd><bdi>{vehicle.code} · {vehicle.name}</bdi></dd></div>}
    </dl>
    {kind === 'ROUTE_PREVIEW' && <section className="ask-action__route">
      <h4>{l('Estimated stop sequence','تسلسل التوقفات التقديري')}</h4>
      <p className="tr-note">{l('Distance and time use a local estimate. Confirm road restrictions before dispatch.',
        'تستند المسافة والمدة إلى تقدير محلي. تحقق من قيود الطرق قبل الإرسال.')}</p>
      {route && <p>{l('Original','الأصلي')} <bdi>{formattedNumber(baseline?.distanceKm ?? route.distanceKm,locale)} km</bdi> · {l('Proposed','المقترح')} <bdi>{formattedNumber(route.distanceKm,locale)} km</bdi></p>}
      {route?.visits?.length ? <ol>{route.visits.map(visit => <li key={visit.id}>
        <strong><bdi>{visit.location}</bdi></strong> · {choiceLabel(stopTypes,visit.type,locale)} · {localControlTime(visit.arrival,locale)}
      </li>)}</ol> : waypoints.length > 0 && <ol>{waypoints.map(point => <li key={point.id}><bdi>{point.location}</bdi></li>)}</ol>}
    </section>}
    {kind === 'DELAY_MESSAGE' && <blockquote dir="auto" className="ask-action__message">{detailText(details,'message')}</blockquote>}
    {blockers.length > 0 && <div className="ask-action__blockers" role="alert">
      <strong>{l('Resolve these checks to continue','عالج نتائج التحقق للمتابعة')}</strong>
      <ul>{blockers.map(item => <li key={item}>{blockersText[item] ? l(...blockersText[item]) : <bdi>{item.replaceAll('_',' ')}</bdi>}</li>)}</ul>
    </div>}
  </>
}

function ApprovalDrawer({ url, locale, register, initial, onClose, onRefresh, openResult }: {
  url: string; locale: Locale; register: Register; initial?: Proposal; onClose: () => void
  onRefresh: () => void; openResult?: Navigate
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [selected,setSelected] = useState(initial)
  const [confirm,setConfirm] = useState<boolean>()
  const [busy,setBusy] = useState(false)
  const [message,setMessage] = useState('')
  const [error,setError] = useState('')
  async function decide(approve: boolean) {
    if (!selected) return
    setBusy(true)
    setError('')
    try {
      const proposal = await api<Proposal>(`${url}/${selected.id}/decision`,body('POST',{ approve }))
      setSelected(proposal)
      setConfirm(undefined)
      onRefresh()
    } catch (failure) {
      setError(failureText(failure,locale))
    } finally {
      setBusy(false)
    }
  }
  async function copy() {
    try {
      await navigator.clipboard.writeText(selected ? detailText(selected.details,'message') ?? '' : '')
      setMessage(l('Draft copied.','تم نسخ المسودة.'))
    } catch {
      setMessage(l('Select and copy the draft text above.','حدد نص المسودة أعلاه وانسخه.'))
    }
  }
  return <EntryDrawer wide title={l('Assistant approvals','موافقات المساعد')} onClose={onClose} busy={busy}>
    {!selected ? register.proposals.length === 0 ? <Empty locale={locale}>{l('No proposals in this branch.','لا توجد مقترحات في هذا الفرع.')}</Empty>
      : <ul className="ask-action__register">{register.proposals.map(item => <li key={item.id}>
        <div><strong>{l(...actionTitles[item.kind])} · <bdi>{item.reference}</bdi></strong>
          <small><bdi>{item.createdBy}</bdi> · {displayTime(item.createdAt,locale)}</small></div>
        <ProposalStatus proposal={item} locale={locale} />
        <button type="button" className="small-button" onClick={() => { setSelected(item); setMessage(''); setError('') }}>{l('Review','مراجعة')}</button>
      </li>)}</ul> : <div className="ask-action__approval">
      <button className="small-button" type="button" disabled={busy} onClick={() => { setSelected(undefined); setConfirm(undefined) }}>
        {l('All proposals','جميع المقترحات')}</button>
      <h3>{l(...actionTitles[selected.kind])} · <bdi>{selected.reference}</bdi></h3>
      <p><ProposalStatus proposal={selected} locale={locale} /> · {l('Submitted by','قدمه')} <bdi>{selected.createdBy}</bdi>
        {selected.decidedBy && <> · {l('Reviewed by','راجعه')} <bdi>{selected.decidedBy}</bdi></>}</p>
      <ActionDetails kind={selected.kind} details={selected.details} locale={locale} />
      {selected.status === 'PENDING' && selected.own && <p className="tr-note">
        {l('A different user with approval access must review this proposal.','يجب أن يراجع المقترح مستخدم آخر لديه صلاحية الاعتماد.')}</p>}
      {selected.status === 'PENDING' && register.canApprove && !selected.own && (confirm === undefined
        ? <div className="ask-tmsone__actions">
          <button type="button" className="primary" disabled={selected.expired} onClick={() => setConfirm(true)}>{l('Approve','اعتماد')}</button>
          <button type="button" className="small-button" onClick={() => setConfirm(false)}>{l('Reject','رفض')}</button>
        </div> : <>
          <p>{confirm ? l(...effects[selected.kind]) : l('Reject this proposal?','هل تريد رفض هذا المقترح؟')}</p>
          <div className="ask-tmsone__actions">
            <button type="button" className="primary" disabled={busy} onClick={() => void decide(confirm)}>
              {confirm ? l('Confirm approval','تأكيد الاعتماد') : l('Confirm rejection','تأكيد الرفض')}</button>
            <button type="button" className="small-button" disabled={busy} onClick={() => setConfirm(undefined)}>{l('Cancel','إلغاء')}</button>
          </div>
        </>)}
      {selected.status === 'APPROVED' && <div className="ask-tmsone__actions">
        {selected.kind === 'DELAY_MESSAGE' && <button type="button" className="small-button" onClick={() => void copy()}>{l('Copy approved draft','نسخ المسودة المعتمدة')}</button>}
        {selected.resultScreen && openResult && <button type="button" className="small-button"
          onClick={() => openResult(selected.resultScreen!,selected.resultId)}>{l('Open related record','فتح السجل المرتبط')} <bdi>{selected.resultReference}</bdi></button>}
      </div>}
      {message && <p role="status">{message}</p>}
      {error && <p className="tr-error" role="alert">{error}</p>}
    </div>}
  </EntryDrawer>
}

type MissingStop = { id: string; location: string }
type Waypoint = MissingStop & { latitude: number; longitude: number; source: 'MASTER' | 'PROVIDED' | 'ESTIMATE' }

function ActionEditor({ url, version, locale, action, onClose, onSaved }: {
  url: string; version: number; locale: Locale; action: AssistantAction; onClose: () => void; onSaved: (proposal: Proposal) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const { kind, reference } = action
  const result = useControlRead<Options>(`${url}/${kind}/options${reference ? '?' + new URLSearchParams({ reference }) : ''}`, version)
  const options = result?.data
  return <EntryDrawer wide title={l(...actionTitles[kind])} onClose={onClose}>
    {!result && <p role="status">{l('Loading branch records…', 'جارٍ تحميل سجلات الفرع…')}</p>}
    {result?.error ? <p className="tr-error" role="alert">{failureText(result.error, locale)}</p> : null}
    {options ? <ActionForm url={url} locale={locale} action={action} options={options} onSaved={onSaved} /> : null}
  </EntryDrawer>
}

function ActionForm({ url, locale, action, options, onSaved }: {
  url: string; locale: Locale; action: AssistantAction; options: Options; onSaved: (proposal: Proposal) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const { kind, reference } = action
  const sources = kind === 'ROUTE_PREVIEW' ? options.trips ?? [] : options.orders ?? []
  const exact = reference && sources.find(item => item.reference.toLowerCase() === reference.toLowerCase())
  const [source, setSource] = useState(exact ? exact.id : sources.length === 1 ? sources[0].id : '')
  const [message, setMessage] = useState('')
  const [coordinateFields, setCoordinateFields] = useState<(MissingStop & Partial<Waypoint>)[]>([])
  const [review, setReview] = useState<{ input: Input; preview: Preview; requestId: string }>()
  const [vehicleId, setVehicle] = useState('')
  const [issue, setIssue] = useState('')
  const [busy, setBusy] = useState(false)
  const results = useRef<HTMLHeadingElement>(null)
  const messageId = useId()
  const details = review?.preview.details
  const blockers = details ? detailList<string>(details, 'blockers') : []
  const vehicleOptions = details ? detailList<Vehicle>(details, 'vehicles') : []
  const reviewedVehicle = details && detailText(details, 'vehicleId')
  const unavailable = ({ ORDER_DRAFT: (options.customers ?? []).length === 0, LOAD_CONSOLIDATION: sources.length < 2,
    ROUTE_PREVIEW: sources.length === 0, DELAY_MESSAGE: sources.length === 0 })[kind]

  useEffect(() => { if (review) results.current?.focus() }, [review])

  async function createPreview(input: Input) {
    setBusy(true)
    setIssue('')
    setReview(undefined)
    try {
      const preview = await api<Preview>(`${url}/${kind}/preview`, body('POST', input))
      const gaps = detailList<MissingStop>(preview.details, 'missingStops')
      if (gaps.length > 0) setCoordinateFields(fields => [...fields, ...gaps.filter(stop => !fields.some(field => field.id === stop.id))])
      setVehicle(detailText(preview.details, 'vehicleId') ?? '')
      setReview({ input, preview, requestId: crypto.randomUUID() })
    } catch (failure) {
      setIssue(failureText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  function preview(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields = new FormData(event.currentTarget)
    let input: Input
    switch (kind) {
      case 'ORDER_DRAFT':
        input = orderInput(fields)
        break
      case 'LOAD_CONSOLIDATION': {
        const orderIds = fields.getAll('orderIds').map(String)
        if (orderIds.length < 2) {
          setIssue(l('Select at least two booked orders.', 'اختر طلبين محجوزين على الأقل.'))
          return
        }
        input = { orderIds, pickupTolerance: numberOf(fields, 'pickupTolerance'), travelMinutes: numberOf(fields, 'travelMinutes') }
        break
      }
      case 'ROUTE_PREVIEW':
        input = { tripId: source, departure: optionalText(fields, 'departure'), points: coordinateFields.map(stop => ({
          id: stop.id, latitude: numberOf(fields, `latitude-${stop.id}`), longitude: numberOf(fields, `longitude-${stop.id}`),
        })) }
        break
      case 'DELAY_MESSAGE':
        input = { orderId: source, message: message.trim(), language: documentLocale(locale) }
        break
    }
    void createPreview(input)
  }

  async function submit() {
    if (!review || blockers.length || kind === 'LOAD_CONSOLIDATION' && vehicleId !== reviewedVehicle) return
    setBusy(true)
    setIssue('')
    try {
      const proposal = await api<Proposal>(url, body('POST', { kind, input: review.input, fingerprint: review.preview.fingerprint, requestId: review.requestId }))
      onSaved(proposal)
    } catch (failure) {
      setIssue(failureText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  if (unavailable) return <Empty locale={locale}>{kind === 'ORDER_DRAFT'
    ? l('Add an active customer before starting an order draft.', 'أضف عميلاً نشطًا قبل بدء مسودة طلب.')
    : kind === 'LOAD_CONSOLIDATION' ? l('At least two eligible booked orders are required.', 'يلزم طلبان محجوزان مؤهلان على الأقل.')
      : l('No eligible records match in this branch.', 'لا توجد سجلات مؤهلة مطابقة في هذا الفرع.')}</Empty>

  return <div className="ask-action__layout" aria-busy={busy}>
    <p className="tr-note">{l(...effects[kind])}</p>
    <form className="ask-action__form" onSubmit={preview} onChange={() => { setReview(undefined); setIssue('') }}>
      <fieldset className="ask-action__fields" disabled={busy}>
        {kind === 'ORDER_DRAFT' && <OrderFields options={options} locale={locale} />}
        {kind === 'LOAD_CONSOLIDATION' && <>
          <SuggestedOrders options={sources} locale={locale} />
          <div className="tr-grid">
            <TextField title={l('Maximum pickup gap (minutes)', 'أقصى فرق بين مواعيد الاستلام (دقيقة)')}
              name="pickupTolerance" type="number" min={0} max={120} defaultValue={60} required />
            <TextField title={l('Travel and dwell estimate (minutes)', 'المدة المقدرة للسفر والانتظار (دقيقة)')}
              name="travelMinutes" type="number" min={1} max={1440} required />
          </div>
        </>}
        {(kind === 'ROUTE_PREVIEW' || kind === 'DELAY_MESSAGE') && <div className="tr-grid">
          <MasterPicker title={kind === 'ROUTE_PREVIEW' ? l('Trip', 'الرحلة') : l('Delayed order', 'الطلب المتأخر')}
            locale={locale} items={pickerOptions(sources)} value={source} required onChange={id => {
              setSource(id); setCoordinateFields([]); setMessage('')
            }} />
          {kind === 'ROUTE_PREVIEW' && <TextField title={l('Departure (branch time)', 'المغادرة (توقيت الفرع)')} name="departure" type="datetime-local" />}
          {kind === 'DELAY_MESSAGE' && <TextArea id={messageId} title={l('Message text', 'نص الرسالة')} value={message} rows={4} maxLength={1000}
            placeholder={l('Leave blank to generate a draft from the order and ETA.', 'اتركه فارغًا لإنشاء مسودة من الطلب ووقت الوصول المتوقع.')}
            onChange={event => setMessage(event.target.value)} />}
        </div>}
        {coordinateFields.map(stop => <fieldset className="tr-grid" key={stop.id}>
          <legend><bdi>{stop.location}</bdi></legend>
          <TextField name={`latitude-${stop.id}`} title={l('Latitude', 'خط العرض')} type="number" min={-90} max={90} step="any" defaultValue={stop.latitude} required />
          <TextField name={`longitude-${stop.id}`} title={l('Longitude', 'خط الطول')} type="number" min={-180} max={180} step="any" defaultValue={stop.longitude} required />
        </fieldset>)}
        <div className="ask-tmsone__actions"><button className="primary" type="submit">
          {busy && !review ? l('Preparing preview…', 'جارٍ إعداد المعاينة…') : l('Generate preview', 'إنشاء معاينة')}
        </button></div>
      </fieldset>
    </form>
    {issue && <p className="tr-error" role="alert">{issue}</p>}
    {details && review && <section className="ask-action__preview">
      <h3 tabIndex={-1} ref={results}>{l('Review the proposed action', 'راجع الإجراء المقترح')}</h3>
      <ActionDetails kind={kind} details={details} locale={locale} />
      {kind === 'LOAD_CONSOLIDATION' && vehicleOptions.length > 0 && blockers.length === 0 && <div className="ask-action__vehicle">
        <SelectField searchable={locale} title={l('Suitable vehicle', 'المركبة المناسبة')} value={vehicleId} disabled={busy} onChange={event => setVehicle(event.target.value)}>
          {vehicleOptions.map(vehicle => <option value={vehicle.id} key={vehicle.id}>
            {vehicle.code} · {vehicle.name} · {formattedNumber(vehicle.loadPercent, locale)}%
          </option>)}
        </SelectField>
        {vehicleId && vehicleId !== reviewedVehicle && <button className="small-button" type="button" disabled={busy}
          onClick={() => void createPreview({ ...review.input, vehicleId })}>{l('Preview selected vehicle', 'معاينة المركبة المحددة')}</button>}
      </div>}
      <div className="ask-tmsone__actions">
        {kind === 'ROUTE_PREVIEW' && detailList<Waypoint>(details, 'waypoints').some(point => point.source === 'ESTIMATE' && !coordinateFields.some(field => field.id === point.id)) &&
          <button className="small-button" type="button" disabled={busy} onClick={() => {
            setCoordinateFields(fields => [...fields, ...detailList<Waypoint>(details, 'waypoints')
              .filter(point => point.source === 'ESTIMATE' && !fields.some(field => field.id === point.id))])
            setReview(undefined)
          }}>{l('Edit estimated coordinates', 'تعديل الإحداثيات المقدرة')}</button>}
        {kind === 'DELAY_MESSAGE' && <button className="small-button" type="button" disabled={busy} onClick={() => {
          setMessage(detailText(details, 'message') ?? ''); setReview(undefined); document.getElementById(messageId)?.focus()
        }}>{l('Edit draft message', 'تعديل مسودة الرسالة')}</button>}
        <button className="primary" type="button" onClick={() => void submit()} disabled={busy || blockers.length > 0 ||
          (kind === 'LOAD_CONSOLIDATION' && (!vehicleId || vehicleId !== reviewedVehicle))}>
          {busy ? l('Submitting…', 'جارٍ الإرسال…') : l('Submit for approval', 'إرسال للاعتماد')}
        </button>
      </div>
    </section>}
  </div>
}
