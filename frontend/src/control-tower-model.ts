import { regionalDate, workspaceZone } from './regional'
import { formatLocale, label } from './transport-model'
import type { Locale } from './transport-model'

export type ForecastPage = 'overview' | 'role' | 'live' | 'forecast'
export type ControlFreshness = { fetchedAt: string; businessDate: string; timezone: string; currency: string }
export type ControlMetrics = {
  activeTrips: number; delayedTrips: number; ordersToDispatch: number; unassignedOrders: number;
  workshopJobs: number; missingPod: number; readyDrivers: number; issuedNetRevenue?: number;
}
export type ControlFleet = { total: number; available: number; busy: number; workshop: number; unavailable: number }
export type ControlTrend = { date: string; completedTrips: number; orderedPickups: number; issuedNetRevenue?: number }
export type AlertGroup = 'OPERATIONS' | 'FLEET' | 'COMMERCIAL'
export type AlertKind = 'DELAYED_TRIP' | 'UNASSIGNED_PICKUP' | 'MISSING_POD' | 'COMPLIANCE_DUE' | 'WORKSHOP_BLOCK' |
  'SERVICE_DUE' | 'FUEL_REVIEW' | 'AWAITING_INVOICE' | 'DRIVER_INCIDENT'
export type ControlAlert = {
  kind: AlertKind; group: AlertGroup; severity: 'CRITICAL' | 'HIGH' | 'MEDIUM'; entityId: string; tripId?: string | null;
  reference: string; subject?: string | null; status: string; happenedAt?: string | null; quantity?: number | null; totalOfKind: number
}
export type RecentTrip = {
  id: string; reference: string; orderReference: string | null; orderCount: number; vehicleCode: string | null;
  driverName: string | null; routeName: string | null; origin: string | null; destination: string | null;
}
export type FleetGpsPosition = {
  latitude: number; longitude: number; observedAt: string; appliedAt: string; stale: boolean
  speedKph?: number | null; headingDegrees?: number | null
}
export type FleetVehiclePosition = { vehicleId: string; vehicleCode: string; position: FleetGpsPosition }
export type ControlOverview = {
  freshness: ControlFreshness; metrics: ControlMetrics; fleet: ControlFleet; alerts: ControlAlert[];
  trend: ControlTrend[]; recentTrips: RecentTrip[]; revenueVisible: boolean;
}
export type ControlTrip = {
  id: string; reference: string; status: string; cargoDescription?: string | null; plannedDispatchAt?: string | null;
  latestEta?: string | null; vehicleId?: string | null; driverId?: string | null; driverName?: string | null;
  vehicleCode?: string | null; vehicleName?: string | null; routeName?: string | null; distanceKm?: number | null;
  promisedDelivery?: string | null; delayed: boolean; nextStop?: string | null; nextStopType?: string | null;
  nextAppointment?: string | null; lastStop?: string | null; lastStopAt?: string | null; totalStops: number;
  completedStops: number; lastEventAt?: string | null; lastEvent?: string | null; position?: FleetGpsPosition | null;
}
export type ControlTripDetail = ControlTrip & {
  stops: { id: string; sequence: number; type: string; location: string; appointmentAt?: string | null; status: string;
    arrivedAt?: string | null; completedAt?: string | null; loadAction?: string | null }[];
  events: { id: string; eventType: string; note?: string | null; occurredAt: string; eta?: string | null; stopId?: string | null }[];
}
export type ControlLive = { freshness: ControlFreshness; metrics: ControlMetrics; trips: ControlTrip[]; alerts: ControlAlert[];
  positions?: FleetVehiclePosition[];
}
export type ControlRegister = 'active-trips'|'on-schedule'|'delayed-trips'|'available-vehicles'|'busy-vehicles'|
  'unavailable-vehicles'|'dispatch-orders'|'unassigned-orders'|'missing-pod'|'workshop'|'issued-revenue'|'completed-trips'|'booked-pickups'
