import { GridTable } from './grid-table'
import { useState } from 'react'
import { Block, Empty, Facts, Metrics, SelectField, TextArea, TextField } from './transport-ui'
import { label } from './transport-model'
import type { Choice } from './transport-model'
import { SparePartsWorkspace } from './fleet-parts'
import { EntryDrawer } from './entry-drawer'
import type { Job, JobDetail, Movement, PageProps, Schedule, WorkshopOptions, WorkshopOverview, WorkspaceProps } from './fleet-workshop-model'
import type { GridFilterColumn } from './grid-advanced-controls'
import { useServerRegister } from './server-register'
import { RecordHistoryButton } from './record-history'
import { TransactionPrintButton } from './transaction-print'
import {
  bays, categories, displayWhen, isOpen, jobActions, jobStates, localMinute, moneyNumber, nameOf, numeric, optional,
  priorities, quantity, recoveryOptions, ref, scheduleStates, servicePackages, severities, stringField, submit, truthy,
} from './fleet-workshop-model'
import { Checkbox, ChoiceField, Editor, PageLoading, State, useBranchData } from './fleet-workshop-ui'
import { FleetFilters, FleetWorkflow } from './fleet-workbench'
import './fleet-workshop.css'

type JobAction = 'START' | 'WAIT_FOR_PARTS' | 'RESUME' | 'COMPLETE' | 'CANCEL' | 'UPDATE_RECOVERY' | 'NOTE'
type Form =
  | { kind: 'job'; job?: Job }
  | { kind: 'breakdown' }
  | { kind: 'schedule' }
  | { kind: 'scheduleAction'; schedule: Schedule; action: 'CONVERT' | 'CANCEL' }
  | { kind: 'jobAction'; job: JobDetail; action: JobAction }

type WorkshopTab = 'jobs' | 'schedules' | 'breakdowns'
type JobRow = Pick<Job, 'id' | 'code' | 'status' | 'category' | 'description' | 'priority' | 'targetDate'
  | 'blocksDispatch' | 'vehicleCode' | 'vehicleName' | 'partsCost' | 'reservedQuantity'>
type ScheduleRow = Pick<Schedule, 'id' | 'code' | 'status' | 'package' | 'dueDate' | 'dueOdometerKm'
  | 'bay' | 'vehicleCode' | 'vehicleName' | 'dueNow'>
type MovementRow = Pick<Movement, 'id' | 'sku' | 'partDescription' | 'movementType' | 'quantity' | 'valueAmount' | 'storeName' | 'bin'>
const noOptions: WorkshopOptions = { vehicles: [], drivers: [], activeTrips: [] }

function workshopChoices(key: string, title: string, choices: Choice[], locale: WorkspaceProps['locale']): GridFilterColumn {
  return {
    key, label: title, kind: 'choice', options: choices.map(option => option.value),
    optionLabels: Object.fromEntries(choices.map(option => [option.value, label(locale, option.en, option.ar)])),
    operators: ['oneOf', 'equals', 'empty', 'notEmpty'],
  }
}

export function WorkshopPartsWorkspace({ tenantId, branchId, locale, page, permissions }: WorkspaceProps) {
  const base = '/api/v1/tenants/' + tenantId + '/branches/' + branchId + '/fleet-care'
  const props = {
    base, locale,
    canCreate: permissions.includes('fleet_care.create'),
    canUpdate: permissions.includes('fleet_care.update'),
    canApprove: permissions.includes('fleet_care.approve'),
    canHistory: permissions.includes('audit.history'),
  }
  if (!permissions.includes('fleet_care.view')) {
    return <Block title={label(locale, 'Fleet care access', 'صلاحية العناية بالأسطول')}>
      <Empty locale={locale}>{label(locale, 'Your role cannot view fleet care.', 'دورك لا يسمح بعرض العناية بالأسطول.')}</Empty>
    </Block>
  }
  return page === 'workshop' ? <WorkshopWorkspace {...props} key={base} /> : <SparePartsWorkspace {...props} key={base} />
}

