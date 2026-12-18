import { GridTable } from './grid-table'
import { useState } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { transportMasterUrl } from './master-data-catalog'
import { MasterPicker, useMasterChoices } from './master-data-picker'
import { equipmentOptions, errorText, formattedNumber, label, money, priorities, serviceOptions, units } from './transport-model'
import type { Locale, Resource } from './transport-model'
import { SelectField } from './transport-ui'
import './transport-order-import.css'

type Copy = [string, string]
type RowIssue = { field: string | null; code: string }
type ReviewRow = {
  row: number; customerCode: string | null; customerReference: string | null; customerName: string | null
  pickupLocation: string | null; deliveryLocation: string | null; pickupAt: string | null; rate: number | null; issues: RowIssue[]
}
export type ImportedOrder = { row: number; id: string; reference: string }
type Review = { fileIssue: string | null; rows: ReviewRow[]; created: ImportedOrder[] }

const fields: Record<string, Copy> = {
  customer_code: ['Customer code', 'رمز العميل'], customer_reference: ['Customer reference', 'مرجع العميل'],
  pickup_location: ['Pickup location', 'موقع الاستلام'], delivery_location: ['Delivery location', 'موقع التسليم'],
  pickup_at: ['Pickup appointment', 'موعد الاستلام'], cargo_description: ['Cargo description', 'وصف البضاعة'],
  quantity: ['Quantity', 'الكمية'], unit: ['Unit', 'الوحدة'], weight_tonnes: ['Weight (tonnes)', 'الوزن (طن)'],
  equipment: ['Equipment', 'المعدات'], service_type: ['Service type', 'نوع الخدمة'], rate: ['Rate', 'السعر'],
  delivery_at: ['Delivery deadline', 'موعد التسليم النهائي'], priority: ['Priority', 'الأولوية'],
  pickup_contact: ['Pickup contact', 'جهة اتصال الاستلام'], delivery_contact: ['Delivery contact', 'جهة اتصال التسليم'],
  instructions: ['Instructions', 'التعليمات'],
  pickup_location_code: ['Saved pickup code', 'رمز موقع الاستلام المحفوظ'],
  delivery_location_code: ['Saved delivery code', 'رمز موقع التسليم المحفوظ'],
  lane_code: ['Lane code', 'رمز المسار'], consignee_code: ['Consignee code', 'رمز المرسل إليه'],
  commodity_code: ['Commodity code', 'رمز السلعة'], handling_unit_code: ['Handling unit code', 'رمز وحدة المناولة'],
  milestone_template_code: ['Milestone template code', 'رمز قالب المراحل'],
}
const masterGroups = [
  { kind: 'LOCATION', columns: 'pickup_location_code / delivery_location_code', title: ['Location codes', 'رموز المواقع'] },
  { kind: 'LANE', columns: 'lane_code', title: fields.lane_code },
  { kind: 'CONSIGNEE', columns: 'consignee_code', title: fields.consignee_code },
  { kind: 'COMMODITY', columns: 'commodity_code', title: fields.commodity_code },
  { kind: 'HANDLING_UNIT', columns: 'handling_unit_code', title: fields.handling_unit_code },
  { kind: 'MILESTONE_TEMPLATE', columns: 'milestone_template_code', title: fields.milestone_template_code },
] as const
const importMasterKinds = masterGroups.map(group => group.kind)
const codeGroups = [
  { title: fields.unit, options: units },
  { title: fields.equipment, options: equipmentOptions },
  { title: fields.service_type, options: serviceOptions },
  { title: fields.priority, options: priorities },
]
const copy: Record<string, Copy> = {
  FILE_SIZE: ['Choose a non-empty CSV file up to 512 KB.', 'اختر ملف CSV غير فارغ بحجم لا يتجاوز 512 كيلوبايت.'],
  INVALID_ENCODING: ['Save the file as UTF-8 CSV and upload it again.', 'احفظ الملف بصيغة CSV بترميز UTF-8 ثم حمّله مرة أخرى.'],
  INVALID_CSV: ['The file contains an invalid CSV field. Check commas and quotation marks.', 'يحتوي الملف على حقل CSV غير صالح. تحقق من الفواصل وعلامات الاقتباس.'],
  ROW_LIMIT: ['Include between 1 and 100 order rows after the header.', 'أدرج من صف واحد إلى 100 صف للطلبات بعد العناوين.'],
  INVALID_HEADER: ['Use the template headers. Check for missing, repeated or unrecognized columns.', 'استخدم عناوين القالب وتحقق من الأعمدة المفقودة والمكررة وغير المعروفة.'],
  WRONG_COLUMN_COUNT: ['This row has a different number of columns from the header.', 'عدد أعمدة هذا الصف مختلف عن عدد أعمدة العناوين.'],
  REQUIRED: ['Enter a value.', 'أدخل قيمة.'],
  UNKNOWN_CUSTOMER: ['Use an active customer code for this branch.', 'استخدم رمز عميل نشط في هذا الفرع.'],
  UNKNOWN_MASTER: ['Use an active master code of this type in the selected branch.', 'استخدم رمز بيانات أساسية نشطًا من هذا النوع في الفرع المحدد.'],
  INCOMPATIBLE_MASTERS: ['Check that the saved sites match the lane, the consignee belongs to the customer and delivery site, and the milestone template matches the service.', 'تحقق من تطابق المواقع المحفوظة مع المسار، ومن ارتباط المرسل إليه بالعميل وموقع التسليم، ومن تطابق قالب المراحل مع نوع الخدمة.'],
  INVALID_VALUE: ['Choose a supported code from the list.', 'اختر رمزاً معتمداً من القائمة.'],
  DELIVERY_BEFORE_PICKUP: ['Enter a deadline on or after pickup.', 'أدخل موعداً يوافق وقت الاستلام أو يليه.'],
  TOO_LONG: ['Shorten the value.', 'اختصر القيمة.'],
  NUMBER_OUT_OF_RANGE: ['Check the permitted range and decimal precision.', 'تحقق من النطاق المسموح وعدد المنازل العشرية.'],
  INVALID_NUMBER: ['Use digits and a decimal point, without separators or currency symbols.', 'استخدم أرقاماً ونقطة عشرية دون فواصل أو رموز للعملة.'],
  INVALID_DATE_TIME: ['Use YYYY-MM-DD HH:mm in the branch time zone.', 'استخدم التنسيق YYYY-MM-DD HH:mm بتوقيت الفرع.'],
  DUPLICATE_IN_FILE: ['Use each customer reference once per customer in the file.', 'استخدم كل مرجع مرة واحدة لكل عميل في الملف.'],
  ALREADY_EXISTS: ['An order already uses this reference for this customer.', 'يوجد طلب يستخدم هذا المرجع لهذا العميل بالفعل.'],
}

