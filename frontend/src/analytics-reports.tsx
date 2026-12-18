import { regionalDate } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { AnalyticsColumnCanvas } from './analytics-column-canvas'
import type { ReportColumn as Column } from './analytics-column-canvas'
import { AnalyticsServerGrid, analyticsGridParams } from './analytics-server-grid'
import type { AnalyticsGridColumn, AnalyticsGridQuery } from './analytics-server-grid'
import { EntryDrawer } from './entry-drawer'
import { FleetPerformanceAnalytics } from './fleet-performance-analytics'
import { downloadGridExcel, useGridFeatureAccess } from './grid-advanced-controls'
import { RecordHistoryButton } from './record-history'
import { body, documentLocale, errorText, formattedNumber, formatLocale, label, money, textOf } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, SelectField, TextField } from './transport-ui'
import { selectedPeriod } from './commercial-shared'
import './analytics-reports.css'

type Report = { id: string; title: string; titleAr: string; group: string; dated: boolean; customer: boolean; vehicle: boolean; columns: Column[] }
type Definition = { source: string; columns: string[]; from?: string; to?: string; customerId?: string; vehicleId?: string; groupBy?: string;
  scenarioRevenuePct?: number; scenarioCostPct?: number }
type Lookup = { id: string; code: string; name: string }
type Saved = { id: string; name: string; definition: Definition; updatedAt: string }
type Schedule = {
  id: string; name: string; definition: Definition; cadence: 'DAILY' | 'WEEKLY'; weekday: number; runTime: string;
  lookbackDays: number; timezone: string; recipient?: string; active: boolean; nextRunAt: string; lastRunAt?: string
}
type Run = { id: string; source: string; status: 'QUEUED' | 'COMPLETE' | 'FAILED'; deliveryStatus: string; rowCount?: number;
  truncated: boolean; createdAt: string; finishedAt?: string; errorText?: string; scheduleId?: string }
type RunDetail = { summary: Run; definition: Definition; matchingRows?: number | null;
  data?: { columns: Column[]; rows: (string | null)[][]; truncated: boolean } }
type Context = { currency: string; timezone: string; businessDate: string; catalog: Report[]; customers: Lookup[]; vehicles: Lookup[];
  views: Saved[]; schedules: Schedule[]; runs: Run[]; exportable: string[] }
type Tab = 'catalog' | 'builder' | 'saved' | 'schedules' | 'history' | 'requirements'
type Register = 'views' | 'schedules' | 'runs'
type RegisterRequest = { query: AnalyticsGridQuery; offset: number }
type RegisterData = { rows: (Saved | Schedule | Run)[]; totalRows: number }
type Editor = { kind: 'save'; view?: Saved } | { kind: 'schedule'; schedule?: Schedule }
type Props = { tenantId: string; branchId: string; locale: Locale; permissions: string[]; onProfitability?: () => void }
type Translate = (en: string, ar: string) => string
const pageSize = 100
const documentRows = 1000
const performanceReports = [
  { id: 'vehicle', group: 'fleet', title: 'Vehicle performance', titleAr: 'أداء المركبات' },
  { id: 'driver', group: 'driver', title: 'Driver performance', titleAr: 'أداء السائقين' },
] as const

