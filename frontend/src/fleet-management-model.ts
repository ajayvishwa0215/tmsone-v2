import { regionalDate } from './regional'
import type { Choice, Locale, Resource } from './transport-model'
import { formatLocale, choiceLabel, label } from './transport-model'

export type FleetPage = 'vehicles' | 'drivers' | 'compliance'
export type FleetContext = {
  id: string; code: string; name: string; nameAr: string | null; timezone: string; currency: string; localDateTime: string
  defaults?: { defaultDriverPay: string; defaultOwnership: string }
}

export type AssetRegistration = {
  make?: string; model?: string; engineNumber?: string; country?: string; state?: string
  accountReference?: string; insurancePolicy?: string; depreciationPct?: number
  compartments?: number; fittings?: string; productDescription?: string
}
export type FleetResource = Resource & {
  registration?: AssetRegistration
  id: string; kind: 'VEHICLE' | 'TRAILER' | 'DRIVER'; code: string; name: string
  vehicleClass: string | null; ownership: string | null; equipment: string | null; vin: string | null
  configuration: string | null; capacityTonnes: number | null; capacityPallets: number | null
  tyreCount: number | null
  inServiceDate: string | null; acquisitionCost: number | null; odometerKm: number | null
  expiryDate: string | null; insuranceExpiry: string | null; licenseNumber: string | null
  qualification: string | null; phone: string | null; email: string | null; medicalExpiry: string | null
  payBasis: string | null; payRate: number | null; emergencyContact: string | null; notes: string | null
  manualState: string; availability: string; effectiveAvailability: string; readinessReason: string
  fuelType?: string | null
}

export type FleetTrip = { id: string; reference: string; status: string; plannedDispatchAt: string | null }
export type AvailabilityEvent = {
  id: string; previousState: string; state: string; effectiveFrom: string; reason: string; relatedTripId: string | null
  relatedTripReference: string | null; relatedWorkOrder: string | null; notes: string | null; actorName: string
}
export type FleetResourceDetail = { resource: FleetResource; trips: FleetTrip[]; availabilityHistory: AvailabilityEvent[] }

export type ComplianceKind = 'DOCUMENT' | 'INSPECTION' | 'INCIDENT'
export type FleetComplianceRecord = {
  id: string; reference: string; resourceId: string; resourceName: string; resourceCode: string; resourceKind: string
  parentId: string | null; parentReference: string | null; recordType: ComplianceKind; requirement: string
  dueDate: string; validUntil: string | null; priority: string; status: string; owner: string; externalReference: string | null
  notes: string | null; blocking: boolean; dispatchBlocked: boolean; daysRemaining: number | null
  documentTypeId?: string | null; documentTypeCode?: string | null
}
export type FleetComplianceDetail = {
  record: FleetComplianceRecord
  events: { id: string; type: string; detail: string | null; actorName: string | null; createdAt: string }[]
  evidence: { id: string; fileName: string; contentType: string; description: string | null; size: number; createdAt: string }[]
  followUps: FleetComplianceRecord[]
}

export type FleetComplianceRules = {
  reminderDays: number; attentionDays: number; urgentDays: number; blockExpiredDocuments: boolean
  blockCriticalDefects: boolean; requireClosureEvidence: boolean
}

const option = (value: string, en: string, ar: string): Choice => ({ value, en, ar })

