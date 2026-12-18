import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import { CarrierInvoiceAuditPanel, encodeInvoiceCharges, readInvoiceCharges, type CarrierInvoiceAuditReport, type InvoiceCharge } from './carrier-invoice-audit'
import { carrierWord } from './digital-carrier-model'
import { IntakeCarrierMasterDrawer, IntakeMasterDrawer, type IntakeMasterLink, type IntakeMasterTarget, type SavedMaster } from './document-intake-masters'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { equipmentOptions, displayTime, errorText, formattedNumber, label, serviceOptions, units } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, SelectField, TextArea, TextField } from './transport-ui'
import './document-intake.css'

type Copy = [string, string]
const kinds = [
  { key: 'ORDER', name: ['Transport order', 'طلب نقل'] as Copy, permission: 'transport.view',
    approve: 'transport.create', target: 'Orders', result: ['Create draft order', 'إنشاء مسودة طلب'] as Copy,
    link: ['Customer', 'العميل'] as Copy, match: 'customerCode' },
  { key: 'DELIVERY_NOTE', name: ['Delivery note', 'إشعار تسليم'] as Copy, permission: 'transport.view',
    approve: 'digital.create', target: 'Document Center', result: ['Attach delivery evidence', 'إرفاق دليل التسليم'] as Copy,
    link: ['Transport order', 'طلب النقل'] as Copy, match: 'orderReference' },
  { key: 'CARRIER_INVOICE', name: ['Carrier invoice', 'فاتورة ناقل'] as Copy, permission: 'finance.view',
    approve: 'finance.create', target: 'Driver & Carrier Settlements', result: ['Create draft carrier settlement', 'إنشاء مسودة تسوية الناقل'] as Copy,
    link: ['Trip or main-leg booking', 'رحلة أو حجز مرحلة النقل الرئيسية'] as Copy, match: 'tripReference' },
] as const
type Kind = (typeof kinds)[number]
type RecordStatus = 'REVIEW' | 'APPROVED' | 'REJECTED'
type IntakeRecord = { id: string; status: RecordStatus; kind: Kind['key']; version: number; filename: string; pageCount: number;
  relatedId?: string; resultId?: string; resultReference?: string; rejectionReason?: string; updatedAt: string }
type ExtractedField = { key: string; value: string | null; confidence: number | null; page: number | null;
  method: 'OCR' | 'PDF_TEXT' | null; evidence: string | null; conflicting: boolean }
type IntakeDetail = {
  record: IntakeRecord
  extraction: { fields: ExtractedField[]; unreadPages: number }
  reviewedFields: Record<string,string>
  carrierAudit?: CarrierInvoiceAuditReport
}
type RelatedRecord = IntakeMasterLink & { legMode?: 'RAIL' | 'WATER' | null }
type ReviewMasters = { canCreateCustomer: boolean; canCreateLocation: boolean; canCreateCarrier: boolean
  locations: RelatedRecord[]; carriers: RelatedRecord[] }
type UploadReply = { duplicate: boolean; document: IntakeDetail }
type ReviewVersion = { version: number; action: 'CORRECTION' | 'APPROVED' | 'REJECTED'; fields: Record<string,string>;
  reason?: string; actor: string; at: string }

const fields: Record<string, Copy> = {
  customerCode: ['Customer code on document', 'رمز العميل على المستند'],
  customerName: ['Ordering company', 'الشركة الطالبة للنقل'],
  customerAddress: ['Customer billing address', 'عنوان فوترة العميل'],
  customerEmail: ['Customer email', 'البريد الإلكتروني للعميل'],
  customerPhone: ['Customer telephone', 'هاتف العميل'],
  customerTaxRegistration: ['Customer tax registration', 'التسجيل الضريبي للعميل'],
  reference: ['Document reference', 'مرجع المستند'], pickup: ['Pickup location', 'موقع الاستلام'],
  delivery: ['Delivery location', 'موقع التسليم'], pickupAt: ['Pickup appointment', 'موعد الاستلام'],
  pickupAddress: ['Pickup address', 'عنوان الاستلام'], deliveryAddress: ['Delivery address', 'عنوان التسليم'],
  pickupLocationId: ['Pickup location master', 'سجل موقع الاستلام'], deliveryLocationId: ['Delivery location master', 'سجل موقع التسليم'],
  deliveryAt: ['Delivery deadline', 'موعد التسليم'], cargo: ['Cargo description', 'وصف البضاعة'],
  quantity: ['Quantity', 'الكمية'], unit: ['Unit', 'الوحدة'], weight: ['Weight (tonnes)', 'الوزن (طن)'],
  equipment: ['Equipment', 'المعدات'], service: ['Service', 'الخدمة'], rate: ['Transport rate', 'سعر النقل'],
  instructions: ['Notes', 'الملاحظات'], orderReference: ['Order reference on document', 'مرجع الطلب على المستند'],
  receiver: ['Receiver', 'المستلم'], deliveredAt: ['Delivery date and time', 'تاريخ ووقت التسليم'],
  tripReference: ['Trip reference on document', 'مرجع الرحلة على المستند'], carrier: ['Carrier name on document', 'اسم الناقل على المستند'],
  shipmentReference: ['Shipment reference on document', 'مرجع الشحنة على المستند'],
  bookingReference: ['Main-leg booking on document', 'حجز مرحلة النقل الرئيسية على المستند'],
  carrierId: ['Carrier master', 'سجل الناقل الرئيسي'], carrierCode: ['Carrier code on document', 'رمز الناقل على المستند'],
  carrierContactName: ['Carrier contact name', 'اسم جهة اتصال الناقل'], carrierEmail: ['Carrier email', 'البريد الإلكتروني للناقل'],
  carrierPhone: ['Carrier telephone', 'هاتف الناقل'],
  currency: ['Currency', 'العملة'], netAmount: ['Net amount before tax', 'صافي المبلغ قبل الضريبة'],
  baseAmount: ['Invoiced base freight', 'أجرة النقل الأساسية في الفاتورة'],
  fuelAmount: ['Invoiced fuel surcharge', 'رسوم الوقود الإضافية في الفاتورة'],
  accessorials: ['Additional charge breakdown', 'تفاصيل الرسوم الإضافية'],
  invoiceDate: ['Invoice date', 'تاريخ الفاتورة'],
}
const statuses: Record<RecordStatus, Copy> = {
  REVIEW: ['Needs review', 'يتطلب مراجعة'], APPROVED: ['Approved', 'معتمد'], REJECTED: ['Rejected', 'مرفوض'],
}
const required: Record<Kind['key'],string[]> = {
  ORDER: ['reference','pickup','delivery','pickupAt','cargo','quantity','unit','weight','equipment','service','rate'],
  DELIVERY_NOTE: ['reference'],
  CARRIER_INVOICE: ['reference','carrier','currency','netAmount'],
}
const choices = { unit: units, equipment: equipmentOptions, service: serviceOptions }
const optionsFor = (key: string) => Object.hasOwn(choices,key) ? choices[key as keyof typeof choices] : undefined
const normalizeMatch = (value: string) => value.normalize('NFKC').trim().toLowerCase().replace(/\s+/g,' ')
function reviewFields(detail: IntakeDetail) {
  const extracted = detail.extraction.fields
  const additional = detail.record.kind === 'DELIVERY_NOTE' ? ['delivery','deliveryAddress']
    : detail.record.kind === 'CARRIER_INVOICE' ? ['shipmentReference','bookingReference','baseAmount','fuelAmount'] : []
  if (!additional.length) return extracted
  const missing = additional.filter(key => !extracted.some(field => field.key === key))
    .map(key => ({ key,value:null,confidence:null,page:null,method:null,evidence:null,conflicting:false }))
  const index = extracted.findIndex(field => field.key === 'instructions')
  return index === -1 ? [...extracted,...missing] : [...extracted.slice(0,index),...missing,...extracted.slice(index)]
}
const initialValues = (detail: IntakeDetail) => Object.fromEntries(reviewFields(detail).map(field =>
  [field.key,detail.reviewedFields[field.key] ?? field.value ?? '']))
