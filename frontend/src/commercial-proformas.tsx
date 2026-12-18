import { useEffect, useRef, useState, type FormEvent } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { InvoiceForm } from './commercial-billing-forms'
import type { BillingRegister, InvoiceDetail, InvoiceTaxComponent } from './commercial-billing-model'
import { InvoiceLineTax } from './commercial-billing-tax'
import { WorkspaceRegister } from './commercial-register'
import { commercialDate, hasCommercialPermission, updateCommercial } from './commercial-shared'
import { EntryDrawer } from './entry-drawer'
import { GridTable } from './grid-table'
import { Empty, Facts, SelectField, TextField } from './transport-ui'
import { documentLocale, errorText, formattedNumber, label, money, type Locale } from './transport-model'

type Proforma = {
  id: string; reference: string; header: string | null; customerName: string; currency: string
  documentOn: string; totalAmount: number; netAmount: number; taxAmount: number
  status: 'OPEN' | 'CONVERTED' | 'CANCELLED'; invoiceId: string | null; invoiceReference: string | null
  cancelledReason: string | null
}
type QuotedLine = {
  order: string; job: string; project: string; deliveryOrder: string; container: string; material: string
  line: { description: string; net: number; orderId: string; chargeCode: string }
  tax?: { categoryCode: string; categoryName: string; categoryNameAr?: string | null; components: InvoiceTaxComponent[] }
}
type Detail = { proforma: Proforma; lines: QuotedLine[]; billing?: {
  paymentTermsDays: number
  profile: { sellerAddress: string | null; sellerTaxId: string | null; customerAddress: string | null; customerTaxId: string | null }
} | null }