export const fleetOwnership = [option('OWNED', 'Owned', 'مملوكة'), option('LEASED', 'Leased', 'مستأجرة'), option('SUBCONTRACTED', 'Subcontracted', 'متعاقد عليها')]
export const fleetKinds = [option('VEHICLE', 'Vehicle', 'مركبة'), option('TRAILER', 'Trailer', 'مقطورة'), option('DRIVER', 'Driver', 'سائق')]
export const fleetClasses = [
  option('PRIME_MOVER', 'Prime mover', 'قاطرة'), option('TRAILER', 'Trailer', 'مقطورة'), option('REFRIGERATED', 'Refrigerated', 'مبردة'),
  option('FLATBED', 'Flatbed', 'مسطحة'), option('TANKER', 'Tanker', 'صهريج'), option('LOWBED', 'Lowbed', 'منخفضة'),
  option('BOX_TRUCK', 'Box truck', 'شاحنة مغلقة'), option('OTHER', 'Other', 'أخرى'),
]
export const fleetStates = [
  option('AVAILABLE', 'Available', 'متاح'), option('ON_TRIP', 'On trip', 'في رحلة'), option('WORKSHOP', 'Workshop', 'في الورشة'),
  option('INSPECTION_HOLD', 'Inspection hold', 'موقوف للفحص'), option('OUT_OF_SERVICE', 'Out of service', 'خارج الخدمة'), option('OFF_DUTY', 'Off duty', 'خارج الدوام'),
]
export const fleetReasons = [
  option('TRIP_ASSIGNMENT', 'Trip assignment', 'تعيين رحلة'), option('WORKSHOP_REPAIR', 'Workshop repair', 'إصلاح في الورشة'),
  option('INSPECTION', 'Inspection', 'الفحص'), option('BREAKDOWN', 'Breakdown', 'عطل'),
  option('COMPLIANCE_HOLD', 'Compliance hold', 'إيقاف الامتثال'), option('SHIFT', 'Shift change', 'تغيير الوردية'), option('OTHER', 'Other', 'أخرى'),
]
export const fleetReadiness = [
  option('READY', 'Ready to dispatch', 'جاهز للإرسال'), option('ACTIVE_TRIP', 'Active trip', 'رحلة نشطة'),
  option('BASE_STATUS', 'Manual availability setting', 'حالة التوفر اليدوية'), option('WORK_ORDER', 'Open workshop hold', 'إيقاف بسبب أمر عمل'),
  option('COMPLIANCE', 'Compliance requirement', 'متطلب امتثال'), option('EXPIRY', 'Expired credential', 'وثيقة منتهية'),
  option('TYRE', 'Tyre service hold', 'إيقاف لصيانة الإطارات'),
]
export const fleetPay = [
  option('SALARY', 'Salary', 'راتب'), option('PER_TRIP', 'Per trip', 'لكل رحلة'), option('PER_DAY', 'Per day', 'لكل يوم'),
  option('PER_KM', 'Per km', 'لكل كيلومتر'), option('HOURLY', 'Hourly', 'بالساعة'),
]
export const complianceKinds = [option('DOCUMENT', 'Licence / permit', 'رخصة أو تصريح'), option('INSPECTION', 'Inspection', 'فحص'), option('INCIDENT', 'Safety event', 'حدث سلامة')]
export const compliancePriorities = [option('NORMAL', 'Normal', 'عادي'), option('MEDIUM', 'Medium', 'متوسط'), option('HIGH', 'High', 'عالٍ'), option('CRITICAL', 'Critical', 'حرج')]
export const complianceStates = [
  option('OPEN', 'Open', 'مفتوح'), option('SCHEDULED', 'Scheduled', 'مجدول'), option('EVIDENCE_REQUIRED', 'Evidence required', 'الأدلة مطلوبة'),
  option('UNDER_REVIEW', 'Under review', 'قيد المراجعة'), option('VALID', 'Valid', 'صالح'), option('RESOLVED', 'Resolved', 'مغلق'),
]
export const complianceActions = [
  option('SUBMIT_REVIEW', 'Submit for review', 'إرسال للمراجعة'), option('REQUEST_EVIDENCE', 'Request evidence', 'طلب الأدلة'),
  option('APPROVE', 'Approve evidence', 'اعتماد الأدلة'), option('RESOLVE', 'Mark resolved', 'وضع علامة مغلق'),
  option('REOPEN', 'Reopen record', 'إعادة فتح السجل'), option('CREATED', 'Record created', 'تم إنشاء السجل'),
  option('EVIDENCE_ADDED', 'Evidence added', 'تمت إضافة الأدلة'), option('FOLLOW_UP', 'Follow-up created', 'تم إنشاء متابعة'),
]
export const complianceRequirements: Record<ComplianceKind, Choice[]> = {
  DOCUMENT: [
    option('Heavy vehicle licence', 'Heavy vehicle licence', 'رخصة مركبة ثقيلة'), option('Vehicle registration', 'Vehicle registration', 'تسجيل المركبة'),
    option('Motor insurance', 'Motor insurance', 'تأمين المركبة'), option('Driver medical certificate', 'Driver medical certificate', 'شهادة السائق الطبية'),
    option('Hazardous goods permit', 'Hazardous goods permit', 'تصريح بضائع خطرة'),
  ],
  INSPECTION: [
    option('Pre-trip inspection', 'Pre-trip inspection', 'فحص قبل الرحلة'), option('Periodic roadworthiness inspection', 'Periodic roadworthiness inspection', 'الفحص الدوري للمركبة'),
    option('Defect re-inspection', 'Defect re-inspection', 'إعادة فحص العطل'), option('Fire extinguisher / safety equipment', 'Fire extinguisher / safety equipment', 'طفاية الحريق ومعدات السلامة'),
  ],
  INCIDENT: [
    option('Road incident', 'Road incident', 'حادث على الطريق'), option('Yard incident', 'Yard incident', 'حادث في الساحة'),
    option('Near miss', 'Near miss', 'حادث وشيك'), option('Load / cargo safety event', 'Load / cargo safety event', 'حدث سلامة الحمولة'),
  ],
}

