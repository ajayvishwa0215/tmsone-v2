import { regionalDate } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useState, type FormEvent } from 'react'
import { api } from './api'
import { formatLocale, choiceLabel, formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, SelectField, TextArea, TextField, choices } from './transport-ui'
import { FleetPicker } from './fleet-management-resources'
import { FleetWorkflow } from './fleet-workbench'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory, RecordHistoryButton } from './record-history'
import { masterNumber, masterText, optionName } from './master-data-catalog'
import { MasterPicker, useMasterChoices } from './master-data-picker'
import {
  branchNow, complianceActions, complianceKinds, complianceOwners, compliancePriorities, complianceRequirements,
  complianceStates, dateField, fleetError, humanTime, json, nullable, requirementName, text,
} from './fleet-management-model'
import type { ComplianceKind, FleetComplianceDetail, FleetComplianceRecord, FleetComplianceRules, FleetContext, FleetResource } from './fleet-management-model'
import './fleet-compliance.css'

type Queue = 'all' | 'open' | 'attention' | 'upcoming' | 'valid'
type Task =
  | { kind: 'create'; type?: ComplianceKind; parent?: FleetComplianceRecord; scheduled?: boolean }
  | { kind: 'evidence' }
  | { kind: 'action'; action: string }
  | null
type FormProps = { base: string; locale: Locale; context: FleetContext; onSaved: (detail: FleetComplianceDetail) => void; onCancel: () => void }

function complianceDate(value: string, locale: Locale) {
  return regionalDate(formatLocale(locale), { dateStyle: 'medium', timeZone: 'UTC' })
    .format(new Date(dateField(value) + 'T00:00:00Z'))
}

function dueSummary(days: number | null, locale: Locale) {
  if (days === null) return null
  if (days < 0) return label(locale, 'Overdue', 'متأخر')
  if (days === 0) return label(locale, 'Due today', 'مستحق اليوم')
  return new Intl.RelativeTimeFormat(formatLocale(locale)).format(days, 'day')
}

function ComplianceDueDate({ record, locale }: { record: FleetComplianceRecord; locale: Locale }) {
  const date = record.status === 'VALID' && record.validUntil ? record.validUntil : record.dueDate
  const relative = dueSummary(record.daysRemaining, locale)
  return <span className="compliance-due-date">
    <time dateTime={date}>{complianceDate(date, locale)}</time>
    {relative && <span data-overdue={(record.daysRemaining ?? 0) < 0}> · {relative}</span>}
  </span>
}

function ComplianceBadges({ record, reminderDays, locale }: { record: FleetComplianceRecord; reminderDays: number; locale: Locale }) {
  const priorityTone = record.priority === 'CRITICAL' ? 'danger' : record.priority === 'HIGH' ? 'warning'
    : record.priority === 'NORMAL' || record.priority === 'MEDIUM' ? 'success' : 'neutral'
  const days = record.daysRemaining
  const expired = days !== null && days < 0
  const upcoming = days !== null && days >= 0 && days <= reminderDays
  const status = expired ? label(locale, 'Overdue', 'متأخر')
    : record.status === 'VALID' && upcoming ? label(locale, 'Renewal due', 'التجديد مستحق')
    : choiceLabel(complianceStates, record.status, locale)
  const statusTone = expired || record.dispatchBlocked ? 'danger'
    : upcoming || record.status === 'EVIDENCE_REQUIRED' ? 'warning'
    : ['VALID', 'RESOLVED'].includes(record.status) ? 'success' : 'neutral'
  return <div className="compliance-badges">
    <span className="compliance-badge" data-tone={priorityTone}>{choiceLabel(compliancePriorities, record.priority, locale)}</span>
    <span className="compliance-badge" data-tone={statusTone} title={choiceLabel(complianceStates, record.status, locale)}>{status}</span>
  </div>
}

