import { regionalDate } from './regional'
import { localInput } from './regional'
import { api } from './api'
import type { Choice, Locale } from './transport-model'
import { formatLocale, choiceLabel, label } from './transport-model'

export type WorkspaceProps = {
  tenantId: string
  branchId: string
  locale: Locale
  page: 'workshop' | 'parts'
  permissions: string[]
}

export type PageProps = {
  base: string
  locale: Locale
  canCreate: boolean
  canUpdate: boolean
  canApprove: boolean
  canHistory: boolean
}

type Named = { id: string; code: string; name: string }
export type Asset = Named & { kind: 'VEHICLE' | 'TRAILER' | 'DRIVER'; odometerKm?: number | null; availability: string }
export type ActiveTrip = {
  id: string; reference: string; status: string; vehicleId?: string; trailerId?: string; driverId?: string;
  helperId?: string; vehicleCode?: string;
}
export type Job = {
  id: string; code: string; vehicleId: string; vehicleCode: string; vehicleName: string; category: string;
  description: string; priority: string; odometerKm?: number | null; reportedBy?: string; workshop?: string;
  mechanic?: string; bay?: string; targetDate?: string; estimatedLabour: number; estimatedParts: number;
  actualLabour?: number | null; actualOther?: number | null; blocksDispatch: boolean; status: string; notes?: string;
  completionNote?: string; openedAt: string; startedAt?: string; finishedAt?: string; offroadAt?: string;
  breakdownAt?: string; breakdownLocation?: string; severity?: string; driverId?: string; driverName?: string;
  driverCode?: string; driverContact?: string; recoveryRequired?: string; replacementNeeded?: boolean;
  replacementVehicleId?: string; replacementVehicleCode?: string; tripId?: string; tripReference?: string;
  partsCost: number; reservedQuantity: number; downtimeMinutes?: number | null
}
export type JobDetail = Job & { events: { id: string; action: string; occurredAt: string; actor: string; note?: string }[]; movements?: Movement[] }
export type Schedule = {
  id: string; code: string; status: string; vehicleCode: string; vehicleName: string; package: string;
  dueDate?: string; dueOdometerKm?: number | null; currentOdometerKm?: number | null; daysRemaining?: number | null;
  kmRemaining?: number | null; dueNow: boolean; workshop?: string; bay?: string; workOrderId?: string; jobCode?: string; notes?: string;
}
export type WorkshopOverview = {
  currency: string; businessDate: string; hasVehicles: boolean; openJobs: number; activeBays: number;
  monthlyBreakdowns: number; dueServices: number;
}
export type WorkshopOptions = { vehicles: Asset[]; drivers: Asset[]; activeTrips: ActiveTrip[] }
export type Store = Named
export type Part = {
  id: string; sku: string; description: string; specification?: string; unit: string; reorderLevel: number;
  available: number; stockValue: number; belowReorder: boolean;
  partTypeId?: string; partTypeName?: string;
}
export type Stock = {
  id: string; partId: string; storeId: string; storeName: string; bin: string; sku: string; description: string;
  onHand: number; reserved: number; available: number; quarantined: number; unitCost: number; stockValue: number; reorderLevel: number;
}
export type PartJob = { id: string; code: string; description: string; vehicleCode: string; vehicleId: string; status: string }
export type Reservation = {
  id: string; balanceId: string; jobId: string; jobCode: string; sku: string; description: string; storeName: string;
  bin: string; quantity: number; remaining: number; status: string;
}
export type Issue = {
  id: string; jobId: string; jobCode: string; vehicleCode: string; partId: string; sku: string; description: string;
  storeId: string; bin: string; quantity: number; remaining: number; unitCost: number; postedDate: string;
}
export type Movement = {
  id: string; movementType: string; sku: string; partDescription: string; storeName: string; bin: string;
  jobCode?: string; vehicleCode?: string; quantity: number; unitCost: number; valueAmount: number; postedDate: string;
  supplier?: string; purchaseOrder?: string; receiptNumber?: string | null; batchSerial?: string; mechanic?: string; notes?: string;
  returnCondition?: string; originIssueId?: string; originReceiptNumber?: string;
}
export type SupplierReceipt = {
  id: string; sku: string; receiptNumber: string; supplier: string; batchSerial?: string;
  storeName: string; bin: string; postedDate: string; remaining: number;
}
export type Purchase = {
  id: string; code: string; partId: string; storeId: string; storeName: string; jobId?: string; jobCode?: string;
  sku: string; description: string; specification?: string; quantity: number; received: number; requiredDate: string;
  suggestedSupplier?: string; reason?: string; status: string; requester: string; decider?: string; decisionNote?: string;
  purchaseOrderNo?: string; orderedSupplier?: string; orderedUnitPrice?: number; orderedCurrency?: string; orderedOn?: string;
}
export type PartsData = {
  currency: string; businessDate: string; stores: Store[]; parts: Part[]; stock: Stock[]; jobs: PartJob[];
  reservations: Reservation[]; returnableIssues: Issue[]; movements: Movement[]; purchaseRequests: Purchase[];
  issuesThisMonth: number; returnableReceipts: SupplierReceipt[]; partTypes: (Named & { active: boolean })[];
}

