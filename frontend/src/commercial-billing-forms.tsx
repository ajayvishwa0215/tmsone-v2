import { workspaceCountry } from './regional'
import { useEffect, useState, type FormEvent, type ReactNode } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { Amount, updateCommercial } from './commercial-shared'
import { EntryDrawer } from './entry-drawer'
import { MasterPicker } from './master-data-picker'
import { Empty, SelectField, TextArea, TextField } from './transport-ui'
import { displayTime, errorText, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { billingWord, formText } from './commercial-billing-model'
import type { Billable, BillingRegister, ChargeInput, DraftInvoicePreview, Invoice, InvoiceDetail, InvoiceLine, SettlementDetail, SettlementPayees, SettlementRegister, Translate } from './commercial-billing-model'
import { InvoiceDraftTaxPreview } from './commercial-billing-tax'

function taxIdentity(form: FormData) {
  return {
    regime: formText(form,'regime'), customerRegistered: form.get('customerRegistered') === 'yes',
    sellerTaxId: formText(form,'sellerTaxId'), customerTaxId: formText(form,'customerTaxId'),
    sellerAddress: formText(form,'sellerAddress'), customerAddress: formText(form,'customerAddress'),
  }
}

type InvoiceRegime = Exclude<Invoice['documentRegime'], 'LEGACY'>

function initialRegime(uae: boolean, defaultTax: number, invoice?: Invoice, sellerTaxId?: string): InvoiceRegime {
  if (invoice && invoice.documentRegime !== 'LEGACY') return invoice.documentRegime
  if (!uae) return 'CONFIGURED_TAX'
  return defaultTax || sellerTaxId || invoice?.sellerTaxId ? 'UAE_VAT' : 'COMMERCIAL'
}

function DocumentTypeField({ locale, invoice, uae, defaultTax, regime, onChange }: {
  locale: Locale; invoice?: Invoice; uae: boolean; defaultTax: number; regime: InvoiceRegime; onChange: (regime: InvoiceRegime) => void
}) {
  const t = (en: string, ar: string, fr: string) => appText(locale,en,ar,fr)
  return <SelectField title={t('Document type','نوع المستند','Type de document')} name="regime" required value={regime}
    onChange={event => onChange(event.target.value as InvoiceRegime)}>
    {(uae || invoice?.documentRegime === 'UAE_VAT') &&
      <option value="UAE_VAT">{t('UAE VAT tax invoice','فاتورة ضريبية إماراتية','Facture avec TVA des Émirats arabes unis')}</option>}
    {(!uae || invoice?.documentRegime === 'CONFIGURED_TAX') && <option value="CONFIGURED_TAX">
      {t('Invoice with configured taxes','فاتورة بالضرائب المُعدّة','Facture avec taxes configurées')}
    </option>}
    <option value="COMMERCIAL" disabled={Boolean(invoice && (defaultTax !== 0 || invoice.taxAmount))}>
      {t('Commercial invoice without tax','فاتورة تجارية دون ضريبة','Facture commerciale hors taxes')}
    </option>
  </SelectField>
}

function TaxFields({ locale, invoice, draft, defaultTax, countryCode }: {
  locale: Locale; invoice?: Invoice; defaultTax: number; countryCode?: string
  draft?: { customer?: Billable; sellerAddress?: string; sellerTaxId?: string }
}) {
  const t = (en: string, ar: string, fr: string) => appText(locale,en,ar,fr)
  const uae = (countryCode || workspaceCountry()) === 'AE'
  const [regime,setRegime] = useState(() => initialRegime(uae,defaultTax,invoice,draft?.sellerTaxId))
  const [registered,setRegistered] = useState(invoice?.customerRegistered ?? Boolean(invoice?.customerTaxId))
  const vat = regime === 'UAE_VAT'
  const configured = regime === 'CONFIGURED_TAX'
  const customerRegistered = draft ? Boolean(draft.customer?.trn?.trim()) : registered
  const registrationLabel = t('Customer tax registration','التسجيل الضريبي للعميل','Immatriculation fiscale du client')
  const registeredLabel = t('Registered','مسجل','Immatriculé')
  const unregisteredLabel = t('Unregistered','غير مسجل','Non immatriculé')
  const missing = draft ? t('Not set','غير محدد','Non renseigné') : undefined
  return <>
    <DocumentTypeField locale={locale} invoice={invoice} uae={uae} defaultTax={defaultTax} regime={regime} onChange={setRegime} />
    {draft && (configured
      ? <TextField title={t('Fallback tax rate (%)','معدل الضريبة الاحتياطي (٪)','Taux fiscal par défaut (%)')}
        name="taxRate" key={regime} type="number" min={0} max={100} step={0.0001} defaultValue={defaultTax} required />
      : <SelectField title={t('VAT rate','نسبة ضريبة القيمة المضافة','Taux de TVA')} name="taxRate" key={regime}
        defaultValue={vat && defaultTax !== 0 && defaultTax !== 5 ? '' : vat && defaultTax === 5 ? '5' : '0'} required>
        {vat && <option value="" disabled>{t('Choose a VAT rate','اختر معدل ضريبة القيمة المضافة','Choisir un taux de TVA')}</option>}
        {vat && <option value="5">{t('5% standard-rated','%5 النسبة الأساسية','Taux normal de 5 %')}</option>}
        <option value="0">{vat ? t('0% zero-rated','%0 النسبة الصفرية','Taux zéro de 0 %') : t('No tax','دون ضريبة','Sans taxe')}</option>
      </SelectField>)}
    {draft && (configured || vat) && <p className="tr-note tr-wide">{t(
      'Charge codes with a linked tax category use its component rates. The invoice rate applies to other charges.',
      'تستخدم رموز الرسوم المرتبطة بفئة ضريبية نسب مكوّنات تلك الفئة. يسري معدل الفاتورة على الرسوم الأخرى.',
      'Les codes de frais liés à une catégorie fiscale utilisent ses taux. Le taux de la facture s’applique aux autres frais.',
    )}</p>}
    <div className="tr-grid tr-wide cb-addresses">
      <TextArea title={t('Seller registered address','العنوان المسجل للبائع','Adresse enregistrée du vendeur')}
        name="sellerAddress" maxLength={500} required={vat && !draft} readOnly={Boolean(draft)} placeholder={missing}
        value={draft ? draft.sellerAddress ?? '' : undefined} defaultValue={draft ? undefined : invoice?.sellerAddress ?? ''} />
      <TextArea title={t('Customer billing address','عنوان فوترة العميل','Adresse de facturation du client')}
        name="customerAddress" maxLength={500} required={vat && registered && !draft} readOnly={Boolean(draft)} placeholder={missing}
        value={draft ? draft.customer?.billingAddress ?? '' : undefined} defaultValue={draft ? undefined : invoice?.customerAddress ?? ''} />
    </div>
    {(vat || configured) && <>
      <TextField title={vat ? t('Seller TRN · 15 digits','رقم التسجيل الضريبي للبائع · 15 رقمًا','Numéro fiscal du vendeur · 15 chiffres')
        : t('Seller tax ID','رقم التعريف الضريبي للبائع','Identifiant fiscal du vendeur')} name="sellerTaxId"
        dir="ltr" inputMode={vat ? 'numeric' : undefined} pattern={vat ? '[0-9]{15}' : undefined} maxLength={vat ? 15 : 40}
        required={vat && !draft} readOnly={Boolean(draft)} placeholder={missing}
        value={draft ? draft.sellerTaxId ?? '' : undefined} defaultValue={draft ? undefined : invoice?.sellerTaxId ?? ''} />
      {draft ? <TextField title={registrationLabel} name="customerRegistered" readOnly
        value={draft.customer ? (customerRegistered ? registeredLabel : unregisteredLabel) : ''} />
        : <SelectField title={registrationLabel} name="customerRegistered"
          value={registered ? 'yes' : 'no'} onChange={event => setRegistered(event.target.value === 'yes')}>
          <option value="no">{unregisteredLabel}</option><option value="yes">{registeredLabel}</option>
        </SelectField>}
      {customerRegistered && <TextField title={vat ? t('Customer TRN · 15 digits','رقم التسجيل الضريبي للعميل · 15 رقمًا','Numéro fiscal du client · 15 chiffres')
        : t('Customer tax ID','رقم التعريف الضريبي للعميل','Identifiant fiscal du client')} name="customerTaxId"
        dir="ltr" inputMode={vat ? 'numeric' : undefined} pattern={vat ? '[0-9]{15}' : undefined} maxLength={vat ? 15 : 40}
        required={!draft} readOnly={Boolean(draft)}
        value={draft ? draft.customer?.trn ?? '' : undefined} defaultValue={draft ? undefined : invoice?.customerTaxId ?? ''} />}
    </>}
    {draft && <p className="tr-note tr-wide">{t(
      'Update seller details in Organisation Settings. Update the customer’s billing address and tax registration in Customer Master.',
      'حدّث بيانات البائع في إعدادات المؤسسة. حدّث عنوان الفوترة والتسجيل الضريبي للعميل في البيانات الرئيسية للعملاء.',
      'Modifiez les coordonnées du vendeur dans les paramètres de l’organisation. Modifiez l’adresse de facturation et l’immatriculation fiscale dans la fiche client.',
    )}</p>}
  </>
}

function FormButtons({ l, busy, cancel, submit, disabled = false }: {
  l: Translate; busy: boolean; cancel: () => void; submit: string; disabled?: boolean
}) {
  return <div className="entry-actions">
    <button className="secondary" type="button" onClick={cancel} disabled={busy}>{l('Cancel','إلغاء')}</button>
    <button className="primary" type="submit" disabled={busy || disabled}>{busy ? l('Saving…','جارٍ الحفظ…') : submit}</button>
  </div>
}

function Editor<T>({ title, locale, cancel, save, method = 'POST', url, body, submit, children, disabled, preview }: {
  title: string; locale: Locale; url: string; method?: 'POST' | 'PUT'; body: (form: FormData) => object
  submit: string; cancel: () => void; save: (details: T) => void; children: ReactNode; disabled?: boolean
  preview?: { url: string; key: string; body: (form: FormData) => object }
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [busy, setBusy] = useState(false)
  const [previewing, setPreviewing] = useState(false)
  const [revision, setRevision] = useState(0)
  const [previewResult, setPreviewResult] = useState<{ context: string; data: DraftInvoicePreview }>()
  const [error, setError] = useState<unknown>(null)
  const context = preview ? preview.key + '/' + revision : ''
  async function handle(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || previewing || disabled) return
    setBusy(true); setError(null)
    try { save(await updateCommercial<T>(url, method, body(new FormData(event.currentTarget)))) }
    catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }
  async function review(form: HTMLFormElement | null) {
    if (!preview || !form?.reportValidity()) return
    setPreviewing(true); setPreviewResult(undefined); setError(null)
    try {
      const data = await updateCommercial<DraftInvoicePreview>(preview.url, 'POST', preview.body(new FormData(form)))
      setPreviewResult({ context, data })
    } catch (failure) { setError(failure) }
    finally { setPreviewing(false) }
  }
  return <EntryDrawer title={title} onClose={cancel} busy={busy || previewing}>
    <form onSubmit={handle} onChange={preview ? () => setRevision(value => value + 1) : undefined}>
    <div className="tr-form">
      {children}
      {preview && <div className="tr-wide"><button className="secondary" type="button" disabled={busy || previewing || disabled}
        onClick={event => void review(event.currentTarget.form)}>
        {previewing ? appText(locale,'Calculating tax…','جارٍ حساب الضريبة…','Calcul des taxes…')
          : appText(locale,'Preview invoice totals','معاينة إجماليات الفاتورة','Aperçu des totaux de la facture')}
      </button></div>}
      {previewResult && previewResult.context === context &&
        <InvoiceDraftTaxPreview data={previewResult.data} currency={previewResult.data.currency} locale={locale} />}
      {error != null && <p className="tr-error tr-wide" role="alert">{errorText(error, locale)}</p>}
    </div>
    <FormButtons l={l} busy={busy} cancel={cancel} submit={submit} disabled={disabled || previewing} />
  </form></EntryDrawer>
}

export function InvoiceForm<T = InvoiceDetail>({ data, locale, url, initialOrder, cancel, save, proforma = false }: {
  data: BillingRegister; locale: Locale; url: string; initialOrder?: string; cancel: () => void; save: (detail: T) => void
  proforma?: boolean
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const orders = data.delivered.filter(order => order.proofReady)
  const initial = orders.find(order => order.orderId === initialOrder)
  const customers = [...new Map(orders.map(order => [order.customerId, order.customerName]))]
  const [customerId,setCustomer] = useState(initial?.customerId ?? '')
  const [orderIds,setOrders] = useState<string[]>(initial ? [initial.orderId] : [])
  const [charges,setCharges] = useState<(ChargeInput & { key: number })[]>([])
  const [nextCharge,setNextCharge] = useState(0)
  const [clientToken] = useState(() => crypto.randomUUID())
  const [project,setProject] = useState('')
  const [from,setFrom] = useState('')
  const [to,setTo] = useState('')
  const eligible = orders.filter(order => order.customerId === customerId)
  const projects = [...new Map(eligible.filter(order => order.projectId)
    .map(order => [order.projectId!, [order.projectReference,order.projectName].filter(Boolean).join(' · ')]))]
  const visible = eligible.filter(order => (!project || order.projectId === project)
    && (!from || (order.serviceOn ?? '') >= from) && (!to || (order.serviceOn ?? '') <= to))
  const customer = eligible[0]
  const latestDelivery = orders.filter(order => orderIds.includes(order.orderId)).map(order => order.serviceOn ?? '').sort().at(-1)
  const canAdd = orderIds.length > 0 && charges.length < 100 && data.chargeCodes.length>0
  function changeOrder(orderId: string, checked: boolean) {
    setOrders(list => checked ? [...list, orderId] : list.filter(value => value !== orderId))
    if (!checked) setCharges(list => list.filter(item => item.orderId !== orderId))
  }
  function setCharge(key: number, field: keyof ChargeInput, value: string) {
    setCharges(rows => rows.map(item => item.key === key ? { ...item, [field]: value } : item))
  }
  function invoiceInput(form: FormData) {
    return {
      orderIds, invoiceDate: formText(form,'invoiceDate'),
      taxRate: Number(form.get('taxRate')), taxIdentity: { regime: formText(form,'regime') },
      purchaseReference: formText(form,'purchaseReference'), notes: formText(form,'notes'),
      charges: charges.map(({ orderId,chargeCode,description,amount }) => ({ orderId,chargeCode,description,amount: Number(amount) })),
    }
  }
  return <Editor<T> title={proforma ? l('Create proforma invoice','إنشاء فاتورة مبدئية') : l('Create invoice draft','إنشاء مسودة فاتورة')} url={url} locale={locale} cancel={cancel}
    save={save} disabled={orderIds.length === 0}
    preview={{ url: url.replace(/\/(?:invoices|proformas)$/, '/invoices/preview'), key: JSON.stringify([orderIds, charges]), body: invoiceInput }}
    submit={proforma ? l('Save proforma','حفظ الفاتورة المبدئية') : l('Save invoice draft','حفظ مسودة الفاتورة')} body={form => {
      const invoice = invoiceInput(form)
      return proforma ? { clientToken, header: formText(form,'invoiceHeader'), invoice } : invoice
    }}>
    <h3 className="entry-section">{l('Customer and delivered orders','العميل والطلبات المسلّمة')}</h3>
    <SelectField searchable={locale} title={l('Customer','العميل')} value={customerId} required onChange={event => {
      setCustomer(event.target.value); setProject(''); setOrders([]); setCharges([])
    }}><option value="">{l('Choose a customer','اختر العميل')}</option>
      {customers.map(([id,name]) => <option key={id} value={id}>{name}</option>)}
    </SelectField>
    {proforma && <TextField title={l('Invoice header','عنوان الفاتورة')} name="invoiceHeader" maxLength={180} />}
    <SelectField searchable={locale} title={l('Project','المشروع')} value={project} onChange={event => setProject(event.target.value)}>
      <option value="">{l('All projects and orders','كل المشاريع والطلبات')}</option>
      {projects.map(([id,name]) => <option key={id} value={id}>{name}</option>)}
    </SelectField>
    <TextField title={l('Service date from','تاريخ الخدمة من')} type="date" value={from} max={to || undefined} onChange={event => setFrom(event.target.value)} />
    <TextField title={l('Service date to','تاريخ الخدمة إلى')} type="date" value={to} min={from || undefined} onChange={event => setTo(event.target.value)} />
    <fieldset className="tr-wide cb-choices"><legend>{l('Delivered orders with proof','الطلبات المسلّمة بإثبات')}</legend>
      <div className="tr-actions">
        <button type="button" className="secondary" disabled={!visible.length || orderIds.length>=50}
          onClick={() => setOrders(current => [...new Set([...current,...visible.map(order => order.orderId)])].slice(0,50))}>{l('Add visible orders','إضافة الطلبات الظاهرة')}</button>
        <button type="button" className="secondary" disabled={!orderIds.length}
          onClick={() => { setOrders([]); setCharges([]) }}>{l('Clear selection','مسح التحديد')}</button>
        <span>{l('Selected','المحدد')} {orderIds.length}</span>
      </div>
      {visible.length ? visible.map(order => <label key={order.orderId}><input type="checkbox" checked={orderIds.includes(order.orderId)}
        disabled={!orderIds.includes(order.orderId) && orderIds.length >= 50} onChange={event => changeOrder(order.orderId,event.target.checked)} />
        <span><b>{order.orderReference}</b> · {order.tripReference} · {order.pickupLocation} → {order.deliveryLocation}<small>{[order.projectReference,order.jobReference,order.deliveryOrderReference,order.containerCode,order.serviceOn,billingWord(order.podCondition ?? '',locale)].filter(Boolean).join(' · ')}</small></span>
      </label>) : <Empty locale={locale}>{customerId ? l('No eligible orders match the selected filters.','لا توجد طلبات مؤهلة تطابق التصفية.') : l('Choose a customer to see eligible orders.','اختر العميل لعرض الطلبات المؤهلة.')}</Empty>}
    </fieldset>
    <h3 className="entry-section">{appText(locale,'Invoice terms','شروط الفاتورة','Conditions de facturation')}</h3>
    <TextField title={l('Invoice date','تاريخ الفاتورة')} name="invoiceDate" type="date" defaultValue={data.businessDate}
      min={latestDelivery || undefined} max={data.businessDate} required />
    <TextField title={appText(locale,'Payment terms in days','شروط الدفع بالأيام','Délai de paiement en jours')}
      name="paymentTermsDays" type="number" value={customer?.creditTermsDays ?? data.paymentTermsDays ?? ''} readOnly />
    <p className="tr-note tr-wide">{appText(locale,
      'Payment terms come from Customer Master. The branch default applies when the customer has no terms set.',
      'تُجلب شروط الدفع من بيانات العميل الرئيسية. عند عدم تحديدها للعميل تُستخدم الشروط الافتراضية للفرع.',
      'Le délai de paiement provient de la fiche client. Le délai par défaut de l’agence s’applique si la fiche ne le précise pas.',
    )}</p>
    <TextField title={l('Purchase or booking reference','مرجع الشراء أو الحجز')} name="purchaseReference" maxLength={120} />
    <h3 className="entry-section">{appText(locale,'Tax details','البيانات الضريبية','Informations fiscales')}</h3>
    <TaxFields key={customerId} locale={locale} defaultTax={data.taxRate} countryCode={data.countryCode}
      draft={{ customer, sellerAddress: data.sellerAddress, sellerTaxId: data.sellerTaxId }} />
    <h3 className="entry-section">{l('Additional charges and notes','الرسوم الإضافية والملاحظات')}</h3>
    <div className="tr-note tr-wide">{l('Contract and saved-order prices are copied into the draft. Record additional billable services here and review final amounts on the saved invoice.',
      'تُنسخ أسعار العقد والطلب إلى المسودة. أضف الخدمات الإضافية القابلة للفوترة هنا وراجع المبالغ في الفاتورة المحفوظة.')}</div>
    {charges.map((charge, index) => <fieldset className="tr-wide cb-choices cb-extra" key={charge.key}>
      <legend>{l('Additional billable service','خدمة إضافية قابلة للفوترة')} {index + 1}</legend>
      <div className="tr-form">
        <SelectField searchable={locale} title={l('Order','الطلب')} value={charge.orderId} required onChange={event => setCharge(charge.key,'orderId',event.target.value)}>
          {eligible.filter(order => orderIds.includes(order.orderId)).map(order => <option key={order.orderId} value={order.orderId}>{order.orderReference}</option>)}
        </SelectField>
        <SelectField searchable={locale} title={l('Charge type','نوع الرسم')} value={charge.chargeCode} onChange={event => setCharge(charge.key,'chargeCode',event.target.value)}>
          {data.chargeCodes.map(code => <option key={code.code} value={code.code}>
            {[code.code, locale==='ar' ? code.nameAr || code.name : code.name, code.taxCategoryCode].filter(Boolean).join(' · ')}
          </option>)}
        </SelectField>
        <TextField title={l('Service details or reference','تفاصيل الخدمة أو مرجعها')} value={charge.description} maxLength={240} required
          onChange={event => setCharge(charge.key,'description',event.target.value)} />
        <TextField title={l('Charge excluding tax','المبلغ دون الضريبة')} value={charge.amount} min="0.01" max="999999999999.99" step="0.01" type="number" required
          onChange={event => setCharge(charge.key,'amount',event.target.value)} />
        <button type="button" className="secondary" onClick={() => setCharges(rows => rows.filter(row => row.key !== charge.key))}>
          {l('Remove charge','إزالة الرسم')}</button>
      </div>
    </fieldset>)}
    <div className="tr-wide"><button type="button" className="secondary" disabled={!canAdd} onClick={() => {
      const selected=data.chargeCodes.find(code => code.code==='WAITING') ?? data.chargeCodes[0]
      setCharges(rows => [...rows,{ key: nextCharge, orderId: orderIds[0], chargeCode: selected.code, description:'', amount:'' }])
      setNextCharge(nextCharge + 1)
    }}>{l('Add billable service','إضافة خدمة قابلة للفوترة')}</button></div>
    <TextArea title={l('Invoice notes','ملاحظات الفاتورة')} name="notes" maxLength={2000} />
  </Editor>
}

export function AdjustInvoiceLine({ line, url, locale, cancel, save }: {
  line: InvoiceLine; url: string; locale: Locale; cancel: () => void; save: (detail: InvoiceDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  return <Editor<InvoiceDetail> method="PUT" title={l('Adjust invoice line','تعديل بند الفاتورة') + ' · ' + line.orderReference} locale={locale}
    url={url} cancel={cancel} save={save} submit={l('Save adjustment','حفظ التعديل')}
    body={form => ({ netAmount: Number(form.get('netAmount')), reason: formText(form,'reason') })}>
    <TextField title={l('Charge excluding tax','المبلغ دون الضريبة')} name="netAmount" type="number" defaultValue={line.netAmount}
      min="0" max="999999999999.99" step="0.01" required />
    <TextArea title={l('Reason for the adjustment','سبب التعديل')} name="reason" maxLength={500} required />
  </Editor>
}

export function RefreshInvoiceBillingDetails({ locale, url, cancel, save }: {
  locale: Locale; url: string; cancel: () => void; save: (detail: InvoiceDetail) => void
}) {
  const title = appText(locale,'Refresh billing details','تحديث بيانات الفوترة','Actualiser les données de facturation')
  return <Editor<InvoiceDetail> title={title} locale={locale} url={url} cancel={cancel} save={save} submit={title} body={() => ({})}>
    <p className="tr-note tr-wide">{appText(locale,
      'Use the current payment terms, addresses and tax registration details from Customer Master and Organisation Settings for this draft.',
      'استخدم شروط الدفع والعناوين وبيانات التسجيل الضريبي الحالية من بيانات العميل الرئيسية وإعدادات المؤسسة لهذه المسودة.',
      'Utilisez pour ce brouillon les conditions de paiement, adresses et données fiscales actuelles de la fiche client et des paramètres de l’organisation.',
    )}</p>
  </Editor>
}

export function EditInvoiceDocumentType({ invoice, locale, countryCode, url, cancel, save }: {
  invoice: Invoice; locale: Locale; countryCode?: string; url: string; cancel: () => void; save: (detail: InvoiceDetail) => void
}) {
  const uae = (countryCode || workspaceCountry()) === 'AE'
  const [regime,setRegime] = useState(() => initialRegime(uae,invoice.taxRate,invoice))
  return <Editor<InvoiceDetail> method="PUT" title={appText(locale,'Change document type','تغيير نوع المستند','Modifier le type de document')}
    locale={locale} url={url} cancel={cancel} save={save} submit={appText(locale,'Save document type','حفظ نوع المستند','Enregistrer le type de document')}
    body={() => ({ regime })}>
    <DocumentTypeField locale={locale} invoice={invoice} uae={uae} defaultTax={invoice.taxRate} regime={regime} onChange={setRegime} />
  </Editor>
}

export function DocumentAction<T>({ action, locale, url, cancel, save, noteRequired, legacyInvoice, countryCode, mainLegSettlement }: {
  action: string; locale: Locale; url: string; cancel: () => void; save: (details: T) => void; noteRequired?: boolean
  legacyInvoice?: Invoice; countryCode?: string; mainLegSettlement?: boolean
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const display = billingWord(action === 'CREDIT' ? 'CREDIT_FULL' : action === 'VOID' ? 'VOID_ACTION' : action,locale)
  const referenceRequired = action === 'LINK_EXPORT' || action === 'SETTLE'
  return <Editor<T> title={display} locale={locale} url={url} cancel={cancel} save={save} submit={display}
    body={form => ({ action, notes: formText(form,'notes'), reference: formText(form,'reference'),
      taxIdentity: legacyInvoice ? taxIdentity(form) : undefined })}>
    {action === 'CREDIT' && <p className="tr-note tr-wide">{l('A full credit note reverses every invoice line and releases the orders for rebilling.',
      'يعكس الإشعار الدائن الكامل كل بنود الفاتورة ويتيح إعادة فوترة الطلبات.')}</p>}
    {action === 'ISSUE' && <p className="tr-note tr-wide">{l('Issuing locks the invoice and includes its net lines in profitability.',
      'يؤدي الإصدار إلى قفل الفاتورة وإدراج صافي بنودها في الربحية.')}</p>}
    {action === 'SETTLE' && <p className="tr-note tr-wide">{l('Record payment that was processed outside tmsOne.ai.', 'سجّل دفعة تمت معالجتها خارج tmsOne.ai.')}</p>}
    {mainLegSettlement && (action === 'APPROVE' || action === 'SETTLE') && <p className="tr-note tr-wide" data-main-leg-payment-note>
      {l('Shipment costing retains the main leg cost that was already recorded.', 'تحتفظ تكاليف الشحنة بتكلفة المرحلة الرئيسية المسجلة مسبقاً.')}
    </p>}
    {legacyInvoice && <TaxFields locale={locale} invoice={legacyInvoice} defaultTax={legacyInvoice.taxRate} countryCode={countryCode} />}
    {referenceRequired && <TextField title={action === 'SETTLE' ? l('Payment reference','مرجع السداد') : l('Handoff reference','مرجع التسليم')}
      name="reference" required maxLength={120} />}
    <TextArea title={l('Decision note','ملاحظة القرار')} name="notes" required={noteRequired || action === 'VOID' || action === 'CREDIT'} maxLength={1000} />
  </Editor>
}

export function SettlementForm({ data, locale, url, cancel, save }: {
  data: SettlementRegister; locale: Locale; url: string; cancel: () => void; save: (detail: SettlementDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [tripId,setTrip] = useState('')
  const [payeeType,setPayeeType] = useState('DRIVER')
  const [driverId,setDriver] = useState('')
  const [vehicleId,setVehicle] = useState('')
  const [carrierId,setCarrier] = useState('')
  const [recoveryId,setRecovery] = useState('')
  const [split,setSplit] = useState('')
  const [basis,setBasis] = useState('PER_TRIP')
  const [units,setUnits] = useState('1')
  const [rate,setRate] = useState('')
  const [allowances,setAllowances] = useState('0')
  const [deductions,setDeductions] = useState('0')
  const [payees,setPayees] = useState<SettlementPayees>()
  const [payeeError,setPayeeError] = useState<unknown>()
  const [reload,setReload] = useState(0)
  const metered = ['PER_KM','HOURLY','PER_DAY']
  const trip = data.trips.find(option => option.id === tripId)
  const person = payees?.drivers.find(item => item.id === driverId)
  const recovery = payees?.recoveries.find(item => item.id === recoveryId)
  const isDriver = payeeType === 'DRIVER'
  const needsSplit = isDriver && Boolean(payees?.splitRequired)
  const fixed = ['PER_TRIP','SALARY','FIXED'].includes(basis)
  const vehicles = [...new Map(person?.assignments.filter(item => item.vehicleId).map(item => [item.vehicleId!,item.vehicleCode ?? item.vehicleId!]) ?? [])]
  const base = Math.round((Number(units) * Number(rate) + Number.EPSILON) * 100) / 100
  const editableCarrier = !trip?.awardedCarrierName && !recovery
  const needsCarrierChoice = !isDriver && editableCarrier && !payees?.recoveryRequired
  const statusTag = (at: string) => displayTime(at,locale)

  useEffect(() => {
    if (!tripId) return
    let active = true
    api<SettlementPayees>(url + '/trips/' + tripId + '/payees')
      .then(next => { if (active) setPayees(next) })
      .catch(error => { if (active) setPayeeError(error) })
    return () => { active = false }
  },[tripId,url,reload])

  function chooseBasis(next: string) {
    setUnits(metered.includes(next) ? '' : '1')
    setBasis(next)
  }

  function selectDriver(id: string) {
    const choice = payees?.drivers.find(item => item.id === id)
    const ids = new Set(choice?.assignments.map(item => item.vehicleId).filter(Boolean))
    setDriver(id); setVehicle(ids.size === 1 ? [...ids][0] ?? '' : '')
    if (needsSplit) {
      setSplit('ALLOCATED_FIXED'); chooseBasis('FIXED'); setRate('')
    } else {
      const next = choice?.payBasis ?? 'PER_TRIP'
      chooseBasis(next)
      const fallback = id === trip?.driverId ? trip?.estimatedDriverPay : null
      const defaultRate = choice?.payRate ?? (next === 'PER_TRIP' ? fallback : null)
      setRate(next === 'SALARY' || defaultRate == null ? '' : String(defaultRate))
    }
  }

  function selectRecovery(id: string) {
    const choice = payees?.recoveries.find(item => item.id === id)
    setRecovery(id); setCarrier(''); chooseBasis('FIXED'); setAllowances('0'); setDeductions('0')
    setRate(choice ? String(choice.carrierPayable) : trip?.awardedCarrierRate == null ? '' : String(trip.awardedCarrierRate))
  }

  return <Editor<SettlementDetail> title={l('Create settlement draft','إنشاء مسودة تسوية')} locale={locale} url={url} cancel={cancel}
    save={save} submit={l('Save settlement draft','حفظ مسودة التسوية')}
    disabled={!trip || !payees || (isDriver && !driverId) || (isDriver && vehicles.length > 1 && !vehicleId)
      || (!isDriver && payees.recoveryRequired && !recovery) || (needsCarrierChoice && !carrierId)}
    body={form => ({ tripId,payeeType,driverId: isDriver ? driverId : null,payeeName: formText(form,'payeeName'),payBasis: basis,
      carrierId: needsCarrierChoice ? carrierId : null,
      driverSplitBasis: needsSplit ? split : null,costVehicleId: isDriver && vehicleId ? vehicleId : null,
      carrierRecoveryId: !isDriver && recoveryId ? recoveryId : null,
      units: Number(units),unitRate: Number(rate),allowances: Number(allowances),deductions: Number(deductions),
      sourceReference: formText(form,'sourceReference'),notes: formText(form,'notes') })}>
    <h3 className="entry-section">{l('Trip and payee','الرحلة والمستفيد')}</h3>
    <SelectField searchable={locale} title={l('Delivered or closed trip','رحلة مسلّمة أو مغلقة')} value={tripId} required onChange={event => {
      const selected = data.trips.find(item => item.id === event.target.value)
      setTrip(event.target.value); setPayees(undefined); setPayeeError(null); setDriver('');setVehicle('');setSplit('');setRecovery('');setCarrier('')
      setRate(!isDriver && selected?.awardedCarrierRate != null ? String(selected.awardedCarrierRate) : '')
      chooseBasis(isDriver ? 'PER_TRIP' : 'FIXED')
    }}><option value="">{l('Choose trip','اختر الرحلة')}</option>
      {data.trips.map(item => <option key={item.id} value={item.id}>{item.reference} · {item.vehicleCode ?? '—'} · {item.serviceOn}</option>)}
    </SelectField>
    <SelectField title={l('Payee type','نوع المستفيد')} value={payeeType} onChange={event => {
      const type = event.target.value
      setPayeeType(type);setDriver('');setVehicle('');setSplit('');setRecovery('');setCarrier('');setAllowances('0');setDeductions('0')
      setRate(type === 'CARRIER' && trip?.awardedCarrierRate != null ? String(trip.awardedCarrierRate) : '')
      chooseBasis(type === 'DRIVER' ? 'PER_TRIP' : 'FIXED')
    }}><option value="DRIVER">{billingWord('DRIVER',locale)}</option><option value="CARRIER">{billingWord('CARRIER',locale)}</option></SelectField>
    {trip && !payees && <div className="tr-note tr-wide">
      {payeeError ? <>
        <p role="alert">{errorText(payeeError,locale)}</p>
        <button className="secondary" type="button" onClick={() => { setPayeeError(null);setReload(n => n+1) }}>{l('Retry payees','إعادة تحميل المستفيدين')}</button>
      </> : l('Loading assignment history…','جارٍ تحميل سجل التعيين…')}
    </div>}
    {isDriver ? <>
      <SelectField searchable={locale} title={l('Eligible driver or helper','السائق أو المساعد المؤهل')} value={driverId} required disabled={!payees}
        onChange={event => selectDriver(event.target.value)}>
        <option value="">{l('Choose person','اختر الشخص')}</option>
        {payees?.drivers.map(item => <option key={item.id} value={item.id} disabled={item.reserved}>
          {item.name} · {[...new Set(item.assignments.map(assignment => billingWord(assignment.role,locale)))].join(' / ')}
          {item.reserved ? ' · ' + l('Active settlement exists','توجد تسوية نشطة') : ''}
        </option>)}
      </SelectField>
      {person && <div className="tr-note tr-wide">
        <strong>{l('Assignment evidence','أدلة التعيين')}</strong>
        {person.assignments.map((item,index) => <p key={item.role + index}>
          {billingWord(item.role,locale)}{item.vehicleCode ? ' · ' + item.vehicleCode : ''}
          {item.assignedFrom ? ' · ' + l('From','من') + ' ' + statusTag(item.assignedFrom) : ''}
          {item.assignedUntil ? ' · ' + l('Until','إلى') + ' ' + statusTag(item.assignedUntil) : ''}
          {item.reason ? ' · ' + item.reason : ''}
        </p>)}
      </div>}
      {vehicles.length > 0 && <SelectField searchable={locale} title={l('Cost vehicle','مركبة تحميل التكلفة')} value={vehicleId} required
        onChange={event => setVehicle(event.target.value)}>
        <option value="">{l('Select the vehicle for this payout','اختر مركبة تحميل هذه التسوية')}</option>
        {vehicles.map(([id,code]) => <option key={id} value={id}>{code}</option>)}
      </SelectField>}
      {needsSplit && <>
        <p className="tr-note tr-wide">{l('Enter only this person’s agreed share or verified actual units. Full-trip estimates are excluded from the split.',
          'أدخل فقط الحصة المتفق عليها لهذا الشخص أو الوحدات الفعلية الموثقة. تُستبعد تقديرات الرحلة الكاملة من التوزيع.')}</p>
        <SelectField title={l('Driver split basis','أساس توزيع أجر السائق')} required value={split} onChange={event => {
          const next = event.target.value
          setSplit(next)
          const enteredBasis = person?.payBasis
          const meterBasis = enteredBasis && metered.includes(enteredBasis) ? enteredBasis : 'PER_KM'
          chooseBasis(next === 'ACTUAL_METERED' ? meterBasis : 'FIXED')
          setRate(next === 'ACTUAL_METERED' && enteredBasis === meterBasis && person?.payRate != null ? String(person.payRate) : '')
        }}>
          <option value="">{l('Choose how to calculate the share','اختر طريقة حساب الحصة')}</option>
          {['ALLOCATED_FIXED','ACTUAL_METERED'].map(item => <option key={item} value={item}>{billingWord(item,locale)}</option>)}
        </SelectField>
      </>}
    </> : <>
      {(payees?.recoveries.length ?? 0) > 0 && <SelectField searchable={locale} title={l('Carrier payable source','مصدر مستحق الناقل')} value={recoveryId}
        onChange={event => selectRecovery(event.target.value)}>
        <option value="">{trip?.awardedCarrierName ? l('Current carrier award','ترسية الناقل الحالية') : l('Choose authorized recovery if applicable','اختر الاسترداد المعتمد عند الاقتضاء')}</option>
        {payees?.recoveries.map(item => <option key={item.id} value={item.id} disabled={item.reserved}>
          {item.carrierName} · {item.releaseReference} · {item.reserved ? l('Already reserved','محجوز مسبقًا') : money(item.carrierPayable,locale,data.currency)}
        </option>)}
      </SelectField>}
      {needsCarrierChoice
        ? <MasterPicker title={l('Carrier or subcontractor','الناقل أو المقاول الفرعي')} locale={locale}
          items={data.carriers ?? []} value={carrierId} onChange={setCarrier} required
          empty={l('Select an active carrier','اختر ناقلاً نشطاً')} />
        : (!editableCarrier && <TextField title={recovery ? l('Released carrier','الناقل المعفى') : l('Awarded carrier','الناقل الفائز')} name="payeeName"
          value={recovery?.carrierName ?? trip?.awardedCarrierName ?? ''} readOnly />)}
      {payees?.recoveryRequired && !payees.recoveries.some(item => !item.reserved) &&
        <p className="tr-note tr-wide">{l('This recovery has no outstanding authorized carrier payable.','لا يوجد مستحق معتمد متبقٍ للناقل في هذا الاسترداد.')}</p>}
      {recovery && <p className="tr-note tr-wide">{recovery.releaseReference} · {recovery.vehicleCode ?? '—'} · {recovery.financialNote}</p>}
    </>}
    <h3 className="entry-section">{l('Pay calculation','احتساب الأجر')}</h3>
    <SelectField title={l('Pay basis','أساس الأجر')} value={basis} onChange={event => chooseBasis(event.target.value)} disabled={!!recovery}>
      {(isDriver ? needsSplit ? split === 'ACTUAL_METERED' ? metered : ['FIXED'] : ['PER_TRIP','PER_DAY','PER_KM','HOURLY','FIXED','SALARY']
        : ['FIXED','PER_TRIP','PER_DAY','PER_KM'])
        .map(item => <option key={item} value={item}>{billingWord(item,locale)}</option>)}
    </SelectField>
    <TextField title={l('Payable units','الوحدات المستحقة')} type="number" value={units} onChange={event => setUnits(event.target.value)}
      min="0.001" max="999999999.999" step="0.001" required readOnly={fixed} />
    <TextField title={basis === 'SALARY' ? l('Salary portion for this trip','حصة الراتب لهذه الرحلة') : l('Unit rate','سعر الوحدة')}
      type="number" value={rate} onChange={event => setRate(event.target.value)} min="0" max="9999999999.99" step="0.01" required readOnly={!!recovery} />
    <TextField title={l('Allowances','البدلات')} type="number" value={allowances} onChange={event => setAllowances(event.target.value)}
      min="0" max="999999999999.99" step="0.01" required readOnly={!!recovery} />
    <TextField title={l('Deductions','الخصومات')} type="number" value={deductions} onChange={event => setDeductions(event.target.value)}
      min="0" max="999999999999.99" step="0.01" required readOnly={!!recovery} />
    <div className="cb-form-total tr-wide"><span>{l('Base pay','الأجر الأساسي')} {money(base,locale,data.currency)}</span>
      <strong>{l('Net payable','صافي المستحق')} <Amount value={base + Number(allowances) - Number(deductions)} currency={data.currency} locale={locale} /></strong>
    </div>
    <TextField key={recoveryId} title={l('Carrier invoice or supporting reference','فاتورة الناقل أو المرجع الداعم')} name="sourceReference"
      defaultValue={recovery?.releaseReference} maxLength={120} required={!isDriver || needsSplit} wide />
    <TextArea title={needsSplit ? l('How this driver’s share was verified','كيفية التحقق من حصة السائق') : l('Settlement notes','ملاحظات التسوية')}
      name="notes" maxLength={2000} required={needsSplit} />
  </Editor>
}
