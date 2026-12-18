import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { api } from './api'
import { WorkspaceRegister } from './commercial-register'
import { EntryDrawer } from './entry-drawer'
import { digitalPermission, digitalUrl, digitalWrite } from './digital-shared'
import type { DigitalWorkspaceProps } from './digital-shared'
import { RecordHistoryButton } from './record-history'
import { ComposeForm, ReplyForm, RequestActionForm, RequestForm, ShipmentProofForm } from './digital-customer-forms'
import { activityLabel, actions, portalTime, requestStatuses } from './digital-customer-model'
import type { CustomerWorkspace, MessageLink, PortalRequest, PortalShipment, PortalThread, RequestDetail, ShipmentDetail, ThreadDetail, WorkflowAction } from './digital-customer-model'
import { choiceLabel, equipmentOptions, errorText, formattedNumber, label, money, priorities, serviceOptions, units } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, SelectField, Status, TextField } from './transport-ui'
import './digital-customer.css'

type Tab = 'requests' | 'shipments' | 'messages'
type Editor =
  | { kind: 'new-request' }
  | { kind: 'edit-request'; request: PortalRequest }
  | { kind: 'request-action'; request: PortalRequest; action: WorkflowAction }
  | { kind: 'compose'; link?: MessageLink }
  | { kind: 'reply'; threadId: string }
  | { kind: 'proof'; shipment: ShipmentDetail }
type Detail =
  | { tab: 'requests'; value: RequestDetail }
  | { tab: 'shipments'; value: ShipmentDetail }
  | { tab: 'messages'; value: ThreadDetail }

const tabs: Record<Tab, [string, string]> = {
  requests: ['Transport requests', 'طلبات النقل'],
  shipments: ['Shipments & proof', 'الشحنات وإثبات التسليم'],
  messages: ['Conversations', 'المحادثات'],
}
const inMotion = new Set(['DISPATCHED', 'IN_TRANSIT', 'DELAYED'])