export function ProformasWorkspace({ data, base, locale, permissions, initialId, onInvoice, onOpenInvoice }: {
  data: BillingRegister; base: string; locale: Locale; permissions: string[]
  initialId?: string
  onInvoice: (document: InvoiceDetail) => void; onOpenInvoice: (id: string) => void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [rows, setRows] = useState<Proforma[] | null>(null)
  const [detail, setDetail] = useState<Detail | null>(null)
  const [create, setCreate] = useState(false)
  const [status, setStatus] = useState('')
  const [query, setQuery] = useState('')
  const [error, setError] = useState<unknown>(null)
  const [linkError, setLinkError] = useState<unknown>(null)
  const [busy, setBusy] = useState(false)
  const [revision, setRevision] = useState(0)
  const [action, setAction] = useState<'convert' | 'cancel' | null>(null)
  const [layout, setLayout] = useState('detail')
  const linkedId = useRef(initialId)
  const canCreate = hasCommercialPermission(permissions,'create')
  const canUpdate = hasCommercialPermission(permissions,'update')
  const canExport = hasCommercialPermission(permissions,'export')
  const state = (value: string) => value === 'OPEN' ? l('Open','مفتوحة') : value === 'CONVERTED' ? l('Converted','محولة') : l('Cancelled','ملغاة')
  useEffect(() => {
    const controller = new AbortController()
    api<Proforma[]>(base, { signal: controller.signal }).then(next => {
      setRows(next); setError(null)
    }).catch(failure => { if (!controller.signal.aborted) setError(failure) })
    return () => controller.abort()
  }, [base, revision])

  useEffect(() => {
    const id = linkedId.current
    if (!id) return
    const controller = new AbortController()
    setBusy(true)
    void api<Detail>(base + '/' + id, { signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) setDetail(result) })
      .catch(failure => { if (!controller.signal.aborted) setLinkError(failure) })
      .finally(() => { if (!controller.signal.aborted) { linkedId.current = undefined; setBusy(false) } })
    return () => controller.abort()
  }, [base])

  async function open(id: string) {
    setBusy(true); setError(null); setLinkError(null)
    try { setDetail(await api<Detail>(base + '/' + id)); setLayout('detail'); setAction(null) }
    catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }
  async function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!detail || !action || busy) return
    const reason = new FormData(event.currentTarget).get('reason')
    const url = base + '/' + detail.proforma.id + '/' + action
    setBusy(true); setError(null)
    try {
      if (action === 'convert') {
        onInvoice(await updateCommercial<InvoiceDetail>(url,'POST',{}))
      } else {
        setDetail(await updateCommercial<Detail>(url,'POST',{ reason }))
        setRevision(value => value+1)
      }
      setAction(null)
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }
  const matches = rows?.filter(row => (!status || status===row.status) && [row.reference,row.header,row.customerName,row.invoiceReference]
    .some(value => value?.toLocaleLowerCase(locale).includes(query.trim().toLocaleLowerCase(locale)))) ?? []
  const record = detail?.proforma
  const showLineTax = detail?.lines.some(row => row.tax)
  return <>
    <WorkspaceRegister title={l('Proforma invoices','الفواتير المبدئية')} actions={canCreate &&
      <button type="button" className="primary" disabled={busy || !data.delivered.some(order => order.proofReady)}
        onClick={() => { setError(null); setCreate(true) }}>{l('Create proforma','إنشاء فاتورة مبدئية')}</button>}>
      <div className="tr-filters">
        <TextField title={l('Search proformas','البحث في الفواتير المبدئية')} type="search" value={query} onChange={event => setQuery(event.target.value)} />
        <SelectField title={l('Status','الحالة')} value={status} onChange={event => setStatus(event.target.value)}>
          <option value="">{l('All statuses','كل الحالات')}</option>
          {['OPEN','CONVERTED','CANCELLED'].map(value => <option key={value} value={value}>{state(value)}</option>)}
        </SelectField>
      </div>
      {error != null && !record && <p className="tr-error" role="alert">{errorText(error,locale)}</p>}
      {linkError != null && !record && <p className="tr-error" role="alert">{errorText(linkError,locale)}</p>}
      {matches.length ? <div className="table-wrap"><GridTable gridId="proforma-register"><thead><tr>
        {[l('Reference','المرجع'),l('Customer','العميل'),l('Date','التاريخ'),l('Total','الإجمالي'),l('Status','الحالة'),l('Invoice','الفاتورة')]
          .map(column => <th key={column}>{column}</th>)}
      </tr></thead><tbody>{matches.map(row => <tr key={row.id}>
        <td><button type="button" className="text-button" disabled={busy} onClick={() => void open(row.id)}>{row.reference}</button></td>
        <td>{row.customerName}</td><td data-grid-value={row.documentOn}>{commercialDate(row.documentOn,locale)}</td>
        <td data-grid-value={row.totalAmount}>{money(row.totalAmount,locale,row.currency)}</td>
        <td>{state(row.status)}</td><td>{row.invoiceReference ?? '—'}</td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{rows ? l('No proformas match this view.','لا توجد فواتير مبدئية تطابق هذا العرض.')
        : l('Loading proformas…','جارٍ تحميل الفواتير المبدئية…')}</Empty>}
    </WorkspaceRegister>
    {create && <InvoiceForm<Detail> proforma data={data} locale={locale} url={base} cancel={() => setCreate(false)} save={next => {
      setCreate(false); setDetail(next); setLayout('detail'); setRevision(value => value+1)
    }} />}
    {record && detail && <EntryDrawer wide title={record.reference + ' · ' + record.customerName} busy={busy}
      onClose={() => { setDetail(null); setAction(null); setError(null) }}>
      <Facts entries={[
        {label:l('Status','الحالة'),value:state(record.status)},
        {label:l('Date','التاريخ'),value:commercialDate(record.documentOn,locale)},
        {label:l('Header','العنوان'),value:record.header},
        ...(detail.billing ? [
          {label:appText(locale,'Payment terms in days','شروط الدفع بالأيام','Délai de paiement (jours)'),
            value:formattedNumber(detail.billing.paymentTermsDays,locale)},
          {label:appText(locale,'Seller address / Tax ID','عنوان البائع / الرقم الضريبي','Adresse du vendeur / identifiant fiscal'),
            value:[detail.billing.profile.sellerAddress,detail.billing.profile.sellerTaxId].filter(Boolean).join(' · ') || null},
          {label:appText(locale,'Customer address / Tax ID','عنوان العميل / الرقم الضريبي','Adresse du client / identifiant fiscal'),
            value:[detail.billing.profile.customerAddress,detail.billing.profile.customerTaxId].filter(Boolean).join(' · ') || null},
        ] : []),
        {label:l('Net','الصافي'),value:money(record.netAmount,locale,record.currency)},
        {label:l('Estimated tax','الضريبة المقدرة'),value:money(record.taxAmount,locale,record.currency)},
        {label:l('Total','الإجمالي'),value:money(record.totalAmount,locale,record.currency)},
      ]} />
      {record.cancelledReason && <p>{record.cancelledReason}</p>}
      <div className="table-wrap"><GridTable gridId="proforma-lines"><thead><tr>
        {[l('Order','الطلب'),l('Project and job','المشروع والعمل'),l('DO and container','أمر التسليم والحاوية'),
          l('Material','المادة'),l('Item','البند'),l('Net','الصافي'),
          ...(showLineTax ? [appText(locale,'Tax','الضريبة','Taxes')] : [])].map(column => <th key={column}>{column}</th>)}
      </tr></thead><tbody>{detail.lines.map((row,index) => <tr key={row.line.orderId + index}>
        <td>{row.order}</td><td>{[row.project,row.job].filter(Boolean).join(' · ') || '—'}</td>
        <td>{[row.deliveryOrder,row.container].filter(Boolean).join(' · ') || '—'}</td>
        <td>{row.material}</td><td>{row.line.description}</td><td data-grid-value={row.line.net}>{money(row.line.net,locale,record.currency)}</td>
        {showLineTax && <td>{row.tax ? <InvoiceLineTax currency={record.currency} locale={locale} line={{
          taxCategoryCode: row.tax.categoryCode, taxCategoryName: row.tax.categoryName, taxCategoryNameAr: row.tax.categoryNameAr,
          taxAmount: row.tax.components.reduce((sum, component) => sum + component.amount, 0), taxComponents: row.tax.components,
        }} /> : '—'}</td>}
      </tr>)}</tbody></GridTable></div>
      {canExport && <div className="tr-filters">
        <SelectField title={l('PDF layout','تخطيط PDF')} value={layout} onChange={event => setLayout(event.target.value)}>
          <option value="detail">{l('Detailed','تفصيلي')}</option>
          <option value="summary">{l('Summary','ملخص')}</option>
          <option value="material">{l('By material','حسب المادة')}</option>
        </SelectField>
        <a className="secondary" href={base + '/' + record.id + '/pdf?locale=' + documentLocale(locale) + '&layout=' + layout}>{l('Download PDF','تنزيل PDF')}</a>
      </div>}
      <div className="tr-actions">
        {record.status === 'OPEN' && canCreate && <button type="button" className="primary" disabled={busy} onClick={() => setAction('convert')}>{l('Convert to invoice draft','تحويل إلى مسودة فاتورة')}</button>}
        {record.status === 'OPEN' && canUpdate && <button type="button" className="secondary" disabled={busy} onClick={() => setAction('cancel')}>{l('Cancel proforma','إلغاء الفاتورة المبدئية')}</button>}
        {record.invoiceId && <button type="button" className="secondary" onClick={() => onOpenInvoice(record.invoiceId!)}>{l('Open customer invoice','فتح فاتورة العميل')}</button>}
      </div>
      {action && <form onSubmit={apply} className="tr-form">
        {action === 'cancel' ? <TextField title={l('Cancellation reason','سبب الإلغاء')} name="reason" maxLength={500} required />
          : <p className="tr-note tr-wide">{l('The selected deliveries and pricing will be checked before saving an invoice draft.',
            'سيتم التحقق من الطلبات المسلّمة والتسعير قبل حفظ مسودة الفاتورة.')}</p>}
        <div className="tr-actions tr-wide">
          <button type="submit" className="primary" disabled={busy}>{l('Confirm','تأكيد')}</button>
          <button type="button" className="secondary" disabled={busy} onClick={() => setAction(null)}>{l('Back','رجوع')}</button>
        </div>
      </form>}
      {error != null && <p className="tr-error" role="alert">{errorText(error,locale)}</p>}
    </EntryDrawer>}
  </>
}
