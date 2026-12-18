import { regionalDate } from './regional'
import { formatLocale } from './transport-model'
import { GridTable } from './grid-table'
import { useEffect, useId, useRef, useState } from 'react'
import type { KeyboardEvent, ReactNode } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import type { Locale } from './transport-model'
import './record-history.css'

type Scope = {
  base: string
  kind: string
  id?: string | null
  locale: Locale
  enabled?: boolean
  timeZone?: string
}

export type RecordChange = { field: string; before: unknown; after: unknown }
type Entry = {
  id: string
  action: string
  occurredAt: string
  actorName?: string | null
  source: string
  changes: RecordChange[]
  client?: { browser?: string; platform?: string; address?: string } | null
}
type Page = { entries: Entry[]; nextCursor?: string | null }
type Translation = readonly [english: string, arabic: string, french?: string]

const labels: Record<string, Translation> = {
  code: ['Code', 'الرمز'],
  name: ['Name', 'الاسم', 'Nom'],
  nameAr: ['Arabic name', 'الاسم بالعربية'],
  concurrentUserLimit: ['Concurrent user limit', 'الحد الأقصى للمستخدمين المتزامنين', 'Limite d’utilisateurs simultanés'],
  active: ['Active', 'نشط'],
  status: ['Status', 'الحالة'],
  prefix: ['Prefix', 'البادئة'],
  nextValue: ['Next number', 'الرقم التالي'],
  padding: ['Minimum digits', 'الحد الأدنى للخانات'],
  'ai.assistant': ['Operations assistant', 'مساعد العمليات'],
  'ai.agents': ['Operations agents', 'وكلاء العمليات'],
  'documents.intake': ['Document intake', 'استقبال المستندات'],
  'transport.scheduling': ['One-click scheduling', 'الجدولة بنقرة واحدة'],
  'workspace.gridLayouts': ['Grid column customization', 'تخصيص أعمدة الجداول'],
  'workspace.gridFilters': ['Advanced grid filters', 'عوامل تصفية متقدمة للجداول'],
  'workspace.gridExcelExport': ['Grid Excel export', 'تصدير الجداول إلى Excel'],
  creditTermsDays: ['Credit terms (days)', 'شروط الائتمان (أيام)'],
  billingAddress: ['Billing address', 'عنوان الفوترة'],
  trn: ['Tax registration number', 'رقم التسجيل الضريبي'],
  phone: ['Phone', 'الهاتف'],
  email: ['Email', 'البريد الإلكتروني'],
  contact: ['Contact', 'جهة الاتصال'],
  slaNotes: ['Service level notes', 'ملاحظات مستوى الخدمة'],
  notificationPreference: ['Notification preference', 'تفضيل الإشعارات'],
  pickupLocation: ['Pickup location', 'موقع الاستلام'],
  deliveryLocation: ['Delivery location', 'موقع التسليم'],
  quantity: ['Quantity', 'الكمية'],
  weightTonnes: ['Weight (t)', 'الوزن (طن)'],
  equipment: ['Equipment', 'المعدات'],
  brandModel: ['Brand / model', 'العلامة التجارية / الطراز'],
  tyreSize: ['Tyre size', 'مقاس الإطار'],
  purchasedOn: ['Purchase date', 'تاريخ الشراء'],
  purchaseCost: ['Purchase cost', 'تكلفة الشراء'],
  supplier: ['Supplier', 'المورد'],
  reason: ['Reason', 'السبب'],
  amount: ['Amount', 'المبلغ'],
  currency: ['Currency', 'العملة'],
  priority: ['Priority', 'الأولوية'],
  validityDays: ['Validity (days)', 'مدة الصلاحية (أيام)'],
  longitude: ['Longitude', 'خط الطول'],
  latitude: ['Latitude', 'خط العرض'],
  notes: ['Notes', 'ملاحظات'],
  reference: ['Reference', 'المرجع'],
  displayName: ['Display name', 'اسم العرض'],
  username: ['Username', 'اسم المستخدم'],
  preferredLocale: ['Preferred language', 'اللغة المفضلة'],
  locale: ['Language', 'اللغة'],
  roleIds: ['Roles', 'الأدوار'],
  roles: ['Roles', 'الأدوار'],
  permissions: ['Permissions', 'الصلاحيات'],
  branchIds: ['Branch access', 'الوصول إلى الفروع'],
  branches: ['Branch access', 'الوصول إلى الفروع'],
  defaultBranchId: ['Default branch', 'الفرع الافتراضي'],
  defaultBranch: ['Default branch', 'الفرع الافتراضي'],
  passwordPolicyMode: ['Password policy', 'سياسة كلمة المرور'],
  minPasswordLength: ['Minimum password length', 'الحد الأدنى لطول كلمة المرور'],
  taxRegistration: ['Tax registration', 'التسجيل الضريبي'],
  registeredAddress: ['Seller registered address', 'العنوان المسجل للبائع', 'Adresse enregistrée du vendeur'],
  fiscalStartMonth: ['Fiscal year start', 'بداية السنة المالية'],
  leaseCostBasis: ['Lease cost basis', 'أساس تكلفة الإيجار'],
  defaultService: ['Default service', 'الخدمة الافتراضية'],
  defaultPurpose: ['Default trip purpose', 'الغرض الافتراضي للرحلة'],
  defaultOwnership: ['Default vehicle ownership', 'ملكية المركبة الافتراضية'],
  defaultDriverPay: ['Default driver pay basis', 'أساس أجر السائق الافتراضي'],
  defaultRateBasis: ['Default rate basis', 'أساس التسعير الافتراضي'],
  fuelSurcharge: ['Fuel surcharge', 'رسم الوقود الإضافي'],
  paymentTermsDays: ['Payment terms (days)', 'شروط الدفع (أيام)'],
  independentApprover: ['Independent approver', 'موافِق مستقل'],
  approvalThreshold: ['Approval threshold', 'حد الموافقة'],
  settlementCycle: ['Settlement cycle', 'دورة التسوية'],
  allocationMode: ['Allocation mode', 'طريقة التوزيع'],
  tripShare: ['Trip share (%)', 'حصة الرحلة (٪)'],
  unlinkedBasis: ['Basis for unlinked costs', 'أساس توزيع التكاليف غير المرتبطة'],
  version: ['Version', 'الإصدار'],
  effectiveOn: ['Effective date', 'تاريخ السريان'],
  changeReason: ['Change reason', 'سبب التغيير'],
  customsMode: ['Customs check', 'التحقق الجمركي'],
  customsScope: ['Customs scope', 'نطاق التحقق الجمركي'],
  weightMode: ['Weight check', 'التحقق من الوزن'],
  maxWeightTonnes: ['Maximum weight (t)', 'الوزن الأقصى (طن)'],
  weightReadingRequired: ['Weight reading required', 'قراءة الوزن مطلوبة'],
  weightException: ['Weight exception', 'استثناء الوزن'],
  reeferMode: ['Temperature check', 'التحقق من درجة الحرارة'],
  minTempC: ['Minimum temperature (°C)', 'الحد الأدنى للحرارة (°م)'],
  maxTempC: ['Maximum temperature (°C)', 'الحد الأقصى للحرارة (°م)'],
  reeferException: ['Temperature exception', 'استثناء درجة الحرارة'],
  evidenceMaxAgeMinutes: ['Evidence validity (minutes)', 'صلاحية الإثبات (دقائق)'],
  readinessMode: ['Readiness check', 'التحقق من الجاهزية'],
  minimumValidityDays: ['Minimum validity (days)', 'الحد الأدنى للصلاحية (أيام)'],
  publishedAt: ['Published at', 'تاريخ النشر'],
  routingEnabled: ['Routing enabled', 'تفعيل التوجيه'],
  geocodingEnabled: ['Geocoding enabled', 'تفعيل الترميز الجغرافي'],
  reminderDays: ['Reminder (days)', 'التذكير (أيام)'],
  attentionDays: ['Attention (days)', 'التنبيه (أيام)'],
  urgentDays: ['Urgent (days)', 'عاجل (أيام)'],
  blockExpiredDocuments: ['Block expired documents', 'منع المستندات منتهية الصلاحية'],
  blockCriticalDefects: ['Block critical defects', 'منع العيوب الحرجة'],
  requireClosureEvidence: ['Require closure evidence', 'طلب إثبات الإغلاق'],
  description: ['Description', 'الوصف'],
  timezone: ['Time zone', 'المنطقة الزمنية'],
  emirate: ['Emirate', 'الإمارة'],
  initial_branch_name: ['First branch name', 'اسم الفرع الأول', 'Nom de la première agence'],
  initial_branch_region: ['First branch region', 'منطقة الفرع الأول', 'Région de la première agence'],
  countryCode: ['Country', 'الدولة'],
  defaultLocale: ['Default language', 'اللغة الافتراضية'],
  moneyDecimals: ['Currency decimals', 'المنازل العشرية للعملة'],
  taxRate: ['Tax rate', 'معدل الضريبة'],
  taxCategoryId: ['Tax category', 'الفئة الضريبية', 'Catégorie fiscale'],
  taxCategory: ['Tax category code', 'رمز الفئة الضريبية', 'Code de la catégorie fiscale'],
  components: ['Tax components', 'المكوّنات الضريبية', 'Composantes fiscales'],
  group: ['Group', 'المجموعة'],
  minimumPasswordLength: ['Minimum password length', 'الحد الأدنى لطول كلمة المرور'],
  requireUppercase: ['Require uppercase letter', 'يتطلب حرفاً كبيراً'],
  requireLowercase: ['Require lowercase letter', 'يتطلب حرفاً صغيراً'],
  requireNumber: ['Require number', 'يتطلب رقماً'],
  requireSpecial: ['Require special character', 'يتطلب رمزاً خاصاً'],
  passwordExpiryDays: ['Password expiry (days)', 'انتهاء صلاحية كلمة المرور (أيام)'],
  maxFailedAttempts: ['Maximum failed sign-ins', 'الحد الأقصى لمحاولات الدخول الفاشلة'],
  lockoutMinutes: ['Lockout duration (minutes)', 'مدة القفل (دقائق)'],
  sessionMinutes: ['Session duration (minutes)', 'مدة الجلسة (دقائق)'],
  filename: ['File name', 'اسم الملف'],
  mediaType: ['File type', 'نوع الملف'],
  pageCount: ['Page count', 'عدد الصفحات'],
  kind: ['Type', 'النوع'],
  relatedId: ['Related record', 'السجل المرتبط'],
  resultId: ['Result record', 'سجل النتيجة'],
  resultReference: ['Result reference', 'مرجع النتيجة'],
  rejectionReason: ['Rejection reason', 'سبب الرفض'],
  sourceId: ['Source record', 'السجل المصدر'],
  requestedAt: ['Requested at', 'وقت الطلب'],
  expiresAt: ['Expires at', 'وقت الانتهاء'],
  decidedAt: ['Decided at', 'وقت القرار'],
  decisionNote: ['Decision note', 'ملاحظة القرار'],
  eventKey: ['Event key', 'رمز الحدث'],
  entityType: ['Record type', 'نوع السجل'],
  entityId: ['Record ID', 'معرّف السجل'],
  schemaVersion: ['Schema version', 'إصدار المخطط'],
  createdAt: ['Created at', 'وقت الإنشاء'],
  vehicleId: ['Vehicle', 'المركبة'],
  tyreCount: ['Number of tyres', 'عدد الإطارات'],
  tripId: ['Trip', 'الرحلة'],
  requestId: ['Request', 'الطلب'],
  orderId: ['Order', 'أمر النقل'],
  driverId: ['Driver', 'السائق'],
  incidentType: ['Incident type', 'نوع الحادث'],
  severity: ['Severity', 'الخطورة'],
  occurredAt: ['Occurred at', 'وقت الحدوث'],
  resolvedAt: ['Resolved at', 'وقت المعالجة'],
  reviewedAt: ['Reviewed at', 'وقت المراجعة'],
  category: ['Category', 'الفئة'],
  incurredOn: ['Incurred on', 'تاريخ التكبد'],
  sourceType: ['Source type', 'نوع المصدر'],
  measuredAt: ['Measured at', 'وقت القياس'],
  kilometres: ['Kilometres', 'الكيلومترات'],
  source: ['Source', 'المصدر'],
  cadence: ['Frequency', 'التكرار'],
  weekday: ['Weekday', 'يوم الأسبوع'],
  runTime: ['Run time', 'وقت التشغيل'],
  lookbackDays: ['Lookback (days)', 'مدة المراجعة (أيام)'],
  recipient: ['Recipient', 'المستلم'],
  nextRunAt: ['Next run', 'التشغيل التالي'],
  lastRunAt: ['Last run', 'آخر تشغيل'],
  scheduleId: ['Schedule', 'الجدول'],
  scheduledFor: ['Scheduled for', 'موعد التشغيل'],
  deliveryStatus: ['Delivery status', 'حالة التسليم'],
  rowCount: ['Row count', 'عدد الصفوف'],
  truncated: ['Truncated', 'تم الاقتطاع'],
  finishedAt: ['Finished at', 'وقت الانتهاء'],
  reportSource: ['Report source', 'مصدر التقرير'],
  reportColumns: ['Report columns', 'أعمدة التقرير'],
  capacityMode: ['Capacity source', 'مصدر السعة'],
  durationMinutes: ['Duration (minutes)', 'المدة (دقائق)'],
  orderCount: ['Order count', 'عدد الطلبات'],
  appliedAt: ['Applied at', 'وقت التطبيق'],
  startOn: ['Start date', 'تاريخ البداية'],
  endOn: ['End date', 'تاريخ النهاية'],
  signedAt: ['Signed at', 'وقت الاعتماد'],
  note: ['Note', 'ملاحظة'],
  FUEL: ['Fuel', 'الوقود'],
  DRIVER: ['Driver wages and allowances', 'أجور وبدلات السائق'],
  MAINTENANCE: ['Maintenance & repairs', 'الصيانة والإصلاحات'],
  PARTS: ['Spare parts', 'قطع الغيار'],
  LABOUR: ['Workshop labour', 'عمالة الورشة'],
  TYRES: ['Tyres', 'الإطارات'],
  TOLLS: ['Road tolls', 'رسوم الطرق'],
  SUBCONTRACTOR: ['Subcontractor', 'المقاول من الباطن'],
  LOADING: ['Loading', 'التحميل'],
  UNLOADING: ['Unloading', 'التفريغ'],
  INSURANCE: ['Insurance', 'التأمين'],
  LEASE_DEPRECIATION: ['Lease / depreciation', 'الإيجار / الإهلاك'],
  OWNERSHIP: ['Other ownership costs', 'تكاليف ملكية أخرى'],
  OTHER: ['Other operating costs', 'تكاليف تشغيلية أخرى'],
}