function WorkshopWorkspace({ base, locale, canCreate, canUpdate, canHistory }: PageProps) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [tab, setTab] = useState<WorkshopTab>('jobs')
  const [dueOnly, setDueOnly] = useState(false)
  const [jobId, setJobId] = useState<string>()
  const [scheduleId, setScheduleId] = useState<string>()
  const [form, setForm] = useState<Form>()
  const [notice, setNotice] = useState('')
  const [revision, setRevision] = useState(0)
  const workshop = base + '/workshop'
  const work = useBranchData<WorkshopOverview>(workshop + '/overview', locale)
  const detail = useBranchData<JobDetail>(jobId ? workshop + '/jobs/' + jobId + '?includeMovements=false' : null, locale)
  const scheduleDetail = useBranchData<Schedule>(scheduleId ? workshop + '/schedules/' + scheduleId : null, locale)
  const needsOptions = !!form && (form.kind === 'breakdown' || form.kind === 'schedule'
    || form.kind === 'job' && !form.job || form.kind === 'jobAction' && form.action === 'UPDATE_RECOVERY')
  const options = useBranchData<WorkshopOptions>(needsOptions
    ? workshop + '/form-options' + (form?.kind === 'breakdown' ? '?breakdown=true' : '') : null, locale)
  const jobs = useServerRegister<JobRow>({
    endpoint: tab === 'schedules' ? undefined : workshop + '/' + tab + '/register', locale, revision,
    filename: 'workshop-' + tab + '.xlsx',
  })
  const schedules = useServerRegister<ScheduleRow>({
    endpoint: tab === 'schedules' ? workshop + '/schedules/register' : undefined, locale, revision,
    scope: { dueOnly: dueOnly || undefined }, filename: 'workshop-schedules.xlsx',
  })

  if (!work.data) {
    return <PageLoading label={l('Workshop & Maintenance', 'الورشة والصيانة')} error={work.error} locale={locale} onRefresh={work.refresh} />
  }
  const data = work.data
  const money = (value?: number | null) => moneyNumber(value, data.currency, locale)
  const schedule = scheduleDetail.data
  const register = tab === 'schedules' ? schedules : jobs
  const jobColumns: GridFilterColumn[] = [
    { key: 'code', label: l('Job card', 'بطاقة العمل') },
    { key: 'vehicle', label: l('Vehicle', 'المركبة') },
    workshopChoices('category', l('Work type', 'نوع العمل'), categories, locale),
    { key: 'targetDate', label: l('Priority / due', 'الأولوية والاستحقاق'), kind: 'date' },
    { key: 'partsCost', label: l('Parts', 'قطع الغيار'), kind: 'number' },
    workshopChoices('status', l('Status', 'الحالة'), jobStates, locale),
  ]
  const scheduleColumns: GridFilterColumn[] = [
    { key: 'code', label: l('Schedule', 'الجدول') },
    { key: 'vehicle', label: l('Vehicle', 'المركبة') },
    workshopChoices('package', l('Service package', 'حزمة الخدمة'), servicePackages, locale),
    { key: 'dueDate', label: l('Due by date / odometer', 'الاستحقاق حسب التاريخ أو العداد'), kind: 'date' },
    workshopChoices('bay', l('Bay', 'الحارة'), bays, locale),
    workshopChoices('status', l('Status', 'الحالة'), scheduleStates, locale),
  ]
  const columns = tab === 'schedules' ? scheduleColumns : jobColumns
  const grid = register.grid(columns, columns.map(column => column.key))

  function refresh() {
    setRevision(value => value + 1)
    work.refresh()
    detail.refresh()
    scheduleDetail.refresh()
  }

  function selectTab(name: WorkshopTab, due = false) {
    setTab(name)
    jobs.resetFilters()
    schedules.resetFilters()
    setDueOnly(due)
    setJobId(undefined)
    setScheduleId(undefined)
  }

  function openJob(id: string) {
    setJobId(id)
    setScheduleId(undefined)
  }

  function afterSave(message: string, result?: JobDetail | Schedule) {
    setForm(undefined)
    setNotice(message)
    refresh()
    if (result && 'events' in result) {
      if (tab === 'schedules') selectTab('jobs')
      openJob(result.id)
    } else if (result) {
      selectTab('schedules')
      setScheduleId(result.id)
    }
  }

  const stateChoices = tab === 'schedules' ? scheduleStates : jobStates
  return <div className="tr-workspace wp-workspace">
    <Metrics entries={[
      { label: l('Open job cards', 'بطاقات العمل المفتوحة'), value: quantity(data.openJobs, locale) },
      { label: l('Preventive service due soon', 'صيانة وقائية قريبة'), value: quantity(data.dueServices, locale) },
      { label: l('Breakdowns this month', 'الأعطال هذا الشهر'), value: quantity(data.monthlyBreakdowns, locale) },
      { label: l('Active workshop bays', 'حارات الورشة النشطة'), value: quantity(data.activeBays, locale) },
    ]} />
    {work.error && <p className="tr-error" role="alert">{work.error}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
    <Block title={l('Workshop & Maintenance workbench', 'لوحة الورشة والصيانة')} className="fleet-workbench-register" actions={<>
      {canCreate && <>
        <button className="primary" type="button" disabled={!data.hasVehicles} onClick={() => setForm({ kind: 'job' })}>{l('+ Create job card', '+ إنشاء بطاقة عمل')}</button>
        <button className="secondary" type="button" disabled={!data.hasVehicles} onClick={() => setForm({ kind: 'schedule' })}>{l('+ Schedule preventive service', '+ جدولة صيانة وقائية')}</button>
        <button className="secondary" type="button" disabled={!data.hasVehicles} onClick={() => setForm({ kind: 'breakdown' })}>{l('+ Report breakdown', '+ الإبلاغ عن عطل')}</button>
      </>}
    </>}>
      {canCreate && !data.hasVehicles && <p className="tr-note">{l('Add a vehicle in this branch before opening work.', 'أضف مركبة في هذا الفرع قبل فتح أمر عمل.')}</p>}
      <nav className="wp-tabs" aria-label={l('Workshop worklists', 'قوائم عمل الورشة')}>
        <button type="button" className={tab === 'jobs' ? 'primary' : 'secondary'} aria-pressed={tab === 'jobs'} onClick={() => selectTab('jobs')}>{l('Job cards', 'بطاقات العمل')}</button>
        <button type="button" className={tab === 'schedules' ? 'primary' : 'secondary'} aria-pressed={tab === 'schedules'} onClick={() => selectTab('schedules')}>{l('Preventive schedules', 'جداول الصيانة الوقائية')}</button>
        <button type="button" className={tab === 'breakdowns' ? 'primary' : 'secondary'} aria-pressed={tab === 'breakdowns'} onClick={() => selectTab('breakdowns')}>{l('Breakdowns', 'الأعطال')}</button>
      </nav>
      <FleetFilters locale={locale} active={register.filtersActive || (tab === 'schedules' && dueOnly)}>
        <div className="tr-filters">
          <TextField title={l('Search workshop records', 'البحث في سجلات الورشة')} type="search" value={register.search} onChange={event => register.setSearch(event.target.value)} />
          <SelectField title={l('Status', 'الحالة')} value={register.status} onChange={event => register.setStatus(event.target.value)}>
            <option value="">{l('All statuses', 'جميع الحالات')}</option>
            {stateChoices.map(option => <option key={option.value} value={option.value}>{label(locale, option.en, option.ar)}</option>)}
          </SelectField>
          {tab === 'schedules' && <Checkbox name="dueOnly" title={l('Due soon', 'قريبة الاستحقاق')} checked={dueOnly}
            onChange={checked => { schedules.setPage(1); setDueOnly(checked) }} />}
          <button className="small-button" type="button" disabled={work.loading || register.loading} onClick={refresh}>{l('Refresh', 'تحديث')}</button>
        </div>
      </FleetFilters>
      <div className="table-wrap">
        <GridTable gridId={tab === 'schedules' ? 'service-schedules' : 'workshop-job-register'} key={tab === 'schedules' ? 'schedules' : 'jobs'}
          className="wp-table" remote={grid} aria-busy={register.loading || undefined}>
          <thead><tr>{columns.map(column => <th key={column.key} scope="col" data-grid-query={column.key}>{column.label}</th>)}<th></th></tr></thead>
          <tbody>{(register.error || !register.rows.length) ? <tr><td colSpan={columns.length + 1}>
            <WorkshopGridFeedback error={register.error} loading={register.loading} locale={locale} />
          </td></tr> : tab === 'schedules' ? schedules.rows.map(row => <tr key={row.id}>
          <td><strong>{row.code}</strong></td><td>{row.vehicleCode} · {row.vehicleName}</td><td>{nameOf(servicePackages, row.package, locale)}</td>
          <td>{displayWhen(row.dueDate, locale)}{row.dueOdometerKm != null && <small>{quantity(row.dueOdometerKm, locale)} km</small>}
            {row.status === 'SCHEDULED' && row.dueNow && <small className="wp-alert">{l('Due now', 'مستحقة الآن')}</small>}</td>
          <td>{nameOf(bays, row.bay, locale)}</td><td><State states={scheduleStates} value={row.status} locale={locale} /></td>
          <td><button type="button" className="small-button" onClick={() => { setScheduleId(row.id); setJobId(undefined) }}>{l('Open', 'فتح')}</button></td>
        </tr>) : jobs.rows.map(row => <tr key={row.id}>
          <td><strong>{row.code}</strong></td><td>{row.vehicleCode}<small>{row.vehicleName}</small></td>
          <td>{nameOf(categories, row.category, locale)}<small>{row.description}</small></td>
          <td>{nameOf(priorities, row.priority, locale)}<small>{displayWhen(row.targetDate, locale)}</small></td>
          <td>{row.reservedQuantity > 0 ? l('Reserved ', 'محجوز ') + quantity(row.reservedQuantity, locale) :
            row.partsCost > 0 ? money(row.partsCost) : l('No issues', 'لا توجد قطع مصروفة')}</td>
          <td><State states={jobStates} value={row.status} locale={locale} />
            {row.blocksDispatch && isOpen(row) && <small className="wp-alert">{l('Dispatch hold', 'إيقاف الإرسال')}</small>}</td>
          <td><button type="button" className="small-button" onClick={() => openJob(row.id)}>{l('Open', 'فتح')}</button></td>
        </tr>)}</tbody></GridTable>
      </div>
    </Block>
    {jobId && <EntryDrawer title={detail.data?.id === jobId ? detail.data.code + ' · ' + detail.data.vehicleCode
      : l('Job card', 'بطاقة العمل')} onClose={() => setJobId(undefined)} wide>
      {detail.data?.id === jobId
        ? <JobCard job={detail.data} base={base} locale={locale} currency={data.currency} revision={revision}
          canUpdate={canUpdate} canHistory={canHistory} setForm={setForm} />
        : <PageLoading label={l('Job card', 'بطاقة العمل')} error={detail.error} locale={locale} onRefresh={detail.refresh} />}
    </EntryDrawer>}
    {scheduleId && <EntryDrawer title={schedule ? schedule.code + ' · ' + nameOf(servicePackages, schedule.package, locale)
      : l('Service details', 'تفاصيل الخدمة')}
      onClose={() => setScheduleId(undefined)} wide>
    {!schedule ? <PageLoading label={l('Service details', 'تفاصيل الخدمة')} error={scheduleDetail.error} locale={locale}
      onRefresh={scheduleDetail.refresh} /> : <Block title={l('Service details', 'تفاصيل الخدمة')} actions={<>
      <RecordHistoryButton base={base} kind="WORKSHOP_SCHEDULE" id={schedule.id} locale={locale} enabled={canHistory} title={schedule.code} />
      {schedule.workOrderId && <button type="button" className="secondary" onClick={() => { selectTab('jobs'); openJob(schedule.workOrderId!) }}>{l('Open linked job', 'فتح العمل المرتبط')}</button>}
      {canUpdate && schedule.status === 'SCHEDULED' && <>
        <button type="button" className="primary" onClick={() => setForm({ kind: 'scheduleAction', schedule, action: 'CONVERT' })}>{l('Convert to job card', 'تحويل إلى بطاقة عمل')}</button>
        <button type="button" className="secondary" onClick={() => setForm({ kind: 'scheduleAction', schedule, action: 'CANCEL' })}>{l('Cancel schedule', 'إلغاء الجدول')}</button>
      </>}
    </>}>
      <Facts entries={[
        { label: l('Vehicle', 'المركبة'), value: schedule.vehicleCode + ' · ' + schedule.vehicleName },
        { label: l('Due date', 'تاريخ الاستحقاق'), value: displayWhen(schedule.dueDate, locale) },
        { label: l('Due odometer (km)', 'العداد عند الاستحقاق (كم)'), value: quantity(schedule.dueOdometerKm, locale) },
        { label: l('Current odometer (km)', 'قراءة العداد الحالية (كم)'), value: quantity(schedule.currentOdometerKm, locale) },
        { label: l('Days remaining', 'الأيام المتبقية'), value: quantity(schedule.daysRemaining, locale) },
        { label: l('Kilometres remaining', 'الكيلومترات المتبقية'), value: quantity(schedule.kmRemaining, locale) },
        { label: l('Workshop', 'الورشة'), value: schedule.workshop },
        { label: l('Bay', 'الحارة'), value: nameOf(bays, schedule.bay, locale) },
        { label: l('Linked job', 'العمل المرتبط'), value: schedule.jobCode },
        { label: l('Notes', 'الملاحظات'), value: schedule.notes },
      ]} />
    </Block>}
    </EntryDrawer>}
    {form && (needsOptions && !options.data ? <EntryDrawer title={l('Workshop & Maintenance', 'الورشة والصيانة')}
      onClose={() => setForm(undefined)}>
      <PageLoading label={l('Loading branch records…', 'جارٍ تحميل سجلات الفرع…')} error={options.error} locale={locale} onRefresh={options.refresh} />
    </EntryDrawer> : <WorkshopForm key={form.kind + ('action' in form ? form.action : '')}
      form={form} data={{ ...(options.data ?? noOptions), businessDate: data.businessDate }} base={base} locale={locale} close={() => setForm(undefined)}
      saved={(result) => afterSave(l('Workshop record saved.', 'تم حفظ سجل الورشة.'), result)} />)}
    <FleetWorkflow title={l('Connected lifecycle workflow', 'سير عمل دورة الحياة المتكاملة')}
      description={l('Capture a breakdown or scheduled service, open a job card, reserve or issue parts, then record repair and release the vehicle for dispatch.',
        'سجّل العطل أو الصيانة المجدولة، وافتح بطاقة عمل واحجز أو اصرف القطع، ثم سجّل الإصلاح وأعد المركبة للإرسال.')}
      insight={<Block title={l('Maintenance forecast', 'توقعات الصيانة')}>
        <p>{quantity(data.dueServices, locale)} {l('services are due now or within 7 days or 500 km.', 'خدمات مستحقة الآن أو خلال ٧ أيام أو ٥٠٠ كم.')}</p>
        <button className="secondary" type="button" onClick={() => { selectTab('schedules', true); window.scrollTo(0, 0) }}>
          {l('Review due services', 'مراجعة الخدمات المستحقة')}
        </button>
      </Block>} />
  </div>
}

