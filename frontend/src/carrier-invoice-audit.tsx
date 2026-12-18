import { regionalDate } from './regional'
import { useId } from 'react'
import { chargeOptions } from './commercial-rates-model'
import { formatLocale, label, money, type Locale } from './transport-model'
import { TextField } from './transport-ui'
import './carrier-invoice-audit.css'

export type InvoiceCharge = { id: string; code: string; amount: string }
export type CarrierInvoiceAuditReport = {
  status: 'MATCHED' | 'REVIEW_REQUIRED'
  source: 'CONTRACT' | 'AWARD' | 'MAIN_LEG' | 'NONE'
  reference: string | null
  currency: string
  invoiceCurrency: string | null
  serviceDate: string | null
  acknowledged: boolean
  fingerprint: string
  checks: {
    code: string
    status: 'MATCH' | 'MISMATCH' | 'UNVERIFIED'
    expected: number | null
    invoiced: number | null
    reference: string | null
  }[]
}

const checkLabels: Record<string, [string, string]> = {
  BASE_AMOUNT: ['Base freight', 'أجرة النقل الأساسية'],
  FUEL_AMOUNT: ['Fuel surcharge', 'رسوم الوقود الإضافية'],
  ACCESSORIAL: ['Additional charge', 'رسوم إضافية'],
  ACCESSORIAL_BREAKDOWN: ['Additional charge breakdown', 'تفاصيل الرسوم الإضافية'],
  NET_AMOUNT: ['Net amount before tax', 'صافي المبلغ قبل الضريبة'],
  INVOICE_TOTAL: ['Invoice line total', 'مجموع بنود الفاتورة'],
  CURRENCY: ['Invoice currency', 'عملة الفاتورة'],
  SHIPMENT_REFERENCE: ['Shipment reference', 'مرجع الشحنة'],
  BOOKING_REFERENCE: ['Main-leg booking reference', 'مرجع حجز مرحلة النقل الرئيسية'],
  BOOKING_OPERATOR: ['Carrier on the booking', 'الناقل المسجّل في الحجز'],
  TERMINAL_RECEIPT: ['Origin terminal custody receipt', 'إيصال استلام العهدة في محطة الانطلاق'],
  TERMINAL_RELEASE: ['Destination terminal release', 'إيصال تسليم الشحنة في محطة الوصول'],
  LEG_ESTIMATE: ['Main-leg estimated cost', 'التكلفة المقدّرة لمرحلة النقل الرئيسية'],
  CONTRACT_MISSING: ['Effective carrier contract required', 'يلزم عقد ناقل ساري المفعول'],
  AWARD_AMOUNT: ['Trip award amount', 'مبلغ ترسية الرحلة'],
  AWARD_CURRENCY: ['Trip award currency', 'عملة ترسية الرحلة'],
  TRIP_REQUIRED: ['Delivered trip required', 'يلزم تحديد رحلة تم تسليمها'],
  CARRIER_REQUIRED: ['Carrier master required', 'يلزم تحديد سجل ناقل'],
  CARRIER_INACTIVE: ['Carrier is inactive', 'الناقل غير نشط'],
  CARRIER_AWARD: ['Carrier on the trip award', 'الناقل المعتمد في ترسية الرحلة'],
  CONTRACT_CURRENCY: ['Carrier contract currency', 'عملة عقد الناقل'],
  DUPLICATE_INVOICE: ['Invoice reference already used', 'مرجع الفاتورة مستخدم بالفعل'],
  POD: ['Signed proof of delivery on file', 'إثبات تسليم موقّع ومسجّل'],
  POD_REQUIRED: ['Trip has no order to verify', 'لا يوجد طلب في الرحلة للتحقق منه'],
  POD_MISSING: ['Missing proof of delivery', 'إثبات التسليم مفقود'],
  POD_UNSIGNED: ['Proof of delivery has no signature', 'إثبات التسليم بلا توقيع'],
  POD_EXCEPTION: ['Proof of delivery has an exception', 'يوجد استثناء في إثبات التسليم'],
}

const amountPattern = /^[0-9]{1,10}(?:\.[0-9]{1,2})?$/
const arabicDigits = '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹'
const normalizedAmount = (value: string) => value.trim()
  .replace(/[٠-٩۰-۹]/g, digit => String(arabicDigits.indexOf(digit) % 10)).replaceAll('٫', '.')

