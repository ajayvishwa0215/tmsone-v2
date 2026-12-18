import { useEffect, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { api } from './api'
import { CancellationFields, readCancellationReasons, useCancellationReasons } from './cancellation-drawer'
import { EntryDrawer } from './entry-drawer'
import { digitalWrite } from './digital-shared'
import type { DigitalActor } from './digital-shared'
import { masterNumber, masterText } from './master-data-catalog'
import type { MasterRecord, MasterRefs } from './master-data-catalog'
import { MasterPicker } from './master-data-picker'
import { actions, activityLabel } from './digital-customer-model'
import type { CustomerWorkspace, MessageLink, PortalRequest, RequestDetail, ShipmentDetail, ThreadDetail, WorkflowAction } from './digital-customer-model'
import { equipmentOptions, errorText, label, numberOf, optionalNumber, optionalText, priorities, serviceOptions, textOf, units } from './transport-model'
import type { Locale } from './transport-model'
import { SelectField, TextArea, TextField, choices } from './transport-ui'

type FormProps = { path: string; locale: Locale; data: CustomerWorkspace; onCancel: () => void }

function WriteForm({ locale, title, page, submitText, children, onCancel, write, submitDisabled = false }: {
  locale: Locale; title: string; submitText: string; children: ReactNode; onCancel: () => void
  page?: { size: 'request' | 'proof'; description: string }
  submitDisabled?: boolean
  write: (form: FormData) => Promise<void>
}) {
  const [busy, setBusy] = useState(false)
  const [failure, setFailure] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || submitDisabled) return
    const form = new FormData(event.currentTarget)
    setBusy(true)
    setFailure('')
    try {
      await write(form)
    } catch (reason) {
      setFailure(errorText(reason, locale))
    } finally {
      setBusy(false)
    }
  }

  const form = <form onSubmit={submit} aria-busy={busy || undefined}>
    <fieldset className="tr-grid" disabled={busy}>
      {failure && <p className="tr-error tr-wide" role="alert">{failure}</p>}
      {children}
    </fieldset>
    <div className="entry-actions">
      <button type="button" className="secondary" disabled={busy} onClick={onCancel}>{label(locale, 'Cancel', 'إلغاء')}</button>
      <button type="submit" className="primary" disabled={busy || submitDisabled}>{submitText}</button>
    </div>
  </form>
  return <EntryDrawer title={title} description={page?.description} wide={Boolean(page)} onClose={onCancel} busy={busy}>
    {form}
  </EntryDrawer>
}

