import { regionalDate } from './regional'
import { formatLocale } from './transport-model'
import type { Locale } from './transport-model'

export type DriverTrip = {
  id: string; reference: string; status: string; driverId: string; driverName?: string; helperId?: string; helperName?: string;
  vehicleCode?: string; vehicleName?: string; cargoDescription?: string; quantity?: number; unit?: string;
  weightTonnes?: number; equipment?: string; plannedDispatchAt?: string; latestEta?: string; purpose?: string;
}
export type DriverStop = {
  id: string; sequence: number; type: string; location: string; appointmentAt?: string; quantity?: number;
  contact?: string; instructions?: string; loadAction?: string; status: string; arrivedAt?: string; completedAt?: string;
  loadedQuantity?: number
}
export type DriverOrder = {
  id: string; reference: string; customerName: string; customerReference?: string;
  pickupLocation: string; deliveryLocation: string; pickupContact?: string; deliveryContact?: string;
  pickupAt?: string; deliveryAt?: string; cargoDescription: string; quantity: number; unit: string; status: string;
  instructions?: string; podId?: string; receiver?: string; deliveredAt?: string; condition?: string; signature?: string;
  deliveredQuantity?: number; proofNotes?: string; proofReference?: string; proofFileName?: string;
  currentAssignment?: boolean; partialQuantity?: number; remainingQuantity?: number; intermediateLeg?: boolean;
}
export type DriverExpense = {
  id: string; driverName: string; category: 'FUEL' | 'TOLLS'; incurredOn: string; amount: number; reference: string;
  notes?: string; fileName?: string; status: string; reviewNote?: string; costId?: string; fuelFillId?: string
}
export type DriverIncident = {
  id: string; incidentType: string; severity: string; location: string; details: string; occurredAt: string;
  status: string; resolutionNote?: string
}
export type DriverDetail = DriverTrip & {
  notes?: string;
  assignmentChangedAt?: string;
  attendance?: { checkedInAt?: string | null; checkedOutAt?: string | null };
  route?: { routeName?: string; distanceKm?: number; durationMinutes?: number };
  orders: DriverOrder[]; stops: DriverStop[];
  timeline: { id: string; stopId?: string; eventType: string; occurredAt: string; eta?: string; note?: string; driverName?: string }[];
  documents: { id: string; kind: string; fileName: string; createdAt: string }[];
  acknowledgements: { id: string; driverId: string; driverName: string; acknowledgedAt: string; note?: string }[];
  inspections: { id: string; driverId: string; driverName: string; recordedAt: string; passed: boolean; note?: string }[];
  messages: { id: string; senderName: string; senderKind: string; message: string; sentAt: string }[];
  incidents: DriverIncident[]; expenses: DriverExpense[];
  closure?: { id: string; status: string; requestNote?: string; reviewNote?: string; requestedAt: string };
}
export type DriverWorkspaceData = { trips: DriverTrip[]; businessDate: string; currency: string; timezone: string }
export type DriverAction = 'ACKNOWLEDGE' | 'DEPART' | 'CHECK_IN' | 'TRIP_CHECK_IN' | 'TRIP_CHECK_OUT' | 'ARRIVE_STOP' | 'COMPLETE_STOP' | 'DELAY' |
  'UPDATE_ETA' | 'REQUEST_CLOSE' | 'CLOSE' | 'RETURN_CLOSE'
export type DriverForm =
  | { kind: 'action'; action: DriverAction; stop?: DriverStop }
  | { kind: 'proof'; order: DriverOrder }
  | { kind: 'reviewExpense'; expense: DriverExpense; decision: 'VERIFY' | 'RETURN' }
  | { kind: 'resolveIncident'; incident: DriverIncident }
  | { kind: 'inspection' | 'incident' | 'message' | 'expense' }

export const activeDriverStatuses = ['DISPATCHED', 'IN_TRANSIT', 'DELAYED']
export const inspectionStatuses = ['PLANNED', 'DISPATCHED']

