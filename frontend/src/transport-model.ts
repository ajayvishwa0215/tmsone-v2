import { regionalDate } from './regional'
import { regionalLocale, localInput, workspaceZone } from './regional'
import type { MasterRecord, MasterRefs } from './master-data-catalog'
import { ApiError } from './api'
import { frenchText } from './french-translation'

export type Locale = 'en' | 'ar' | 'fr'
export type DocumentLocale = Exclude<Locale, 'fr'>

export const documentLocale = (locale: Locale): DocumentLocale => locale === 'ar' ? 'ar' : 'en'
export const formatLocale = (locale: Locale) => regionalLocale(locale)
export type TransportPage = 'projects' | 'orders' | 'loads' | 'routes' | 'trips' | 'tracking'
export type TransportProps = {
  tenantId: string
  branchId: string
  locale: Locale
  page: TransportPage
  permissions: string[]
  onNavigate: (page: TransportPage) => void
}

export type Resource = {
  id: string
  code: string
  name: string
  capacityTonnes?: number | null
  capacityPallets?: number | null
  equipment?: string | null
  availability?: string | null
  expiryDate?: string | null
  ownership?: string | null
  cargoVolumeCbm?: number | null
  heightM?: number | null
  widthM?: number | null
  lengthM?: number | null
  grossTonnes?: number | null
  maxAxleTonnes?: number | null
  axles?: number | null
  insideLengthCm?: number | null
  insideWidthCm?: number | null
  insideHeightCm?: number | null
  doorWidthCm?: number | null
  doorHeightCm?: number | null
  licenseClass?: string | null
  shiftStart?: string | null
  shiftEnd?: string | null
  defaultVehicleId?: string | null
}

export type ContainerOption = {
  id:string
  code:string
  name:string
  nameAr?:string|null
  sizeFt:number
  containerType:string
  trailerId?:string|null
  maxPayloadTonnes?:number|null
}

export type Lookups = {
  customers: Resource[]
  vehicles: Resource[]
  trailers: Resource[]
  drivers: Resource[]
  containers?: ContainerOption[]
  currency?: string
  defaults?: { defaultService: string; defaultPurpose: string }
}

export type Order = {
  id: string
  reference: string
  status: string
  customerId: string
  customerName: string
  customerReference: string | null
  pickupLocation: string
  deliveryLocation: string
  pickupAt: string | null
  deliveryAt: string | null
  cargoDescription: string
  quantity: number
  unit: string
  weightTonnes: number
  equipment: string
  serviceType: string
  rate: number
  pickupContact: string | null
  deliveryContact: string | null
  priority: string
  instructions: string | null
  loadId: string | null
  loadReference: string | null
  tripId: string | null
  tripReference: string | null
  vehicleName: string | null
  latestEta: string | null
  cancellationReasonCodeId?: string | null
  cancellationReasonSnapshot?: MasterRecord | null
  cancellationNote?: string | null
  masterData?: MasterRefs
  masterSnapshot?: Partial<Record<'pickupLocation' | 'deliveryLocation' | 'lane' | 'consignee' | 'commodity' | 'package' | 'milestoneTemplate', MasterRecord>>
}

export type Load = {
  id: string
  reference: string
  status: string
  name: string | null
  orderIds: string[]
  totalWeightTonnes: number
  totalQuantity: number
  totalRate: number
  equipment: string | null
  capacityTonnes: number | null
  vehicleId: string | null
  vehicleName: string | null
  tripId: string | null
  cancellationReasonCodeId?: string | null
  cancellationReasonSnapshot?: MasterRecord | null
  cancellationNote?: string | null
}

export type StopInput = {
  type: string
  location: string
  appointmentAt: string | null
  dwellMinutes: number
  loadAction: string | null
  quantity: number | null
  contact: string | null
  instructions: string | null
  locationId?: string | null
}

export type Stop = StopInput & {
  id: string
  status: string
  sequence: number
  arrivedAt: string | null
  completedAt: string | null
  locationSnapshot?: MasterRecord | null
}

