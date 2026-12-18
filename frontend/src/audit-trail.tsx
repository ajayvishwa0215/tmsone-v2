import { regionalDate } from './regional'
import { useEffect, useRef, useState } from 'react'
import { api, ApiError, csrfToken } from './api'
import { auditActor, AuditEventDetail, auditReference } from './audit-event-detail'
import type { AuditEvent, AuditRecordLink } from './audit-event-detail'
import { auditActionLabel, auditEventLabel, auditRecordLabel } from './audit-event-labels'
import { EntryDrawer } from './entry-drawer'
import { GridAdvancedFilters, GridExcelButton, useGridFeatureAccess } from './grid-advanced-controls'
import type { GridFilterColumn, GridRule } from './grid-advanced-controls'
import { useGridColumnLayout } from './grid-column-layout'
import { RecordHistory } from './record-history'
import { documentLocale, formattedNumber, formatLocale, label } from './transport-model'
import type { Locale } from './transport-model'
import { Empty, SelectField, TextField } from './transport-ui'
import './grid-table.css'
import './audit-trail.css'

export type { AuditRecordLink } from './audit-event-detail'

type SortField = 'TIME' | 'EVENT' | 'USER' | 'RECORD' | 'MODULE' | 'ACTION'
type SortDirection = 'ASC' | 'DESC'
export type AuditTrailFilters = {
  q: string; actorId: string; from: string; to: string; module: string; action: string
  event?: string; record?: string; user?: string; sort?: SortField; direction?: SortDirection
  columnFilters?: GridRule[]
}
type Request = { filters: AuditTrailFilters; cursors: string[]; locale: Locale }
type Page = { entries: AuditEvent[]; nextCursor: string | null; timeZone: string }
type Options = {
  actors: Array<{ id: string; name: string | null }>
  modules: string[]
  actions: Array<{ id: string; module: string }>
  timeZone: string
}
type Props = {
  tenantId: string
  branchId: string
  locale: Locale
  canExport?: boolean
  initialFilters?: AuditTrailFilters
  onOpenRecord?: (record: AuditRecordLink, filters: AuditTrailFilters) => boolean
}

const empty: AuditTrailFilters = { q: '', actorId: '', from: '', to: '', module: '', action: '' }
const columns: Record<SortField, [string, string]> = {
  TIME: ['Time', 'الوقت'], EVENT: ['Event', 'الحدث'], USER: ['User', 'المستخدم'],
  RECORD: ['Related record', 'السجل المرتبط'], MODULE: ['Module', 'الوحدة'], ACTION: ['Action', 'الإجراء'],
}
const eventColumns = ['EVENT', 'USER', 'TIME', 'RECORD', 'ACTIONS'] as const
type EventColumn = (typeof eventColumns)[number]
const modules: Record<string, [string, string]> = {
  IAM: ['IAM & Administration', 'إدارة الهوية والصلاحيات'],
  SETTINGS: ['Settings', 'الإعدادات'],
  MASTER_DATA: ['Master Data', 'البيانات الرئيسية'],
  TRANSPORT: ['Transport', 'النقل'],
  FLEET: ['Fleet', 'الأسطول'],
  FLEET_CARE: ['Fleet Care', 'العناية بالأسطول'],
  COMMERCIAL: ['Commercial', 'العمليات التجارية'],
  DIGITAL: ['Digital Ecosystem', 'المنظومة الرقمية'],
  INTEGRATIONS: ['Integrations', 'التكاملات'],
  ANALYTICS: ['Reports & Analytics', 'التقارير والتحليلات'],
  AI: ['AI & Forecasting', 'الذكاء الاصطناعي والتنبؤ'],
  OTHER: ['Other', 'أخرى'],
}

function params(filters: AuditTrailFilters, locale: Locale) {
  const query = new URLSearchParams({ locale: documentLocale(locale) })
  for (const [key, value] of Object.entries(filters)) if (typeof value === 'string' && value) query.set(key, value)
  return query
}

function auditRequest(path: string, filters: AuditTrailFilters, locale: Locale, advanced: boolean, restrictions = {}) {
  const options = params(filters, locale)
  if (advanced && filters.columnFilters?.length) return {
    url: path,
    body: JSON.stringify({
      filters: Object.fromEntries(options),
      columnFilters: JSON.stringify(filters.columnFilters),
      ...restrictions,
    }),
  }
  for (const [key, value] of Object.entries(restrictions)) if (typeof value === 'string' && value) options.set(key, value)
  return { url: path + '?' + options }
}