export function DigitalCustomerWorkspace({ tenantId, branchId, locale, permissions, actor, onPartnerAccess }: DigitalWorkspaceProps & {
  onPartnerAccess?: () => void
}) {
  const path = digitalUrl({ tenantId, branchId }) + '/customer'
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [data, setData] = useState<CustomerWorkspace>()
  const [tab, setTab] = useState<Tab>('requests')
  const [customer, setCustomer] = useState('')
  const [search, setSearch] = useState('')
  const [attention, setAttention] = useState(false)
  const [editor, setEditor] = useState<Editor>()
  const [detail, setDetail] = useState<Detail>()
  const [busy, setBusy] = useState(false)
  const [issue, setIssue] = useState('')
  const [loadIssue, setLoadIssue] = useState('')
  const [notice, setNotice] = useState('')
  const [revision, refresh] = useState(0)
  const selection = useRef(0)

  useEffect(() => {
    let active = true
    api<CustomerWorkspace>(path).then(value => {
      if (active) {
        setData(value)
        setLoadIssue('')
      }
    }).catch(reason => { if (active) setLoadIssue(errorText(reason, locale)) })
    return () => { active = false }
  }, [path, revision, locale])

  const operations = actor.kind === 'INTERNAL'
  const canHistory = operations && permissions.includes('audit.history')
  const canCreate = actor.kind === 'CUSTOMER' || (operations && digitalPermission(permissions, 'create'))
  const canUpdate = actor.kind === 'CUSTOMER' || (operations && digitalPermission(permissions, 'update'))
  const canApprove = operations && digitalPermission(permissions, 'approve')
  const reviewStatuses = operations ? ['SUBMITTED', 'UNDER_REVIEW', 'APPROVED'] : ['RETURNED']
  const lTab = (value: Tab) => l(...tabs[value])

  function openTab(value: Tab, flagged = false) {
    selection.current += 1
    setTab(value)
    setAttention(flagged)
    setDetail(undefined)
    setEditor(undefined)
    setSearch('')
    setIssue('')
    setNotice('')
    setBusy(false)
  }

  async function openRecord(view: Tab, id: string) {
    const sequence = ++selection.current
    setTab(view)
    setDetail(undefined)
    setEditor(undefined)
    setBusy(true)
    setIssue('')
    setNotice('')
    try {
      let loaded: Detail
      if (view === 'requests') loaded = { tab: view, value: await api<RequestDetail>(path + '/requests/' + id) }
      else if (view === 'shipments') loaded = { tab: view, value: await api<ShipmentDetail>(path + '/shipments/' + id) }
      else loaded = { tab: view, value: await api<ThreadDetail>(path + '/messages/' + id) }
      if (selection.current === sequence) setDetail(loaded)
    } catch (reason) {
      if (selection.current === sequence) setIssue(errorText(reason, locale))
    } finally {
      if (selection.current === sequence) setBusy(false)
    }
  }

  function saved(next: Detail) {
    setTab(next.tab)
    setEditor(undefined)
    setDetail(next)
    setNotice(l('Changes saved.', 'تم حفظ التغييرات.'))
    refresh(value => value + 1)
  }

  async function conversationAction(thread: PortalThread) {
    setIssue('')
    setBusy(true)
    try {
      const value = await digitalWrite<ThreadDetail>(path + '/messages/' + thread.id + '/actions', 'POST', {
        action: thread.status === 'OPEN' ? 'CLOSE' : 'REOPEN',
      })
      saved({ tab: 'messages', value })
    } catch (reason) {
      setIssue(errorText(reason, locale))
    } finally {
      setBusy(false)
    }
  }

  if (!data) return <Block title={l('Customer portal', 'بوابة العملاء')}>
    <Empty locale={locale}>{loadIssue || l('Loading branch customer records…', 'جارٍ تحميل سجلات عملاء الفرع…')}</Empty>
    {loadIssue && <button type="button" className="secondary" onClick={() => refresh(value => value + 1)}>{l('Try again', 'أعد المحاولة')}</button>}
  </Block>

  const customerMatches = (row: { customerId: string }) => !customer || row.customerId === customer
  const looksLike = (...values: (string | undefined)[]) => values.join(' ').toLocaleLowerCase().includes(search.trim().toLocaleLowerCase())
  const requests = data.requests.filter(row => customerMatches(row) && (!attention || reviewStatuses.includes(row.status))
    && looksLike(row.reference, row.customerName, row.customerReference, row.pickupLocation, row.deliveryLocation, row.cargoDescription))
  const shipments = data.shipments.filter(row => customerMatches(row) && (!attention || inMotion.has(row.status))
    && looksLike(row.reference, row.customerName, row.customerReference, row.pickupLocation, row.deliveryLocation, row.tripReference))
  const threads = data.threads.filter(row => customerMatches(row) && (!attention || row.status === 'OPEN' && row.lastSide === (operations ? 'CUSTOMER' : 'OPERATIONS'))
    && looksLike(row.reference, row.subject, row.customerName, row.orderReference, row.requestReference))
  const selectedRequest = detail?.tab === 'requests' ? detail.value : undefined
  const selectedShipment = detail?.tab === 'shipments' ? detail.value : undefined
  const selectedThread = detail?.tab === 'messages' ? detail.value : undefined
  const closeEditor = () => setEditor(undefined)
  const formProps = { path, locale, data, onCancel: closeEditor }
  const time = (value?: string) => portalTime(value, locale, data.timezone)
  const newMessage = (link?: MessageLink) => setEditor({ kind: 'compose', link })
  const requestSaved = (value: RequestDetail) => saved({ tab: 'requests', value })
  const threadSaved = (value: ThreadDetail) => saved({ tab: 'messages', value })
  const requestForAction = selectedRequest?.request
  const workflow = requestForAction ? workflowActions(requestForAction, { operations, canUpdate, canApprove }) : []
  const cards: { key: Tab; label: string; value: number; all?: boolean }[] = [
    { key: 'requests', label: l('Transport requests', 'طلبات النقل'), value: data.requests.length, all: true },
    { key: 'requests', label: operations ? l('Requests awaiting action', 'طلبات تتطلب إجراءً') : l('Requests requiring changes', 'طلبات تحتاج إلى تعديلات'), value: data.counts.review },
    { key: 'shipments', label: l('Shipments in motion', 'الشحنات الجارية'), value: data.counts.activeShipments },
    { key: 'messages', label: l('Conversations to follow up', 'محادثات للمتابعة'), value: data.counts.messages },
  ]

  return <div className="tr-workspace customer-portal">
    <div className="tr-metrics">
      {cards.map(card => <button type="button" key={card.label} className="panel tr-metric customer-metric"
        onClick={() => openTab(card.key, !card.all)}><small>{card.label}</small><strong>{formattedNumber(card.value, locale)}</strong></button>)}
    </div>
    <div className="tr-actions customer-tabs" role="group" aria-label={l('Portal views', 'طرق عرض البوابة')}>
      {(Object.keys(tabs) as Tab[]).map(value => <button type="button" className={tab === value ? 'primary' : 'secondary'} key={value}
        aria-pressed={tab === value} onClick={() => openTab(value)}>{lTab(value)}</button>)}
    </div>
    {loadIssue && <p className="tr-error" role="alert">{loadIssue}</p>}
    {issue && <p className="tr-error" role="alert">{issue}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
    {busy && <p className="tr-note" role="status">{l('Updating workspace…', 'جارٍ تحديث مساحة العمل…')}</p>}

    {selectedRequest && <RequestPanel data={data} locale={locale} detail={selectedRequest} onClose={() => setDetail(undefined)}
      openOrder={id => { void openRecord('shipments', id) }}
      actions={<>
        <RecordHistoryButton base={path} kind="PORTAL_REQUEST" id={selectedRequest.request.id} locale={locale} timeZone={data.timezone}
          enabled={canHistory && permissions.includes('digital.view')} title={selectedRequest.request.reference} />
        {canUpdate && ['DRAFT','RETURNED'].includes(selectedRequest.request.status) && <button type="button" className="secondary"
          onClick={() => setEditor({ kind: 'edit-request', request: selectedRequest.request })}>{l('Edit draft', 'تعديل المسودة')}</button>}
        {workflow.map(action => <button type="button" key={action} className={['SUBMIT','CONVERT','APPROVE'].includes(action) ? 'primary' : 'secondary'}
          onClick={() => setEditor({ kind: 'request-action', request: selectedRequest.request, action })}>{l(...actions[action])}</button>)}
        {canCreate && <button type="button" className="secondary" onClick={() => newMessage({
          customerId: selectedRequest.request.customerId, requestId: selectedRequest.request.id, subject: selectedRequest.request.reference,
        })}>{l('Open conversation', 'فتح محادثة')}</button>}
      </>} />}

    {selectedShipment && <ShipmentPanel data={data} locale={locale} detail={selectedShipment} path={path}
      canHistory={canHistory && permissions.includes('transport.view')}
      onProof={operations && canUpdate && !selectedShipment.shipment.hasPod && inMotion.has(selectedShipment.shipment.status)
        && selectedShipment.milestones.some(row => row.milestone === 'STOP_DELIVERY')
        ? () => setEditor({ kind: 'proof', shipment: selectedShipment }) : undefined}
      onClose={() => setDetail(undefined)} onMessage={canCreate ? shipment => newMessage({
        customerId: shipment.customerId, orderId: shipment.id, subject: shipment.reference,
      }) : undefined} />}

    {selectedThread && <EntryDrawer title={selectedThread.thread.subject}
      description={selectedThread.thread.customerName + ' · ' + selectedThread.thread.reference}
      busy={busy} onClose={() => setDetail(undefined)} wide><Block title={l('Conversation','المحادثة')}
      actions={<>
        <RecordHistoryButton base={path} kind="PORTAL_THREAD" id={selectedThread.thread.id} locale={locale}
          enabled={operations && permissions.includes('audit.history')} timeZone={data.timezone} title={selectedThread.thread.reference} />
        {selectedThread.thread.requestId && <button className="secondary" type="button" onClick={() => {
          if (selectedThread.thread.requestId) void openRecord('requests', selectedThread.thread.requestId)
        }}>{l('Linked request', 'الطلب المرتبط')}</button>}
        {selectedThread.thread.orderId && selectedThread.thread.orderReference && <button className="secondary" type="button" onClick={() => {
          if (selectedThread.thread.orderId) void openRecord('shipments', selectedThread.thread.orderId)
        }}>{l('Linked shipment', 'الشحنة المرتبطة')}</button>}
        {canUpdate && selectedThread.thread.status === 'OPEN' && <button className="primary" type="button"
          onClick={() => setEditor({ kind: 'reply', threadId: selectedThread.thread.id })}>{l('Reply', 'رد')}</button>}
        {operations && canUpdate && <button className="secondary" type="button" disabled={busy} onClick={() => { void conversationAction(selectedThread.thread) }}>
          {selectedThread.thread.status === 'OPEN' ? l('Close conversation', 'إغلاق المحادثة') : l('Reopen', 'إعادة الفتح')}</button>}
      </>}>
      {issue && <p className="tr-error" role="alert">{issue}</p>}
      {notice && <p className="tr-success" role="status">{notice}</p>}
      <ol className="customer-activity">{selectedThread.messages.map(message => <li key={message.id}>
        <b>{activityLabel(message.actorSide, locale)}</b><time dateTime={message.sentAt}>{time(message.sentAt)}</time><p>{message.body}</p>
      </li>)}</ol>
    </Block></EntryDrawer>}

    {editor?.kind === 'new-request' && <RequestForm {...formProps} actor={actor} customer={customer} onSaved={requestSaved} />}
    {editor?.kind === 'edit-request' && <RequestForm {...formProps} actor={actor} existing={editor.request} onSaved={requestSaved} />}
    {editor?.kind === 'proof' && <ShipmentProofForm {...formProps} detail={editor.shipment} onSaved={value => saved({ tab: 'shipments', value })} />}
    {editor?.kind === 'request-action' && <RequestActionForm key={editor.action} {...formProps} request={editor.request} action={editor.action} onSaved={requestSaved} />}
    {editor?.kind === 'compose' && <ComposeForm {...formProps} actor={actor} initial={editor.link ?? { customerId: customer }} onSaved={threadSaved} />}
    {editor?.kind === 'reply' && <ReplyForm path={path} locale={locale} id={editor.threadId} onCancel={closeEditor} onSaved={threadSaved} />}

    <WorkspaceRegister title={lTab(tab)} actions={<>
      {operations && onPartnerAccess && <button type="button" className="secondary" onClick={onPartnerAccess}>
        {l('Manage partner access','إدارة وصول الشركاء')}
      </button>}
      <button type="button" className="secondary" onClick={() => refresh(value => value + 1)}>{l('Refresh', 'تحديث')}</button>
      {canCreate && tab === 'requests' && <button type="button" className="primary" disabled={!data.customers.length}
        onClick={() => setEditor({ kind: 'new-request' })}>{l('New request', 'طلب جديد')}</button>}
      {canCreate && tab === 'messages' && <button type="button" className="primary" disabled={!data.customers.length}
        onClick={() => newMessage()}>{l('New conversation', 'محادثة جديدة')}</button>}
    </>}>
      <div className="tr-filters customer-filters">
        <TextField title={l('Search', 'بحث')} type="search" value={search} onChange={event => setSearch(event.target.value)} />
        {operations && <SelectField searchable={locale} title={l('Customer', 'العميل')} value={customer} onChange={event => {
          setCustomer(event.target.value)
          setDetail(undefined)
          setEditor(undefined)
        }}>
          <option value="">{l('All customers', 'كل العملاء')}</option>
          {data.customers.map(row => <option key={row.id} value={row.id}>{row.code} · {row.name}</option>)}
        </SelectField>}
        {attention && <button type="button" className="secondary" onClick={() => setAttention(false)}>{l('Show full register', 'عرض السجل الكامل')}</button>}
      </div>
      {tab === 'requests' && <RequestTable rows={requests} data={data} locale={locale} open={id => { void openRecord('requests', id) }} />}
      {tab === 'shipments' && <ShipmentTable rows={shipments} data={data} locale={locale} open={id => { void openRecord('shipments', id) }} />}
      {tab === 'messages' && <ThreadTable rows={threads} data={data} locale={locale} open={id => { void openRecord('messages', id) }} />}
    </WorkspaceRegister>
  </div>
}

function workflowActions(request: PortalRequest, options: { operations: boolean; canUpdate: boolean; canApprove: boolean }) {
  const { operations, canUpdate, canApprove } = options
  const result: WorkflowAction[] = []
  if (canUpdate && ['DRAFT', 'RETURNED'].includes(request.status)) result.push('SUBMIT', 'WITHDRAW')
  if (canUpdate && request.status === 'SUBMITTED') result.push('WITHDRAW')
  if (operations && canUpdate && request.status === 'SUBMITTED') result.push('REVIEW')
  if (operations && canUpdate && ['SUBMITTED', 'UNDER_REVIEW'].includes(request.status)) result.push('RETURN')
  if (canApprove && ['SUBMITTED', 'UNDER_REVIEW'].includes(request.status)) result.push('APPROVE', 'REJECT')
  if (canApprove && request.status === 'APPROVED') result.push('CONVERT')
  return result
}

function RequestTable({ rows, data, locale, open }: { rows: PortalRequest[]; data: CustomerWorkspace; locale: Locale; open: (id: string) => void }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (!rows.length) return <Empty locale={locale} />
  return <div className="table-scroll"><GridTable gridId="customer-requests"><thead><tr>
    <th>{l('Request', 'الطلب')}</th><th>{l('Customer / PO', 'العميل / أمر الشراء')}</th><th>{l('Route / appointment', 'المسار / الموعد')}</th>
    <th>{l('Cargo / equipment', 'البضاعة / المعدات')}</th><th>{l('Status', 'الحالة')}</th>
  </tr></thead><tbody>{rows.map(row => <tr key={row.id}>
    <td><button type="button" className="text-button" onClick={() => open(row.id)}>{row.reference}</button></td>
    <td>{row.customerName}<small>{row.customerReference}</small></td>
    <td>{row.pickupLocation} → {row.deliveryLocation}<small>{portalTime(row.pickupAt, locale, data.timezone)}</small></td>
    <td>{row.cargoDescription}<small>{choiceLabel(equipmentOptions, row.equipment, locale)}</small></td>
    <td><span className="tr-status" data-status={row.status}>{choiceLabel(requestStatuses, row.status, locale)}</span></td>
  </tr>)}</tbody></GridTable></div>
}

function ShipmentTable({ rows, data, locale, open }: { rows: PortalShipment[]; data: CustomerWorkspace; locale: Locale; open: (id: string) => void }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (!rows.length) return <Empty locale={locale} />
  return <div className="table-scroll"><GridTable gridId="customer-shipments"><thead><tr>
    <th>{l('Shipment / trip', 'الشحنة / الرحلة')}</th><th>{l('Customer / PO', 'العميل / أمر الشراء')}</th><th>{l('Route', 'المسار')}</th>
    <th>{l('Status', 'الحالة')}</th><th>{l('Expected or actual delivery', 'التسليم المتوقع أو الفعلي')}</th>
  </tr></thead><tbody>{rows.map(row => <tr key={row.id}>
    <td><button type="button" className="text-button" onClick={() => open(row.id)}>{row.reference}</button><small>{row.tripReference}</small></td>
    <td>{row.customerName}<small>{row.customerReference}</small></td><td>{row.pickupLocation} → {row.deliveryLocation}</td>
    <td><Status value={row.status} locale={locale} />{row.hasPod && <small>{l('Proof recorded', 'سُجل الإثبات')}</small>}</td>
    <td>{portalTime(row.deliveredAt ?? row.latestEta, locale, data.timezone)}</td>
  </tr>)}</tbody></GridTable></div>
}

function ThreadTable({ rows, data, locale, open }: { rows: PortalThread[]; data: CustomerWorkspace; locale: Locale; open: (id: string) => void }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (!rows.length) return <Empty locale={locale} />
  return <div className="table-scroll"><GridTable gridId="customer-conversations"><thead><tr>
    <th>{l('Conversation', 'المحادثة')}</th><th>{l('Customer', 'العميل')}</th><th>{l('Related record', 'السجل المرتبط')}</th>
    <th>{l('Last update', 'آخر تحديث')}</th><th>{l('Status', 'الحالة')}</th>
  </tr></thead><tbody>{rows.map(row => <tr key={row.id}>
    <td><button type="button" className="text-button" onClick={() => open(row.id)}>{row.subject}</button><small>{row.reference}</small></td>
    <td>{row.customerName}</td><td>{row.requestReference ?? row.orderReference ?? '—'}</td>
    <td>{portalTime(row.updatedAt, locale, data.timezone)}</td><td>{activityLabel(row.status, locale)}</td>
  </tr>)}</tbody></GridTable></div>
}

function RequestPanel({ data, locale, detail, actions: buttons, onClose, openOrder }: {
  data: CustomerWorkspace; locale: Locale; detail: RequestDetail; actions: ReactNode; onClose: () => void; openOrder: (id: string) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const { request, events } = detail
  const time = (value?: string) => portalTime(value, locale, data.timezone)
  return <EntryDrawer wide title={request.reference + ' · ' + request.customerName}
    description={choiceLabel(requestStatuses, request.status, locale)} onClose={onClose}>
    <Block title={l('Transport request','طلب النقل')} actions={buttons}>
    <Facts entries={[
      { label: l('Customer reference', 'مرجع العميل'), value: request.customerReference },
      { label: l('Pickup', 'الاستلام'), value: request.pickupLocation + ' · ' + time(request.pickupAt) },
      { label: l('Delivery', 'التسليم'), value: request.deliveryLocation + ' · ' + time(request.deliveryAt) },
      { label: l('Cargo', 'البضاعة'), value: request.cargoDescription },
      { label: l('Quantity', 'الكمية'), value: formattedNumber(request.quantity, locale) + ' ' + choiceLabel(units, request.unit, locale) },
      { label: l('Weight', 'الوزن'), value: formattedNumber(request.weightTonnes, locale) + ' ' + l('t','طن') },
      { label: l('Equipment', 'المعدات'), value: choiceLabel(equipmentOptions, request.equipment, locale) },
      { label: l('Service', 'الخدمة'), value: choiceLabel(serviceOptions, request.serviceType, locale) },
      { label: l('Priority', 'الأولوية'), value: choiceLabel(priorities, request.priority, locale) },
      { label: l('Pickup contact', 'جهة اتصال الاستلام'), value: request.pickupContact },
      { label: l('Delivery contact', 'جهة اتصال التسليم'), value: request.deliveryContact },
      { label: l('Target rate', 'السعر المستهدف'), value: money(request.targetRate, locale, data.currency) },
      { label: l('Approved rate', 'السعر المعتمد'), value: money(request.approvedRate, locale, data.currency) },
      { label: l('Withdrawal reason', 'سبب السحب'), value: request.withdrawalReason &&
        `${request.withdrawalReason.code} · ${locale === 'ar' ? request.withdrawalReason.nameAr || request.withdrawalReason.name : request.withdrawalReason.name}` },
      { label: l('Booked order', 'الطلب المحجوز'), value: request.orderId ? <button type="button" className="text-button" onClick={() => {
        if (request.orderId) openOrder(request.orderId)
      }}>{request.orderReference}</button> : '—' },
    ]} />
    {request.instructions && <p className="tr-note customer-copy">{request.instructions}</p>}
    <ol className="customer-activity">{events.map((event, index) => <li key={event.occurredAt + index}>
      <b>{activityLabel(event.action, locale)} · {activityLabel(event.actorSide, locale)}</b>
      <time dateTime={event.occurredAt}>{time(event.occurredAt)}</time>{event.note && <p>{event.note}</p>}
    </li>)}</ol>
    </Block>
  </EntryDrawer>
}

function ShipmentPanel({ data, locale, detail, path, onClose, onMessage, onProof, canHistory }: {
  data: CustomerWorkspace; locale: Locale; detail: ShipmentDetail; path: string; onClose: () => void
  onMessage?: (shipment: PortalShipment) => void; onProof?: () => void; canHistory: boolean
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const { shipment, milestones, pod } = detail
  const time = (value?: string) => portalTime(value, locale, data.timezone)
  return <EntryDrawer wide title={shipment.reference + (shipment.tripReference ? ' · ' + shipment.tripReference : '')}
    description={shipment.customerName + ' · ' + shipment.pickupLocation + ' → ' + shipment.deliveryLocation} onClose={onClose}>
    <Block title={l('Shipment details','تفاصيل الشحنة')}
    actions={<>
      <RecordHistoryButton base={path} kind="ORDER" id={shipment.id} locale={locale}
        timeZone={data.timezone} enabled={canHistory} title={shipment.reference} />
      {onMessage && <button type="button" className="secondary" onClick={() => onMessage(shipment)}>{l('Discuss shipment', 'مناقشة الشحنة')}</button>}
      {onProof && <button type="button" className="primary" onClick={onProof}>{l('Capture proof of delivery', 'تسجيل إثبات التسليم')}</button>}
      {pod.fileName && <a className="secondary" href={path + '/shipments/' + shipment.id + '/pod'}>{l('Download proof of delivery', 'تنزيل إثبات التسليم')}</a>}
    </>}>
    <Facts entries={[
      { label: l('Status', 'الحالة'), value: <Status value={shipment.status} locale={locale} /> },
      { label: l('Cargo', 'البضاعة'), value: shipment.cargoDescription },
      { label: l('Pickup appointment', 'موعد الاستلام'), value: time(shipment.pickupAt) },
      { label: l('Expected delivery', 'موعد التسليم المتوقع'), value: time(shipment.latestEta) },
      { label: l('Delivery recorded', 'تم تسجيل التسليم'), value: time(pod.deliveredAt) },
      { label: l('Receiver', 'المستلم'), value: pod.receiver },
      { label: l('Delivery condition', 'حالة التسليم'), value: pod.condition && activityLabel(pod.condition, locale) },
      { label: l('Proof status', 'حالة الإثبات'), value: pod.signature ? activityLabel(pod.signature, locale) : l('Pending', 'معلق') },
      { label: l('Delivered quantity', 'الكمية المسلمة'), value: formattedNumber(pod.deliveredQuantity, locale) },
      { label: l('Proof reference', 'مرجع الإثبات'), value: pod.reference },
    ]} />
    <ol className="customer-activity">{milestones.map((milestone, index) => <li key={milestone.milestoneAt + index}>
      <b>{activityLabel(milestone.milestone, locale)}</b><time dateTime={milestone.milestoneAt}>{time(milestone.milestoneAt)}</time>
      {milestone.location && <p>{milestone.location}</p>}
    </li>)}</ol>
    </Block>
  </EntryDrawer>
}
