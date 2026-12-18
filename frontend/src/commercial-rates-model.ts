import { label } from './transport-model'
import type { Choice, Locale } from './transport-model'

export type Customer = { id: string; code: string; name: string }
export type Contract = Customer & { customerId: string }
export type OrderChoice = { id: string; reference: string; customerName: string; origin: string; destination: string }
export type Rate = {
  id: string; contractId: string; customerId: string; contractCode: string; contractName: string; customerName: string
  versionNo: number; origin: string; destination: string; equipment: string | null; serviceType: string | null
  basis: string; currency: string; unitRate: number; variableKmRate: number; minimumCharge: number; fuelSurchargePct: number
  effectiveFrom: string; effectiveTo: string | null; status: string; notes: string | null
  laneId?: string | null; originZoneId?: string | null; destinationZoneId?: string | null
  minimumTonnes?: number | null; belowTonnes?: number | null
}
export type Charge = { code: string; amount: number }
export type MasterCharge = { code: string; name: string; nameAr?: string | null; costCategory?: string | null }
export type TariffPlace = { id: string; code: string; name: string; nameAr?: string | null }
export type RateDetail = { rate: Rate; accessorials: Charge[]; events: { occurredAt: string; action: string; reason: string | null; actor: string | null }[] }
export type RateWorkspace = {
  currency: string; businessDate: string; customers: Customer[]; contracts: Contract[]; rates: Rate[]; orders: OrderChoice[]
  defaults?: { defaultRateBasis: string; fuelSurcharge: number }
  chargeCodes: MasterCharge[]
  lanes: TariffPlace[]
  zones: TariffPlace[]
}
export type Quote = {
  contractId: string | null; rateVersionId: string | null; currency: string; basis: string | null; quantity: number
  unitRate: number; baseAmount: number; fuelSurcharge: number; accessorialAmount: number; total: number
  source: 'CONTRACT_RATE' | 'ORDER_RATE' | 'UNPRICED'; accessorials: Charge[]; warning: string | null
}
export type RateAction = 'SUBMIT' | 'WITHDRAW' | 'APPROVE' | 'RETURN_TO_DRAFT' | 'SUSPEND'

export const rateBases: Choice[] = [
  { value: 'PER_TRIP', en: 'Per trip', ar: 'لكل رحلة' },
  { value: 'PER_KM', en: 'Per kilometre', ar: 'لكل كيلومتر' },
  { value: 'PER_TONNE', en: 'Per tonne', ar: 'لكل طن' },
  { value: 'PER_PALLET', en: 'Per pallet', ar: 'لكل منصة' },
  { value: 'PER_DAY', en: 'Per day', ar: 'لكل يوم' },
  { value: 'FIXED_LANE', en: 'Fixed lane', ar: 'سعر مسار ثابت' },
  { value: 'MIXED_TARIFF', en: 'Fixed + per kilometre', ar: 'سعر ثابت + لكل كيلومتر' },
]

export const chargeOptions: Choice[] = [
  { value: 'LOADING', en: 'Loading', ar: 'التحميل' },
  { value: 'UNLOADING', en: 'Unloading', ar: 'التفريغ' },
  { value: 'WAITING', en: 'Waiting', ar: 'الانتظار' },
  { value: 'DETENTION', en: 'Detention', ar: 'رسوم التأخير' },
  { value: 'TOLL', en: 'Tolls', ar: 'رسوم الطرق' },
  { value: 'OTHER', en: 'Other', ar: 'أخرى' },
]

export const masterChargeChoices = (codes: MasterCharge[]): Choice[] =>
  codes.map(code => ({ value: code.code, en: code.name, ar: code.nameAr || code.name }))

export const rateStatuses: Choice[] = [
  { value: 'ACTIVE', en: 'Active', ar: 'نشط' },
  { value: 'FUTURE', en: 'Starts later', ar: 'يبدأ لاحقاً' },
  { value: 'EXPIRED', en: 'Expired', ar: 'منتهي' },
  { value: 'DRAFT', en: 'Draft', ar: 'مسودة' },
  { value: 'IN_REVIEW', en: 'Pending approval', ar: 'بانتظار الموافقة' },
  { value: 'SUSPENDED', en: 'Suspended', ar: 'موقوف' },
]

export const rateActions: Choice[] = [
  { value: 'SUBMIT', en: 'Submit for approval', ar: 'إرسال للموافقة' },
  { value: 'WITHDRAW', en: 'Withdraw to draft', ar: 'سحب إلى المسودة' },
  { value: 'APPROVE', en: 'Approve rate', ar: 'اعتماد السعر' },
  { value: 'RETURN_TO_DRAFT', en: 'Return to draft', ar: 'إرجاع إلى المسودة' },
  { value: 'SUSPEND', en: 'Suspend rate', ar: 'إيقاف السعر' },
  { value: 'CREATED', en: 'Rate created', ar: 'تم إنشاء السعر' },
  { value: 'EDITED', en: 'Draft edited', ar: 'تم تعديل المسودة' },
]

export function effectiveStatus(rate: Rate, businessDate: string) {
  if (rate.status !== 'ACTIVE') return rate.status
  if (rate.effectiveTo && rate.effectiveTo < businessDate) return 'EXPIRED'
  return rate.effectiveFrom > businessDate ? 'FUTURE' : 'ACTIVE'
}

export function quoteWarning(warning: string, locale: Locale) {
  const warnings: Record<string, [string, string]> = {
    NO_RATE: ['No approved rate matched the customer, lane and service date.', 'لا يوجد سعر معتمد يطابق العميل والمسار وتاريخ الخدمة.'],
    DISTANCE_REQUIRED: ['The matched tariff needs an order distance. Enter the lane kilometres to preview pricing.', 'تتطلب التعرفة المطابقة مسافة الطلب. أدخل كيلومترات المسار لمعاينة السعر.'],
    WEIGHT_REQUIRED: ['The matched tariff needs a positive weight in tonnes.', 'تتطلب التعرفة المطابقة وزناً موجباً بالأطنان.'],
    PALLETS_REQUIRED: ['The matched tariff needs a pallet count.', 'تتطلب التعرفة المطابقة عدد المنصات.'],
    DAYS_REQUIRED: ['The matched tariff needs the number of chargeable days.', 'تتطلب التعرفة المطابقة عدد الأيام القابلة للفوترة.'],
  }
  const text = warnings[warning]
  return text ? label(locale, ...text) : warning
}

export const fieldText = (form: FormData, key: string) => String(form.get(key) ?? '').trim()
export const optionalText = (form: FormData, key: string) => fieldText(form, key) || null
export const optionalNumber = (form: FormData, key: string) => fieldText(form, key) ? Number(fieldText(form, key)) : null
