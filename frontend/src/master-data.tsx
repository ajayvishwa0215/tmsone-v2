import { workspaceCountry } from './regional'
import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { BulkExcelImport } from './bulk-excel-import'
import { CustomerBillingFields, customerBillingValues, type CustomerBillingValues } from './customer-billing-fields'
import { EntryDrawer } from './entry-drawer'
import type { Registry } from './integration-center-model'
import { catalog, optionName, readMasters, words, workspaceMasterUrl } from './master-data-catalog'
import type { MasterChoice, MasterKind, MasterRecord, MasterTaxComponent, MasterValue, Words } from './master-data-catalog'
import { MasterPicker } from './master-data-picker'
import { RecordDrawerHistory } from './record-history'
import { errorText, formatLocale, textOf } from './transport-model'
import type { Locale, Lookups } from './transport-model'
import { TransportBoard, TransportRegister } from './transport-orders'
import { SelectField, Status, TextArea, TextField } from './transport-ui'
import './master-data.css'

type Register = MasterKind | 'CUSTOMER'
type RelationOptions = Partial<Record<string, MasterChoice[]>>
type CustomerDetails = CustomerBillingValues & {
  contact?: string | null
  email?: string | null
  phone?: string | null
  slaNotes?: string | null
  notificationPreference?: string | null
}
type CustomerRecord = CustomerDetails & MasterChoice
type HistoryScope = { base: string; enabled: boolean; timeZone?: string }
type Group = {
  title: Words
  kinds: Register[]
  links?: readonly [string, Words][]
}
const groups: Group[] = [
  { title: ['Fleet and assets', 'الأسطول والأصول'], kinds: ['CONTAINER', 'GPS_DEVICE','VEHICLE_TYPE','TRAILER_TYPE'],
    links: [['Vehicles & Availability', ['Vehicles and trailers', 'المركبات والمقطورات']], ['Drivers', ['Drivers', 'السائقون']]] },
  { title: ['Network and locations', 'الشبكة والمواقع'], kinds: ['LOCATION', 'ZONE', 'LANE'] },
  { title: ['Parties and partners', 'الأطراف والشركاء'], kinds: ['CUSTOMER', 'CONSIGNEE','CONSIGNOR','SUPPLIER','SALESPERSON'],
    links: [['Carrier Network', ['Carriers', 'الناقلون']]] },
  { title: ['Cargo and packaging', 'البضائع والتغليف'], kinds: ['COMMODITY', 'HANDLING_UNIT','MEASUREMENT_UNIT','VESSEL'] },
  { title: ['Workshop and organisation', 'الورشة والتنظيم'], kinds: ['PART_TYPE','FOREMAN','DEPARTMENT'] },
  { title: ['Transport commercials', 'العمليات التجارية للنقل', 'Tarification et facturation'], kinds: ['CHARGE_CODE', 'TAX_CATEGORY', 'EXPENSE_CODE'],
    links: [['Rates & Contracts', ['Rates and contracts', 'الأسعار والعقود']], ['Accounting Mappings', ['Accounting mappings', 'الربط المحاسبي']]] },
  { title: ['Operations and exceptions', 'العمليات والاستثناءات'], kinds: ['MILESTONE_TEMPLATE', 'REASON_CODE', 'DOCUMENT_TYPE'],
    links: [['Compliance & Safety', ['Compliance register', 'سجل الامتثال']], ['Document Designer', ['Print templates', 'قوالب الطباعة']]] },
]
const registerTitle = (kind: Register, locale: Locale) => words(locale, kind === 'CUSTOMER' ? ['Customers', 'العملاء'] : catalog[kind].title)
const taxComponentsTitle: Words = ['Tax components', 'المكوّنات الضريبية', 'Composantes fiscales']
const organizationTaxLabel: Words = ['Use invoice fallback tax rate', 'استخدام معدل الضريبة الاحتياطي للفاتورة', 'Appliquer le taux fiscal par défaut de la facture']

function taxComponents(record?: MasterRecord): MasterTaxComponent[] {
  const value = record?.details.components
  return Array.isArray(value) ? value.filter((item): item is MasterTaxComponent => item !== null && typeof item === 'object') : []
}