function ComplianceForm({ base, locale, context, items, task, onSaved, onCancel }: FormProps & {
  items: FleetResource[]; task: Extract<NonNullable<Task>, { kind: 'create' }>
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [type, setType] = useState<ComplianceKind>(task.type ?? task.parent?.recordType ?? 'DOCUMENT')
  const [requirement, setRequirement] = useState('')
  const [resourceId, setResourceId] = useState(task.parent?.resourceId ?? '')
  const [documentTypeId, setDocumentType] = useState('')
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const chosenParent = task.parent
  const resourceKind = chosenParent?.resourceKind ?? items.find(item => item.id === resourceId)?.kind
  const documentTypes = useMasterChoices(base.replace(/\/fleet$/, '/master-data'), 'DOCUMENT_TYPE')
    .filter(item => masterText(item, 'appliesTo') === resourceKind)
  const documentType = documentTypes.find(item => item.id === documentTypeId)
  const title = chosenParent ? l('Add follow-up', 'إضافة متابعة') : task.type === 'DOCUMENT' ? l('Add licence or permit', 'إضافة رخصة أو تصريح')
    : task.type === 'INSPECTION' ? task.scheduled ? l('Schedule inspection', 'جدولة فحص') : l('Record inspection', 'تسجيل فحص')
    : task.type === 'INCIDENT' ? l('Report safety event', 'الإبلاغ عن حدث سلامة') : l('Add requirement', 'إضافة متطلب')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving) return
    const f = new FormData(event.currentTarget)
    setSaving(true)
    setError('')
    try {
      const result = await api<FleetComplianceDetail>(base + '/compliance', json('POST', {
        resourceId: chosenParent?.resourceId ?? text(f, 'resourceId'), parentId: chosenParent?.id ?? null,
        recordType: type, requirement: documentType?.name ?? (requirement === 'custom' ? text(f, 'customRequirement') : requirement),
        documentTypeId: documentType?.id ?? null,
        dueDate: text(f, 'dueDate'), priority: text(f, 'priority'), status: text(f, 'status'),
        owner: text(f, 'owner'), externalReference: nullable(f, 'externalReference'), notes: nullable(f, 'notes'),
      }))
      onSaved(result)
    } catch (failure) { setError(fleetError(failure, locale)) }
    finally { setSaving(false) }
  }

  const ownerListId = 'compliance-owner-options'
  return <EntryDrawer title={title} description={chosenParent?.reference} onClose={onCancel} busy={saving}>
    <form onSubmit={submit}>
      <div className="tr-grid">
        <h3 className="entry-section tr-wide">{l('Requirement', 'المتطلب')}</h3>
        <SelectField title={l('Record type', 'نوع السجل')} name="recordType" value={type}
          onChange={e => { setType(e.target.value as ComplianceKind); setRequirement(''); setDocumentType('') }}>
          {choices(complianceKinds, locale)}
        </SelectField>
        {chosenParent ? <TextField title={l('Driver / vehicle', 'السائق أو المركبة')} value={chosenParent.resourceCode + ' · ' + chosenParent.resourceName} readOnly />
          : <FleetPicker locale={locale} items={items} name="resourceId" value={resourceId} onChange={event => {
            setResourceId(event.target.value); setDocumentType('')
          }} />}
        {type === 'DOCUMENT' && documentTypes.length > 0 && <MasterPicker title={l('Compliance requirement type', 'نوع متطلب الامتثال')}
          locale={locale} items={documentTypes} value={documentTypeId} empty={l('Use an existing or one-off requirement', 'استخدم متطلباً موجوداً أو لمرة واحدة')}
          onChange={setDocumentType} wide />}
        {documentType ? <TextField title={l('Requirement or event', 'المتطلب أو الحدث')} value={optionName(documentType, locale)} readOnly /> :
          <SelectField title={l('Requirement or event', 'المتطلب أو الحدث')} required value={requirement} onChange={e => setRequirement(e.target.value)}>
          <option value="">{l('Select requirement', 'اختر المتطلب')}</option>
          {choices(complianceRequirements[type], locale)}
          <option value="custom">{l('Other requirement', 'متطلب آخر')}</option>
        </SelectField>}
        {!documentType && requirement === 'custom' && <TextField title={l('Requirement description', 'وصف المتطلب')} name="customRequirement" maxLength={180} required />}
        {documentType && <p className="tr-note master-default-note">
          {[
            masterText(documentType, 'evidence'),
            masterNumber(documentType, 'validityDays') != null && l('Validity', 'الصلاحية') + ' ' + masterNumber(documentType, 'validityDays') + ' ' + l('days', 'أيام'),
            documentType.details.blocking && l('Blocks dispatch when expired', 'يمنع الإرسال عند انتهاء الصلاحية'),
          ].filter(Boolean).join(' · ')}
        </p>}
        <h3 className="entry-section tr-wide">{l('Due date and responsibility', 'تاريخ الاستحقاق والمسؤولية')}</h3>
        <TextField title={l('Due / event date', 'تاريخ الاستحقاق أو الحدث')} name="dueDate" type="date" defaultValue={branchNow(context.timezone).slice(0, 10)} required />
        <SelectField title={l('Priority', 'الأولوية')} name="priority" defaultValue="NORMAL">{choices(compliancePriorities, locale)}</SelectField>
        <TextField title={l('Responsible owner', 'المالك المسؤول')} name="owner" list={ownerListId}
          defaultValue={chosenParent?.owner ?? (type === 'INCIDENT' ? 'HSE Manager' : 'Fleet Compliance')} maxLength={180} required />
        <datalist id={ownerListId}>{complianceOwners.map(owner => <option key={owner.value} value={owner.value}>{label(locale, owner.en, owner.ar)}</option>)}</datalist>
        <TextField title={l('Document or incident reference', 'مرجع المستند أو الحادث')} name="externalReference" maxLength={120} />
        <SelectField title={l('Status', 'الحالة')} name="status" defaultValue={task.scheduled ? 'SCHEDULED' : 'OPEN'}>
          {choices(complianceStates.filter(item => !['VALID','RESOLVED'].includes(item.value)), locale)}
        </SelectField>
        <TextArea title={l('Notes / corrective action', 'الملاحظات أو الإجراء التصحيحي')} name="notes" maxLength={4000} />
      </div>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{saving ? l('Saving…', 'جارٍ الحفظ…') : l('Save compliance record', 'حفظ سجل الامتثال')}</button>
      </div>
    </form>
  </EntryDrawer>
}

