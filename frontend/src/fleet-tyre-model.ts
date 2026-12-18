import { regionalDate } from './regional'
import { choiceLabel, formatLocale, label } from './transport-model'
import type { Choice, Locale } from './transport-model'

const choice = (value: string, en: string, ar: string): Choice => ({ value, en, ar })

export const tyrePositions = [
  choice('FRONT_LH', 'Front left', 'أمامي أيسر'), choice('FRONT_RH', 'Front right', 'أمامي أيمن'),
  choice('FRONT_LH_INNER', 'Front left inner', 'أمامي أيسر داخلي'), choice('FRONT_RH_INNER', 'Front right inner', 'أمامي أيمن داخلي'),
  choice('REAR_LH_OUTER', 'Rear left outer', 'خلفي أيسر خارجي'), choice('REAR_LH_INNER', 'Rear left inner', 'خلفي أيسر داخلي'),
  choice('REAR_RH_OUTER', 'Rear right outer', 'خلفي أيمن خارجي'), choice('REAR_RH_INNER', 'Rear right inner', 'خلفي أيمن داخلي'),
  choice('AXLE_2_LH', 'Axle 2 left', 'المحور ٢ أيسر'), choice('AXLE_2_RH', 'Axle 2 right', 'المحور ٢ أيمن'),
  choice('AXLE_3_LH', 'Axle 3 left', 'المحور ٣ أيسر'), choice('AXLE_3_RH', 'Axle 3 right', 'المحور ٣ أيمن'),
  choice('SPARE', 'Spare', 'احتياطي'),
]

export const tyreStatuses = [
  choice('IN_STOCK', 'In stock', 'في المخزون'), choice('FITTED', 'Fitted', 'مركب'),
  choice('RETREAD', 'At retreader', 'قيد التجديد'), choice('DISPOSED', 'Disposed', 'تم التخلص منه'),
]

export const tyreConditions = [
  choice('GOOD', 'Good', 'جيد'), choice('MONITOR', 'Monitor', 'مراقبة'), choice('REPAIR', 'Repair', 'إصلاح'),
  choice('REMOVE_FROM_SERVICE', 'Remove from service', 'إيقاف الاستخدام'),
]

export const movementReasons = [
  choice('INITIAL_FIT', 'Initial fit', 'التركيب الأول'), choice('ROTATION', 'Rotation', 'تدوير'),
  choice('REPLACEMENT', 'Replacement', 'استبدال'), choice('RETREAD_RETURN', 'Retread return', 'العودة من التجديد'),
  choice('VEHICLE_TRANSFER', 'Vehicle transfer', 'نقل إلى مركبة أخرى'),
]

export const removalReasons = [
  ...movementReasons.filter(item => item.value === 'REPLACEMENT' || item.value === 'ROTATION'),
  choice('INSPECTION', 'Inspection', 'فحص'), choice('REPAIR', 'Repair', 'إصلاح'),
  choice('SEASONAL_STORAGE', 'Seasonal storage', 'تخزين موسمي'), choice('END_OF_LIFE', 'End of life', 'انتهاء العمر التشغيلي'),
  choice('OTHER', 'Other', 'أخرى'),
]

export const disposalReasons = [
  choice('END_OF_LIFE', 'End of life', 'انتهاء العمر التشغيلي'), choice('DAMAGE', 'Damage', 'تلف'),
  choice('WARRANTY_RETURN', 'Warranty return', 'إرجاع ضمن الضمان'), choice('RECYCLING', 'Recycling', 'إعادة التدوير'),
  choice('OTHER', 'Other', 'أخرى'),
]

export const tyreActions = [
  choice('REGISTERED', 'Registered', 'تم التسجيل'), choice('FITTED', 'Fitted', 'تم التركيب'),
  choice('INSPECTED', 'Inspected', 'تم الفحص'), choice('ROTATED', 'Rotated', 'تم التدوير'), choice('SWAPPED', 'Swapped', 'تم التبديل'),
  choice('TRANSFERRED', 'Transferred', 'تم النقل'), choice('REMOVED', 'Removed', 'تمت الإزالة'),
  choice('RETREAD_SENT', 'Sent for retread', 'أرسل للتجديد'), choice('RETREAD_RECEIVED', 'Received from retread', 'عائد من التجديد'),
  choice('DISPOSED', 'Disposed', 'تم التخلص منه'),
]

export type Tyre = {
  id: string; serial: string; brandModel: string; tyreSize: string; purchasedOn: string; purchaseCost: number | null
  initialTreadMm: number; treadMm: number; supplier: string | null; storeLocation: string | null; status: string
  condition: string | null; currentFitmentId: string | null; vehicleId: string | null; vehicleCode: string | null
  vehicleName: string | null; position: string | null; mountedOn: string | null; mountedOdometerKm: number | null
  observedOdometerKm: number | null; nextInspectionOn: string | null; inspectionDue: boolean; pendingRetreadId: string | null
  mileageKm: number; retreadCount: number; retreadActualCost: number; totalCost: number | null; costPerKm: number | null
}