export type TripEvent = {
  id: string
  eventType: string
  stopId: string | null
  note: string | null
  occurredAt: string
  eta: string | null
  reasonCodeId?: string | null
  reasonSnapshot?: MasterRecord | null
}

export type TripDocument = {
  id: string
  fileName: string
  contentType: string
  kind: string
  createdAt: string
}

export type Route = {
  routeName: string
  distanceKm: number
  durationMinutes: number
  tolls: number
  fuel: number
  emptyKm: number
  objective: string
}

export type Trip = {
  id: string
  reference: string
  status: string
  orderIds: string[]
  orders: Order[]
  loadId: string | null
  cargoDescription: string
  quantity: number
  unit: string
  weightTonnes: number
  equipment: string
  rate: number
  vehicleId: string | null
  vehicleName: string | null
  trailerId: string | null
  containerId?:string|null
  containerCode?:string|null
  containerName?:string|null
  containerSizeFt?:number|null
  containerType?:string|null
  containerPayloadTonnes?:number|null
  containerTrailerId?:string|null
  trailerName: string | null
  driverId: string | null
  driverName: string | null
  awardedCarrierName?: string | null
  carrierAwardId?: string | null
  hasCarrierRecovery?: boolean
  carrierTenderReference?: string | null
  helperId: string | null
  helperName: string | null
  plannedDispatchAt: string | null
  purpose: string | null
  notes: string | null
  estimatedFuel: number
  estimatedDriverPay: number
  estimatedTolls: number
  estimatedOther: number
  costTotal: number
  estimatedMargin: number
  latestEta: string | null
  route: Route | null
  stops: Stop[]
  events: TripEvent[]
  documents: TripDocument[]
  assignmentHistory?: { id: string; createdAt: string; reason: string; previousVehicle: string; vehicle: string;
    previousDriver: string; driver: string }[]
  incomingHandoff?: { orderId: string; quantity: number; pickupLocation: string; deliveryLocation: string; kind: string } | null
}

export type Pod = {
  id: string
  receiver: string
  deliveredAt: string
  condition: string
  signature: string
  notes: string | null
  fileName: string | null
  contentType: string | null
  deliveredQuantity: number | null
  reference: string | null
}

export type MultimodalAction = 'HANDOFF_TO_MAIN' | 'DEPART_MAIN' | 'ARRIVE_MAIN' | 'HANDOFF_TO_ROAD'

export type MultimodalShipment = {
  shipmentReference: string
  orderId: string
  mode: 'RAIL' | 'WATER'
  status: 'PLANNED' | 'AT_ORIGIN_TERMINAL' | 'IN_TRANSIT' | 'AT_DESTINATION_TERMINAL' | 'ONWARD_ROAD' | 'COMPLETE'
  originTerminal: string
  destinationTerminal: string
  operatorName: string
  bookingReference: string
  serviceReference: string
  equipmentReference?: string | null
  plannedDepartureAt: string
  plannedArrivalAt: string
  inboundTripId: string
  inboundTripReference: string
  inboundTripStatus: string
  outboundTripId?: string | null
  outboundTripReference?: string | null
  outboundTripStatus?: string | null
  events: { action: MultimodalAction; occurredAt: string; evidenceReference: string; notes?: string | null }[]
  mayHandoffToMain: boolean
}

export type Tracking = {
  order: Order
  trip: Trip | null
  pod: Pod | null
  multimodal?: MultimodalShipment | null
  mayStartMultimodal?: boolean
  confirmedQuantity?: number | null
  remainingQuantity?: number | null
  mayHandoff?: boolean
  mayStartConsignment?: boolean
  partialDeliveries?: (Pick<Pod, 'id' | 'receiver' | 'deliveredAt' | 'deliveredQuantity' | 'notes' | 'fileName'> &
    { tripId: string; tripReference: string })[]
  handoffs?: { id: string; kind: string; quantity: number; sourceTripReference: string; targetTripId: string;
    targetTripReference: string; pickupLocation: string; deliveryLocation: string; reason: string }[]
}
export type TransportData = { lookups: Lookups; orders: Order[]; loads: Load[]; trips: Trip[] }
export type Choice = { value: string; en: string; ar: string }

