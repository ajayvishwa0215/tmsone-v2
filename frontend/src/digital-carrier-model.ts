import { displayTime, formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import type { MasterChoice } from './master-data-catalog'

export type Carrier = {
  id: string; code: string; name: string; contactName: string; email: string; phone?: string | null
  serviceRegions: string; services?: string | null; tradeLicence?: string | null; licenceExpiresOn?: string | null
  insuranceReference?: string | null; insuranceExpiresOn?: string | null; documentReference?: string | null; notes?: string | null
  status: 'ACTIVE' | 'ONBOARDING' | 'SUSPENDED'; eligible: boolean
  paymentTermsDays?: number | null; equipmentCapabilities?: string[]
  handlesDangerousGoods?: boolean; crossBorder?: boolean; temperatureMonitoring?: boolean
}
export type Offer = { id: string; carrierId: string; carrierName: string; origin: string; destination: string; equipment: string;
  originLocationId?: string | null; destinationLocationId?: string | null;
  availableFrom: string; availableUntil: string; units: number; payloadTonnes: number; vehicleReference?: string | null; notes?: string | null; status: string }
export type TripOption = { id: string; reference: string; origin: string | null; destination: string | null; plannedDispatchAt: string | null;
  equipment: string | null; cargoDescription: string | null; weightTonnes: number | null }
export type Tender = { id: string; reference: string; tripId: string; tripReference: string; tripStatus: string; origin: string; destination: string;
  originLocationId?: string | null; destinationLocationId?: string | null;
  cargoSummary?: string | null; weightTonnes?: number | null; equipment: string; pickupAt: string; responseDueAt: string; budget: number;
  currency: string; requirements?: string | null; status: string; displayStatus: string }
export type Invitation = { carrierId: string; carrierName: string; carrierCode: string; invitedAt: string; note: string | null }
export type Reply = { id: string; carrierId: string; carrierName: string; revision: number; decision: string; quotedRate: number | null;
  capacityId: string | null; vehicleReference: string | null; availability: string | null; revisedPickupAt: string | null; notes: string | null;
  submittedAt: string; current: boolean }
export type Award = { id: string; carrierId: string; carrierName: string; amount: number; currency: string; pickupAt: string; vehicleReference: string | null;
  notes: string | null; status: string; awardedAt: string; revokedAt: string | null; revocationReason: string | null }
export type Activity = { id: string; action: string; note: string | null; occurredAt: string; carrierName: string | null }
export type Settlement = { id: string; reference: string; carrierName: string; tripReference: string; serviceOn: string; netAmount: number; currency: string;
  sourceReference: string | null; status: string; settledAt: string | null }
export type Register = { currency: string; timezone: string; businessDate: string; carriers: Carrier[]; capacity: Offer[];
  tenders: Tender[]; trips: TripOption[]; settlements: Settlement[]; locations: MasterChoice[] }
export type Detail = { tender: Tender; invitations: Invitation[]; responses: Reply[]; awards: Award[]; activity: Activity[] }

const words: Record<string, [string,string]> = {
  ACTIVE: ['Active', 'نشط'], ONBOARDING: ['Onboarding', 'قيد التسجيل'], SUSPENDED: ['Suspended', 'موقوف'], EXPIRED: ['Expired', 'منتهي'],
  OPEN: ['Open', 'مفتوح'], CLOSED: ['Closed', 'مغلق'], DRAFT: ['Draft', 'مسودة'], AWARDED: ['Awarded', 'تم الترسية'],
  CANCELLED: ['Cancelled', 'ملغى'], REVOKED: ['Revoked', 'تم إلغاء الترسية'], APPROVED: ['Approved', 'معتمد'], SETTLED: ['Settled', 'تمت التسوية'],
  ACCEPT: ['Accept', 'قبول'], DECLINE: ['Decline', 'رفض'], CLARIFY: ['Request clarification', 'طلب توضيح'],
  CONFIRMED: ['Available for pickup window', 'متاح في نافذة التحميل'], REVISED_WINDOW: ['Revised pickup', 'وقت تحميل معدل'],
  SUBJECT_TO_CONFIRMATION: ['Subject to confirmation', 'بانتظار التأكيد'],
  ANY: ['Any equipment', 'أي نوع'], FLATBED: ['Flatbed', 'سطحة'], REEFER: ['Refrigerated', 'مبردة'], TANKER: ['Tanker', 'صهريج'],
  LOWBED: ['Lowbed', 'سطحة منخفضة'], CURTAIN_SIDE: ['Curtain-side', 'ستارة جانبية'], BOX_TRUCK: ['Box truck', 'شاحنة مغلقة'],
  PLANNED: ['Planned', 'مخطط'], DISPATCHED: ['Dispatched', 'تم الإرسال'], IN_TRANSIT: ['In transit', 'قيد النقل'],
  DELIVERED: ['Delivered', 'تم التسليم'], CREATED: ['Created', 'تم الإنشاء'], UPDATED: ['Updated', 'تم التحديث'],
  INVITED: ['Carrier invited', 'تمت دعوة الناقل'], INVITATION_REMOVED: ['Invitation removed', 'تمت إزالة الدعوة'],
  RESPONSE_ACCEPT: ['Acceptance received', 'وصل القبول'], RESPONSE_DECLINE: ['Decline received', 'وصل الرفض'],
  RESPONSE_CLARIFY: ['Clarification requested', 'تم طلب توضيح'], PUBLISH: ['Tender published', 'تم نشر العطاء'],
  AWARD: ['Tender awarded', 'تم ترسية العطاء'], REVOKE: ['Award revoked', 'تم إلغاء الترسية'],
  CLOSE: ['Tender closed', 'تم إغلاق العطاء'], CANCEL: ['Tender cancelled', 'تم إلغاء العطاء'],
  CLARIFICATION: ['Clarification reply', 'رد على التوضيح'],
}
export const equipment = ['ANY','FLATBED','REEFER','TANKER','LOWBED','CURTAIN_SIDE','BOX_TRUCK']
export const statuses = ['DRAFT','OPEN','EXPIRED','AWARDED','CLOSED','CANCELLED']
export const carrierWord = (key: string, locale: Locale) => words[key]?.[locale === 'ar' ? 1 : 0] ?? key
export const tonnes = (value: number | null | undefined, locale: Locale) =>
  value == null ? '—' : formattedNumber(value, locale) + ' ' + label(locale, 't', 'طن')
export const dateTime = (value: string | null | undefined, locale: Locale) => displayTime(value, locale)
export const inputTime = (value: string | null | undefined) => value?.slice(0,16) ?? ''
export const lane = (origin: string | null, destination: string | null) => [origin,destination].filter(Boolean).join(' → ') || '—'
export const day = (value: string | null | undefined) => value?.slice(0,10) ?? '—'
export const text = (data: FormData, name: string) => String(data.get(name) ?? '').trim()
export const optional = (data: FormData, name: string) => text(data,name) || null
export const matching = (query: string, ...values: (string | null | undefined)[]) =>
  values.some(value => value?.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()))
export const sameEndpoint = (first: string, firstId: string | null | undefined, second: string, secondId: string | null | undefined) =>
  firstId && secondId ? firstId === secondId : first.trim().toLowerCase() === second.trim().toLowerCase()

export function branchTime(timezone: string, minutes = 0) {
  const date = new Date(Date.now() + minutes * 60000)
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(date)
  const get = (type: Intl.DateTimeFormatPartTypes) => parts.find(part => part.type === type)?.value ?? ''
  return [get('year'),get('month'),get('day')].join('-') + 'T' + get('hour') + ':' + get('minute')
}