function ComplianceUpdate({ base, locale, context, detail, task, onSaved, onCancel }: FormProps & { detail: FleetComplianceDetail; task: Extract<NonNullable<Task>, { kind: 'evidence' | 'action' }> }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const start = base + '/compliance/' + detail.record.id
  const attaching = task.kind === 'evidence'
  const action = task.kind === 'action' ? task.action : ''
  const approval = action === 'APPROVE'

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving) return
    const f = new FormData(event.currentTarget)
    setSaving(true)
    setError('')
    try {
      const result = attaching
        ? await api<FleetComplianceDetail>(start + '/evidence', { method: 'POST', body: f })
        : await api<FleetComplianceDetail>(start + '/actions', json('POST', {
          action, validUntil: nullable(f, 'validUntil'), notes: nullable(f, 'notes'),
        }))
      onSaved(result)
    } catch (failure) { setError(fleetError(failure, locale)) }
    finally { setSaving(false) }
  }

  return <EntryDrawer title={attaching ? l('Update evidence', 'تحديث الأدلة') : choiceLabel(complianceActions, action, locale)}
    description={detail.record.reference} onClose={onCancel} busy={saving}>
    <form onSubmit={submit}>
      <div className="tr-grid">
        {attaching ? <>
          <TextField title={l('Evidence file (PDF, PNG or JPEG up to 8 MB)', 'ملف الأدلة PDF أو PNG أو JPEG حتى ٨ ميغابايت')} name="file" type="file" accept="application/pdf,image/png,image/jpeg" required wide />
          <TextArea title={l('Evidence description', 'وصف الأدلة')} name="description" maxLength={500} />
        </> : <>
          {approval && <TextField title={l('Valid until', 'صالح حتى')} name="validUntil" type="date"
            required={detail.record.recordType === 'DOCUMENT'} min={branchNow(context.timezone).slice(0, 10)} />}
          <TextArea title={l('Decision or closure notes', 'ملاحظات القرار أو الإغلاق')} name="notes" maxLength={4000}
            required={action === 'RESOLVE' || action === 'REOPEN'} />
        </>}
      </div>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions"><button type="button" className="secondary" disabled={saving} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{saving ? l('Saving…', 'جارٍ الحفظ…') : l('Save update', 'حفظ التحديث')}</button></div>
    </form>
  </EntryDrawer>
}