export type ControlRow = {
  id: string; reference: string; status: string; subject?: string | null; vehicleCode?: string | null; driverName?: string | null;
  pickupLocation?: string | null; deliveryLocation?: string | null; pickupAt?: string | null; deliveryAt?: string | null;
  latestEta?: string | null; targetDate?: string | null; issuedAt?: string | null; readinessReason?: string | null;
  description?: string | null; tripReference?: string | null; nextStop?: string | null; equipment?: string | null;
  documentType?: string | null; netAmount?: number | null; promisedDelivery?: string | null;
}
export type ControlDrill = { freshness: ControlFreshness; kind: ControlRegister; total: number }
export type ControlForecast = {
  freshness: ControlFreshness; lookbackDays: number; forecastDays: number; historicalOrders: number; nonzeroDemandDays: number;
  completedTrips: number; observedOrdersPerTrip: number | null; readyVehicles: number; readyDrivers: number;
  points: { date: string; bookedOrders: number; historyProjection?: number | null; demand: number; orderCapacity?: number | null; shortfall?: number | null }[];
  alerts: ControlAlert[];
  assignmentHints: { orderId: string; orderReference: string; pickupLocation: string; deliveryLocation: string; equipment: string;
    pickupAt: string; vehicleId: string; vehicleCode: string; vehicleName: string }[];
}
export type DrillSelection = { type: 'register'; register: ControlRegister; date?: string } | { type: 'trip'; id: string }

type Text = [en: string, ar: string]
export const registerConfig: Record<ControlRegister,{ title: Text; screen: string; permission: string }> = {
  'active-trips': { title: ['Trips in transit and dispatched','الرحلات المرسلة والجارية'], screen: 'Dispatch & Trips', permission: 'transport.view' },
  'on-schedule': { title: ['Trips without recorded delay','الرحلات دون تأخير مسجّل'], screen: 'Dispatch & Trips', permission: 'transport.view' },
  'delayed-trips': { title: ['Delayed or at-risk trips','الرحلات المتأخرة أو المعرضة للتأخير'], screen: 'Dispatch & Trips', permission: 'transport.view' },
  'available-vehicles': { title: ['Dispatch-ready vehicles','المركبات الجاهزة للإرسال'], screen: 'Vehicles & Availability', permission: 'fleet.view' },
  'busy-vehicles': { title: ['Vehicles on trips','المركبات المكلفة برحلات'], screen: 'Vehicles & Availability', permission: 'fleet.view' },
  'unavailable-vehicles': { title: ['Vehicles unavailable','المركبات غير المتاحة'], screen: 'Vehicles & Availability', permission: 'fleet.view' },
  'dispatch-orders': { title: ['Orders awaiting dispatch','الطلبات بانتظار الإرسال'], screen: 'Orders', permission: 'transport.view' },
  'unassigned-orders': { title: ['Orders missing an assignment','الطلبات دون تكليف مكتمل'], screen: 'Orders', permission: 'transport.view' },
  'missing-pod': { title: ['Deliveries without confirmed proof','عمليات التسليم دون إثبات مؤكد'], screen: 'Tracking & POD', permission: 'transport.view' },
  workshop: { title: ['Open workshop jobs','أعمال الورشة المفتوحة'], screen: 'Workshop & Maintenance', permission: 'fleet_care.view' },
  'issued-revenue': { title: ['Issued net revenue today','صافي الإيراد المفوتر اليوم'], screen: 'Customer Billing', permission: 'finance.view' },
  'completed-trips': { title: ['Completed trips','الرحلات المكتملة'], screen: 'Dispatch & Trips', permission: 'transport.view' },
  'booked-pickups': { title: ['Booked pickups','عمليات الاستلام المجدولة'], screen: 'Orders', permission: 'transport.view' },
}
export const alertConfig: Record<AlertKind,{ title: Text; evidence: Text; next: Text; screen: string }> = {
  DELAYED_TRIP: { title: ['Trip delay','تأخر الرحلة'], evidence: ['A delay was recorded or the trip is past its promised delivery time.',
    'تم تسجيل تأخير أو تجاوز وقت التسليم الموعود.'], next: ['Review the route and confirm the ETA with dispatch.','راجع المسار وأكد الوصول المتوقع مع التنسيق.'],
    screen: 'Route Optimization' },
  UNASSIGNED_PICKUP: { title: ['Pickup needs an assignment','يتطلب الاستلام تكليفاً'], evidence: ['A pickup due within one day has no complete vehicle and driver assignment.',
    'موعد الاستلام خلال يوم واحد دون تكليف مكتمل لمركبة وسائق.'], next: ['Assign eligible capacity in Loads & Planning.','خصص سعة مؤهلة في الحمولات والتخطيط.'], screen: 'Loads & Planning' },
  MISSING_POD: { title: ['Delivery proof needs follow-up','إثبات التسليم يتطلب متابعة'], evidence: ['The order is delivered or closed without confirmed proof.',
    'تم تسليم الطلب أو إغلاقه دون إثبات مؤكد.'], next: ['Review the receiver confirmation and supporting delivery evidence.','راجع تأكيد المستلم ومستندات التسليم الداعمة.'], screen: 'Tracking & POD' },
  COMPLIANCE_DUE: { title: ['Compliance due','امتثال مستحق'], evidence: ['A tracked requirement is due within 14 days or overdue.',
    'موعد المتطلب خلال 14 يوماً أو أنه متأخر.'], next: ['Review the credential or inspection record.','راجع الاعتماد أو سجل الفحص.'], screen: 'Compliance & Safety' },
  WORKSHOP_BLOCK: { title: ['Workshop blocks dispatch','الورشة تمنع الإرسال'], evidence: ['An open job card blocks this vehicle from dispatch.',
    'بطاقة عمل مفتوحة تمنع إرسال المركبة.'], next: ['Review workshop progress or reassign the vehicle.','راجع تقدم الورشة أو غيّر تخصيص المركبة.'], screen: 'Workshop & Maintenance' },
  SERVICE_DUE: { title: ['Preventive service due','صيانة وقائية مستحقة'], evidence: ['Service is due within seven days or 500 km, or is already overdue.',
    'الصيانة مستحقة خلال سبعة أيام أو 500 كم، أو تجاوزت موعدها.'], next: ['Plan a workshop slot and check parts availability.','حدد موعداً في الورشة وتحقق من توفر القطع.'], screen: 'Workshop & Maintenance' },
  FUEL_REVIEW: { title: ['Fuel fill flagged for review','تعبئة وقود للمراجعة'], evidence: ['Fleet Care marked this fuel transaction for investigation.',
    'وحدة العناية بالأسطول حددت عملية التزويد هذه للتحقق.'], next: ['Compare the fuel receipt and odometer readings.','قارن إيصال الوقود وقراءات العداد.'], screen: 'Fuel' },
  AWAITING_INVOICE: { title: ['Delivery awaiting invoice','تسليم بانتظار الفاتورة'], evidence: ['Delivery proof is ready and there is no issued invoice for the order.',
    'إثبات التسليم جاهز ولم تصدر فاتورة للطلب.'], next: ['Review the delivery in Customer Billing.','راجع التسليم في فوترة العملاء.'], screen: 'Customer Billing' },
  DRIVER_INCIDENT: { title: ['Open driver incident','حادث سائق مفتوح'], evidence: ['A driver reported an incident and dispatch has not closed the report.',
    'أبلغ السائق عن حادث ولم يغلق التنسيق البلاغ.'], next: ['Review the incident before resolving it.','راجع البلاغ قبل معالجته.'], screen: 'Driver Workspace' },
}