function downloadTemplate() {
  const url = URL.createObjectURL(new Blob(['\uFEFF', Object.keys(fields).join(','), '\r\n'], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = 'tmsOne.ai-order-import-template.csv'
  link.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export function TransportOrderImport({ base, locale, currency, customers, onClose, onCreated }: {
  base: string; locale: Locale; currency: string; customers: Resource[]; onClose: () => void
  onCreated: (orders: ImportedOrder[]) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const phrase = (key: string) => l(...(copy[key] ?? ['Check the file and try again.', 'تحقق من الملف وأعد المحاولة.']))
  const [file, setFile] = useState<File>()
  const [report, setReport] = useState<Review>()
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const masters = useMasterChoices(transportMasterUrl(base), importMasterKinds)
  const invalidRows = report?.rows.filter(row => row.issues.length).length ?? 0
  const ready = !!report?.rows.length && !invalidRows && !report.fileIssue
  const created = report?.created ?? []

  async function process(stage: 'review' | 'drafts') {
    if (busy || !file) return
    if (stage === 'review') setReport(undefined)
    setBusy(true)
    setError('')
    const payload = new FormData()
    payload.set('file', file)
    try {
      const result = await api<Review>(`${base}/orders/import/${stage}`, { method: 'POST', body: payload })
      setReport(result)
      if (result.created.length) onCreated(result.created)
    } catch (reason) {
      setError(errorText(reason, locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer wide busy={busy} title={l('Import customer orders', 'استيراد طلبات العملاء')}
    description={l('Review a UTF-8 CSV and create up to 100 draft orders for the selected branch.', 'راجع ملف CSV بترميز UTF-8 وأنشئ حتى 100 مسودة طلب للفرع المحدد.')}
    onClose={onClose}>
    <div className="order-import tr-stack">
      {!created.length && <>
        <form className="order-import__source" onSubmit={event => { event.preventDefault(); void process('review') }}>
          <label className="tr-field"><span>{l('Order CSV file', 'ملف CSV للطلبات')}</span>
            <input className="field" type="file" accept=".csv,text/csv" required disabled={busy} onChange={event => {
              setFile(event.target.files?.[0]); setReport(undefined); setError('')
            }} />
          </label>
          <div className="tr-actions">
            <button type="button" className="secondary" onClick={downloadTemplate}>{l('Download template', 'تنزيل القالب')}</button>
            <button type="submit" className="primary" disabled={!file || busy}>{l('Review file', 'مراجعة الملف')}</button>
          </div>
        </form>
        <details className="order-import__help">
          <summary>{l('File format and accepted codes', 'تنسيق الملف والرموز المعتمدة')}</summary>
          <p>{l('Use the first 12 template columns. The remaining columns are optional. Keep appointment values in YYYY-MM-DD HH:mm format using the branch time zone and enter rates in the branch currency.',
            'استخدم أول 12 عموداً من القالب. بقية الأعمدة اختيارية. أدخل المواعيد بتنسيق YYYY-MM-DD HH:mm حسب توقيت الفرع والأسعار بعملة الفرع.')}</p>
          <p>{l('Use up to three decimal places for quantity and weight, and two for rates. Use a unique customer reference for each order from that customer.',
            'استخدم حتى ثلاث منازل عشرية للكمية والوزن ومنزلتين للسعر، ومرجع عميل فريداً لكل طلب من ذلك العميل.')}</p>
          <p>{l('Use the optional master code columns to link saved records. A saved lane supplies both sites, a consignee supplies its delivery site, and a commodity supplies its name and default unit. Keep the original column headers.',
            'استخدم أعمدة الرموز الاختيارية لربط السجلات المحفوظة. يحدد المسار الموقعين، ويحدد المرسل إليه موقع التسليم، وتوفر السلعة اسمها ووحدتها الافتراضية. احتفظ بعناوين الأعمدة الأصلية.')}</p>
          <dl>
            {codeGroups.map(({ title, options }) => <div key={title[0]}>
              <dt>{l(...title)}</dt><dd><bdi>{options.map(item => item.value).join(', ')}</bdi></dd>
            </div>)}
          </dl>
          <SelectField searchable={locale} title={l('Look up a customer code for this branch', 'البحث عن رمز عميل في هذا الفرع')} defaultValue="">
            <option value="" disabled>{l('Choose a customer', 'اختر عميلاً')}</option>
            {customers.map(customer => <option key={customer.id} value={customer.id}>{customer.code} · {customer.name}</option>)}
          </SelectField>
          <div className="tr-grid">
            {masterGroups.map(group => <div key={group.kind}>
              <MasterPicker locale={locale} title={l(group.title[0], group.title[1])}
                items={masters.filter(record => record.kind === group.kind && record.active)} />
              <small className="tr-note"><bdi>{group.columns}</bdi></small>
            </div>)}
          </div>
        </details>
      </>}
      {busy && <p className="tr-note" role="status">{l('Checking the file…', 'جارٍ التحقق من الملف…')}</p>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      {report?.fileIssue && <p className="tr-error" role="alert">{phrase(report.fileIssue)}</p>}
      {created.length > 0 && <>
        <p className="tr-success" role="status">{l(`${formattedNumber(created.length, locale)} draft orders created.`, `تم إنشاء ${formattedNumber(created.length, locale)} مسودة طلب.`)}</p>
        <ul className="order-import__receipt">{created.map(order => <li key={order.id}><bdi>{order.reference}</bdi></li>)}</ul>
      </>}
      {!!report?.rows.length && !created.length && <>
        <p className={invalidRows ? 'tr-error' : 'tr-success'} role="status">{invalidRows
          ? l(`${formattedNumber(invalidRows, locale)} rows need changes. Correct the CSV and review it again.`, `يتطلب ${formattedNumber(invalidRows, locale)} من الصفوف تعديلات. صحّح الملف وراجعه مرة أخرى.`)
          : l(`${formattedNumber(report.rows.length, locale)} rows passed review and are ready to import as drafts.`, `اجتاز ${formattedNumber(report.rows.length, locale)} من الصفوف المراجعة ويمكن استيرادها كمسودات.`)}</p>
        <div className="table-scroll order-import__preview" tabIndex={0} aria-label={l('Order import review', 'مراجعة استيراد الطلبات')}><GridTable gridId="order-import-review">
          <thead><tr>{[l('Row', 'الصف'), l('Customer / reference', 'العميل / المرجع'), l('Route / pickup', 'المسار / الاستلام'),
            l('Rate', 'السعر'), l('Validation', 'التحقق')].map(title => <th key={title} scope="col">{title}</th>)}</tr></thead>
          <tbody>{report.rows.map(row => <tr key={row.row}>
            <td>{formattedNumber(row.row, locale)}</td>
            <td>{row.customerName ?? row.customerCode ?? '—'}{row.customerReference && <small className="tr-secondary"><bdi>{row.customerReference}</bdi></small>}</td>
            <td>{row.pickupLocation && row.deliveryLocation
              ? <><bdi>{row.pickupLocation}</bdi> {locale === 'ar' ? '←' : '→'} <bdi>{row.deliveryLocation}</bdi></>
              : row.pickupLocation ?? row.deliveryLocation ?? '—'}
              {row.pickupAt && <small className="tr-secondary"><bdi>{row.pickupAt.replace('T', ' ')}</bdi></small>}</td>
            <td>{row.rate == null ? '—' : money(row.rate, locale, currency)}</td>
            <td>{row.issues.length
              ? <ul>{row.issues.map(issue => <li key={`${issue.field}:${issue.code}`}>
                {issue.field && fields[issue.field] && <><strong>{l(...fields[issue.field])}</strong>{' · '}</>}{phrase(issue.code)}
              </li>)}</ul>
              : <span className="tr-status" data-status="AVAILABLE">{l('Ready', 'جاهز')}</span>}</td>
          </tr>)}</tbody>
        </GridTable></div>
      </>}
      <div className="tr-actions tr-submit">
        <button type="button" className={created.length ? 'primary' : 'secondary'} disabled={busy} onClick={onClose}>
          {created.length ? l('Done', 'تم') : l('Cancel', 'إلغاء')}
        </button>
        {ready && !created.length && <button className="primary" type="button" disabled={busy} onClick={() => void process('drafts')}>
          {l('Create draft orders', 'إنشاء مسودات الطلبات')}
        </button>}
      </div>
    </div>
  </EntryDrawer>
}