export const actionNames: Record<DriverAction, [string, string]> = {
  ACKNOWLEDGE: ['Accept trip', 'قبول الرحلة'],
  DEPART: ['Start or resume trip', 'بدء الرحلة أو استئنافها'],
  CHECK_IN: ['Record location update', 'تحديث الموقع'],
  TRIP_CHECK_IN: ['Check in to trip', 'تسجيل بدء الرحلة'],
  TRIP_CHECK_OUT: ['Check out of trip', 'تسجيل انتهاء الرحلة'],
  ARRIVE_STOP: ['Record arrival', 'تسجيل الوصول'],
  COMPLETE_STOP: ['Complete stop', 'إكمال المحطة'],
  DELAY: ['Report delay', 'الإبلاغ عن تأخير'],
  UPDATE_ETA: ['Update arrival estimate', 'تحديث وقت الوصول المتوقع'],
  REQUEST_CLOSE: ['Request trip closure', 'طلب إغلاق الرحلة'],
  CLOSE: ['Approve and close trip', 'اعتماد وإغلاق الرحلة'],
  RETURN_CLOSE: ['Return closure request', 'إعادة طلب الإغلاق'],
}
export const incidentTypes = [
  { value: 'BREAKDOWN', en: 'Breakdown', ar: 'عطل' },
  { value: 'SAFETY', en: 'Safety incident', ar: 'حادث سلامة' },
  { value: 'CARGO_DAMAGE', en: 'Cargo damage', ar: 'تلف الحمولة' },
  { value: 'SITE_ISSUE', en: 'Site access issue', ar: 'مشكلة دخول الموقع' },
  { value: 'OTHER', en: 'Other', ar: 'أخرى' },
]
export const severityChoices = [
  { value: 'LOW', en: 'Low', ar: 'منخفضة' },
  { value: 'MEDIUM', en: 'Medium', ar: 'متوسطة' },
  { value: 'HIGH', en: 'High', ar: 'عالية' },
  { value: 'CRITICAL', en: 'Critical', ar: 'حرجة' },
]
export const expenseTypes = [
  { value: 'FUEL', en: 'Fuel', ar: 'وقود' },
  { value: 'TOLLS', en: 'Road toll', ar: 'رسوم الطرق' },
]
export const driverStatuses = [
  { value: 'SUBMITTED', en: 'Submitted', ar: 'تم الإرسال' },
  { value: 'VERIFIED', en: 'Verified', ar: 'تم التحقق' },
  { value: 'RETURNED', en: 'Returned', ar: 'مُعاد' },
  { value: 'REQUESTED', en: 'Closure requested', ar: 'تم طلب الإغلاق' },
  { value: 'OPEN', en: 'Open', ar: 'مفتوح' },
  { value: 'RESOLVED', en: 'Resolved', ar: 'تمت المعالجة' },
  { value: 'CLOSED', en: 'Closed', ar: 'مغلق' },
]
export const inspectionChecks = [
  { name: 'tyresOk', en: 'Tyres and wheels checked', ar: 'تم التحقق من الإطارات والعجلات' },
  { name: 'brakesOk', en: 'Brakes checked', ar: 'تم التحقق من المكابح' },
  { name: 'lightsOk', en: 'Lights and signals checked', ar: 'تم التحقق من الأضواء والإشارات' },
  { name: 'paperworkOk', en: 'Required paperwork available', ar: 'المستندات المطلوبة متوفرة' },
  { name: 'loadSecure', en: 'Load and securing equipment ready', ar: 'الحمولة ومعدات التثبيت جاهزة' },
]

export function branchInputNow(timezone: string) {
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(new Date())
  const field = (type: string) => parts.find(part => part.type === type)?.value ?? ''
  return field('year') + '-' + field('month') + '-' + field('day') + 'T' + field('hour') + ':' + field('minute')
}

export function driverTime(value: string | undefined, locale: Locale) {
  if (!value) return '—'
  const date = new Date(value.endsWith('Z') || /[+-]\d\d:\d\d$/.test(value) ? value : value + 'Z')
  if (Number.isNaN(date.valueOf())) return value
  return regionalDate(formatLocale(locale),
    { dateStyle: 'medium', timeStyle: 'short', timeZone: /(?:Z|[+-]\d\d:\d\d)$/i.test(value) ? undefined : 'UTC' }).format(date)
}

export function deliveryComplete(trip: DriverDetail, order: DriverOrder) {
  let loaded = false
  for (const stop of trip.stops) {
    if (stop.status !== 'COMPLETED') continue
    const place = stop.location.trim().toLocaleLowerCase()
    if (stop.type === 'PICKUP' && place === order.pickupLocation.trim().toLocaleLowerCase()) loaded = true
    if (loaded && stop.type === 'DELIVERY' && place === order.deliveryLocation.trim().toLocaleLowerCase()) return true
  }
  return false
}
