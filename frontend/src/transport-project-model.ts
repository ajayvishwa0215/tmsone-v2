import { regionalDate } from './regional'
import { formatLocale } from './transport-model'
import type { MasterChoice, MasterValue, Words } from './master-data-catalog'
import type { Choice, Locale } from './transport-model'

export type ProjectChoice = MasterChoice & { customerId?: string; details?: Record<string, MasterValue> }

export type ProjectLookups = {
  projects: ProjectSummary[]
  customers: ProjectChoice[]
  contracts: ProjectChoice[]
  lanes: ProjectChoice[]
  commodities: ProjectChoice[]
  containerMasters: ProjectChoice[]
  consignees: ProjectChoice[]
  chargeCodes: ProjectChoice[]
  locations: ProjectChoice[]
  vehicles: ProjectChoice[]
  trailers: ProjectChoice[]
  drivers: ProjectChoice[]
  currency: string
}

export type ProjectCharge = {
  chargeCode: string
  description: string
  quantity: number
  buyUnitPrice: number
  sellUnitPrice: number
}

export type ProjectMaterial = {
  id?: string
  laneId?: string | null
  materialId?: string | null
  description: string
  materialType?: string | null
  materialSubtype?: string | null
  priceBasis: string
  unit: string
  quantity: number
  weightTonnes?: number | null
  buyUnitPrice: number
  sellUnitPrice: number
  charges: ProjectCharge[]
}

export type ProjectContainer = {
  id?: string
  containerMasterId?: string | null
  containerNumber: string
  sealNumber?: string | null
  sizeFt: number
  containerType?: string | null
  commodity?: string | null
  assignedJobId?: string | null
}

export const costRateLabels = {
  salary: ['Salary', 'الراتب'],
  fuel: ['Fuel', 'الوقود'],
  vehicle: ['Vehicle', 'المركبة'],
  trailer: ['Trailer', 'المقطورة'],
  other: ['Other', 'أخرى'],
} as const satisfies Record<string, Words>
export type CostCategory = keyof typeof costRateLabels
export type ProjectCostRates = Partial<Record<CostCategory, number | null>>
export const costCategories = Object.keys(costRateLabels) as CostCategory[]

export const commissionLabels = {
  ROUTE: ['Route', 'المسار'],
  VEHICLE: ['Vehicle', 'المركبة'],
  TRAILER: ['Trailer', 'المقطورة'],
  TRIP: ['Trips', 'الرحلات'],
  DRIVER: ['Driver', 'السائق'],
  HELPER: ['Helper', 'المساعد'],
} as const satisfies Record<string, Words>
export type CommissionCategory = keyof typeof commissionLabels
export type ProjectCommission = { category: CommissionCategory; basis: string; rate: number }
export const commissionCategories = Object.keys(commissionLabels) as CommissionCategory[]

export const consignorFields = {
  reference: ['Reference', 'المرجع'],
  name: ['Name', 'الاسم'],
  country: ['Country', 'الدولة'],
  city: ['City', 'المدينة'],
  streetAddress: ['Street address', 'عنوان الشارع'],
  postalCode: ['Postal code', 'الرمز البريدي'],
  phone: ['Phone', 'الهاتف'],
  sitePhone: ['Site phone', 'هاتف الموقع'],
  fax: ['Fax', 'الفاكس'],
  webAddress: ['Website', 'الموقع الإلكتروني'],
} as const satisfies Record<string, Words>
type ConsignorField = keyof typeof consignorFields
export const consignorKeys = Object.keys(consignorFields) as ConsignorField[]
export type ProjectConsignor = Partial<Record<ConsignorField, string | null>>

export type ProjectSummary = {
  id: string
  version: number
  reference: string
  name: string
  projectType: string
  customerId: string
  customerName: string
  quotationReference?: string | null
  status: string
  bookingDate: string
  startDate: string
  endDate?: string | null
  quantity?: number | null
  unit: string
  weightTonnes?: number | null
  totalQuantity: number
  completedQuantity: number
  remainingQuantity: number
  jobCount: number
  beCode?: string | null
  blCode?: string | null
}

export type ProjectRecord = ProjectSummary & {
  contractId?: string | null
  department?: string | null
  salesperson?: string | null
  consignor?: ProjectConsignor | null
  voyage?: string | null
  vessel?: string | null
  berthingDate?: string | null
  demurrageFreeDays?: number | null
  mobileSync: boolean
  containerRequired: boolean
  materials: ProjectMaterial[]
  containers: ProjectContainer[]
  costRates: ProjectCostRates
  commissionRates: ProjectCommission[]
  jobs: ProjectJobSummary[]
}

export type ProjectJobTotals = {
  quantity: number | null
  sellingTotal: number
  totalCost: number
  profit: number
  costLines: { category: string; amount: number }[]
  commissionLines: { category: CommissionCategory; amount: number }[]
}