export function RequestForm({ path, data, locale, actor, existing, customer, onCancel, onSaved }: FormProps & {
  actor: DigitalActor; existing?: PortalRequest; customer?: string; onSaved: (result: RequestDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [selectedCustomer, setSelectedCustomer] = useState(existing?.customerId || actor.subjectId || customer || '')
  const [masterData, setMasterData] = useState<MasterRefs>(existing?.masterData ?? {})
  const [choicesResult, setChoicesResult] = useState<{ customer: string; records: MasterRecord[]; failed?: boolean }>()
  const [attempt, setAttempt] = useState(0)
  const [pickup, setPickup] = useState(existing?.pickupLocation ?? '')
  const [delivery, setDelivery] = useState(existing?.deliveryLocation ?? '')
  const [pickupContact, setPickupContact] = useState(existing?.pickupContact ?? '')
  const [deliveryContact, setDeliveryContact] = useState(existing?.deliveryContact ?? '')
  const [cargo, setCargo] = useState(existing?.cargoDescription ?? '')
  const [unit, setUnit] = useState(existing?.unit ?? 'PALLET')
  const [service, setService] = useState(existing?.serviceType ?? 'STANDARD')
  const [quantity, setQuantity] = useState(String(existing?.quantity ?? 1))
  const [weight, setWeight] = useState(String(existing?.weightTonnes ?? 0))
  const [deriveWeight, setDeriveWeight] = useState(false)

  useEffect(() => {
    if (!selectedCustomer) return
    const controller = new AbortController()
    api<MasterRecord[]>(path + '/request-masters?' + new URLSearchParams({ customerId: selectedCustomer }), { signal: controller.signal })
      .then(records => { if (!controller.signal.aborted) setChoicesResult({ customer: selectedCustomer, records }) })
      .catch(() => { if (!controller.signal.aborted) setChoicesResult({ customer: selectedCustomer, records: [], failed: true }) })
    return () => controller.abort()
  }, [path, selectedCustomer, attempt])

  const currentChoices = choicesResult?.customer === selectedCustomer ? choicesResult : undefined
  const masters = currentChoices?.records ?? []
  const sites = masters.filter(item => item.kind === 'LOCATION')
  const lanes = masters.filter(item => item.kind === 'LANE')
  const consignees = masters.filter(item => item.kind === 'CONSIGNEE' && masterText(item, 'locationId') === masterData.deliveryLocationId)
  const milestones = masters.filter(item => item.kind === 'MILESTONE_TEMPLATE' &&
    (!masterText(item, 'serviceType') || masterText(item, 'serviceType') === service))
  const commodities = masters.filter(item => item.kind === 'COMMODITY')
  const packages = masters.filter(item => item.kind === 'HANDLING_UNIT')
  const location = (id?: string | null) => sites.find(item => item.id === id)
  const unitWeight = masterNumber(commodities.find(item => item.id === masterData.commodityId), 'unitWeightKg')

  function chooseLocation(field: 'pickupLocationId' | 'deliveryLocationId', id: string) {
    const site = location(id)
    if (site && field === 'pickupLocationId') {
      setPickup(site.name)
      setPickupContact(masterText(site, 'contactName'))
    } else if (site) {
      setDelivery(site.name)
      setDeliveryContact(masterText(site, 'contactName'))
    }
    setMasterData(previous => ({ ...previous, [field]: id || null, laneId: null,
      ...(field === 'deliveryLocationId' ? { consigneeId: null } : {}) }))
  }

  function chooseLane(id: string) {
    const lane = lanes.find(item => item.id === id)
    if (!lane) {
      setMasterData(previous => ({ ...previous, laneId: null }))
      return
    }
    const from = location(masterText(lane, 'originId'))
    const to = location(masterText(lane, 'destinationId'))
    if (!from || !to) return
    setPickup(from.name)
    setDelivery(to.name)
    setPickupContact(masterText(from, 'contactName'))
    const keepsConsignee = masterData.deliveryLocationId === to.id && Boolean(masterData.consigneeId)
    if (!keepsConsignee) setDeliveryContact(masterText(to, 'contactName'))
    setMasterData(previous => ({ ...previous, laneId: id, pickupLocationId: from.id, deliveryLocationId: to.id,
      consigneeId: keepsConsignee ? previous.consigneeId : null }))
  }

  function chooseCommodity(id: string) {
    setMasterData(previous => ({ ...previous, commodityId: id || null }))
    const selected = commodities.find(item => item.id === id)
    const kilograms = masterNumber(selected, 'unitWeightKg')
    setDeriveWeight(kilograms != null)
    if (!selected) return
    setCargo(selected.name)
    const defaultUnit = masterText(selected, 'unit')
    if (units.some(item => item.value === defaultUnit)) setUnit(defaultUnit)
    if (kilograms != null) setWeight(String(Number((Number(quantity) * kilograms / 1000).toFixed(3))))
  }

  async function save(form: FormData) {
    const input = {
      customerId: textOf(form, 'customerId'), customerReference: optionalText(form, 'customerReference'),
      pickupLocation: textOf(form, 'pickupLocation'), deliveryLocation: textOf(form, 'deliveryLocation'),
      pickupAt: textOf(form, 'pickupAt'), deliveryAt: optionalText(form, 'deliveryAt'),
      cargoDescription: textOf(form, 'cargoDescription'), quantity: numberOf(form, 'quantity'),
      unit: textOf(form, 'unit'), weightTonnes: numberOf(form, 'weightTonnes'),
      equipment: textOf(form, 'equipment'), serviceType: textOf(form, 'serviceType'),
      targetRate: optionalNumber(form, 'targetRate'), pickupContact: optionalText(form, 'pickupContact'),
      deliveryContact: optionalText(form, 'deliveryContact'), priority: textOf(form, 'priority'),
      instructions: optionalText(form, 'instructions'), version: existing?.version, masterData,
    }
    onSaved(await digitalWrite<RequestDetail>(path + '/requests' + (existing ? '/' + existing.id : ''), existing ? 'PUT' : 'POST', input))
  }

  const lockedCustomer = !!(existing || actor.kind === 'CUSTOMER')
  return <WriteForm title={existing ? l('Edit shipment requirements', 'تعديل متطلبات الشحنة') : l('New transport request', 'طلب نقل جديد')}
    page={{ size: 'request', description: l('Capture shipment requirements for customer rate and planning review.',
      'سجّل متطلبات الشحنة لمراجعة السعر وتخطيط النقل.') }}
    submitText={l('Save draft', 'حفظ المسودة')} locale={locale} onCancel={onCancel} write={save}>
    {lockedCustomer ? <>
      <input type="hidden" name="customerId" value={selectedCustomer} />
      <TextField title={l('Customer', 'العميل')} value={data.customers.find(item => item.id === selectedCustomer)?.name ?? existing?.customerName ?? ''} readOnly />
    </> : <SelectField searchable={locale} title={l('Customer', 'العميل')} name="customerId" required value={selectedCustomer} onChange={event => {
      setSelectedCustomer(event.target.value)
      if (masterData.consigneeId) setDeliveryContact(masterText(location(masterData.deliveryLocationId), 'contactName'))
      setMasterData(previous => ({ ...previous, consigneeId: null }))
    }}>
      <option value="">{l('Select customer', 'اختر العميل')}</option>
      {data.customers.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
    </SelectField>}
    <TextField title={l('Customer PO / reference', 'أمر شراء العميل / المرجع')} name="customerReference" defaultValue={existing?.customerReference} maxLength={120} />
    {selectedCustomer && !currentChoices && <p className="tr-note tr-wide" role="status">{l('Loading saved choices…', 'جارٍ تحميل الاختيارات المحفوظة…')}</p>}
    {currentChoices?.failed && <div className="tr-wide">
      <p className="tr-error" role="alert">{l('Saved choices could not be loaded.', 'تعذّر تحميل الاختيارات المحفوظة.')}</p>
      <button type="button" className="secondary" onClick={() => { setChoicesResult(undefined); setAttempt(value => value + 1) }}>
        {l('Try again', 'أعد المحاولة')}
      </button>
    </div>}
    {(lanes.length > 0 || masterData.laneId) && <MasterPicker locale={locale} title={l('Saved lane', 'المسار المحفوظ')} items={lanes}
      value={masterData.laneId ?? ''} empty={l('Choose sites individually', 'اختر المواقع كل على حدة')} onChange={chooseLane} wide />}
    {(sites.length > 0 || masterData.pickupLocationId || masterData.deliveryLocationId) && <>
      <MasterPicker locale={locale} title={l('Saved pickup site', 'موقع الاستلام المحفوظ')} items={sites}
        value={masterData.pickupLocationId ?? ''} empty={l('Enter a one-off location', 'أدخل موقعاً لمرة واحدة')}
        onChange={id => chooseLocation('pickupLocationId', id)} />
      <MasterPicker locale={locale} title={l('Saved delivery site', 'موقع التسليم المحفوظ')} items={sites}
        value={masterData.deliveryLocationId ?? ''} empty={l('Enter a one-off location', 'أدخل موقعاً لمرة واحدة')}
        onChange={id => chooseLocation('deliveryLocationId', id)} />
    </>}
    <TextField title={l('Pickup location', 'موقع الاستلام')} name="pickupLocation" value={pickup} maxLength={240} required
      readOnly={!!masterData.pickupLocationId} onChange={event => setPickup(event.target.value)} />
    <TextField title={l('Delivery location', 'موقع التسليم')} name="deliveryLocation" value={delivery} maxLength={240} required
      readOnly={!!masterData.deliveryLocationId} onChange={event => setDelivery(event.target.value)} />
    {(consignees.length > 0 || masterData.consigneeId) && <MasterPicker locale={locale} title={l('Consignee', 'المرسل إليه')}
      items={consignees} value={masterData.consigneeId ?? ''} empty={l('Use a request contact', 'استخدم جهة اتصال الطلب')} onChange={id => {
        setMasterData(previous => ({ ...previous, consigneeId: id || null }))
        setDeliveryContact(masterText(consignees.find(item => item.id === id), 'contactName') ||
          masterText(location(masterData.deliveryLocationId), 'contactName'))
      }} />}
    <TextField title={l('Pickup appointment', 'موعد الاستلام')} name="pickupAt" type="datetime-local" defaultValue={existing?.pickupAt.slice(0, 16)} required />
    <TextField title={l('Delivery deadline', 'الموعد النهائي للتسليم')} name="deliveryAt" type="datetime-local" defaultValue={existing?.deliveryAt?.slice(0, 16)} />
    {(commodities.length > 0 || masterData.commodityId) && <MasterPicker locale={locale} title={l('Saved commodity', 'السلعة المحفوظة')}
      items={commodities} value={masterData.commodityId ?? ''} empty={l('Enter cargo description', 'أدخل وصف البضاعة')} onChange={chooseCommodity} />}
    {(packages.length > 0 || masterData.packageId) && <MasterPicker locale={locale} title={l('Handling unit', 'وحدة المناولة')}
      items={packages} value={masterData.packageId ?? ''} empty={l('No standard handling unit', 'لا توجد وحدة مناولة قياسية')}
      onChange={id => setMasterData(previous => ({ ...previous, packageId: id || null }))} />}
    <TextField title={l('Cargo / commodity', 'البضاعة / السلعة')} name="cargoDescription" value={cargo} maxLength={500} required
      readOnly={!!masterData.commodityId} onChange={event => setCargo(event.target.value)} />
    <TextField title={l('Weight (tonnes)', 'الوزن (طن)')} name="weightTonnes" type="number" min="0" step="0.001" value={weight} required
      onChange={event => { setWeight(event.target.value); setDeriveWeight(false) }} />
    <SelectField title={l('Equipment', 'المعدات')} name="equipment" defaultValue={existing?.equipment ?? 'ANY'} required>{choices(equipmentOptions, locale)}</SelectField>
    <SelectField title={l('Service type', 'نوع الخدمة')} name="serviceType" value={service} required onChange={event => {
      setService(event.target.value)
      setMasterData(previous => ({ ...previous, milestoneTemplateId: null }))
    }}>{choices(serviceOptions, locale)}</SelectField>
    {(milestones.length > 0 || masterData.milestoneTemplateId) && <MasterPicker locale={locale} title={l('Milestone template', 'قالب مراحل الرحلة')}
      items={milestones} value={masterData.milestoneTemplateId ?? ''} empty={l('Default milestones', 'المراحل الافتراضية')}
      onChange={id => setMasterData(previous => ({ ...previous, milestoneTemplateId: id || null }))} />}
    <TextField title={l('Quantity', 'الكمية')} name="quantity" type="number" min="0.001" step="0.001" value={quantity} required onChange={event => {
      const value = event.target.value
      setQuantity(value)
      if (deriveWeight && unitWeight != null && value) setWeight(String(Number((Number(value) * unitWeight / 1000).toFixed(3))))
    }} />
    <SelectField title={l('Unit', 'الوحدة')} name="unit" value={unit} required
      onChange={event => { setUnit(event.target.value); setDeriveWeight(false) }}>{choices(units, locale, existing?.unit)}</SelectField>
    <TextField title={l('Target rate', 'السعر المستهدف') + ' · ' + data.currency} name="targetRate" type="number" min="0" step="0.01" defaultValue={existing?.targetRate ?? undefined} />
    <SelectField title={l('Priority', 'الأولوية')} name="priority" defaultValue={existing?.priority ?? 'STANDARD'} required>{choices(priorities, locale)}</SelectField>
    <TextField title={l('Pickup contact', 'جهة اتصال الاستلام')} name="pickupContact" value={pickupContact} maxLength={180}
      onChange={event => setPickupContact(event.target.value)} />
    <TextField title={l('Delivery contact', 'جهة اتصال التسليم')} name="deliveryContact" value={deliveryContact} maxLength={180}
      onChange={event => setDeliveryContact(event.target.value)} />
    <TextArea title={l('Instructions and additional services', 'التعليمات والخدمات الإضافية')} name="instructions" defaultValue={existing?.instructions} maxLength={4000} />
  </WriteForm>
}

export function RequestActionForm({ path, data, locale, action, request, onCancel, onSaved }: FormProps & {
  action: WorkflowAction; request: PortalRequest; onSaved: (result: RequestDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const title = l(...actions[action])
  const noteRequired = action === 'RETURN' || action === 'REJECT'
  const withdrawing = action === 'WITHDRAW'
  const reasons = useCancellationReasons(withdrawing ? `${path}/requests/${request.id}/withdrawal-reasons` : undefined, readCancellationReasons)
  return <WriteForm title={title + ' · ' + request.reference} submitText={title} locale={locale} onCancel={onCancel}
    submitDisabled={withdrawing && !reasons} write={async form => {
    onSaved(await digitalWrite<RequestDetail>(path + '/requests/' + request.id + '/actions', 'POST', {
      action, version: request.version, note: optionalText(form, 'note'), approvedRate: optionalNumber(form, 'approvedRate'),
      reasonCodeId: withdrawing ? optionalText(form, 'reasonCodeId') : null,
    }))
  }}>
    {action === 'APPROVE' && <TextField title={l('Agreed transport rate', 'سعر النقل المتفق عليه') + ' · ' + data.currency}
      name="approvedRate" type="number" min="0" step="0.01" defaultValue={request.targetRate ?? undefined} required />}
    {action === 'CONVERT' && <p className="tr-wide tr-note">{l('Book an order with the approved requirements and rate. It will be available in Loads & Planning.',
      'احجز طلباً بالمتطلبات والسعر المعتمدين. سيظهر في الحمولات والتخطيط.')}</p>}
    {withdrawing ? (reasons ? <CancellationFields locale={locale} choices={reasons.choices} failed={reasons.failed} withdrawal maxLength={2000} />
      : <p className="tr-note tr-wide" role="status">{l('Loading reason codes…','جارٍ تحميل رموز الأسباب…')}</p>) :
      <TextArea title={noteRequired ? l('Reason for customer', 'السبب للعميل') : l('Note visible to customer', 'ملاحظة مرئية للعميل')}
        name="note" maxLength={2000} required={noteRequired} />}
  </WriteForm>
}

export function ComposeForm({ path, data, locale, actor, initial, onCancel, onSaved }: FormProps & {
  actor: DigitalActor; initial?: MessageLink; onSaved: (detail: ThreadDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [customerId, setCustomer] = useState(initial?.customerId || actor.subjectId || '')
  const [linkedKind, setLinked] = useState(initial?.requestId ? 'REQUEST' : initial?.orderId ? 'SHIPMENT' : '')
  const locked = actor.kind === 'CUSTOMER' || !!(initial?.requestId || initial?.orderId)
  return <WriteForm title={l('New conversation', 'محادثة جديدة')} submitText={l('Post message', 'نشر رسالة')}
    locale={locale} onCancel={onCancel} write={async form => {
      onSaved(await digitalWrite<ThreadDetail>(path + '/messages', 'POST', {
        customerId: textOf(form, 'customerId'), requestId: optionalText(form, 'requestId'),
        orderId: optionalText(form, 'orderId'), subject: textOf(form, 'subject'), body: textOf(form, 'body'),
      }))
    }}>
    {locked ? <>
      <input type="hidden" name="customerId" value={customerId} />
      <TextField title={l('Customer', 'العميل')} value={data.customers.find(row => row.id === customerId)?.name ?? ''} readOnly />
    </> : <SelectField searchable={locale} title={l('Customer', 'العميل')} name="customerId" value={customerId} required onChange={event => {
      setCustomer(event.target.value)
      setLinked('')
    }}>
      <option value="">{l('Select customer', 'اختر العميل')}</option>
      {data.customers.map(row => <option key={row.id} value={row.id}>{row.code} · {row.name}</option>)}
    </SelectField>}
    <SelectField title={l('Link to work', 'ارتباط بالعمل')} value={linkedKind} onChange={event => setLinked(event.target.value)} disabled={!customerId}>
      <option value="">{l('General conversation', 'محادثة عامة')}</option>
      <option value="REQUEST">{l('Transport request', 'طلب نقل')}</option>
      <option value="SHIPMENT">{l('Shipment', 'شحنة')}</option>
    </SelectField>
    {linkedKind === 'REQUEST' && <SelectField searchable={locale} title={l('Transport request', 'طلب النقل')} name="requestId" required defaultValue={initial?.requestId ?? ''}>
      <option value="">{l('Select request', 'اختر طلباً')}</option>
      {data.requests.filter(row => row.customerId === customerId).map(row => <option key={row.id} value={row.id}>{row.reference} · {row.cargoDescription}</option>)}
    </SelectField>}
    {linkedKind === 'SHIPMENT' && <SelectField searchable={locale} title={l('Shipment', 'الشحنة')} name="orderId" required defaultValue={initial?.orderId ?? ''}>
      <option value="">{l('Select shipment', 'اختر شحنة')}</option>
      {data.shipments.filter(row => row.customerId === customerId).map(row => <option key={row.id} value={row.id}>{row.reference} · {row.deliveryLocation}</option>)}
    </SelectField>}
    <TextField title={l('Subject', 'الموضوع')} name="subject" maxLength={180} defaultValue={initial?.subject?.slice(0, 180)} required wide />
    <TextArea title={l('Message', 'الرسالة')} name="body" maxLength={4000} required />
  </WriteForm>
}

export function ReplyForm({ path, locale, id, onSaved, onCancel }: Omit<FormProps, 'data'> & {
  id: string; onSaved: (detail: ThreadDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <WriteForm title={l('Reply to conversation', 'الرد على المحادثة')} submitText={l('Post reply', 'نشر الرد')}
    locale={locale} onCancel={onCancel} write={async form => {
      onSaved(await digitalWrite<ThreadDetail>(path + '/messages/' + id + '/replies', 'POST', { body: textOf(form, 'body') }))
    }}>
    <TextArea title={l('Reply', 'الرد')} name="body" maxLength={4000} required />
  </WriteForm>
}

export function ShipmentProofForm({ path, data, locale, detail, onSaved, onCancel }: FormProps & {
  detail: ShipmentDetail; onSaved: (result: ShipmentDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [condition, setCondition] = useState('GOOD')
  const [signature, setSignature] = useState('RECEIVER_SIGNED')
  const deliveredAt = new Intl.DateTimeFormat('sv-SE', {
    timeZone: data.timezone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).format(new Date()).replace(' ', 'T')
  const reference = detail.shipment.reference

  return <WriteForm title={l('Proof of delivery', 'إثبات التسليم')}
    page={{ size: 'proof', description: reference + ' · ' + l('Capture the receiver, delivery condition and evidence.',
      'سجّل المستلم وحالة التسليم والمرفقات.') }}
    locale={locale} submitText={l('Save delivery proof', 'حفظ إثبات التسليم')} onCancel={onCancel} write={async form => {
      const evidence = form.get('file')
      if (evidence instanceof File && evidence.size > 8_388_608) throw new Error(l('Upload an attachment up to 8 MB.', 'ارفع مرفقاً بحجم لا يتجاوز 8 ميغابايت.'))
      if (!(evidence instanceof File) || !evidence.size) form.delete('file')
      if (!textOf(form, 'deliveredQuantity')) form.delete('deliveredQuantity')
      onSaved(await api<ShipmentDetail>(path + '/shipments/' + detail.shipment.id + '/pod', { method: 'POST', body: form }))
    }}>
    <TextField title={detail.shipment.tripReference ? l('Trip', 'الرحلة') : l('Shipment', 'الشحنة')}
      value={detail.shipment.tripReference ?? reference} readOnly />
    <TextField title={l('Receiver name', 'اسم المستلم')} name="receiver" maxLength={180} required />
    <TextField title={l('Delivery date and time', 'تاريخ ووقت التسليم')} name="deliveredAt" type="datetime-local" defaultValue={deliveredAt} required />
    <SelectField title={l('Delivery condition', 'حالة التسليم')} name="condition" value={condition} onChange={event => setCondition(event.target.value)}>
      {['GOOD','SHORTAGE','DAMAGE','PART_DELIVERY'].map(code => <option value={code} key={code}>{activityLabel(code, locale)}</option>)}
    </SelectField>
    <TextField title={l('Signed PDF or photo', 'ملف PDF موقّع أو صورة')} name="file" type="file" accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png" />
    <SelectField title={l('Signature', 'التوقيع')} name="signature" value={signature} onChange={event => setSignature(event.target.value)}>
      {['RECEIVER_SIGNED','DIGITAL_CONFIRMATION','UNAVAILABLE'].map(code => <option value={code} key={code}>{activityLabel(code, locale)}</option>)}
    </SelectField>
    <TextField title={l('Delivered quantity', 'الكمية المسلمة')} name="deliveredQuantity" type="number" min="0"
      max={detail.shipment.quantity} step="0.001" required={condition === 'PART_DELIVERY'} />
    <TextField title={l('Receipt reference', 'مرجع الاستلام')} name="reference" maxLength={120} />
    <TextArea title={l('Delivery notes', 'ملاحظات التسليم')} name="notes" maxLength={4000}
      required={condition !== 'GOOD' || signature === 'UNAVAILABLE'} />
  </WriteForm>
}