export const label = (locale: Locale, en: string, ar: string) => locale === 'ar' ? ar : locale === 'fr' ? frenchText(en) : en
const choice = (value: string, en: string, ar: string): Choice => ({ value, en, ar })

export const statuses = [
  choice('DRAFT', 'Draft', 'مسودة'),
  choice('BOOKED', 'Booked', 'محجوز'),
  choice('PLANNED', 'Planned', 'مخطط'),
  choice('DISPATCHED', 'Dispatched', 'تم الإرسال'),
  choice('IN_TRANSIT', 'In transit', 'في الطريق'),
  choice('DELAYED', 'Delayed', 'متأخر'),
  choice('DELIVERED', 'Delivered', 'تم التسليم'),
  choice('CLOSED', 'Closed', 'مغلق'),
  choice('CANCELLED', 'Cancelled', 'ملغى'),
  choice('PENDING', 'Pending', 'قيد الانتظار'),
  choice('ARRIVED', 'Arrived', 'وصل'),
  choice('COMPLETED', 'Completed', 'مكتمل'),
  choice('AVAILABLE', 'Available', 'متاح'),
  choice('UNAVAILABLE', 'Unavailable', 'غير متاح'),
  choice('WORKSHOP', 'In workshop', 'في الورشة'),
  choice('BUSY', 'Assigned to an active trip', 'معين لرحلة نشطة'),
  choice('ASSIGNED', 'Assigned', 'معين'),
]

export const equipmentOptions = [
  choice('CURTAIN_SIDE', 'Tractor + 13.6 m curtainside trailer', 'قاطرة ومقطورة ستارة 13.6 م'),
  choice('REEFER', 'Refrigerated trailer', 'مقطورة مبردة'),
  choice('FLATBED', 'Flatbed', 'سطحة'),
  choice('BOX_TRUCK', 'Box truck', 'شاحنة صندوقية'),
  choice('TANKER', 'Tanker', 'ناقلة صهريج'),
  choice('LOWBED', 'Lowbed / special permit', 'مقطورة منخفضة / تصريح خاص'),
  choice('ANY', 'Any compatible equipment', 'أي معدات متوافقة'),
]

export const serviceOptions = [
  choice('STANDARD', 'Standard', 'قياسي'),
  choice('EXPRESS', 'Express', 'سريع'),
  choice('DEDICATED', 'Dedicated', 'مخصص'),
  choice('FULL_TRUCKLOAD', 'Full truckload', 'حمولة شاحنة كاملة'),
  choice('PART_LOAD', 'Part load', 'حمولة جزئية'),
  choice('MULTI_DROP', 'Multi-drop', 'تسليم متعدد'),
  choice('RETURN_LOAD', 'Return load', 'حمولة عودة'),
  choice('PRIMARY', 'Primary distribution', 'التوزيع الأولي'),
  choice('SECONDARY', 'Secondary distribution', 'التوزيع الثانوي'),
  choice('LAST_MILE', 'Last mile', 'الميل الأخير'),
  choice('INTER_BRANCH', 'Inter-branch transfer', 'نقل بين الفروع'),
]

export const priorities = [
  choice('STANDARD', 'Standard', 'عادي'),
  choice('HIGH', 'High', 'مرتفع'),
  choice('CRITICAL', 'Time critical', 'حرج زمنياً'),
]

export const units = [
  choice('PALLET', 'Pallets', 'منصات'),
  choice('BOX', 'Boxes', 'صناديق'),
  choice('PIECE', 'Pieces', 'قطع'),
  choice('TONNE', 'Tonnes', 'أطنان'),
  choice('KG', 'Kilograms', 'كيلوغرامات'),
  choice('CONTAINER', 'Containers', 'حاويات'),
  choice('LOAD', 'Loads', 'حمولات'),
]

export const purposes = [
  choice('CUSTOMER_DELIVERY', 'Customer delivery', 'تسليم عميل'),
  choice('PICKUP_DELIVERY', 'Pickup & delivery', 'استلام وتسليم'),
  choice('RETURN_BACKHAUL', 'Return / backhaul', 'عودة / حمولة عودة'),
  choice('INTER_BRANCH', 'Inter-branch transfer', 'نقل بين الفروع'),
]

