import { workspaceCurrency } from './regional'
import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { BulkExcelImport } from './bulk-excel-import'
import { billingWord } from './commercial-billing-model'
import { EntryDrawer } from './entry-drawer'
import { appText } from './app-locale'
import { words } from './master-data-catalog'
import { MasterPicker } from './master-data-picker'
import { TransportRegister, transportRegisterColumns } from './transport-orders'
import type { WorkspaceActions } from './transport-orders'
import { useServerRegister } from './server-register'
import { useTransportRead } from './transport-server-register'
import { ProjectEditor } from './transport-project-editor'
import { ProjectJobEditor } from './transport-project-job'
import { MaterialRegister } from './transport-project-lines'
import { ProjectProfitability } from './transport-project-profitability'
import type { ProjectFinanceLinks } from './transport-project-profitability'
import { choiceText, closedProjectStatuses, commissionLabels, consignorFields, consignorKeys, costCategories, costRateLabels, executionModes,
  projectDate, projectStatuses, projectTypes } from './transport-project-model'
import type { ProjectContainer, ProjectJob, ProjectJobSummary, ProjectLookups, ProjectRecord, ProjectSummary } from './transport-project-model'
import { documentLocale, body, choiceLabel, errorText, formattedNumber, label, money, textOf, units } from './transport-model'
import type { Locale, Order, Trip } from './transport-model'
import { Block, choices, Empty, Facts, Metrics, SelectField, Status, TextArea, TextField } from './transport-ui'
import './transport-projects.css'

type Props = WorkspaceActions & {
  branchName: string; timeZone: string; onOpenBilling?: (orderId: string) => void
  projectFinance?: ProjectFinanceLinks
}
type ProjectTab = 'projects' | 'jobs' | 'pnl'
type Drawer = 'project-create' | 'project-view' | 'project-edit' | 'project-reopen' | 'project-import' | 'job-create' | 'job-view' | 'job-edit'
type JobAction = 'START' | 'COMPLETE' | 'CANCEL'
const completedDelivery = new Set(['DELIVERED', 'CLOSED'])
type ProjectRow = Pick<ProjectSummary, 'id' | 'reference' | 'name' | 'projectType' | 'customerName' | 'bookingDate'
  | 'beCode' | 'blCode' | 'jobCount' | 'status'>
type JobRow = Pick<ProjectJobSummary, 'id' | 'reference' | 'projectId' | 'startAt' | 'containerNumber'
  | 'vehicleName' | 'deliveryOrderReference' | 'orderId' | 'orderReference' | 'tripId' | 'tripReference' | 'invoiceReference' | 'status'>
  & { quantity: number | null; totalCost: number | null }
type ContainerRow = Pick<ProjectContainer, 'id' | 'containerNumber' | 'sealNumber' | 'sizeFt' | 'containerType' | 'commodity'>
  & { assignedJobReference?: string | null }
type ProjectOverview = Omit<ProjectRecord, 'containers' | 'jobs'> & {
  hasAvailableContainer?: boolean
  containers?: ProjectContainer[]
}