const actions: Record<string, Translation> = {
  'settings.organization_logo.uploaded': ['Organisation logo uploaded', 'تم رفع شعار المؤسسة'],
  'settings.organization_logo.replaced': ['Organisation logo replaced', 'تم استبدال شعار المؤسسة'],
  'settings.organization_logo.removed': ['Organisation logo removed', 'تمت إزالة شعار المؤسسة'],
  CREATE: ['Created', 'تم الإنشاء'],
  CREATED: ['Created', 'تم الإنشاء'],
  INSERT: ['Created', 'تم الإنشاء'],
  UPDATE: ['Updated', 'تم التحديث'],
  UPDATED: ['Updated', 'تم التحديث'],
  DELETE: ['Deleted', 'تم الحذف'],
  DELETED: ['Deleted', 'تم الحذف'],
  REMOVED: ['Removed', 'تمت الإزالة'],
  ACTIVATED: ['Activated', 'تم التنشيط'],
  DEACTIVATE: ['Deactivated', 'تم إلغاء التنشيط'],
  DEACTIVATED: ['Deactivated', 'تم إلغاء التنشيط'],
  REACTIVATED: ['Reactivated', 'تمت إعادة التنشيط'],
  APPROVE: ['Approved', 'تمت الموافقة'],
  APPROVED: ['Approved', 'تمت الموافقة'],
  DISPATCHED: ['Dispatched', 'تم الإرسال'],
  CLOSED: ['Closed', 'تم الإغلاق'],
  ISSUED: ['Issued', 'تم الإصدار'],
  SETTLED: ['Settled', 'تمت التسوية'],
  CANCELLED: ['Cancelled', 'تم الإلغاء'],
  PLANNED: ['Planned', 'تم التخطيط'],
  IN_TRANSIT: ['In transit', 'قيد النقل'],
  DELAY: ['Delay recorded', 'تم تسجيل تأخير'],
  DELIVERED: ['Delivered', 'تم التسليم'],
  POD_RECORDED: ['Proof recorded', 'تم تسجيل إثبات التسليم'],
  STOP_ARRIVED: ['Arrived at stop', 'تم الوصول إلى المحطة'],
  STOP_COMPLETED: ['Stop completed', 'اكتملت المحطة'],
  DEPARTED: ['Departed', 'تمت المغادرة'],
  PUBLISHED: ['Published', 'تم النشر'],
  REVOKED: ['Revoked', 'تم الإلغاء'],
  GRANTED: ['Granted', 'تم المنح'],
  SUSPENDED: ['Suspended', 'تم الإيقاف'],
  REJECTED: ['Rejected', 'تم الرفض'],
  REVIEW: ['Under review', 'قيد المراجعة'],
  REVIEWED: ['Reviewed', 'تمت المراجعة'],
  DRAFTED: ['Drafted', 'تم إعداد المسودة'],
  PENDING: ['Pending', 'قيد الانتظار'],
  APPLIED: ['Applied', 'تم التطبيق'],
  QUEUED: ['Queued', 'في قائمة الانتظار'],
  COMPLETE: ['Completed', 'اكتمل'],
  COMPLETED: ['Completed', 'اكتمل'],
  FAILED: ['Failed', 'فشل'],
  SIGNED: ['Signed off', 'تم الاعتماد'],
  CHANGED: ['Changed', 'تم التعديل'],
  RESOLVED: ['Resolved', 'تمت المعالجة'],
  RETURNED: ['Returned', 'تم الإرجاع'],
  VERIFIED: ['Verified', 'تم التحقق'],
  ASSIGNED: ['Assigned', 'تم التعيين'],
  BOOKED: ['Booked', 'تم الحجز'],
  REOPENED: ['Reopened', 'تمت إعادة الفتح'],
  GENERATED: ['Generated', 'تم الإنشاء'],
  DOWNLOADED: ['Downloaded', 'تم التنزيل'],
  RECEIVED: ['Received', 'تم الاستلام'],
  SUBMITTED: ['Submitted', 'تم التقديم'],
  RECORDED: ['Recorded', 'تم التسجيل'],
  POSTED: ['Posted', 'تم الترحيل'],
  IMPORTED: ['Imported', 'تم الاستيراد'],
  EXPORTED: ['Exported', 'تم التصدير'],
  ENABLED: ['Enabled', 'تم التفعيل'],
  DISABLED: ['Disabled', 'تم التعطيل'],
  AWARDED: ['Awarded', 'تمت الترسية'],
  RELEASED: ['Released', 'تم الإفراج'],
  REVERSED: ['Reversed', 'تم العكس'],
  ACCEPTED: ['Accepted', 'تم القبول'],
  STARTED: ['Started', 'بدأ التنفيذ'],
  FINISHED: ['Finished', 'انتهى التنفيذ'],
  LOCKED: ['Locked', 'تم القفل'],
  UNLOCKED: ['Unlocked', 'تم إلغاء القفل'],
  SIGNED_IN: ['Signed in', 'تم تسجيل الدخول'],
  SIGNED_OUT: ['Signed out', 'تم تسجيل الخروج'],
  SELECTED: ['Selected', 'تم الاختيار'],
  CONFIRMED: ['Confirmed', 'تم التأكيد'],
  AVAILABLE: ['Available', 'متاح'],
  ARRIVED: ['Arrived', 'تم الوصول'],
  ROUTE_SELECTED: ['Route selected', 'تم اختيار المسار'],
  DRIVER_CHECK_IN: ['Driver checked in', 'سجّل السائق بدء الرحلة'],
  DRIVER_CHECK_OUT: ['Driver checked out', 'سجّل السائق انتهاء الرحلة'],
  'digital.customer.conversation.message_recorded': ['Message recorded', 'تم تسجيل الرسالة'],
  'settings.tenant_profile.updated': ['Organization settings updated', 'تم تحديث إعدادات المؤسسة'],
  'settings.tenant_details.updated': ['Organization details updated', 'تم تحديث بيانات المؤسسة'],
  'commercial.allocation.changed': ['Allocation rule changed', 'تم تعديل قاعدة التوزيع'],
  'iam.member.created': ['User added', 'تمت إضافة المستخدم'],
  'iam.member.updated': ['User updated', 'تم تحديث المستخدم'],
  'iam.member.email_updated': ['User email updated', 'تم تحديث بريد المستخدم الإلكتروني'],
  'iam.branch_assignment.updated': ['Branch access updated', 'تم تحديث صلاحيات الوصول إلى الفروع'],
  'iam.role.created': ['Role created', 'تم إنشاء الدور'],
  'iam.role.updated': ['Role updated', 'تم تحديث الدور'],
  'iam.branch.created': ['Branch created', 'تم إنشاء الفرع'],
  'iam.branch.updated': ['Branch updated', 'تم تحديث الفرع', 'Agence modifiée'],
  'iam.authentication_policy.created': ['Authentication policy created', 'تم إنشاء سياسة المصادقة'],
  'iam.authentication_policy.updated': ['Authentication policy updated', 'تم تحديث سياسة المصادقة'],
  'iam.password_recovery.issued': ['Password recovery issued', 'تم إصدار طلب استعادة كلمة المرور'],
  'iam.password_recovery.completed': ['Password recovery completed', 'اكتملت استعادة كلمة المرور'],
  'iam.password.changed': ['Password changed', 'تم تغيير كلمة المرور', 'Mot de passe modifié'],
  'tenant.created': ['Tenant created', 'تم إنشاء المستأجر'],
  'tenant.updated': ['Tenant updated', 'تم تحديث المؤسسة', 'Organisation modifiée'],
}

