import { regionalDate } from './regional'
import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { api, ApiError } from './api'
import { auditEventLabel, auditOutcome, auditRecordLabel } from './audit-event-labels'
import { EntryDrawer } from './entry-drawer'
import { RecordChangeTable } from './record-history'
import type { RecordChange } from './record-history'
import { formatLocale, label } from './transport-model'
import type { Locale } from './transport-model'
import { Empty } from './transport-ui'

export type AuditRecordLink = {
  id: string
  kind: string
  title: string
  workspace?: string | null
  tenantScoped: boolean
}

export type AuditEvent = {
  id: string
  occurredAt: string
  event: string
  module: string
  action: string
  source: 'ACTIVITY' | 'CHANGE' | 'IAM_CHANGE'
  entityType: string
  reference: string | null
  displayReference: string | null
  actorId: string | null
  actor: string | null
  relatedRecord?: AuditRecordLink | null
}

type Detail = {
  entry: AuditEvent
  timeZone: string
  outcome: 'SUCCESS' | 'FAILURE' | 'DENIED' | null
  changes: RecordChange[]
  changeStatus: 'AVAILABLE' | 'NOT_RECORDED' | 'RESTRICTED'
  client: { browser: string | null; platform: string | null } | null
}

type Props = {
  auditPath: string
  event: AuditEvent
  locale: Locale
  moduleName: string
  onOpenRecord: (record: AuditRecordLink) => void
  onClose: () => void
}

export function auditActor(event: AuditEvent, locale: Locale) {
  return event.actor || (event.actorId ? label(locale, 'Unknown user', 'مستخدم غير معروف') : label(locale, 'System', 'النظام'))
}

export function auditReference(event: AuditEvent) {
  const reference = event.displayReference || event.relatedRecord?.title || event.reference
  return reference && !/^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i.test(reference) ? reference : undefined
}

export function auditDatePart(when: string, locale: Locale, timeZone: string | undefined, options: Intl.DateTimeFormatOptions) {
  const date = new Date(when)
  return Number.isNaN(date.getTime()) ? '—' : regionalDate(formatLocale(locale), {
    ...options, timeZone,
  }).format(date)
}

function Fact({ title, children }: { title: string; children: ReactNode }) {
  return <div><dt>{title}</dt><dd>{children}</dd></div>
}