const withoutConflicts = (detail: IntakeDetail, values: Record<string,string>) => {
  const conflicts = new Set(detail.extraction.fields.filter(field =>
    field.conflicting && values[field.key] === field.value).map(field => field.key))
  return Object.fromEntries(Object.entries(values).filter(([key]) => !conflicts.has(key)))
}
const orderMasterSourceKeys = new Set(['customerName', 'customerAddress', 'customerEmail', 'customerPhone',
  'customerTaxRegistration', 'pickupAddress', 'deliveryAddress'])
const carrierMasterSourceKeys = new Set(['carrierCode','carrierContactName','carrierEmail','carrierPhone'])
const masterFields = { pickupLocationId:'pickup',deliveryLocationId:'delivery',carrierId:'carrier' } as const
type MasterField = keyof typeof masterFields
const masterKeys = Object.keys(masterFields) as MasterField[]
const reviewMasterLinks = (detail: IntakeDetail) => ({
  pickupLocationId:detail.reviewedFields.pickupLocationId ?? '',
  deliveryLocationId:detail.reviewedFields.deliveryLocationId ?? '',
  carrierId:detail.reviewedFields.carrierId ?? '',
})
function reviewFieldsForSave(values: Record<string,string>, masters: ReturnType<typeof reviewMasterLinks>, accessorials?: string) {
  const reviewed = { ...values }
  for (const key of masterKeys) if (masters[key]) reviewed[key] = masters[key]
  if (accessorials !== undefined) reviewed.accessorials = accessorials
  return reviewed
}
const linkQuery = (values: Record<string,string>, kind: Kind) => {
  if (kind.key === 'CARRIER_INVOICE' && values.bookingReference?.trim()) return values.bookingReference.trim().slice(0,180)
  const code = values[kind.match]?.trim()
  return (code || (kind.key === 'ORDER' ? values.customerName?.trim() : '') || '').slice(0,180)
}
const scopePath = (tenantId: string,branchId: string) =>
  '/api/v1/tenants/'+tenantId+'/branches/'+branchId+'/digital/intake/'