function WorkshopGridFeedback({ error, loading, locale }: { error: string; loading: boolean; locale: WorkspaceProps['locale'] }) {
  if (error) return <p className="tr-error" role="alert">{error}</p>
  return <Empty locale={locale}>{loading ? label(locale, 'Loading branch records…', 'جارٍ تحميل سجلات الفرع…') : undefined}</Empty>
}

function JobCard({ job, base, locale, currency, revision, canUpdate, canHistory, setForm }: {
  job: JobDetail; base: string; locale: WorkspaceProps['locale']; currency: string; canUpdate: boolean; canHistory: boolean
  revision: number; setForm: (form: Form) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const money = (amount?: number | null) => moneyNumber(amount, currency, locale)
  const movements = useServerRegister<MovementRow>({
    endpoint: base + '/workshop/jobs/' + job.id + '/movements/register', locale, revision,
    filename: 'workshop-stock-movements.xlsx',
  })
  const columns: GridFilterColumn[] = [
    { key: 'part', label: l('Part', 'القطعة') },
    { key: 'movementType', label: l('Movement', 'الحركة') },
    { key: 'quantity', label: l('Quantity', 'الكمية'), kind: 'number' },
    { key: 'valueAmount', label: l('Cost / credit', 'التكلفة أو الخصم'), kind: 'number' },
    { key: 'store', label: l('Store / bin', 'المخزن والحاوية') },
  ]
  const actions: JobAction[] = job.status === 'OPEN' ? ['START'] : job.status === 'IN_PROGRESS' ? ['WAIT_FOR_PARTS', 'COMPLETE'] :
    job.status === 'WAITING_PARTS' ? ['RESUME'] : []
  if (isOpen(job)) {
    if (job.breakdownAt) actions.push('UPDATE_RECOVERY')
    actions.push('NOTE', 'CANCEL')
  }
  return <Block title={l('Job details', 'تفاصيل العمل')} text={job.description} actions={<>
    <State states={jobStates} value={job.status} locale={locale} />
    <RecordHistoryButton base={base} kind="WORKSHOP_JOB" id={job.id} locale={locale} enabled={canHistory} title={job.code} />
    <TransactionPrintButton base={base} type="JOB_CARD" id={job.id} locale={locale}
      caption={l('Print job card', 'طباعة بطاقة العمل')} reference={job.code} />
    {canUpdate && job.status === 'OPEN' && !job.breakdownAt &&
      <button type="button" className="secondary" onClick={() => setForm({ kind: 'job', job })}>{l('Edit job card', 'تعديل بطاقة العمل')}</button>}
    {canUpdate && actions.map(action => <button className={action === 'START' || action === 'COMPLETE' ? 'primary' : 'secondary'}
      type="button" key={action} onClick={() => setForm({ kind: 'jobAction', job, action })}>
      {nameOf(jobActions, action, locale)}</button>)}
  </>}>
    <Facts entries={[
      { label: l('Vehicle', 'المركبة'), value: job.vehicleCode + ' · ' + job.vehicleName },
      { label: l('Category / priority', 'الفئة والأولوية'), value: nameOf(categories, job.category, locale) + ' · ' + nameOf(priorities, job.priority, locale) },
      { label: l('Odometer at report (km)', 'قراءة العداد عند البلاغ (كم)'), value: quantity(job.odometerKm, locale) },
      { label: l('Reported by', 'بلّغ بواسطة'), value: job.reportedBy },
      { label: l('Workshop / mechanic', 'الورشة والفني'), value: [job.workshop, job.mechanic].filter(Boolean).join(' · ') || undefined },
      { label: l('Bay', 'الحارة'), value: nameOf(bays, job.bay, locale) },
      { label: l('Target completion', 'الانتهاء المستهدف'), value: displayWhen(job.targetDate, locale) },
      { label: l('Opened', 'تم الفتح'), value: displayWhen(job.openedAt, locale) },
      { label: l('Started', 'تم البدء'), value: displayWhen(job.startedAt, locale) },
      { label: l('Finished', 'تم الانتهاء'), value: displayWhen(job.finishedAt, locale) },
      { label: l('Downtime (minutes)', 'التوقف (بالدقائق)'), value: quantity(job.downtimeMinutes, locale) },
      { label: l('Dispatch hold', 'إيقاف الإرسال'), value: job.blocksDispatch && isOpen(job) ? l('Active', 'نشط') : l('Released / none', 'لا يوجد / مرفوع') },
      { label: l('Estimated labour / parts', 'العمالة والقطع المقدرة'), value: money(job.estimatedLabour) + ' / ' + money(job.estimatedParts) },
      { label: l('Actual labour / other', 'العمالة والتكاليف الأخرى الفعلية'), value: money(job.actualLabour) + ' / ' + money(job.actualOther) },
      { label: l('Net issued parts cost', 'صافي تكلفة القطع المصروفة'), value: money(job.partsCost) },
      { label: l('Reserved units', 'الوحدات المحجوزة'), value: quantity(job.reservedQuantity, locale) },
      { label: l('Notes', 'الملاحظات'), value: job.notes },
      { label: l('Completion / cancellation notes', 'ملاحظات الإكمال أو الإلغاء'), value: job.completionNote },
    ]} />
    {job.breakdownAt && <div className="wp-detail">
      <h3>{l('Breakdown and recovery', 'العطل والاسترداد')}</h3>
      <Facts entries={[
        { label: l('Breakdown time', 'وقت العطل'), value: displayWhen(job.breakdownAt, locale) },
        { label: l('Location', 'الموقع'), value: job.breakdownLocation },
        { label: l('Severity', 'الخطورة'), value: nameOf(severities, job.severity, locale) },
        { label: l('Driver / contact', 'السائق وجهة الاتصال'), value: [job.driverName, job.driverContact].filter(Boolean).join(' · ') || undefined },
        { label: l('Recovery required', 'الحاجة للاسترداد'), value: nameOf(recoveryOptions, job.recoveryRequired, locale) },
        { label: l('Replacement needed', 'الحاجة إلى بديل'), value: job.replacementNeeded ? l('Yes', 'نعم') : l('No', 'لا') },
        { label: l('Replacement candidate', 'المركبة البديلة المقترحة'), value: job.replacementVehicleCode },
        { label: l('Trip affected', 'الرحلة المتأثرة'), value: job.tripReference },
      ]} />
    </div>}
    <div className="wp-detail">
      <h3>{l('Workshop timeline', 'الجدول الزمني للورشة')}</h3>
      {job.events.length ? <ol className="wp-timeline">{job.events.map(event => <li key={event.id}>
        <strong>{nameOf(jobActions, event.action, locale)}</strong>
        <small>{displayWhen(event.occurredAt, locale)} · {event.actor}</small>
        {event.note && <p>{event.note}</p>}
      </li>)}</ol> : <Empty locale={locale} />}
    </div>
    <div className="wp-detail">
      <h3>{l('Linked stock movements', 'حركات المخزون المرتبطة')}</h3>
      <div className="table-wrap"><GridTable gridId="workshop-stock-movements" className="wp-table"
        remote={movements.grid(columns, columns.map(column => column.key))} aria-busy={movements.loading || undefined}>
      <thead><tr>{columns.map(column => <th key={column.key} scope="col" data-grid-query={column.key}>{column.label}</th>)}</tr></thead>
      <tbody>{(movements.error || !movements.rows.length) ? <tr><td colSpan={columns.length}>
        <WorkshopGridFeedback error={movements.error} loading={movements.loading} locale={locale} />
      </td></tr> : movements.rows.map(row => <tr key={row.id}>
        <td>{row.sku} · {row.partDescription}</td><td>{row.movementType.replaceAll('_', ' ')}</td><td>{quantity(row.quantity, locale)}</td>
        <td>{money(row.movementType === 'RETURN' ? -row.valueAmount : row.valueAmount)}</td><td>{row.storeName} · {row.bin}</td>
      </tr>)}</tbody></GridTable></div>
    </div>
  </Block>
}

function WorkshopForm({ form, data, base, locale, close, saved }: {
  form: Form; data: WorkshopOptions & { businessDate: string }; base: string; locale: WorkspaceProps['locale']; close: () => void;
  saved: (result?: JobDetail | Schedule) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const job = form.kind === 'job' || form.kind === 'jobAction' ? form.job : undefined
  const [vehicleId, setVehicleId] = useState(job?.vehicleId ?? '')
  const [tripId, setTripId] = useState('')
  const asset = data.vehicles.find(row => row.id === vehicleId)
  const trips = data.activeTrips.filter(row => row.vehicleId === vehicleId || row.trailerId === vehicleId)
  const trip = trips.find(row => row.id === tripId)
  const drivers = trip ? data.drivers.filter(row => row.id === trip.driverId || row.id === trip.helperId) : data.drivers
  const vehicleControl = job && form.kind === 'job' ? <>
    <input type="hidden" name="vehicleId" value={job.vehicleId} />
    <TextField title={l('Vehicle', 'المركبة')} value={job.vehicleCode + ' · ' + job.vehicleName} readOnly />
  </> : <SelectField searchable={locale} title={l('Vehicle', 'المركبة')} name="vehicleId" value={vehicleId} required
    onChange={event => { setVehicleId(event.currentTarget.value); setTripId('') }}>
    <option value="">{l('Select vehicle or trailer…', 'اختر مركبة أو مقطورة…')}</option>
    {data.vehicles.map(row => <option key={row.id} value={row.id}>{ref(row)}</option>)}
  </SelectField>
  const notes = <TextArea title={l('Reference / notes', 'المرجع والملاحظات')} name="notes" maxLength={2000} defaultValue={job?.notes ?? ''} />
  const bayChoice = <ChoiceField title={l('Reserve bay', 'حجز حارة')} name="bay" locale={locale} options={bays}
    placeholder={l('No bay yet', 'لم تخصص حارة بعد')} value={job?.bay} />

  async function save(fields: FormData) {
    if (form.kind === 'job') {
      const payload = {
        vehicleId: stringField(fields, 'vehicleId'), category: stringField(fields, 'category'),
        description: stringField(fields, 'description'), priority: stringField(fields, 'priority'), odometerKm: numeric(fields, 'odometer'),
        reportedBy: optional(fields, 'reportedBy'), workshop: optional(fields, 'workshop'), mechanic: optional(fields, 'mechanic'),
        bay: optional(fields, 'bay'), targetDate: optional(fields, 'targetDate'), estimatedLabour: numeric(fields, 'estimatedLabour'),
        estimatedParts: numeric(fields, 'estimatedParts'), blocksDispatch: truthy(fields, 'blocksDispatch') || form.job?.blocksDispatch === true,
        notes: optional(fields, 'notes'),
      }
      saved(await submit<JobDetail>(base + '/workshop/jobs' + (form.job ? '/' + form.job.id : ''), payload, form.job ? 'PUT' : 'POST'))
    } else if (form.kind === 'schedule') {
      saved(await submit<Schedule>(base + '/workshop/schedules', {
        vehicleId, servicePackage: stringField(fields, 'package'), dueDate: optional(fields, 'dueDate'),
        dueOdometerKm: numeric(fields, 'dueOdometer'), workshop: optional(fields, 'workshop'), bay: optional(fields, 'bay'), notes: optional(fields, 'notes'),
      }))
    } else if (form.kind === 'breakdown') {
      saved(await submit<JobDetail>(base + '/workshop/breakdowns', {
        vehicleId, breakdownAt: stringField(fields, 'breakdownAt'), location: stringField(fields, 'location'),
        description: stringField(fields, 'description'), severity: stringField(fields, 'severity'), driverId: optional(fields, 'driverId'),
        driverContact: optional(fields, 'driverContact'), recoveryRequired: stringField(fields, 'recovery'),
        replacementNeeded: truthy(fields, 'replacement'), tripId: optional(fields, 'tripId'),
        blocksDispatch: truthy(fields, 'blocksDispatch'), notes: optional(fields, 'notes'),
      }))
    } else if (form.kind === 'scheduleAction') {
      saved(await submit<Schedule>(base + '/workshop/schedules/' + form.schedule.id + '/actions', {
        action: form.action, note: optional(fields, 'note'),
      }))
    } else {
      saved(await submit<JobDetail>(base + '/workshop/jobs/' + form.job.id + '/actions', {
        action: form.action, note: optional(fields, 'note'), bay: optional(fields, 'bay'), mechanic: optional(fields, 'mechanic'),
        actualLabour: numeric(fields, 'actualLabour'), actualOther: numeric(fields, 'actualOther'),
        ...(form.action === 'UPDATE_RECOVERY' ? { recoveryRequired: stringField(fields, 'recovery'),
          replacementNeeded: truthy(fields, 'replacement'), replacementVehicleId: optional(fields, 'replacementVehicle') } : {}),
      }))
    }
  }

  if (form.kind === 'job') return <Editor title={form.job ? l('Edit job card', 'تعديل بطاقة العمل') : l('Create job card', 'إنشاء بطاقة عمل')} locale={locale} cancel={close} save={save}>
    {vehicleControl}
    <ChoiceField title={l('Work category', 'فئة العمل')} name="category" options={categories} locale={locale} required value={job?.category} />
    <TextArea title={l('Complaint / job description', 'الشكوى ووصف العمل')} name="description" wide={false} rows={2} maxLength={2000} required defaultValue={job?.description} />
    <ChoiceField title={l('Priority', 'الأولوية')} name="priority" options={priorities} locale={locale} required value={job?.priority ?? 'NORMAL'} />
    <TextField key={vehicleId} title={l('Odometer (km)', 'عداد المسافة (كم)')} name="odometer" type="number" min="0" step="1"
      defaultValue={job?.odometerKm ?? asset?.odometerKm ?? undefined} />
    <TextField title={l('Reported by', 'بلّغ بواسطة')} name="reportedBy" maxLength={180} defaultValue={job?.reportedBy} />
    <TextField title={l('Assigned workshop', 'الورشة المعيّنة')} name="workshop" maxLength={180} defaultValue={job?.workshop} />
    <TextField title={l('Assigned mechanic', 'الفني المعيّن')} name="mechanic" maxLength={180} defaultValue={job?.mechanic} />
    <TextField title={l('Target completion', 'موعد الانتهاء المستهدف')} name="targetDate" type="date" defaultValue={job?.targetDate} />
    {bayChoice}
    <TextField title={l('Estimated labour cost', 'تكلفة العمالة المقدرة')} name="estimatedLabour" type="number" min="0" step="0.01" defaultValue={job?.estimatedLabour ?? 0} />
    <TextField title={l('Estimated parts cost', 'تكلفة القطع المقدرة')} name="estimatedParts" type="number" min="0" step="0.01" defaultValue={job?.estimatedParts ?? 0} />
    <Checkbox title={l('Vehicle already off the road', 'المركبة متوقفة بالفعل')} name="blocksDispatch"
      defaultChecked={job?.blocksDispatch} disabled={job?.blocksDispatch} />
    {notes}
  </Editor>

  if (form.kind === 'schedule') return <Editor title={l('Schedule preventive service', 'جدولة صيانة وقائية')}
    text={l('Enter a due date, an odometer target, or both.', 'أدخل تاريخ الاستحقاق أو حد العداد أو كليهما.')} locale={locale} cancel={close} save={save}>
    {vehicleControl}
    <ChoiceField title={l('Service package', 'حزمة الخدمة')} name="package" options={servicePackages} locale={locale} required />
    <TextField title={l('Due by date', 'تاريخ الاستحقاق')} name="dueDate" type="date" />
    <TextField title={l('Due by odometer (km)', 'حد العداد (كم)')} name="dueOdometer" type="number" min="0" step="1" />
    <TextField title={l('Workshop', 'الورشة')} name="workshop" maxLength={180} />
    {bayChoice}
    {notes}
  </Editor>

  if (form.kind === 'breakdown') return <Editor title={l('Report breakdown', 'الإبلاغ عن عطل')} locale={locale} cancel={close} save={save}>
    {vehicleControl}
    <TextField title={l('Breakdown time', 'وقت العطل')} name="breakdownAt" type="datetime-local" required defaultValue={localMinute(data.businessDate)} />
    <TextField title={l('Location', 'الموقع')} name="location" required maxLength={240} />
    <TextArea title={l('Failure / symptoms', 'العطل والأعراض')} name="description" wide={false} rows={2} required maxLength={2000} />
    <ChoiceField title={l('Severity', 'الخطورة')} name="severity" options={severities} locale={locale} required />
    <SelectField searchable={locale} title={l('Trip affected', 'الرحلة المتأثرة')} name="tripId" value={tripId} onChange={event => setTripId(event.currentTarget.value)}>
      <option value="">{l('Select active trip…', 'اختر رحلة نشطة…')}</option>
      {trips.map(row => <option key={row.id} value={row.id}>{row.reference} · {row.vehicleCode}</option>)}
    </SelectField>
    <SelectField searchable={locale} title={l('Driver', 'السائق')} name="driverId" key={tripId}>
      <option value="">{l('Select driver…', 'اختر السائق…')}</option>
      {drivers.map(row => <option key={row.id} value={row.id}>{ref(row)}</option>)}
    </SelectField>
    <TextField title={l('Driver contact', 'جهة اتصال السائق')} name="driverContact" maxLength={180} />
    <ChoiceField title={l('Recovery required', 'الحاجة إلى الاسترداد')} name="recovery" options={recoveryOptions} locale={locale} value="ASSESS" required />
    <Checkbox title={l('Replacement vehicle needed', 'الحاجة إلى مركبة بديلة')} name="replacement" />
    <Checkbox title={l('Vehicle is off the road', 'المركبة متوقفة عن العمل')} name="blocksDispatch" />
    {notes}
  </Editor>

  if (form.kind === 'scheduleAction') return <Editor
    title={(form.action === 'CONVERT' ? l('Convert to job card', 'تحويل إلى بطاقة عمل') : l('Cancel schedule', 'إلغاء الجدول')) + ' · ' + form.schedule.code}
    locale={locale} cancel={close} save={save}>
    <TextArea title={l('Reason / note', 'السبب والملاحظة')} name="note" maxLength={2000} />
  </Editor>

  const actionJob = form.job
  const action = form.action
  return <Editor title={nameOf(jobActions, action, locale) + ' · ' + actionJob.code} locale={locale} cancel={close} save={save}>
    {action === 'START' && <>
      <TextField title={l('Assigned mechanic', 'الفني المعيّن')} name="mechanic" maxLength={180} defaultValue={actionJob.mechanic} />
      {bayChoice}
      <p className="tr-note tr-wide">{l('Starting workshop work places the vehicle on a dispatch hold until the job is finished.',
        'بدء أعمال الورشة يوقف إرسال المركبة حتى انتهاء العمل.')}</p>
    </>}
    {action === 'COMPLETE' && <>
      <TextField title={l('Actual labour cost', 'تكلفة العمالة الفعلية')} name="actualLabour" type="number" min="0" step="0.01" defaultValue="0" required />
      <TextField title={l('Other actual expenses', 'المصاريف الفعلية الأخرى')} name="actualOther" type="number" min="0" step="0.01" defaultValue="0" required />
      <p className="tr-note tr-wide">{l('Issues and returns already account for parts. Only enter other costs here.',
        'حركات الصرف والإرجاع تحتسب القطع بالفعل. أدخل تكاليف أخرى فقط.')}</p>
    </>}
    {action === 'UPDATE_RECOVERY' && <>
      <ChoiceField title={l('Recovery required', 'الحاجة إلى الاسترداد')} name="recovery" options={recoveryOptions} locale={locale} value={actionJob.recoveryRequired} required />
      <Checkbox title={l('Replacement vehicle needed', 'الحاجة إلى مركبة بديلة')} name="replacement" defaultChecked={actionJob.replacementNeeded} />
      <SelectField searchable={locale} title={l('Replacement candidate', 'البديل المقترح')} name="replacementVehicle" defaultValue={actionJob.replacementVehicleId ?? ''}>
        <option value="">{l('Choose later', 'اختر لاحقًا')}</option>
        {data.vehicles.filter(row => (row.id !== actionJob.vehicleId && row.availability === 'AVAILABLE') || row.id === actionJob.replacementVehicleId)
          .map(row => <option key={row.id} value={row.id}>{ref(row)}</option>)}
      </SelectField>
      <p className="tr-note tr-wide">{l('Recording a replacement candidate updates the recovery record. Confirm the trip assignment with dispatch.',
        'تسجيل البديل يحدّث سجل الاسترداد. أكّد تعيين الرحلة مع مسؤول الإرسال.')}</p>
    </>}
    <TextArea title={action === 'COMPLETE' ? l('Work performed and release notes', 'العمل المنفذ وملاحظات التسليم')
      : action === 'CANCEL' ? l('Cancellation reason', 'سبب الإلغاء') : l('Note', 'ملاحظة')}
      name="note" maxLength={2000} required={['COMPLETE', 'CANCEL', 'NOTE'].includes(action)} />
  </Editor>
}