export function AuditEventDetail({ auditPath, event, locale, moduleName, onOpenRecord, onClose }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [result, setResult] = useState<{ detail: Detail } | { error: number }>()
  const [attempt, setAttempt] = useState(0)
  const endpoint = auditPath + '/events/' + encodeURIComponent(event.source) + '/' + encodeURIComponent(event.id)
  useEffect(() => {
    const controller = new AbortController()
    api<Detail>(endpoint, { signal: controller.signal })
      .then(detail => { if (!controller.signal.aborted) setResult({ detail }) })
      .catch(error => { if (!controller.signal.aborted) setResult({ error: error instanceof ApiError ? error.status : 500 }) })
    return () => controller.abort()
  }, [endpoint, attempt])

  const detail = result && 'detail' in result ? result.detail : undefined
  const entry = detail?.entry ?? event
  const relation = entry.relatedRecord
  const error = result && 'error' in result ? result.error : undefined
  const outcome = detail ? auditOutcome(entry.event, entry.action, detail.outcome, locale) : undefined
  const reference = auditReference(entry)
  const eventTitle = auditEventLabel(entry.event, entry.action, locale, entry.entityType)
  const recordType = auditRecordLabel(entry.entityType, locale)

  return <EntryDrawer title={l('Audit event', 'حدث التدقيق')} description={eventTitle} onClose={onClose} wide>
    <div className="audit-event-detail" aria-busy={!result}>
      {!result && <div role="status"><Empty locale={locale}>{l('Loading audit event…', 'جارٍ تحميل حدث التدقيق…')}</Empty></div>}
      {error && <div className="tr-error" role="alert">
        <p>{error === 403 || error === 404
          ? l('This audit event is unavailable.', 'حدث التدقيق هذا غير متاح.')
          : l('The audit event could not be loaded.', 'تعذر تحميل حدث التدقيق.')}</p>
        {error !== 403 && error !== 404 && <button type="button" className="small-button"
          onClick={() => { setResult(undefined); setAttempt(value => value + 1) }}>{l('Retry', 'إعادة المحاولة')}</button>}
      </div>}
      {detail && <>
        <section className="audit-event-detail__section">
          <h3>{l('Event details', 'تفاصيل الحدث')}</h3>
          <dl className="audit-event-detail__facts">
            <Fact title={l('User', 'المستخدم')}><bdi>{auditActor(entry, locale)}</bdi></Fact>
            <Fact title={l('Time', 'الوقت')}>
              <time dateTime={entry.occurredAt}>
                <bdi>{auditDatePart(entry.occurredAt, locale, detail.timeZone, { dateStyle: 'medium', timeStyle: 'medium' })}</bdi>
              </time>
              <small><bdi>{detail.timeZone}</bdi></small>
            </Fact>
            <Fact title={l('Module', 'الوحدة')}>{moduleName}</Fact>
            <Fact title={l('Record type', 'نوع السجل')}>{recordType}</Fact>
            {reference && <Fact title={l('Related reference', 'المرجع المرتبط')}><bdi>{reference}</bdi></Fact>}
            <Fact title={l('Event source', 'مصدر الحدث')}>
              {entry.source === 'ACTIVITY' ? l('Activity log', 'سجل النشاط')
                : entry.source === 'IAM_CHANGE' ? l('Access and identity history', 'سجل الهوية والوصول')
                : l('Record history', 'سجل التغييرات')}
            </Fact>
            {outcome && <Fact title={l('Outcome', 'النتيجة')}>
              <span className="audit-event-detail__outcome" data-tone={outcome.tone}>{outcome.label}</span>
            </Fact>}
          </dl>
          {relation && <button type="button" className="secondary audit-event-detail__open-record" onClick={() => onOpenRecord(relation)}>
            {relation.workspace ? l('Open related record', 'فتح السجل المرتبط') : l('View record history', 'عرض سجل التغييرات')}
          </button>}
        </section>
        <section className="audit-event-detail__section audit-event-detail__changes">
          <h3>{l('Field changes', 'تغييرات الحقول')}</h3>
          {detail.changeStatus === 'AVAILABLE' && detail.changes.length > 0
            ? <RecordChangeTable changes={detail.changes} locale={locale} />
            : <p>{detail.changeStatus === 'RESTRICTED'
              ? l('Your role cannot view the field changes for this event.', 'صلاحيات دورك لا تسمح بعرض تغييرات الحقول لهذا الحدث.')
              : l('No field changes were recorded for this event.', 'لم تُسجّل تغييرات في الحقول لهذا الحدث.')}</p>}
        </section>
        {(detail.client?.browser || detail.client?.platform) && <section className="audit-event-detail__section">
          <h3>{l('Client details', 'تفاصيل المتصفح والنظام')}</h3>
          <dl className="audit-event-detail__facts">
            {detail.client.browser && <Fact title={l('Browser', 'المتصفح')}><bdi>{detail.client.browser}</bdi></Fact>}
            {detail.client.platform && <Fact title={l('Platform', 'النظام الأساسي')}><bdi>{detail.client.platform}</bdi></Fact>}
          </dl>
        </section>}
        <details className="audit-event-detail__section audit-event-detail__technical">
          <summary>{l('Technical details', 'التفاصيل التقنية')}</summary>
          <dl className="audit-event-detail__facts">
            <Fact title={l('Event ID', 'معرف الحدث')}><code dir="ltr">{entry.id}</code></Fact>
            <Fact title={l('Event code', 'رمز الحدث')}><code dir="ltr">{entry.event}</code></Fact>
            {entry.reference && <Fact title={l('Stored reference', 'المرجع المسجّل')}><code dir="ltr">{entry.reference}</code></Fact>}
          </dl>
        </details>
      </>}
    </div>
  </EntryDrawer>
}