export function ProjectsWorkspace({ base, locale, canCreate, canUpdate, onNavigate, branchName, timeZone,
  onOpenBilling, projectFinance }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const url = base.replace(/\/transport$/, '/projects')
  const [catalog, setCatalog] = useState<ProjectLookups>()
  const [project, setProject] = useState<ProjectOverview>()
  const [job, setJob] = useState<ProjectJob>()
  const [activeProjectId, setActiveProjectId] = useState('')
  const [activeJobId, setActiveJobId] = useState('')
  const [selectedTab, setTab] = useState<ProjectTab>('projects')
  const tab = selectedTab === 'pnl' && !projectFinance ? 'projects' : selectedTab
  const [drawer, setDrawer] = useState<Drawer>()
  const [revision, setRevision] = useState(0)
  const [customerId, setCustomerId] = useState('')
  const [catalogError, setCatalogError] = useState('')
  const [projectError, setProjectError] = useState('')
  const [jobError, setJobError] = useState('')
  const [notice, setNotice] = useState('')
  const currentProject = project?.id === activeProjectId ? project : undefined
  const currentJob = job?.id === activeJobId && job.projectId === activeProjectId ? job : undefined
  const refresh = () => setRevision(value => value + 1)
  const projects = useServerRegister<ProjectRow>({
    endpoint: tab === 'projects' ? url + '/register' : undefined, scope: { customerId },
    filename: 'projects.xlsx', locale, revision,
  })
  const jobs = useServerRegister<JobRow>({
    endpoint: tab === 'jobs' && activeProjectId ? `${url}/${activeProjectId}/jobs/register` : undefined,
    filename: 'project-jobs.xlsx', locale, revision,
  })
  const projectChoices = useServerRegister<ProjectRow>({
    endpoint: tab === 'projects' ? undefined : url + '/register', exportEndpoint: false, locale, revision,
  })
  const editingJob = drawer === 'job-create' || drawer === 'job-edit'
  const editingProject = drawer === 'project-edit'
  const editRecord = useTransportRead<ProjectRecord>((editingJob || editingProject) && activeProjectId
    ? `${url}/${activeProjectId}` : undefined, revision)
  const orderOptions = useTransportRead<Order[]>(editingJob ? `${base}/orders` : undefined, revision)
  const tripOptions = useTransportRead<Trip[]>(editingJob ? `${base}/trips` : undefined, revision)
  const linkedOrder = useTransportRead<Order>(currentJob?.orderId && !currentJob.tripId
    ? `${base}/orders/${currentJob.orderId}` : undefined, revision).data

  useEffect(() => {
    const abort = new AbortController()
    api<ProjectLookups>(url + '/lookups', { signal: abort.signal })
      .then(result => { if (!abort.signal.aborted) { setCatalog(result); setCatalogError('') } })
      .catch(error => { if (!abort.signal.aborted) setCatalogError(errorText(error, locale)) })
    return () => abort.abort()
  }, [url, locale, revision])

  useEffect(() => {
    if (!activeProjectId) return
    const abort = new AbortController()
    setProjectError('')
    api<ProjectOverview>(`${url}/${activeProjectId}/overview`, { signal: abort.signal })
      .then(record => { if (!abort.signal.aborted) setProject(record) })
      .catch(error => { if (!abort.signal.aborted) setProjectError(errorText(error, locale)) })
    return () => abort.abort()
  }, [url, activeProjectId, locale, revision])

  useEffect(() => {
    if (!activeProjectId || !activeJobId) return
    const abort = new AbortController()
    setJobError('')
    api<ProjectJob>(`${url}/${activeProjectId}/jobs/${activeJobId}`, { signal: abort.signal })
      .then(record => { if (!abort.signal.aborted) setJob(record) })
      .catch(error => { if (!abort.signal.aborted) setJobError(errorText(error, locale)) })
    return () => abort.abort()
  }, [url, activeProjectId, activeJobId, locale, revision])

  function changeTab(next: ProjectTab) {
    if (tab === next) return
    if (next === 'projects') projects.resetFilters()
    if (next === 'jobs') jobs.resetFilters()
    setTab(next)
  }

  function openProjectTab(id: string, view: 'jobs' | 'pnl') {
    changeTab(view)
    setActiveProjectId(id)
    setActiveJobId('')
    setDrawer(undefined)
  }

  function viewProject(id: string) {
    setActiveProjectId(id)
    setActiveJobId('')
    setDrawer('project-view')
  }

  function saveProject(record: ProjectRecord, message = l('Project saved.', 'تم حفظ المشروع.')) {
    setProject(record)
    setActiveProjectId(record.id)
    setDrawer('project-view')
    setNotice(message)
    refresh()
  }

  function viewJob(id: string) {
    setActiveJobId(id)
    setDrawer('job-view')
  }

  function saveJob(record: ProjectJob) {
    setJob(record)
    setActiveJobId(record.id)
    setDrawer('job-view')
    setNotice(l('Job saved.', 'تم حفظ المهمة.'))
    refresh()
  }

  if (!catalog) return <Block title={l('Projects & Jobs', 'المشروعات والمهام')}>
    {catalogError ? <>
      <p className="tr-error" role="alert">{catalogError}</p>
      <button type="button" className="small-button" onClick={refresh}>{l('Retry', 'إعادة المحاولة')}</button>
    </> : <p role="status">{l('Loading project records…', 'جارٍ تحميل سجلات المشروعات…')}</p>}
  </Block>

  const currency = catalog.currency || workspaceCurrency()
  const scopedLookups = { ...catalog, currency }
  const statuses = Object.fromEntries(projectStatuses.map(entry => [entry.value, 0]))
  const projectFields = transportRegisterColumns(locale, [
    ['reference', 'Project', 'المشروع'], ['projectType', 'Type', 'النوع'], ['customerName', 'Customer', 'العميل'],
    ['bookingDate', 'Booking date', 'تاريخ الحجز', 'date'], ['beCode', 'B/E', 'بيان الدخول'], ['blCode', 'B/L', 'بوليصة الشحن'],
    ['jobCount', 'Jobs', 'المهام', 'number'], ['status', 'Status', 'الحالة', 'choice'],
  ], statuses)
  const invoice: [string, string, string] = ['invoiceReference', 'Invoice', 'الفاتورة']
  const jobFields = transportRegisterColumns(locale, [
    ['reference', 'Job', 'المهمة'], ['startAt', 'Start time', 'وقت البدء', 'date'], ['containerNumber', 'Container', 'الحاوية'],
    ['vehicleName', 'Vehicle', 'المركبة'], ['deliveryOrderReference', 'Delivery order', 'أمر التسليم'],
    ['orderReference', 'Transport order', 'طلب النقل'], ['tripReference', 'Dispatch trip', 'رحلة الإرسال'],
    ...(onOpenBilling ? [invoice] : []),
    ['quantity', 'Quantity', 'الكمية', 'number'], ['totalCost', 'Cost', 'التكلفة', 'number'], ['status', 'Status', 'الحالة', 'choice'],
  ], statuses)
  const projectKeys = projectFields.map(column => column.key)
  const jobKeys = jobFields.map(column => column.key)
  const canChangeProject = canUpdate && !!currentProject && !closedProjectStatuses.has(currentProject.status)
  const canChangeJob = canChangeProject && !!currentJob && !closedProjectStatuses.has(currentJob.status)
  const tripId = currentJob?.tripId ?? linkedOrder?.tripId
  const tripReference = currentJob?.tripReference ?? linkedOrder?.tripReference
  const close = () => setDrawer(undefined)
  const startJob = () => { setActiveJobId(''); setDrawer('job-create') }
  const needsContainer = currentProject?.containerRequired && !(currentProject.hasAvailableContainer
    ?? currentProject.containers?.some(container => !container.assignedJobId))
  const searchLabel = tab === 'projects' ? l('Search projects', 'البحث في المشروعات') : l('Search jobs', 'البحث في المهام')
  const activeRegister = tab === 'projects' ? projects : jobs
  const pickProject = (id: string) => {
    setActiveProjectId(id)
    setActiveJobId('')
    jobs.resetFilters()
  }
  const projectPicker = <>
    <TextField title={appText(locale, 'Find a project', 'ابحث عن مشروع', 'Rechercher un projet')} type="search"
      value={projectChoices.search} onChange={event => projectChoices.setSearch(event.target.value)} />
    <SelectField searchable={locale} title={l('Project', 'المشروع')} value={activeProjectId} onChange={event => pickProject(event.target.value)}>
      <option value="">{l('Choose a project', 'اختر مشروعاً')}</option>
      {activeProjectId && !projectChoices.rows.some(item => item.id === activeProjectId)
        && <option value={activeProjectId}>{currentProject ? `${currentProject.reference} · ${currentProject.name}` : l('Loading project…', 'جارٍ تحميل المشروع…')}</option>}
      {projectChoices.rows.map(item => <option value={item.id} key={item.id}>{item.reference} · {item.name}</option>)}
    </SelectField>
    {projectChoices.error && <p className="tr-error" role="alert">{projectChoices.error}</p>}
    {(projectChoices.data?.total ?? 0) > projectChoices.rows.length && <p className="tr-note">
      {appText(locale, 'Search by project reference or name to narrow the list.', 'ابحث بمرجع المشروع أو اسمه لتضييق القائمة.',
        'Recherchez par référence ou par nom de projet pour affiner la liste.')}
    </p>}
  </>

  return <div className="projects-workspace">
    {tab === 'projects' && <details className="panel project-link-guide">
      <summary>{l('How projects, orders and jobs work together', 'كيف ترتبط المشاريع والطلبات والمهام')}</summary>
      <ol>
        <li><strong>{l('Set up the project', 'أنشئ المشروع')}</strong><p>{l('Choose the customer and set shared terms, materials and planned quantities.',
          'اختر العميل وحدد الشروط والمواد والكميات المخططة للمشروع.')}</p></li>
        <li><strong>{l('Book the transport order', 'احجز طلب النقل')}</strong><p>{l('Enter the shipment, pickup, delivery and cargo in Orders.',
          'أدخل الشحنة ومواقع الاستلام والتسليم والبضاعة في الطلبات.')}</p></li>
        <li><strong>{l('Link, complete and bill the job', 'اربط المهمة وأكملها وفوترها')}</strong><p>{l('Link the order to the job, dispatch the trip and record proof of delivery. Complete the job to bill it while the project is open.',
          'اربط الطلب بالمهمة، وأرسل الرحلة وسجّل إثبات التسليم. أكمل المهمة لفوترتها أثناء بقاء المشروع مفتوحاً.')}</p></li>
      </ol>
    </details>}
    <nav className="tr-steps" aria-label={l('Project setup workspaces', 'مساحات إعداد المشروعات')}>
      <button type="button" className="small-button" aria-current={tab === 'projects' ? 'page' : undefined}
        onClick={() => changeTab('projects')}>{l('Projects', 'المشروعات')}</button>
      <button type="button" className="small-button" aria-current={tab === 'jobs' ? 'page' : undefined}
        onClick={() => changeTab('jobs')}>{l('Jobs', 'المهام')}</button>
      {projectFinance && <button type="button" className="small-button" aria-current={tab === 'pnl' ? 'page' : undefined}
        onClick={() => changeTab('pnl')}>{l('P&L', 'الربح والخسارة')}</button>}
    </nav>
    {notice && <p className="tr-success" role="status">{notice}</p>}
    {catalogError && <p className="tr-error" role="alert">{catalogError}</p>}
    {tab === 'pnl' && projectFinance ? <>
      <div className="panel project-pnl-selection">
        {projectPicker}
      </div>
      {activeProjectId && <ProjectProfitability key={activeProjectId} url={url + '/' + activeProjectId + '/profitability'}
        locale={locale} links={projectFinance} />}
    </> : <Block title={tab === 'projects' ? l('Project register', 'سجل المشروعات') : l('Job register', 'سجل المهام')}
      actions={<>
        {canCreate && tab === 'projects' && <button type="button" className="secondary" onClick={() => setDrawer('project-import')}>{l('Upload Excel', 'رفع Excel')}</button>}
        {canCreate && tab === 'projects' && <button type="button" className="primary" onClick={() => setDrawer('project-create')}>{l('New project', 'مشروع جديد')}</button>}
        {canCreate && tab === 'jobs' && <button type="button" className="primary" disabled={!currentProject || !!needsContainer
          || closedProjectStatuses.has(currentProject.status)} onClick={startJob}>{l('New job', 'مهمة جديدة')}</button>}
        <button type="button" className="small-button" onClick={refresh}>{l('Refresh', 'تحديث')}</button>
      </>}>
      <div className="project-register-filters">
        <TextField title={searchLabel} type="search" value={activeRegister.search} onChange={event => activeRegister.setSearch(event.target.value)} />
        {tab === 'projects' ? <MasterPicker title={l('Customer', 'العميل')} locale={locale} items={catalog.customers}
          value={customerId} onChange={value => { projects.setPage(1); setCustomerId(value) }} empty={l('All customers', 'كل العملاء')} />
          : projectPicker}
        <SelectField title={l('Status', 'الحالة')} value={activeRegister.status} onChange={event => activeRegister.setStatus(event.target.value)}>
          <option value="">{l('All statuses', 'كل الحالات')}</option>
          {choices(projectStatuses, locale)}
          {tab === 'jobs' && onOpenBilling && <option value="INVOICED">{l('Has invoice record', 'مرتبط بفاتورة')}</option>}
        </SelectField>
      </div>
      {tab === 'projects' ? <TransportRegister gridId="project-register" locale={locale} rows={projects.rows}
        columns={projectFields.map(column => column.label)} columnQueryKeys={projectKeys}
        remote={projects.grid(projectFields, projectKeys)} error={projects.error}
        empty={l('No projects match.', 'لا توجد مشروعات مطابقة.')}
        row={item => <tr key={item.id}>
          <td><button type="button" className="text-button" onClick={() => viewProject(item.id)}><bdi>{item.reference}</bdi></button>
            <small className="tr-secondary">{item.name}</small></td>
          <td>{choiceLabel(projectTypes, item.projectType, locale)}</td><td>{item.customerName}</td>
          <td data-grid-value={item.bookingDate}>{projectDate(item.bookingDate, locale)}</td>
          <td><bdi>{item.beCode || '—'}</bdi></td><td><bdi>{item.blCode || '—'}</bdi></td>
          <td data-grid-value={item.jobCount}><button type="button" className="small-button" onClick={() => openProjectTab(item.id, 'jobs')}
            aria-label={`${l('View jobs', 'عرض المهام')} · ${item.reference}`}>
            {l('View jobs', 'عرض المهام')} <span>({formattedNumber(item.jobCount, locale)})</span>
          </button></td><td><ProjectStatus locale={locale} status={item.status} /></td>
        </tr>} /> : <>
        {projectError && <p className="tr-error" role="alert">{projectError}</p>}
        {activeProjectId && !currentProject && !projectError && <p role="status">{l('Loading project jobs…', 'جارٍ تحميل مهام المشروع…')}</p>}
        {!activeProjectId && <Empty locale={locale}>{l('Choose a project to view its jobs.', 'اختر مشروعاً لعرض مهامه.')}</Empty>}
        {currentProject && <>
          <div className="project-job-context">
            <bdi>{currentProject.reference}</bdi><span>{currentProject.customerName}</span><ProjectStatus locale={locale} status={currentProject.status} />
            <button type="button" className="small-button" onClick={() => viewProject(currentProject.id)}>{l('View project', 'عرض المشروع')}</button>
          </div>
          <QuantityMetrics project={currentProject} locale={locale} />
          {needsContainer && !closedProjectStatuses.has(currentProject.status) && <p className="tr-note">{l('Add an available container to the project manifest before creating a job.',
            'أضف حاوية متاحة إلى بيان المشروع قبل إنشاء مهمة.')}</p>}
          <TransportRegister gridId="project-jobs" registerKey={activeProjectId} locale={locale} rows={jobs.rows}
            columns={jobFields.map(column => column.label)} columnQueryKeys={jobKeys}
            remote={jobs.grid(jobFields, jobKeys)} error={jobs.error}
            empty={l('No jobs match.', 'لا توجد مهام مطابقة.')}
            row={item => <tr key={item.id}>
              <td><button type="button" className="text-button" onClick={() => viewJob(item.id)}><bdi>{item.reference}</bdi></button></td>
              <td data-grid-value={item.startAt}>{projectDate(item.startAt, locale, true)}</td>
              <td><bdi>{item.containerNumber ?? '—'}</bdi></td>
              <td>{item.vehicleName ?? '—'}</td>
              <td><bdi>{item.deliveryOrderReference ?? '—'}</bdi></td>
              <td>{item.orderId && item.orderReference ? <button type="button" className="text-button"
                onClick={() => onNavigate('orders', item.orderId ?? undefined)}><bdi>{item.orderReference}</bdi></button> : '—'}</td>
              <td>{item.tripId && item.tripReference ? <button type="button" className="text-button"
                onClick={() => onNavigate('trips', item.tripId ?? undefined)}><bdi>{item.tripReference}</bdi></button> : '—'}</td>
              {onOpenBilling && <td><bdi>{item.invoiceReference ?? '—'}</bdi></td>}
              <td>{formattedNumber(item.quantity, locale)}</td><td>{money(item.totalCost, locale, currency)}</td>
              <td><ProjectStatus locale={locale} status={item.status} /></td>
            </tr>} />
        </>}
      </>}
    </Block>}
    {drawer === 'project-import' && canCreate && <BulkExcelImport base={url + '/import/excel'} locale={locale}
      title={l('Upload projects from Excel', 'رفع المشروعات من Excel')}
      description={l('Import scheduled projects, materials and container manifests for the selected branch.',
        'استورد المشروعات المجدولة والمواد وبيانات الحاويات للفرع المحدد.')}
      onClose={close} onImported={refresh} />}
    {drawer === 'project-view' && <EntryDrawer title={currentProject?.reference ?? l('Project details', 'تفاصيل المشروع')}
      description={currentProject?.name} wide onClose={close}>
      {currentProject ? <ProjectDetails project={currentProject} base={url} revision={revision} lookups={scopedLookups} locale={locale}
        onManage={() => openProjectTab(currentProject.id, 'jobs')}
        onProfitability={projectFinance ? () => openProjectTab(currentProject.id, 'pnl') : undefined}
        onEdit={canChangeProject ? () => setDrawer('project-edit') : undefined}
        onReopen={canUpdate && currentProject.status === 'COMPLETED' ? () => setDrawer('project-reopen') : undefined} />
        : projectError ? <p className="tr-error" role="alert">{projectError}</p>
          : <p role="status">{l('Loading project…', 'جارٍ تحميل المشروع…')}</p>}
    </EntryDrawer>}
    {(drawer === 'project-create' || (editingProject && editRecord.data)) && <ProjectEditor key={editingProject ? activeProjectId : 'new'}
      base={url} locale={locale} branchName={branchName} timeZone={timeZone} lookups={scopedLookups} project={editingProject ? editRecord.data : undefined}
      onSaved={saveProject} onCancel={close} />}
    {drawer === 'project-reopen' && currentProject && canUpdate && <ReopenProject
      key={currentProject.id} base={url} project={currentProject} locale={locale}
      onReopened={record => saveProject(record, l('Project reopened.', 'تمت إعادة فتح المشروع.'))}
      onCancel={() => setDrawer('project-view')} />}
    {drawer === 'job-view' && <EntryDrawer title={currentJob?.reference ?? l('Job details', 'تفاصيل المهمة')}
      description={currentProject?.name} wide onClose={close}>
      {currentJob && currentProject ? <JobDetails key={currentJob.id} job={currentJob} project={currentProject} base={url}
        locale={locale} lookups={scopedLookups} canUpdate={canChangeJob} tripReference={tripReference}
        onSaved={saveJob} onEdit={() => setDrawer('job-edit')}
        onOrder={currentJob.orderId ? () => onNavigate('orders', currentJob.orderId ?? undefined) : undefined}
        onTrack={currentJob.orderId ? () => onNavigate('tracking', currentJob.orderId ?? undefined) : undefined}
        onTrip={tripId ? () => onNavigate('trips', tripId) : undefined} onOpenBilling={onOpenBilling} />
        : jobError ? <p className="tr-error" role="alert">{jobError}</p>
          : <p role="status">{l('Loading job…', 'جارٍ تحميل المهمة…')}</p>}
    </EntryDrawer>}
    {editingJob && editRecord.data && orderOptions.data && tripOptions.data && (drawer === 'job-create' || currentJob) && <ProjectJobEditor
      key={drawer === 'job-edit' ? currentJob?.id : 'job-new'} base={url} locale={locale} timeZone={timeZone} lookups={scopedLookups}
      project={editRecord.data} job={drawer === 'job-edit' ? currentJob : undefined}
      orders={orderOptions.data} trips={tripOptions.data} onSaved={saveJob} onCancel={close} />}
    {((editingProject && !editRecord.data) || (editingJob && (!editRecord.data || !orderOptions.data || !tripOptions.data))) &&
      <EntryDrawer title={l('Load editing details', 'تحميل تفاصيل التحرير')} onClose={close}>
        {editRecord.failure || orderOptions.failure || tripOptions.failure
          ? <p className="tr-error" role="alert">{errorText(editRecord.failure || orderOptions.failure || tripOptions.failure, locale)}</p>
          : <p role="status">{l('Loading project records…', 'جارٍ تحميل سجلات المشروعات…')}</p>}
      </EntryDrawer>}
  </div>
}