export type ProjectJobSummary = {
  id: string
  version: number
  reference: string
  projectId: string
  status: string
  customerId: string
  customerName: string
  containerId?: string | null
  containerNumber?: string | null
  vehicleId?: string | null
  vehicleName?: string | null
  laneId?: string | null
  originId?: string | null
  destinationId?: string | null
  consigneeId?: string | null
  orderId?: string | null
  orderReference?: string | null
  orderStatus?: string | null
  tripId?: string | null
  tripReference?: string | null
  tripStatus?: string | null
  invoiceReference?: string | null
  invoiceStatus?: string | null
  startAt: string
  endAt?: string | null
  executionMode: string
  deliveryOrderReference?: string | null
  totals: ProjectJobTotals
}

export type ProjectJob = ProjectJobSummary & {
  equipment: string | null
  trailerId?: string | null
  driverId?: string | null
  helperId?: string | null
  routeSource: string
  stopovers?: { locationId: string; notes?: string | null }[] | null
  originName?: string | null
  destinationName?: string | null
  distanceKm?: number | null
  costDistanceKm?: number | null
  costStartLocationId?: string | null
  costEndLocationId?: string | null
  days?: number | null
  trips: number
  allowance?: number | null
  fuelQuantity?: number | null
  fuelCash?: number | null
  overtime?: number | null
  extraCommission?: number | null
  extraHelperCommission?: number | null
  serviceAmount?: number | null
  advanceAmount?: number | null
  externalCost?: number | null
  remarks?: string | null
  materials: ProjectMaterial[]
  costRates: ProjectCostRates
  commissionRates: ProjectCommission[]
}

const choice = (value: string, en: string, ar: string): Choice => ({ value, en, ar })
export const projectTypes = [
  choice('STANDARD', 'Standard', 'قياسي'), choice('CONTRACTUAL', 'Contractual', 'تعاقدي'), choice('ADHOC', 'Ad hoc', 'حسب الطلب'),
]
export const projectStatuses = [
  choice('SCHEDULED', 'Scheduled', 'مجدول'), choice('IN_PROGRESS', 'In progress', 'قيد التنفيذ'),
  choice('COMPLETED', 'Completed', 'مكتمل'), choice('CANCELLED', 'Cancelled', 'ملغى'),
]
export const closedProjectStatuses = new Set(['COMPLETED', 'CANCELLED'])
export const executionModes = [choice('INTERNAL', 'Internal fleet', 'الأسطول الداخلي'), choice('EXTERNAL', 'External capacity', 'سعة خارجية')]
export const routeSources = [choice('PROJECT', 'From project', 'من المشروع'), choice('ALL', 'All branch routes', 'جميع مسارات الفرع')]
export const materialBases = [
  choice('PER_UNIT', 'Per unit', 'لكل وحدة'), choice('PER_TRIP', 'Per trip', 'لكل رحلة'),
  choice('PER_KM', 'Per kilometre', 'لكل كيلومتر'), choice('PER_TONNE', 'Per tonne', 'لكل طن'),
  choice('PER_PALLET', 'Per pallet', 'لكل منصة'), choice('PER_DAY', 'Per day', 'لكل يوم'),
  choice('FIXED', 'Fixed', 'ثابت'), choice('FIXED_LANE', 'Fixed lane', 'تعرفة ثابتة للمسار'),
]
export const commissionBases = [
  choice('FIXED', 'Fixed', 'ثابت'), choice('PER_KM', 'Per kilometre', 'لكل كيلومتر'),
  choice('PER_TRIP', 'Per trip', 'لكل رحلة'), choice('PERCENT_OF_REVENUE', 'Percent of revenue', 'نسبة من الإيراد'),
]

export function choiceText(item: ProjectChoice | undefined, locale: Locale) {
  if (!item) return undefined
  return locale === 'ar' && item.nameAr ? item.nameAr : item.name
}

export function detailsText(item: ProjectChoice | undefined, key: string) {
  const value = item?.details?.[key]
  return typeof value === 'string' ? value : ''
}

export function projectDate(value: string | null | undefined, locale: Locale, withTime = false) {
  if (!value) return '—'
  // Project dates and job wall-clock values are stored in the branch's civil time.
  const absolute = /(?:Z|[+-]\d\d:\d\d)$/i.test(value)
  const date = new Date(absolute ? value : value.length === 10 ? value + 'T00:00:00Z' : value + 'Z')
  if (!Number.isFinite(date.valueOf())) return value
  return regionalDate(formatLocale(locale), {
    timeZone: absolute ? undefined : 'UTC', dateStyle: 'medium', timeStyle: withTime ? 'short' : undefined,
  }).format(date)
}

export function projectNow(zone: string) {
  const formatter = new Intl.DateTimeFormat('sv-SE', { timeZone: zone, dateStyle: 'short', timeStyle: 'short' })
  return formatter.format(new Date()).replace(' ', 'T')
}