export function DocumentIntakeWorkspace({ tenantId,branchId,locale,permissions,countryCode,onNavigate,onOpenSettlement,initialDocument }: {
  tenantId: string; branchId: string; locale: Locale; permissions: string[]; countryCode?: string; onNavigate?: (screen: string) => void
  onOpenSettlement?: (id: string) => void
  initialDocument?: { id: string; kind: Kind['key'] }
}) {
  const l = (en: string,ar: string) => label(locale, en, ar)
  const available = kinds.filter(item => permissions.includes(item.permission))
  const [documentKind,setKind] = useState<Kind['key']>(initialDocument?.kind ?? available[0]?.key ?? 'ORDER')
  const kind = available.find(item => item.key === documentKind) ?? available[0]
  const base = scopePath(tenantId,branchId)+kind?.key
  const [records,setRecords] = useState<IntakeRecord[]>([])
  const [busy,setBusy] = useState(false)
  const [loading,setLoading] = useState(true)
  const [error,setError] = useState('')
  const [notice,setNotice] = useState('')
  const [selected,setSelected] = useState<IntakeDetail>()
  const [showUpload,setShowUpload] = useState(false)
  const [file,setFile] = useState<File>()
  const initialId = initialDocument?.kind === kind?.key ? initialDocument?.id : undefined
  const openedLink = useRef<string | undefined>(undefined)

  useEffect(() => {
    if (!initialId || openedLink.current === initialId) return
    const controller = new AbortController()
    setBusy(true)
    void api<IntakeDetail>(base + '/' + initialId, { signal: controller.signal })
      .then(detail => { if (!controller.signal.aborted) setSelected(detail) })
      .catch(failure => { if (!controller.signal.aborted) setError(errorText(failure, locale)) })
      .finally(() => {
        if (!controller.signal.aborted) { openedLink.current = initialId; setBusy(false) }
      })
    return () => controller.abort()
  }, [base, initialId, locale])

  useEffect(() => {
    if (!kind) return
    const controller = new AbortController()
    setLoading(true)
    api<IntakeRecord[]>(base,{ signal: controller.signal }).then(setRecords)
      .catch(failure => { if (!controller.signal.aborted) setError(errorText(failure,locale)) })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [base,kind,locale])

  function updateQueue(detail: IntakeDetail) {
    setRecords(previous => [detail.record,...previous.filter(row => row.id !== detail.record.id)])
  }

  function updated(detail: IntakeDetail) {
    updateQueue(detail)
    setSelected(detail)
  }

  async function open(id: string) {
    if (busy) return
    setBusy(true)
    setNotice('')
    setError('')
    try {
      setSelected(await api<IntakeDetail>(base+'/'+id))
    } catch (failure) {
      setError(errorText(failure,locale))
    } finally {
      setBusy(false)
    }
  }

  async function upload() {
    if (!file) return
    if (file.size <= 0 || file.size > 8_388_608) {
      setError(l('Select a file up to 8 MB.','اختر ملفاً بحجم لا يتجاوز ٨ ميغابايت.'))
      return
    }
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const payload = new FormData()
      payload.append('file',file)
      const result = await api<UploadReply>(base,{ method: 'POST',body: payload })
      updated(result.document)
      setShowUpload(false)
      setFile(undefined)
      if (result.duplicate) setNotice(l('This file is already in the branch queue. The existing review was opened.',
        'يوجد هذا الملف في قائمة الفرع. فُتحت المراجعة الموجودة.'))
    } catch (failure) {
      if (failure instanceof ApiError && failure.code === 'INTAKE_FILE_IN_OTHER_QUEUE') {
        setError(l('This file is under review or already approved in another document queue. If it is under review in the wrong queue, reject it there and upload it here again.',
          'هذا الملف قيد المراجعة أو معتمد بالفعل في قائمة مستندات أخرى. إذا كان قيد المراجعة في القائمة الخطأ، فارفضه هناك ثم أعد تحميله هنا.'))
      } else {
        setError(errorText(failure,locale))
      }
    } finally {
      setBusy(false)
    }
  }

  if (!kind) return <Empty locale={locale}>{l('Your role has no document intake access.','لا يتيح دورك الوصول إلى استقبال المستندات.')}</Empty>
  return <div className="tr-workspace intake-workspace">
    <Block title={l('Intake queue','قائمة استقبال المستندات')} actions={permissions.includes('digital.create') &&
      <button type="button" className="primary" disabled={busy} onClick={() => {
        setShowUpload(true); setError(''); setNotice('')
      }}>{l('Upload document','تحميل مستند')}</button>}>
      <div className="tr-actions intake-kind-tabs" role="group" aria-label={l('Document type','نوع المستند')}>
        {available.map(item => <button type="button" className="secondary" key={item.key}
          disabled={busy} aria-pressed={item.key===kind.key} onClick={() => {
            if (item.key===kind.key) return
            setKind(item.key); setSelected(undefined); setRecords([]); setNotice(''); setError('')
          }}>{l(...item.name)}</button>)}
      </div>
      {notice && <p className="tr-note" role="status">{notice}</p>}
      {error && !showUpload && <p className="tr-error" role="alert">{error}</p>}
      {loading ? <p role="status">{l('Loading branch documents…','جارٍ تحميل مستندات الفرع…')}</p>
        : records.length ? <div className="table-scroll intake-register" tabIndex={0}
          aria-label={l('Intake documents','المستندات المستلمة')}><GridTable gridId="intake-documents">
          <thead><tr>{[l('Source file','الملف المصدر'),l('Status','الحالة'),l('Result','النتيجة'),
            l('Updated','آخر تحديث'),l('Action','الإجراء')].map(heading => <th scope="col" key={heading}>{heading}</th>)}</tr></thead>
          <tbody>{records.map(record => <tr key={record.id}>
            <td><bdi>{record.filename}</bdi></td>
            <td><span className="tr-status" data-status={record.status}>{l(...statuses[record.status])}</span></td>
            <td><bdi>{record.resultReference ?? '—'}</bdi></td><td>{displayTime(record.updatedAt,locale)}</td>
            <td><button type="button" className="small-button" aria-disabled={busy} onClick={() => void open(record.id)}
              aria-haspopup="dialog" aria-expanded={selected?.record.id===record.id}>{l('Open review','فتح المراجعة')}</button></td>
          </tr>)}</tbody>
        </GridTable></div> : <Empty locale={locale}>{l('This queue has no documents.','لا توجد مستندات في هذه القائمة.')}</Empty>}
    </Block>
    {showUpload && <EntryDrawer title={l('Upload for document review','تحميل مستند للمراجعة')} wide busy={busy}
      onClose={() => { setShowUpload(false); setFile(undefined); setError('') }}>
      <form className="tr-stack" onSubmit={event => { event.preventDefault(); void upload() }}>
        <p>{l(...kind.name)} · {l('PDF (up to 8 pages), PNG or JPEG. Maximum size 8 MB.',
          'ملف PDF (حتى ٨ صفحات) أو صورة PNG أو JPEG. الحد الأقصى ٨ ميغابايت.')}</p>
        <label className="tr-field"><span>{l('Source file','الملف المصدر')}</span>
          <input className="field" type="file" accept=".pdf,.png,.jpg,.jpeg,application/pdf,image/png,image/jpeg" disabled={busy}
            required onChange={event => { setFile(event.target.files?.[0]); setError('') }} /></label>
        {error && <p className="tr-error" role="alert">{error}</p>}
        {busy && <p role="status">{l('Checking and reading the document…','جارٍ فحص المستند وقراءته…')}</p>}
        <div className="tr-actions entry-actions"><button className="primary" type="submit" disabled={busy || !file}>
          {l('Read document','قراءة المستند')}</button></div>
      </form>
    </EntryDrawer>}
    {selected && <ReviewDocument key={selected.record.id} detail={selected} kind={kind}
      base={base} locale={locale} countryCode={countryCode} canReview={permissions.includes('digital.update')}
      canApprove={permissions.includes('digital.update') && permissions.includes(kind.approve)}
      canHistory={permissions.includes('audit.history')}
      onUpdate={updated} onExtraction={updateQueue} onClose={() => setSelected(undefined)} onNavigate={onNavigate} onOpenSettlement={onOpenSettlement} />}
  </div>
}

