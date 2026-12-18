import { api } from './api'
import { serviceOptions, units } from './transport-model'
import type { Locale } from './transport-model'

export type MasterKind = 'LOCATION' | 'ZONE' | 'LANE' | 'CONSIGNEE' | 'COMMODITY' | 'HANDLING_UNIT'
  | 'MILESTONE_TEMPLATE' | 'REASON_CODE' | 'DOCUMENT_TYPE' | 'CHARGE_CODE' | 'EXPENSE_CODE' | 'GPS_DEVICE' | 'CONTAINER'
  | 'DEPARTMENT' | 'MEASUREMENT_UNIT' | 'SUPPLIER' | 'FOREMAN' | 'SALESPERSON' | 'VESSEL' | 'CONSIGNOR'
  | 'VEHICLE_TYPE' | 'TRAILER_TYPE' | 'PART_TYPE' | 'TAX_CATEGORY'
export type MasterTaxComponent = { code: string; name: string; nameAr?: string | null; rate: number }
export type MasterValue = string | number | boolean | string[] | MasterTaxComponent[] | null
export type MasterRecord = {
  id: string
  kind: MasterKind
  code: string
  name: string
  nameAr: string | null
  active: boolean
  version: number
  details: Record<string, MasterValue>
}
export type MasterRefs = Partial<Record<'pickupLocationId' | 'deliveryLocationId' | 'laneId' | 'consigneeId' |
  'commodityId' | 'packageId' | 'milestoneTemplateId', string | null>>
export type MasterChoice = { id: string; code: string; name: string; nameAr?: string | null; active?: boolean }
export type Words = readonly [string, string, string?]
type Choice = readonly [string, string, string]
type Field = {
  key: string
  label: Words
  type?: 'text' | 'number' | 'time' | 'check' | 'email' | 'area'
  options?: readonly Choice[]
  multiple?: boolean
  relation?: MasterKind | 'CUSTOMER' | 'VEHICLE' | 'TRAILER' | 'CONNECTOR'
  required?: boolean
  min?: number
  max?: number
  integer?: boolean
  defaultValue?: MasterValue
}
type CatalogEntry = { title: Words; sections?: Words; fields: readonly Field[] }

export const words = (locale: Locale, labels: Words) => locale === 'ar' ? labels[1] : locale === 'fr' ? labels[2] ?? labels[0] : labels[0]
export const optionName = (entry: MasterChoice, locale: Locale) => locale === 'ar' && entry.nameAr ? entry.nameAr : entry.name
export const workspaceMasterUrl = (tenantId: string, branchId: string) => `/api/v1/tenants/${tenantId}/branches/${branchId}/master-data`
export const transportMasterUrl = (base: string) => base.replace(/\/transport$/, '/master-data')
export const masterText = (entry: MasterRecord | undefined, field: string) => {
  const value = entry?.details[field]
  return typeof value === 'string' ? value : ''
}
export const masterNumber = (entry: MasterRecord | undefined, field: string) => {
  const value = entry?.details[field]
  return typeof value === 'number' ? value : undefined
}
export function readMasters(url: string, kind?: MasterKind, signal?: AbortSignal) {
  return api<MasterRecord[]>(url + (kind ? `?kind=${kind}` : ''), { signal })
}

export const costCategories = [
  ['FUEL', 'Fuel', 'الوقود'], ['DRIVER', 'Driver', 'السائق'], ['MAINTENANCE', 'Maintenance', 'الصيانة'],
  ['PARTS', 'Parts', 'قطع الغيار'], ['LABOUR', 'Workshop labour', 'عمالة الورشة'], ['TYRES', 'Tyres', 'الإطارات'],
  ['TOLLS', 'Tolls', 'رسوم الطرق'], ['SUBCONTRACTOR', 'Subcontractor', 'المقاول من الباطن'], ['LOADING', 'Loading', 'التحميل'],
  ['UNLOADING', 'Unloading', 'التفريغ'], ['INSURANCE', 'Insurance', 'التأمين'], ['LEASE_DEPRECIATION', 'Lease / depreciation', 'الإيجار / الإهلاك'],
  ['OWNERSHIP', 'Ownership', 'الملكية'], ['OTHER', 'Other', 'أخرى'],
] as const satisfies readonly Choice[]