const tabs: Record<Tab, [string, string]> = {
  catalog: ['Report catalog','دليل التقارير'], builder: ['Report builder','منشئ التقارير'],
  saved: ['My saved views','عروضي المحفوظة'], schedules: ['Scheduled reports','التقارير المجدولة'], history: ['Run history','سجل التشغيل'],
  requirements: ['Data requirements','متطلبات البيانات'],
}
const groups: Record<string, [string, string]> = {
  operations: ['Transport operations','عمليات النقل'],
  fleet: ['Fleet and asset MIS','تقارير الأسطول والأصول'],
  driver: ['Driver and safety MIS','تقارير السائقين والسلامة'],
  care: ['Workshop, maintenance and stores','الورشة والصيانة والمخازن'],
  energy: ['Fuel and tyres','الوقود والإطارات'],
  commercial: ['Commercials and profitability','التجارة والربحية'],
  service: ['Service and collaboration','الخدمات والتعاون'],
  management: ['Management analytics','التحليلات الإدارية'],
}
const statuses: Record<Run['status'], [string, string]> = {
  QUEUED: ['Queued','في قائمة الانتظار'], COMPLETE: ['Complete','مكتمل'], FAILED: ['Failed','تعذر التشغيل'],
}
const days: [string,string][] = [
  ['Monday','الاثنين'],['Tuesday','الثلاثاء'],['Wednesday','الأربعاء'],['Thursday','الخميس'],
  ['Friday','الجمعة'],['Saturday','السبت'],['Sunday','الأحد'],
]
const sourceRequirements: { report: [string, string]; source: [string, string] }[] = [
  {
    report: ['Actual route deviation and deadhead distance','الانحراف الفعلي عن المسار والمسافة الفارغة'],
    source: ['GPS positions and loaded or empty leg status. The route plan report uses planned distances.',
      'مواقع GPS وحالة الحمولة لكل مرحلة. يعرض تقرير المسار الحالي المسافات المخططة.'],
  },
  {
    report: ['Driver duty, behaviour and fines','واجبات السائق وسلوكه والمخالفات'],
    source: ['Duty logs, driving telemetry and a fine register. tmsOne.ai reports recorded trip hours and submitted safety incidents.',
      'سجلات الدوام والقيادة والمخالفات. يعرض النظام ساعات الرحلات المسجلة وحوادث السلامة المبلّغ عنها.'],
  },
  {
    report: ['Driver advances and receivable or payable aging','سلف السائقين وأعمار الذمم المدينة والدائنة'],
    source: ['Payroll advances, open balances, payment allocations and credits from the payroll and accounting ledgers.',
      'السلف والأرصدة المفتوحة وتوزيع المدفوعات والأرصدة الدائنة من سجلات الرواتب والمحاسبة.'],
  },
  {
    report: ['Mechanic labour productivity','إنتاجية عمال الورشة'],
    source: ['Technician timesheets and available hours. Workshop reports show elapsed work order time and labour spend.',
      'سجلات ساعات عمل الفنيين والساعات المتاحة. تعرض تقارير الورشة المدة المنقضية وتكلفة العمل.'],
  },
  {
    report: ['Complaints and claims','الشكاوى والمطالبات'],
    source: ['A case register with reason, status, owner and claim value. The customer portal report covers transport requests.',
      'سجل حالات يتضمن السبب والحالة والمسؤول وقيمة المطالبة. يغطي تقرير بوابة العملاء طلبات النقل.'],
  },
  {
    report: ['Trip-level carbon emissions','انبعاثات الكربون لكل رحلة'],
    source: ['Fuel type, approved emission factors and measured or allocated fuel use per trip.',
      'نوع الوقود ومعاملات الانبعاث المعتمدة والاستهلاك المقاس أو الموزع لكل رحلة.'],
  },
]
const groupable = (column: Column) => ['TEXT','DATE'].includes(column.kind)
const measure = (column: Column) => column.kind === 'MONEY' || column.kind === 'NUMBER' && !['current_km','tread','wear'].includes(column.key)
const options = (rows: Lookup[]) => rows.map(row => <option key={row.id} value={row.id}>{row.code} · {row.name}</option>)
const reportName = (report: Report, locale: Locale) => label(locale, report.title, report.titleAr)
const columnName = (column: Column, locale: Locale) => label(locale, column.title, column.titleAr)
const reportSearchText = (value: string) => value.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '')
const filterKind = (kind: Column['kind']) => kind==='NUMBER' || kind==='MONEY' ? 'number'
  : kind==='DATE' || kind==='TIME' ? 'date' : 'text'

function loadGrid<T>(path: string, locale: Locale, offset: number, query: AnalyticsGridQuery, signal?: AbortSignal) {
  if (query.columnFilters?.length) return api<T>(path + '/grid',{
    ...body('POST',{...query,offset,limit:pageSize,locale:documentLocale(locale)}),signal,
  })
  const params = analyticsGridParams(offset,pageSize,query)
  params.set('locale',documentLocale(locale))
  return api<T>(path + '?' + params,{signal})
}

function exportGrid(path: string, filename: string, locale: Locale, query: AnalyticsGridQuery, columns: string[]) {
  return downloadGridExcel(path + '/grid.xlsx',`tmsOne.ai-${filename}-grid.xlsx`,{...query,locale:documentLocale(locale),columns})
}

