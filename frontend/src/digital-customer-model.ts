import { regionalDate } from './regional'
import { formatLocale, label } from './transport-model'
import type { Choice, Locale } from './transport-model'
import type { MasterChoice, MasterRefs } from './master-data-catalog'

export type Customer = { id: string; code: string; name: string }
export type PortalRequest = {
  id: string; reference: string; customerId: string; customerName: string; customerReference?: string
  pickupLocation: string; deliveryLocation: string; pickupAt: string; deliveryAt?: string
  cargoDescription: string; quantity: number; unit: string; weightTonnes: number; equipment: string; serviceType: string
  targetRate?: number | null; approvedRate?: number | null; pickupContact?: string; deliveryContact?: string
  priority: string; instructions?: string; status: string; version: number; orderId?: string; orderReference?: string
  createdAt: string; updatedAt: string
  masterData?: MasterRefs
  withdrawalReason?: MasterChoice
}
export type RequestDetail = { request: PortalRequest; events: { action: string; actorSide: string; note?: string; occurredAt: string }[] }
export type PortalShipment = {
  id: string; reference: string; customerId: string; customerName: string; customerReference?: string; status: string
  pickupLocation: string; deliveryLocation: string; pickupAt: string; deliveryAt?: string; latestEta?: string
  cargoDescription: string; quantity: number; unit: string; weightTonnes: number; equipment: string; serviceType: string
  tripReference?: string; deliveredAt?: string; podCondition?: string; podSignature?: string; fileName?: string; hasPod: boolean
}
export type ShipmentDetail = {
  shipment: PortalShipment
  milestones: { milestone: string; milestoneAt: string; location?: string }[]
  pod: { receiver?: string; deliveredAt?: string; condition?: string; signature?: string; deliveredQuantity?: number; reference?: string; fileName?: string }
}
export type PortalThread = {
  id: string; customerId: string; customerName: string; reference: string; subject: string; status: 'OPEN' | 'CLOSED'
  updatedAt: string; requestId?: string; orderId?: string; requestReference?: string; orderReference?: string; lastSide: string
}
export type ThreadDetail = { thread: PortalThread; messages: { id: string; body: string; actorSide: string; sentAt: string }[] }
export type MessageLink = { customerId?: string; requestId?: string; orderId?: string; subject?: string }
export type CustomerWorkspace = {
  currency: string; timezone: string; businessDate: string; customers: Customer[]
  requests: PortalRequest[]; shipments: PortalShipment[]; threads: PortalThread[]
  counts: { review: number; messages: number; activeShipments: number }
}
export type WorkflowAction = 'SUBMIT' | 'WITHDRAW' | 'REVIEW' | 'RETURN' | 'APPROVE' | 'REJECT' | 'CONVERT'

export const requestStatuses: Choice[] = [
  { value: 'DRAFT', en: 'Draft', ar: 'مسودة' },
  { value: 'SUBMITTED', en: 'Submitted', ar: 'تم الإرسال' },
  { value: 'UNDER_REVIEW', en: 'Under review', ar: 'قيد المراجعة' },
  { value: 'RETURNED', en: 'Changes requested', ar: 'تعديلات مطلوبة' },
  { value: 'APPROVED', en: 'Approved', ar: 'معتمد' },
  { value: 'REJECTED', en: 'Rejected', ar: 'مرفوض' },
  { value: 'CONVERTED', en: 'Order booked', ar: 'تم حجز الطلب' },
  { value: 'WITHDRAWN', en: 'Withdrawn', ar: 'مسحوب' },
]

export const actions: Record<WorkflowAction, [string, string]> = {
  SUBMIT: ['Submit for review', 'إرسال للمراجعة'],
  WITHDRAW: ['Withdraw request', 'سحب الطلب'],
  REVIEW: ['Start review', 'بدء المراجعة'],
  RETURN: ['Request changes', 'طلب تعديلات'],
  APPROVE: ['Approve rate and request', 'اعتماد السعر والطلب'],
  REJECT: ['Reject request', 'رفض الطلب'],
  CONVERT: ['Book order for planning', 'حجز الطلب للتخطيط'],
}

const activity: Record<string, [string, string]> = {
  CREATE: ['Draft created', 'أنشئت المسودة'],
  EDIT: ['Requirements updated', 'حُدثت المتطلبات'],
  SUBMIT: ['Submitted for review', 'أرسل للمراجعة'],
  WITHDRAW: ['Request withdrawn', 'سحب الطلب'],
  REVIEW: ['Review started', 'بدأت المراجعة'],
  RETURN: ['Changes requested', 'طُلبت تعديلات'],
  APPROVE: ['Request approved', 'اعتُمد الطلب'],
  REJECT: ['Request rejected', 'رفض الطلب'],
  CONVERT: ['Order booked', 'حُجز الطلب'],
  ORDER_BOOKED: ['Order booked', 'حُجز الطلب'],
  DISPATCHED: ['Trip dispatched', 'أرسلت الرحلة'],
  DEPARTED: ['Vehicle departed', 'غادرت المركبة'],
  DELAY: ['Transport delay reported', 'تم الإبلاغ عن تأخير النقل'],
  STOP_PICKUP: ['Pickup stop completed', 'اكتملت محطة الاستلام'],
  STOP_DELIVERY: ['Delivery stop completed', 'اكتملت محطة التسليم'],
  POD_RECORDED: ['Proof of delivery recorded', 'سُجل إثبات التسليم'],
  OPERATIONS: ['Operations', 'العمليات'],
  CUSTOMER: ['Customer', 'العميل'],
  OPEN: ['Open', 'مفتوح'],
  CLOSED: ['Closed', 'مغلق'],
  GOOD: ['Good condition', 'حالة جيدة'],
  SHORTAGE: ['Shortage', 'نقص'],
  DAMAGE: ['Damage', 'تلف'],
  PART_DELIVERY: ['Partial delivery', 'تسليم جزئي'],
  RECEIVER_SIGNED: ['Receiver signed', 'تم توقيع المستلم'],
  DIGITAL_CONFIRMATION: ['Digitally confirmed', 'تأكيد إلكتروني'],
  UNAVAILABLE: ['Signature unavailable', 'التوقيع غير متاح'],
}

export function activityLabel(value: string, locale: Locale) {
  return activity[value] ? label(locale, ...activity[value]) : value
}

export function portalTime(value: string | null | undefined, locale: Locale, timezone: string) {
  if (!value) return '—'
  const hasOffset = /(?:Z|[+-]\d\d:\d\d)$/i.test(value)
  const date = new Date(hasOffset ? value : value + 'Z')
  if (Number.isNaN(date.valueOf())) return value
  return regionalDate(formatLocale(locale), {
    timeZone: hasOffset ? timezone : 'UTC', dateStyle: 'medium', timeStyle: 'short',
  }).format(date)
}