function componentRate(rate: number, locale: Locale) {
  return new Intl.NumberFormat(formatLocale(locale), { style: 'percent', maximumFractionDigits: 4 }).format(rate / 100)
}

function MasterEditor({ locale, kind, record, options, history, onClose, onSave }: {
  locale: Locale
  kind: MasterKind
  record?: MasterRecord
  options: RelationOptions
  history: HistoryScope
  onClose: () => void
  onSave: (input: Omit<MasterRecord, 'id' | 'version'>) => Promise<void>
}) {
  const l = (labels: Words) => words(locale, labels)
  const fields = catalog[kind].fields
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const [components, setComponents] = useState(() => {
    const saved = taxComponents(record)
    return (saved.length ? saved : [{ code: '', name: '', rate: undefined }]).map((component, key) => ({ component, key }))
  })
  const [nextKey, setNextKey] = useState(components.length)
  const retainedTaxText = kind === 'CHARGE_CODE' && !record?.details.taxCategoryId && typeof record?.details.taxCategory === 'string'
    ? record.details.taxCategory : ''
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const details: Record<string, MasterValue> = {}
    for (const field of fields) {
      const value = textOf(form, field.key)
      if (field.type === 'check') details[field.key] = form.has(field.key)
      else if (field.multiple) {
        const selected = form.getAll(field.key).map(String)
        if (field.required && !selected.length) {
          setError(l(['Select at least one milestone.', 'اختر مرحلة واحدة على الأقل.']))
          return
        }
        if (selected.length) details[field.key] = selected
      } else if (value) details[field.key] = field.type === 'number' ? Number(value) : value
    }
    if (kind === 'TAX_CATEGORY') {
      const rows = components.map(({ key }) => ({
        code: textOf(form, `componentCode-${key}`).toUpperCase(),
        name: textOf(form, `componentName-${key}`),
        nameAr: textOf(form, `componentNameAr-${key}`) || null,
        rate: Number(textOf(form, `componentRate-${key}`)),
      }))
      if (new Set(rows.map(component => component.code)).size !== rows.length) {
        setError(l(['Use a different code for each tax component.', 'استخدم رمزًا مختلفًا لكل مكوّن ضريبي.', 'Utilisez un code distinct pour chaque composante fiscale.']))
        return
      }
      details.components = rows
    }
    if (retainedTaxText && !details.taxCategoryId) details.taxCategory = retainedTaxText
    setSaving(true)
    setError('')
    try {
      await onSave({
        kind, code: textOf(form, 'code'), name: textOf(form, 'name'), nameAr: textOf(form, 'nameAr') || null,
        active: form.has('active'), details,
      })
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }
  return <EntryDrawer title={registerTitle(kind, locale)} description={record?.code} onClose={onClose} busy={saving}>
    <RecordDrawerHistory {...history} id={record?.id} kind="MASTER" locale={locale} busy={saving}>
      <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l(['Identification', 'التعريف'])}</legend>
        <TextField title={l(['Code', 'الرمز'])} name="code" maxLength={40} defaultValue={record?.code} required readOnly={!!record} dir="ltr" />
        <TextField title={l(['Name in English', 'الاسم بالإنجليزية'])} name="name" maxLength={180} defaultValue={record?.name} required />
        <TextField title={l(['Name in Arabic', 'الاسم بالعربية'])} name="nameAr" maxLength={180} defaultValue={record?.nameAr ?? ''} dir="rtl" />
        <label className="master-check"><input type="checkbox" name="active" defaultChecked={record?.active ?? true} />{l(['Active', 'نشط'])}</label>
      </fieldset>
      {fields.length > 0 && <fieldset className="tr-grid" disabled={saving}>
        <legend>{l(['Defaults and rules', 'القيم الافتراضية والقواعد'])}</legend>
        {fields.map(field => {
          const value = record?.details[field.key] ?? (field.key === 'countryCode' ? workspaceCountry() : field.defaultValue)
          const title = l(field.label)
          if (field.relation) return <MasterPicker key={field.key} name={field.key} locale={locale} title={title}
            items={options[field.relation] ?? []} required={field.required} defaultValue={typeof value === 'string' ? value : ''}
            empty={field.key === 'taxCategoryId' ? l(organizationTaxLabel) : undefined} />
          if (field.multiple && field.options) return <fieldset className="master-check-grid" key={field.key}>
            <legend>{title}</legend>
            {field.options.map(([code, en, ar]) => <label key={code}><input type="checkbox" name={field.key} value={code}
              defaultChecked={Array.isArray(value) && value.some(item => item === code)} />{l([en, ar])}</label>)}
          </fieldset>
          if (field.options) return <SelectField key={field.key} title={title} name={field.key} required={field.required} defaultValue={String(value ?? '')}>
            <option value="">{l(['Choose a value', 'اختر قيمة'])}</option>
            {typeof value === 'string' && !field.options.some(([code]) => code === value) && <option value={value}>{value}</option>}
            {field.options.map(([code, en, ar]) => <option value={code} key={code}>{l([en, ar])}</option>)}
          </SelectField>
          if (field.type === 'check') return <label className="master-check" key={field.key}>
            <input type="checkbox" name={field.key} defaultChecked={value === true} />{title}
          </label>
          if (field.type === 'area') return <TextArea key={field.key} title={title} name={field.key} required={field.required}
            defaultValue={String(value ?? '')} maxLength={1000} />
          return <TextField key={field.key} title={title} name={field.key} required={field.required} type={field.type ?? 'text'}
            defaultValue={value == null ? '' : String(value)} maxLength={field.type === 'email' ? 254 : 240}
            min={field.min} max={field.max} step={field.type === 'number' ? field.integer ? 1 : 'any' : undefined} />
        })}
        {retainedTaxText && <p className="tr-note master-default-note">
          {l(['Previous tax label', 'التسمية الضريبية السابقة', 'Ancien libellé fiscal'])} · <bdi>{retainedTaxText}</bdi>
        </p>}
      </fieldset>}
      {kind === 'TAX_CATEGORY' && <fieldset className="tax-component-editor" disabled={saving}>
        <legend>{l(taxComponentsTitle)}</legend>
        <p className="tr-note">{l([
          'Each percentage applies to the charge amount before tax. Use a 0% component for a zero-rate category.',
          'تُطبّق كل نسبة على مبلغ الرسم قبل الضريبة. استخدم مكوّنًا بنسبة ٠٪ للفئة ذات النسبة الصفرية.',
          'Chaque pourcentage s’applique au montant hors taxes. Utilisez une composante à 0 % pour une catégorie à taux zéro.',
        ])}</p>
        {components.map(({ key, component }, index) => <fieldset className="tr-grid tax-component-row" key={key}>
          <legend>{l(['Component', 'المكوّن', 'Composante'])} {index + 1}</legend>
          <TextField title={l(['Component code', 'رمز المكوّن', 'Code de la composante'])} name={`componentCode-${key}`}
            defaultValue={component.code} maxLength={40} dir="ltr" required />
          <TextField title={l(['Rate (%)', 'النسبة (٪)', 'Taux (%)'])} name={`componentRate-${key}`}
            type="number" min={0} max={100} step={0.0001} defaultValue={component.rate} required />
          <TextField title={l(['Component name', 'اسم المكوّن', 'Nom de la composante'])} name={`componentName-${key}`}
            defaultValue={component.name} maxLength={180} required />
          <TextField title={l(['Component name in Arabic', 'اسم المكوّن بالعربية', 'Nom de la composante en arabe'])}
            name={`componentNameAr-${key}`} defaultValue={'nameAr' in component ? component.nameAr ?? '' : ''} maxLength={180} dir="rtl" />
          {components.length > 1 && <div className="tr-wide"><button type="button" className="secondary"
            onClick={() => setComponents(rows => rows.filter(row => row.key !== key))}>
            {l(['Remove component', 'إزالة المكوّن', 'Retirer la composante'])}
          </button></div>}
        </fieldset>)}
        <button type="button" className="secondary" disabled={components.length >= 20} onClick={() => {
          setComponents(rows => [...rows, { key: nextKey, component: { code: '', name: '', rate: undefined } }])
          setNextKey(nextKey + 1)
        }}>{l(['Add tax component', 'إضافة مكوّن ضريبي', 'Ajouter une composante fiscale'])}</button>
      </fieldset>}
      <EditorActions locale={locale} error={error} saving={saving} onClose={onClose} />
      </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

