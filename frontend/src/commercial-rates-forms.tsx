import { useId, useState, type FormEvent } from 'react'
import { api } from './api'
import { BulkExcelImport } from './bulk-excel-import'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory } from './record-history'
import { commercialDate, updateCommercial } from './commercial-shared'
import { chargeOptions, fieldText, masterChargeChoices, optionalNumber, optionalText, quoteWarning, rateBases } from './commercial-rates-model'
import type { Quote, Rate, RateDetail, RateWorkspace, TariffPlace } from './commercial-rates-model'
import { choiceLabel, equipmentOptions, errorText, formattedNumber, label, money, serviceOptions } from './transport-model'
import type { Locale } from './transport-model'
import { Facts, SelectField, TextArea, TextField, choices } from './transport-ui'

type FormProps = { base: string; data: RateWorkspace; locale: Locale; onClose: () => void }

function CustomerOptions({ data }: { data: RateWorkspace }) {
  return data.customers.map(customer => <option key={customer.id} value={customer.id}>{customer.code} · {customer.name}</option>)
}

type ContractSelection = { contractId: string; customerId: string; contractCode: string; contractName: string }
const emptyContract: ContractSelection = { contractId: '', customerId: '', contractCode: '', contractName: '' }

function ContractFields({ data, locale, locked, onSelection }: {
  data: RateWorkspace; locale: Locale; locked?: RateDetail; onSelection?: (value: ContractSelection) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [selection, setSelection] = useState({ ...emptyContract, contractId: locked?.rate.contractId ?? '' })
  function update(next: ContractSelection) {
    setSelection(next)
    onSelection?.(next)
  }
  return <>
    <SelectField searchable={locale} title={l('Contract', 'العقد')} name="contractId" value={selection.contractId}
      onChange={event => update({ ...emptyContract, contractId: event.currentTarget.value })} disabled={!!locked}>
      <option value="">{l('Create a new contract', 'إنشاء عقد جديد')}</option>
      {data.contracts.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
    </SelectField>
    {!selection.contractId && <>
      <SelectField searchable={locale} title={l('Customer', 'العميل')} name="customerId" required value={selection.customerId}
        onChange={event => update({ ...selection, customerId: event.currentTarget.value })}>
        <option value="">{l('Select customer', 'اختر العميل')}</option><CustomerOptions data={data} />
      </SelectField>
      <TextField title={l('Contract code', 'رمز العقد')} name="contractCode" maxLength={40}
        pattern={'[A-Za-z0-9][A-Za-z0-9_.\\-]{0,39}'} placeholder="CTR-001" required value={selection.contractCode}
        onChange={event => update({ ...selection, contractCode: event.currentTarget.value })} />
      <TextField title={l('Contract name', 'اسم العقد')} name="contractName" maxLength={180} required value={selection.contractName}
        onChange={event => update({ ...selection, contractName: event.currentTarget.value })} />
    </>}
  </>
}

function LaneFields({ data, locale, rate }: { data: RateWorkspace; locale: Locale; rate?: Rate }) {
  const id = useId()
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [mode,setMode] = useState(rate?.laneId ? 'lane' : rate?.originZoneId ? 'zones' : 'text')
  const locations = [...new Set([...data.rates, ...data.orders].flatMap(row => [row.origin, row.destination]))].sort()
  const names = (rows:TariffPlace[]) => rows.map(row => <option key={row.id} value={row.id}>
    {row.code} · {locale==='ar' ? row.nameAr || row.name : row.name}
  </option>)
  return <>
    <SelectField title={l('Route matching','مطابقة المسار')} value={mode} onChange={event=>setMode(event.target.value)}>
      <option value="text">{l('Route names','أسماء المسار')}</option>
      <option value="lane" disabled={!data.lanes.length}>{l('Saved lane','مسار محفوظ')}</option>
      <option value="zones" disabled={!data.zones.length}>{l('Zone pair','زوج مناطق')}</option>
    </SelectField>
    {mode==='lane' ? <SelectField searchable={locale} title={l('Lane','المسار')} name="laneId" required defaultValue={rate?.laneId ?? ''}>
      <option value="">{l('Select lane','اختر المسار')}</option>{names(data.lanes)}
    </SelectField> : mode==='zones' ? <>
      <SelectField searchable={locale} title={l('Origin zone','منطقة الانطلاق')} name="originZoneId" required defaultValue={rate?.originZoneId ?? ''}>
        <option value="">{l('Select origin zone','اختر منطقة الانطلاق')}</option>{names(data.zones)}
      </SelectField>
      <SelectField searchable={locale} title={l('Destination zone','منطقة الوجهة')} name="destinationZoneId" required defaultValue={rate?.destinationZoneId ?? ''}>
        <option value="">{l('Select destination zone','اختر منطقة الوجهة')}</option>{names(data.zones)}
      </SelectField>
    </> : <>
      <TextField title={l('Origin', 'نقطة الانطلاق')} name="origin" defaultValue={rate?.origin} list={id} maxLength={240} required />
      <TextField title={l('Destination', 'الوجهة')} name="destination" defaultValue={rate?.destination} list={id} maxLength={240} required />
      <datalist id={id}>{locations.map(location => <option key={location} value={location} />)}</datalist>
    </>}
  </>
}

function Selectors({ locale, equipment, serviceType }: { locale: Locale; equipment?: string | null; serviceType?: string | null }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <>
    <SelectField title={l('Equipment', 'المعدات')} name="equipment" defaultValue={equipment ?? ''}><option value="">{l('Any equipment', 'أي معدات')}</option>
      {choices(equipmentOptions.filter(item => item.value !== 'ANY'), locale, equipment)}
    </SelectField>
    <SelectField title={l('Service type', 'نوع الخدمة')} name="serviceType" defaultValue={serviceType ?? ''}><option value="">{l('Any service', 'أي خدمة')}</option>
      {choices(serviceOptions, locale, serviceType)}
    </SelectField>
  </>
}

export function RateEditor({ base, data, locale, detail, amend, canViewHistory, onSave, onClose }: FormProps & {
  detail?: RateDetail; amend?: boolean; canViewHistory?: boolean; onSave: (detail: RateDetail) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const rate = detail?.rate
  const accessorialChoices = masterChargeChoices(data.chargeCodes)
  const [basis, setBasis] = useState(rate?.basis ?? data.defaults?.defaultRateBasis ?? 'PER_TRIP')
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving) return
    const form = new FormData(event.currentTarget)
    setSaving(true)
    setError('')
    const edit = rate != null && !amend
    try {
      const result = await updateCommercial<RateDetail>(edit ? `${base}/${rate.id}` : base, edit ? 'PUT' : 'POST', {
        contractId: rate?.contractId ?? optionalText(form, 'contractId'), customerId: optionalText(form, 'customerId'),
        contractCode: optionalText(form, 'contractCode'), contractName: optionalText(form, 'contractName'),
        origin: optionalText(form,'origin'), destination: optionalText(form,'destination'), equipment: optionalText(form, 'equipment'),
        laneId: optionalText(form,'laneId'), originZoneId: optionalText(form,'originZoneId'), destinationZoneId: optionalText(form,'destinationZoneId'),
        minimumTonnes: optionalNumber(form,'minimumTonnes'), belowTonnes: optionalNumber(form,'belowTonnes'),
        serviceType: optionalText(form, 'serviceType'), basis, currency: data.currency, unitRate: optionalNumber(form, 'unitRate'),
        variableKmRate: optionalNumber(form, 'variableKmRate'), minimumCharge: optionalNumber(form, 'minimumCharge'),
        fuelSurchargePct: optionalNumber(form, 'fuelSurchargePct'), effectiveFrom: fieldText(form, 'effectiveFrom'),
        effectiveTo: optionalText(form, 'effectiveTo'), notes: optionalText(form, 'notes'),
        accessorials: accessorialChoices.flatMap(item => {
          const amount = optionalNumber(form, item.value)
          return amount == null || amount === 0 ? [] : [{ code: item.value, amount }]
        }),
      })
      onSave(result)
    } catch (failure) { setError(errorText(failure, locale)) }
    finally { setSaving(false) }
  }

  return <EntryDrawer title={amend ? l('Create rate revision', 'إنشاء إصدار سعر') : rate ? l('Edit draft rate', 'تحرير مسودة السعر') : l('New contract rate', 'سعر عقد جديد')}
    description={l('Save the terms as a draft, then submit for approval. Approved rates apply by service date.', 'احفظ الشروط كمسودة ثم أرسلها للموافقة. تُطبّق الأسعار المعتمدة حسب تاريخ الخدمة.')}
    onClose={onClose} busy={saving}>
    <RecordDrawerHistory base={base} kind="RATE" id={amend ? undefined : rate?.id} locale={locale} enabled={canViewHistory ?? false} busy={saving}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={saving}>
        <h3 className="entry-section">{l('Contract', 'العقد')}</h3>
        <ContractFields data={data} locale={locale} locked={detail} />
        <h3 className="entry-section">{l('Lane and equipment', 'المسار والمعدات')}</h3>
        <LaneFields data={data} locale={locale} rate={rate} />
        <Selectors locale={locale} equipment={rate?.equipment} serviceType={rate?.serviceType} />
        <h3 className="entry-section">{l('Pricing and validity', 'التسعير والصلاحية')}</h3>
        <SelectField title={l('Rate basis', 'أساس السعر')} name="basis" value={basis} onChange={event => setBasis(event.target.value)}>{choices(rateBases, locale)}</SelectField>
        <TextField title={basis === 'MIXED_TARIFF' ? l('Fixed rate', 'السعر الثابت') : l('Unit rate', 'سعر الوحدة')} name="unitRate" type="number" min="0" step="0.0001" defaultValue={rate?.unitRate} required />
        <TextField title={l('Currency', 'العملة')} value={data.currency} readOnly />
        <TextField title={l('Fuel surcharge %', 'رسوم الوقود %')} name="fuelSurchargePct" type="number" min="0" max="100" step="0.0001" defaultValue={rate?.fuelSurchargePct ?? data.defaults?.fuelSurcharge} />
        <TextField title={l('Effective from', 'ساري من')} name="effectiveFrom" type="date" defaultValue={amend ? data.businessDate : rate?.effectiveFrom ?? data.businessDate} required />
        <TextField title={l('Effective to', 'ساري حتى')} name="effectiveTo" type="date" defaultValue={amend ? undefined : rate?.effectiveTo ?? undefined} />
        <TextField title={l('Minimum charge', 'الحد الأدنى للرسوم')} name="minimumCharge" type="number" min="0" step="0.01" defaultValue={rate?.minimumCharge} />
        <TextField title={l('Weight slab starts at (tonnes)','الحد الأدنى لشريحة الوزن (طن)')} name="minimumTonnes"
          type="number" min="0" step="0.001" defaultValue={rate?.minimumTonnes ?? ''} />
        <TextField title={l('Weight slab below (tonnes)','شريحة الوزن أقل من (طن)')} name="belowTonnes"
          type="number" min="0.001" step="0.001" defaultValue={rate?.belowTonnes ?? ''} />
        {basis === 'MIXED_TARIFF' && <TextField title={l('Variable rate per kilometre', 'السعر المتغير لكل كيلومتر')} name="variableKmRate" type="number" min="0.0001" step="0.0001" defaultValue={rate?.variableKmRate || ''} required />}
        <details className="tr-wide rate-charge-fields" open={!!detail?.accessorials.length || undefined}>
          <summary>{l('Fixed accessorials', 'رسوم الخدمات الإضافية الثابتة')}</summary>
          <p className="tr-secondary">{l('Enter agreed amounts billed on every matching order. Variable services can be entered when billing the order.', 'أدخل المبالغ المتفق عليها لكل طلب مطابق. يمكن إضافة الخدمات المتغيرة عند فوترة الطلب.')}</p>
          <div className="tr-grid">{accessorialChoices.map(item => <TextField key={item.value} title={label(locale, item.en, item.ar)} name={item.value}
            type="number" min="0" step="0.01" defaultValue={detail?.accessorials.find(charge => charge.code === item.value)?.amount} />)}</div>
        </details>
        <TextArea title={l('Terms and notes', 'الشروط والملاحظات')} name="notes" maxLength={2000} defaultValue={rate?.notes ?? ''} />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions"><button type="button" className="secondary" onClick={onClose} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{l('Save draft', 'حفظ المسودة')}</button></div>
    </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

export function RateImport({ base, data, locale, onSave, onClose }: FormProps & { onSave: (count: number) => void }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving) return
    const form = new FormData(event.currentTarget)
    for (const key of ['contractId', 'customerId', 'contractCode', 'contractName']) if (!fieldText(form, key)) form.delete(key)
    setSaving(true)
    setError('')
    try {
      const result = await api<{ importedRows: number }>(`${base}/imports`, { method: 'POST', body: form })
      onSave(result.importedRows)
    } catch (failure) { setError(errorText(failure, locale)) }
    finally { setSaving(false) }
  }

  function download() {
    const header = 'origin,destination,equipment,service_type,basis,unit_rate,variable_km_rate,minimum_charge,fuel_surcharge_pct,effective_from,effective_to,waiting,detention,toll,loading,unloading,other,notes'
    const example = ['Jebel Ali', 'Al Ain', 'FLATBED', 'STANDARD', 'PER_TRIP', '5100', '', '4900', '8', data.businessDate, '', '', '', '', '125', '', '', 'Example'].join(',')
    const url = URL.createObjectURL(new Blob(['\uFEFF', header, '\r\n', example, '\r\n'], { type: 'text/csv;charset=utf-8' }))
    const link = document.createElement('a')
    link.href = url
    link.download = 'tmsOne.ai-rate-sheet-template.csv'
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 500)
  }

  return <EntryDrawer title={l('Import rate sheet', 'استيراد جدول الأسعار')}
    description={l('Upload a UTF-8 CSV with up to 500 rates for one contract.', 'حمّل ملف CSV بترميز UTF-8 يتضمن حتى 500 سعر لعقد واحد.')}
    onClose={onClose} busy={saving}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={saving}>
        <h3 className="entry-section">{l('Contract', 'العقد')}</h3>
        <ContractFields data={data} locale={locale} />
        <h3 className="entry-section">{l('Rate sheet and defaults', 'جدول الأسعار والإعدادات الافتراضية')}</h3>
        <TextField title={l('Rate sheet CSV', 'ملف CSV للأسعار')} name="file" type="file" accept=".csv,text/csv" required wide />
        <div className="tr-actions tr-wide"><button type="button" className="secondary" onClick={download}>{l('Download CSV template', 'تنزيل قالب CSV')}</button></div>
        <TextField title={l('Default effective date', 'تاريخ السريان الافتراضي')} name="effectiveFrom" type="date" defaultValue={data.businessDate} required />
        <TextField title={l('Default currency', 'العملة الافتراضية')} value={data.currency} readOnly />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions"><button type="button" className="secondary" onClick={onClose} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{l('Import drafts', 'استيراد المسودات')}</button></div>
    </form>
  </EntryDrawer>
}

