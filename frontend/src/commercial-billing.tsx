import { GridTable } from './grid-table'
import { useEffect, useState, type ReactNode } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { CarrierInvoiceAuditResult } from './carrier-invoice-audit'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { TransactionPrintButton } from './transaction-print'
import { CommercialLoad, commercialDate, commercialUrl, hasCommercialPermission, type CommercialProps } from './commercial-shared'
import { Empty, Facts, Metrics, SelectField, TextField } from './transport-ui'
import { WorkspaceRegister } from './commercial-register'
import { displayTime, errorText, formattedNumber, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { AdjustInvoiceLine, DocumentAction, EditInvoiceDocumentType, InvoiceForm, RefreshInvoiceBillingDetails, SettlementForm } from './commercial-billing-forms'
import { InvoiceLineTax, InvoiceTaxBreakdown, taxRateText } from './commercial-billing-tax'
import { billingWord, matchesBilling } from './commercial-billing-model'
import { ProformasWorkspace } from './commercial-proformas'
import type { BillingEvent, BillingRegister, InvoiceDetail, InvoiceLine, InvoicePreview, SettlementDetail, SettlementRegister, Translate } from './commercial-billing-model'
import './commercial-billing.css'

type Props = CommercialProps & { page: 'billing' | 'settlements'; recordId?: string; orderId?: string; proformaId?: string;
  onOpenCarrierInvoice?: (id: string) => void }
type PageProps = Omit<Props,'page'>

export function CommercialBillingWorkspace({ page, ...props }: Props) {
  const key = props.tenantId + '/' + props.branchId + '/' + page
  return page === 'billing' ? <BillingWorkspace key={key} {...props} /> : <SettlementsWorkspace key={key} {...props} />
}

function useRegister<T,D>(root: string, detailRoot: string, initialId?: string) {
  const [data,setData] = useState<T | null>(null)
  const [detail,setDetail] = useState<D | null>(null)
  const [active,setActive] = useState(initialId ?? '')
  const [error,setError] = useState<unknown>(null)
  const [detailError,setDetailError] = useState<unknown>(null)
  const [revision,setRevision] = useState(0)
  useEffect(() => {
    if (initialId) {
      setActive(initialId)
      setDetail(null)
    }
  },[initialId])
  useEffect(() => {
    let current = true
    api<T>(root).then(next => { if (current) { setData(next); setError(null) } }).catch(failure => { if (current) setError(failure) })
    return () => { current = false }
  },[revision,root])
  useEffect(() => {
    if (!active) return
    let current = true
    setDetailError(null)
    api<D>(detailRoot + '/' + active).then(next => { if (current) setDetail(next) })
      .catch(failure => { if (current) { setDetail(null); setDetailError(failure) } })
    return () => { current = false }
  },[active,detailRoot,revision])
  function refresh() { setRevision(value => value + 1) }
  function open(id: string) { if (id !== active) { setActive(id); setDetail(null); setDetailError(null) } }
  function accept(id: string, next: D) { setActive(id); setDetail(next); refresh() }
  function close() { setActive(''); setDetail(null); setDetailError(null) }
  return { data,detail,error,detailError,active,open,accept,close,refresh }
}

function Table({ gridId, columns, children }: { gridId: string; columns: string[]; children: ReactNode }) {
  return <div className="table-wrap cb-table"><GridTable gridId={gridId}><thead><tr>
    {columns.map(column => <th scope="col" key={column}>{column}</th>)}
  </tr></thead><tbody>{children}</tbody></GridTable></div>
}

function Badge({ value, locale }: { value: string; locale: Locale }) {
  return <span className="tr-status cb-status" data-status={value}>{billingWord(value,locale)}</span>
}

function Workflow({ locale, events }: { locale: Locale; events: BillingEvent[] }) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  return <div className="cb-history"><h3>{l('Workflow history','سجل سير العمل')}</h3>
    {events.map((event,index) => <div key={event.occurredAt + index}>
      <b>{billingWord(event.action,locale)}</b><span>{event.actor} · {displayTime(event.occurredAt,locale)}</span>
      {event.notes && <p>{event.notes}</p>}
    </div>)}
  </div>
}

function Buttons({ actions, permissions, locale, onAction, settlement }: {
  actions: [string,string][]; permissions: string[]; locale: Locale; onAction: (value: string) => void; settlement?: boolean
}) {
  return <>{actions.filter(([,permission]) => hasCommercialPermission(permissions,permission)).map(([action]) =>
    <button type="button" key={action} className={['APPROVE','ISSUE','SETTLE'].includes(action) ? 'primary' : 'secondary'}
      data-settlement-action={settlement ? action : undefined} onClick={() => onAction(action)}>
      {billingWord(action === 'CREDIT' ? 'CREDIT_FULL' : action === 'VOID' ? 'VOID_ACTION' : action,locale)}
    </button>)}</>
}