const sections: Record<string, readonly [string, string]> = {
  PHOTO: ['Vehicle photo', 'صورة المركبة'],
  ROUTE: ['Route', 'المسار'], STOP: ['Stop', 'المحطة'], EXECUTION: ['Execution', 'التنفيذ'],
  ACCESSORIAL: ['Additional charge', 'رسوم إضافية'], LINE: ['Line item', 'البند'],
  CAPACITY: ['Capacity', 'الطاقة الاستيعابية'], RESPONSE: ['Response', 'الرد'],
  REVISION: ['Revision', 'المراجعة'], MAPS: ['Maps', 'الخرائط'], COMPLIANCE: ['Compliance', 'الامتثال'],
  SIGNOFF: ['Period sign-off', 'اعتماد الفترة'],
}

const statusLabels: Record<string, readonly [string, string]> = {
  ACTIVE: ['Active', 'نشط'], INACTIVE: ['Inactive', 'غير نشط'], SUSPENDED: ['Suspended', 'موقوف'],
  LOCKED: ['Locked', 'مقفل'], DRAFT: ['Draft', 'مسودة'], PUBLISHED: ['Published', 'منشور'],
  APPROVED: ['Approved', 'معتمد'], REJECTED: ['Rejected', 'مرفوض'],
  TRIP_ONLY: ['Trip only', 'الرحلة فقط'], TRUCK_ONLY: ['Truck only', 'الشاحنة فقط'], SPLIT: ['Split', 'توزيع مشترك'],
  REVIEW: ['Under review', 'قيد المراجعة'], QUEUED: ['Queued', 'في قائمة الانتظار'], FAILED: ['Failed', 'فشل'],
  PENDING: ['Pending', 'قيد الانتظار'], COMPLETE: ['Completed', 'مكتمل'], APPLIED: ['Applied', 'مطبّق'],
  OWN_FLEET: ['Own fleet', 'الأسطول الداخلي'], SUBHIRE: ['Subhire', 'ناقل متعاقد'], MIXED: ['Mixed', 'مختلط'],
  en: ['English', 'الإنجليزية'], ar: ['Arabic', 'العربية'],
}
const enumFields = new Set(['status', 'deliveryStatus', 'allocationMode', 'capacityMode', 'locale', 'defaultLocale'])