const dimensions = (unit: 'cm' | 'm'): Field[] => [
  { key: unit === 'cm' ? 'lengthCm' : 'lengthM', label: [`Length (${unit})`, unit === 'cm' ? 'الطول (سم)' : 'الطول (م)'], type: 'number', min: 0.01 },
  { key: unit === 'cm' ? 'widthCm' : 'widthM', label: [`Width (${unit})`, unit === 'cm' ? 'العرض (سم)' : 'العرض (م)'], type: 'number', min: 0.01 },
  { key: unit === 'cm' ? 'heightCm' : 'heightM', label: [`Height (${unit})`, unit === 'cm' ? 'الارتفاع (سم)' : 'الارتفاع (م)'], type: 'number', min: 0.01 },
]
const serviceTypes = serviceOptions.map(option => [option.value, option.en, option.ar] as const)
const quantityUnits = units.map(option => [option.value, option.en, option.ar] as const)
const bases = [
  ['FIXED', 'Fixed', 'ثابت'], ['PER_TRIP', 'Per trip', 'لكل رحلة'], ['PER_KM', 'Per kilometre', 'لكل كيلومتر'], ['PER_TONNE', 'Per tonne', 'لكل طن'],
  ['PER_PALLET', 'Per pallet', 'لكل منصة نقالة'], ['PER_DAY', 'Per day', 'لكل يوم'], ['PER_HOUR', 'Per hour', 'لكل ساعة'], ['PERCENT', 'Percentage', 'نسبة مئوية'],
] as const satisfies readonly Choice[]

const description: Field = { key: 'description', label: ['Description', 'الوصف'] }
const partyAddress: Field[] = [
  { key: 'countryCode', label: ['Country code', 'رمز البلد'] },
  { key: 'city', label: ['City', 'المدينة'] },
  { key: 'address', label: ['Street address', 'عنوان الشارع'], type: 'area' },
  { key: 'postalCode', label: ['Postal code', 'الرمز البريدي'] },
]
const employeeFields: Field[] = [
  { key: 'departmentId', label: ['Department', 'القسم'], relation: 'DEPARTMENT' },
  { key: 'contactPhone', label: ['Phone', 'الهاتف'] },
  { key: 'email', label: ['Email', 'البريد الإلكتروني'], type: 'email' },
]