export function shortDate(value: string | null | undefined, locale: Locale) {
  if (!value) return '—'
  return regionalDate(formatLocale(locale), { month: 'short', day: 'numeric', timeZone: 'UTC' })
    .format(new Date(value.slice(0,10) + 'T00:00:00Z'))
}

export function localControlTime(value: string | null | undefined, locale: Locale, timezone = workspaceZone()) {
  if (!value) return '—'
  const absolute = /(?:Z|[+-]\d\d:\d\d)$/.test(value)
  const date = new Date(absolute ? value : value.length === 10 ? value + 'T00:00:00Z' : value + 'Z')
  if (Number.isNaN(date.valueOf())) return value
  return regionalDate(formatLocale(locale),
    { dateStyle: 'medium', timeStyle: 'short', timeZone: absolute ? timezone : 'UTC' }).format(date)
}

export function totalAlerts(alerts: ControlAlert[]) {
  return [...new Map(alerts.map(alert => [alert.kind,alert.totalOfKind])).values()].reduce((sum,count)=>sum+count,0)
}

export function severityLabel(value: ControlAlert['severity'], locale: Locale) {
  const names: Record<ControlAlert['severity'],Text> = {
    CRITICAL: ['Critical','حرج'], HIGH: ['High','عالٍ'], MEDIUM: ['Medium','متوسط'],
  }
  return label(locale,...names[value])
}