const option = (value: string, en: string, ar: string): Choice => ({ value, en, ar })
export const categories = [
  option('PREVENTIVE', 'Preventive maintenance', 'صيانة وقائية'), option('CORRECTIVE', 'Corrective repair', 'إصلاح تصحيحي'),
  option('BREAKDOWN', 'Breakdown', 'عطل'), option('INSPECTION', 'Inspection', 'فحص'), option('TYRE', 'Tyre service', 'خدمة الإطارات'),
  option('ELECTRICAL', 'Electrical', 'أعمال كهربائية'), option('ENGINE', 'Engine', 'المحرك'),
]
export const priorities = [
  option('ROUTINE', 'Routine', 'دوري'), option('LOW', 'Low', 'منخفض'), option('NORMAL', 'Normal', 'عادي'),
  option('HIGH', 'High', 'مرتفع'), option('URGENT', 'Urgent', 'عاجل'),
]
export const bays = [1, 2, 3, 4].map(n => option('BAY_' + n, 'Bay ' + n, 'الحارة ' + n))
export const servicePackages = [
  option('OIL', 'Oil service', 'خدمة الزيت'), option('A_SERVICE', 'A-service', 'خدمة أ'), option('B_SERVICE', 'B-service', 'خدمة ب'),
  option('BRAKE_INSPECTION', 'Brake inspection', 'فحص المكابح'), option('TYRE_INSPECTION', 'Tyre inspection', 'فحص الإطارات'),
  option('FULL_PREVENTIVE', 'Full preventive service', 'صيانة وقائية شاملة'),
]
export const severities = [
  option('MINOR', 'Minor', 'بسيط'), option('MAJOR', 'Major', 'جسيم'),
  option('IMMOBILIZED', 'Vehicle immobilized', 'المركبة متوقفة تمامًا'), option('SAFETY_CRITICAL', 'Safety critical', 'حرج للسلامة'),
]
export const recoveryOptions = [option('YES', 'Yes', 'نعم'), option('NO', 'No', 'لا'), option('ASSESS', 'Assess', 'يتطلب تقييمًا')]
export const returnConditions = [
  option('UNUSED', 'Unused', 'غير مستخدم'), option('SEALED', 'Sealed', 'مختوم'),
  option('DAMAGED', 'Damaged', 'تالف'), option('WARRANTY', 'Warranty return', 'إرجاع تحت الضمان'),
]
export const jobStates = [
  option('OPEN', 'Open', 'مفتوح'), option('IN_PROGRESS', 'In progress', 'قيد التنفيذ'),
  option('WAITING_PARTS', 'Awaiting parts', 'بانتظار القطع'), option('COMPLETED', 'Completed', 'مكتمل'),
  option('CANCELLED', 'Cancelled', 'ملغى'),
]
export const scheduleStates = [
  option('SCHEDULED', 'Scheduled', 'مجدول'), option('CONVERTED', 'Converted to job card', 'حوّل إلى بطاقة عمل'),
  option('CANCELLED', 'Cancelled', 'ملغى'),
]
export const purchaseStates = [
  option('PENDING', 'Pending approval', 'بانتظار الموافقة'), option('APPROVED', 'Approved', 'معتمد'),
  option('REJECTED', 'Rejected', 'مرفوض'), option('PART_RECEIVED', 'Partially received', 'استلام جزئي'),
  option('RECEIVED', 'Received', 'مستلم'), option('CANCELLED', 'Cancelled', 'ملغى'),
]
export const movementTypes = [
  option('OPENING_STOCK', 'Opening stock', 'مخزون افتتاحي'), option('RECEIPT', 'Receipt', 'استلام'),
  option('RESERVE', 'Reservation', 'حجز'), option('RELEASE', 'Release', 'إلغاء حجز'),
  option('ISSUE', 'Issue', 'صرف'), option('RETURN', 'Restock', 'إرجاع للمخزون'), option('QUARANTINE', 'Quarantine return', 'إرجاع للحجر'),
  option('PURCHASE_RETURN', 'Purchase return', 'مرتجع شراء'),
]
export const jobActions = [
  option('CREATED', 'Created', 'أُنشئت'), option('UPDATED', 'Updated', 'حُدّثت'),
  option('BREAKDOWN_REPORTED', 'Breakdown reported', 'أُبلغ عن عطل'), option('START', 'Start work', 'بدء العمل'),
  option('WAIT_FOR_PARTS', 'Wait for parts', 'انتظار قطع الغيار'), option('RESUME', 'Resume work', 'استئناف العمل'),
  option('COMPLETE', 'Complete job', 'إكمال المهمة'), option('CANCEL', 'Cancel job', 'إلغاء المهمة'),
  option('UPDATE_RECOVERY', 'Update recovery', 'تحديث الاسترداد'), option('NOTE', 'Add note', 'إضافة ملاحظة'),
]