function ReviewDocument({ detail: initialDetail,kind,base,locale,countryCode,canReview,canApprove,canHistory,onUpdate,onExtraction,onClose,onNavigate,onOpenSettlement }: {
  detail: IntakeDetail; kind: Kind; base: string; locale: Locale; countryCode?: string; canReview: boolean; canApprove: boolean; canHistory: boolean
  onUpdate: (detail: IntakeDetail) => void; onExtraction: (detail: IntakeDetail) => void; onClose: () => void
  onNavigate?: (screen: string) => void
  onOpenSettlement?: (id: string) => void
}) {
  const l = (en: string,ar: string) => label(locale, en, ar)
  const [detail,setDetail] = useState(initialDetail)
  const { record,extraction } = detail
  const editing = record.status === 'REVIEW' && canReview
  const path = base+'/'+record.id
  const [page,setPage] = useState(1)
  const [previewError,setPreviewError] = useState(false)
  const [values,setValues] = useState(() => initialValues(detail))
  const [query,setQuery] = useState(() => record.relatedId ? ''
    : linkQuery(withoutConflicts(detail,initialValues(detail)),kind))
  const [links,setLinks] = useState<RelatedRecord[]>([])
  const [savedCustomer,setSavedCustomer] = useState<RelatedRecord>()
  const [related,setRelated] = useState(record.relatedId ?? '')
  const [masterLinks,setMasterLinks] = useState(() => reviewMasterLinks(detail))
  const [charges,setCharges] = useState(() => readInvoiceCharges(detail.reviewedFields.accessorials))
  const [auditPreview,setAuditPreview] = useState<{ key: string; report: CarrierInvoiceAuditReport }>()
  const [acknowledgedAudit,setAcknowledgedAudit] = useState<string>()
  const [masters,setMasters] = useState<ReviewMasters>()
  const [mastersError,setMastersError] = useState('')
  const [createMaster,setCreateMaster] = useState<IntakeMasterTarget | 'carrierId'>()
  const [notice,setNotice] = useState('')
  const [verified,setVerified] = useState(false)
  const [reason,setReason] = useState('')
  const [rejecting,setRejecting] = useState(false)
  const [pending,setPending] = useState(false)
  const [auditing,setAuditing] = useState(false)
  const [error,setError] = useState('')
  const [linkError,setLinkError] = useState('')
  const masterValues = withoutConflicts(detail,values)
  const carrierOnboarding = masters?.carriers?.some(carrier => carrier.id === masterLinks.carrierId && carrier.status === 'ONBOARDING')
  const invoice = kind.key === 'CARRIER_INVOICE'
  const chargeField = encodeInvoiceCharges(charges)
  const request = { version: record.version, fields: reviewFieldsForSave(values,masterLinks,chargeField.value), relatedId: related || null }
  const auditKey = invoice && !chargeField.problem ? JSON.stringify(request) : ''
  const savedAuditKey = detail.carrierAudit && JSON.stringify({
    version: record.version,
    fields: reviewFieldsForSave(initialValues(detail),reviewMasterLinks(detail),
      encodeInvoiceCharges(readInvoiceCharges(detail.reviewedFields.accessorials)).value),
    relatedId: record.relatedId ?? null,
  })
  const report = auditPreview?.key === auditKey ? auditPreview.report
    : !editing || auditKey === savedAuditKey ? detail.carrierAudit : undefined
  const mainLeg = invoice && (report?.source === 'MAIN_LEG' || (related === record.relatedId && detail.carrierAudit?.source === 'MAIN_LEG')
    || Boolean(links.find(item => item.id === related)?.legMode))
  const mainLegMatched = detail.carrierAudit?.source === 'MAIN_LEG' && detail.carrierAudit.status === 'MATCHED'
    && auditKey === savedAuditKey && report?.fingerprint === detail.carrierAudit.fingerprint
  const acknowledged = Boolean(report?.fingerprint && acknowledgedAudit === report.fingerprint)
  const ready = required[kind.key].every(key => values[key]?.trim()) && Boolean(related) && !carrierOnboarding
    && (!invoice || (mainLeg ? mainLegMatched : Boolean(report && (report.status === 'MATCHED' || acknowledged))))
  const linkedSettlement = mainLeg && record.status === 'APPROVED' ? record.resultId : undefined
  const showMasters = record.status === 'REVIEW' || kind.key !== 'ORDER' && Object.values(reviewMasterLinks(detail)).some(Boolean)

  useEffect(() => {
    const controller = new AbortController()
    const timer = window.setTimeout(() => {
      api<RelatedRecord[]>(base+'/links?q='+encodeURIComponent(query.trim()),{ signal: controller.signal })
        .then(result => {
          if (controller.signal.aborted) return
          setLinks(result)
          setLinkError('')
          const match = normalizeMatch(query)
          const exact = result.filter(link => match &&
            (normalizeMatch(link.key) === match || kind.key === 'ORDER' && normalizeMatch(link.description) === match))
          if (editing) setRelated(current => current || (exact.length===1 ? exact[0].id : ''))
        }).catch(failure => { if (!controller.signal.aborted) setLinkError(errorText(failure,locale)) })
    },120)
    return () => { window.clearTimeout(timer); controller.abort() }
  }, [base,editing,kind.key,locale,query])

  useEffect(() => {
    if (!showMasters) return
    const controller = new AbortController()
    api<ReviewMasters>(path+'/masters',{ signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) { setMasters(result); setMastersError('') } })
      .catch(failure => { if (!controller.signal.aborted) setMastersError(errorText(failure,locale)) })
    return () => controller.abort()
  }, [path,showMasters,locale])

  function changePage(next: number) {
    setPreviewError(false)
    setPage(next)
  }

  function changeCharges(next: InvoiceCharge[] | undefined) {
    setCharges(next)
    setVerified(false)
    setAcknowledgedAudit(undefined)
  }

  async function runAudit() {
    if (pending || !auditKey || !related) return
    setPending(true)
    setAuditing(true)
    setError('')
    setAcknowledgedAudit(undefined)
    setAuditPreview(undefined)
    try {
      const next = await api<CarrierInvoiceAuditReport>(path+'/audit',{ method:'POST',body:JSON.stringify(request) })
      setAuditPreview({ key:auditKey,report:next })
    } catch (failure) {
      setError(failure instanceof ApiError && failure.status === 409
        ? l('The invoice review changed. Reopen it and run the audit again.',
          'تغيّرت مراجعة الفاتورة. أعد فتحها ثم شغّل التدقيق مجددًا.')
        : errorText(failure,locale))
    } finally {
      setAuditing(false)
      setPending(false)
    }
  }

  async function submit(action: 'review' | 'approve' | 'reject') {
    if (pending || action !== 'reject' && chargeField.problem || action === 'approve' && (!canApprove || !ready || !verified)) return
    setPending(true)
    setError('')
    try {
      const data = action === 'reject' ? { version: record.version,reason }
        : action === 'approve' && invoice ? { ...request,auditAcknowledged:acknowledged,auditFingerprint:report?.fingerprint } : request
      const result = await api<IntakeDetail>(path+'/'+action,{ method: action==='review' ? 'PUT' : 'POST',body: JSON.stringify(data) })
      setDetail(result)
      setValues(initialValues(result))
      setCharges(readInvoiceCharges(result.reviewedFields.accessorials))
      setAuditPreview(undefined)
      setAcknowledgedAudit(undefined)
      setRelated(result.record.relatedId ?? '')
      setMasterLinks(reviewMasterLinks(result))
      setVerified(false)
      setRejecting(false)
      setNotice(action === 'review' ? l('Corrections saved.','حُفظت التصحيحات.') : '')
      onUpdate(result)
    } catch (failure) {
      if (failure instanceof ApiError && failure.code === 'CARRIER_AUDIT_STALE') {
        setAuditPreview(undefined)
        setAcknowledgedAudit(undefined)
        setError(l('The invoice audit findings changed. Run the audit again before creating a draft.',
          'تغيّرت نتائج تدقيق الفاتورة. شغّل التدقيق مجددًا قبل إنشاء المسودة.'))
      } else if (failure instanceof ApiError && failure.code === 'CARRIER_AUDIT_ACK_REQUIRED') {
        setAcknowledgedAudit(undefined)
        setError(l('Review and acknowledge the audit findings before creating a draft.',
          'راجع نتائج التدقيق وأقرّها قبل إنشاء المسودة.'))
      } else if (failure instanceof ApiError && failure.code === 'CARRIER_AUDIT_SAVE_REQUIRED') {
        setError(l('Save corrections with the matched audit before creating a settlement draft.',
          'احفظ التصحيحات مع نتيجة التدقيق المطابقة قبل إنشاء مسودة التسوية.'))
      } else if (failure instanceof ApiError && failure.code === 'CARRIER_AUDIT_MATCH_REQUIRED') {
        setError(l('Resolve the audit findings and save a matched review before creating a settlement draft.',
          'عالج نتائج التدقيق واحفظ مراجعة مطابقة قبل إنشاء مسودة التسوية.'))
      } else if (failure instanceof ApiError && failure.code === 'MAIN_LEG_COST_REQUIRED') {
        setError(l('Record the actual main leg cost in Shipment costing before creating a settlement draft.',
          'سجّل التكلفة الفعلية للمرحلة الرئيسية في تكاليف الشحنة قبل إنشاء مسودة التسوية.'))
      } else if (failure instanceof ApiError && failure.code === 'MAIN_LEG_COST_MISMATCH') {
        setError(l('Reconcile the recorded main leg cost with this invoice amount and currency before creating a settlement draft.',
          'طابق تكلفة المرحلة الرئيسية المسجلة مع مبلغ الفاتورة وعملتها قبل إنشاء مسودة التسوية.'))
      } else if (failure instanceof ApiError && failure.code === 'MAIN_LEG_SETTLEMENT_EXISTS') {
        setError(l('This main leg already has a settlement. Find it in Driver & Carrier Settlements using the shipment or booking reference.',
          'توجد تسوية لهذه المرحلة الرئيسية. ابحث عنها في تسويات السائقين والناقلين باستخدام مرجع الشحنة أو الحجز.'))
      } else setError(errorText(failure,locale))
    } finally {
      setPending(false)
    }
  }

  async function extractAgain() {
    setPending(true)
    setError('')
    setNotice('')
    try {
      const refreshed = await api<IntakeDetail>(path+'/extract-again',{ method: 'POST',
        body: JSON.stringify({ version: record.version }) })
      const previous = initialValues(detail)
      const next = initialValues(refreshed)
      const keepValue = (key: string) => Object.hasOwn(detail.reviewedFields,key) || values[key] !== previous[key]
      const merged = { ...values }
      for (const [key,value] of Object.entries(next)) if (!keepValue(key)) merged[key] = value
      setValues(merged)
      if (!related && query === linkQuery(withoutConflicts(detail,previous),kind)) {
        setQuery(linkQuery(withoutConflicts(refreshed,merged),kind))
      }
      setDetail(refreshed)
      setVerified(false)
      setNotice(l('Source fields refreshed. Your edits and selected masters were kept.',
        'تم تحديث الحقول من المصدر مع الاحتفاظ بتعديلاتك والسجلات الرئيسية التي اخترتها.'))
      onExtraction(refreshed)
    } catch (failure) {
      setError(failure instanceof ApiError && failure.status === 409
        ? l('This review changed. Reopen it before refreshing the source fields.',
          'تغيّرت المراجعة. أعد فتحها قبل تحديث الحقول من المصدر.')
        : errorText(failure,locale))
    } finally {
      setPending(false)
    }
  }

  function selectMaster(key: MasterField, id: string, record?: RelatedRecord) {
    const options = key === 'carrierId' ? masters?.carriers : masters?.locations
    const master = record ?? options?.find(item => item.id === id)
    const field = masterFields[key]
    setMasterLinks(previous => ({ ...previous,[key]: id }))
    if (master) setValues(previous => previous[field]?.trim() ? previous : { ...previous,[field]: master.description })
    setVerified(false)
  }

  function masterSaved(target: IntakeMasterTarget | 'carrierId', result: SavedMaster) {
    if (target === 'CUSTOMER') {
      setSavedCustomer(result)
      setRelated(result.id)
      setQuery(result.key)
      setVerified(false)
    } else {
      const list = target === 'carrierId' ? 'carriers' : 'locations'
      setMasters(previous => previous && ({ ...previous,
        [list]: [...(previous[list] ?? []).filter(item => item.id !== result.id),result].sort((a,b) => a.key.localeCompare(b.key)),
      }))
      selectMaster(target,result.id,result)
    }
    setNotice(result.reused
      ? l('Existing master selected for this review.','تم تحديد سجل رئيسي موجود لهذه المراجعة.')
      : l('Master saved and selected for this review.','تم حفظ السجل الرئيسي وتحديده لهذه المراجعة.'))
    setCreateMaster(undefined)
  }

  const extractedFields = reviewFields(detail)
  const masterSourceKeys = kind.key === 'ORDER' ? orderMasterSourceKeys : kind.key === 'CARRIER_INVOICE' ? carrierMasterSourceKeys : undefined
  const sourceMasterFields = extractedFields.filter(field => masterSourceKeys?.has(field.key))
  const renderInput = (field: ExtractedField) => {
    const options = optionsFor(field.key)
    const current = values[field.key] ?? ''
    const heading = l(...(fields[field.key] ?? [field.key,field.key])) + (required[kind.key].includes(field.key) ? ' *' : '')
    const notes = field.key === 'instructions'
    const schedule = field.key === 'pickupAt' || field.key === 'deliveryAt'
    const invoiceAmount = invoice && ['baseAmount','fuelAmount','netAmount'].includes(field.key)
    const masterKey = masterKeys.find(key => masterFields[key] === field.key)
    const carrier = masterKey === 'carrierId'
    const selected = masterKey ? masterLinks[masterKey] : ''
    const masterOptions = (carrier ? masters?.carriers : masters?.locations) ?? []
    const lookup = [masterValues[field.key],carrier ? masterValues.carrierCode : undefined]
      .flatMap(value => value?.trim() ? [normalizeMatch(value)] : [])
    const matches = masterKey ? masterOptions.filter(item => [item.description,item.key].some(value => lookup.includes(normalizeMatch(value)))) : []
    const suggestion = matches.length === 1 ? matches[0] : undefined
    const canCreateMaster = carrier ? masters?.canCreateCarrier : masters?.canCreateLocation
    const addMasterLabel = carrier ? l('Add carrier','إضافة ناقل') : masterKey === 'pickupLocationId'
      ? l('Add pickup location','إضافة موقع الاستلام') : l('Add delivery location','إضافة موقع التسليم')
    const emptyMasterLabel = carrier ? l('Use the carrier name from the invoice','استخدم اسم الناقل من الفاتورة') : kind.key === 'ORDER'
      ? l('Use this order’s location text','استخدم نص الموقع في طلب النقل')
      : l('Use this delivery note’s location text','استخدم نص الموقع في إشعار التسليم')
    function change(next: string) {
      setValues(previous => ({ ...previous,[field.key]: next }))
      setVerified(false)
    }
    return <div className={notes ? 'intake-field intake-field--notes' : 'intake-field'} key={field.key}>
      {options ? <label className="tr-field"><span>{heading}</span>
        <select className="field" name={field.key} disabled={!editing || pending} value={current} onChange={event=>change(event.target.value)}>
          <option value="">{l('Select','اختر')}</option>
          {current && !options.some(item=>item.value===current) && <option value={current}>{current}</option>}
          {options.map(option => <option value={option.value} key={option.value}>{l(option.en, option.ar)}</option>)}
        </select>
      </label> : notes ? <TextArea title={heading} name={field.key} value={current} disabled={!editing || pending}
        maxLength={2000} rows={4} onChange={event=>change(event.target.value)} />
        : <TextField title={heading} name={field.key} value={current} disabled={!editing || pending} maxLength={500}
          dir={schedule || invoiceAmount ? 'ltr' : undefined} placeholder={schedule ? 'YYYY-MM-DD HH:mm' : undefined}
          inputMode={invoiceAmount ? 'decimal' : undefined}
          onChange={event=>change(event.target.value)} />}
      <div className="intake-confidence" data-level={field.confidence===null || field.confidence<80 ? 'review' : 'clear'}>
        {field.confidence===null ? l('Missing source value','قيمة المصدر مفقودة')
          : <span>{formattedNumber(field.confidence,locale)}% · {field.method==='OCR' ? l('OCR','التعرف البصري') : l('Text match','مطابقة نصية')}</span>}
        {field.conflicting && <strong>{l('Conflicting values','قيم متعارضة')}</strong>}
        {current !== (field.value ?? '') && <strong>{l('Manually edited','عُدّل يدوياً')}</strong>}
        {field.page!==null && <button type="button" className="text-button" onClick={()=>changePage(field.page!)}>
          {l('Page','صفحة')} {formattedNumber(field.page,locale)}</button>}
      </div>
      {field.evidence && (!notes || current.trim() !== field.evidence.trim()) &&
        <small className="intake-evidence"><bdi>{field.evidence}</bdi></small>}
      {masters && masterKey && <div className="intake-location-link">
        <SelectField searchable={locale} title={l(...fields[masterKey])} name={masterKey} value={selected}
          disabled={!editing || pending} onChange={event => selectMaster(masterKey,event.target.value)}>
          <option value="">{emptyMasterLabel}</option>
          {selected && !masterOptions.some(item => item.id === selected) && <option value={selected}>
            {carrier ? l('Previously selected carrier','الناقل المحدد سابقاً') : l('Previously selected location','الموقع المحدد سابقاً')}
          </option>}
          {masterOptions.map(item => <option key={item.id} value={item.id}>{item.key} · {item.description}
            {item.status ? ' · '+carrierWord(item.status,locale) : ''}</option>)}
        </SelectField>
        {editing && !selected && (suggestion
          ? <button type="button" className="small-button" disabled={pending}
              onClick={() => selectMaster(masterKey,suggestion.id,suggestion)}>
              {carrier ? l('Use matching carrier','استخدام الناقل المطابق') : l('Use matching location','استخدام الموقع المطابق')}</button>
          : canCreateMaster && <button type="button" className="small-button" data-intake-create-master={masterKey}
              disabled={pending} onClick={() => setCreateMaster(masterKey)}>{addMasterLabel}</button>)}
        {carrier && editing && carrierOnboarding && <small className="intake-evidence" role="status">
          {l('Save the review, then approve this carrier in Carrier Network before creating a settlement draft.',
            'احفظ المراجعة، ثم اعتمد هذا الناقل في شبكة الناقلين قبل إنشاء مسودة التسوية.')}
        </small>}
      </div>}
    </div>
  }

  return <EntryDrawer title={l('Document review','مراجعة المستند')} description={record.filename}
    wide busy={pending} onClose={onClose}>
    <Block title={l('Review details','تفاصيل المراجعة')} className="intake-review" actions={<>
    <RecordHistoryButton base={base} kind={'INTAKE_'+kind.key} id={record.id} locale={locale}
      enabled={canHistory} title={record.filename} />
    {editing && <button type="button" className="secondary" disabled={pending}
      onClick={() => void extractAgain()}>{l('Refresh extracted fields','تحديث الحقول المستخرجة')}</button>}
    <a className="secondary" href={path+'/source'} download>{l('Download original','تنزيل الأصل')}</a>
      <button type="button" className="secondary" onClick={onClose} disabled={pending}>{l('Close review','إغلاق المراجعة')}</button>
  </>}>
    <div className="intake-review-info"><strong><bdi>{record.filename}</bdi></strong>
      <span className="tr-status" data-status={record.status}>{linkedSettlement ? l('Settlement linked','تم ربط التسوية') : l(...statuses[record.status])}</span>
      {record.status === 'APPROVED' && <span>{l('Linked record','السجل المرتبط')} <bdi>{record.resultReference}</bdi></span>}
      {record.status === 'APPROVED' && (linkedSettlement && onOpenSettlement
        ? <button type="button" className="text-button" data-open-main-leg-settlement
          onClick={() => onOpenSettlement(linkedSettlement)}>{l('Open settlement','افتح التسوية')}</button>
        : onNavigate && <button type="button" className="text-button"
          onClick={() => onNavigate(kind.target)}>{l('Open destination workspace','فتح مساحة العمل المرتبطة')}</button>)}
      {record.rejectionReason && <span>{l('Reason','السبب')} <bdi>{record.rejectionReason}</bdi></span>}
    </div>
    <div className="intake-review-grid">
      <section className="intake-source" aria-label={l('Source preview','معاينة المصدر')}>
        <div className="tr-actions">
          <button className="small-button" type="button" disabled={page<=1}
            onClick={()=>changePage(page-1)}>{l('Previous page','الصفحة السابقة')}</button>
          <span>{formattedNumber(page,locale)} / {formattedNumber(record.pageCount,locale)}</span>
          <button className="small-button" type="button" disabled={page>=record.pageCount}
            onClick={()=>changePage(page+1)}>{l('Next page','الصفحة التالية')}</button>
        </div>
        {previewError ? <p className="tr-note" role="status">{l('Preview unavailable. Download the original to check the source.',
          'المعاينة غير متاحة. نزّل الأصل للتحقق من المصدر.')}</p>
          : <img src={path+'/preview?page='+page} alt={l('Source document page','صفحة المستند المصدر')+' '+formattedNumber(page,locale)}
              onError={()=>setPreviewError(true)} />}
      </section>
      <section className="intake-fields" aria-label={l('Extracted fields','الحقول المستخرجة')}>
        {notice && <p className="tr-note" role="status">{notice}</p>}
        <p className="tr-note">{l('Scores reflect label matching or OCR evidence. Confirm each value against the source.',
          'تعكس الدرجات مطابقة التسميات أو أدلة التعرف البصري. تحقق من كل قيمة بالرجوع إلى المصدر.')}</p>
        {extraction.unreadPages>0 && <p className="tr-note">{l('Some pages yielded no readable text. Review the preview and enter those values manually.',
          'لم يمكن قراءة نص بعض الصفحات. راجع المعاينة وأدخل تلك القيم يدوياً.')}</p>}
        <div className="intake-review-match">
          <TextField title={l('Find '+kind.link[0].toLowerCase(),'البحث عن '+kind.link[1])} name="intake-link-query"
            value={query} disabled={!editing || pending}
            maxLength={180} onChange={event => { setQuery(event.target.value); setVerified(false) }} />
          <SelectField searchable={locale} title={`${l(...kind.link)} *`} name="intake-related" value={related}
            disabled={!editing || pending} onChange={event => { setRelated(event.target.value); setVerified(false) }}>
            <option value="">{l('Choose a record','اختر سجلاً')}</option>
            {related && !links.some(item=>item.id===related) && <option value={related}>
              {savedCustomer?.id === related ? savedCustomer.key+' · '+savedCustomer.description
                : (kind.key !== 'ORDER' && detail.reviewedFields[kind.match]) || l('Previously selected record','السجل المحدد سابقاً')}
            </option>}
            {links.map(item => <option key={item.id} value={item.id}>{item.key} · {item.description}
              {item.legMode === 'RAIL' ? l(' · Rail',' · السكك الحديدية') : item.legMode === 'WATER' ? l(' · Water',' · النقل المائي') : ''}
            </option>)}
          </SelectField>
          {mainLeg && <p className="tr-note intake-match-message">
            {l('A saved matched audit and the recorded actual cost support a settlement draft. Finance approves the draft and records external payment separately. Shipment costing keeps the main leg cost already on file.',
              'تدعم نتيجة التدقيق المطابقة المحفوظة والتكلفة الفعلية المسجلة إنشاء مسودة تسوية. تعتمد الإدارة المالية المسودة وتسجّل السداد الخارجي بشكل منفصل. تبقى تكلفة المرحلة الرئيسية المسجلة ضمن تكاليف الشحنة.')}
          </p>}
          {linkError && <p className="tr-error intake-match-message" role="alert">{linkError}</p>}
          {editing && masters?.canCreateCustomer && !related && <div className="intake-master-action intake-match-message">
            <span>{l('Choose an existing customer or prefill a new one from the document.',
              'اختر عميلاً موجوداً أو عبّئ بيانات عميل جديد من المستند.')}</span>
            <button type="button" className="small-button" disabled={pending}
              onClick={() => setCreateMaster('CUSTOMER')}>{l('Add customer','إضافة عميل')}</button>
          </div>}
          {editing && mastersError && <p className="tr-error intake-match-message" role="alert">{mastersError}</p>}
        </div>
        {(kind.key === 'ORDER' || sourceMasterFields.length > 0) && <details className="intake-master-source">
          <summary>{l('Master details from the source','بيانات السجلات الرئيسية من المصدر')}</summary>
          <div className="intake-review-fields">
            {sourceMasterFields.map(renderInput)}
            {!sourceMasterFields.length && <p className="tr-note intake-match-message">
              {l('Refresh the extracted fields to look for master details, or enter them when adding a master.',
                'حدّث الحقول المستخرجة للبحث عن بيانات السجلات الرئيسية، أو أدخلها عند إضافة سجل.')}
            </p>}
          </div>
        </details>}
        <div className="intake-review-fields">
          {extractedFields.filter(field => !masterSourceKeys?.has(field.key)).map(renderInput)}
        </div>
        {invoice && <CarrierInvoiceAuditPanel locale={locale} charges={charges} editing={editing} pending={pending}
          auditing={auditing} report={report} problem={chargeField.problem} onCharges={changeCharges} canRun={Boolean(related)}
          onRun={() => void runAudit()} canAcknowledge={editing && canApprove && !mainLeg} acknowledged={acknowledged}
          onAcknowledge={checked => setAcknowledgedAudit(checked ? report?.fingerprint : undefined)} />}
        {error && <p className="tr-error" role="alert">{error}</p>}
        {editing && <div className="intake-review-actions">
          {rejecting ? <>
            <TextField title={l('Rejection reason','سبب الرفض')} value={reason} maxLength={500}
              disabled={pending} onChange={event=>setReason(event.target.value)} />
            <div className="tr-actions">
              <button type="button" className="secondary" disabled={pending} onClick={()=>setRejecting(false)}>{l('Cancel','إلغاء')}</button>
              <button type="button" className="primary" disabled={pending || !reason.trim()}
                onClick={()=>void submit('reject')}>{l('Reject document','رفض المستند')}</button>
            </div>
          </> : <>
            {canApprove && <label className="tr-check"><input type="checkbox" checked={verified} disabled={pending || mainLeg && !mainLegMatched}
              data-confirm-main-leg-settlement={mainLeg || undefined}
              onChange={event=>setVerified(event.target.checked)} />{l('I verified the fields and the related record against the source.',
              'تحققت من الحقول والسجل المرتبط بالرجوع إلى المستند المصدر.')}</label>}
            {canApprove && mainLeg && !mainLegMatched && <p className="tr-note">
              {l('Save a matched audit before creating a settlement draft for this leg.',
                'احفظ نتيجة تدقيق مطابقة قبل إنشاء مسودة تسوية لهذه المرحلة.')}
            </p>}
            <div className="tr-actions">
              <button type="button" className="secondary" disabled={pending} onClick={()=>setRejecting(true)}>{l('Reject…','رفض…')}</button>
              <button type="button" className="secondary" disabled={pending || Boolean(chargeField.problem)} onClick={()=>void submit('review')}>{l('Save corrections','حفظ التصحيحات')}</button>
              {canApprove && <button type="button" className="primary" disabled={pending || !ready || !verified}
                data-create-main-leg-settlement={mainLeg || undefined}
                onClick={()=>void submit('approve')}>{l(...kind.result)}</button>}
            </div>
          </>}
        </div>}
      </section>
    </div>
    {createMaster === 'carrierId' ? <IntakeCarrierMasterDrawer path={path} version={record.version}
      locale={locale} values={masterValues} onClose={() => setCreateMaster(undefined)} onSaved={result => masterSaved(createMaster,result)} />
      : createMaster && <IntakeMasterDrawer target={createMaster} path={path} version={record.version}
        locale={locale} countryCode={countryCode} values={masterValues} onClose={() => setCreateMaster(undefined)} onSaved={result => masterSaved(createMaster,result)} />}
    <ReviewHistory path={path} locale={locale} version={record.version} />
    </Block>
  </EntryDrawer>
}