function RulesEditor({ base, branchId, locale, rules, canConfigure, canViewHistory, timeZone, onSaved, onCancel }: {
  base: string; branchId: string; locale: Locale; rules: FleetComplianceRules; canConfigure: boolean
  canViewHistory: boolean; timeZone: string; onSaved: () => void; onCancel: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canConfigure || busy) return
    const f = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      await api(base + '/compliance-rules', json('PUT', {
        reminderDays: Number(text(f, 'reminderDays')), attentionDays: Number(text(f, 'attentionDays')), urgentDays: Number(text(f, 'urgentDays')),
        blockExpiredDocuments: f.has('blockExpiredDocuments'), blockCriticalDefects: f.has('blockCriticalDefects'), requireClosureEvidence: f.has('requireClosureEvidence'),
      }))
      onSaved()
    } catch (failure) { setError(fleetError(failure, locale)) }
    finally { setBusy(false) }
  }
  return <EntryDrawer title={l('Compliance control rules', 'قواعد مراقبة الامتثال')} onClose={onCancel} busy={busy}
    description={l('Set branch thresholds, dispatch holds, and evidence requirements.', 'حدد حدود الفرع وإيقافات الإرسال ومتطلبات الأدلة.')}>
    <RecordDrawerHistory base={base} kind="COMPLIANCE_RULES" id={branchId} locale={locale}
      enabled={canViewHistory} busy={busy} timeZone={timeZone}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid fleet-fieldset" disabled={!canConfigure || busy}>
        <h3 className="entry-section tr-wide">{l('Reminder thresholds', 'حدود التذكير')}</h3>
        <TextField title={l('Reminder days', 'أيام التذكير')} name="reminderDays" type="number" min="0" max="365" defaultValue={rules.reminderDays} required />
        <TextField title={l('Attention days', 'أيام الانتباه')} name="attentionDays" type="number" min="0" max="365" defaultValue={rules.attentionDays} required />
        <TextField title={l('Urgent days', 'أيام الإلحاح')} name="urgentDays" type="number" min="0" max="365" defaultValue={rules.urgentDays} required />
        <h3 className="entry-section tr-wide">{l('Dispatch and approval', 'الإرسال والاعتماد')}</h3>
        <label className="tr-wide"><input type="checkbox" name="blockExpiredDocuments" defaultChecked={rules.blockExpiredDocuments} /> {l('Block overdue licence and permit records', 'إيقاف الإرسال عند تأخر سجلات الرخص والتصاريح')}</label>
        <label className="tr-wide"><input type="checkbox" name="blockCriticalDefects" defaultChecked={rules.blockCriticalDefects} /> {l('Block critical defects and safety events', 'إيقاف الإرسال عند العيوب الحرجة وأحداث السلامة')}</label>
        <label className="tr-wide"><input type="checkbox" name="requireClosureEvidence" defaultChecked={rules.requireClosureEvidence} /> {l('Require evidence for approval or closure', 'طلب الأدلة للاعتماد أو الإغلاق')}</label>
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions"><button type="button" className="secondary" disabled={busy} onClick={onCancel}>{l('Close', 'إغلاق')}</button>
        {canConfigure && <button type="submit" className="primary" disabled={busy}>{busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save rules', 'حفظ القواعد')}</button>}</div>
    </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

function RecordDetail({ base, locale, context, detail, onOpen, onCreateFollowup, onTask, canCreate, canUpdate, canHistory }: {
  base: string; locale: Locale; context: FleetContext; detail: FleetComplianceDetail; onOpen: (id: string) => void
  onCreateFollowup: (record: FleetComplianceRecord) => void; onTask: (task: Task) => void
  canCreate: boolean; canUpdate: boolean; canHistory: boolean
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const record = detail.record
  const actions = record.status === 'RESOLVED' || record.status === 'VALID'
    ? ['REOPEN', ...(record.status === 'VALID' ? ['RESOLVE'] : [])]
    : record.status === 'UNDER_REVIEW' ? ['APPROVE','REQUEST_EVIDENCE','RESOLVE']
    : record.status === 'EVIDENCE_REQUIRED' ? ['SUBMIT_REVIEW','RESOLVE'] : ['SUBMIT_REVIEW','REQUEST_EVIDENCE','RESOLVE']
  return <>
    <Block title={l('Requirement details', 'تفاصيل المتطلب')} text={record.resourceCode + ' · ' + record.resourceName} actions={<>
      <RecordHistoryButton base={base} kind="COMPLIANCE" id={record.id} locale={locale}
        title={record.reference} enabled={canHistory} timeZone={context.timezone} />
      {canCreate && <button type="button" className="secondary" onClick={() => onCreateFollowup(record)}>{l('Add follow-up', 'إضافة متابعة')}</button>}
      {canUpdate && record.status !== 'RESOLVED' && <button type="button" className="secondary" onClick={() => onTask({ kind: 'evidence' })}>{l('Update evidence', 'تحديث الأدلة')}</button>}
    </>}>
      <Facts entries={[
        { label: l('Record type', 'نوع السجل'), value: choiceLabel(complianceKinds, record.recordType, locale) },
        ...(record.documentTypeCode ? [{ label: l('Requirement code', 'رمز المتطلب'), value: record.documentTypeCode }] : []),
        { label: l('Due / event date', 'تاريخ الاستحقاق أو الحدث'), value: dateField(record.dueDate) },
        { label: l('Valid until', 'صالح حتى'), value: dateField(record.validUntil) || '—' },
        { label: l('Status', 'الحالة'), value: choiceLabel(complianceStates, record.status, locale) },
        { label: l('Priority', 'الأولوية'), value: choiceLabel(compliancePriorities, record.priority, locale) },
        { label: l('Responsible owner', 'المالك المسؤول'), value: choiceLabel(complianceOwners, record.owner, locale) },
        { label: l('Linked reference', 'المرجع المرتبط'), value: record.externalReference },
        { label: l('Dispatch', 'الإرسال'), value: record.dispatchBlocked ? l('Blocked by this record', 'موقوف بسبب هذا السجل') : record.blocking ? l('Holds when overdue', 'يتوقف عند التأخر') : l('Monitoring only', 'للمتابعة فقط') },
      ]} />
      {record.notes && <p className="tr-note">{record.notes}</p>}
      {record.parentId && <button type="button" className="small-button" onClick={() => onOpen(record.parentId!)}>{l('Open parent record', 'فتح السجل الأصلي')} · {record.parentReference}</button>}
      {canUpdate && <div className="fleet-actions">
        {actions.map(action => <button type="button" className={action === 'RESOLVE' ? 'primary' : 'secondary'} key={action} onClick={() => onTask({ kind: 'action', action })}>
          {choiceLabel(complianceActions, action, locale)}
        </button>)}
      </div>}
    </Block>
    <div className="fleet-detail-grid">
      <Block title={l('Workflow history', 'سجل سير العمل')}>
        {!detail.events.length ? <Empty locale={locale} /> : <ul className="fleet-timeline">{detail.events.map(event => <li key={event.id}>
          <strong>{choiceLabel(complianceActions, event.type, locale)}</strong>
          <small>{humanTime(event.createdAt, locale, context.timezone)} {event.actorName && '· ' + event.actorName}</small>
          {event.detail && <p>{event.detail}</p>}
        </li>)}</ul>}
      </Block>
      <Block title={l('Evidence and follow-up', 'الأدلة والمتابعة')}>
        {!detail.evidence.length && !detail.followUps.length && <Empty locale={locale}>{l('No evidence or follow-up recorded.', 'لم تُسجل أدلة أو متابعة.')}</Empty>}
        {(detail.evidence.length > 0 || detail.followUps.length > 0) && <ul className="fleet-timeline">
          {detail.evidence.map(entry => <li key={entry.id}><strong>{entry.fileName}</strong><small>{entry.description || humanTime(entry.createdAt, locale, context.timezone)}</small>
            <a className="small-button" href={base + '/compliance/' + record.id + '/evidence/' + entry.id} download>{l('Download evidence', 'تنزيل الأدلة')}</a>
          </li>)}
          {detail.followUps.map(entry => <li key={entry.id}><strong>{entry.reference} · {requirementName(entry, locale)}</strong>
            <button className="small-button" type="button" onClick={() => onOpen(entry.id)}>{l('Open follow-up', 'فتح المتابعة')}</button>
          </li>)}
        </ul>}
      </Block>
    </div>
  </>
}

export function FleetCompliance({ base, branchId, locale, context, items, records, rules, permissions, refresh, initialId }: {
  base: string; branchId: string; locale: Locale; context: FleetContext; items: FleetResource[]; records: FleetComplianceRecord[]
  rules: FleetComplianceRules; permissions: string[]; refresh: () => void; initialId?: string
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const canCreate = permissions.includes('fleet.create')
  const canUpdate = permissions.includes('fleet.update')
  const canConfigure = permissions.includes('fleet.configure')
  const [section, setSection] = useState<'register' | 'workflow'>('register')
  const [showRules, setShowRules] = useState(false)
  const [task, setTask] = useState<Task>(null)
  const [queue, setQueue] = useState<Queue>('all')
  const [kind, setKind] = useState('')
  const [query, setQuery] = useState('')
  const [status, setStatus] = useState('')
  const [filtersOpen, setFiltersOpen] = useState(false)
  const [selected, setSelected] = useState(initialId ?? '')
  const [detail, setDetail] = useState<FleetComplianceDetail | null>(null)
  const [detailError, setDetailError] = useState('')
  const [notice, setNotice] = useState('')
  const [detailRev, setDetailRev] = useState(0)

  useEffect(() => {
    let active = true
    setDetail(null)
    setDetailError('')
    if (selected) api<FleetComplianceDetail>(base + '/compliance/' + selected)
      .then(value => { if (active) setDetail(value) })
      .catch(failure => { if (active) setDetailError(fleetError(failure, locale)) })
    return () => { active = false }
  }, [base, selected, locale, detailRev])

  const isOpen = (r: FleetComplianceRecord) => !['VALID', 'RESOLVED'].includes(r.status)
  const attention = (r: FleetComplianceRecord) => r.dispatchBlocked || (r.daysRemaining !== null && r.daysRemaining <= rules.attentionDays)
    || (isOpen(r) && (r.priority === 'CRITICAL' || r.status === 'EVIDENCE_REQUIRED'))
  const upcoming = (r: FleetComplianceRecord) => r.daysRemaining !== null && r.daysRemaining >= 0 && r.daysRemaining <= rules.reminderDays
  const valid = (r: FleetComplianceRecord) => r.status === 'VALID' && (r.validUntil === null || (r.daysRemaining ?? -1) >= 0)
  const visible = records.filter(r => (queue === 'all' || (queue === 'open' ? isOpen(r) : queue === 'attention' ? attention(r) : queue === 'upcoming' ? upcoming(r) : valid(r)))
    && (!kind || kind === r.recordType) && (!status || status === r.status)
    && (!query || [r.reference, r.requirement, requirementName(r, locale), r.resourceName, r.resourceCode, r.externalReference, r.owner].some(v => v?.toLowerCase().includes(query.trim().toLowerCase()))))
  const attentionItems = records.filter(attention)
  const firstPriority = attentionItems.find(record => record.dispatchBlocked) ?? attentionItems[0]
  const tiles: { key: Queue; title: string; value: number }[] = [
    { key: 'open', title: l('Open compliance items', 'عناصر الامتثال المفتوحة'), value: records.filter(isOpen).length },
    { key: 'attention', title: l('Due / attention required', 'مستحقة أو بحاجة إلى الانتباه'), value: attentionItems.length },
    { key: 'upcoming', title: l(`Due in next ${formattedNumber(rules.reminderDays, locale)} days`, `مستحقة خلال ${formattedNumber(rules.reminderDays, locale)} يومًا`), value: records.filter(upcoming).length },
  ]
  const loadedOn = context.localDateTime.slice(0, 10)
  const loadedToday = loadedOn === branchNow(context.timezone).slice(0, 10)
  // The API provides a branch-local wall-clock time, so format its clock components without a second zone conversion.
  const loadedTime = regionalDate(formatLocale(locale),
    { timeZone: 'UTC', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).format(new Date(context.localDateTime + 'Z'))
  const arrow = locale === 'ar' ? '←' : '→'
  const hasFilters = !!(query || kind || status || queue !== 'all')
  const visibleDetail = detail?.record.id === selected ? detail : null
  const selectedRecord = visibleDetail?.record ?? records.find(record => record.id === selected)
  const setView = (view: 'register' | 'workflow') => { setSection(view); setTask(null); setNotice('') }
  const open = (id: string) => { setSelected(id); setTask(null); setNotice('') }
  const start = (type?: ComplianceKind, scheduled?: boolean, parent?: FleetComplianceRecord) => {
    setSection('register'); setNotice(''); setTask({ kind: 'create', type, scheduled, parent })
  }
  const save = (result: FleetComplianceDetail) => {
    setTask(null); setSelected(result.record.id); setDetail(result)
    setNotice(l('Compliance record saved.', 'تم حفظ سجل الامتثال.')); refresh()
  }
  const filterQueue = (value: Queue) => { setView('register'); setQueue(queue === value ? 'all' : value) }

  if (section === 'workflow') return <>
    <Block title={l('Compliance workflow', 'سير عمل الامتثال')}
      text={l('Define requirements, assign dates and owners, attach evidence, then review and close.', 'حدد المتطلبات والتواريخ والمسؤولين وأرفق الأدلة ثم راجع وأغلق.')}
      actions={<button type="button" className="secondary" onClick={() => setView('register')}>{l('Return to compliance register', 'العودة إلى سجل الامتثال')}</button>}>
      <ol className="fleet-flow">
        <li>{l('Define requirements and affected resources', 'تحديد المتطلبات والموارد المتأثرة')}</li>
        <li>{l('Assign and schedule actions', 'تعيين الإجراءات وجدولتها')}</li>
        <li>{l('Capture inspection, document or safety evidence', 'تسجيل الفحص أو المستند أو أدلة السلامة')}</li>
        <li>{l('Review, approve or resolve', 'المراجعة أو الاعتماد أو الإغلاق')}</li>
      </ol>
      <div className="fleet-actions">
        {canCreate && <><button type="button" className="primary" onClick={() => start('DOCUMENT')}>{l('Add licence / permit', 'إضافة رخصة أو تصريح')}</button>
          <button type="button" className="secondary" onClick={() => start('INSPECTION', true)}>{l('Schedule inspection', 'جدولة فحص')}</button>
          <button type="button" className="secondary" onClick={() => start('INCIDENT')}>{l('Report safety event', 'الإبلاغ عن حدث سلامة')}</button></>}
        <button type="button" className="secondary" onClick={() => { setView('register'); setQueue('attention') }}>{l('View attention queue', 'عرض قائمة الانتباه')}</button>
      </div>
    </Block>
    <Block title={l('Current control rules', 'قواعد المراقبة الحالية')}
      text={l('Reminder, attention and urgent thresholds', 'حدود التذكير والانتباه والإلحاح') + ' · ' + [rules.reminderDays,rules.attentionDays,rules.urgentDays].join(' / ') + ' ' + l('days', 'أيام')}
      actions={<button type="button" className="secondary" onClick={() => setShowRules(true)}>{canConfigure ? l('Configure rules', 'إعداد القواعد') : l('View rules', 'عرض القواعد')}</button>}>
      <p className="tr-note">{l('These rules apply to compliance records within the selected branch.', 'تنطبق هذه القواعد على سجلات الامتثال في الفرع المحدد.')}</p>
    </Block>
    {showRules && <RulesEditor base={base} branchId={branchId} locale={locale} rules={rules} canConfigure={canConfigure}
      canViewHistory={permissions.includes('audit.history')} timeZone={context.timezone}
      onSaved={() => { setShowRules(false); setView('register'); setNotice(l('Compliance rules saved.', 'تم حفظ قواعد الامتثال.')); refresh(); setDetailRev(value => value + 1) }}
      onCancel={() => setShowRules(false)} />}
  </>

  return <div className="compliance-home">
    <div className="tr-metrics compliance-metrics">
      {tiles.map(tile => <button type="button" key={tile.key} aria-pressed={queue === tile.key}
        className="panel tr-metric fleet-metric-button" onClick={() => filterQueue(tile.key)}>
        <small>{tile.title}</small><strong>{formattedNumber(tile.value, locale)}</strong>
      </button>)}
      <div className="panel tr-metric"><small>{l('Workspace update', 'تحديث مساحة العمل')}</small>
        <strong><time dateTime={context.localDateTime}>{loadedTime} · {loadedToday ? l('Today', 'اليوم') : complianceDate(loadedOn, locale)}</time></strong>
      </div>
    </div>
    <section className="compliance-register" aria-labelledby="compliance-register-heading">
      <header className="compliance-register-toolbar">
        <div className="compliance-register-title">
          <h2 id="compliance-register-heading">{l('Compliance register', 'سجل الامتثال')}</h2>
          <button type="button" className="compliance-filter-trigger" aria-expanded={filtersOpen} aria-controls="compliance-filters"
            onClick={() => setFiltersOpen(previous => !previous)}>
            {l('Filters', 'عوامل التصفية')}{hasFilters && <> · {formattedNumber(visible.length, locale)} {l('matching', 'مطابق')}</>}
          </button>
        </div>
        <div className="tr-actions">
          <button type="button" className="secondary" onClick={() => setView('workflow')}><span aria-hidden="true">↑ </span>{l('Open compliance workflow', 'فتح سير عمل الامتثال')}</button>
          {canCreate && <button type="button" className="secondary" onClick={() => start('INSPECTION')}><span aria-hidden="true">+ </span>{l('Record inspection', 'تسجيل فحص')}</button>}
          {canCreate && <button type="button" className="primary" onClick={() => start()}><span aria-hidden="true">+ </span>{l('Add requirement', 'إضافة متطلب')}</button>}
        </div>
      </header>
      <div id="compliance-filters" className="panel compliance-filters" hidden={!filtersOpen}>
        <div className="tr-filters">
          <TextField title={l('Search register', 'البحث في السجل')} type="search" value={query} onChange={e => setQuery(e.target.value)} />
          <SelectField title={l('Queue', 'القائمة')} value={queue} onChange={e => setQueue(e.target.value as Queue)}>
            <option value="all">{l('All records', 'كل السجلات')}</option>{tiles.map(tile => <option key={tile.key} value={tile.key}>{tile.title}</option>)}
            <option value="valid">{l('Valid approvals', 'اعتمادات سارية')}</option>
          </SelectField>
          <SelectField title={l('Record type', 'نوع السجل')} value={kind} onChange={e => setKind(e.target.value)}>
            <option value="">{l('All types', 'كل الأنواع')}</option>{choices(complianceKinds, locale)}
          </SelectField>
          <SelectField title={l('Status', 'الحالة')} value={status} onChange={e => setStatus(e.target.value)}>
            <option value="">{l('All statuses', 'كل الحالات')}</option>{choices(complianceStates, locale)}
          </SelectField>
          <button type="button" className="small-button" onClick={() => { refresh(); setDetailRev(value => value + 1) }}>{l('↻ Refresh', '↻ تحديث')}</button>
        </div>
      </div>
      {notice && <p className="tr-success" role="status">{notice}</p>}
      <div className="panel compliance-records">
        {!visible.length ? <Empty locale={locale} /> : <div className="table-wrap" role="region" tabIndex={0} aria-label={l('Compliance records', 'سجلات الامتثال')}><GridTable gridId="compliance-records"><thead><tr>
          <th scope="col">{l('Reference', 'المرجع')}</th><th scope="col">{l('Driver / vehicle', 'السائق أو المركبة')}</th><th scope="col">{l('Requirement', 'المتطلب')}</th>
          <th scope="col">{l('Due date', 'تاريخ الاستحقاق')}</th><th scope="col">{l('Priority / status', 'الأولوية والحالة')}</th><th scope="col">{l('Action', 'الإجراء')}</th>
        </tr></thead><tbody>{visible.map(record => <tr key={record.id}>
          <td><button type="button" className="compliance-reference" title={record.externalReference || record.reference} onClick={() => open(record.id)}><bdi>{record.reference}</bdi></button></td>
          <td title={record.resourceCode + ' · ' + record.resourceName}><bdi>{record.resourceKind === 'DRIVER' ? record.resourceName : record.resourceCode}</bdi></td>
          <td>{requirementName(record, locale)}</td>
          <td><ComplianceDueDate record={record} locale={locale} /></td>
          <td><ComplianceBadges record={record} reminderDays={rules.reminderDays} locale={locale} /></td>
          <td><button type="button" className="small-button" onClick={() => open(record.id)}>{l('Open record', 'فتح السجل')} <span aria-hidden="true">{arrow}</span></button></td>
        </tr>)}</tbody></GridTable></div>}
      </div>
    </section>
    {selected && <EntryDrawer title={selectedRecord ? selectedRecord.reference + ' · ' + requirementName(selectedRecord, locale)
      : l('Compliance record', 'سجل الامتثال')} onClose={() => { setSelected(''); setTask(null) }} wide>
      {detailError ? <p className="tr-error" role="alert">{detailError}</p>
        : visibleDetail ? <RecordDetail base={base} locale={locale} context={context} detail={visibleDetail}
          canCreate={canCreate} canUpdate={canUpdate} canHistory={permissions.includes('audit.history')}
          onOpen={open} onTask={setTask} onCreateFollowup={parent => start(parent.recordType, false, parent)} />
        : <p role="status">{l('Loading compliance details…', 'جارٍ تحميل تفاصيل الامتثال…')}</p>}
    </EntryDrawer>}
    {task?.kind === 'create' && <ComplianceForm key={(task.type ?? 'new') + (task.parent?.id ?? '')} base={base} locale={locale} context={context}
      items={items} task={task} onSaved={save} onCancel={() => setTask(null)} />}
    {detail && task && task.kind !== 'create' && <ComplianceUpdate key={task.kind === 'action' ? task.action : task.kind}
      base={base} locale={locale} context={context} detail={detail} task={task} onSaved={save} onCancel={() => setTask(null)} />}
    <FleetWorkflow
      title={l('Compliance workflow', 'سير عمل الامتثال')}
      description={l('Register obligations, collect evidence, schedule inspections and resolve safety issues before dispatch.',
        'سجّل الالتزامات واجمع الأدلة وجدول الفحوص وعالج مشكلات السلامة قبل الإرسال.')}
      action={<button type="button" className="secondary" onClick={() => setView('workflow')}>{l('View workflow', 'عرض سير العمل')} <span aria-hidden="true">{arrow}</span></button>}
      insight={<Block title={l('Readiness assistant', 'مساعد الجاهزية')} className="compliance-readiness">
        <p>{l('Records needing attention under branch rules', 'السجلات التي تتطلب الانتباه وفق قواعد الفرع')} <strong>{formattedNumber(attentionItems.length, locale)}</strong></p>
        {firstPriority && <p>{l('Review first', 'راجع أولاً')} · <bdi>{firstPriority.reference}</bdi> · {requirementName(firstPriority, locale)}</p>}
        <button type="button" className="primary" onClick={() => { setQueue('attention'); setKind(''); setStatus(''); setQuery(''); window.scrollTo(0, 0) }}>
          {l('Review priority items', 'مراجعة العناصر ذات الأولوية')}
        </button>
      </Block>} />
  </div>
}
