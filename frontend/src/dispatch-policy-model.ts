import { label } from './transport-model'
import type { Choice, Locale } from './transport-model'

export type Mode = 'OFF' | 'WARN' | 'BLOCK'
export type Rules = {
  customsMode: Mode; customsScope: 'ALL' | 'INTER_BRANCH'
  weightMode: Mode; maxWeightTonnes: number | null; weightReadingRequired: boolean; weightException: boolean
  reeferMode: Mode; minTempC: number | null; maxTempC: number | null; reeferException: boolean
  evidenceMaxAgeMinutes: number; readinessMode: Mode; minimumValidityDays: number
}
export type Policy = {
  id: string; version: number; effectiveOn: string; changeReason: string; rules: Rules
  author: string; createdAt: string; approver: string | null; publishedAt: string | null
}
export type Registry = {
  businessDate: string; active: Policy | null; independentApproval: boolean; versions: Policy[]
  trips: { id: string; reference: string; status: string }[]
}
export type EvidenceInput = {
  sourceReference: string; customsClearance: string | null; clearanceReference: string | null; clearanceExpiresOn: string | null
  measuredWeightTonnes: number | null; reeferTemperatureC: number | null
  weightObservedAt: string | null; temperatureObservedAt: string | null
}
export type Evidence = { id: string; values: EvidenceInput; acceptedBy: string; acceptedAt: string }
export type ExceptionApproval = { id: string; reason: string; approvedBy: string; approvedAt: string }
export type Finding = {
  rule: string; outcome: 'PASS' | 'BLOCK' | 'WARN' | 'SKIP'; reason: string; exceptionAllowed: boolean; evidence: string[]
}
export type Assessment = {
  policy: Policy | null; evidence: Evidence | null; findings: Finding[]
  exception: ExceptionApproval | null; mayApproveException: boolean
}
export type Review = {
  current: Assessment | null
  history: {
    id: string; version: number; outcome: 'ALLOW' | 'BLOCK' | 'EXCEPTION'; evaluatedBy: string; decidedAt: string
    evidence: Evidence | null; exception: ExceptionApproval | null; findings: Finding[]
  }[]
}

export const initialRules: Rules = {
  customsMode: 'OFF', customsScope: 'ALL', weightMode: 'OFF', maxWeightTonnes: 30,
  weightReadingRequired: false, weightException: false, reeferMode: 'OFF', minTempC: 2, maxTempC: 6,
  reeferException: false, evidenceMaxAgeMinutes: 60, readinessMode: 'OFF', minimumValidityDays: 7,
}
export const modes: Choice[] = [
  { value: 'OFF', en: 'Disabled', ar: 'معطل' }, { value: 'WARN', en: 'Warn', ar: 'تحذير' },
  { value: 'BLOCK', en: 'Block dispatch', ar: 'منع الإرسال' },
]
export const customsScopes: Choice[] = [
  { value: 'ALL', en: 'All trips', ar: 'جميع الرحلات' },
  { value: 'INTER_BRANCH', en: 'Inter-branch trips', ar: 'الرحلات بين الفروع' },
]
export const clearanceOptions: Choice[] = [
  { value: 'CLEARED', en: 'Cleared', ar: 'مخلَّص جمركياً' }, { value: 'PENDING', en: 'Pending', ar: 'قيد الانتظار' },
  { value: 'HELD', en: 'Held', ar: 'محتجز' },
]
export const policyLabels: Record<string, [string, string]> = {
  ALLOW: ['Dispatch allowed', 'الإرسال مسموح'], PASS: ['Passed', 'مجتاز'], BLOCK: ['Blocked', 'محظور'],
  WARN: ['Warning', 'تحذير'], SKIP: ['Skipped', 'تم التجاوز'], EXCEPTION: ['Approved exception', 'استثناء معتمد'],
  BASE_READINESS: ['Vehicle and driver readiness', 'جاهزية المركبة والسائق'],
  CREDENTIAL_BUFFER: ['Credential validity buffer', 'هامش صلاحية الاعتمادات'],
  CUSTOMS: ['Customs clearance', 'التخليص الجمركي'], WEIGHT: ['Weight and capacity', 'الوزن والسعة'],
  REEFER: ['Reefer temperature', 'درجة حرارة التبريد'], DISABLED: ['Rule disabled', 'القاعدة معطلة'],
  NOT_APPLICABLE: ['Rule does not apply to this trip', 'القاعدة لا تنطبق على هذه الرحلة'],
  READY: ['Trip passed standard dispatch checks', 'اجتازت الرحلة فحوصات الإرسال الأساسية'],
  NOT_READY: ['Trip failed a standard dispatch check', 'لم تجتز الرحلة أحد فحوصات الإرسال الأساسية'],
  CLEARANCE_MISSING: ['Clearance evidence is missing', 'دليل التخليص مفقود'],
  CUSTOMS_HELD: ['Customs hold is recorded', 'يوجد احتجاز جمركي مسجل'],
  CUSTOMS_PENDING: ['Customs clearance is pending', 'التخليص الجمركي قيد الانتظار'],
  CLEARANCE_EXPIRED: ['Clearance has expired', 'انتهت صلاحية التخليص'],
  CLEARANCE_VALID: ['Current clearance is recorded', 'تم تسجيل تخليص ساري المفعول'],
  RATED_CAPACITY_EXCEEDED: ['Measured weight exceeds rated asset capacity', 'الوزن المقاس يتجاوز السعة المعتمدة للمركبة'],
  PLANNED_WEIGHT_EXCEEDED: ['Planned weight exceeds the policy limit', 'الوزن المخطط يتجاوز الحد المحدد'],
  WEIGHT_READING_MISSING: ['Weight reading is required', 'قراءة الوزن مطلوبة'],
  PLANNED_WEIGHT_WITHIN_LIMIT: ['Planned weight is within the policy limit', 'الوزن المخطط ضمن الحد المحدد'],
  WEIGHT_READING_STALE: ['The weight reading is too old', 'قراءة الوزن قديمة'],
  MEASURED_WEIGHT_EXCEEDED: ['Measured weight exceeds the policy limit', 'الوزن المقاس يتجاوز الحد المحدد'],
  MEASURED_WEIGHT_WITHIN_LIMIT: ['Measured weight is within the policy limit', 'الوزن المقاس ضمن الحد المحدد'],
  TEMPERATURE_MISSING: ['Reefer temperature reading is missing', 'قراءة درجة حرارة التبريد مفقودة'],
  TEMPERATURE_STALE: ['The reefer temperature reading is too old', 'قراءة درجة حرارة التبريد قديمة'],
  TEMPERATURE_OUT_OF_RANGE: ['Reefer temperature is outside the approved range', 'درجة حرارة التبريد خارج النطاق المعتمد'],
  TEMPERATURE_IN_RANGE: ['Reefer temperature is within the approved range', 'درجة حرارة التبريد ضمن النطاق المعتمد'],
  CREDENTIAL_BUFFER_MET: ['Recorded expiry dates meet the validity buffer', 'تواريخ انتهاء الصلاحية المسجلة تحقق هامش الصلاحية'],
  CREDENTIAL_BUFFER_SHORT: ['A recorded expiry date is inside the validity buffer', 'أحد تواريخ انتهاء الصلاحية المسجلة داخل هامش الصلاحية'],
}
export const policyLabel = (code: string, locale: Locale) => label(locale, ...(policyLabels[code] ?? [code, code]))