export function AnalyticsReportsWorkspace({ tenantId, branchId, locale, permissions, onProfitability }: Props) {
  const base = '/api/v1/tenants/' + tenantId + '/branches/' + branchId + '/analytics/reports'
  const l = (en: string, ar: string) => label(locale,en,ar)
  const canHistory = permissions.includes('audit.history')
  const { advancedFilters } = useGridFeatureAccess()
  const [context,setContext] = useState<Context>()
  const [tab,setTab] = useState<Tab>('catalog')
  const [performance,setPerformance] = useState<typeof performanceReports[number]['id']>()
  const [definition,setDefinition] = useState<Definition>()
  const [search,setSearch] = useState('')
  const [result,setResult] = useState<RunDetail>()
  const [rowOffset,setRowOffset] = useState(0)
  const [gridQuery,setGridQuery] = useState<AnalyticsGridQuery>({})
  const [documentPart,setDocumentPart] = useState(0)
  const [runDrawer,setRunDrawer] = useState<Run>()
  const [registerRequest,setRegisterRequest] = useState<RegisterRequest>({query:{},offset:0})
  const [registerResult,setRegisterResult] = useState<{ register: Register; data: RegisterData; request: RegisterRequest }>()
  const [registerBusy,setRegisterBusy] = useState(false)
  const [registerError,setRegisterError] = useState('')
  const [editor,setEditor] = useState<Editor>()
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  const [notice,setNotice] = useState('')
  const [revision,refresh] = useState(0)
  const register: Register | undefined = tab==='saved' ? 'views' : tab==='schedules' ? 'schedules' : tab==='history' ? 'runs' : undefined

  useEffect(() => {
    let active = true
    api<Context>(base).then(data => {
      if (!active) return
      setContext(data)
      setDefinition(current => current ?? (data.catalog[0] ? definitionFor(data.catalog[0],data.businessDate) : undefined))
    }).catch(reason => { if (active) setError(errorText(reason,locale)) })
    return () => { active = false }
  }, [base,locale,revision])

  useEffect(() => {
    if (!register) return
    const controller = new AbortController()
    setRegisterBusy(true)
    setRegisterError('')
    const query = advancedFilters ? registerRequest.query : {...registerRequest.query,columnFilters:undefined}
    loadGrid<RegisterData>(base + '/registers/' + register,locale,registerRequest.offset,query,controller.signal)
      .then(data => {
        if (controller.signal.aborted) return
        if (registerRequest.offset>0 && data.rows.length===0 && data.totalRows<registerRequest.offset+1) {
          setRegisterRequest({...registerRequest,offset:Math.max(0,Math.floor((data.totalRows-1)/pageSize)*pageSize)})
          return
        }
        setRegisterResult({register,data,request:registerRequest})
      })
      .catch(reason => { if (!controller.signal.aborted) setRegisterError(errorText(reason,locale)) })
      .finally(() => { if (!controller.signal.aborted) setRegisterBusy(false) })
    return () => controller.abort()
  }, [advancedFilters,base,locale,register,registerRequest,revision])

  useEffect(() => {
    const queued = result?.summary
    if (!queued || queued.status !== 'QUEUED') return
    let active = true
    const timer = setInterval(() => {
      api<RunDetail>(base + '/runs/' + queued.id + '?limit=' + pageSize).then(data => {
        if (active && data.summary.status !== 'QUEUED') {
          setResult(data)
          refresh(value => value + 1)
        }
      }).catch(reason => { if (active) setError(errorText(reason,locale)) })
    }, 3500)
    return () => { active = false; clearInterval(timer) }
  }, [base,result?.summary.id,result?.summary.status,locale])

  const current = context?.catalog.find(report => report.id === definition?.source)
  function choose(report: Report) {
    if (!context) return
    setDefinition(definitionFor(report,context.businessDate))
    setResult(undefined)
    setRunDrawer(undefined)
    setEditor(undefined)
    setError('')
  }

  async function perform(work: () => Promise<void>) {
    setBusy(true)
    setNotice('')
    setError('')
    try { await work() }
    catch (reason) { setError(errorText(reason,locale)) }
    finally { setBusy(false) }
  }

  function run(background: boolean) {
    if (!definition) return
    void perform(async () => {
      const outcome = await api<RunDetail>(base + '/runs?limit=' + pageSize,body('POST',{definition,background}))
      setResult(outcome)
      setRowOffset(0)
      setGridQuery({})
      setDocumentPart(0)
      refresh(value => value + 1)
    })
  }

  function openRun(id: string, offset = 0, query: AnalyticsGridQuery = {}) {
    const activeQuery = advancedFilters ? query : {...query,columnFilters:undefined}
    void perform(async () => {
      const record = await loadGrid<RunDetail>(base + '/runs/' + id,locale,offset,activeQuery)
      setResult(record)
      setRowOffset(offset)
      setGridQuery(activeQuery)
    })
  }

  function openRunDrawer(item: Run) {
    if (busy) return
    setRunDrawer(item)
    setResult(undefined)
    setDocumentPart(0)
    openRun(item.id)
  }

  function closeRun() {
    setResult(undefined)
    setRunDrawer(undefined)
    setError('')
  }

  function retryRun(id: string) {
    void perform(async () => {
      setResult(await api<RunDetail>(base + '/runs/' + id + '/retry',body('POST',{})))
      setRowOffset(0)
      setGridQuery({})
      setDocumentPart(0)
      refresh(value => value + 1)
    })
  }

  function openDefinition(value: Definition) {
    setDefinition(value.groupBy && value.columns[0] !== value.groupBy
      ? {...value,columns:[value.groupBy,...value.columns.filter(key => key !== value.groupBy)]}
      : value)
    setResult(undefined)
    setEditor(undefined)
    setTab('builder')
  }

  if (!context) return <Block title={l('Reports & Analytics','التقارير والتحليلات')}>
    <Empty locale={locale}>{error || l('Loading reports…','جارٍ تحميل التقارير…')}</Empty>
    {error && <button type="button" className="secondary" onClick={() => refresh(value => value+1)}>{l('Try again','أعد المحاولة')}</button>}
  </Block>

  const canPerformance = permissions.includes('analytics.view') && permissions.includes('fleet.view')
  if (performance && canPerformance) return <FleetPerformanceAnalytics key={performance} tenantId={tenantId}
    branchId={branchId} locale={locale} driver={performance === 'driver'} onBack={() => setPerformance(undefined)} />

  const titleOf = (id: string) => {
    const report = context.catalog.find(item => item.id === id)
    return report ? reportName(report,locale) : id
  }
  const time = (value?: string) => value ? regionalDate(formatLocale(locale), {
    dateStyle: 'medium', timeStyle: 'short', timeZone: context.timezone,
  }).format(new Date(value)) : '—'
  const searchTerm = reportSearchText(search.trim())
  const matchesSearch = (report: Pick<Report, 'title' | 'titleAr' | 'group'>) => {
    const group = groups[report.group]
    return [report.title, report.titleAr, l(report.title, report.titleAr), ...(group ? [...group, l(...group)] : [])]
      .some(value => reportSearchText(value).includes(searchTerm))
  }
  const matches = context.catalog.filter(matchesSearch)
  const interactiveReports = canPerformance && tab === 'catalog' ? performanceReports : []
  const interactiveMatches = interactiveReports.filter(matchesSearch)
  const canExport = result && context.exportable.includes(result.summary.source)
  const matchesPreview = result && definition &&
    (['source','from','to','groupBy','customerId','vehicleId'] as const)
      .every(key => (result.definition[key] ?? '') === (definition[key] ?? '')) &&
    (result.definition.scenarioRevenuePct ?? 0) === (definition.scenarioRevenuePct ?? 0) &&
    (result.definition.scenarioCostPct ?? 0) === (definition.scenarioCostPct ?? 0)
  const layoutChanged = !!(tab === 'builder' && result?.data && definition &&
    (!matchesPreview || result.definition.columns.join() !== definition.columns.join()))
  const totalRows = result?.summary.rowCount ?? result?.data?.rows.length ?? 0
  const matchingRows = result?.matchingRows ?? totalRows
  const documentParts = Math.ceil(totalRows / documentRows)
  const documentOffset = '&offset=' + documentPart * documentRows
  const resultBlock = result && <Block title={runDrawer ? l('Report result','نتيجة التقرير') : titleOf(result.summary.source)}
    text={l(...statuses[result.summary.status]) + ' · ' + time(result.summary.createdAt)}
    actions={<>
      <RecordHistoryButton base={base} kind="REPORT_RUN" id={result.summary.id} locale={locale}
        enabled={canHistory} timeZone={context.timezone} title={titleOf(result.summary.source)} />
      {canExport && result.data && <>
        <a className="secondary" href={base + '/runs/' + result.summary.id + '/csv?locale=' + documentLocale(locale)}>{l('Download CSV','تنزيل CSV')}</a>
        {totalRows<=1048575 && <a className="secondary" href={base + '/runs/' + result.summary.id + '/xlsx?locale=' + documentLocale(locale)}>{l('Download XLSX','تنزيل XLSX')}</a>}
        {documentParts>1 && <label className="analytics-export-part">
          <span>{l('Document part','جزء المستند')}</span>
          <input type="number" className="field" min={1} max={documentParts} step={1} value={documentPart+1}
            onChange={event => {
              const value = event.target.valueAsNumber
              if (Number.isInteger(value) && value>=1 && value<=documentParts) setDocumentPart(value-1)
            }} />
          <span>{l('of','من')} {formattedNumber(documentParts,locale)}</span>
        </label>}
        <a className="secondary" href={base + '/runs/' + result.summary.id + '/pdf?locale=' + documentLocale(locale) + documentOffset}>
          {totalRows>documentRows ? l('PDF part','جزء PDF') + ' ' + formattedNumber(documentPart + 1,locale) : l('Download PDF','تنزيل PDF')}
        </a>
        <a className="secondary" target="_blank" rel="noreferrer" href={base + '/runs/' + result.summary.id + '/print?locale=' + documentLocale(locale) + documentOffset}>{l('Print preview','معاينة الطباعة')}</a>
      </>}
      {result.summary.status==='QUEUED' && <button type="button" className="secondary" disabled={busy} onClick={() => openRun(result.summary.id)}>{l('Check status','تحقق من الحالة')}</button>}
      {result.summary.status==='FAILED' && <button type="button" className="secondary" disabled={busy} onClick={() => retryRun(result.summary.id)}>{l('Retry report','إعادة تشغيل التقرير')}</button>}
      <button type="button" className="secondary" disabled={busy} onClick={closeRun}>{l('Close result','إغلاق النتيجة')}</button>
    </>}>
    {result.summary.errorText && <p className="tr-error" role="alert">{result.summary.errorText}</p>}
    {result.data && <>
      {layoutChanged && <p className="tr-note">{l('This result and its downloads use the last completed run. Run the report again to export your current layout.',
        'تستخدم هذه النتيجة وتنزيلاتها آخر تشغيل مكتمل. شغّل التقرير مجدداً لتصدير التخطيط الحالي.')}</p>}
      <p className="tr-note" role="status">{result.definition.from ? result.definition.from + ' → ' + result.definition.to + ' · ' : ''}
        {formattedNumber(totalRows,locale)} {l('rows','صفوف')}
        {result.data.truncated && ' · ' + l('Archived result. Run the report again to capture every row.','نتيجة مؤرشفة. أعد تشغيل التقرير لحفظ جميع الصفوف.')}</p>
      {(gridQuery.q || gridQuery.sortBy || gridQuery.columnFilters?.length) && canExport && <p className="tr-note">
        {l('Archived downloads use the complete report run.','تتضمن تنزيلات الأرشيف نتائج تشغيل التقرير كاملة.')}
      </p>}
      <AnalyticsServerGrid key={result.summary.id} gridId={`analytics-result:${result.summary.source}:${result.definition.groupBy ?? 'detail'}`}
        busy={busy} locale={locale} offset={rowOffset} limit={pageSize}
        count={matchingRows} rowCount={result.data.rows.length} query={gridQuery}
        columns={result.data.columns.map(column => ({
          key:column.key, title:columnName(column,locale), movable:column.key !== result.definition.groupBy, kind:filterKind(column.kind),
        }))}
        onExport={canExport ? columns => exportGrid(base + '/runs/' + result.summary.id,
          result.summary.source.toLowerCase(),locale,advancedFilters ? gridQuery : {...gridQuery,columnFilters:undefined},columns) : undefined}
        onQuery={(query,offset) => openRun(result.summary.id,offset,query)}>
        {result.data.rows.map((row,index) => <tr key={rowOffset+index}>{row.map((cell,c) =>
          <td key={result.data?.columns[c].key}>{formatCell(cell,result.data?.columns[c],locale,context.currency)}</td>)}</tr>)}
      </AnalyticsServerGrid>
    </>}
  </Block>
  const registerPage = register === registerResult?.register ? registerResult : undefined
  const actionsColumn = { key:'actions', title:l('Actions','الإجراءات'), sortable:false }
  const registerGrid = <T extends Saved | Schedule | Run>(columns: AnalyticsGridColumn[],
      renderRow: (row: T) => React.ReactNode) => <>
    {registerError && <p className="tr-error" role="alert">{registerError}</p>}
    {registerPage ? <AnalyticsServerGrid key={registerPage.register} gridId={`analytics-register:${registerPage.register}`} columns={columns}
      busy={registerBusy || busy} locale={locale} query={registerPage.request.query} offset={registerPage.request.offset}
      limit={pageSize} count={registerPage.data.totalRows} rowCount={registerPage.data.rows.length}
      onExport={permissions.includes('analytics.export') ? columns => exportGrid(base + '/registers/' + registerPage.register,
        'report-' + registerPage.register,locale,advancedFilters ? registerPage.request.query
          : {...registerPage.request.query,columnFilters:undefined},columns) : undefined}
      onQuery={(query,offset) => setRegisterRequest({query,offset})}>
      {(registerPage.data.rows as T[]).map(renderRow)}
    </AnalyticsServerGrid> : !registerError && <Empty locale={locale}>{l('Loading records…','جارٍ تحميل السجلات…')}</Empty>}
  </>
  return <div className="tr-workspace analytics-workspace">
    <div className="analytics-tabs">
      <div className="analytics-view-tabs" role="group" aria-label={l('Report views','طرق عرض التقارير')}>
        {(Object.keys(tabs) as Tab[]).map(value => <button type="button" key={value} className="analytics-view-tab"
          onClick={() => {
            if (value!==tab) { setRegisterResult(undefined); setRegisterRequest({query:{},offset:0}); setRegisterError('') }
            setTab(value); setEditor(undefined); setNotice(''); setError('')
          }}
          disabled={busy} aria-pressed={value===tab}>{l(...tabs[value])}</button>)}
      </div>
      {onProfitability && permissions.includes('finance.view') && <button type="button" className="secondary analytics-profitability"
        onClick={onProfitability}>{l('Open profitability','فتح الربحية')}</button>}
    </div>
    {error && !editor && !runDrawer && <p className="tr-error" role="alert">{error}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
    {busy && <p className="tr-note" role="status">{l('Working…','جارٍ التنفيذ…')}</p>}

    {tab==='requirements' && <Block title={l('Prototype reports requiring additional data','تقارير النموذج الأولي التي تتطلب بيانات إضافية')}
      text={l('The available catalog uses records from the selected branch. The reports below depend on additional sources or workflows.',
        'يستخدم الدليل المتاح سجلات الفرع المحدد. تعتمد التقارير أدناه على مصادر أو إجراءات إضافية.')}>
      <div className="table-scroll"><GridTable gridId="analytics-data-requirements"><thead><tr>
        <th>{l('Report','التقرير')}</th><th>{l('Required data','البيانات المطلوبة')}</th>
      </tr></thead><tbody>{sourceRequirements.map(({ report, source }) => <tr key={report[0]}>
        <td>{l(...report)}</td><td>{l(...source)}</td>
      </tr>)}</tbody></GridTable></div>
    </Block>}

    {(tab==='catalog' || tab==='builder') && <>
      <div className="analytics-layout">
        <Block title={`${l('Report catalog','دليل التقارير')} · ${formattedNumber(context.catalog.length + interactiveReports.length,locale)}`} className="analytics-catalog">
          <TextField title={l('Find a report','ابحث عن تقرير')} type="search" value={search} onChange={event => setSearch(event.target.value)} />
          <div className="analytics-list">{Object.entries(groups).map(([key,group]) => {
            const items = matches.filter(report => report.group===key)
            const performanceItems = interactiveMatches.filter(report => report.group === key)
            if (!items.length && !performanceItems.length) return null
            return <section key={key}><h3>{l(...group)}</h3>
              {performanceItems.map(report => <button type="button" key={report.id} className="analytics-report"
                disabled={busy} onClick={() => setPerformance(report.id)}>{l(report.title, report.titleAr)}</button>)}
              {items.map(report => <button type="button" key={report.id} className="analytics-report"
                aria-current={report.id===current?.id?'true':undefined} disabled={busy} onClick={() => choose(report)}>{reportName(report,locale)}</button>)}
            </section>
          })}</div>
          {!matches.length && !interactiveMatches.length && <Empty locale={locale} />}
        </Block>
        {current && definition && <div className="analytics-report-pane">
          <Block title={reportName(current,locale)} text={reportDescription(current.id,current.dated,l)}>
          <form className="tr-grid analytics-filter prototype-form" aria-busy={busy} onSubmit={event => { event.preventDefault(); run(false) }}>
            {current.dated && <>
              <TextField type="date" title={l('From date','من تاريخ')} value={definition.from ?? ''}
                onChange={event => setDefinition({...definition,from:event.target.value})} required />
              <TextField type="date" title={l('To date','إلى تاريخ')} min={definition.from} value={definition.to ?? ''}
                onChange={event => setDefinition({...definition,to:event.target.value})} required />
            </>}
            {current.customer && <SelectField searchable={locale} title={l('Customer','العميل')} value={definition.customerId ?? ''}
              onChange={event => setDefinition({...definition,customerId:event.target.value || undefined})}>
              <option value="">{l('All permitted customers','كل العملاء المسموح بهم')}</option>{options(context.customers)}
            </SelectField>}
            {current.vehicle && <SelectField searchable={locale} title={l('Vehicle','المركبة')} value={definition.vehicleId ?? ''}
              onChange={event => setDefinition({...definition,vehicleId:event.target.value || undefined})}>
              <option value="">{l('All permitted vehicles','كل المركبات المسموح بها')}</option>{options(context.vehicles)}
            </SelectField>}
            {current.id==='WHAT_IF_MARGIN' && <>
              <TextField title={l('Revenue change (%)','تغير الإيرادات (%)')} type="number" min={-100} max={1000} step="0.01"
                value={definition.scenarioRevenuePct ?? ''} placeholder="0"
                onChange={event => setDefinition({...definition,scenarioRevenuePct:event.target.value === '' ? undefined : event.target.valueAsNumber})} />
              <TextField title={l('Cost change (%)','تغير التكلفة (%)')} type="number" min={-100} max={1000} step="0.01"
                value={definition.scenarioCostPct ?? ''} placeholder="0"
                onChange={event => setDefinition({...definition,scenarioCostPct:event.target.value === '' ? undefined : event.target.valueAsNumber})} />
            </>}
            {tab==='builder' && <>
              <SelectField title={l('Group rows by','تجميع الصفوف حسب')} value={definition.groupBy ?? ''}
                onChange={event => {
                  const groupBy = event.target.value || undefined
                  const measures = new Set(current.columns.filter(measure).map(column => column.key))
                  const selected = groupBy ? [groupBy,...definition.columns.filter(key => measures.has(key))] : definition.columns
                  setDefinition({...definition,groupBy,columns:selected})
                }}>
                <option value="">{l('Show individual records','عرض السجلات الفردية')}</option>
                {current.columns.filter(groupable).map(column => <option key={column.key} value={column.key}>{columnName(column,locale)}</option>)}
              </SelectField>
              <AnalyticsColumnCanvas key={current.id} fields={current.columns.filter(column =>
                !definition.groupBy || measure(column) || column.key === definition.groupBy)}
                columns={definition.columns} groupBy={definition.groupBy} preview={matchesPreview ? result?.data : undefined}
                locale={locale} l={l} disabled={busy}
                formatCell={(value, column) => formatCell(value,column,locale,context.currency)}
                onChange={columns => setDefinition({...definition,columns})} />
            </>}
            <div className="entry-actions">
              <button type="submit" className="primary" disabled={busy || !definition.columns.length}>{l('Run report','تشغيل التقرير')}</button>
              <button type="button" className="secondary" disabled={busy || !definition.columns.length} onClick={() => run(true)}>{l('Run in background','تشغيل في الخلفية')}</button>
              <button type="button" className="secondary" disabled={busy} onClick={() => setEditor({kind:'save'})}>{l('Save view','حفظ العرض')}</button>
              <button type="button" className="secondary" disabled={busy} onClick={() => setEditor({kind:'schedule'})}>{l('Schedule report','جدولة التقرير')}</button>
            </div>
          </form>
          </Block>
          {!runDrawer && resultBlock}
        </div>}
      </div>
    </>}

    {tab==='saved' && <Block title={l('My saved views','عروضي المحفوظة')}>
      {registerGrid<Saved>([
        {key:'name',title:l('View','العرض')},{key:'source',title:l('Report source','مصدر التقرير')},
        {key:'updated',title:l('Updated','تحديث'),kind:'date'},actionsColumn,
      ],view => <tr key={view.id}>
        <td><button type="button" className="text-button" onClick={() => openDefinition(view.definition)}>{view.name}</button></td>
        <td>{titleOf(view.definition.source)}</td><td>{time(view.updatedAt)}</td>
        <td><div className="tr-actions">
          <RecordHistoryButton base={base} kind="REPORT_VIEW" id={view.id} locale={locale}
            enabled={canHistory} timeZone={context.timezone} title={view.name} />
          <button type="button" className="secondary" disabled={busy} onClick={() => setEditor({kind:'save',view})}>{l('Rename','إعادة تسمية')}</button>
          <button type="button" className="secondary" disabled={busy} onClick={() => { void perform(async () => {
            await api(base + '/views/' + view.id,{method:'DELETE'})
            setEditor(undefined)
            refresh(value => value+1)
            setNotice(l('View removed.','تمت إزالة العرض.'))
          }) }}>{l('Remove','إزالة')}</button>
        </div></td>
      </tr>)}
    </Block>}

    {tab==='schedules' && <Block title={l('Scheduled reports','التقارير المجدولة')}
      text={l('Scheduled reports produce results in this workspace. An email recipient can be stored for a future connector.',
        'تنتج التقارير المجدولة نتائج داخل مساحة العمل. يمكن حفظ مستلم بريدي لتكامل مستقبلي.')}
      actions={definition && <button type="button" className="primary" disabled={busy} onClick={() => setEditor({kind:'schedule'})}>{l('New schedule','جدول جديد')}</button>}>
      {registerGrid<Schedule>([
        {key:'name',title:l('Schedule','الجدول')},{key:'cadence',title:l('Cadence','التكرار')},
        {key:'next',title:l('Next run','التشغيل التالي'),kind:'date'},{key:'recipient',title:l('Recipient','المستلم')},
        {key:'status',title:l('Status','الحالة'),kind:'choice',options:[l('Active','نشط'),l('Paused','متوقف')]},actionsColumn,
      ],schedule => <tr key={schedule.id}>
        <td>{schedule.name}<small>{titleOf(schedule.definition.source)}</small></td>
        <td>{schedule.cadence==='DAILY'?l('Daily','يومي'):days[schedule.weekday-1] && l(...days[schedule.weekday-1])} · {schedule.runTime} · {schedule.timezone}</td>
        <td>{schedule.active?time(schedule.nextRunAt):'—'}</td><td>{schedule.recipient ?? '—'}</td><td>{schedule.active?l('Active','نشط'):l('Paused','متوقف')}</td>
        <td><div className="tr-actions">
          <RecordHistoryButton base={base} kind="REPORT_SCHEDULE" id={schedule.id} locale={locale}
            enabled={canHistory} timeZone={context.timezone} title={schedule.name} />
          <button type="button" className="secondary" disabled={busy} onClick={() => setEditor({kind:'schedule',schedule})}>{l('Edit','تعديل')}</button>
        </div></td>
      </tr>)}
    </Block>}

    {tab==='history' && <Block title={l('Report runs','تشغيل التقارير')} actions={
      <button type="button" className="secondary" onClick={() => refresh(value => value+1)}>{l('Refresh','تحديث')}</button>}>
      {registerGrid<Run>([
        {key:'source',title:l('Report','التقرير')},{key:'created',title:l('Created','تم الإنشاء'),kind:'date'},
        {key:'status',title:l('Run status','حالة التشغيل'),kind:'choice',options:Object.values(statuses).map(pair => l(...pair))},
        {key:'rows',title:l('Rows','الصفوف'),kind:'number'},
        {key:'delivery',title:l('Delivery','التسليم'),kind:'choice',
          options:[l('Pending email connector','بانتظار موصل البريد'),l('In app','داخل التطبيق')]},
      ],item => <tr key={item.id}>
        <td><button className="text-button" type="button" aria-disabled={busy || undefined} onClick={() => openRunDrawer(item)}>{titleOf(item.source)}</button>
          {item.scheduleId && <small>{l('Scheduled','مجدول')}</small>}</td>
        <td>{time(item.createdAt)}</td><td>{l(...statuses[item.status])}{item.errorText&&<small>{item.errorText}</small>}</td>
        <td>{formattedNumber(item.rowCount,locale)}</td><td>{item.deliveryStatus==='PENDING_CONNECTOR' ? l('Pending email connector','بانتظار موصل البريد') : l('In app','داخل التطبيق')}</td>
      </tr>)}
    </Block>}

    {editor?.kind==='save' && (editor.view?.definition || definition) && <EntryDrawer
      title={editor.view?l('Rename saved view','إعادة تسمية العرض'):l('Save report view','حفظ عرض التقرير')}
      busy={busy} onClose={() => { setEditor(undefined); setError('') }}>
      <form onSubmit={event => {
        event.preventDefault()
        const form = new FormData(event.currentTarget)
        const view = editor.view
        void perform(async () => {
          await api(base + '/views' + (view?'/'+view.id:''),body(view?'PUT':'POST',{name:textOf(form,'name'),definition:view?.definition ?? definition}))
          setEditor(undefined)
          setNotice(l('View saved.','تم حفظ العرض.'))
          refresh(value => value+1)
        })
      }}>
        <TextField title={l('View name','اسم العرض')} name="name" maxLength={120} defaultValue={editor.view?.name} required />
        {error && <p className="tr-error" role="alert">{error}</p>}
        <FormActions busy={busy} l={l} cancel={() => { setEditor(undefined); setError('') }} />
      </form>
    </EntryDrawer>}

    {editor?.kind==='schedule' && (editor.schedule?.definition || definition) && <ScheduleForm key={editor.schedule?.id ?? 'new'}
      l={l} context={context} schedule={editor.schedule} current={definition} busy={busy} error={error}
      cancel={() => { setEditor(undefined); setError('') }}
      submit={form => {
        const config = editor.schedule
        void perform(async () => {
          await api(base + '/schedules' + (config?'/'+config.id:''),body(config?'PUT':'POST', {
            name:textOf(form,'name'),definition:config?.definition ?? definition,cadence:textOf(form,'cadence'),weekday:Number(textOf(form,'weekday') || 1),
            runTime:textOf(form,'runTime'),lookbackDays:Number(textOf(form,'lookbackDays')),timezone:textOf(form,'timezone'),
            recipient:textOf(form,'recipient') || null,active:form.has('active'),
          }))
          setEditor(undefined)
          setNotice(l('Schedule saved.','تم حفظ الجدول.'))
          refresh(value => value+1)
        })
      }} />}

    {runDrawer && <EntryDrawer wide title={titleOf(result?.summary.source ?? runDrawer.source)} busy={busy} onClose={closeRun}>
      {error && <p className="tr-error" role="alert">{error}</p>}
      {resultBlock ?? <p role="status">{l('Loading report…','جارٍ تحميل التقرير…')}</p>}
    </EntryDrawer>}
  </div>
}

function definitionFor(report: Report, day: string): Definition {
  return { source:report.id,columns:report.columns.map(column => column.key),...(report.dated?selectedPeriod(day):{}) }
}

function reportDescription(source: string, dated: boolean, l: Translate) {
  if (source==='BRANCH_ACTIVITY') return l('Daily totals use order creation, planned trip dispatch and delivery proof dates.','الإجماليات اليومية تستند إلى تواريخ إنشاء الأوامر والإرسال المخطط وإثبات التسليم.')
  if (source==='DELIVERY_SLA') return l('Compares recorded POD time with the order delivery deadline.','يقارن وقت إثبات التسليم المسجل بموعد التسليم المحدد للطلب.')
  if (source==='LANE_TRANSIT') return l('Elapsed time from recorded trip departure to the individual order’s proof of delivery.','المدة من المغادرة المسجلة إلى إثبات تسليم الطلب.')
  if (source==='ROUTE_DISTANCE') return l('Distances are from saved route plans.','المسافات مأخوذة من خطط المسارات المحفوظة.')
  if (source==='WHAT_IF_MARGIN') return l('Apply revenue and cost changes to posted route results at the recorded trip volumes. Positive values increase the baseline and negative values reduce it.',
    'طبّق تغيرات الإيرادات والتكاليف على نتائج المسارات المرحلة بأحجام الرحلات المسجلة. القيم الموجبة تزيد الأساس والقيم السالبة تخفضه.')
  return dated ? l('Pick a date range for this branch. Use the builder to choose columns and group measures.',
    'اختر فترة لهذا الفرع. استخدم المنشئ لاختيار الأعمدة وتجميع المقاييس.')
    : l('Uses the latest records for this branch.','يستخدم أحدث سجلات هذا الفرع.')
}

function formatCell(cell: string | null, column: Column | undefined, locale: Locale, currency: string) {
  if (cell==null) return '—'
  if (column?.kind==='NUMBER') return formattedNumber(Number(cell),locale)
  if (column?.kind==='MONEY') return money(Number(cell),locale,currency)
  if (column?.kind==='TIME') return cell.replace(' ',' · ').slice(0,18)
  return cell
}

function FormActions({busy,l,cancel}: {busy:boolean;l:Translate;cancel:()=>void}) {
  return <div className="entry-actions">
    <button type="button" className="secondary" disabled={busy} onClick={cancel}>{l('Cancel','إلغاء')}</button>
    <button type="submit" className="primary" disabled={busy}>{l('Save','حفظ')}</button>
  </div>
}

function ScheduleForm({l,context,schedule,current,busy,error,cancel,submit}: {
  l:Translate;context:Context;schedule?:Schedule;current?:Definition;busy:boolean;error:string;cancel:()=>void;submit:(form:FormData)=>void
}) {
  const [cadence,setCadence] = useState(schedule?.cadence ?? 'DAILY')
  const source = schedule?.definition.source ?? current?.source
  const canSetEmail = !!source && context.exportable.includes(source)
  function save(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    submit(new FormData(event.currentTarget))
  }
  return <EntryDrawer title={schedule ? l('Edit report schedule','تعديل الجدول') : l('New report schedule','جدولة تقرير جديد')}
    description={l('Runs use a rolling period ending on each scheduled date.','تستخدم عمليات التشغيل فترة متجددة تنتهي بتاريخ الجدولة.')}
    onClose={cancel} busy={busy}>
    <form onSubmit={save}>
      <fieldset className="tr-grid" disabled={busy}>
      <legend>{l('Schedule details','تفاصيل الجدولة')}</legend>
      <TextField name="name" title={l('Schedule name','اسم الجدول')} defaultValue={schedule?.name} required maxLength={120} />
      <SelectField name="cadence" title={l('Frequency','التكرار')} value={cadence} onChange={event => setCadence(event.target.value as Schedule['cadence'])}>
        <option value="DAILY">{l('Daily','يومي')}</option><option value="WEEKLY">{l('Weekly','أسبوعي')}</option>
      </SelectField>
      {cadence==='WEEKLY' && <SelectField name="weekday" title={l('Weekday','يوم الأسبوع')} defaultValue={schedule?.weekday ?? 1}>
        {days.map((day,index) => <option value={index+1} key={index}>{l(...day)}</option>)}
      </SelectField>}
      <TextField name="runTime" type="time" title={l('Scheduled time','وقت الجدولة')} defaultValue={schedule?.runTime.slice(0,5) ?? '08:00'} required />
      <TextField name="lookbackDays" type="number" min={1} max={366} defaultValue={schedule?.lookbackDays ?? 30} required title={l('Days included','الأيام المشمولة')} />
      <TextField name="timezone" defaultValue={schedule?.timezone ?? context.timezone} maxLength={80} required title={l('IANA time zone','المنطقة الزمنية IANA')} />
      {canSetEmail && <TextField name="recipient" type="email" defaultValue={schedule?.recipient} maxLength={254}
        title={l('Recipient for future email connector','مستلم لموصل البريد مستقبلاً')} />}
      <label className="analytics-check tr-wide"><input type="checkbox" name="active" defaultChecked={schedule?.active ?? true} />{l('Schedule active','الجدول نشط')}</label>
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <FormActions busy={busy} l={l} cancel={cancel} />
    </form>
  </EntryDrawer>
}
