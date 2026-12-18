import { displayTime, label } from './transport-model'
import type { Locale } from './transport-model'

export type IntegrationProps = { tenantId: string; branchId: string; locale: Locale; permissions: string[] }
export type Mapping = { source: string; target: string }
export type Connector = {
  id: string; key: string; name: string; provider: string; status: string; direction: string; domains: string[];
  endpoint: string | null; adapterVersion: string; mappings: Mapping[]; hasSecretReference: boolean; updatedAt: string
}
export type QueueEvent = {
  id: string; eventKey: string; entityType: string; entityId: string; schemaVersion: number; status: string;
  createdAt: string; publishedAt: string | null
}
export type Delivery = {
  id: string; connectorId: string; connectorName: string; direction: string; messageType: string; executionMode: string;
  status: string; attempts: number; sourceEventId: string | null; createdAt: string; completedAt: string | null;
  invoiceReference?: string | null
}
export type Attempt = { attemptNo: number; outcome: string; summary: string; actor: string; startedAt: string; completedAt: string }
export type ErpDraftInvoice = { id: string; reference: string }
export type Receipt = { delivery: Delivery; attempts: Attempt[]; erpAcknowledgement?: {
  invoiceReference: string; acknowledgementId: string; status: string; acknowledgedAt: string
} | null; automaticRetry?: { used: number; limit: number; nextAttemptAt: string | null } | null }
export type Registry = { counts: { connectors: number; pendingEvents: number; failedEvents: number; localPreviews: number; failedPreviews: number };
  connectors: Connector[]; events: QueueEvent[]; deliveries: Delivery[]; erpSimulatorEnabled?: boolean }

export type Health = {
  status: string; checkedAt: string; checks: { key: string; status: string; durationMs: number | null; detail: string }[];
  jvm: { heapUsedBytes: number; heapMaxBytes: number; processors: number; uptimeMs: number };
  queue: { scope: string; outbox: { pending: number; published: number; failed: number };
    deliveries: { pending: number; failed: number; succeeded: number; localSucceeded: number; localFailed: number; lastLocalPreviewAt: string | null } } | null;
  workers: { key: string; status: string }[]
}