export type Vehicle = {
  id: string; code: string; name: string; kind: string; odometerKm: number; onTrip: boolean
  tyreCount?: number | null; positions?: string[]
}
export type TyreInventory = {
  currency: string; asOf: string; tyres: Tyre[]; vehicles: Vehicle[]; storeLocations: string[]; positions: string[]
  metrics: { fitted: number; inspectionDue: number; retreadsInService: number; costPerKm: number | null }
}

export type TyreFitment = {
  id: string; vehicleCode: string; vehicleName: string; position: string; mountedOn: string; mountedOdometerKm: number
  observedOdometerKm: number; removedOn: string | null; removedOdometerKm: number | null; mileageKm: number
}

export type TyreInspection = {
  id: string; inspectedOn: string; vehicleCode: string | null; position: string | null; treadMm: number; pressurePsi: number
  condition: string; inspector: string; observedOdometerKm: number | null; nextInspectionOn: string; notes: string | null
}

export type TyreRetread = {
  id: string; sentOn: string; expectedOn: string; supplier: string; pattern: string; vehicleCode: string | null
  removedPosition: string | null; removedOdometerKm: number | null; treadMm: number; quotedCost: number
  returnedOn: string | null; returnedTreadMm: number | null; actualCost: number | null; receiptReference: string | null; notes: string | null
}

export type TyreEvent = {
  id: string; action: string; eventOn: string; vehicleCode: string | null; position: string | null
  reason: string | null; notes: string | null; actor: string; createdAt: string
}

export type TyreDetail = {
  tyre: Tyre; fitments: TyreFitment[]; inspections: TyreInspection[]; retreads: TyreRetread[]; events: TyreEvent[]
}

export type TyreMode = 'register' | 'inspect' | 'move' | 'remove' | 'send' | 'receive' | 'dispose'
export type WheelSelection = {
  action: 'fit' | 'move' | 'swap' | 'remove'
  vehicleId: string
  position: string
  swapWithFitmentId?: string
}

export function tyreModeTitle(mode: TyreMode, locale: Locale): string {
  const [en, ar] = {
    register: ['Register tyre', 'تسجيل إطار'], inspect: ['Record inspection', 'تسجيل فحص'], move: ['Fit / rotate / move tyre', 'تركيب أو تدوير أو نقل إطار'],
    remove: ['Remove to store', 'إزالة إلى المخزن'], send: ['Send for retread', 'إرسال للتجديد'], receive: ['Receive from retread', 'استلام من التجديد'],
    dispose: ['Dispose tyre', 'التخلص من الإطار'],
  }[mode]
  return label(locale, en, ar)
}

export function mayHandleTyre(mode: TyreMode, tyre: Tyre): boolean {
  switch (mode) {
    case 'move': return ['IN_STOCK', 'FITTED'].includes(tyre.status) && !['REPAIR', 'REMOVE_FROM_SERVICE'].includes(tyre.condition ?? '')
    case 'inspect': case 'send': return ['IN_STOCK', 'FITTED'].includes(tyre.status)
    case 'remove': return tyre.status === 'FITTED'
    case 'receive': return tyre.status === 'RETREAD'
    case 'dispose': return ['IN_STOCK', 'FITTED'].includes(tyre.status)
    case 'register': return false
  }
}

export function positionText(value: string | null | undefined, locale: Locale) {
  const axle = value?.match(/^AXLE_(\d+)_(LH|RH)(?:_(INNER))?$/)
  if (axle) {
    const number = new Intl.NumberFormat(locale).format(Number(axle[1]))
    const left = axle[2] === 'LH'
    if (locale === 'ar') return `المحور ${number} ${left ? 'أيسر' : 'أيمن'}${axle[3] ? ' داخلي' : ''}`
    return `Axle ${number} ${left ? 'left' : 'right'}${axle[3] ? ' inner' : ''}`
  }
  return choiceLabel(tyrePositions, value, locale)
}

export function wheelFitments(tyres: Tyre[], vehicleId: string) {
  return new Map(tyres.filter(tyre => tyre.vehicleId === vehicleId && tyre.position).map(tyre => [tyre.position!, tyre]))
}

export function tyreDate(value: string | null | undefined, locale: Locale): string {
  if (!value) return '—'
  const date = new Date(`${value.slice(0, 10)}T00:00:00Z`)
  return Number.isNaN(date.valueOf()) ? value : regionalDate(formatLocale(locale), {
    timeZone: 'UTC', dateStyle: 'medium',
  }).format(date)
}

export function tyreCostPerKm(value: number | null | undefined, locale: Locale, currency: string) {
  return value == null ? '—' : `${currency} ${new Intl.NumberFormat(locale, { maximumFractionDigits: 4 }).format(value)}`
}

export function plusDays(date: string, days: number) {
  if (!date) return ''
  const value = new Date(`${date}T00:00:00Z`)
  value.setUTCDate(value.getUTCDate() + days)
  return Number.isNaN(value.valueOf()) ? '' : value.toISOString().slice(0, 10)
}
