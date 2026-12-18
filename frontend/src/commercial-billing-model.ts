import type { CommercialContext } from './commercial-shared'
import type { CarrierInvoiceAuditReport } from './carrier-invoice-audit'
import type { Locale } from './transport-model'
import type { MasterCharge } from './commercial-rates-model'

export type Invoice = {
  id: string; reference: string; customerName: string; sellerName: string; customerTaxId: string | null
  sellerTaxId: string | null; documentType: 'INVOICE' | 'CREDIT'; status: string; currency: string
  documentRegime: 'LEGACY' | 'UAE_VAT' | 'CONFIGURED_TAX' | 'COMMERCIAL'; sellerAddress: string | null; customerAddress: string | null
  customerRegistered: boolean | null; taxIssueOn: string | null
  taxRate: number; serviceOn: string; invoiceOn: string; dueOn: string; purchaseReference: string | null
  paymentTermsDays?: number
  notes: string | null; netAmount: number; taxAmount: number; totalAmount: number; sourceReference: string | null
  creditReference: string | null; exportReference: string | null; issuedAt: string | null
}
export type Billable = {
  orderId: string; orderReference: string; customerId: string; customerName: string; customerReference: string | null
  pickupLocation: string; deliveryLocation: string; orderRate: number; tripReference: string
  serviceOn: string | null; podCondition: string | null; proofReady: boolean
  orderQuantity: number; deliveredQuantity: number | null; unit: string
  billingAddress?: string | null; trn?: string | null; creditTermsDays?: number | null
  jobReference?: string | null; deliveryOrderReference?: string | null; projectId?: string | null
  projectReference?: string | null; projectName?: string | null; containerCode?: string | null
}
export type InvoiceTaxComponent = { code: string; name: string; nameAr?: string | null; rate: number; amount: number }
export type InvoiceTaxLine = { taxAmount?: number; taxCategoryCode?: string | null; taxCategoryName?: string | null;
  taxCategoryNameAr?: string | null; taxComponents?: InvoiceTaxComponent[] }
export type InvoiceLine = InvoiceTaxLine & {
  id: string; lineNo: number; chargeCode: string; description: string; pricingBasis: string; pricingSource: string; pricingWarning: string | null
  quantity: number; unitPrice: number; expectedAmount: number; netAmount: number; taxAmount: number
  adjustmentReason: string | null; orderId: string; tripId: string; serviceOn: string; orderReference: string
  tripReference: string; contractCode: string | null; podCondition: string | null
  chargeName?: string | null; chargeNameAr?: string | null
}
export type BillingRegister = CommercialContext & { invoices: Invoice[]; delivered: Billable[]; taxRate: number; countryCode?: string;
  sellerTaxId?: string; sellerAddress?: string;
  paymentTermsDays?: number; chargeCodes: (MasterCharge & { taxCategoryCode?: string | null })[] }
export type BillingEvent = { action: string; notes: string | null; occurredAt: string; actor: string }
export type InvoiceDetail = { invoice: Invoice; lines: InvoiceLine[]; events: BillingEvent[]; taxComponents?: InvoiceTaxComponent[] }
export type InvoicePreviewLine = InvoiceTaxLine & {
  chargeCode: string; description: string; pricingBasis: string; pricingSource: string
  pricingWarning: string | null; quantity: number; unitPrice: number; net: number; orderReference?: string
}
export type DraftInvoicePreview = {
  currency: string; netAmount: number; taxAmount: number; totalAmount: number
  taxComponents?: InvoiceTaxComponent[]; lines: InvoicePreviewLine[]
}
export type InvoicePreview = Pick<DraftInvoicePreview, 'currency' | 'taxComponents' | 'lines'> & {
  order: Billable; expectedNetAmount: number; expectedTaxAmount?: number; expectedTotalAmount?: number
}
export type Settlement = {
  id: string; reference: string; tripReference: string | null; vehicleCode: string | null; payeeType: 'DRIVER' | 'CARRIER'
  driverId: string | null; payeeName: string; status: string; currency: string; serviceOn: string
  settlementCycle?: string; paymentDueOn?: string
  payBasis: string; units: number; unitRate: number; baseAmount: number; allowances: number; deductions: number
  netAmount: number; sourceReference: string | null; notes: string | null; paymentReference: string | null; exportReference: string | null
  driverSplitBasis: 'ALLOCATED_FIXED' | 'ACTUAL_METERED' | null; carrierRecoveryId: string | null
  mainLegOrderId?: string | null; mainLegMode?: 'RAIL' | 'WATER' | null; mainLegInvoiceId?: string | null
  shipmentReference?: string | null; bookingReference?: string | null
}
export type SettlementTrip = {
  id: string; reference: string; vehicleCode: string | null; serviceOn: string; driverId: string | null
  driverName: string | null; driverRate: number | null; driverBasis: string | null; helperId: string | null
  helperName: string | null; helperRate: number | null; helperBasis: string | null; estimatedDriverPay: number
  distanceKm: number | null; durationMinutes: number | null
  awardedCarrierName?: string | null; awardedCarrierRate?: number | null
}
export type SettlementRegister = CommercialContext & { settlements: Settlement[]; trips: SettlementTrip[];
  carriers: { id: string; code: string; name: string }[] }