function ProjectStatus({ locale, status }: { locale: Locale; status: string }) {
  return <span className="tr-status project-status" data-project-status={status}>{choiceLabel(projectStatuses, status, locale)}</span>
}

function QuantityMetrics({ project, locale }: { project: ProjectSummary; locale: Locale }) {
  const unit = choiceLabel(units, project.unit, locale)
  return <Metrics entries={[
    { label: label(locale, 'Total quantity', 'إجمالي الكمية'), value: `${formattedNumber(project.totalQuantity, locale)} ${unit}` },
    { label: label(locale, 'Completed quantity', 'الكمية المكتملة'), value: `${formattedNumber(project.completedQuantity, locale)} ${unit}` },
    { label: label(locale, 'Remaining quantity', 'الكمية المتبقية'), value: `${formattedNumber(project.remainingQuantity, locale)} ${unit}` },
  ]} />
}

function ReopenProject({ base, project, locale, onReopened, onCancel }: {
  base: string; project: ProjectSummary; locale: Locale
  onReopened: (project: ProjectRecord) => void; onCancel: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [busy, setBusy] = useState(false)
  const [failure, setFailure] = useState('')
  const title = l('Reopen project', 'إعادة فتح المشروع')

  async function reopen(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const reason = textOf(new FormData(event.currentTarget), 'reason')
    if (!reason) {
      setFailure(l('Enter a reason for reopening this project.', 'أدخل سبب إعادة فتح المشروع.'))
      return
    }
    setBusy(true)
    setFailure('')
    try {
      const record = await api<ProjectRecord>(`${base}/${project.id}/actions`,
        body('POST', { action: 'REOPEN', version: project.version, reason }))
      onReopened(record)
    } catch (error) {
      setFailure(errorText(error, locale))
    } finally { setBusy(false) }
  }

  return <EntryDrawer title={title} description={project.reference} busy={busy} onClose={onCancel}>
    <form onSubmit={reopen}>
      <p className="tr-note">{l('Reopen the project to continue work. The reason will be recorded in its history.',
        'أعد فتح المشروع لمواصلة العمل. سيُسجَّل السبب في سجل المشروع.')}</p>
      <TextArea title={l('Reason for reopening', 'سبب إعادة الفتح')} name="reason" maxLength={500} rows={4} required disabled={busy} />
      {failure && <p className="tr-error" role="alert">{failure}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{busy ? l('Reopening…', 'جارٍ إعادة الفتح…') : title}</button>
      </div>
    </form>
  </EntryDrawer>
}

function ProjectDetails({ project, base, revision, lookups, locale, onManage, onEdit, onReopen, onProfitability }: {
  project: ProjectOverview; base: string; revision: number; lookups: ProjectLookups; locale: Locale; onManage: () => void; onEdit?: () => void; onReopen?: () => void
  onProfitability?: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const manifest = useServerRegister<ContainerRow>({
    endpoint: `${base}/${project.id}/containers/register`, filename: 'project-containers.xlsx', revision, locale,
  })
  const columns = transportRegisterColumns(locale, [
    ['containerNumber', 'Container', 'الحاوية'], ['sealNumber', 'Seal', 'الختم'], ['sizeFt', 'Size (ft)', 'المقاس (قدم)', 'number'],
    ['containerType', 'Type', 'النوع'], ['commodity', 'Commodity', 'البضاعة'], ['assignedJobReference', 'Assigned job', 'المهمة المخصصة'],
  ])
  const keys = columns.map(column => column.key)
  return <div className="project-details">
    <div className="tr-actions project-line-actions">
      <ProjectStatus locale={locale} status={project.status} />
      <button type="button" className="secondary" onClick={onManage}>{l('Manage jobs', 'إدارة المهام')}</button>
      {onProfitability && <button type="button" className="secondary" onClick={onProfitability}>{l('View P&L', 'عرض الربح والخسارة')}</button>}
      {onEdit && <button type="button" className="primary" onClick={onEdit}>{l('Edit project', 'تعديل المشروع')}</button>}
      {onReopen && <button type="button" className="primary" onClick={onReopen}>{l('Reopen project', 'إعادة فتح المشروع')}</button>}
    </div>
    <QuantityMetrics project={project} locale={locale} />
    <Block title={l('Project details', 'تفاصيل المشروع')}>
      <Facts entries={[
        { label: l('Customer', 'العميل'), value: project.customerName },
        { label: l('Project type', 'نوع المشروع'), value: choiceLabel(projectTypes, project.projectType, locale) },
        { label: l('Booking date', 'تاريخ الحجز'), value: projectDate(project.bookingDate, locale) },
        { label: l('Start date', 'تاريخ البدء'), value: projectDate(project.startDate, locale) },
        { label: l('End date', 'تاريخ الانتهاء'), value: projectDate(project.endDate, locale) },
        { label: l('Quotation reference', 'مرجع عرض السعر'), value: project.quotationReference },
        { label: l('Customer contract', 'عقد العميل'), value: choiceText(lookups.contracts.find(item => item.id === project.contractId), locale) },
        { label: l('Department', 'القسم'), value: project.department },
        { label: l('Salesperson', 'مسؤول المبيعات'), value: project.salesperson },
        { label: l('Weight (tonnes)', 'الوزن (طن)'), value: formattedNumber(project.weightTonnes, locale) },
        { label: l('Bill of entry (B/E)', 'بيان الدخول'), value: project.beCode },
        { label: l('Bill of lading (B/L)', 'بوليصة الشحن'), value: project.blCode },
        { label: l('Vessel', 'السفينة'), value: project.vessel },
        { label: l('Voyage', 'الرحلة البحرية'), value: project.voyage },
        { label: l('Vessel berthing date', 'تاريخ رسو السفينة'), value: projectDate(project.berthingDate, locale) },
        { label: l('Demurrage-free days', 'الأيام المعفاة من رسوم التأخير'), value: formattedNumber(project.demurrageFreeDays, locale) },
      ]} />
    </Block>
    {project.consignor && <Block title={l('Consignor', 'المرسل')}><Facts entries={consignorKeys.filter(key => project.consignor?.[key])
      .map(key => ({ label: words(locale, consignorFields[key]), value: project.consignor?.[key] }))} /></Block>}
    <Block title={l('Materials and charges', 'المواد والرسوم')}>
      <MaterialRegister gridId="project-materials" materials={project.materials ?? []} lanes={lookups.lanes} currency={lookups.currency} locale={locale} />
    </Block>
    <Block title={l('Container manifest', 'بيان الحاويات')}>
      <TransportRegister gridId="project-containers" locale={locale} rows={manifest.rows}
        columns={columns.map(column => column.label)} columnQueryKeys={keys} remote={manifest.grid(columns, keys)} error={manifest.error}
        empty={manifest.filtersActive ? l('No containers match.', 'لا توجد حاويات مطابقة.') : l('The manifest is empty.', 'بيان الحاويات فارغ.')}
        row={container => <tr key={container.id ?? container.containerNumber}><td><bdi>{container.containerNumber}</bdi></td>
          <td><bdi>{container.sealNumber || '—'}</bdi></td><td>{formattedNumber(container.sizeFt, locale)}</td>
          <td>{container.containerType || '—'}</td><td>{container.commodity || '—'}</td>
          <td><bdi>{container.assignedJobReference ?? '—'}</bdi></td>
        </tr>} />
    </Block>
  </div>
}

type JobBilling = { eligible: boolean; reason: 'JOB_NOT_COMPLETED' | 'PROJECT_CANCELLED' | 'ORDER_NOT_LINKED' | 'ORDER_ALREADY_RESERVED' | 'POD_REQUIRED' | 'READY' }

function JobDetails({ base, job, project, locale, lookups, canUpdate, tripReference, onSaved, onEdit, onOrder, onTrack, onTrip, onOpenBilling }: {
  base: string; job: ProjectJob; project: ProjectOverview; locale: Locale; lookups: ProjectLookups; canUpdate: boolean
  tripReference?: string | null
  onSaved: (job: ProjectJob) => void; onEdit: () => void; onOrder?: () => void; onTrack?: () => void; onTrip?: () => void
  onOpenBilling?: (orderId: string) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [busy, setBusy] = useState(false)
  const [failure, setFailure] = useState('')
  const [cancelPrompt, setCancelPrompt] = useState(false)
  const [billing, setBilling] = useState<JobBilling>()
  const currency = lookups.currency
  const names = (rows: typeof lookups.locations, id?: string | null) => choiceText(rows.find(item => item.id === id), locale)
  const price = (value?: number) => money(value, locale, currency)
  const { orderId } = job
  const orderDelivered = completedDelivery.has(job.orderStatus ?? '')
  const canComplete = orderDelivered && (!job.tripId || completedDelivery.has(job.tripStatus ?? ''))
  const canViewBilling = !!onOpenBilling
  const billingNotes: Record<JobBilling['reason'], string> = {
    JOB_NOT_COMPLETED: l('Complete the job before billing.', 'أكمل المهمة قبل الفوترة.'),
    PROJECT_CANCELLED: l('This project was cancelled.', 'تم إلغاء هذا المشروع.'),
    ORDER_NOT_LINKED: l('Link a transport order before billing.', 'اربط طلب النقل قبل الفوترة.'),
    ORDER_ALREADY_RESERVED: l('Already assigned to an invoice.', 'مرتبط بفاتورة بالفعل.'),
    POD_REQUIRED: l('Record usable proof of delivery before billing.', 'سجّل إثبات تسليم صالحاً قبل الفوترة.'),
    READY: l('Ready for billing.', 'جاهز للفوترة.'),
  }
  const billingNote = (billing && billingNotes[billing.reason]) || l('Pending billing', 'بانتظار الفوترة')

  useEffect(() => {
    setBilling(undefined)
    if (!canViewBilling || job.status !== 'COMPLETED') return
    const abort = new AbortController()
    api<JobBilling>(`${base}/${job.projectId}/jobs/${job.id}/billing`, { signal: abort.signal })
      .then(value => { if (!abort.signal.aborted) setBilling(value) })
      .catch(() => {})
    return () => abort.abort()
  }, [base, canViewBilling, job.id, job.projectId, job.status, job.version, project.version])
  async function changeStatus(action: JobAction) {
    if (busy) return
    setBusy(true)
    setFailure('')
    try {
      const updated = await api<ProjectJob>(`${base}/${job.projectId}/jobs/${job.id}/actions`, body('POST', { version: job.version, action }))
      setCancelPrompt(false)
      onSaved(updated)
    } catch (error) { setFailure(errorText(error, locale)) }
    finally { setBusy(false) }
  }
  return <div className="project-details" aria-busy={busy}>
    <div className="tr-actions project-line-actions">
      <ProjectStatus locale={locale} status={job.status} />
      <a className="small-button" href={`${base}/${job.projectId}/jobs/${job.id}/pdf?locale=${documentLocale(locale)}`}>
        {l('Job sheet PDF', 'ملف ورقة المهمة')}
      </a>
      {job.deliveryOrderReference && job.status !== 'CANCELLED' && <a className="small-button"
        href={`${base}/${job.projectId}/jobs/${job.id}/pdf?locale=${documentLocale(locale)}&layout=delivery-order`}>
        {l('Delivery order PDF', 'ملف أمر التسليم')}
      </a>}
      {canUpdate && <>
        <button type="button" className="secondary" disabled={busy} onClick={onEdit}>{l('Edit job', 'تعديل المهمة')}</button>
        {job.status === 'SCHEDULED' && <button type="button" className="primary" disabled={busy} onClick={() => void changeStatus('START')}>{l('Start job', 'بدء المهمة')}</button>}
        {job.status === 'IN_PROGRESS' && <button type="button" className="primary" disabled={busy || !canComplete}
          onClick={() => void changeStatus('COMPLETE')}>{l('Complete job', 'إكمال المهمة')}</button>}
        {!orderDelivered && <button type="button" className="secondary" disabled={busy} onClick={() => setCancelPrompt(true)}>{l('Cancel job', 'إلغاء المهمة')}</button>}
      </>}
    </div>
    {cancelPrompt && <div className="project-cancel-prompt">
      <p>{job.containerId ? l('Cancel this job and release its manifest container?', 'هل تريد إلغاء هذه المهمة وإتاحة حاويتها في البيان؟')
        : l('Cancel this job?', 'هل تريد إلغاء هذه المهمة؟')}</p>
      <div className="tr-actions project-line-actions">
        <button type="button" className="secondary" disabled={busy} onClick={() => setCancelPrompt(false)}>{l('Keep job', 'الإبقاء على المهمة')}</button>
        <button type="button" className="primary" disabled={busy} onClick={() => void changeStatus('CANCEL')}>{l('Confirm cancellation', 'تأكيد الإلغاء')}</button>
      </div>
    </div>}
    {failure && <p className="tr-error" role="alert">{failure}</p>}
    {canUpdate && job.status === 'IN_PROGRESS' && !canComplete && <p className="tr-note">
      {job.orderId ? l('Record delivery in Tracking & POD before completing this job.', 'سجّل التسليم في التتبع وإثبات التسليم قبل إكمال المهمة.')
        : l('Edit this job to link the customer’s transport order before completing it.', 'عدّل هذه المهمة لربط طلب نقل العميل قبل إكمالها.')}
    </p>}
    <Block title={l('Linked records', 'السجلات المرتبطة')}>
      <dl className="project-record-links">
        <div><dt>{l('Project', 'المشروع')}</dt><dd><bdi>{project.reference}</bdi> · {project.name}</dd></div>
        <div><dt>{l('Transport order', 'طلب النقل')}</dt><dd>
          {onOrder ? <button type="button" className="text-button" onClick={onOrder}><bdi>{job.orderReference}</bdi></button>
            : l('No order linked', 'لا يوجد طلب مرتبط')}
          {job.orderStatus && <Status value={job.orderStatus} locale={locale} />}
        </dd>{onTrack && <button type="button" className="small-button" onClick={onTrack}>{l('Tracking & POD', 'التتبع وإثبات التسليم')}</button>}</div>
        <div><dt>{l('Dispatch trip', 'رحلة الإرسال')}</dt><dd>
          {onTrip ? <button type="button" className="text-button" onClick={onTrip}><bdi>{tripReference}</bdi></button>
            : l('No trip linked', 'لا توجد رحلة مرتبطة')}
          {job.tripStatus && <Status value={job.tripStatus} locale={locale} />}
        </dd></div>
        {canViewBilling && <div><dt>{l('Invoice', 'الفاتورة')}</dt><dd>
          {job.invoiceReference ? <><bdi>{job.invoiceReference}</bdi>
            {job.invoiceStatus && <span>{billingWord(job.invoiceStatus, locale)}</span>}</>
            : billingNote}
        </dd>{billing?.eligible && orderId && onOpenBilling && !job.invoiceReference && <button type="button" className="small-button"
          onClick={() => onOpenBilling(orderId)}>{l('Review billing', 'مراجعة الفوترة')}</button>}</div>}
      </dl>
    </Block>
    <Metrics entries={[
      { label: l('Estimated revenue', 'الإيراد المقدر'), value: price(job.totals.sellingTotal) },
      { label: l('Estimated cost', 'التكلفة المقدرة'), value: price(job.totals.totalCost) },
      { label: l('Estimated margin', 'الهامش المقدر'), value: price(job.totals.profit) },
    ]} />
    <Block title={l('Job details', 'تفاصيل المهمة')}>
      <Facts entries={[
        { label: l('Customer', 'العميل'), value: job.customerName },
        { label: l('Delivery order reference', 'مرجع أمر التسليم'), value: job.deliveryOrderReference },
        { label: l('Container', 'الحاوية'), value: job.containerNumber },
        { label: l('Consignee', 'المرسل إليه'), value: names(lookups.consignees, job.consigneeId) },
        { label: l('Start time', 'وقت البدء'), value: projectDate(job.startAt, locale, true) },
        { label: l('End time', 'وقت الانتهاء'), value: projectDate(job.endAt, locale, true) },
        { label: l('Execution mode', 'طريقة التنفيذ'), value: choiceLabel(executionModes, job.executionMode, locale) },
        { label: l('Vehicle', 'المركبة'), value: names(lookups.vehicles, job.vehicleId) },
        { label: l('Trailer', 'المقطورة'), value: names(lookups.trailers, job.trailerId) },
        { label: l('Driver', 'السائق'), value: names(lookups.drivers, job.driverId) },
        { label: l('Helper', 'المساعد'), value: names(lookups.drivers, job.helperId) },
        { label: l('Remarks', 'ملاحظات'), value: job.remarks },
      ]} />
    </Block>
    <Block title={l('Stop sequence', 'تسلسل المحطات')}>
      <ol className="project-stop-view">
        {(job.originName || job.originId) && <li>{names(lookups.locations, job.originId) ?? job.originName}</li>}
        {(job.stopovers ?? []).map((stop, index) => <li key={index}>{names(lookups.locations, stop.locationId)}{stop.notes && <small className="tr-secondary">{stop.notes}</small>}</li>)}
        {(job.destinationName || job.destinationId) && <li>{names(lookups.locations, job.destinationId) ?? job.destinationName}</li>}
      </ol>
    </Block>
    <Block title={l('Materials and charges', 'المواد والرسوم')}>
      <MaterialRegister gridId="job-materials" materials={job.materials} lanes={lookups.lanes} currency={currency} locale={locale} />
    </Block>
    <Block title={l('Costing breakdown', 'تفصيل التكلفة')}>
      <Facts entries={[
        { label: l('Costing distance (km)', 'مسافة احتساب التكلفة (كم)'), value: formattedNumber(job.costDistanceKm ?? job.distanceKm, locale) },
        ...costCategories.map(key => ({ label: words(locale, costRateLabels[key]),
          value: price(job.totals.costLines?.find(line => line.category.toLowerCase() === key)?.amount) })),
      ]} />
      {job.totals.commissionLines?.length > 0 && <Facts entries={job.totals.commissionLines.map(line => ({
        label: l('Commission', 'العمولة') + ' · ' + words(locale, commissionLabels[line.category]),
        value: price(line.amount),
      }))} />}
    </Block>
  </div>
}