export const stopTypes = [
  choice('PICKUP', 'Pickup', 'استلام'),
  choice('DELIVERY', 'Delivery', 'تسليم'),
  choice('WAYPOINT', 'Waypoint', 'نقطة مرور'),
  choice('BORDER_CHECKPOINT', 'Border / checkpoint', 'حدود / نقطة تفتيش'),
  choice('FUEL_REST', 'Fuel / rest', 'وقود / استراحة'),
]

export const eventTypes = [
  choice('NOTE', 'Note', 'ملاحظة'),
  choice('ETA', 'ETA update', 'تحديث الوصول المتوقع'),
  choice('DELAY', 'Delay / exception', 'تأخير / استثناء'),
  choice('ARRIVAL', 'Arrival', 'وصول'),
  choice('DEPARTURE', 'Departure', 'مغادرة'),
  choice('LOAD', 'Loaded', 'تم التحميل'),
  choice('UNLOAD', 'Unloaded', 'تم التفريغ'),
  choice('SEAL', 'Seal', 'ختم'),
  choice('WEIGHBRIDGE', 'Weighbridge', 'ميزان الشاحنات'),
  choice('RESUME', 'Resume after delay', 'استئناف بعد التأخير'),
]

export const tripAttendanceEvents = [
  choice('DRIVER_CHECK_IN', 'Driver checked in', 'سجّل السائق بدء الرحلة'),
  choice('DRIVER_CHECK_OUT', 'Driver checked out', 'سجّل السائق انتهاء الرحلة'),
]

export const conditions = [
  choice('GOOD', 'Delivered in good condition', 'تم التسليم بحالة جيدة'),
  choice('SHORTAGE', 'Shortage reported', 'تم الإبلاغ عن نقص'),
  choice('DAMAGE', 'Damage reported', 'تم الإبلاغ عن تلف'),
  choice('PART_DELIVERY', 'Part delivery', 'تسليم جزئي'),
]

export const signatures = [
  choice('RECEIVER_SIGNED', 'Receiver signed', 'توقيع المستلم'),
  choice('DIGITAL_CONFIRMATION', 'Digital confirmation', 'تأكيد رقمي'),
  choice('UNAVAILABLE', 'Unavailable · note required', 'غير متاح · الملاحظة مطلوبة'),
]

export const documentKinds = [
  choice('TRIP_SHEET', 'Trip sheet', 'ورقة الرحلة'),
  choice('DRIVER_INSTRUCTIONS', 'Driver instructions', 'تعليمات السائق'),
  choice('LOAD_DOCUMENT', 'Load document', 'مستند الحمولة'),
  choice('GATE_PASS', 'Gate pass / permit', 'تصريح دخول / نقل'),
  choice('PHOTO', 'Photo', 'صورة'),
  choice('SUPPORTING', 'Other supporting document', 'مستند داعم آخر'),
]

export const objectives = [
  choice('BALANCED', 'Balance cost and on-time delivery', 'موازنة التكلفة والالتزام بالمواعيد'),
  choice('FUEL', 'Lowest fuel cost', 'أقل تكلفة وقود'),
  choice('FASTEST', 'Shortest duration', 'أقصر مدة'),
  choice('TOLLS', 'Minimize tolls', 'تقليل رسوم الطرق'),
]

export function choiceLabel(options: Choice[], value: string | null | undefined, locale: Locale): string {
  if (!value) return '—'
  const matching = options.find(option => option.value === value)
  return matching ? label(locale, matching.en, matching.ar) : value.replaceAll('_', ' ')
}

export function displayTime(value: string | null | undefined, locale: Locale): string {
  if (!value) return '—'
  return displayBranchTime(value, locale, workspaceZone())
}