export type SettlementAssignment = {
  role: 'CURRENT_PRIMARY' | 'PRIOR_PRIMARY' | 'HELPER'; vehicleId: string | null; vehicleCode: string | null
  assignedFrom: string | null; assignedUntil: string | null; changeId: string | null; reason: string | null
}
export type SettlementDriver = {
  id: string; name: string; code: string; payBasis: string | null; payRate: number | null
  reserved: boolean; assignments: SettlementAssignment[]
}
export type RecoveryPayable = {
  id: string; carrierName: string; vehicleCode: string | null; carrierPayable: number
  releaseReference: string; financialNote: string; reserved: boolean
}
export type SettlementPayees = { splitRequired: boolean; recoveryRequired: boolean; drivers: SettlementDriver[]; recoveries: RecoveryPayable[] }
export type SettlementDetail = {
  settlement: Settlement; events: BillingEvent[]; assignmentEvidence: SettlementAssignment[]
  carrierInvoiceAudit?: CarrierInvoiceAuditReport
}
export type ChargeInput = { orderId: string; chargeCode: string; description: string; amount: string }
export type Translate = (en: string, ar: string) => string

const vocabulary: Record<string, [string, string]> = {
  DRAFT: ['Draft', 'مسودة'], APPROVED: ['Approved', 'معتمد'], ISSUED: ['Issued', 'صادر'], VOID: ['Voided', 'ملغى'],
  SETTLED: ['Settled', 'تمت التسوية'], CREDIT: ['Credit note', 'إشعار دائن'], INVOICE: ['Invoice', 'فاتورة'],
  UAE_VAT_INVOICE: ['Tax Invoice', 'فاتورة ضريبية'], UAE_VAT_CREDIT: ['Tax Credit Note', 'إشعار دائن ضريبي'],
  TAX_DETAILS_EDITED: ['Tax details updated', 'تم تحديث البيانات الضريبية'],
  BILLING_DETAILS_SYNCED: ['Billing details refreshed', 'تم تحديث بيانات الفوترة'],
  PER_TRIP_CLOSE: ['Per trip','لكل رحلة'], DAILY: ['Daily','يومي'], WEEKLY: ['Weekly','أسبوعي'],
  BIWEEKLY: ['Every two weeks','كل أسبوعين'], MONTHLY: ['Month end','نهاية الشهر'],
  DRIVER: ['Driver', 'السائق'], CARRIER: ['Carrier or subcontractor', 'الناقل أو المقاول الفرعي'],
  CURRENT_PRIMARY: ['Current primary driver', 'السائق الأساسي الحالي'], PRIOR_PRIMARY: ['Earlier primary driver', 'السائق الأساسي السابق'],
  HELPER: ['Trip helper', 'مساعد الرحلة'], ALLOCATED_FIXED: ['Agreed fixed share', 'حصة ثابتة متفق عليها'],
  ACTUAL_METERED: ['Verified actual units', 'الوحدات الفعلية الموثقة'],
  GOOD: ['Confirmed', 'مؤكد'], PART_DELIVERY: ['Partial delivery', 'تسليم جزئي'],
  SHORTAGE: ['Shortage', 'نقص'], DAMAGE: ['Damaged cargo', 'بضاعة تالفة'],
  BASE: ['Transport service', 'خدمة النقل'], FUEL_SURCHARGE: ['Fuel surcharge', 'رسوم الوقود الإضافية'],
  WAITING: ['Waiting', 'الانتظار'], DETENTION: ['Detention', 'التأخير'], TOLL: ['Toll', 'رسوم الطرق'],
  LOADING: ['Loading', 'التحميل'], UNLOADING: ['Unloading', 'التفريغ'], OTHER: ['Other', 'أخرى'],
  FIXED: ['Fixed charge', 'رسوم ثابتة'], SALARY: ['Apportioned salary', 'حصة الراتب'],
  PER_TRIP: ['Per trip', 'لكل رحلة'], PER_KM: ['Per kilometre', 'لكل كيلومتر'], PER_DAY: ['Per day', 'لكل يوم'],
  HOURLY: ['Per hour', 'لكل ساعة'], PER_PALLET: ['Per pallet', 'لكل منصة'], PER_TONNE: ['Per tonne', 'لكل طن'],
  MIXED_TARIFF: ['Mixed tariff', 'تعرفة مختلطة'], CONTRACT_RATE: ['Contract rate', 'تعرفة العقد'],
  ORDER_RATE: ['Saved order price', 'سعر الطلب المسجل'], ADDITIONAL_SERVICE: ['Added service', 'خدمة إضافية'],
  PROJECT_JOB: ['Project job price', 'سعر مهمة المشروع'],
  NO_RATE: ['No applicable contract rate', 'لا توجد تعرفة عقد مطابقة'],
  DISTANCE_REQUIRED: ['Contract rate needs distance', 'تحتاج تعرفة العقد إلى المسافة'],
  WEIGHT_REQUIRED: ['Contract rate needs weight', 'تحتاج تعرفة العقد إلى الوزن'],
  PALLETS_REQUIRED: ['Contract rate needs pallet count', 'تحتاج تعرفة العقد إلى عدد المنصات'],
  DAYS_REQUIRED: ['Contract rate needs duration in days', 'تحتاج تعرفة العقد إلى المدة بالأيام'],
  DELIVERED_QUANTITY_REQUIRED: ['Review confirmed delivered quantity', 'راجع كمية التسليم المؤكدة'],
  NO_DELIVERED_QUANTITY: ['No delivered quantity eligible for this tariff', 'لا توجد كمية مسلّمة مؤهلة لهذه التعرفة'],
  CREATED: ['Draft saved', 'تم حفظ المسودة'], LINE_ADJUSTED: ['Line adjusted', 'تم تعديل البند'],
  CREDITED: ['Credited', 'تم إصدار الإشعار الدائن'], CREDIT_FULL: ['Issue full credit note', 'إصدار إشعار دائن كامل'],
  APPROVE: ['Approve', 'اعتماد'], REOPEN: ['Return to draft', 'إعادة إلى المسودة'], ISSUE: ['Issue invoice', 'إصدار الفاتورة'],
  VOID_ACTION: ['Void', 'إلغاء السجل'], SETTLE: ['Record payment', 'تسجيل السداد'],
  LINK_EXPORT: ['Record accounting handoff', 'تسجيل التسليم للمحاسبة'],
}
export const extraChargeCodes = ['WAITING','DETENTION','TOLL','LOADING','UNLOADING','OTHER']
export function billingWord(key: string, locale: Locale) {
  const words = vocabulary[key]
  return words ? words[locale === 'ar' ? 1 : 0] : key.replaceAll('_', ' ')
}
export function formText(form: FormData, name: string) {
  return String(form.get(name) ?? '').trim()
}
export function matchesBilling(query: string, ...values: (string | null)[]) {
  return values.some(value => value?.toLowerCase().includes(query.trim().toLowerCase()))
}