const t = (locale: Locale, en: string, ar: string) => locale === 'ar' ? ar : en
const localized = (locale: Locale, pair: Translation) => locale === 'ar' ? pair[1] : locale === 'fr' ? pair[2] ?? pair[0] : pair[0]
const words = (value: string) => value.replace(/([a-z0-9])([A-Z])/g, '$1 $2').replace(/[_.-]+/g, ' ')
  .toLowerCase().replace(/^./, first => first.toUpperCase())
const fieldKey = (field: string) => {
  const segment = field.split('.').at(-1) ?? field
  return segment.replace(/_([a-z])/g, (_, letter: string) => letter.toUpperCase())
}
const labelOf = (field: string, locale: Locale) => {
  const pair = (Object.hasOwn(labels, field) ? labels[field] : undefined) ?? labels[fieldKey(field)]
  return pair ? localized(locale, pair) : words(field.split('.').at(-1) ?? field)
}
export const historyActionLabel = (action: string, locale: Locale) => {
  if (Object.hasOwn(actions, action)) return localized(locale, actions[action])
  const [prefix] = action.split('.')
  const key = action.split('.').at(-1)?.toUpperCase() ?? ''
  const section = sections[prefix]
  const actionLabel = actions[key] ? localized(locale, actions[key]) : words(section ? key : action)
  return section ? localized(locale, section) + ' · ' + actionLabel : actionLabel
}