export function AuditTrailWorkspace({ tenantId, branchId, locale, canExport = false, initialFilters, onOpenRecord }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const { advancedFilters, excelExport } = useGridFeatureAccess()
  const columnLabel = (column: EventColumn) => column === 'ACTIONS' ? l('Actions', 'الإجراءات') : l(...columns[column])
  const layout = useGridColumnLayout('audit-events', eventColumns.map(key => ({
    key, label: columnLabel(key), movable: key !== 'ACTIONS',
  })), locale)
  const visibleColumns = layout.order as EventColumn[]
  const filterColumns: GridFilterColumn[] = eventColumns.filter(key => key !== 'ACTIONS').map(key => ({
    key, label: columnLabel(key), kind: key === 'TIME' ? 'date' : 'text',
  }))
  const tenantBase = `/api/v1/tenants/${tenantId}`
  const branchBase = `${tenantBase}/branches/${branchId}`
  const path = branchBase + '/settings/operating/audit'
  const [draft, setDraft] = useState(initialFilters ?? empty)
  const [request, setRequest] = useState<Request>({ filters: initialFilters ?? empty, cursors: [''], locale })
  const [result, setResult] = useState<{ request: Request; locale: Locale; page?: Page; failed?: boolean }>()
  const [options, setOptions] = useState<Options>()
  const [optionsError, setOptionsError] = useState(false)
  const [optionsRevision, refreshOptions] = useState(0)
  const [invalidRange, setInvalidRange] = useState(false)
  const [drawer, setDrawer] = useState<AuditRecordLink>()
  const [event, setEvent] = useState<AuditEvent>()
  const exportController = useRef<AbortController | null>(null)
  const [exporting, setExporting] = useState<'xlsx' | 'pdf'>()
  const [exportFormat, setExportFormat] = useState<'xlsx' | 'pdf'>('xlsx')
  const [exportStatus, setExportStatus] = useState<'downloaded' | 'limit' | 'failed'>()
  const cursors = request.locale === locale ? request.cursors : ['']
  const cursor = cursors.at(-1)
  const activeResult = result?.request === request && result.locale === locale ? result : undefined
  const page = activeResult?.page
  const sort = request.filters.sort ?? 'TIME'
  const direction = request.filters.direction ?? 'DESC'
  const timeZone = page?.timeZone ?? options?.timeZone
  const languageTag = formatLocale(locale)
  const dateFormatter = regionalDate(languageTag, { dateStyle: 'medium', timeZone })
  const timeFormatter = regionalDate(languageTag, { timeStyle: 'short', timeZone })
  const moduleLabel = (key: string) => modules[key] ? l(...modules[key]) : key
  const availableActions = [...new Set(options?.actions.filter(item => !draft.module || item.module === draft.module).map(item => item.id))]
  availableActions.sort((a, b) => auditActionLabel(a, locale).localeCompare(auditActionLabel(b, locale), locale))

  useEffect(() => {
    const controller = new AbortController()
    const { url, body } = auditRequest(path, request.filters, locale, advancedFilters, { before: cursor || undefined })
    api<Page>(url, { method: body ? 'POST' : 'GET', body, signal: controller.signal })
      .then(page => { if (!controller.signal.aborted) setResult({ request, locale, page }) })
      .catch(() => { if (!controller.signal.aborted) setResult({ request, locale, failed: true }) })
    return () => controller.abort()
  }, [path, cursor, locale, request, advancedFilters])

  useEffect(() => {
    const controller = new AbortController()
    api<Options>(path + '/options', { signal: controller.signal })
      .then(data => { if (!controller.signal.aborted) { setOptions(data); setOptionsError(false) } })
      .catch(() => { if (!controller.signal.aborted) setOptionsError(true) })
    return () => controller.abort()
  }, [path, optionsRevision])

  useEffect(() => () => exportController.current?.abort(), [path])

  function update(key: Exclude<keyof AuditTrailFilters, 'columnFilters'>, value: string) {
    setDraft(previous => ({ ...previous, [key]: value, ...(key === 'module' ? { action: '' } : {}) }))
    setInvalidRange(false)
  }

  function apply(filters: AuditTrailFilters) {
    if (filters.from && filters.to && filters.from > filters.to) {
      setInvalidRange(true)
      return
    }
    setInvalidRange(false)
    setRequest({ filters: { ...filters, q: filters.q.trim() }, cursors: [''], locale })
    setExportStatus(undefined)
  }

  function changeSort(column: SortField, nextDirection?: SortDirection) {
    const value = nextDirection ?? (column === sort && direction === 'ASC' ? 'DESC' : 'ASC')
    const settings = { sort: column, direction: value }
    setDraft(previous => ({ ...previous, ...settings }))
    apply({ ...request.filters, ...settings })
  }

  function columnHeader(column: EventColumn) {
    const caption = columnLabel(column)
    return <th key={column} role="columnheader" scope="col" {...layout.headerProps(column)}
      className={column === 'ACTIONS' ? 'audit-trail__row-actions' : undefined} aria-sort={column === sort
      ? direction === 'ASC' ? 'ascending' : 'descending' : undefined}>
      <span className="grid-column-heading">
        {layout.handle(column)}
        {column === 'ACTIONS' ? caption : <button type="button" className="grid-sort" aria-label={l(`Sort by ${caption}`, `ترتيب حسب ${caption}`)}
          onClick={() => changeSort(column)}>
          {caption}<span aria-hidden="true" className="grid-sort-icon">{column !== sort ? '↕' : direction === 'ASC' ? '↑' : '↓'}</span>
        </button>}
      </span>
      {layout.resizeHandle(column)}
    </th>
  }

  function openRecord(record: AuditRecordLink) {
    if (record.workspace && onOpenRecord?.(record, request.filters)) return
    setEvent(undefined)
    setDrawer(record)
  }

  async function exportActivity(format: 'xlsx' | 'pdf') {
    if (!canExport || format === 'xlsx' && !excelExport || exportController.current || !page?.entries.length) return
    const controller = new AbortController()
    exportController.current = controller
    setExporting(format)
    setExportFormat(format)
    setExportStatus(undefined)
    const { url: endpoint, body } = auditRequest(path + '/export.' + format, request.filters, locale, advancedFilters, {
      columns: format === 'xlsx' ? visibleColumns.filter(column => column !== 'ACTIONS').join(',') : undefined,
    })
    try {
      const response = await fetch(endpoint, { credentials: 'same-origin', signal: controller.signal, body,
        method: body ? 'POST' : 'GET',
        headers: body ? { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': await csrfToken(controller.signal) } : undefined,
      })
      if (response.status === 422) {
        setExportStatus('limit')
        return
      }
      if (!response.ok || !response.headers.get('content-type')?.includes(format === 'pdf' ? 'application/pdf' : 'spreadsheetml')) throw new ApiError(response.status)
      const blob = await response.blob()
      if (controller.signal.aborted) return
      const url = URL.createObjectURL(blob)
      const download = document.createElement('a')
      download.href = url
      download.download = 'tmsOne.ai-audit-trail.' + format
      download.click()
      window.setTimeout(() => URL.revokeObjectURL(url), 1000)
      setExportStatus('downloaded')
    } catch {
      if (!controller.signal.aborted) setExportStatus('failed')
    } finally {
      exportController.current = null
      if (!controller.signal.aborted) setExporting(undefined)
    }
  }

  return <section className="audit-trail">
    <header className="audit-trail__page-head">
      <h1>{l('Audit Trail', 'سجل التدقيق')}</h1>
      <div className="audit-trail__header-actions">
        <button type="button" className="secondary" disabled={!activeResult} onClick={() => {
          setRequest({ ...request, cursors: [''], locale })
          refreshOptions(value => value + 1)
        }}>{l('Refresh', 'تحديث')}</button>
        {canExport && <>
          <button type="button" className="secondary" disabled={!!exporting || !page?.entries.length} onClick={() => void exportActivity('pdf')}>
            {exporting === 'pdf' ? l('Preparing PDF…', 'جارٍ إعداد ملف PDF…') : l('Export to PDF', 'تصدير إلى PDF')}
          </button>
          {excelExport && <GridExcelButton locale={locale} disabled={!!exporting || !page?.entries.length}
            onExport={() => exportActivity('xlsx')} />}
        </>}
      </div>
    </header>
    <div className="panel audit-trail__surface">
    <form className="audit-trail__filters" aria-label={l('Audit Trail filters', 'عوامل تصفية سجل التدقيق')}
      onSubmit={event => { event.preventDefault(); apply(draft) }}>
      <TextField title={l('Search', 'بحث')} name="q" type="search" maxLength={120}
        placeholder={l('Event or reference', 'الحدث أو المرجع')} value={draft.q} onChange={event => update('q', event.target.value)} />
      <SelectField searchable={locale} title={l('User', 'المستخدم')} name="actorId" value={draft.actorId} onChange={event => update('actorId', event.target.value)}>
        <option value="">{l('All users', 'كل المستخدمين')}</option>
        {options?.actors.map(item => <option key={item.id} value={item.id}>
          {item.name || (item.id === 'system' ? l('System', 'النظام') : l('Unknown user', 'مستخدم غير معروف'))}
        </option>)}
      </SelectField>
      <TextField title={l('From date', 'من تاريخ')} name="from" type="date" value={draft.from}
        onChange={event => update('from', event.target.value)} />
      <TextField title={l('To date', 'إلى تاريخ')} name="to" type="date" value={draft.to}
        onChange={event => update('to', event.target.value)} />
      <SelectField title={l('Module', 'الوحدة')} name="module" value={draft.module} onChange={event => update('module', event.target.value)}>
        <option value="">{l('All modules', 'كل الوحدات')}</option>
        {options?.modules.map(item => <option key={item} value={item}>{moduleLabel(item)}</option>)}
      </SelectField>
      <SelectField title={l('Action', 'الإجراء')} name="action" value={draft.action} onChange={event => update('action', event.target.value)}>
        <option value="">{l('All actions', 'كل الإجراءات')}</option>
        {availableActions.map(item => <option key={item} value={item}>{auditActionLabel(item, locale)}</option>)}
      </SelectField>
      <div className="audit-trail__filter-actions">
        <button type="submit" className="secondary audit-trail__apply">{l('Apply filters', 'تطبيق عوامل التصفية')}</button>
        <button type="button" className="secondary" onClick={() => {
          const cleared = { ...empty, sort, direction }
          setDraft(cleared)
          apply(cleared)
        }}>{l('Clear filters', 'مسح عوامل التصفية')}</button>
      </div>
    </form>
    <div className="audit-trail__result-head">
      <h2>{l('Events', 'الأحداث')}</h2>
      <div className="audit-trail__sort">
        <label><span>{l('Sort by', 'ترتيب حسب')}</span>
          <select className="field" name="audit-sort" value={sort} onChange={event => changeSort(event.target.value as SortField,
            event.target.value === 'TIME' ? 'DESC' : 'ASC')}>
            {(Object.keys(columns) as SortField[]).map(column => <option key={column} value={column}>{l(...columns[column])}</option>)}
          </select>
        </label>
        <button type="button" className="secondary" onClick={() => changeSort(sort)}
          aria-label={l('Reverse audit sort order', 'عكس ترتيب سجل التدقيق')}>
          {direction === 'ASC' ? l('↑ Ascending', '↑ تصاعدي') : l('↓ Descending', '↓ تنازلي')}
        </button>
      </div>
      <div className="audit-trail__result-meta">
        {page && <span role="status">{formattedNumber(page.entries.length, locale)} {l('shown on this page', 'معروضة في هذه الصفحة')}</span>}
        {timeZone && <span className="audit-trail__zone">{l('Time zone', 'المنطقة الزمنية')} <bdi>{timeZone}</bdi></span>}
      </div>
    </div>
    {invalidRange && <p className="tr-error" role="alert">{l('From date must be on or before To date.', 'يجب ألا يكون تاريخ البدء بعد تاريخ الانتهاء.')}</p>}
    {optionsError && <p className="tr-error" role="alert">
      {l('Filter options could not be loaded.', 'تعذر تحميل خيارات التصفية.')}
      {' '}<button type="button" className="small-button" onClick={() => refreshOptions(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>
    </p>}
    {exportStatus === 'downloaded' && <p className="audit-trail__export-status" role="status">{l('Download started.', 'بدأ التنزيل.')}</p>}
    {exportStatus === 'limit' && <p className="tr-error" role="alert">
      {exportFormat === 'pdf' ? l('PDF exports are limited to 500 events. Narrow the filters and try again.', 'يقتصر تصدير PDF على ٥٠٠ حدث. ضيّق نطاق التصفية وحاول مرة أخرى.')
        : l('Excel exports are limited to 10,000 events. Narrow the filters and try again.', 'يقتصر تصدير Excel على ١٠٬٠٠٠ حدث. ضيّق نطاق التصفية وحاول مرة أخرى.')}
    </p>}
    {exportStatus === 'failed' && <p className="tr-error" role="alert">{l('The export could not be downloaded.', 'تعذر تنزيل الملف.')}</p>}
    {!activeResult && <div role="status"><Empty locale={locale}>{l('Loading audit events…', 'جارٍ تحميل أحداث التدقيق…')}</Empty></div>}
    {activeResult?.failed && <p className="tr-error" role="alert">
      {l('Audit events could not be loaded.', 'تعذر تحميل أحداث التدقيق.')}
      {' '}<button type="button" className="small-button" onClick={() => setRequest({ ...request })}>{l('Retry', 'إعادة المحاولة')}</button>
    </p>}
    <div className="audit-trail__results" role="region" aria-busy={!activeResult}
      aria-label={l('Matching audit events', 'أحداث التدقيق المطابقة')}>
      {(layout.controls || advancedFilters) && <div className="grid-tools">
        {layout.controls}
        {advancedFilters && <GridAdvancedFilters locale={locale} columns={filterColumns}
          rules={request.filters.columnFilters ?? []}
          onChange={columnFilters => {
            setDraft(previous => ({ ...previous, columnFilters }))
            apply({ ...request.filters, columnFilters })
          }} />}
      </div>}
      <table {...layout.tableProps} className="grid-table" data-grid-id="audit-events" role="table" aria-label={l('Audit events', 'أحداث التدقيق')}>
        <thead role="rowgroup"><tr role="row">{visibleColumns.map(columnHeader)}</tr></thead>
        <tbody role="rowgroup">{page?.entries.map(item => {
          const record = item.relatedRecord
          const reference = auditReference(item)
          const date = new Date(item.occurredAt)
          const eventName = auditEventLabel(item.event, item.action, locale, item.entityType)
          const cells = {
            EVENT: <td key="EVENT" role="cell" className="audit-trail__event">
              <strong>{eventName}</strong>
              <small>{moduleLabel(item.module)}</small>
            </td>,
            USER: <td key="USER" role="cell" data-label={l('User', 'المستخدم')}><bdi>{auditActor(item, locale)}</bdi></td>,
            TIME: <td key="TIME" role="cell" data-label={l('Time', 'الوقت')}>
              <time dateTime={item.occurredAt}>
                <bdi>{dateFormatter.format(date)}</bdi>
                <small><bdi>{timeFormatter.format(date)}</bdi></small>
              </time>
            </td>,
            RECORD: <td key="RECORD" role="cell" data-label={l('Related record', 'السجل المرتبط')}>
              <span>{auditRecordLabel(item.entityType, locale)}</span>
              {reference && <small className="audit-trail__reference"><bdi>{reference}</bdi></small>}
            </td>,
            ACTIONS: <td key="ACTIONS" role="cell" className="audit-trail__row-actions">
              <button type="button" className="small-button audit-trail__view-event" onClick={() => setEvent(item)}>
                {l('View event', 'عرض الحدث')}
              </button>
              {record && <button type="button" className="small-button audit-trail__record" onClick={() => openRecord(record)}>
                {record.workspace ? l('Open related record', 'فتح السجل المرتبط') : l('View record history', 'عرض سجل التغييرات')}
              </button>}
            </td>,
          }
          return <tr role="row" key={item.source + ':' + item.id}>{visibleColumns.map(column => cells[column])}</tr>
        })}</tbody>
      </table>
    </div>
    {page && !page.entries.length && <Empty locale={locale}>{l('No matching audit events.', 'لا توجد أحداث تدقيق مطابقة.')}</Empty>}
    {page && (cursors.length > 1 || page.nextCursor) && <nav className="audit-trail__pager" aria-label={l('Audit Trail pages', 'صفحات سجل التدقيق')}>
      <button type="button" className="secondary" disabled={cursors.length === 1}
        onClick={() => setRequest({ ...request, locale, cursors: cursors.slice(0, -1) })}>{l('Previous page', 'الصفحة السابقة')}</button>
      <span>{l('Page', 'الصفحة')} {formattedNumber(cursors.length, locale)}</span>
      <button type="button" className="secondary" disabled={!page.nextCursor}
        onClick={() => { if (page.nextCursor) setRequest({ ...request, locale, cursors: [...cursors, page.nextCursor] }) }}>
        {l('Next page', 'الصفحة التالية')}
      </button>
    </nav>}
    </div>
    {event && <AuditEventDetail key={event.source + ':' + event.id} auditPath={path} event={event} locale={locale}
      moduleName={moduleLabel(event.module)} onOpenRecord={openRecord} onClose={() => setEvent(undefined)} />}
    {drawer && <EntryDrawer title={l('Record history', 'سجل التغييرات')} description={drawer.title} onClose={() => setDrawer(undefined)}>
      <RecordHistory base={drawer.tenantScoped ? tenantBase : branchBase} kind={drawer.kind} id={drawer.id} timeZone={timeZone} locale={locale} />
    </EntryDrawer>}
  </section>
}