export const catalog: Record<MasterKind, CatalogEntry> = {
  DEPARTMENT: { title: ['Departments', 'الأقسام'], fields: [description] },
  MEASUREMENT_UNIT: { title: ['Measurement units', 'وحدات القياس'], fields: [
    {key:'symbol',label:['Symbol','الرمز']},
    {key:'dimension',label:['Measure','نوع القياس'],required:true,options:[
      ['COUNT','Count','العدد'],['WEIGHT','Weight','الوزن'],['VOLUME','Volume','الحجم'],['LENGTH','Length','الطول'],['TIME','Time','الوقت'],
    ]},
    {key:'conversionFactor',label:['Factor to base unit','معامل التحويل إلى الوحدة الأساسية'],type:'number',min:0.000001,max:1000000,required:true},
  ]},
  SUPPLIER: { title: ['Suppliers', 'الموردون'], fields: [...partyAddress,
    {key:'contactName',label:['Contact name','اسم جهة الاتصال']},
    {key:'contactPhone',label:['Phone','الهاتف']},
    {key:'email',label:['Email','البريد الإلكتروني'],type:'email'},
    {key:'taxRegistration',label:['Tax registration','التسجيل الضريبي']},
    {key:'paymentTermsDays',label:['Payment term in days','مدة السداد بالأيام'],type:'number',integer:true,min:0,max:365},
  ]},
  FOREMAN: { title: ['Workshop foremen', 'مشرفو الورشة'], fields: employeeFields },
  SALESPERSON: { title: ['Salespeople', 'مندوبو المبيعات'], fields: employeeFields },
  VESSEL: { title: ['Vessels', 'السفن'], fields: [
    {key:'imo',label:['IMO number','رقم المنظمة البحرية الدولية']},
    {key:'flagCountry',label:['Flag country code','رمز بلد العلم']},
    {key:'operator',label:['Vessel operator','مشغل السفينة']},
  ]},
  CONSIGNOR: { title: ['Consignors', 'المرسلون'], fields: [
    {key:'customerId',label:['Customer','العميل'],relation:'CUSTOMER',required:true},
    ...partyAddress.map(field => field.key==='city' ? {...field,required:true} : field),
    {key:'contactPhone',label:['Phone','الهاتف']}, {key:'sitePhone',label:['Site phone','هاتف الموقع']},
    {key:'fax',label:['Fax','الفاكس']}, {key:'website',label:['Website','الموقع الإلكتروني']},
  ]},
  VEHICLE_TYPE: { title: ['Vehicle types', 'أنواع المركبات'], fields: [description] },
  TRAILER_TYPE: { title: ['Trailer types', 'أنواع المقطورات'], fields: [description] },
  PART_TYPE: { title: ['Part types', 'أنواع القطع'], fields: [description] },
  LOCATION: { title: ['Locations', 'المواقع'], fields: [
    { key: 'type', label: ['Site type', 'نوع الموقع'], options: [
      ['WAREHOUSE', 'Warehouse', 'مستودع'], ['HUB', 'Hub', 'مركز توزيع'], ['PORT', 'Port', 'ميناء'], ['BORDER', 'Border crossing', 'معبر حدودي'],
      ['CUSTOMER_SITE', 'Customer site', 'موقع العميل'], ['OTHER', 'Other', 'أخرى'],
    ] },
    { key: 'zoneId', label: ['Zone', 'المنطقة'], relation: 'ZONE' },
    { key: 'address', label: ['Address', 'العنوان'], type: 'area' },
    { key: 'latitude', label: ['Latitude', 'خط العرض'], type: 'number', min: -90, max: 90 },
    { key: 'longitude', label: ['Longitude', 'خط الطول'], type: 'number', min: -180, max: 180 },
    { key: 'geofenceRadiusM', label: ['Geofence radius (m)', 'نصف قطر النطاق الجغرافي (م)'], type: 'number', min: 1, integer: true },
    { key: 'operatingFrom', label: ['Opens at', 'وقت الفتح'], type: 'time' },
    { key: 'operatingTo', label: ['Closes at', 'وقت الإغلاق'], type: 'time' },
    { key: 'contactName', label: ['Site contact', 'جهة اتصال الموقع'] },
    { key: 'contactPhone', label: ['Site telephone', 'هاتف الموقع'] },
    { key: 'dwellMinutes', label: ['Expected dwell (minutes)', 'مدة التوقف المتوقعة (دقيقة)'], type: 'number', min: 0, integer: true },
    { key: 'dockInstructions', label: ['Dock and unloading instructions', 'تعليمات الرصيف والتفريغ'], type: 'area' },
  ] },
  ZONE: { title: ['Zones and regions', 'المناطق والأقاليم'], fields: [
    { key: 'region', label: ['Region / emirate', 'الإقليم / الإمارة'] },
    { key: 'countryCode', label: ['Country code', 'رمز البلد'] },
  ] },
  LANE: { title: ['Lanes and corridors', 'المسارات والممرات'], fields: [
    { key: 'originId', label: ['Origin site', 'موقع المنشأ'], relation: 'LOCATION', required: true },
    { key: 'destinationId', label: ['Destination site', 'موقع الوجهة'], relation: 'LOCATION', required: true },
    { key: 'distanceKm', label: ['Standard distance (km)', 'المسافة القياسية (كم)'], type: 'number', min: 0.01 },
    { key: 'transitMinutes', label: ['Standard transit (minutes)', 'مدة العبور القياسية (دقيقة)'], type: 'number', min: 1, integer: true },
    { key: 'tollCheckpoints', label: ['Toll checkpoints', 'بوابات رسوم الطرق'], type: 'area' },
  ] },
  CONSIGNEE: { title: ['Consignees', 'المرسل إليهم'], fields: [
    { key: 'customerId', label: ['Customer', 'العميل'], relation: 'CUSTOMER', required: true },
    { key: 'locationId', label: ['Delivery site', 'موقع التسليم'], relation: 'LOCATION', required: true },
    { key: 'contactName', label: ['Receiver / contact', 'المستلم / جهة الاتصال'] },
    { key: 'contactPhone', label: ['Telephone', 'الهاتف'] },
    { key: 'contactEmail', label: ['Email', 'البريد الإلكتروني'], type: 'email' },
    { key: 'podMethod', label: ['Default proof of delivery', 'طريقة إثبات التسليم الافتراضية'], options: [
      ['SIGNATURE', 'Signature', 'توقيع'], ['STAMP', 'Stamp', 'ختم'], ['OTP', 'One-time code', 'رمز تحقق لمرة واحدة'],
      ['DIGITAL_CONFIRMATION', 'Digital confirmation', 'تأكيد رقمي'], ['NONE', 'No specific method', 'لا توجد طريقة محددة'],
    ] },
  ] },
  COMMODITY: { title: ['Commodities and SKUs', 'البضائع والأصناف'], fields: [
    { key: 'unit', label: ['Base unit', 'الوحدة الأساسية'], options: quantityUnits }, ...dimensions('cm'),
    { key: 'unitWeightKg', label: ['Unit weight (kg)', 'وزن الوحدة (كغ)'], type: 'number', min: 0.001 },
    { key: 'temperatureClass', label: ['Temperature class', 'فئة درجة الحرارة'], options: [
      ['AMBIENT', 'Ambient', 'عادية'], ['CHILLED', 'Chilled', 'مبردة'], ['FROZEN', 'Frozen', 'مجمدة'],
    ] },
    { key: 'minTemperatureC', label: ['Minimum temperature (°C)', 'أدنى درجة حرارة (°م)'], type: 'number' },
    { key: 'maxTemperatureC', label: ['Maximum temperature (°C)', 'أقصى درجة حرارة (°م)'], type: 'number' },
    { key: 'hazmat', label: ['Dangerous goods', 'بضائع خطرة'], type: 'check' },
    { key: 'hazmatClass', label: ['Dangerous goods classification', 'تصنيف البضائع الخطرة'] },
  ] },
  HANDLING_UNIT: { title: ['Handling units', 'وحدات المناولة'], fields: [
    ...dimensions('cm'), { key: 'tareKg', label: ['Empty weight (kg)', 'الوزن الفارغ (كغ)'], type: 'number', min: 0 },
    { key: 'maxStackLayers', label: ['Maximum stack layers', 'الحد الأقصى لطبقات التكديس'], type: 'number', min: 1, integer: true },
    { key: 'stackable', label: ['May be stacked', 'قابلة للتكديس'], type: 'check' },
    { key: 'rotatable', label: ['May be rotated', 'قابلة للتدوير'], type: 'check' },
  ] },
  MILESTONE_TEMPLATE: { title: ['Milestone templates', 'قوالب مراحل الرحلة'], fields: [
    { key: 'serviceType', label: ['Service type', 'نوع الخدمة'], options: serviceTypes },
    { key: 'steps', label: ['Milestones', 'مراحل الرحلة'], multiple: true, required: true, options: [
      ['ORDER_CREATED', 'Order created', 'إنشاء الطلب'], ['BOOKED', 'Booked', 'تم الحجز'], ['DISPATCHED', 'Dispatched', 'الإرسال'],
      ['ARRIVED_PICKUP', 'Arrived at pickup', 'الوصول إلى الاستلام'], ['PICKUP_COMPLETED', 'Pickup completed', 'اكتمال الاستلام'],
      ['IN_TRANSIT', 'In transit', 'قيد النقل'], ['ARRIVED_DELIVERY', 'Arrived for delivery', 'الوصول إلى التسليم'],
      ['POD_RECORDED', 'Proof of delivery recorded', 'تسجيل إثبات التسليم'],
      ['PARTIAL_DELIVERY_RECORDED', 'Partially delivered', 'تم التسليم جزئياً'],
      ['DELIVERED', 'Delivered', 'تم التسليم'], ['CLOSED', 'Closed', 'مغلقة'],
    ] },
    { key: 'slaMinutes', label: ['Service target (minutes)', 'المدة المستهدفة للخدمة (دقيقة)'], type: 'number', min: 1, integer: true },
    { key: 'evidence', label: ['Evidence guidance', 'إرشادات الإثبات'], type: 'area' },
  ] },
  REASON_CODE: { title: ['Reason codes', 'رموز الأسباب'], fields: [
    { key: 'context', label: ['Use in', 'مجال الاستخدام'], required: true, options: [
      ['DELAY', 'Delay', 'تأخير'], ['FAILED_DELIVERY', 'Failed delivery', 'تعذّر التسليم'], ['PARTIAL_DELIVERY', 'Partial delivery', 'تسليم جزئي'],
      ['RETURN', 'Return', 'إرجاع'], ['DAMAGE', 'Damage', 'تلف'], ['HOLD', 'Hold', 'تعليق'], ['CANCELLATION', 'Cancellation', 'إلغاء'],
    ] },
    { key: 'requiresNotes', label: ['Require explanatory notes', 'يتطلب ملاحظات توضيحية'], type: 'check' },
  ] },
  DOCUMENT_TYPE: { title: ['Compliance requirement types', 'أنواع متطلبات الامتثال'], fields: [
    { key: 'appliesTo', label: ['Applies to', 'ينطبق على'], required: true, options: [
      ['VEHICLE', 'Vehicle', 'مركبة'], ['TRAILER', 'Trailer', 'مقطورة'], ['DRIVER', 'Driver', 'سائق'],
      ['CARRIER', 'Carrier', 'ناقل'], ['TRIP', 'Trip', 'رحلة'], ['LANE', 'Lane', 'مسار'],
    ] },
    { key: 'validityDays', label: ['Validity (days)', 'مدة الصلاحية (أيام)'], type: 'number', min: 1, integer: true },
    { key: 'reminderDays', label: ['Reminder before expiry (days)', 'التذكير قبل انتهاء الصلاحية (أيام)'], type: 'number', min: 0, integer: true },
    { key: 'blocking', label: ['Blocks dispatch if expired', 'يمنع الإرسال عند انتهاء الصلاحية'], type: 'check' },
    { key: 'evidence', label: ['Required evidence', 'الإثبات المطلوب'], type: 'area' },
  ] },
  CHARGE_CODE: { title: ['Charge codes', 'رموز الرسوم'], fields: [
    { key: 'usage', label: ['Use for', 'يُستخدم في'], required: true, options: [
      ['SELL', 'Customer billing', 'فوترة العملاء'], ['BUY', 'Purchases / vendor billing', 'الشراء / فواتير الموردين'],
      ['BOTH', 'Customer and vendor billing', 'فوترة العملاء والموردين'],
    ] },
    { key: 'basis', label: ['Default billing basis', 'أساس الفوترة الافتراضي'], required: true, options: bases },
    { key: 'unit', label: ['Billing unit code', 'رمز وحدة الفوترة'], required: true },
    { key: 'taxCategoryId', label: ['Tax category', 'الفئة الضريبية', 'Catégorie fiscale'], relation: 'TAX_CATEGORY' },
  ] },
  TAX_CATEGORY: { title: ['Tax categories', 'الفئات الضريبية', 'Catégories fiscales'], fields: [] },
  EXPENSE_CODE: { title: ['Expense codes', 'رموز المصروفات'], fields: [
    { key: 'costCategory', label: ['Cost allocation category', 'فئة توزيع التكلفة'], required: true, options: costCategories },
  ] },
  CONTAINER: { title: ['Containers', 'الحاويات'], fields: [
    { key: 'sizeFt', label: ['Size (ft)', 'الحجم (قدم)'], type: 'number', min: 20, max: 45, integer: true, required: true },
    { key: 'containerType', label: ['Container type', 'نوع الحاوية'], required: true, options: [
      ['DRY', 'Dry', 'جافة'], ['REEFER', 'Reefer', 'مبردة'], ['OPEN_TOP', 'Open top', 'مفتوحة من الأعلى'], ['FLAT_RACK', 'Flat rack', 'مسطحة'], ['TANK', 'Tank', 'صهريج'],
      ['OTHER', 'Other', 'أخرى'],
    ] },
    { key: 'tareTonnes', label: ['Empty weight (t)', 'الوزن الفارغ (طن)'], type: 'number', min: 0.001, required: true },
    { key: 'maxPayloadTonnes', label: ['Maximum payload (t)', 'الحمولة القصوى (طن)'], type: 'number', min: 0.001 },
    { key: 'trailerId', label: ['Assigned trailer', 'المقطورة المخصصة'], relation: 'TRAILER' },
  ] },
  GPS_DEVICE: { title: ['GPS devices', 'أجهزة تتبع المركبات'], fields: [
    { key: 'imei', label: ['IMEI', 'رقم IMEI'] }, { key: 'serial', label: ['Hardware serial', 'الرقم التسلسلي'] },
    { key: 'model', label: ['Model', 'الطراز'] }, { key: 'protocol', label: ['Protocol', 'البروتوكول'] },
    { key: 'simNumber', label: ['SIM number', 'رقم شريحة الاتصال'] },
    { key: 'vehicleId', label: ['Assigned vehicle', 'المركبة المخصصة'], relation: 'VEHICLE' },
    { key: 'connectorId', label: ['GPS connector', 'موصل نظام التتبع'], relation: 'CONNECTOR' },
  ] },
}