const valueLabel = (value: unknown, locale: Locale, field: string): string => {
  if (value === null && fieldKey(field) === 'concurrentUserLimit') return localized(locale, ['Unlimited', 'غير محدود', 'Illimitée'])
  if (value === null || value === undefined || value === '') return '—'
  if (typeof value === 'boolean') return value ? t(locale, 'Yes', 'نعم') : t(locale, 'No', 'لا')
  if (typeof value === 'number') return new Intl.NumberFormat(formatLocale(locale), { maximumFractionDigits: 12 }).format(value)
  if (Array.isArray(value)) return value.map(item => valueLabel(item, locale, field)).join(' · ') || '—'
  if (typeof value === 'object') return Object.entries(value).map(([key, data]) => labelOf(key, locale) + ' › ' + valueLabel(data, locale, key)).join('\n') || '—'
  if (typeof value === 'string' && enumFields.has(fieldKey(field)) && Object.hasOwn(statusLabels, value)) return localized(locale, statusLabels[value])
  return String(value)
}

export function RecordChangeTable({ changes, locale }: { changes: RecordChange[]; locale: Locale }) {
  return <GridTable gridId="record-history-changes" className="record-history__changes">
    <thead><tr>
      <th scope="col">{localized(locale, ['Field', 'الحقل', 'Champ'])}</th>
      <th scope="col">{localized(locale, ['Previous value', 'القيمة السابقة', 'Valeur précédente'])}</th>
      <th scope="col">{localized(locale, ['New value', 'القيمة الجديدة', 'Nouvelle valeur'])}</th>
    </tr></thead>
    <tbody>{changes.map(change => <tr key={change.field}>
      <th scope="row">{labelOf(change.field, locale)}</th>
      <td><bdi>{valueLabel(change.before, locale, change.field)}</bdi></td>
      <td><bdi>{valueLabel(change.after, locale, change.field)}</bdi></td>
    </tr>)}</tbody>
  </GridTable>
}