function EditorActions({locale, error, saving, onClose}: {locale: Locale; error: string; saving: boolean; onClose: () => void}) {
  return <>
    {error && <p className="tr-error" role="alert">{error}</p>}
    <div className="tr-actions tr-submit entry-actions">
      <button className="secondary" type="button" onClick={onClose} disabled={saving}>{words(locale, ['Cancel', 'إلغاء'])}</button>
      <button className="primary" type="submit" disabled={saving}>{words(locale, saving ? ['Saving…', 'جارٍ الحفظ…'] : ['Save record', 'حفظ السجل'])}</button>
    </div>
  </>
}

function CustomerMasterEditor({ locale, countryCode, record, history, onClose, onSave }: {
  locale: Locale
  countryCode?: string
  record?: CustomerRecord
  history: HistoryScope
  onClose: () => void
  onSave: (input: CustomerDetails & { code: string; name: string; active: boolean }) => Promise<void>
}) {
  const l = (labels: Words) => words(locale, labels)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const value = (name: string) => textOf(form, name) || null
    setSaving(true)
    setError('')
    try {
      await onSave({
        code: textOf(form, 'code'), name: textOf(form, 'name'), active: form.has('active'),
        contact: value('contact'), email: value('email'), phone: value('phone'), ...customerBillingValues(form),
        slaNotes: value('slaNotes'),
        notificationPreference: value('notificationPreference'),
      })
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }
  return <EntryDrawer title={l(record ? ['Edit customer', 'تعديل العميل'] : ['New customer', 'عميل جديد'])}
    description={record?.code} onClose={onClose} busy={saving}>
    <RecordDrawerHistory {...history} id={record?.id} kind="CUSTOMER" locale={locale} busy={saving}>
      <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l(['Company and contact', 'الشركة وجهة الاتصال'])}</legend>
        <TextField title={l(['Code', 'الرمز'])} name="code" maxLength={40} defaultValue={record?.code} readOnly={!!record} dir="ltr" />
        <TextField title={l(['Company name', 'اسم الشركة'])} name="name" maxLength={180} defaultValue={record?.name} required />
        <TextField title={l(['Contact name', 'اسم جهة الاتصال'])} name="contact" maxLength={180} defaultValue={record?.contact ?? ''} />
        <TextField title={l(['Email', 'البريد الإلكتروني'])} name="email" type="email" maxLength={254} defaultValue={record?.email ?? ''} />
        <TextField title={l(['Telephone', 'الهاتف'])} name="phone" type="tel" maxLength={40} defaultValue={record?.phone ?? ''} />
        <label className="master-check"><input type="checkbox" name="active" defaultChecked={record?.active ?? true} />{l(['Active', 'نشط'])}</label>
      </fieldset>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l(['Billing and service defaults', 'القيم الافتراضية للفوترة والخدمة'])}</legend>
        <CustomerBillingFields locale={locale} countryCode={countryCode} record={record} />
        <SelectField title={l(['Notification preference', 'تفضيل الإشعارات'])} name="notificationPreference" defaultValue={record?.notificationPreference ?? ''}>
          <option value="">{l(['Branch default', 'الإعداد الافتراضي للفرع'])}</option>
          <option value="EMAIL">{l(['Email', 'البريد الإلكتروني'])}</option><option value="SMS">{l(['Text message', 'رسالة نصية'])}</option>
          <option value="PORTAL">{l(['Customer portal', 'بوابة العملاء'])}</option><option value="NONE">{l(['None', 'بلا إشعارات'])}</option>
        </SelectField>
        <TextArea title={l(['Service level notes', 'ملاحظات مستوى الخدمة'])} name="slaNotes" maxLength={1000} defaultValue={record?.slaNotes ?? ''} />
      </fieldset>
      <EditorActions locale={locale} error={error} saving={saving} onClose={onClose} />
      </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