export function RateExcelImport({ base, data, locale, onClose, onSave, csvVisibility }: FormProps & {
  onSave: (count: number) => void; csvVisibility: { visible: boolean; onChange: (value: boolean) => void }
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [target, setTarget] = useState(emptyContract)
  const [effectiveFrom, setEffectiveFrom] = useState(data.businessDate)
  const newContract = {
    customerId: target.customerId, contractCode: target.contractCode.trim(), contractName: target.contractName.trim(),
  }
  const canValidate = !!effectiveFrom && (!!target.contractId ||
    (!!newContract.customerId && /^[A-Za-z0-9][A-Za-z0-9_.-]{0,39}$/.test(newContract.contractCode) && !!newContract.contractName))
  return <BulkExcelImport base={base + '/import/excel'} locale={locale} onClose={onClose}
    title={l('Upload contract rates from Excel', 'رفع أسعار العقود من Excel')}
    description={l('Import up to 500 draft rates for one contract.', 'استورد حتى 500 سعر كمسودة لعقد واحد.')}
    csvVisibility={csvVisibility} canValidate={canValidate} onImported={records => onSave(records.length)}
    parameters={{ effectiveFrom, ...(target.contractId ? { contractId: target.contractId } : newContract) }}
    fields={<div className="tr-grid">
      <ContractFields data={data} locale={locale} onSelection={setTarget} />
      <TextField title={l('Default effective date', 'تاريخ السريان الافتراضي')} name="effectiveFrom" type="date" required
        value={effectiveFrom} onChange={event => setEffectiveFrom(event.currentTarget.value)} />
      <TextField title={l('Default currency', 'العملة الافتراضية')} value={data.currency} readOnly />
    </div>} />
}

export function RateQuoteEditor({ base, data, locale, onClose }: FormProps) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [mode, setMode] = useState(data.orders.length ? 'order' : 'lane')
  const [quote, setQuote] = useState<Quote | null>(null)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  async function preview(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = new FormData(event.currentTarget)
    setBusy(true)
    setQuote(null)
    setError('')
    try {
      setQuote(await updateCommercial<Quote>(`${base}/quote`, 'POST', {
        orderId: optionalText(form, 'orderId'), customerId: optionalText(form, 'customerId'),
        origin: optionalText(form, 'origin'), destination: optionalText(form, 'destination'),
        laneId: optionalText(form,'laneId'), originZoneId: optionalText(form,'originZoneId'), destinationZoneId: optionalText(form,'destinationZoneId'),
        equipment: optionalText(form, 'equipment'), serviceType: optionalText(form, 'serviceType'), serviceDate: optionalText(form, 'serviceDate'),
        distanceKm: optionalNumber(form, 'distanceKm'), tonnes: optionalNumber(form, 'tonnes'),
        pallets: optionalNumber(form, 'pallets'), chargeDays: optionalNumber(form, 'chargeDays'),
      }))
    } catch (failure) { setError(errorText(failure, locale)) }
    finally { setBusy(false) }
  }
  const selectedRate = data.rates.find(rate => rate.id === quote?.rateVersionId)
  return <EntryDrawer title={l('Preview contracted price', 'معاينة سعر العقد')} wide onClose={onClose} busy={busy}
    description={l('Calculate a charge estimate for an existing order or a proposed lane. Amounts exclude tax.', 'احسب تقدير الرسوم لطلب موجود أو مسار مقترح. المبالغ لا تشمل الضريبة.')}>
    <form onSubmit={preview}>
      <fieldset className="tr-grid" disabled={busy}>
        <SelectField title={l('Quote for', 'عرض سعر لـ')} value={mode} onChange={event => { setMode(event.target.value); setQuote(null); setError('') }}>
          <option value="order">{l('Existing order', 'طلب قائم')}</option><option value="lane">{l('Proposed lane', 'مسار مقترح')}</option>
        </SelectField>
        {mode === 'order' ? <SelectField searchable={locale} title={l('Transport order', 'طلب النقل')} name="orderId" required><option value="">{l('Select an order', 'اختر طلباً')}</option>
          {data.orders.map(order => <option key={order.id} value={order.id}>{order.reference} · {order.customerName} · {order.origin} → {order.destination}</option>)}
        </SelectField> : <>
          <SelectField searchable={locale} title={l('Customer', 'العميل')} name="customerId" required><option value="">{l('Select customer', 'اختر العميل')}</option><CustomerOptions data={data} /></SelectField>
          <TextField title={l('Service date', 'تاريخ الخدمة')} name="serviceDate" type="date" defaultValue={data.businessDate} required />
          <LaneFields data={data} locale={locale} /><Selectors locale={locale} />
        </>}
        <TextField title={l('Lane distance (km)', 'مسافة المسار (كم)')} name="distanceKm" type="number" min="0" step="0.001" />
        <TextField title={l('Weight (tonnes)', 'الوزن (طن)')} name="tonnes" type="number" min="0" step="0.001" />
        <TextField title={l('Pallet count', 'عدد المنصات')} name="pallets" type="number" min="0" step="0.001" />
        <TextField title={l('Chargeable days', 'الأيام القابلة للفوترة')} name="chargeDays" type="number" min="0" step="0.001" />
      </fieldset>
      {mode === 'order' && <p className="tr-secondary">{l('Leave quantities blank to use the order and its selected route. Enter an override to test a different scenario.', 'اترك الكميات فارغة لاستخدام بيانات الطلب ومساره المختار. أدخل قيماً بديلة لاختبار سيناريو آخر.')}</p>}
      <div className="tr-actions tr-submit"><button type="submit" className="primary" disabled={busy}>{l('Calculate quote', 'حساب عرض السعر')}</button></div>
    </form>
    {error && <p className="tr-error" role="alert">{error}</p>}
    {quote && <div aria-live="polite">
      {quote.warning && <p className="tr-note">{quoteWarning(quote.warning, locale)}{quote.source === 'ORDER_RATE' ? ' ' + l('Showing the saved order rate.', 'يتم عرض السعر المحفوظ للطلب.') : ''}</p>}
      {quote.source !== 'UNPRICED' && <Facts entries={[
        { label: l('Pricing source', 'مصدر السعر'), value: selectedRate ? `${selectedRate.contractCode} · v${selectedRate.versionNo}` : l('Saved order price', 'سعر الطلب المحفوظ') },
        { label: l('Rate basis', 'أساس السعر'), value: choiceLabel(rateBases, quote.basis, locale) },
        { label: l('Chargeable quantity', 'الكمية القابلة للفوترة'), value: formattedNumber(quote.quantity, locale) },
        { label: l('Base amount', 'المبلغ الأساسي'), value: money(quote.baseAmount, locale, quote.currency) },
        { label: l('Fuel surcharge', 'رسوم الوقود'), value: money(quote.fuelSurcharge, locale, quote.currency) },
        ...quote.accessorials.map(item => ({ label: choiceLabel([...masterChargeChoices(data.chargeCodes),...chargeOptions], item.code, locale), value: money(item.amount, locale, quote.currency) })),
        { label: l('Total before tax', 'الإجمالي قبل الضريبة'), value: <strong>{money(quote.total, locale, quote.currency)}</strong> },
      ]} />}
      {selectedRate && <p className="tr-secondary">{l('Rate begins', 'بداية سريان السعر')} {commercialDate(selectedRate.effectiveFrom, locale)}</p>}
    </div>}
  </EntryDrawer>
}