function ReviewHistory({ path,locale,version }: { path: string; locale: Locale; version: number }) {
  const l = (en: string,ar: string) => label(locale, en, ar)
  const [open,setOpen] = useState(false)
  const [rows,setRows] = useState<ReviewVersion[]>()
  const [error,setError] = useState('')
  useEffect(() => {
    if (!open) return
    const controller = new AbortController()
    api<ReviewVersion[]>(path+'/history',{ signal: controller.signal }).then(setRows)
      .catch(failure => { if (!controller.signal.aborted) setError(errorText(failure,locale)) })
    return () => controller.abort()
  }, [path,open,locale,version])
  return <details className="intake-history" onToggle={event=>setOpen(event.currentTarget.open)}>
    <summary>{l('Review history','سجل المراجعة')}</summary>
    {error && <p className="tr-error" role="alert">{error}</p>}
    {open && !rows && !error && <p role="status">{l('Loading review history…','جارٍ تحميل سجل المراجعة…')}</p>}
    {rows?.length===0 && <p className="tr-note">{l('No review versions yet.','لا توجد نسخ مراجعة بعد.')}</p>}
    {rows?.map(row => <details key={row.version} className="intake-history-entry">
      <summary>{l('Version','النسخة')} {formattedNumber(row.version,locale)} · {
        row.action === 'CORRECTION' ? l('Corrections saved','حُفظت التصحيحات') : l(...statuses[row.action])}
        {' · '}<bdi>{row.actor}</bdi>{' · '}{displayTime(row.at,locale)}</summary>
      {row.reason && <p><bdi>{row.reason}</bdi></p>}
      <dl>{Object.entries(row.fields).filter(([,value])=>value.trim()).map(([key,value]) => <div key={key}>
        <dt>{l(...(fields[key] ?? [key,key]))}</dt><dd><bdi>{key==='accessorials'
          ? readInvoiceCharges(value)?.map(charge => charge.code+' · '+charge.amount).join(', ') || l('None','لا توجد')
          : value}</bdi></dd>
      </div>)}</dl>
    </details>)}
  </details>
}