export function MasterDataWorkspace({ tenantId, branchId, locale, permissions, countryCode, timeZone, canOpen, onNavigate }: {
  tenantId: string
  branchId: string
  locale: Locale
  permissions: string[]
  countryCode?: string
  timeZone?: string
  canOpen: (page: string) => boolean
  onNavigate: (page: string) => void
}) {
  const url = workspaceMasterUrl(tenantId, branchId)
  const base = url.replace(/\/master-data$/, '')
  const history = { base, enabled: permissions.includes('audit.history'), timeZone }
  const l = (labels: Words) => words(locale, labels)
  const [groupIndex, setGroup] = useState(1)
  const [kind, setKind] = useState<Register>('LOCATION')
  const [records, setRecords] = useState<MasterRecord[]>([])
  const [customers, setCustomers] = useState<CustomerRecord[]>([])
  const [relations, setRelations] = useState<RelationOptions>({})
  const [query, setQuery] = useState('')
  const [filter, setFilter] = useState('')
  const [editor, setEditor] = useState<string | null>(null)
  const [importing, setImporting] = useState(false)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [revision, reload] = useState(0)
  const canEdit = permissions.includes('settings.configure') &&
    (!['CHARGE_CODE', 'EXPENSE_CODE', 'TAX_CATEGORY'].includes(kind) || permissions.includes('finance.configure'))
  const canReadTransport = permissions.includes('settings.view')
  const canReadConnectors = permissions.includes('integrations.view')
  const group = groups[groupIndex]
  const title = registerTitle(kind, locale)

  useEffect(() => {
    const request = new AbortController()
    const signal = request.signal
    const loadCustomers = canReadTransport ? api<CustomerRecord[]>(base + '/transport/customers', { signal }) : Promise.resolve([])
    setLoading(true)
    setError('')
    Promise.all([readMasters(url, undefined, signal), loadCustomers])
      .then(([masters, parties]) => { if (!signal.aborted) { setRecords(masters); setCustomers(parties) } })
      .catch(failure => { if (!signal.aborted) setError(errorText(failure, locale)) })
      .finally(() => { if (!signal.aborted) setLoading(false) })
    return () => request.abort()
  }, [url, base, locale, revision, canReadTransport])

  useEffect(() => {
    if (kind !== 'GPS_DEVICE' && kind !== 'CONTAINER') return
    const request = new AbortController()
    const signal = request.signal
    const assets = canReadTransport ? api<Lookups>(base + '/transport/lookups', { signal }).catch(() => undefined) : Promise.resolve(undefined)
    const connectors = kind === 'GPS_DEVICE' && canReadConnectors
      ? api<Registry>(base + '/integrations', { signal }).catch(() => undefined) : Promise.resolve(undefined)
    Promise.all([assets, connectors]).then(([lookups, integrations]) => {
      if (!signal.aborted) setRelations({ VEHICLE: lookups?.vehicles, TRAILER: lookups?.trailers,
        CONNECTOR: integrations?.connectors.filter(item => item.domains.includes('POSITION') && item.direction !== 'OUTBOUND')
          .map(item => ({ id: item.id, code: item.key, name: item.name })) })
    })
    return () => request.abort()
  }, [base, kind, canReadTransport, canReadConnectors])

  function choose(nextGroup: number, nextKind: Register) {
    setGroup(nextGroup)
    setKind(nextKind)
    setQuery('')
    setFilter('')
    setNotice('')
    setImporting(false)
  }
  async function save(path: string, input: unknown) {
    await api(path, { method: editor === 'new' ? 'POST' : 'PUT', body: JSON.stringify(input) })
    setEditor(null)
    setNotice(l(['Record saved.', 'تم حفظ السجل.']))
    reload(value => value + 1)
  }
  const lookupOptions: RelationOptions = { ...relations, LOCATION: records.filter(item => item.kind === 'LOCATION'),
    ZONE: records.filter(item => item.kind === 'ZONE'), DEPARTMENT: records.filter(item => item.kind === 'DEPARTMENT'),
    TAX_CATEGORY: records.filter(item => item.kind === 'TAX_CATEGORY'), CUSTOMER: customers }
  const activeRecord = records.find(item => item.id === editor)
  const activeCustomer = kind === 'CUSTOMER' ? customers.find(item => item.id === editor) : undefined
  const criteria = query.trim().toLocaleLowerCase()
  const rows: MasterChoice[] = (kind === 'CUSTOMER' ? customers : records.filter(item => item.kind === kind))
    .filter(item => (!filter || (item.active !== false) === (filter === 'ACTIVE')) &&
      [item.code, item.name, item.nameAr].some(value => !criteria || value?.toLocaleLowerCase().includes(criteria)))
  return <>
    <TransportBoard title={title} actions={canEdit && (kind !== 'CUSTOMER' || canReadTransport) && <>
      {kind !== 'TAX_CATEGORY' && <button className="secondary" type="button" disabled={loading || !!error}
        onClick={() => setImporting(true)}>{l(['Upload Excel', 'رفع Excel'])}</button>}
      <button className="primary" type="button" disabled={loading || !!error} onClick={() => setEditor('new')}>{l(['+ New record', '+ سجل جديد'])}</button>
    </>}>
      <div className="master-register-controls">
        <SelectField title={l(['Master data domain', 'مجال البيانات الرئيسية'])} value={groupIndex}
          onChange={event => { const index = Number(event.target.value); choose(index, groups[index].kinds[0]) }}>
          {groups.map((item, index) => <option value={index} key={index}>{l(item.title)}</option>)}
        </SelectField>
        <SelectField title={l(['Register', 'السجل'])} value={kind} onChange={event => choose(groupIndex, event.target.value as Register)}>
          {group.kinds.filter(item => item !== 'CUSTOMER' || canReadTransport).map(item => <option key={item} value={item}>{registerTitle(item, locale)}</option>)}
        </SelectField>
        <TextField title={l(['Search codes or names', 'البحث بالرمز أو الاسم'])} type="search" value={query} onChange={event => setQuery(event.target.value)} />
        <SelectField title={l(['Status', 'الحالة'])} value={filter} onChange={event => setFilter(event.target.value)}>
          <option value="">{l(['All', 'الكل'])}</option><option value="ACTIVE">{l(['Active', 'نشط'])}</option>
          <option value="INACTIVE">{l(['Inactive', 'غير نشط'])}</option>
        </SelectField>
      </div>
      {error && <p className="tr-error" role="alert">{error}</p>}
      {notice && <p className="tr-success" role="status">{notice}</p>}
      <TransportRegister gridId={'master-register-' + kind} locale={locale} rows={rows} registerKey={kind} filterKey={query + '/' + filter}
        empty={l(loading ? ['Loading records…', 'جارٍ تحميل السجلات…'] : ['No matching records.', 'لا توجد سجلات مطابقة.'])}
        columns={[l(['Code', 'الرمز']), l(['Name', 'الاسم']), l(['Status', 'الحالة']), l(['Action', 'الإجراء'])]}
        row={item => <tr key={item.id}>
          <td><bdi>{item.code}</bdi></td><td>{optionName(item, locale)}</td>
          <td><Status value={item.active === false ? 'INACTIVE' : 'ACTIVE'} locale={locale} /></td>
          <td><button type="button" className="small-button" onClick={() => setEditor(item.id)}>
            {l(canEdit ? ['Edit', 'تعديل'] : ['View', 'عرض'])}
          </button></td>
        </tr>} />
      {group.links?.some(([page]) => canOpen(page)) && <div className="master-linked-workspaces">
        {group.links.filter(([page]) => canOpen(page)).map(([page, labels]) =>
          <button type="button" className="secondary" key={page} onClick={() => onNavigate(page)}>{l(labels)}</button>)}
      </div>}
    </TransportBoard>
    {importing && canEdit && <BulkExcelImport key={kind} base={url + '/import/excel'} locale={locale} kind={kind}
      title={l(['Upload master data from Excel', 'رفع البيانات الرئيسية من Excel']) + ' · ' + title}
      description={l(['Add new records to the selected register and branch.', 'أضف سجلات جديدة إلى السجل والفرع المحددين.'])}
      onClose={() => setImporting(false)} onImported={() => reload(value => value + 1)} />}
    {editor && !canEdit && <EntryDrawer title={title} onClose={() => setEditor(null)}>
      <RecordDrawerHistory {...history} id={editor} kind={kind === 'CUSTOMER' ? 'CUSTOMER' : 'MASTER'} locale={locale}>
        <dl className="master-record-detail">
        {kind === 'CUSTOMER' ? <><dt>{l(['Customer', 'العميل'])}</dt>
          <dd>{activeCustomer?.name}</dd>
          <dt>{l(['Billing address', 'عنوان الفوترة', 'Adresse de facturation'])}</dt>
          <dd>{activeCustomer?.billingAddress ?? '—'}</dd>
          <dt>{l(['Tax registration number', 'رقم التسجيل الضريبي', 'Numéro d’immatriculation fiscale'])}</dt>
          <dd>{activeCustomer?.trn ? <bdi>{activeCustomer.trn}</bdi> : '—'}</dd>
          <dt>{l(['Payment terms in days', 'شروط الدفع بالأيام', 'Délai de paiement en jours'])}</dt>
          <dd>{activeCustomer?.creditTermsDays ?? l(['Branch default', 'الإعداد الافتراضي للفرع', 'Valeur par défaut de l’agence'])}</dd>
        </> : <>
          <dt>{l(['Name', 'الاسم'])}</dt><dd>{activeRecord ? optionName(activeRecord, locale) : ''}</dd>
          {activeRecord && catalog[activeRecord.kind].fields.map(field => {
            const value = activeRecord.details[field.key]
            const option = field.options?.find(([code]) => code === value)
            const match = field.relation ? lookupOptions[field.relation]?.find(item => item.id === value) : undefined
            if (field.key === 'taxCategoryId' && value == null) return <div key={field.key}>
              <dt>{l(field.label)}</dt><dd>{l(organizationTaxLabel)}</dd>
            </div>
            if (value == null) return null
            return <div key={field.key}>
              <dt>{l(field.label)}</dt><dd>{option ? l([option[1], option[2]]) : match ? optionName(match, locale) :
                typeof value === 'boolean' ? (value ? l(['Yes', 'نعم']) : l(['No', 'لا'])) :
                Array.isArray(value) ? value.map(code => {
                  if (typeof code !== 'string') return null
                  const item = field.options?.find(entry => entry[0] === code)
                  return item ? l([item[1], item[2]]) : code
                }).join(' · ') : String(value)}</dd>
            </div>
          })}
          {kind === 'TAX_CATEGORY' && <div>
            <dt>{l(taxComponentsTitle)}</dt>
            <dd><ul className="tax-component-list">{taxComponents(activeRecord).map(component =>
              <li key={component.code}><bdi>{component.code}</bdi> · {locale === 'ar' ? component.nameAr || component.name : component.name}
                {' · '}{componentRate(component.rate, locale)}</li>
            )}</ul></dd>
          </div>}
        </>}
        </dl>
      </RecordDrawerHistory>
    </EntryDrawer>}
    {editor && canEdit && (kind === 'CUSTOMER'
      ? <CustomerMasterEditor key={editor} locale={locale} countryCode={countryCode} history={history} record={activeCustomer} onClose={() => setEditor(null)}
        onSave={input => save(base + '/transport/customers' + (editor === 'new' ? '' : '/' + editor), input)} />
      : <MasterEditor key={editor} locale={locale} kind={kind} history={history} record={activeRecord} options={lookupOptions} onClose={() => setEditor(null)}
        onSave={input => save(url + (editor === 'new' ? '' : '/' + editor), { ...input, version: activeRecord?.version })} />)}
  </>
}