export function displayBranchTime(value: string | null | undefined, locale: Locale, timeZone: string): string {
  if (!value) return '—'
  const instant = /(?:Z|[+-]\d\d:\d\d)$/i.test(value)
  const date = new Date(instant ? value : value.length === 10 ? `${value}T00:00Z` : `${value}Z`)
  if (Number.isNaN(date.valueOf())) return value
  // Branch-local timestamps are already in the correct wall time. UTC keeps that time fixed in formatting.
  return regionalDate(formatLocale(locale), {
    timeZone: instant ? timeZone : 'UTC', dateStyle: 'medium', timeStyle: value.length === 10 ? undefined : 'short',
  }).format(date)
}

export const inputTime = (value?: string | null) => localInput(value)

export const nowInBranch = () => inputTime(new Date().toISOString())

export function formattedNumber(value: number | null | undefined, locale: Locale) {
  if (value === undefined || value === null) return '—'
  return new Intl.NumberFormat(formatLocale(locale), { maximumFractionDigits: 2 }).format(value)
}

const currencyDigits = new Map<string, number>()
export function money(value: number | null | undefined, locale: Locale, currency: string) {
  if (value == null) return '—'
  if (!currency) return formattedNumber(value, locale)
  if (!/^[A-Z]{3}$/.test(currency)) return currency + ' ' + formattedNumber(value, locale)
  if (!currencyDigits.has(currency)) currencyDigits.set(currency, new Intl.NumberFormat(locale, { style: 'currency', currency }).resolvedOptions().maximumFractionDigits ?? 2)
  return currency + ' ' + new Intl.NumberFormat(formatLocale(locale), { maximumFractionDigits: currencyDigits.get(currency) }).format(value)
}

export const textOf = (data: FormData, name: string) => String(data.get(name) ?? '').trim()
export const optionalText = (data: FormData, name: string) => textOf(data, name) || null
export const numberOf = (data: FormData, name: string) => Number(textOf(data, name) || 0)
export const optionalNumber = (data: FormData, name: string) => textOf(data, name) === '' ? null : Number(textOf(data, name))

export const body = (method: string, data: unknown): RequestInit => ({ method, body: JSON.stringify(data) })

export function errorText(error: unknown, locale: Locale) {
  if (error instanceof ApiError && error.code === 'DRIVER_CALENDAR_UNAVAILABLE') {
    return label(locale, 'The selected driver is unavailable for part of this trip. Check the driver’s calendar and shift hours.',
      'السائق المحدد غير متاح خلال جزء من هذه الرحلة. راجع تقويم السائق وساعات ورديته.')
  }
  if (error instanceof ApiError && error.code === 'RESOURCE_DOUBLE_BOOKED') {
    const data = error.problem
    const trip = typeof data?.tripReference === 'string' ? `\u2068${data.tripReference}\u2069` : ''
    const from = typeof data?.conflictStartsAt === 'string' ? displayTime(data.conflictStartsAt, locale) : ''
    const to = typeof data?.conflictEndsAt === 'string' ? displayTime(data.conflictEndsAt, locale) : ''
    const booking = from && to ? ` (${from} – ${to})` : ''
    const roles: Record<string, [string, string]> = {
      VEHICLE: ['The selected vehicle', 'المركبة المحددة'], TRAILER: ['The selected trailer', 'المقطورة المحددة'],
      DRIVER: ['The selected driver', 'السائق المحدد'], HELPER: ['The selected co-driver', 'السائق المساعد المحدد'],
      CONTAINER: ['The selected container', 'الحاوية المحددة'],
    }
    const role = typeof data?.resourceKind === 'string' ? roles[data.resourceKind] : undefined
    const resource = label(locale, ...(role ?? ['The selected resource', 'المورد المحدد']))
    return trip ? label(locale, `${resource} is already booked on trip ${trip}${booking}.`, `${resource} محجوز بالفعل في الرحلة ${trip}${booking}.`)
      : label(locale, `${resource} is already booked during this time.`, `${resource} محجوز بالفعل خلال هذه الفترة.`)
  }
  return error instanceof Error ? error.message : label(locale, 'The request failed. Please try again.', 'تعذر إتمام الطلب. يرجى المحاولة مرة أخرى.')
}