export function readInvoiceCharges(serialized: string | undefined): InvoiceCharge[] | undefined {
  if (!serialized?.trim()) return undefined
  try {
    const value: unknown = JSON.parse(serialized)
    if (!value || Array.isArray(value) || typeof value !== 'object') return undefined
    return Object.entries(value).map(([code, amount]) => ({ id: code, code, amount: String(amount) }))
  } catch { return undefined }
}

export function encodeInvoiceCharges(charges: InvoiceCharge[] | undefined):
  { value: string | undefined; problem?: never } | { value?: never; problem: 'DUPLICATE' | 'INCOMPLETE' } {
  if (charges === undefined) return { value: undefined }
  const amounts = new Map<string, string>()
  for (const line of charges) {
    const code = line.code.trim().toUpperCase()
    const amount = normalizedAmount(line.amount)
    if (!/^[A-Z0-9][A-Z0-9_.-]{0,39}$/.test(code) || !amountPattern.test(amount)) return { problem: 'INCOMPLETE' }
    if (amounts.has(code)) return { problem: 'DUPLICATE' }
    amounts.set(code, amount)
  }
  return { value: JSON.stringify(Object.fromEntries(amounts)) }
}

export function CarrierInvoiceAuditPanel({ locale, charges, editing, pending, auditing, report, problem, onCharges, onRun,
  canRun, canAcknowledge, acknowledged, onAcknowledge }: {
  locale: Locale
  charges: InvoiceCharge[] | undefined
  editing: boolean
  pending: boolean
  auditing: boolean
  report?: CarrierInvoiceAuditReport
  problem?: 'DUPLICATE' | 'INCOMPLETE'
  onCharges: (charges: InvoiceCharge[] | undefined) => void
  onRun: () => void
  canRun: boolean
  canAcknowledge: boolean
  acknowledged: boolean
  onAcknowledge: (value: boolean) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const listId = useId()
  const titleId = useId()
  const changeCharge = (id: string, change: Partial<Pick<InvoiceCharge, 'code' | 'amount'>>) =>
    onCharges(charges?.map(item => item.id === id ? { ...item, ...change } : item))
  const add = () => onCharges([...(charges ?? []), { id: crypto.randomUUID(), code: '', amount: '' }])
  return <section className="carrier-invoice-audit" aria-labelledby={titleId} aria-busy={auditing}>
    <h3 id={titleId}>{l('Carrier invoice audit', 'تدقيق فاتورة الناقل')}</h3>
    <div className="carrier-invoice-audit__charges">
      <h4>{l('Invoiced additional charges', 'الرسوم الإضافية في الفاتورة')}</h4>
      <datalist id={listId}>{chargeOptions.map(option => <option value={option.value} key={option.value}>{label(locale, option.en, option.ar)}</option>)}</datalist>
      {charges?.map((line, index) => <div key={line.id} className="carrier-invoice-audit__charge">
        <TextField title={l('Charge code', 'رمز الرسوم')} name="invoiceChargeCode" value={line.code} list={listId}
          dir="ltr" maxLength={40} disabled={!editing || pending} onChange={event => changeCharge(line.id, { code: event.target.value })} />
        <TextField title={l('Invoiced amount', 'المبلغ في الفاتورة')} name="invoiceChargeAmount" value={line.amount}
          dir="ltr" inputMode="decimal" maxLength={16} disabled={!editing || pending}
          onChange={event => changeCharge(line.id, { amount: event.target.value })} />
        {editing && <button type="button" className="secondary" disabled={pending}
          aria-label={l('Remove charge', 'إزالة الرسوم') + ' ' + (index + 1)}
          onClick={() => onCharges(charges.length === 1 ? undefined : charges.filter(item => item.id !== line.id))}>
          {l('Remove', 'إزالة')}
        </button>}
      </div>)}
      {!charges?.length && <p className="tr-note">
        {charges ? l('No additional charges confirmed.', 'تم تأكيد عدم وجود رسوم إضافية.')
          : l('Enter the charge codes and amounts shown on the invoice, or confirm it has no additional charges.',
            'أدخل رموز الرسوم والمبالغ الواردة في الفاتورة، أو أكّد عدم وجود رسوم إضافية.')}
      </p>}
      {editing && <div className="tr-actions">
        <button type="button" className="small-button" data-add-carrier-charge disabled={pending || (charges?.length ?? 0) >= 40}
          onClick={add}>{l('Add charge', 'إضافة رسوم')}</button>
        {charges === undefined && <button type="button" className="small-button" data-confirm-no-carrier-charges disabled={pending}
          onClick={() => onCharges([])}>{l('Confirm no additional charges', 'تأكيد عدم وجود رسوم إضافية')}</button>}
        {charges?.length === 0 && <button type="button" className="small-button" disabled={pending}
          onClick={() => onCharges(undefined)}>{l('Clear confirmation', 'مسح التأكيد')}</button>}
      </div>}
      {problem && <p className="tr-error" role="status">{problem === 'DUPLICATE'
        ? l('Enter each charge code once.', 'أدخل كل رمز رسوم مرة واحدة.')
        : l('Enter a valid charge code and an amount with up to two decimals for every line.',
          'أدخل رمز رسوم صالحًا ومبلغًا بمنزلتين عشريتين كحدّ أقصى لكل بند.')}</p>}
    </div>
    {editing && <div className="tr-actions">
      <button type="button" className="secondary" data-run-carrier-audit disabled={!canRun || pending || Boolean(problem)}
        onClick={onRun}>{auditing ? l('Running audit…', 'جارٍ تدقيق الفاتورة…') : l('Run invoice audit', 'تشغيل تدقيق الفاتورة')}</button>
    </div>}
    {report && <CarrierInvoiceAuditResult locale={locale} report={report} />}
    {report?.status === 'REVIEW_REQUIRED' && canAcknowledge && <label className="tr-check carrier-invoice-audit__acknowledge">
      <input type="checkbox" data-acknowledge-carrier-audit disabled={pending} checked={acknowledged}
        onChange={event => onAcknowledge(event.target.checked)} />
      {l('I reviewed the audit findings and want to create a draft for manual finance approval.',
        'راجعت نتائج التدقيق وأرغب في إنشاء مسودة لاعتمادها يدويًا من القسم المالي.')}
    </label>}
  </section>
}

export function CarrierInvoiceAuditResult({ locale, report }: { locale: Locale; report: CarrierInvoiceAuditReport }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const date = report.serviceDate && regionalDate(formatLocale(locale), { dateStyle: 'medium', timeZone: 'UTC' })
    .format(new Date(report.serviceDate + 'T00:00:00Z'))
  return <div className="carrier-invoice-audit__result" data-carrier-audit-result={report.status}>
      <div className="tr-actions"><strong role="status">{report.status === 'MATCHED'
        ? l('Matched', 'مطابق') : l('Review required', 'تتطلب المراجعة')}</strong>
        {report.reference && <span>{report.source === 'CONTRACT' ? l('Carrier contract', 'عقد الناقل')
          : report.source === 'MAIN_LEG' ? l('Main-leg booking', 'حجز مرحلة النقل الرئيسية')
          : l('Trip award', 'ترسية الرحلة')} {' · '}<bdi>{report.reference}</bdi></span>}
        {date && <span>{l('Service date', 'تاريخ الخدمة')} {' · '}{date}</span>}
        {report.acknowledged && <span>{l('Findings acknowledged at intake', 'أُقرّت النتائج عند استلام المستند')}</span>}
      </div>
      <div className="table-scroll">
        <table>
          <thead><tr><th scope="col">{l('Check', 'الفحص')}</th><th scope="col">{l('Expected', 'المتوقع')}</th>
            <th scope="col">{l('Invoiced', 'في الفاتورة')}</th><th scope="col">{l('Result', 'النتيجة')}</th></tr></thead>
          <tbody>{report.checks.map((check, index) => <tr key={`${check.code}:${check.reference ?? index}`} data-audit-check={check.code}>
            <th scope="row">{checkLabels[check.code] ? l(...checkLabels[check.code]) : <bdi>{check.code}</bdi>}
              {check.reference && <small><bdi>{check.reference}</bdi></small>}</th>
            <td><bdi>{money(check.expected, locale, report.currency)}</bdi></td>
            <td><bdi>{money(check.invoiced, locale, report.invoiceCurrency ?? report.currency)}</bdi></td>
            <td><span className="carrier-invoice-audit__status" data-audit-status={check.status}>{check.status === 'MATCH'
              ? l('Match', 'مطابق') : check.status === 'MISMATCH' ? l('Mismatch', 'غير مطابق') : l('Unverified', 'لم يتم التحقق')}</span></td>
          </tr>)}</tbody>
        </table>
      </div>
    </div>
}