function StatusFilter({ l, locale, status, setStatus, search, setSearch, values, refresh }: {
  l: Translate; locale: Locale; status: string; setStatus: (value: string) => void; search: string; setSearch: (value: string) => void
  values: string[]; refresh: () => void
}) {
  return <div className="tr-filters">
    <TextField title={l('Search records','البحث في السجلات')} type="search" value={search} onChange={event => setSearch(event.target.value)} />
    <SelectField title={l('Status','الحالة')} value={status} onChange={event => setStatus(event.target.value)}>
      <option value="">{l('All statuses','كل الحالات')}</option>
      {values.map(value => <option key={value} value={value}>{billingWord(value,locale)}</option>)}
    </SelectField>
    <button type="button" className="secondary" onClick={refresh}>{l('Refresh','تحديث')}</button>
  </div>
}

function BillingWorkspace(props: PageProps) {
  const { locale,permissions,recordId,orderId,proformaId } = props
  const l = (en: string, ar: string) => label(locale,en,ar)
  const base = commercialUrl(props) + '/billing'
  const register = useRegister<BillingRegister,InvoiceDetail>(base,base + '/invoices',recordId)
  const [search,setSearch] = useState('')
  const [status,setStatus] = useState('')
  const [section,setSection] = useState<'invoices' | 'proformas'>(proformaId ? 'proformas' : 'invoices')
  const [linkedProformaId,setLinkedProformaId] = useState(proformaId)
  const [creating,setCreating] = useState<{ orderId?: string } | null>(null)
  const [focused,setFocused] = useState(recordId ? '' : orderId ?? '')
  const [preview,setPreview] = useState<InvoicePreview | null>(null)
  const [previewError,setPreviewError] = useState<unknown>(null)
  const [action,setAction] = useState('')
  const [adjustment,setAdjustment] = useState<InvoiceLine | null>(null)
  const data = register.data
  const focusOrder = data?.delivered.find(order => order.orderId === focused)
  const invoice = register.detail?.invoice
  const hasTaxCategories = register.detail?.lines.some(line => !!line.taxCategoryCode)
  useEffect(() => {
    if (recordId || orderId) {
      setFocused(recordId ? '' : orderId ?? '')
      setSection('invoices')
    }
  },[recordId,orderId])
  useEffect(() => {
    setPreview(null); setPreviewError(null)
    if (!focusOrder?.proofReady) return
    let current = true
    api<InvoicePreview>(base + '/orders/' + focusOrder.orderId + '/preview')
      .then(next => { if (current) setPreview(next) })
      .catch(failure => { if (current) setPreviewError(failure) })
    return () => { current = false }
  },[base,focusOrder?.orderId,focusOrder?.proofReady])
  if (!data) return <CommercialLoad locale={locale} error={register.error} retry={register.refresh} />
  const canCreate = hasCommercialPermission(permissions,'create')
  const mayUpdate = hasCommercialPermission(permissions,'update')
  const mayExport = hasCommercialPermission(permissions,'export')
  const ready = data.delivered.filter(order => order.proofReady)
  const rows = data.invoices.filter(item => (!status || item.status === status) &&
    matchesBilling(search,item.reference,item.customerName,item.purchaseReference,item.sourceReference,item.exportReference))
  const actions: [string,string][] = []
  if (invoice?.status === 'DRAFT') actions.push(['APPROVE','approve'],['VOID','update'])
  if (invoice?.status === 'APPROVED') actions.push(['ISSUE','post'],['REOPEN','update'],['VOID','update'])
  if (invoice?.status === 'ISSUED' && invoice.documentType === 'INVOICE' && !invoice.creditReference) actions.push(['CREDIT','reverse'])
  if (invoice?.status === 'ISSUED' && !invoice.exportReference) actions.push(['LINK_EXPORT','export'])
  const amount = (number: number) => money(number,locale,data.currency)
  const date = (value: string | null) => value ? commercialDate(value,locale) : '—'
  function accept(next: InvoiceDetail) {
    register.accept(next.invoice.id,next); setCreating(null); setAction(''); setAdjustment(null)
    if (creating) setFocused('')
  }
  function start(order?: string) {
    setCreating({ orderId: order }); setAction(''); setAdjustment(null)
  }
  function showInvoices() {
    setLinkedProformaId(undefined)
    setSection('invoices')
  }
  const sections = <div className="tr-actions" role="group" aria-label={l('Billing sections','أقسام الفوترة')}>
    <button type="button" className={section==='invoices' ? 'primary' : 'secondary'} aria-pressed={section==='invoices'}
      onClick={showInvoices}>{l('Customer invoices','فواتير العملاء')}</button>
    <button type="button" className={section==='proformas' ? 'primary' : 'secondary'} aria-pressed={section==='proformas'}
      onClick={() => { register.close(); register.refresh(); setSection('proformas') }}>{l('Proforma invoices','الفواتير المبدئية')}</button>
  </div>
  if (section === 'proformas') return <div className="tr-workspace cb-workspace" lang={locale}>
    {sections}
    <ProformasWorkspace data={data} base={base + '/proformas'} locale={locale} permissions={permissions} initialId={linkedProformaId}
      onInvoice={next => { accept(next); showInvoices() }}
      onOpenInvoice={id => { register.open(id); showInvoices() }} />
  </div>
  return <div className="tr-workspace cb-workspace" lang={locale}>
    {sections}
    <Metrics entries={[
      {label:l('Ready for billing','جاهزة للفوترة'),value:ready.length},
      {label:l('Missing usable delivery proof','تفتقد إثبات تسليم صالح'),value:data.delivered.length - ready.length},
      {label:l('Drafts and approvals','المسودات والاعتمادات'),value:data.invoices.filter(item => ['DRAFT','APPROVED'].includes(item.status)).length},
      {label:l('Issued net total in register','الصافي الصادر في السجل'),value:amount(data.invoices.filter(item => item.status === 'ISSUED').reduce((sum,item) => sum + item.netAmount,0))},
    ]} />
    <WorkspaceRegister title={l('Customer invoices','فواتير العملاء')}
      actions={canCreate && <button type="button" className="primary" disabled={ready.length === 0} onClick={() => start()}>{l('Create invoice','إنشاء فاتورة')}</button>}>
      <StatusFilter l={l} locale={locale} status={status} setStatus={setStatus} search={search} setSearch={setSearch}
        values={['DRAFT','APPROVED','ISSUED','VOID']} refresh={register.refresh} />
      {register.error != null && <p className="tr-error" role="alert">{errorText(register.error,locale)}</p>}
      {rows.length ? <Table gridId="invoice-register" columns={[l('Document','المستند'),l('Customer','العميل'),l('Invoice date','تاريخ الفاتورة'),l('Net','الصافي'),
        l('Tax','الضريبة'),l('Total','الإجمالي'),l('Status','الحالة')]}>
        {rows.map(item => <tr key={item.id} className={register.active === item.id ? 'cb-active-row' : undefined}>
          <td><button type="button" className="text-button" onClick={() => { register.open(item.id); setAction(''); setAdjustment(null) }}>{item.reference}</button>
            <small>{billingWord(item.documentRegime === 'UAE_VAT' ? 'UAE_VAT_' + item.documentType : item.documentType,locale)}{item.creditReference ? ' · ' + l('Credited','تم إصدار الإشعار الدائن') : ''}</small></td>
          <td>{item.customerName}</td><td data-grid-value={item.invoiceOn}>{date(item.invoiceOn)}</td>
          <td data-grid-value={item.netAmount}>{amount(item.netAmount)}</td><td data-grid-value={item.taxAmount}>{amount(item.taxAmount)}</td>
          <td data-grid-value={item.totalAmount}>{amount(item.totalAmount)}</td><td><Badge locale={locale} value={item.status} /></td>
        </tr>)}
      </Table> : <Empty locale={locale}>{l('No customer invoices match this view.','لا توجد فواتير عملاء تطابق العرض.')}</Empty>}
    </WorkspaceRegister>
    {register.active && <EntryDrawer wide
      title={invoice ? invoice.reference + ' · ' + invoice.customerName : l('Invoice details','تفاصيل الفاتورة')}
      description={invoice ? billingWord(invoice.documentRegime === 'UAE_VAT' ? 'UAE_VAT_' + invoice.documentType : invoice.documentType,locale) + ' · ' + billingWord(invoice.status,locale) : undefined}
      onClose={() => { register.close(); setAction(''); setAdjustment(null) }}>
      {!invoice && <CommercialLoad locale={locale} error={register.detailError} retry={register.refresh} />}
      {invoice && register.detail && <>
        <div className="tr-actions">
          <RecordHistoryButton base={base} kind="INVOICE" id={invoice.id} title={invoice.reference} locale={locale} enabled={permissions.includes('audit.history')} />
          <Buttons actions={actions} permissions={permissions} locale={locale} onAction={next => { setCreating(null); setAdjustment(null); setAction(next) }} />
          {mayUpdate && invoice.status === 'DRAFT' && <>
            <button type="button" className="secondary" onClick={() => { setCreating(null); setAdjustment(null); setAction('BILLING') }}>
              {appText(locale,'Refresh billing details','تحديث بيانات الفوترة','Actualiser les coordonnées de facturation')}
            </button>
            <button type="button" className="secondary" onClick={() => { setCreating(null); setAdjustment(null); setAction('TAX') }}>
              {appText(locale,'Edit document type','تعديل نوع المستند','Modifier le type de document')}
            </button>
          </>}
          {mayExport && <TransactionPrintButton base={base} type={invoice.documentType === 'CREDIT' ? 'CREDIT_NOTE' : 'INVOICE'}
            id={invoice.id} locale={locale} caption={l('Print document', 'طباعة المستند')} reference={invoice.reference} />}
        </div>
        <Facts entries={[
          {label:l('Service date','تاريخ الخدمة'),value:date(invoice.serviceOn)},
          {label:l('Issue date','تاريخ الإصدار'),value:date(invoice.taxIssueOn ?? (invoice.status === 'ISSUED' ? invoice.invoiceOn : null))},
          {label:appText(locale,'Seller address / Tax ID','عنوان البائع / الرقم الضريبي','Adresse du vendeur / identifiant fiscal'),
            value:[invoice.sellerAddress,invoice.sellerTaxId].filter(Boolean).join(' · ') || null},
          {label:appText(locale,'Customer address / Tax ID','عنوان العميل / الرقم الضريبي','Adresse du client / identifiant fiscal'),
            value:[invoice.customerAddress,invoice.customerTaxId].filter(Boolean).join(' · ') || null},
          {label:l('Due date','تاريخ الاستحقاق'),value:date(invoice.dueOn)},
          {label:appText(locale,'Payment terms in days','شروط الدفع بالأيام','Délai de paiement (jours)'),
            value:invoice.paymentTermsDays == null ? null : formattedNumber(invoice.paymentTermsDays,locale)},
          {label:l('Purchase reference','مرجع الشراء'),value:invoice.purchaseReference},
          {label:l('Original invoice','الفاتورة الأصلية'),value:invoice.sourceReference},
          {label:l('Credit note','الإشعار الدائن'),value:invoice.creditReference},
          {label:l('Accounting handoff','التسليم للمحاسبة'),value:invoice.exportReference},
          {label:appText(locale,'Tax','الضريبة','Taxes') + (hasTaxCategories ? '' : ' (' + taxRateText(invoice.taxRate,locale) + ')'),
            value:money(invoice.taxAmount,locale,invoice.currency)},
          {label:l('Invoice total','إجمالي الفاتورة'),value:<strong>{amount(invoice.totalAmount)}</strong>},
        ]} />
        {(hasTaxCategories || invoice.documentRegime === 'CONFIGURED_TAX') &&
          <InvoiceTaxBreakdown components={register.detail.taxComponents} currency={invoice.currency} locale={locale} />}
        {invoice.notes && <p className="tr-note">{invoice.notes}</p>}
        <Table gridId="invoice-charges" columns={[l('Order / trip','الطلب / الرحلة'),l('Charge','الرسم'),l('Source','المصدر'),l('Expected net','الصافي المتوقع'),
          l('Invoiced net','الصافي المفوتر'),l('Tax','الضريبة'),l('Line review','مراجعة البند')]}>
          {register.detail.lines.map(line => <tr key={line.id}>
            <td>{line.orderReference}<small>{line.tripReference}</small>
              {line.podCondition && line.podCondition !== 'GOOD' && <Badge value={line.podCondition} locale={locale} />}</td>
            <td>{['ADDITIONAL_SERVICE','PROJECT_JOB'].includes(line.pricingSource) ? line.description : (locale==='ar'?line.chargeNameAr:line.chargeName) || billingWord(line.chargeCode,locale)}<small>{formattedNumber(line.quantity,locale)} × {amount(line.unitPrice)}</small></td>
            <td>{billingWord(line.pricingSource,locale)}<small>{line.contractCode ?? billingWord(line.pricingBasis,locale)}</small>
              {line.pricingWarning && <small>{billingWord(line.pricingWarning,locale)}</small>}</td>
            <td data-grid-value={line.expectedAmount}>{amount(line.expectedAmount)}</td>
            <td data-grid-value={line.netAmount}>{amount(line.netAmount)}</td>
            <td data-grid-value={line.taxAmount}><InvoiceLineTax line={line} currency={invoice.currency} locale={locale} /></td>
            <td>{line.adjustmentReason && <small>{line.adjustmentReason}</small>}
              {mayUpdate && invoice.status === 'DRAFT' && <button type="button" className="text-button" onClick={() => {
                setCreating(null); setAction(''); setAdjustment(line)
              }}>{l('Adjust','تعديل')}</button>}</td>
          </tr>)}
        </Table>
        <Workflow locale={locale} events={register.detail.events} />
      </>}
    </EntryDrawer>}
    <>
      {creating && <InvoiceForm key={creating.orderId ?? 'new'} initialOrder={creating.orderId} data={data} locale={locale}
        url={base + '/invoices'} cancel={() => setCreating(null)} save={accept} />}
      {invoice && action === 'TAX' && <EditInvoiceDocumentType key={invoice.id} invoice={invoice} locale={locale} countryCode={data.countryCode}
        url={base + '/invoices/' + invoice.id + '/tax-details'} cancel={() => setAction('')} save={accept} />}
      {invoice && action === 'BILLING' && <RefreshInvoiceBillingDetails key={invoice.id} locale={locale}
        url={base + '/invoices/' + invoice.id + '/refresh-billing-details'} cancel={() => setAction('')} save={accept} />}
      {invoice && action && action !== 'TAX' && action !== 'BILLING' && <DocumentAction<InvoiceDetail> key={action + invoice.id} action={action} locale={locale} countryCode={data.countryCode}
        url={base + '/invoices/' + invoice.id + '/actions'} cancel={() => setAction('')} save={accept}
        legacyInvoice={action === 'CREDIT' && invoice.documentRegime === 'LEGACY' ? invoice : undefined}
        noteRequired={action === 'APPROVE' && register.detail?.lines.some(line => line.podCondition != null && line.podCondition !== 'GOOD')} />}
      {invoice && adjustment && <AdjustInvoiceLine key={adjustment.id} line={adjustment} locale={locale}
        url={base + '/invoices/' + invoice.id + '/lines/' + adjustment.id} cancel={() => setAdjustment(null)} save={accept} />}
    </>
    <WorkspaceRegister title={l('Delivered orders waiting for billing','الطلبات المسلّمة بانتظار الفوترة')}
      text={l('Open a row to inspect delivery proof status and pricing before creating a draft.','افتح صفًا للتحقق من إثبات التسليم والتسعير قبل إنشاء المسودة.')}>
      {data.delivered.length ? <Table gridId="delivered-billing-candidates" columns={[l('Order','الطلب'),l('Customer','العميل'),l('Trip','الرحلة'),l('Delivered','تاريخ التسليم'),
        l('Delivery proof','إثبات التسليم'),l('Saved order price','سعر الطلب المسجل')]}>
        {data.delivered.map(order => <tr key={order.orderId} className={focused === order.orderId ? 'cb-active-row' : undefined}>
          <td><button type="button" className="text-button" onClick={() => setFocused(order.orderId)}>{order.orderReference}</button></td>
          <td>{order.customerName}</td><td>{order.tripReference}</td><td data-grid-value={order.serviceOn}>{date(order.serviceOn)}</td>
          <td>{order.proofReady ? <Badge value={order.podCondition ?? 'GOOD'} locale={locale} /> : l('Proof needed','يلزم إثبات التسليم')}</td>
          <td data-grid-value={order.orderRate}>{amount(order.orderRate)}</td>
        </tr>)}
      </Table> : <Empty locale={locale}>{l('Delivered orders appear here after delivery is recorded.','تظهر الطلبات المسلّمة هنا بعد تسجيل التسليم.')}</Empty>}
    </WorkspaceRegister>
    {focused && <EntryDrawer title={focusOrder?.orderReference ?? l('Delivered order','طلب مسلّم')} wide onClose={() => setFocused('')}>
        {focusOrder?.proofReady && canCreate && <div className="tr-actions">
          <button type="button" className="primary" onClick={() => start(focused)}>{l('Create draft from order','إنشاء مسودة من الطلب')}</button>
        </div>}
        {focusOrder ? <Facts entries={[
          {label:l('Customer','العميل'),value:focusOrder.customerName},
          {label:l('Trip','الرحلة'),value:focusOrder.tripReference},
          {label:l('Delivery proof','إثبات التسليم'),value:focusOrder.proofReady ? billingWord(focusOrder.podCondition ?? 'GOOD',locale) : l('Proof needed','يلزم إثبات التسليم')},
          {label:l('Ordered quantity','الكمية المطلوبة'),value:formattedNumber(focusOrder.orderQuantity,locale) + ' ' + focusOrder.unit},
          {label:l('Confirmed delivered quantity','كمية التسليم المؤكدة'),value:focusOrder.deliveredQuantity == null
            ? l('Quantity unavailable','الكمية غير متاحة') : formattedNumber(focusOrder.deliveredQuantity,locale) + ' ' + focusOrder.unit},
          {label:l('Lane','مسار النقل'),value:focusOrder.pickupLocation + ' → ' + focusOrder.deliveryLocation},
          {label:l('Expected net billing','صافي الفوترة المتوقع'),value:preview ? amount(preview.expectedNetAmount) : '—'},
          {label:appText(locale,'Estimated tax','الضريبة المقدرة','Taxes estimées'),
            value:preview?.expectedTaxAmount == null ? null : money(preview.expectedTaxAmount,locale,preview.currency)},
          {label:appText(locale,'Estimated total','الإجمالي المقدّر','Total estimé'),
            value:preview?.expectedTotalAmount == null ? null : money(preview.expectedTotalAmount,locale,preview.currency)},
        ]} /> : <Empty locale={locale}>{l('This order has no open item in the billing queue. Check the invoice register for issued or draft invoices.',
          'لا يوجد بند مفتوح لهذا الطلب في قائمة الفوترة. راجع سجل الفواتير للمسودات والفواتير الصادرة.')}</Empty>}
        {focusOrder?.proofReady && !preview && previewError == null && <p className="tr-note">{l('Loading rate preview…','جارٍ تحميل معاينة السعر…')}</p>}
        {previewError != null && <p className="tr-error" role="alert">{errorText(previewError,locale)}</p>}
        {preview && <InvoiceTaxBreakdown components={preview.taxComponents} currency={preview.currency} locale={locale} />}
        {preview && <Table gridId="draft-billing-preview" columns={[l('Charge','الرسم'),l('Source','المصدر'),l('Quantity','الكمية'),
          l('Net','الصافي'),appText(locale,'Tax','الضريبة','Taxes')]}>
          {preview.lines.map((line,index) => <tr key={line.chargeCode + index}>
            <td>{line.pricingSource === 'PROJECT_JOB' ? line.description : billingWord(line.chargeCode,locale)}</td><td>{billingWord(line.pricingSource,locale)}
              {line.pricingWarning && <small>{billingWord(line.pricingWarning,locale)}</small>}</td>
            <td data-grid-value={line.quantity}>{formattedNumber(line.quantity,locale)}</td><td data-grid-value={line.net}>{amount(line.net)}</td>
            <td data-grid-value={line.taxAmount}><InvoiceLineTax line={line} currency={preview.currency} locale={locale} /></td>
          </tr>)}
        </Table>}
    </EntryDrawer>}
  </div>
}