const words: Record<string,[string,string,string?]> = {
  ERP: ['ERP / accounting','تخطيط الموارد والمحاسبة'], GPS_TELEMATICS: ['GPS / telematics','التتبع والمعلوماتية عن بعد','GPS / télématique'],
  FUEL_CARD: ['Fuel card','بطاقة الوقود'], EDI: ['EDI','التبادل الإلكتروني للبيانات'], CUSTOMER_API: ['Customer API','واجهة برمجة العميل'],
  IOT: ['IoT / sensors','إنترنت الأشياء وأجهزة الاستشعار'], MOBILE: ['Mobile app','تطبيق الهاتف'],
  MAIL: ['Mail','البريد الإلكتروني'], MAPS: ['Maps / routing','الخرائط والمسارات','Cartographie / itinéraires'], GENERIC_API: ['Generic API','واجهة برمجة عامة'],
  INBOUND: ['Inbound','وارد','Entrant'], OUTBOUND: ['Outbound','صادر'], BIDIRECTIONAL: ['Bidirectional','ثنائي الاتجاه'],
  MASTER_DATA: ['Master data','البيانات الأساسية'], ORDERS: ['Orders','الطلبات'], TRIP_STATUS: ['Trip updates','تحديثات الرحلات'],
  PROOF_OF_DELIVERY: ['Proof of delivery','إثبات التسليم'], INVOICES: ['Invoices','الفواتير'], SETTLEMENTS: ['Settlements','التسويات'],
  PAYMENTS: ['Payments','المدفوعات'], POSITION: ['Location','الموقع','Position'], ODOMETER: ['Odometer','عداد المسافة','Compteur kilométrique'],
  SENSOR_DATA: ['Sensor data','بيانات الاستشعار'], FUEL_TRANSACTIONS: ['Fuel transactions','معاملات الوقود'],
  DRIVER_EXPENSES: ['Driver expenses','مصروفات السائق'], NOTIFICATIONS: ['Notifications','الإشعارات'],
  DISTANCE_AND_TRAFFIC: ['Distance and traffic','المسافة والازدحام'],
  DRAFT: ['Draft','مسودة','Brouillon'], ACTIVE: ['Local preview enabled','المعاينة المحلية مفعّلة'], PAUSED: ['Paused','متوقف مؤقتًا'],
  ERROR: ['Error','خطأ'], PENDING: ['Pending','قيد الانتظار'], PUBLISHED: ['Published','منشور'], FAILED: ['Failed','فشل','Échec'],
  PROCESSING: ['Processing','قيد المعالجة'], RETRY: ['Awaiting retry','بانتظار إعادة المحاولة','Nouvelle tentative prévue'],
  SUCCEEDED: ['Succeeded','نجح','Réussi'], DEAD_LETTER: ['Dead letter','رسالة متوقفة'],
  LOCAL_PREVIEW: ['Local preview','معاينة محلية'], PROVIDER: ['Provider delivery','إرسال إلى المزود'],
  LOCAL_ERP_SIMULATOR: ['Local ERP simulator','محاكي ERP المحلي','Simulateur ERP local'],
  'TMSONE.ERP.CUSTOMER_INVOICE_DRAFT': ['Customer invoice draft','مسودة فاتورة العميل','Facture client brouillon'],
  DRAFT_ACCEPTED: ['Draft accepted','تم قبول المسودة','Brouillon accepté'],
  ERP_DRAFT_ACCEPTED: ['Draft accepted by the simulator.','قبل المحاكي المسودة.','Brouillon accepté par le simulateur.'],
  ERP_DRAFT_REPLAYED: ['Retry confirmed the original acknowledgement.','أكدت إعادة المحاولة إقرار الاستلام الأصلي.'],
  ERP_DRAFT_CONFLICT: ['The draft changed. The simulator kept the original acknowledgement.','تغيّرت المسودة. احتفظ المحاكي بإقرار الاستلام الأصلي.'],
  ERP_TEMPORARY_TIMEOUT: ['The simulator timed out. An automatic retry is scheduled.','انتهت مهلة المحاكي. تمت جدولة إعادة محاولة تلقائية.',
    'Le simulateur a dépassé le délai. Une nouvelle tentative automatique est programmée.'],
  ERP_AUTO_RETRY_REPLAYED: ['Automatic retry confirmed the original acknowledgement.','أكدت إعادة المحاولة التلقائية إقرار الاستلام الأصلي.',
    'La nouvelle tentative automatique a confirmé l’accusé de réception initial.'],
  ERP_AUTO_RETRY_EXHAUSTED: ['The simulator timed out and the automatic retry limit was reached.','انتهت مهلة المحاكي وبلغت المحاولات التلقائية حدّها الأقصى.',
    'Le simulateur a dépassé le délai et la limite de tentatives automatiques a été atteinte.'],
  CONNECTOR_PAUSED: ['The connector is paused. Enable local previews, then retry.','الموصل متوقف. فعّل المعاينة المحلية ثم أعد المحاولة.'],
  CONNECTOR_NOT_ENABLED: ['Enable local previews for this connector, then retry.','فعّل المعاينة المحلية لهذا الموصل ثم أعد المحاولة.'],
  OUTBOUND_DISABLED: ['This connector is inbound only. Enable outbound direction before retrying.','الموصل للاستقبال فقط. فعّل الإرسال قبل إعادة المحاولة.'],
  UNSUPPORTED_ENVELOPE_VERSION: ['The local runner does not support this envelope version.','إصدار الرسالة غير مدعوم في أداة المعاينة المحلية.'],
  CONFIGURATION_VALIDATED_LOCALLY: ['Configuration validated locally.','تم التحقق من الإعداد محليًا.'],
  EVENT_ENVELOPE_VALIDATED_LOCALLY: ['Event envelope validated locally.','تم التحقق من بنية الحدث محليًا.'],
  DATABASE: ['PostgreSQL','PostgreSQL'], FLYWAY: ['Flyway migrations','ترحيلات Flyway'], REDIS: ['Redis','Redis'], RABBITMQ: ['RabbitMQ','RabbitMQ'],
  UP: ['Up','يعمل'], DOWN: ['Down','متوقف'], DEGRADED: ['Degraded','أداء متدهور'], UNKNOWN: ['Unknown','غير معروف'],
  NOT_CONFIGURED: ['Not configured','غير مهيأ'], NO_PROVIDER_DELIVERY: ['Provider delivery is not configured.','الإرسال إلى المزود غير مهيأ.'],
  BROKER_HANDSHAKE_OK: ['AMQP connection verified','تم التحقق من اتصال AMQP'], PROBE_TIMEOUT: ['Health check timed out','انتهت مهلة فحص الحالة'],
  PROBE_FAILED: ['Health check failed','فشل فحص الحالة'], PROBE_INTERRUPTED: ['Health check interrupted','تم إيقاف فحص الحالة'],
  QUEUE_DATABASE: ['Integration queue storage','تخزين قائمة التكامل'], QUEUE_UNAVAILABLE: ['Queue totals unavailable','إجماليات قائمة الانتظار غير متاحة'],
  OUTBOX_DISPATCH: ['Outbox delivery worker','عامل إرسال صندوق الصادر'], PROVIDER_RETRY: ['Provider retry worker','عامل إعادة محاولة المزود'],
  ON_DEMAND: ['On demand','عند الطلب'],
}
export const providers = ['ERP','GPS_TELEMATICS','FUEL_CARD','EDI','CUSTOMER_API','IOT','MOBILE','MAIL','MAPS','GENERIC_API']
export const directions = ['INBOUND','OUTBOUND','BIDIRECTIONAL']
export const domains = ['MASTER_DATA','ORDERS','TRIP_STATUS','PROOF_OF_DELIVERY','INVOICES','SETTLEMENTS','PAYMENTS',
  'POSITION','ODOMETER','SENSOR_DATA','FUEL_TRANSACTIONS','DRIVER_EXPENSES','NOTIFICATIONS','DISTANCE_AND_TRAFFIC']
export const statuses = ['PENDING','PUBLISHED','FAILED']
export const deliveryStates = ['PENDING','PROCESSING','RETRY','SUCCEEDED','FAILED','DEAD_LETTER']
export const erpSimulatorConnectorKey = 'local-erp-simulator'
export const erpSimulatorMode = 'LOCAL_ERP_SIMULATOR'
export const integrationWord = (value:string,locale:Locale) =>
  words[value]?.[locale === 'ar' ? 1 : locale === 'fr' ? 2 : 0] ?? words[value]?.[0] ?? value
export const formatTime = (value:string | null | undefined,locale:Locale) => displayTime(value,locale)
export const scopeLabel = (scope:string,locale:Locale) => scope === 'BRANCH' ? label(locale,'Selected branch','الفرع المحدد') : label(locale,'Platform-wide','كامل المنصة')
export const text = (form:FormData,key:string) => String(form.get(key) ?? '').trim()
export const queryMatches = (query:string,...values:(string|null|undefined)[]) =>
  values.some(value=>value?.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()))