export const complianceOwners = [
  option('Fleet Compliance', 'Fleet Compliance', 'امتثال الأسطول'), option('Workshop · Bay 2', 'Workshop · Bay 2', 'الورشة · المسار ٢'),
  option('HSE Manager', 'HSE Manager', 'مدير الصحة والسلامة والبيئة'), option('People Operations', 'People Operations', 'شؤون الموظفين'),
  option('Operations Director', 'Operations Director', 'مدير العمليات'),
]

export const requirementName = (record: FleetComplianceRecord, locale: Locale) =>
  choiceLabel(complianceRequirements[record.recordType] ?? [], record.requirement, locale)

export const text = (data: FormData, key: string) => String(data.get(key) ?? '').trim()
export const nullable = (data: FormData, key: string) => text(data, key) || null
export const number = (data: FormData, key: string) => text(data, key) ? Number(text(data, key)) : null
export const json = (method: string, body: unknown): RequestInit => ({ method, body: JSON.stringify(body) })
export const fleetError = (error: unknown, locale: Locale) => error instanceof Error ? error.message : label(locale, 'The operation failed. Try again.', 'تعذرت العملية. حاول مرة أخرى.')
export const dateField = (date?: string | null) => date?.slice(0, 10) ?? ''

export function branchNow(timezone: string) {
  const values = new Intl.DateTimeFormat('en-GB', { timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' })
    .formatToParts(new Date())
  const get = (key: string) => values.find(part => part.type === key)?.value ?? ''
  return `${get('year')}-${get('month')}-${get('day')}T${get('hour')}:${get('minute')}`
}

export function humanTime(value: string | null | undefined, locale: Locale, timezone: string) {
  if (!value) return '—'
  if (!/(?:Z|[+-]\d\d:\d\d)$/i.test(value)) return value.replace('T', ' ').slice(0, 16)
  const date = new Date(value)
  return Number.isNaN(date.valueOf()) ? value : regionalDate(formatLocale(locale), { timeZone: timezone, dateStyle: 'medium', timeStyle: 'short' }).format(date)
}

export function fleetStateLabel(value: string, locale: Locale) {
  return choiceLabel(fleetStates, value, locale)
}
