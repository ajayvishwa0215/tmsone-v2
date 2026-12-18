import { formatLocale, label, type Locale } from './transport-model'

export const depotFuelTypes = {
  DIESEL: ['Diesel', 'ديزل'], PETROL: ['Petrol', 'بنزين'], ADBLUE: ['AdBlue', 'أدبلو'], OTHER: ['Other', 'أخرى'],
} as const

export const depotActions = {
  RECEIPT: ['Receive fuel', 'استلام وقود'],
  ISSUE: ['Dispense to vehicle', 'صرف وقود للمركبة'],
  STOCK_RECONCILIATION: ['Reconcile tank stock', 'تسوية مخزون الخزان'],
  METER_RECONCILIATION: ['Reconcile pump meter', 'تسوية عداد المضخة'],
} as const

export type DepotAction = keyof typeof depotActions
export type Tank = {
  id: string; code: string; name: string; location: string | null; fuelType: keyof typeof depotFuelTypes
  capacityLitres: number; stockLitres: number; averageUnitCost: number | null; active: boolean; version: number
}
export type Pump = { id: string; tankId: string; code: string; name: string; meterLitres: number; active: boolean; version: number }
export type DepotActivity = {
  id: string; eventType: DepotAction; occurredAt: string; reference: string; tankCode: string; fuelType: Tank['fuelType']
  pumpCode: string | null; quantityDelta: number; beforeLitres: number; afterLitres: number
  beforeMeterLitres: number | null; afterMeterLitres: number | null; unitPrice: number | null; valueAmount: number
  vehicleCode: string | null; driverName: string | null; tripReference: string | null; fillId: string | null; actorName: string; notes: string | null
}
export type DepotWorkspaceData = {
  tanks: Tank[]; pumps: Pump[]; activity: { rows: DepotActivity[]; total: number }; timezone: string; currency: string
  businessDate: string; from: string; to: string
}
export type DepotLookups = {
  vehicles: { id: string; code: string; name: string; kind: string; odometerKm: number | null }[]
  drivers: { id: string; code: string; name: string }[]
  trips: { id: string; reference: string; vehicleId: string; driverId: string | null; helperId: string | null }[]
}
export type DepotEditor =
  | { kind: 'tank'; tank?: Tank }
  | { kind: 'pump'; pump?: Pump }
  | { kind: 'activity'; activity: DepotAction; tank: Tank; pump?: Pump }

export function depotNumber(value: number | null, locale: Locale, digits = 3) {
  return value == null ? '—' : new Intl.NumberFormat(formatLocale(locale),
    { maximumFractionDigits: digits }).format(value)
}

const arabicErrors: Readonly<Record<string, string>> = {
  'Choose an activity range of up to 366 days ending today or earlier': 'اختر فترة لا تتجاوز ٣٦٦ يوماً وتنتهي اليوم أو قبله.',
  'This tank code already exists in the branch': 'رمز الخزان مستخدم في هذا الفرع.',
  'This pump code already exists in the branch': 'رمز المضخة مستخدم في هذا الفرع.',
  'Reload the tank before changing its settings': 'أعد تحميل الخزان قبل تعديل إعداداته.',
  'Reload the pump before changing its settings': 'أعد تحميل المضخة قبل تعديل إعداداتها.',
  'Capacity cannot be lower than current stock': 'لا يمكن أن تقل السعة عن رصيد المخزون الحالي.',
  'A tank can be deactivated once its stock is zero and its pumps are inactive': 'لتعطيل الخزان، يجب أن يكون مخزونه صفراً وأن تكون مضخاته معطّلة.',
  'Select an active fuel tank': 'اختر خزان وقود نشطاً.',
  'Activate the linked tank first': 'فعّل الخزان المرتبط أولاً.',
  'Choose an active pump linked to this tank': 'اختر مضخة نشطة مرتبطة بهذا الخزان.',
  'Choose a transaction time that has already occurred': 'اختر وقت معاملة مضى بالفعل.',
  'The transaction time cannot precede the latest posting for this tank': 'وقت المعاملة يسبق آخر حركة مرحّلة لهذا الخزان.',
  'This reference has already been posted for this tank and activity': 'رُحّل هذا المرجع من قبل لنفس الخزان والإجراء.',
  'This posting request was already used with different details': 'استُخدم طلب الترحيل نفسه من قبل ببيانات مختلفة.',
  'Enter the received litres and unit cost': 'أدخل اللترات المستلمة وتكلفة اللتر.',
  'Not enough fuel remains in this tank': 'رصيد الوقود المتبقي في الخزان غير كافٍ.',
  'This posting would exceed the tank capacity': 'تتجاوز هذه الحركة سعة الخزان.',
  'The tank balance has changed. Refresh and verify the measured stock again': 'تغيّر رصيد الخزان. حدّث السجل وتحقّق من القياس مرة أخرى.',
  'Post an opening fuel receipt with its unit cost first': 'رحّل استلام الوقود الافتتاحي مع تكلفة اللتر أولاً.',
  'The pump meter has changed. Refresh and verify the readings again': 'تغيّرت قراءة المضخة. حدّث السجل وتحقّق من القراءات مرة أخرى.',
  'Enter a meter reading at or above the last reading': 'أدخل قراءة تساوي القراءة السابقة أو تزيد عليها.',
  'Odometer reading conflicts with the earlier or later readings for this asset': 'تتعارض قراءة عداد المسافة مع قراءات المركبة السابقة أو اللاحقة.',
}

export function depotError(error: unknown, locale: Locale) {
  if (error instanceof Error && locale === 'en') return error.message
  if (error instanceof Error && Object.hasOwn(arabicErrors, error.message)) return label(locale, error.message, arabicErrors[error.message])
  return label(locale, 'The operation could not be completed. Review the entries and try again.',
    'تعذّر إكمال العملية. راجع البيانات وأعد المحاولة.')
}