function SettlementsWorkspace(props: PageProps) {
  const { locale,permissions,recordId,onOpenCarrierInvoice } = props
  const l = (en: string, ar: string) => label(locale,en,ar)
  const base = commercialUrl(props) + '/settlements'
  const register = useRegister<SettlementRegister,SettlementDetail>(base,base,recordId)
  const [search,setSearch] = useState('')
  const [status,setStatus] = useState('')
  const [creating,setCreating] = useState(false)
  const [action,setAction] = useState('')
  const data = register.data
  const settlement = register.detail?.settlement
  const mainLegInvoice = settlement?.mainLegInvoiceId
  if (!data) return <CommercialLoad locale={locale} error={register.error} retry={register.refresh} />
  const amount = (number: number) => money(number,locale,data.currency)
  const mainLegLabel = (mode: 'RAIL' | 'WATER') => mode === 'RAIL'
    ? l('Rail leg','مرحلة النقل بالسكك الحديدية') : l('Water leg','مرحلة النقل المائي')
  const rows = data.settlements.filter(item => (!status || item.status === status) &&
    matchesBilling(search,item.reference,item.payeeName,item.tripReference,item.paymentReference,item.sourceReference,item.exportReference,
      item.shipmentReference ?? null,item.bookingReference ?? null,item.mainLegMode ? mainLegLabel(item.mainLegMode) : null))
  const actions: [string,string][] = []
  if (settlement?.status === 'DRAFT') actions.push(['APPROVE','approve'],['VOID','update'])
  if (settlement?.status === 'APPROVED') {
    actions.push(['SETTLE','post'])
    if (!settlement.exportReference) actions.push(['REOPEN','update'],['VOID','update'])
  }
  if (settlement && ['APPROVED','SETTLED'].includes(settlement.status) && !settlement.exportReference) actions.push(['LINK_EXPORT','export'])
  function accept(next: SettlementDetail) {
    setCreating(false); setAction(''); register.accept(next.settlement.id,next)
  }
  return <div className="tr-workspace cb-workspace" lang={locale}>
    <Metrics entries={[
      {label:l('Draft settlements','مسودات التسوية'),value:data.settlements.filter(item => item.status === 'DRAFT').length},
      {label:l('Approved driver amounts','المبالغ المعتمدة للسائقين'),value:amount(data.settlements.filter(item => item.status === 'APPROVED' && item.payeeType === 'DRIVER').reduce((sum,item) => sum + item.netAmount,0))},
      {label:l('Approved carrier amounts','المبالغ المعتمدة للناقلين'),value:amount(data.settlements.filter(item => item.status === 'APPROVED' && item.payeeType === 'CARRIER').reduce((sum,item) => sum + item.netAmount,0))},
      {label:l('Settlements with payment recorded','التسويات المسدّدة'),value:data.settlements.filter(item => item.status === 'SETTLED').length},
    ]} />
    <WorkspaceRegister title={l('Driver & carrier settlements','تسويات السائقين والناقلين')}
      actions={hasCommercialPermission(permissions,'create') && <button type="button" className="primary" disabled={!data.trips.length} onClick={() => {
        setCreating(true); setAction('')
      }}>{l('Create settlement','إنشاء تسوية')}</button>}>
      <StatusFilter l={l} locale={locale} status={status} setStatus={setStatus} search={search} setSearch={setSearch}
        values={['DRAFT','APPROVED','SETTLED','VOID']} refresh={register.refresh} />
      {register.error != null && <p className="tr-error" role="alert">{errorText(register.error,locale)}</p>}
      {rows.length ? <Table gridId="settlement-register" columns={[l('Settlement','التسوية'),l('Trip / shipment','الرحلة / الشحنة'),l('Payee','المستفيد'),
        l('Service / due date','تاريخ الخدمة / الاستحقاق'),l('Net payable','صافي المستحق'),l('Status','الحالة')]}>
        {rows.map(item => <tr key={item.id} className={register.active === item.id ? 'cb-active-row' : undefined}
          data-settlement-main-leg-mode={item.mainLegMode ?? undefined}>
          <td><button type="button" className="text-button" onClick={() => { register.open(item.id); setAction('') }}>{item.reference}</button></td>
          <td>{item.mainLegMode ? <><bdi>{item.shipmentReference}</bdi>
            <small>{mainLegLabel(item.mainLegMode)}{' · '}<bdi>{item.bookingReference}</bdi></small></>
            : <><bdi>{item.tripReference}</bdi><small><bdi>{item.vehicleCode}</bdi></small></>}</td>
          <td>{item.payeeName}<small>{billingWord(item.payeeType,locale)}</small></td>
          <td data-grid-value={item.serviceOn}>{commercialDate(item.serviceOn,locale)}{item.paymentDueOn && <small>{l('Due','الاستحقاق')} · {commercialDate(item.paymentDueOn,locale)}</small>}</td>
          <td data-grid-value={item.netAmount}>{amount(item.netAmount)}</td><td><Badge locale={locale} value={item.status} /></td>
        </tr>)}
      </Table> : <Empty locale={locale}>{data.trips.length ? l('No settlements match this view.','لا توجد تسويات تطابق العرض.') :
        l('Deliver or close a trip to make it available for settlement.','سلّم أو أغلق رحلة لإتاحتها للتسوية.')}</Empty>}
    </WorkspaceRegister>
    {register.active && <EntryDrawer wide
      title={settlement ? settlement.reference + ' · ' + settlement.payeeName : l('Settlement details','تفاصيل التسوية')}
      description={settlement ? billingWord(settlement.payeeType,locale) + ' · ' + billingWord(settlement.status,locale) : undefined}
      onClose={() => { register.close(); setAction('') }}>
      {!settlement && <CommercialLoad locale={locale} error={register.detailError} retry={register.refresh} />}
      {settlement && register.detail && <>
        <div className="tr-actions">
          <RecordHistoryButton base={base} kind="SETTLEMENT" id={settlement.id} title={settlement.reference} locale={locale} enabled={permissions.includes('audit.history')} />
          <Buttons settlement actions={actions} permissions={permissions} locale={locale} onAction={next => { setCreating(false); setAction(next) }} />
          {mainLegInvoice && onOpenCarrierInvoice && <button type="button" className="secondary"
            data-open-settlement-carrier-invoice onClick={() => onOpenCarrierInvoice(mainLegInvoice)}>{l('Open source invoice','افتح الفاتورة المصدر')}</button>}
          {hasCommercialPermission(permissions,'export') && <>
            <a className="secondary" href={base + '/' + settlement.id + '/export'} download>{l('Download CSV','تنزيل CSV')}</a>
            <TransactionPrintButton base={base} type="SETTLEMENT" id={settlement.id} locale={locale}
              caption={l('Print settlement', 'طباعة التسوية')} reference={settlement.reference} />
          </>}
        </div>
        {settlement.mainLegMode && <p className="tr-note" data-main-leg-settlement-status={settlement.status}>
          {l('Shipment costing already includes the main leg cost. Settlement approval and payment recording leave that cost unchanged.',
            'تتضمن تكاليف الشحنة بالفعل تكلفة المرحلة الرئيسية. يبقى مبلغ التكلفة كما هو عند اعتماد التسوية وتسجيل السداد.')}
        </p>}
        <Facts entries={[
          ...(settlement.mainLegMode ? [
            {label:l('Shipment reference','مرجع الشحنة'),value:<bdi>{settlement.shipmentReference}</bdi>},
            {label:l('Main leg','المرحلة الرئيسية'),value:mainLegLabel(settlement.mainLegMode)},
            {label:l('Booking reference','مرجع الحجز'),value:<bdi>{settlement.bookingReference}</bdi>},
          ] : [{label:l('Trip / vehicle','الرحلة / المركبة'),value:[settlement.tripReference,settlement.vehicleCode].filter(Boolean).join(' · ')}]),
          {label:l('Service date','تاريخ الخدمة'),value:commercialDate(settlement.serviceOn,locale)},
          {label:l('Payment due','استحقاق الدفع'),value:settlement.paymentDueOn && commercialDate(settlement.paymentDueOn,locale)},
          {label:l('Settlement cycle','دورة التسوية'),value:settlement.settlementCycle && billingWord(settlement.settlementCycle,locale)},
          {label:l('Pay basis','أساس الأجر'),value:billingWord(settlement.payBasis,locale)},
          {label:l('Driver split basis','أساس توزيع أجر السائق'),value:settlement.driverSplitBasis && billingWord(settlement.driverSplitBasis,locale)},
          {label:l('Carrier payable source','مصدر مستحق الناقل'),value:settlement.carrierRecoveryId ? l('Approved recovery','استرداد معتمد') : null},
          {label:l('Base pay','الأجر الأساسي'),value:formattedNumber(settlement.units,locale) + ' × ' + amount(settlement.unitRate) + ' = ' + amount(settlement.baseAmount)},
          {label:l('Allowances','البدلات'),value:amount(settlement.allowances)},
          {label:l('Deductions','الخصومات'),value:amount(settlement.deductions)},
          {label:l('Net payable','صافي المستحق'),value:<strong>{amount(settlement.netAmount)}</strong>},
          {label:settlement.mainLegMode ? l('Carrier invoice reference','مرجع فاتورة الناقل') : l('Supporting reference','المرجع الداعم'),
            value:settlement.sourceReference && <bdi>{settlement.sourceReference}</bdi>},
          {label:l('Payment reference','مرجع السداد'),value:settlement.paymentReference},
          {label:l('Accounting handoff','التسليم للمحاسبة'),value:settlement.exportReference},
        ]} />
        {settlement.notes && <p className="tr-note">{settlement.notes}</p>}
        {register.detail.carrierInvoiceAudit && <section className="carrier-invoice-audit">
          <h3>{l('Carrier invoice audit', 'تدقيق فاتورة الناقل')}</h3>
          <CarrierInvoiceAuditResult report={register.detail.carrierInvoiceAudit} locale={locale} />
        </section>}
        {register.detail.assignmentEvidence.length > 0 && <div className="cb-history">
          <h3>{l('Assignment evidence captured at drafting','أدلة التعيين المحفوظة عند إعداد المسودة')}</h3>
          {register.detail.assignmentEvidence.map((item,index) => <div key={item.role + index}>
            <b>{billingWord(item.role,locale)}</b><span>{item.vehicleCode}</span>
            {item.assignedFrom && <span>{l('From','من')} {displayTime(item.assignedFrom,locale)}</span>}
            {item.assignedUntil && <span>{l('Until','إلى')} {displayTime(item.assignedUntil,locale)}</span>}
            {item.reason && <p>{item.reason}</p>}
          </div>)}
        </div>}
        <Workflow locale={locale} events={register.detail.events} />
      </>}
    </EntryDrawer>}
    <>
      {creating && <SettlementForm data={data} locale={locale} url={base} cancel={() => setCreating(false)} save={accept} />}
      {settlement && action && <DocumentAction<SettlementDetail> key={action + settlement.id} action={action} locale={locale}
        url={base + '/' + settlement.id + '/actions'} cancel={() => setAction('')} save={accept}
        mainLegSettlement={Boolean(settlement.mainLegMode)} noteRequired={action === 'APPROVE' && Boolean(settlement.driverSplitBasis)} />}
    </>
  </div>
}