const tenantRecordKinds = new Set(['USER', 'ROLE', 'BRANCH', 'TENANT', 'AUTH_POLICY'])

function requestPath({ base, kind, id }: Scope) {
  const scope = (tenantRecordKinds.has(kind)
    ? base.match(/^\/api\/v1\/tenants\/[0-9a-f-]+(?=\/|$)/i)
    : base.match(/^\/api\/v1\/tenants\/[0-9a-f-]+\/branches\/[0-9a-f-]+(?=\/|$)/i))?.[0]
  return scope && id ? scope + '/history/' + encodeURIComponent(kind) + '/' + encodeURIComponent(id) : undefined
}

export function RecordHistory(props: Scope) {
  const path = requestPath(props)
  if (!path || props.enabled === false) return null
  return <HistoryTimeline key={path} path={path} locale={props.locale} timeZone={props.timeZone} />
}

function HistoryTimeline({ path, locale, timeZone }: { path: string; locale: Locale; timeZone?: string }) {
  const [entries, setEntries] = useState<Entry[]>([])
  const [next, setNext] = useState<string | null>()
  const [requested, setRequested] = useState<string | null>(null)
  const [revision, retry] = useState(0)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<number | null>(null)
  const l = (en: string, ar: string) => t(locale, en, ar)

  useEffect(() => {
    const controller = new AbortController()
    setLoading(true)
    setError(null)
    api<Page>(path + (requested ? '?before=' + encodeURIComponent(requested) : ''), { signal: controller.signal })
      .then(result => {
        if (controller.signal.aborted) return
        setEntries(previous => {
          if (!requested) return result.entries
          const known = new Set(previous.map(entry => entry.id))
          return [...previous, ...result.entries.filter(entry => !known.has(entry.id))]
        })
        setNext(result.nextCursor ?? null)
      })
      .catch(error => {
        if (!controller.signal.aborted) setError(error instanceof ApiError ? error.status : 500)
      })
      .finally(() => { if (!controller.signal.aborted) setLoading(false) })
    return () => controller.abort()
  }, [path, requested, revision])

  function displayTime(when: string) {
    const date = new Date(when)
    if (Number.isNaN(date.valueOf())) return when
    return regionalDate(formatLocale(locale), {
      dateStyle: 'medium', timeStyle: 'short', timeZone,
    }).format(date)
  }

  return <section className="record-history" aria-label={l('Record history', 'سجل التغييرات')} aria-busy={loading}>
    {!entries.length && !loading && !error && <p className="record-history__empty">{l('No recorded changes yet.', 'لا توجد تغييرات مسجلة حتى الآن.')}</p>}
    {entries.length > 0 && <ol className="record-history__timeline">
      {entries.map(entry => <li className="record-history__event" key={entry.id} data-source={entry.source}>
        <header className="record-history__event-head">
          <div>
            <h3 title={entry.action}><bdi>{historyActionLabel(entry.action, locale)}</bdi></h3>
            <span className="record-history__actor"><bdi>{entry.actorName || l('System or unknown user', 'النظام أو مستخدم غير معروف')}</bdi></span>
          </div>
          <time dateTime={entry.occurredAt}><bdi>{displayTime(entry.occurredAt)}</bdi></time>
        </header>
        {entry.changes?.length > 0 ? <RecordChangeTable changes={entry.changes} locale={locale} />
          : <p className="record-history__summary">{l('Activity recorded. Field changes are unavailable for this entry.', 'تم تسجيل النشاط. تفاصيل تغييرات الحقول غير متاحة لهذا الإدخال.')}</p>}
        {(entry.client?.browser || entry.client?.platform || entry.client?.address) && <dl className="record-history__client">
          {entry.client.browser && <div><dt>{l('Browser', 'المتصفح')}</dt><dd><bdi>{entry.client.browser}</bdi></dd></div>}
          {entry.client.platform && <div><dt>{l('Platform', 'النظام الأساسي')}</dt><dd><bdi>{entry.client.platform}</bdi></dd></div>}
          {entry.client.address && <div><dt>{l('Network address', 'عنوان الشبكة')}</dt><dd><bdi>{entry.client.address}</bdi></dd></div>}
        </dl>}
      </li>)}
    </ol>}
    {loading && <p className="record-history__summary" role="status">{l('Loading history…', 'جارٍ تحميل السجل…')}</p>}
    {error && <div className="record-history__feedback" role="alert">
      <p>{error === 403 ? l('Your role cannot view this record’s history.', 'صلاحيات دورك لا تسمح بعرض سجل هذا السجل.')
        : error === 404 ? l('This record’s history is unavailable.', 'سجل هذا السجل غير متاح.')
          : l('History could not be loaded.', 'تعذر تحميل السجل.')}</p>
      {error !== 403 && error !== 404 && <button type="button" className="small-button" onClick={() => retry(value => value + 1)}>{l('Try again', 'أعد المحاولة')}</button>}
    </div>}
    {next && !error && <button type="button" className="secondary record-history__older" disabled={loading}
      onClick={() => { setLoading(true); setRequested(next) }}>{l('Load older activity', 'تحميل الأنشطة السابقة')}</button>}
  </section>
}