export function nameOf(options: Choice[], value: string | null | undefined, locale: Locale) {
  return value ? choiceLabel(options, value, locale) : '—'
}

export function quantity(value: number | null | undefined, locale: Locale) {
  return value == null ? '—' : new Intl.NumberFormat(formatLocale(locale), { maximumFractionDigits: 3 }).format(value)
}

export function isOpen(job: { status: string }) {
  return job.status !== 'COMPLETED' && job.status !== 'CANCELLED'
}

export function displayWhen(value: string | undefined, locale: Locale) {
  if (!value) return '—'
  const parsed = new Date(/(Z|[+-]\d\d:\d\d)$/i.test(value) ? value : value.length === 10 ? value + 'T00:00Z' : value + 'Z')
  if (Number.isNaN(parsed.getTime())) return value
  return regionalDate(formatLocale(locale), value.length === 10
    ? { dateStyle: 'medium', timeZone:'UTC' } : { dateStyle: 'medium', timeStyle: 'short', timeZone: /(Z|[+-]\d\d:\d\d)$/i.test(value) ? undefined : 'UTC' }).format(parsed)
}

export function localMinute(businessDate: string) {
  return businessDate + 'T' + localInput(new Date().toISOString()).slice(11)
}

export function stringField(form: FormData, key: string) {
  return String(form.get(key) ?? '').trim()
}

export const optional = (form: FormData, key: string) => stringField(form, key) || null
export const numeric = (form: FormData, key: string) => stringField(form, key) === '' ? null : Number(stringField(form, key))
export const truthy = (form: FormData, key: string) => form.get(key) === 'on'
export const ref = (v: { code: string; name: string }) => v.code + ' · ' + v.name

export function moneyNumber(amount: number | null | undefined, currency: string, locale: Locale, maximumFractionDigits?: number) {
  if (amount == null) return '—'
  return new Intl.NumberFormat(formatLocale(locale), { style: 'currency', currency, maximumFractionDigits }).format(amount)
}

export function problem(error: unknown, locale: Locale) {
  return error instanceof Error ? error.message : label(locale, 'Could not save this record.', 'تعذر حفظ هذا السجل.')
}

export function submit<T>(path: string, payload?: object, method = 'POST') {
  return api<T>(path, { method, ...(payload ? { body: JSON.stringify(payload) } : {}) })
}
