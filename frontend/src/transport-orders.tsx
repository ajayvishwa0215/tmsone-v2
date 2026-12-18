import { branchTimeLabel } from './regional'
import { useEffect, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { BulkExcelImport } from './bulk-excel-import'
import { useCsvImportVisibility } from './csv-import-visibility'
import { CancellationDrawer } from './cancellation-drawer'
import { CustomerBillingFields, customerBillingValues } from './customer-billing-fields'
import { EntryDrawer } from './entry-drawer'
import { GridTable } from './grid-table'
import type { RemoteGrid } from './grid-table'
import type { GridFilterColumn } from './grid-advanced-controls'
import { RecordDrawerHistory, RecordHistoryButton } from './record-history'
import { masterNumber, masterText, optionName, transportMasterUrl } from './master-data-catalog'
import type { MasterRecord, MasterRefs } from './master-data-catalog'
import { MasterPicker, useMasterChoices } from './master-data-picker'
import { TransportOrderImport } from './transport-order-import'
import {
  body, choiceLabel, displayTime, equipmentOptions, errorText, formattedNumber, inputTime,
  label, money, numberOf, optionalNumber, optionalText, priorities, serviceOptions, textOf, units,
} from './transport-model'
import type { Locale, Load, Lookups, Order, Resource, TransportPage, Trip } from './transport-model'
import type { LoadSuggestion } from './transport-load-suggestions'
import { LoadSuggestionPanel } from './transport-load-suggestion-panel'
import { ScheduleDrawer } from './transport-schedule'
import { PackingDrawer } from './transport-packing'
import { LtlDrawer } from './transport-ltl'
import { LoadReallocationDrawer, LoadReallocationHistory } from './transport-load-reallocation'
import { useTransportRead, useTransportRegister } from './transport-server-register'
import { Block, Empty, Facts, Metrics, SearchBar, SelectField, Status, TextArea, TextField, choices, resources } from './transport-ui'
import './transport-register.css'

export type WorkspaceActions = {
  base: string
  locale: Locale
  currency: string
  canCreate: boolean
  canUpdate: boolean
  canViewHistory: boolean
  refresh: () => void
  onNavigate: (page: TransportPage, recordId?: string, mode?: 'new') => void
}

const orderMasterKinds = ['LOCATION', 'LANE', 'CONSIGNEE', 'COMMODITY', 'HANDLING_UNIT', 'MILESTONE_TEMPLATE'] as const

export function TransportBoard({ title, actions, children }: { title: string; actions?: ReactNode; children: ReactNode }) {
  return <section className="transport-board">
    <div className="transport-board-heading">
      <h2>{title}</h2>
      {actions && <div className="tr-actions">{actions}</div>}
    </div>
    {children}
  </section>
}

export function TransportRegister<T>({ gridId, locale, rows, columns, columnKeys, columnQueryKeys, empty, filterKey, registerKey, remote, error, row }: {
  gridId: string
  locale: Locale
  rows: T[]
  columns: ReactNode[]
  columnKeys?: string[]
  columnQueryKeys?: (string | undefined)[]
  empty: string
  filterKey?: string
  registerKey?: string
  remote?: RemoteGrid
  error?: string
  row: (record: T) => ReactNode
}) {
  return <div className="transport-register">
    <div className="table-wrap"><GridTable gridId={gridId} lang={locale} pagination resetKey={registerKey} pageResetKey={filterKey}
      aria-busy={remote?.loading || undefined} remote={remote}>
      <thead><tr>{columns.map((column, index) => <th key={columnKeys?.[index] ?? index} scope="col" data-grid-column={columnKeys?.[index]}
        data-grid-query={columnQueryKeys?.[index]}>{column}</th>)}</tr></thead>
      <tbody>{error
        ? <tr><td colSpan={columns.length} className="transport-register-empty"><p className="tr-error" role="alert">{error}</p></td></tr>
        : rows.length
        ? rows.map(row)
        : <tr><td colSpan={columns.length} className="transport-register-empty"><Empty locale={locale}>
          {remote?.loading ? label(locale, 'Loading branch transport data…', 'جارٍ تحميل بيانات نقل الفرع…') : empty}
        </Empty></td></tr>}
      </tbody>
    </GridTable></div>
  </div>
}

type Column = [key: string, text: string, arb: string, kind?: GridFilterColumn['kind']]
export function transportRegisterColumns(locale: Locale, specs: Column[], statusCounts: Record<string, number> = {}) {
  return specs.map(([key, en, ar, kind]): GridFilterColumn => ({ key, label: label(locale, en, ar), kind,
    ...(key === 'status' ? { options: Object.keys(statusCounts), operators: ['oneOf', 'equals'] } : {}) }))
}

const orderColumns: Column[] = [
  ['reference', 'Order ID', 'رقم الطلب'], ['customerName', 'Customer', 'العميل'], ['route', 'Route', 'المسار'],
  ['cargoDescription', 'Cargo / weight', 'البضاعة / الوزن'], ['pickupAt', 'Pickup appointment', 'موعد الاستلام', 'date'],
  ['rate', 'Rate', 'السعر', 'number'], ['status', 'Status', 'الحالة', 'choice'],
]
const unplannedColumns: Column[] = [
  ['reference', 'Order / customer', 'الطلب / العميل'], ['route', 'Route', 'المسار'],
  ['cargoDescription', 'Cargo / weight', 'البضاعة / الوزن'], ['pickupAt', 'Pickup / delivery window', 'نافذة الاستلام والتسليم', 'date'],
  ['rate', 'Rate', 'السعر', 'number'], ['priority', 'Priority', 'الأولوية'],
]
const loadColumns: Column[] = [
  ['reference', 'Load', 'الحمولة'], ['orderCount', 'Orders', 'الطلبات', 'number'],
  ['totalWeightTonnes', 'Weight / capacity (t)', 'الوزن / السعة (طن)', 'number'], ['vehicleName', 'Vehicle / equipment', 'المركبة / المعدات'],
  ['totalRate', 'Revenue', 'الإيرادات', 'number'], ['status', 'Status', 'الحالة', 'choice'],
]
type LoadRegisterRow = Pick<Load, 'id' | 'reference' | 'name' | 'totalWeightTonnes' | 'capacityTonnes' | 'vehicleName' | 'equipment' | 'totalRate' | 'status'>
  & { orderCount: number }

export function RecordReadFeedback({ locale, loading, error, onClose }: { locale: Locale; loading: boolean; error?: unknown; onClose: () => void }) {
  if (!loading && !error) return null
  const title = appText(locale, 'Record details', 'تفاصيل السجل', 'Détails du dossier')
  return <EntryDrawer title={title} onClose={onClose}>
    {error ? <p className="tr-error" role="alert">{errorText(error, locale)}</p>
      : <p className="tr-note" role="status">{label(locale, 'Loading branch transport data…', 'جارٍ تحميل بيانات نقل الفرع…')}</p>}
  </EntryDrawer>
}

function OrderEditor({ base, locale, currency, order, customers, defaultService, canViewHistory, onCancel, onSave }: {
  base: string
  locale: Locale
  currency: string
  order: Order | null
  customers: Resource[]
  defaultService?: string
  canViewHistory: boolean
  onCancel: () => void
  onSave: (record: unknown) => Promise<void>
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const masters = useMasterChoices(transportMasterUrl(base), orderMasterKinds)
  const [masterData, setMasterData] = useState<MasterRefs>(order?.masterData ?? {})
  const [customerId, setCustomerId] = useState(order?.customerId ?? '')
  const [serviceType, setServiceType] = useState(order?.serviceType ?? defaultService ?? 'STANDARD')
  const [pickup, setPickup] = useState(order?.pickupLocation ?? '')
  const [delivery, setDelivery] = useState(order?.deliveryLocation ?? '')
  const [pickupContact, setPickupContact] = useState(order?.pickupContact ?? '')
  const [deliveryContact, setDeliveryContact] = useState(order?.deliveryContact ?? '')
  const [description, setDescription] = useState(order?.cargoDescription ?? '')
  const [unit, setUnit] = useState(order?.unit ?? 'PALLET')
  const [quantity, setQuantity] = useState(String(order?.quantity ?? 1))
  const [weight, setWeight] = useState(String(order?.weightTonnes ?? 0))
  const [deriveWeight, setDeriveWeight] = useState(false)
  const sites = masters.filter(item => item.kind === 'LOCATION')
  const lanes = masters.filter(item => item.kind === 'LANE')
  const consignees = masters.filter(item => item.kind === 'CONSIGNEE' &&
    masterText(item, 'customerId') === customerId && masterText(item, 'locationId') === masterData.deliveryLocationId)
  const milestones = masters.filter(item => item.kind === 'MILESTONE_TEMPLATE' &&
    (!masterText(item, 'serviceType') || masterText(item, 'serviceType') === serviceType))
  const commodity = masters.find(item => item.id === masterData.commodityId)
  const locationRow = (id?: string | null) => sites.find(item => item.id === id)

  function chooseSite(field: 'pickupLocationId' | 'deliveryLocationId', id: string) {
    const site = locationRow(id)
    if (field === 'pickupLocationId') {
      if (site) { setPickup(site.name); setPickupContact(masterText(site, 'contactName')) }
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
    const origin = locationRow(masterText(lane, 'originId'))
    const destination = locationRow(masterText(lane, 'destinationId'))
    if (!origin || !destination) return
    setPickup(origin.name)
    setDelivery(destination.name)
    setPickupContact(masterText(origin, 'contactName'))
    setDeliveryContact(masterText(destination, 'contactName'))
    setMasterData(previous => ({ ...previous, laneId: id, pickupLocationId: origin.id, deliveryLocationId: destination.id,
      consigneeId: previous.deliveryLocationId === destination.id ? previous.consigneeId : null }))
  }

  function useCommodity(item: MasterRecord | undefined) {
    setMasterData(previous => ({ ...previous, commodityId: item?.id ?? null }))
    const unitWeight = masterNumber(item, 'unitWeightKg')
    setDeriveWeight(unitWeight != null)
    if (!item) return
    setDescription(item.name)
    const defaultUnit = masterText(item, 'unit')
    if (units.some(option => option.value === defaultUnit)) setUnit(defaultUnit)
    if (unitWeight != null && quantity) setWeight(String(Number((Number(quantity) * unitWeight / 1_000).toFixed(3))))
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const submitter = (event.nativeEvent as SubmitEvent).submitter
    const status = submitter instanceof HTMLButtonElement && submitter.value === 'DRAFT' ? 'DRAFT' : 'BOOKED'
    setSaving(true)
    setError('')
    try {
      await onSave({
        customerId: textOf(form, 'customerId'),
        customerReference: optionalText(form, 'customerReference'),
        pickupLocation: textOf(form, 'pickupLocation'),
        deliveryLocation: textOf(form, 'deliveryLocation'),
        pickupAt: optionalText(form, 'pickupAt'),
        deliveryAt: optionalText(form, 'deliveryAt'),
        cargoDescription: textOf(form, 'cargoDescription'),
        quantity: numberOf(form, 'quantity'),
        unit: textOf(form, 'unit'),
        weightTonnes: numberOf(form, 'weightTonnes'),
        equipment: textOf(form, 'equipment'),
        serviceType: textOf(form, 'serviceType'),
        rate: numberOf(form, 'rate'),
        pickupContact: optionalText(form, 'pickupContact'),
        deliveryContact: optionalText(form, 'deliveryContact'),
        priority: textOf(form, 'priority'),
        instructions: optionalText(form, 'instructions'),
        masterData,
        status,
      })
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }

  return <EntryDrawer title={order ? `${l('Edit order', 'تعديل الطلب')} · ${order.reference}` : l('New Transport Order', 'طلب نقل جديد')}
    busy={saving} onClose={onCancel}>
    <RecordDrawerHistory base={base} kind="ORDER" id={order?.id} locale={locale} enabled={canViewHistory} busy={saving}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l('Customer and service', 'العميل والخدمة')}</legend>
        <MasterPicker title={l('Customer', 'العميل')} locale={locale} name="customerId" required items={customers}
          empty={l('Select customer', 'اختر العميل')} value={customerId} onChange={id => {
            setCustomerId(id)
            setMasterData(previous => ({ ...previous, consigneeId: null }))
          }} />
        <TextField title={l('Customer PO / reference', 'أمر الشراء / مرجع العميل')} name="customerReference" maxLength={100} defaultValue={order?.customerReference ?? ''} />
        <SelectField title={l('Service type', 'نوع الخدمة')} name="serviceType" value={serviceType} onChange={event => {
          setServiceType(event.target.value)
          setMasterData(previous => ({ ...previous, milestoneTemplateId: null }))
        }}>
          {choices(serviceOptions, locale, order?.serviceType)}
        </SelectField>
        <SelectField title={l('Priority', 'الأولوية')} name="priority" defaultValue={order?.priority ?? 'STANDARD'}>{choices(priorities, locale, order?.priority)}</SelectField>
        {(milestones.length > 0 || masterData.milestoneTemplateId) && <MasterPicker title={l('Milestone template', 'قالب مراحل الرحلة')}
          locale={locale} items={milestones} value={masterData.milestoneTemplateId ?? ''} empty={l('Default milestones', 'المراحل الافتراضية')}
          onChange={id => setMasterData(previous => ({ ...previous, milestoneTemplateId: id || null }))} />}
      </fieldset>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l('Pickup and delivery', 'الاستلام والتسليم')}</legend>
        {(lanes.length > 0 || masterData.laneId) && <MasterPicker locale={locale} title={l('Saved lane', 'المسار المحفوظ')}
          items={lanes} value={masterData.laneId ?? ''} empty={l('Choose sites individually', 'اختر المواقع كل على حدة')} onChange={chooseLane} wide />}
        {(sites.length > 0 || masterData.pickupLocationId || masterData.deliveryLocationId) && <>
          <MasterPicker locale={locale} title={l('Saved pickup site', 'موقع الاستلام المحفوظ')} items={sites}
            value={masterData.pickupLocationId ?? ''} empty={l('Enter a one-off location', 'أدخل موقعاً لمرة واحدة')}
            onChange={id => chooseSite('pickupLocationId', id)} />
          <MasterPicker locale={locale} title={l('Saved delivery site', 'موقع التسليم المحفوظ')} items={sites}
            value={masterData.deliveryLocationId ?? ''} empty={l('Enter a one-off location', 'أدخل موقعاً لمرة واحدة')}
            onChange={id => chooseSite('deliveryLocationId', id)} />
        </>}
        <TextField title={l('Pickup location', 'موقع الاستلام')} name="pickupLocation" maxLength={240} required
          value={pickup} readOnly={!!masterData.pickupLocationId} onChange={event => setPickup(event.target.value)} />
        <TextField title={l('Delivery location', 'موقع التسليم')} name="deliveryLocation" maxLength={240} required
          value={delivery} readOnly={!!masterData.deliveryLocationId} onChange={event => setDelivery(event.target.value)} />
        {(consignees.length > 0 || masterData.consigneeId) && <MasterPicker locale={locale} title={l('Consignee', 'المرسل إليه')} items={consignees}
          value={masterData.consigneeId ?? ''} empty={l('Use an order contact', 'استخدم جهة اتصال الطلب')} onChange={id => {
            setMasterData(previous => ({ ...previous, consigneeId: id || null }))
            const contact = masterText(consignees.find(item => item.id === id), 'contactName')
            setDeliveryContact(contact || masterText(locationRow(masterData.deliveryLocationId), 'contactName'))
          }} wide />}
        <TextField title={branchTimeLabel(appText(locale, 'Pickup appointment', 'موعد الاستلام', 'Heure d’enlèvement'))} name="pickupAt" type="datetime-local" required defaultValue={inputTime(order?.pickupAt)} />
        <TextField title={branchTimeLabel(l('Delivery deadline', 'موعد التسليم النهائي'))} name="deliveryAt" type="datetime-local" defaultValue={inputTime(order?.deliveryAt)} />
        <TextField title={l('Pickup contact', 'جهة اتصال الاستلام')} name="pickupContact" maxLength={180}
          value={pickupContact} onChange={event => setPickupContact(event.target.value)} />
        <TextField title={l('Delivery contact', 'جهة اتصال التسليم')} name="deliveryContact" maxLength={180}
          value={deliveryContact} onChange={event => setDeliveryContact(event.target.value)} />
      </fieldset>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l('Cargo and pricing', 'البضاعة والتسعير')}</legend>
        {(masters.some(item => item.kind === 'COMMODITY') || masterData.commodityId) && <MasterPicker locale={locale}
          title={l('Saved commodity / SKU', 'الصنف المحفوظ')} items={masters.filter(item => item.kind === 'COMMODITY')}
          value={masterData.commodityId ?? ''} empty={l('Enter cargo description', 'أدخل وصف البضاعة')}
          onChange={id => useCommodity(masters.find(item => item.id === id))} />}
        {(masters.some(item => item.kind === 'HANDLING_UNIT') || masterData.packageId) && <MasterPicker locale={locale}
          title={l('Handling unit', 'وحدة المناولة')} items={masters.filter(item => item.kind === 'HANDLING_UNIT')}
          value={masterData.packageId ?? ''} empty={l('No standard handling unit', 'لا توجد وحدة مناولة قياسية')}
          onChange={id => setMasterData(previous => ({ ...previous, packageId: id || null }))} />}
        <TextField title={l('Cargo / commodity', 'البضاعة / الصنف')} name="cargoDescription" maxLength={500} required
          value={description} readOnly={!!masterData.commodityId} onChange={event => setDescription(event.target.value)} wide />
        <TextField title={l('Load quantity', 'كمية الحمولة')} name="quantity" type="number" min="0.001" step="0.001" required
          value={quantity} onChange={event => {
            const next = event.target.value
            setQuantity(next)
            const unitWeight = masterNumber(commodity, 'unitWeightKg')
            if (deriveWeight && unitWeight != null) setWeight(next ? String(Number((Number(next) * unitWeight / 1_000).toFixed(3))) : '')
          }} />
        <SelectField title={l('Unit', 'الوحدة')} name="unit" value={unit} onChange={event => { setUnit(event.target.value); setDeriveWeight(false) }}>
          {choices(units, locale, unit)}
        </SelectField>
        <TextField title={l('Gross weight (tonnes)', 'الوزن الإجمالي (طن)')} name="weightTonnes" type="number" min="0" step="0.001" required
          value={weight} onChange={event => { setWeight(event.target.value); setDeriveWeight(false) }} />
        <SelectField title={l('Equipment', 'المعدات')} name="equipment" defaultValue={order?.equipment ?? 'ANY'}>{choices(equipmentOptions, locale, order?.equipment)}</SelectField>
        <TextField title={`${l('Customer rate', 'سعر العميل')} (${currency})`} name="rate" type="number" min="0" step="0.01" required defaultValue={order?.rate ?? 0} />
        <TextArea title={l('Instructions / accessorials', 'التعليمات والخدمات الإضافية')} name="instructions" maxLength={4000} defaultValue={order?.instructions ?? ''} />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions tr-submit entry-actions">
        <button className="secondary" type="button" onClick={onCancel} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
        {(!order || order.status === 'DRAFT') &&
          <button className="secondary" type="submit" value="DRAFT" disabled={saving}>{l('Save as draft', 'حفظ كمسودة')}</button>}
        <button className="primary" type="submit" value="BOOKED" disabled={saving}>{saving
          ? l('Saving…', 'جارٍ الحفظ…')
          : order?.status === 'BOOKED' ? l('Save changes', 'حفظ التغييرات') : l('Book order', 'حجز الطلب')}</button>
      </div>
    </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

function CustomerEditor({ locale, countryCode, onCancel, onSave }: {
  locale: Locale
  countryCode?: string
  onCancel: () => void
  onSave: (customer: unknown) => Promise<void>
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    setSaving(true)
    setError('')
    try {
      await onSave({
        code: optionalText(form, 'code'), name: textOf(form, 'name'), contact: optionalText(form, 'contact'),
        email: optionalText(form, 'email'), phone: optionalText(form, 'phone'), ...customerBillingValues(form),
      })
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }

  return <EntryDrawer title={l('Add branch customer', 'إضافة عميل للفرع')} busy={saving} onClose={onCancel}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l('Customer details', 'بيانات العميل')}</legend>
        <TextField title={l('Company name', 'اسم الشركة')} name="name" maxLength={180} required />
        <TextField title={l('Customer code', 'رمز العميل')} name="code" maxLength={40} />
        <TextField title={l('Contact name', 'اسم جهة الاتصال')} name="contact" maxLength={180} />
        <TextField title={l('Email', 'البريد الإلكتروني')} name="email" type="email" maxLength={254} />
        <TextField title={l('Telephone', 'الهاتف')} name="phone" type="tel" maxLength={40} />
      </fieldset>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{appText(locale, 'Billing defaults', 'القيم الافتراضية للفوترة', 'Paramètres de facturation')}</legend>
        <CustomerBillingFields locale={locale} countryCode={countryCode} />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions tr-submit entry-actions">
        <button className="secondary" type="button" onClick={onCancel} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
        <button className="primary" type="submit" disabled={saving}>{l('Save customer', 'حفظ العميل')}</button>
      </div>
    </form>
  </EntryDrawer>
}

export function OrdersWorkspace({
  base, locale, currency, canCreate, canUpdate, canViewHistory, refresh, onNavigate, revision, lookups, initialId, countryCode,
}: WorkspaceActions & { revision: number; lookups: Lookups; initialId?: string; countryCode?: string }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const register = useTransportRegister<Order>({ base, kind: 'orders', locale, revision })
  const columns = transportRegisterColumns(locale, orderColumns, register.data?.statusCounts)
  const columnKeys = columns.map(column => column.key)
  const [selectedId, setSelectedId] = useState(initialId ?? '')
  const [editing, setEditing] = useState<Order | 'new' | null>(null)
  const [importing, setImporting] = useState<'csv' | 'excel'>()
  const [showCsv, setShowCsv] = useCsvImportVisibility()
  const [addingCustomer, setAddingCustomer] = useState(false)
  const [cancelling, setCancelling] = useState<Order>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const detail = useTransportRead<Order>(selectedId ? `${base}/orders/${selectedId}` : undefined, revision)
  const order = detail.data

  async function confirmOrder() {
    if (!order) return
    setBusy(true)
    setError('')
    setConfirmation('')
    try {
      await api(`${base}/orders/${order.id}/actions`, body('POST', { action: 'CONFIRM' }))
      setConfirmation(l('Order updated.', 'تم تحديث الطلب.'))
      refresh()
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  return <>
    {importing === 'excel' && <BulkExcelImport key={base} base={base + '/orders/import/excel'} locale={locale}
      csvVisibility={{ visible: showCsv, onChange: setShowCsv }}
      title={l('Upload orders from Excel', 'رفع الطلبات من Excel')}
      description={l('Check customer codes, pickup and delivery details, and rates before creating draft orders.',
        'تحقق من رموز العملاء وتفاصيل الاستلام والتسليم والأسعار قبل إنشاء مسودات الطلبات.')}
      onClose={() => setImporting(undefined)} onImported={() => { register.setStatus('DRAFT'); register.setSearch(''); refresh() }} />}
    {importing === 'csv' && <TransportOrderImport key={base} base={base} locale={locale} currency={currency} customers={lookups.customers}
      onClose={() => setImporting(undefined)} onCreated={created => {
        register.setStatus('DRAFT')
        register.setSearch('')
        setSelectedId(created.length === 1 ? created[0].id : '')
        const count = formattedNumber(created.length, locale)
        setConfirmation(l(`${count} draft orders imported.`, `تم استيراد ${count} مسودة طلب.`))
        refresh()
      }} />}
    {editing && <OrderEditor key={editing === 'new' ? 'new' : editing.id} base={base} order={editing === 'new' ? null : editing}
      locale={locale} currency={currency} customers={lookups.customers} defaultService={lookups.defaults?.defaultService} canViewHistory={canViewHistory}
      onCancel={() => setEditing(null)} onSave={async record => {
        const updating = editing !== 'new'
        const saved = await api<Order>(`${base}/orders${updating ? `/${editing.id}` : ''}`, body(updating ? 'PUT' : 'POST', record))
        setSelectedId(saved.id)
        setEditing(null)
        setConfirmation(l('Order saved.', 'تم حفظ الطلب.'))
        refresh()
      }} />}
    {addingCustomer && <CustomerEditor locale={locale} countryCode={countryCode} onCancel={() => setAddingCustomer(false)} onSave={async record => {
      await api(`${base}/customers`, body('POST', record))
      setAddingCustomer(false)
      setConfirmation(l('Customer added to the branch.', 'تمت إضافة العميل إلى الفرع.'))
      refresh()
    }} />}
    <TransportBoard title={l('Customer orders', 'طلبات العملاء')} actions={canCreate && <>
      <button className="secondary" type="button" onClick={() => setAddingCustomer(true)}>{l('+ Add customer', '+ إضافة عميل')}</button>
      {showCsv && <button className="secondary" type="button" disabled={!lookups.customers.length} onClick={() => {
        setImporting('csv'); setConfirmation('')
      }}>{l('Import CSV', 'استيراد CSV')}</button>}
      <button className="secondary" type="button" disabled={!lookups.customers.length} onClick={() => {
        setImporting('excel'); setConfirmation('')
      }}>{l('Upload Excel', 'رفع Excel')}</button>
      <button className="primary" type="button" onClick={() => { setEditing('new'); setConfirmation('') }} disabled={!lookups.customers.length}>{l('+ New order', '+ طلب جديد')}</button>
    </>}>
      {canCreate && !lookups.customers.length && <p className="tr-note">{l('Add a customer to book the first order in this branch.', 'أضف عميلاً لحجز أول طلب في هذا الفرع.')}</p>}
      {confirmation && <p role="status" className="tr-success">{confirmation}</p>}
      <SearchBar locale={locale} text={register.search} setText={register.setSearch} status={register.status} setStatus={register.setStatus}
        values={Object.keys(register.data?.statusCounts ?? {})} onRefresh={refresh} />
      <TransportRegister gridId="orders-register" locale={locale} rows={register.rows} columnQueryKeys={columnKeys}
        remote={register.grid(columns, columnKeys)} error={register.error}
        empty={register.filtersActive ? l('No orders match the current filters.', 'لا توجد طلبات تطابق عوامل التصفية الحالية.') : l('No orders have been booked in this branch.', 'لم تُحجز طلبات في هذا الفرع بعد.')}
        columns={[...columns.map(column => column.label), l('Action', 'الإجراء')]}
        row={item => <tr key={item.id}>
          <td><bdi><b>{item.reference}</b></bdi></td><td>{item.customerName}</td>
          <td><bdi>{item.pickupLocation}</bdi> {locale === 'ar' ? '←' : '→'} <bdi>{item.deliveryLocation}</bdi></td>
          <td>{item.cargoDescription}<small className="tr-secondary">{formattedNumber(item.weightTonnes, locale)} {l('t', 'طن')}</small></td>
          <td data-grid-value={item.pickupAt}>{displayTime(item.pickupAt, locale)}</td>
          <td data-grid-value={item.rate}>{money(item.rate, locale, currency)}</td><td><Status value={item.status} locale={locale} /></td>
          <td><button className="small-button" type="button" aria-pressed={selectedId === item.id} onClick={() => { setSelectedId(item.id); setError('') }}>{l('View details', 'عرض التفاصيل')}</button></td>
        </tr>} />
    </TransportBoard>
    {!order && <RecordReadFeedback locale={locale} loading={detail.loading} error={detail.failure} onClose={() => setSelectedId('')} />}
    {order && <EntryDrawer title={`${order.reference} · ${order.customerName}`}
      onClose={() => { setSelectedId(''); setError('') }} busy={busy} wide>
    <Block title={l('Order details', 'تفاصيل الطلب')} actions={<>
      <RecordHistoryButton base={base} kind="ORDER" id={order.id} title={order.reference} locale={locale} enabled={canViewHistory} />
      <button className="secondary" type="button" onClick={() => onNavigate('tracking', order.id)}>{l('Track order', 'تتبع الطلب')}</button>
      {order.loadId && <button className="secondary" type="button" onClick={() => onNavigate('loads', order.loadId ?? undefined)}>{l('Open load', 'فتح الحمولة')}</button>}
      {order.tripId && <button className="secondary" type="button" onClick={() => onNavigate('trips', order.tripId ?? undefined)}>{l('Open trip', 'فتح الرحلة')}</button>}
      {canCreate && order.status === 'BOOKED' && !order.tripId && !order.loadId &&
        <button className="primary" type="button" onClick={() => onNavigate('loads', order.id, 'new')}>{l('Plan load', 'تخطيط الحمولة')}</button>}
    </>}>
      <Facts entries={[
        { label: l('Status', 'الحالة'), value: <Status value={order.status} locale={locale} /> },
        { label: l('Customer reference', 'مرجع العميل'), value: order.customerReference },
        { label: l('Service / priority', 'الخدمة / الأولوية'), value: `${choiceLabel(serviceOptions, order.serviceType, locale)} · ${choiceLabel(priorities, order.priority, locale)}` },
        { label: l('Cargo', 'البضاعة'), value: order.cargoDescription },
        { label: l('Weight and quantity', 'الوزن والكمية'), value: `${formattedNumber(order.weightTonnes, locale)} ${l('t', 'طن')} · ${formattedNumber(order.quantity, locale)} ${choiceLabel(units, order.unit, locale)}` },
        { label: l('Equipment', 'المعدات'), value: choiceLabel(equipmentOptions, order.equipment, locale) },
        { label: l('Rate', 'السعر'), value: money(order.rate, locale, currency) },
        { label: l('Pickup', 'الاستلام'), value: <>{order.pickupLocation}<small className="tr-secondary">{displayTime(order.pickupAt, locale)} · {order.pickupContact || '—'}</small></> },
        { label: l('Delivery', 'التسليم'), value: <>{order.deliveryLocation}<small className="tr-secondary">{displayTime(order.deliveryAt, locale)} · {order.deliveryContact || '—'}</small></> },
        { label: l('Lane', 'المسار'), value: order.masterSnapshot?.lane ? optionName(order.masterSnapshot.lane, locale) : undefined },
        { label: l('Consignee', 'المرسل إليه'), value: order.masterSnapshot?.consignee ? optionName(order.masterSnapshot.consignee, locale) : undefined },
        { label: l('Handling unit', 'وحدة المناولة'), value: order.masterSnapshot?.package ? optionName(order.masterSnapshot.package, locale) : undefined },
        { label: l('Handling instructions', 'تعليمات المناولة'), value: order.instructions },
        { label: l('Cancellation reason', 'سبب الإلغاء'), value: order.cancellationReasonSnapshot &&
          `${order.cancellationReasonSnapshot.code} · ${optionName(order.cancellationReasonSnapshot, locale)}` },
        { label: l('Cancellation notes', 'ملاحظات الإلغاء'), value: order.cancellationNote },
      ]} />
      {error && <p className="tr-error" role="alert">{error}</p>}
      {canUpdate && ['DRAFT', 'BOOKED'].includes(order.status) && !order.tripId && !order.loadId &&
        <div className="tr-actions tr-submit">
          <button className="secondary" type="button" onClick={() => setEditing(order)}>{l('Edit order', 'تعديل الطلب')}</button>
          {order.status === 'DRAFT' && <button className="primary" type="button" onClick={() => void confirmOrder()} disabled={busy}>{l('Confirm booking', 'تأكيد الحجز')}</button>}
          <button className="secondary tr-danger" type="button" onClick={() => setCancelling(order)} disabled={busy}>{l('Cancel order', 'إلغاء الطلب')}</button>
        </div>}
    </Block>
    </EntryDrawer>}
    {cancelling && <CancellationDrawer base={base} endpoint={`${base}/orders/${cancelling.id}/actions`}
      locale={locale} title={l('Cancel order', 'إلغاء الطلب')} reference={cancelling.reference}
      onClose={() => setCancelling(undefined)} onSaved={() => {
        setCancelling(undefined); setError(''); setConfirmation(l('Order cancelled.', 'تم إلغاء الطلب.')); refresh()
      }} />}
  </>
}

export function LoadsWorkspace({
  base, locale, currency, canCreate, canUpdate, canViewHistory, refresh, onNavigate, revision, lookups, initialId, initialMode,
  allowSubhire, allowScheduling,
}: WorkspaceActions & { revision: number; lookups: Lookups; initialId?: string; initialMode?: 'new';
  allowSubhire: boolean; allowScheduling: boolean }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const register = useTransportRegister<LoadRegisterRow>({ base, kind: 'loads', locale, revision })
  const queue = useTransportRegister<Order>({ base, kind: 'orders', locale, revision, scope: { eligibleOnly: true } })
  const loadFields = transportRegisterColumns(locale, loadColumns, register.data?.statusCounts)
  const queueFields = transportRegisterColumns(locale, unplannedColumns)
  const loadKeys = loadFields.map(column => column.key)
  const queueKeys = queueFields.map(column => column.key)
  const [building, setBuilding] = useState(canCreate && initialMode === 'new')
  const [scheduling, setScheduling] = useState(false)
  const [packing, setPacking] = useState(false)
  const [ltl, setLtl] = useState(false)
  const [pickedOrders, setPickedOrders] = useState<Order[]>([])
  const [showSuggestions, setShowSuggestions] = useState(false)
  const [equipment, setEquipment] = useState('ANY')
  const [vehicleId, setVehicleId] = useState('')
  const [manualCapacity, setManualCapacity] = useState('')
  const [openId, setOpenId] = useState(initialMode ? '' : initialId ?? '')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [reallocation, setReallocation] = useState('')
  const [cancelling, setCancelling] = useState<Load>()
  const [reallocationRevision, setReallocationRevision] = useState(0)
  const linkedOrder = useTransportRead<Order>(initialId && initialMode === 'new' ? `${base}/orders/${initialId}` : undefined, 0)
  const detail = useTransportRead<Load>(openId ? `${base}/loads/${openId}` : undefined, revision)
  const current = detail.data
  const orderList = useTransportRead<{ rows: Order[] }>(current ? `${base}/orders/register?loadId=${current.id}&pageSize=200` : undefined, revision)
  const candidateLoads = useTransportRead<Load[]>(reallocation ? `${base}/loads` : undefined, revision)
  const planningOrders = useTransportRead<Order[]>(scheduling || ltl || packing || showSuggestions ? `${base}/orders` : undefined, revision)
  const planningTrips = useTransportRead<Trip[]>(packing || showSuggestions ? `${base}/trips` : undefined, revision)
  const eligible = queue.rows
  const eligibleTotal = queue.data?.statusCounts.BOOKED ?? 0
  const allEligible = planningOrders.data?.filter(order => order.status === 'BOOKED' && !order.loadId && !order.tripId) ?? []
  const picked = pickedOrders.map(order => order.id)
  const allOnPageSelected = eligible.length > 0 && eligible.every(order => picked.includes(order.id))
  const linkedOrders = orderList.data?.rows ?? []
  const capacity = lookups.vehicles.find(item => item.id === vehicleId)?.capacityTonnes ?? (manualCapacity ? Number(manualCapacity) : null)
  const weight = pickedOrders.reduce((sum, order) => sum + order.weightTonnes, 0)
  const revenue = pickedOrders.reduce((sum, order) => sum + order.rate, 0)
  const toggle = (order: Order) => setPickedOrders(previous => previous.some(value => value.id === order.id)
    ? previous.filter(value => value.id !== order.id) : [...previous, order])
  const selectPage = (checked: boolean) => setPickedOrders(previous => {
    const visible = new Set(eligible.map(order => order.id))
    const otherPages = previous.filter(order => !visible.has(order.id))
    return checked ? [...otherPages, ...eligible] : otherPages
  })
  const pageSelect = appText(locale, 'Select orders on this page', 'تحديد طلبات هذه الصفحة', 'Sélectionner les commandes de cette page')

  useEffect(() => {
    const order = linkedOrder.data
    if (order?.status === 'BOOKED' && !order.loadId && !order.tripId) {
      setPickedOrders(previous => previous.some(value => value.id === order.id) ? previous : [...previous, order])
    }
  }, [linkedOrder.data])

  function reviewSuggestion(suggestion: LoadSuggestion) {
    setPickedOrders(suggestion.orders)
    setEquipment(suggestion.equipment)
    setVehicleId(suggestion.vehicle.id)
    setManualCapacity('')
    setError('')
    setBuilding(true)
  }

  function closeBuilder() {
    setBuilding(false)
    setPickedOrders([])
    setEquipment('ANY')
    setVehicleId('')
    setManualCapacity('')
    setError('')
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    if (!pickedOrders.length) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const created = await api<Load>(`${base}/loads`, body('POST', {
        orderIds: pickedOrders.map(item => item.id),
        name: optionalText(form, 'name'),
        equipment: optionalText(form, 'equipment'),
        vehicleId: vehicleId || null,
        capacityTonnes: optionalNumber(form, 'capacityTonnes'),
      }))
      closeBuilder()
      setOpenId(created.id)
      setNotice(l('Load saved. Create a trip to assign and schedule its stops.', 'تم حفظ الحمولة. أنشئ رحلة لتعيين محطاتها وجدولتها.'))
      refresh()
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  return <>
    <Metrics entries={[
      { label: l('Unplanned orders', 'طلبات غير مخططة'), value: formattedNumber(eligibleTotal, locale) },
      { label: l('Available vehicles', 'المركبات المتاحة'), value: formattedNumber(lookups.vehicles.filter(vehicle => vehicle.availability === 'AVAILABLE').length, locale) },
      { label: l('Planned loads', 'الحمولات المخططة'), value: formattedNumber(register.data?.statusCounts.PLANNED ?? 0, locale) },
      { label: l('Assigned loads', 'الحمولات المعينة'), value: formattedNumber(register.data?.summary?.assignedLoads ?? 0, locale) },
    ]} />
    <Block className="transport-board" title={l('Unplanned orders', 'الطلبات غير المخططة')}
      actions={canCreate && <>
        <SelectField title={l('Equipment type', 'نوع المعدات')} value={equipment} onChange={event => setEquipment(event.target.value)}>
          {choices(equipmentOptions, locale)}
        </SelectField>
        {allowScheduling && <button type="button" className="secondary" disabled={!eligibleTotal || busy} onClick={()=>setScheduling(true)}>
          {l('One-click scheduling','الجدولة بنقرة واحدة')}
        </button>}
        <button type="button" className="secondary" disabled={!eligibleTotal || busy} onClick={()=>setPacking(true)}>
          {l('Fleet mix & 3D packing','مزيج الأسطول والتعبئة ثلاثية الأبعاد')}
        </button>
        <button type="button" className="secondary" disabled={eligibleTotal<2 || busy} onClick={()=>setLtl(true)}>
          {l('LTL consolidation','تجميع الشحنات الجزئية')}
        </button>
        <button type="button" className="primary" disabled={!eligibleTotal || busy}
          onClick={() => { setError(''); setBuilding(true) }}>{l('Build load', 'إنشاء الحمولة')}</button>
      </>}>
      <TransportRegister gridId="unplanned-orders" columnKeys={[...(canCreate ? ['select'] : []), 'order', 'route', 'cargo', 'appointments', 'rate', 'priority']}
        columnQueryKeys={[...(canCreate ? [undefined] : []), ...queueKeys]} locale={locale} rows={eligible}
        remote={queue.grid(queueFields, queueKeys)} error={queue.error}
        empty={queue.filtersActive ? l('No orders match the current filters.', 'لا توجد طلبات تطابق عوامل التصفية الحالية.')
          : l('No booked orders await load planning.', 'لا توجد طلبات محجوزة تنتظر تخطيط الحمولة.')}
        columns={[...(canCreate ? [<label className="tr-check">
          <input type="checkbox" checked={allOnPageSelected} disabled={busy || queue.loading || !eligible.length}
            aria-label={pageSelect} onChange={event => selectPage(event.target.checked)} />
          {l('All', 'الكل')}
        </label>] : []), l('Order / customer', 'الطلب / العميل'), l('Route', 'المسار'),
          l('Cargo / weight', 'البضاعة / الوزن'), l('Pickup / delivery window', 'نافذة الاستلام والتسليم'), l('Rate', 'السعر'), l('Priority', 'الأولوية')]}
        row={item => <tr key={item.id}>
          {canCreate && <td><input type="checkbox" checked={picked.includes(item.id)} disabled={busy}
            aria-label={l('Select order', 'حدد الطلب') + ' ' + item.reference} onChange={() => toggle(item)} /></td>}
          <td><bdi><b>{item.reference}</b></bdi><small className="tr-secondary">{item.customerName}</small></td>
          <td><bdi>{item.pickupLocation}</bdi> {locale === 'ar' ? '←' : '→'} <bdi>{item.deliveryLocation}</bdi></td>
          <td>{item.cargoDescription}<small className="tr-secondary">{formattedNumber(item.weightTonnes, locale)} {l('t', 'طن')}</small></td>
          <td data-grid-value={item.pickupAt}>{displayTime(item.pickupAt, locale)}<small className="tr-secondary">{displayTime(item.deliveryAt, locale)}</small></td>
          <td data-grid-value={item.rate}>{money(item.rate, locale, currency)}</td><td>{choiceLabel(priorities, item.priority, locale)}</td>
        </tr>} />
    </Block>
    {canCreate && allowScheduling && scheduling && (planningOrders.data ? <ScheduleDrawer base={base} locale={locale} currency={currency} eligible={allEligible} selected={picked} canViewHistory={canViewHistory}
      allowSubhire={allowSubhire} onClose={()=>setScheduling(false)} onApply={()=>{setPickedOrders([]);refresh()}} onTrip={id=>onNavigate('trips',id)} />
      : <RecordReadFeedback locale={locale} loading={planningOrders.loading} error={planningOrders.failure} onClose={() => setScheduling(false)} />)}
    {canCreate && ltl && (planningOrders.data ? <LtlDrawer base={base} locale={locale} orders={allEligible} selected={picked} onClose={()=>setLtl(false)}
      onApplied={load=>{ setLtl(false);setPickedOrders([]);setOpenId(load.id);setNotice(l('LTL load saved.','تم حفظ الحمولة المجمّعة.'));refresh() }} />
      : <RecordReadFeedback locale={locale} loading={planningOrders.loading} error={planningOrders.failure} onClose={() => setLtl(false)} />)}
    {canCreate && packing && (planningOrders.data && planningTrips.data ? <PackingDrawer orders={allEligible} vehicles={lookups.vehicles} trips={planningTrips.data} selection={picked}
      locale={locale} currency={currency} onClose={()=>setPacking(false)} onReview={(ids,vehicle)=>{
        setPacking(false)
        setPickedOrders(allEligible.filter(order => ids.includes(order.id)))
        setVehicleId(vehicle.id)
        setEquipment(vehicle.equipment || 'ANY')
        setManualCapacity('')
        setError('')
        setBuilding(true)
      }} /> : <RecordReadFeedback locale={locale} loading={planningOrders.loading || planningTrips.loading}
        error={planningOrders.failure || planningTrips.failure} onClose={() => setPacking(false)} />)}
    {canCreate && building && <EntryDrawer title={l('Build load', 'إنشاء الحمولة')}
      description={l('Select booked orders for a consolidated load.', 'اختر الطلبات المحجوزة لتجميعها في حمولة واحدة.')}
      onClose={closeBuilder} busy={busy} wide>
      <form onSubmit={submit}>
        <fieldset className="tr-grid" disabled={busy}>
          <legend>{l('Load details', 'تفاصيل الحمولة')}</legend>
          <TextField title={l('Load description', 'وصف الحمولة')} name="name" maxLength={150} />
          <SelectField title={l('Equipment type', 'نوع المعدات')} name="equipment" value={equipment}
            onChange={event => setEquipment(event.target.value)}>{choices(equipmentOptions, locale)}</SelectField>
          <SelectField searchable={locale} title={l('Vehicle for capacity check', 'المركبة للتحقق من السعة')} name="vehicleId" value={vehicleId} onChange={event => setVehicleId(event.target.value)}>
            <option value="">{l('Select later', 'اختر لاحقاً')}</option>{resources(lookups.vehicles, locale)}
          </SelectField>
          <TextField title={l('Planning capacity (tonnes)', 'السعة التخطيطية (طن)')} name="capacityTonnes" min="0.01" step="0.001" type="number"
            disabled={Boolean(vehicleId && lookups.vehicles.find(item => item.id === vehicleId)?.capacityTonnes)}
            value={manualCapacity} onChange={event => setManualCapacity(event.target.value)} />
        </fieldset>
        <Facts entries={[
          { label: l('Orders selected', 'الطلبات المحددة'), value: pickedOrders.length },
          { label: l('Selected weight / capacity', 'الوزن المحدد / السعة'), value: `${formattedNumber(weight, locale)} / ${formattedNumber(capacity, locale)} ${l('t', 'طن')}` },
          { label: l('Selected revenue', 'الإيرادات المحددة'), value: money(revenue, locale, currency) },
        ]} />
        <TransportRegister gridId="load-order-selection" locale={locale} rows={eligible}
          columnQueryKeys={[undefined, 'reference', 'route', 'cargoDescription', 'rate', 'priority']}
          remote={queue.grid(queueFields, queueKeys)} error={queue.error}
          empty={queue.filtersActive ? l('No orders match the current filters.', 'لا توجد طلبات تطابق عوامل التصفية الحالية.')
            : l('No booked orders await load planning.', 'لا توجد طلبات محجوزة تنتظر تخطيط الحمولة.')}
          columns={[<label className="tr-check"><input type="checkbox" checked={allOnPageSelected}
              aria-label={pageSelect} disabled={busy || queue.loading || !eligible.length}
              onChange={event => selectPage(event.target.checked)} />{l('All', 'الكل')}</label>, l('Order / customer', 'الطلب / العميل'),
            l('Pickup and delivery', 'الاستلام والتسليم'), l('Cargo', 'البضاعة'), l('Rate', 'السعر'), l('Priority', 'الأولوية')]}
          row={item => <tr key={item.id}>
              <td><input type="checkbox" checked={picked.includes(item.id)} disabled={busy} onChange={() => toggle(item)} aria-label={item.reference} /></td>
              <td><b>{item.reference}</b><small className="tr-secondary">{item.customerName}</small></td>
              <td>{item.pickupLocation} → {item.deliveryLocation}
                <small className="tr-secondary">{displayTime(item.pickupAt, locale)} → {displayTime(item.deliveryAt, locale)}</small></td>
              <td>{item.cargoDescription}<small className="tr-secondary">{formattedNumber(item.weightTonnes, locale)} {l('t', 'طن')} · {choiceLabel(equipmentOptions, item.equipment, locale)}</small></td>
              <td>{money(item.rate, locale, currency)}</td><td>{choiceLabel(priorities, item.priority, locale)}</td>
          </tr>} />
        {capacity != null && weight > capacity && <p className="tr-error" role="alert">{l('Selected weight exceeds planning capacity.', 'الوزن المحدد يتجاوز السعة التخطيطية.')}</p>}
        {error && <p className="tr-error" role="alert">{error}</p>}
        <div className="tr-actions tr-submit entry-actions">
          <button type="button" className="secondary" onClick={closeBuilder} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
          <button type="submit" className="primary" disabled={busy || !pickedOrders.length || (capacity !== null && weight > capacity)}>{l('Build load', 'إنشاء الحمولة')}</button>
        </div>
      </form>
    </EntryDrawer>}
    <div className="tr-two transport-planning-summary">
      <Block title={l('Capacity & compatibility checks', 'التحقق من السعة والتوافق')}>
        <Facts entries={[
          { label: l('Selected orders', 'الطلبات المحددة'), value: formattedNumber(pickedOrders.length, locale) },
          { label: l('Selected weight', 'الوزن المحدد'), value: formattedNumber(weight, locale) + ' ' + l('t', 'طن') },
          { label: l('Selected revenue', 'الإيراد المحدد'), value: money(revenue, locale, currency) },
        ]} />
        <p className="tr-note">{l('Choose a planning vehicle to check capacity before saving the load.', 'اختر مركبة تخطيط للتحقق من السعة قبل حفظ الحمولة.')}</p>
      </Block>
      <Block className="transport-planning-assistant" title={l('Planning assistant', 'مساعد التخطيط')}>
        <p className="tr-note">{l('Check order windows and equipment needs. Once the load has a trip, compare route costs and scheduled stops.', 'راجع مواقيت الطلبات والمعدات المطلوبة. بعد إنشاء رحلة للحمولة، قارن تكاليف المسار والمحطات المجدولة.')}</p>
        <button type="button" className="secondary" onClick={() => onNavigate('routes', current?.tripId ?? undefined)}>
          {l('Continue to route optimization', 'متابعة إلى تحسين المسار')}
        </button>
      </Block>
    </div>
    {showSuggestions && planningOrders.data && planningTrips.data
      ? <LoadSuggestionPanel orders={allEligible} vehicles={lookups.vehicles} trips={planningTrips.data} locale={locale} currency={currency}
          onReview={canCreate && !busy ? reviewSuggestion : undefined} />
      : <Block title={l('Suggested load groups', 'مجموعات الحمولات المقترحة')} className="load-suggestions">
        {showSuggestions && (planningOrders.failure || planningTrips.failure)
          ? <p role="alert" className="tr-error">{errorText(planningOrders.failure || planningTrips.failure, locale)}</p> : null}
        <button className="secondary" type="button" disabled={Boolean(showSuggestions && (planningOrders.loading || planningTrips.loading))}
          onClick={() => { if (showSuggestions) refresh(); else setShowSuggestions(true) }}>
          {showSuggestions && (planningOrders.loading || planningTrips.loading) ? l('Loading branch transport data…', 'جارٍ تحميل بيانات نقل الفرع…')
            : appText(locale, 'Show suggested load groups', 'عرض مجموعات الحمولات المقترحة', 'Afficher les groupes de chargement proposés')}
        </button>
      </Block>}
    <TransportBoard title={l('Saved loads', 'الحمولات المحفوظة')}>
      {notice && <p className="tr-success" role="status">{notice}</p>}
      {error && !building && <p className="tr-error" role="alert">{error}</p>}
      <SearchBar locale={locale} text={register.search} setText={register.setSearch} status={register.status} setStatus={register.setStatus}
        values={Object.keys(register.data?.statusCounts ?? {})} onRefresh={refresh} />
      <TransportRegister gridId="saved-loads" columnQueryKeys={loadKeys} locale={locale} rows={register.rows}
        remote={register.grid(loadFields, loadKeys)} error={register.error}
        empty={register.filtersActive ? l('No loads match the current filters.', 'لا توجد حمولات تطابق عوامل التصفية الحالية.') : l('No saved loads in this branch.', 'لا توجد حمولات محفوظة في هذا الفرع.')}
        columns={[...loadFields.map(column => column.label), l('Action', 'الإجراء')]}
        row={load => <tr key={load.id}>
          <td><b>{load.reference}</b><small className="tr-secondary">{load.name}</small></td>
          <td>{load.orderCount}</td><td data-grid-value={load.totalWeightTonnes}>{formattedNumber(load.totalWeightTonnes, locale)} / {formattedNumber(load.capacityTonnes, locale)}</td>
          <td>{load.vehicleName || choiceLabel(equipmentOptions, load.equipment, locale)}</td><td data-grid-value={load.totalRate}>{money(load.totalRate, locale, currency)}</td>
          <td><Status value={load.status} locale={locale} /></td>
          <td><button type="button" className="small-button" aria-pressed={openId === load.id} onClick={() => setOpenId(load.id)}>{l('Open load', 'فتح الحمولة')}</button></td>
        </tr>} />
    </TransportBoard>
    {!current && <RecordReadFeedback locale={locale} loading={detail.loading} error={detail.failure} onClose={() => setOpenId('')} />}
    {current && <EntryDrawer title={current.reference} description={current.name || undefined}
      onClose={() => setOpenId('')} wide>
    <Block title={l('Load details', 'تفاصيل الحمولة')} actions={<>
      <RecordHistoryButton base={base} kind="LOAD" id={current.id} title={current.reference} locale={locale} enabled={canViewHistory} />
      {current.status === 'PLANNED' && !current.tripId && canCreate &&
        <button type="button" className="primary" onClick={() => onNavigate('trips', current.id, 'new')}>{l('Create trip from load', 'إنشاء رحلة من الحمولة')}</button>}
      {canUpdate && current.status==='PLANNED' && !current.tripId && current.orderIds.length>0 &&
        <button type="button" className="secondary" disabled={busy} onClick={()=>setReallocation(current.id)}>
          {l('Reallocate orders','إعادة تخصيص الطلبات')}
        </button>}
      {current.tripId && <>
        <button type="button" className="primary" onClick={() => onNavigate('trips', current.tripId ?? undefined)}>{l('Open trip', 'فتح الرحلة')}</button>
        <button type="button" className="secondary" onClick={() => onNavigate('routes', current.tripId ?? undefined)}>{l('Compare routes', 'مقارنة المسارات')}</button>
      </>}
      {canUpdate && current.status === 'PLANNED' && !current.tripId &&
        <button type="button" className="secondary tr-danger" onClick={() => setCancelling(current)} disabled={busy}>{l('Cancel load', 'إلغاء الحمولة')}</button>}
    </>}>
      <Facts entries={[
        { label: l('Orders', 'الطلبات'), value: current.orderIds.length },
        { label: l('Total weight', 'الوزن الإجمالي'), value: `${formattedNumber(current.totalWeightTonnes, locale)} ${l('t', 'طن')}` },
        { label: l('Load revenue', 'إيرادات الحمولة'), value: money(current.totalRate, locale, currency) },
        { label: l('Status', 'الحالة'), value: <Status value={current.status} locale={locale} /> },
        { label: l('Cancellation reason', 'سبب الإلغاء'), value: current.cancellationReasonSnapshot &&
          `${current.cancellationReasonSnapshot.code} · ${optionName(current.cancellationReasonSnapshot, locale)}` },
        { label: l('Cancellation notes', 'ملاحظات الإلغاء'), value: current.cancellationNote },
      ]} />
      {orderList.loading && !orderList.data && <p className="tr-note" role="status">{l('Loading branch transport data…', 'جارٍ تحميل بيانات نقل الفرع…')}</p>}
      {!!orderList.failure && <p className="tr-error" role="alert">{errorText(orderList.failure, locale)}</p>}
      <ul className="tr-linked">{current.orderIds.map(id => {
        const order = linkedOrders.find(item => item.id === id)
        return order ? <li key={id}>
          <div><b>{order.reference} · {order.customerName}</b><small className="tr-secondary">{order.pickupLocation} → {order.deliveryLocation}</small></div>
          <button type="button" className="small-button" onClick={() => onNavigate('orders', id)}>{l('Open order', 'فتح الطلب')}</button>
        </li> : null
      })}</ul>
      <LoadReallocationHistory key={current.id} base={base} load={current} locale={locale} revision={reallocationRevision}/>
      {cancelling && <CancellationDrawer base={base} endpoint={`${base}/loads/${cancelling.id}/actions`}
        locale={locale} title={l('Cancel load', 'إلغاء الحمولة')} reference={cancelling.reference}
        explanation={l('The orders assigned to this load will return to planning.', 'ستعود الطلبات المعيّنة لهذه الحمولة إلى التخطيط.')}
        onClose={() => setCancelling(undefined)} onSaved={() => {
          setCancelling(undefined); setError(''); setNotice(l('Load cancelled. Booked orders can be planned again.',
            'تم إلغاء الحمولة. يمكن إعادة تخطيط الطلبات المحجوزة.')); refresh()
        }} />}
      {canUpdate && reallocation===current.id && (candidateLoads.data && orderList.data ? <LoadReallocationDrawer key={current.id} base={base} source={current}
        orders={linkedOrders} candidates={candidateLoads.data.filter(load=>load.id!==current.id && load.status==='PLANNED' && !load.tripId)}
        vehicles={lookups.vehicles} canCreate={canCreate} locale={locale} onClose={()=>setReallocation('')}
        onApplied={receipt=>{
          setReallocation('')
          const target=receipt.evidence.targetAfter?.reference
          setNotice(target ? l(`Orders moved to ${target}.`,`تم نقل الطلبات إلى ${target}.`)
            : l('Orders returned to the planning queue.','تمت إعادة الطلبات إلى قائمة التخطيط.'))
          setReallocationRevision(value=>value+1)
          refresh()
        }}/> : <RecordReadFeedback locale={locale} loading={candidateLoads.loading || orderList.loading}
          error={candidateLoads.failure || orderList.failure} onClose={() => setReallocation('')} />)}
    </Block>
    </EntryDrawer>}
  </>
}