export function RecordDrawerHistory({ children, busy, ...props }: Scope & { children: ReactNode; busy?: boolean }) {
  const path = requestPath(props)
  if (!path || props.enabled === false) return <>{children}</>
  return <HistoryTabs key={path} {...props} busy={busy}>{children}</HistoryTabs>
}

function HistoryTabs({ children, busy, ...props }: Scope & { children: ReactNode; busy?: boolean }) {
  const [selected, setSelected] = useState(0)
  const id = useId()
  const tabs = useRef<Array<HTMLButtonElement | null>>([])
  const { locale } = props
  function move(event: KeyboardEvent<HTMLButtonElement>) {
    if (busy) return
    if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
    event.preventDefault()
    const next = event.key === 'Home' ? 0 : event.key === 'End' ? 1 : 1 - selected
    setSelected(next)
    tabs.current[next]?.focus()
  }

  return <>
    <div className="record-history__tabs" role="tablist" aria-label={t(locale, 'Record views', 'طرق عرض السجل')}>
      {[t(locale, 'Details', 'التفاصيل'), t(locale, 'History', 'السجل')].map((label, index) =>
        <button type="button" role="tab" id={id + '-tab-' + index} key={index} aria-selected={selected === index}
          aria-controls={id + '-panel-' + index} tabIndex={selected === index ? 0 : -1}
          disabled={index === 1 && busy} onClick={() => setSelected(index)} onKeyDown={move}
          ref={element => { tabs.current[index] = element }}>{label}</button>)}
    </div>
    <div className="record-history__details" id={id + '-panel-0'} role="tabpanel" aria-labelledby={id + '-tab-0'} hidden={selected !== 0}>
      {children}
    </div>
    <div id={id + '-panel-1'} role="tabpanel" aria-labelledby={id + '-tab-1'} tabIndex={0} hidden={selected !== 1}>
      {selected === 1 && <RecordHistory {...props} />}
    </div>
  </>
}

export function RecordHistoryButton({ title, label, className = 'secondary', ...props }: Scope & { title?: string; label?: string; className?: string }) {
  const [open, setOpen] = useState(false)
  const path = requestPath(props)
  if (!path || props.enabled === false) return null
  const caption = label ?? t(props.locale, 'History', 'السجل')
  return <>
    <button type="button" className={className} onClick={() => setOpen(true)}>{caption}</button>
    {open && <EntryDrawer title={caption} description={title} onClose={() => setOpen(false)}>
      <RecordHistory {...props} />
    </EntryDrawer>}
  </>
}
