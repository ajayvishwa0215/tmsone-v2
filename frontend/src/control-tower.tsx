import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { appText } from './app-locale'
import { useServerRegister } from './server-register'
import { choiceLabel, equipmentOptions, errorText, formattedNumber, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Metrics, SelectField, Status, TextField } from './transport-ui'
import { AlertList, AlertRegister, ControlDrilldown, MetricTiles, SourceButton, useControlRead } from './control-tower-detail'
import type { ControlNavigate, Metric, OpenDrill } from './control-tower-detail'
import { localControlTime, shortDate, totalAlerts } from './control-tower-model'
import { ExecutiveDashboard } from './executive-dashboard'
import { DashboardLayout } from './dashboard-layout'
import { RoleExceptionChart } from './role-exception-chart'
import type { RoleExceptionFilter } from './role-exception-chart'
import { LiveFleetMap, LiveProgressChart, LiveStatusChart } from './live-fleet-map'
import type { LiveDelayFilter, LiveMapView } from './live-fleet-map'
import { LiveDeliveryCharts } from './live-delivery-charts'
import { PrototypeHero } from './prototype-workspace'
import { AskTmsOne } from './ask-tmsone'
import { LtlForecast } from './transport-ltl'
import { OperationsAgents } from './operations-agents'
import type { EnabledFeatures } from './tenant-controls'
import type {
  AlertKind, ControlForecast, ControlFreshness, ControlLive, ControlOverview, ControlTrip,
  DrillSelection, ForecastPage,
} from './control-tower-model'
import './control-tower.css'

export type ControlTowerProps = {
  tenantId: string; branchId: string; userId: string; locale: Locale; permissions: string[]; page: ForecastPage; onNavigate?: ControlNavigate
  screen: string; title: string; canNavigate: (target: string) => boolean; onOrder?: (id: string) => void
  enabledFeatures?: EnabledFeatures
  assistantSuspended?: boolean
  workflow?: ReactNode
}
type ViewProps={
  locale:Locale; permissions:string[]; onNavigate?:ControlNavigate; canNavigate:(target:string)=>boolean; onDrill:OpenDrill
}
type ScopedViewProps=ViewProps & { preferenceScope:string }
const focusModes = [
  { value: 'OPERATIONS', en: 'Operations Director', ar: 'مدير العمليات',
    briefing: ['Review at-risk deliveries and incomplete assignments, then check whether fleet restrictions affect planned trips.',
      'راجع عمليات التسليم المعرّضة للتأخير والتكليفات غير المكتملة، ثم تحقّق من تأثير قيود الأسطول في الرحلات المخططة.'] },
  { value: 'TRANSPORT', en: 'Transport Manager', ar: 'مدير النقل',
    briefing: ['Confirm ETAs for at-risk trips, assign pending pickups and close gaps in delivery evidence.',
      'أكّد مواعيد الوصول للرحلات المعرّضة للتأخير وعيّن عمليات الاستلام المعلّقة واستكمل أدلة التسليم.'] },
  { value: 'FLEET', en: 'Fleet Manager', ar: 'مدير الأسطول',
    briefing: ['Check dispatch readiness, upcoming service and compliance deadlines before assigning vehicles.',
      'تحقّق من الجاهزية للإرسال ومواعيد الصيانة والامتثال قبل تخصيص المركبات.'] },
  { value: 'WORKSHOP', en: 'Workshop Manager', ar: 'مدير الورشة',
    briefing: ['Prioritize blocking work orders and service due dates. Coordinate replacement capacity with dispatch.',
      'أعطِ الأولوية لأوامر العمل المانعة ومواعيد الصيانة. نسّق السعة البديلة مع فريق الإرسال.'] },
  { value: 'COMMERCIAL', en: 'Commercial Manager', ar: 'المدير التجاري',
    briefing: ['Review deliveries awaiting proof or invoicing and reconcile the day’s issued documents.',
      'راجع عمليات التسليم التي تنتظر الإثبات أو الفوترة وطابق المستندات الصادرة اليوم.'] },
  { value: 'EXECUTIVE', en: 'Executive Management', ar: 'الإدارة التنفيذية',
    briefing: ['Review trip execution, fleet readiness and the exceptions that need management attention.',
      'راجع تنفيذ الرحلات وجاهزية الأسطول والاستثناءات التي تتطلّب متابعة الإدارة.'] },
] as const

type FocusMode=(typeof focusModes)[number]['value']

export function ControlTowerWorkspace({ tenantId, branchId, userId, locale, permissions, page, screen, title, canNavigate, onNavigate,
  onOrder, enabledFeatures, workflow, assistantSuspended }: ControlTowerProps) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [history,setHistory]=useState(7)
  const [horizon,setHorizon]=useState(7)
  const [version,setVersion]=useState(0)
  const [auto,setAuto]=useState(true)
  const [drill,setDrill]=useState<DrillSelection>()
  const base='/api/v1/tenants/'+tenantId+'/branches/'+branchId+'/control-tower'
  const suffix=page==='live'?'/live':page==='forecast'?'/forecast?days='+horizon
    : '/overview?days='+(page==='overview' ? '30' : '7')+'&includeRecent=false'
  const revenueEnabled=enabledFeatures?.['workspace.executiveDashboardRevenue']===true
  const overviewPage=page==='overview'||page==='role'
  const result=useControlRead<ControlOverview|ControlLive|ControlForecast>(base+suffix,overviewPage ? `${version}:${revenueEnabled}` : version)
  const record=result?.data
  const showRevenue=revenueEnabled && permissions.includes('finance.view')
    && !!record && 'revenueVisible' in record && record.revenueVisible===true
  const hideRevenueDrill=!showRevenue && drill?.type==='register' && drill.register==='issued-revenue'
  const refresh=()=>setVersion(value=>value+1)
  const view={locale,permissions,onNavigate,canNavigate,onDrill:setDrill}
  const scopedView={...view,preferenceScope:`${userId}:${tenantId}`}

  useEffect(()=>{
    if (hideRevenueDrill) setDrill(undefined)
  },[hideRevenueDrill])

  useEffect(()=>{
    if (page!=='live' || !auto) return
    const timer=window.setInterval(()=>setVersion(value=>value+1),30000)
    return ()=>window.clearInterval(timer)
  },[page,auto])

  return <>
    <PrototypeHero screen={screen} title={title} locale={locale}>
      {record && <Freshness data={record.freshness} locale={locale} />}
      <button type="button" className="refresh" onClick={refresh}>{l('⟳ Refresh','⟳ تحديث')}</button>
    </PrototypeHero>
    {workflow}
    <div className="tr-workspace ct-workspace" dir={locale==='ar'?'rtl':'ltr'}>
    {result?.error != null ? <Block title={l('Workspace data','بيانات مساحة العمل')}><p className="tr-error" role="alert">{errorText(result.error,locale)}</p></Block>
      : !record ? <Block title={l('Workspace data','بيانات مساحة العمل')}><Empty locale={locale}>{l('Loading branch records…','جارٍ تحميل سجلات الفرع…')}</Empty></Block>
      : 'trend' in record ? page==='overview'
        ? <ExecutiveDashboard {...view} data={{...record,trend:record.trend.slice(-history)}} base={base} version={version} history={history}
          onHistory={setHistory} showRevenue={showRevenue} />
        : <RoleDashboard {...view} data={record} base={base} version={version} showRevenue={showRevenue} allowAssistant={enabledFeatures?.['ai.assistant'] === true} />
      : 'trips' in record ? <LiveOperations {...view} data={record} base={base} version={version} auto={auto} setAuto={setAuto} />
      : <Forecasting {...scopedView} data={record} horizon={horizon} setHorizon={setHorizon} base={base} version={version}
        onOrder={onOrder} enabledFeatures={enabledFeatures} assistantSuspended={assistantSuspended} />}
    {drill && !hideRevenueDrill && <ControlDrilldown selection={drill} base={base} locale={locale} permissions={permissions}
      onNavigate={onNavigate} onDrill={setDrill} onClose={()=>setDrill(undefined)} />}
    </div>
  </>
}

function Freshness({ data,locale }: { data:ControlFreshness; locale:Locale }) {
  return <p className="ct-freshness">
    {label(locale,'Last refreshed','آخر تحديث')}
    <time dateTime={data.fetchedAt}>{localControlTime(data.fetchedAt,locale,data.timezone)}</time>
  </p>
}

function RoleDashboard({ data,base,version,locale,permissions,onNavigate,canNavigate,onDrill,allowAssistant,showRevenue }: ViewProps&{
  data:ControlOverview; base:string; version:number; allowAssistant:boolean; showRevenue:boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  const [focus,setFocus]=useState<FocusMode>('OPERATIONS')
  const [alertFilter,setAlertFilter]=useState<RoleExceptionFilter>()
  const exceptions=useRef<HTMLDivElement>(null)
  const {metrics,fleet}=data
  const role=focusModes.find(item=>item.value===focus) ?? focusModes[0]
  const alertGroup=focus==='TRANSPORT' ? 'OPERATIONS' : focus==='FLEET' ? 'FLEET' : undefined
  const alertKinds=alertFilter && alertFilter!=='CRITICAL' ? alertFilter
    : focus==='WORKSHOP' ? 'SERVICE_DUE,WORKSHOP_BLOCK' : focus==='COMMERCIAL' ? 'AWAITING_INVOICE,MISSING_POD' : undefined
  const alertSeverity=alertFilter==='CRITICAL' ? 'CRITICAL' : undefined
  const alerts=data.alerts.filter(alert=>{
    if (focus==='TRANSPORT') return alert.group==='OPERATIONS'
    if (focus==='FLEET') return alert.group==='FLEET'
    if (focus==='WORKSHOP') return alert.kind==='SERVICE_DUE'||alert.kind==='WORKSHOP_BLOCK'
    if (focus==='COMMERCIAL') return alert.group==='COMMERCIAL'||alert.kind==='MISSING_POD'
    return true
  })
  const critical=alerts.filter(alert=>alert.severity==='CRITICAL')
  const matching=alertFilter==='CRITICAL' ? critical : alertFilter ? alerts.filter(alert=>alert.kind===alertFilter) : alerts
  function reviewExceptions() {
    exceptions.current?.focus({preventScroll:true})
    exceptions.current?.scrollIntoView({block:'start'})
  }
  function openExceptions(filter:RoleExceptionFilter) {
    setAlertFilter(filter)
    reviewExceptions()
  }
  const records=(title:string,value:number,register:Metric['register'],permission:string):Metric[] =>
    permissions.includes(permission) ? [{title,value:n(value),register}] : []
  const alertCount=(kind:AlertKind,title:string,permission:string):Metric[] =>
    permissions.includes(permission) ? [{title,value:n(totalAlerts(alerts.filter(alert=>alert.kind===kind))),onSelect:()=>openExceptions(kind)}] : []
  const transport='transport.view', vehicles='fleet.view', care='fleet_care.view'
  const active=records(l('Trips running','الرحلات الجارية'),metrics.activeTrips,'active-trips',transport)
  const late=records(l('Late or at risk','متأخرة أو معرضة للتأخير'),metrics.delayedTrips,'delayed-trips',transport)
  const ready=records(l('Available vehicles','المركبات المتاحة'),fleet.available,'available-vehicles',vehicles)
  const unavailable=records(l('Vehicles unavailable','المركبات غير المتاحة'),fleet.workshop+fleet.unavailable,'unavailable-vehicles',vehicles)
  const pod=records(l('Missing proof of delivery','إثبات تسليم مفقود'),metrics.missingPod,'missing-pod',transport)
  const service=alertCount('SERVICE_DUE',l('Service due','صيانة مستحقة'),care)
  const revenue:Metric[] = !showRevenue || metrics.issuedNetRevenue==null ? [] : [{
    title:l('Issued net revenue today','صافي الإيراد المفوتر اليوم'),
    value:money(metrics.issuedNetRevenue,locale,data.freshness.currency),register:'issued-revenue',
  }]
  const values:Record<FocusMode,Metric[]>={
    OPERATIONS:[
      ...late,...records(l('Orders unassigned','طلبات غير مخصصة'),metrics.unassignedOrders,'unassigned-orders',transport),...unavailable,
      {title:l('Critical alerts listed','التنبيهات الحرجة المعروضة'),value:n(critical.length),onSelect:()=>openExceptions('CRITICAL')},
    ],
    TRANSPORT:[
      ...active,...late,...records(l('Orders to plan','طلبات للتخطيط'),metrics.ordersToDispatch,'dispatch-orders',transport),...pod,
    ],
    FLEET:[...ready,...service,...alertCount('COMPLIANCE_DUE',l('Compliance due','امتثال مستحق'),vehicles),
      ...alertCount('FUEL_REVIEW',l('Fuel reviews','مراجعات الوقود'),care)],
    WORKSHOP:[
      ...records(l('Open workshop jobs','أعمال الورشة المفتوحة'),metrics.workshopJobs,'workshop',care),
      ...service,...alertCount('WORKSHOP_BLOCK',l('Dispatch holds','حالات إيقاف الإرسال'),care),...unavailable,
    ],
    COMMERCIAL:[...alertCount('AWAITING_INVOICE',l('Deliveries awaiting invoice','عمليات تسليم بانتظار الفوترة'),'finance.view'),
      ...pod,...revenue],
    EXECUTIVE:[...active,...late,...ready,...revenue],
  }
  return <>
    <div className="ct-role-selector">
      <h2>{l('Workspace role','دور مساحة العمل')}</h2>
      <select className="field" aria-label={l('Workspace role','دور مساحة العمل')} value={focus}
        onChange={event=>{setFocus(event.target.value as FocusMode);setAlertFilter(undefined)}}>
        {focusModes.filter(mode=>mode.value!=='COMMERCIAL'||permissions.includes('finance.view')).map(mode=>
          <option key={mode.value} value={mode.value}>{label(locale, mode.en, mode.ar)}</option>)}
      </select>
    </div>
    {values[focus].length>0 && <MetricTiles values={values[focus]} permissions={permissions} onDrill={onDrill}/>}
    <DashboardLayout dashboard="role" locale={locale} chartClassName="ct-role-overview" charts={[
      {id:'exceptions',content:
        <RoleExceptionChart alerts={alerts} matching={matching} filter={alertFilter} locale={locale}
          onFilter={setAlertFilter} onReview={reviewExceptions}/>},
    ]} aside={<Block className="ct-insight-card" title={'✧ '+l('Role briefing','موجز الدور')+' · '+label(locale, role.en, role.ar)}>
        <p>{l(role.briefing[0],role.briefing[1])}</p>
        {canNavigate('AI & Forecasting') && <button className="primary" type="button" onClick={()=>onNavigate?.('AI & Forecasting')}>
          {allowAssistant ? l('Open AI operations assistant','فتح مساعد العمليات الذكي') : l('Review forecasts','مراجعة التوقعات')}</button>}
      </Block>} />
    <div className="ct-exception-target ct-role-exception-target" ref={exceptions} tabIndex={-1}
      aria-label={l('Exceptions requiring action','استثناءات تتطلب إجراءً')}>
      <Block title={l('Exceptions requiring action','استثناءات تتطلب إجراءً')} className="ct-compact-alerts"
        actions={alertFilter && <button className="small-button" type="button" onClick={()=>setAlertFilter(undefined)}>
          {l('Show all exceptions','عرض جميع الاستثناءات')}</button>}>
        <AlertRegister key={focus+'/'+(alertFilter ?? '')} base={base} revision={version} group={alertGroup} kinds={alertKinds}
          severity={alertSeverity} locale={locale} permissions={permissions} onNavigate={onNavigate} onDrill={onDrill}/>
      </Block>
    </div>
  </>
}

function LiveOperations({ data,base,version,locale,permissions,onNavigate,onDrill,auto,setAuto }: ViewProps&{
  data:ControlLive; base:string; version:number; auto:boolean; setAuto:(value:boolean)=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  const [status,setStatus]=useState<LiveDelayFilter>('')
  const [tripId,setTripId]=useState('')
  const [selectedGridTrip,setSelectedGridTrip]=useState<ControlTrip>()
  const [showAlerts,setShowAlerts]=useState(false)
  const [mapView,setMapView]=useState<LiveMapView>('fleet')
  const map=useRef<HTMLDivElement>(null)
  const page=useServerRegister<ControlTrip>({
    endpoint:base+'/register/live-trips/page',locale,revision:version,scope:{delay:status},filename:'live-trips.xlsx',
  })
  const search=page.search.trim().toLocaleLowerCase()
  const columns=[
    {key:'reference',label:appText(locale,'Trip','الرحلة','Trajet'),kind:'text'},
    {key:'vehicle',label:appText(locale,'Vehicle and driver','المركبة والسائق','Véhicule et conducteur'),kind:'text'},
    {key:'lastStop',label:appText(locale,'Last recorded stop','آخر محطة مسجلة','Dernier arrêt enregistré'),kind:'text'},
    {key:'nextStop',label:appText(locale,'Next stop and ETA','المحطة التالية والوصول المتوقع','Prochain arrêt et heure d’arrivée'),kind:'text'},
    {key:'progress',label:appText(locale,'Progress','التقدم','Progression'),kind:'number'},
  ] as const
  const grid=page.grid([...columns, {key:'status',label:appText(locale,'Status','الحالة','Statut'),kind:'text'},
    {key:'latestEta',label:appText(locale,'Estimated arrival','الوصول المتوقع','Arrivée estimée'),kind:'date'}],columns.map(column=>column.key))
  const alerts=data.alerts.filter(alert=>alert.group==='OPERATIONS')
  const trips=data.trips.filter(trip=>(!status || (status==='DELAYED'?trip.delayed:!trip.delayed)) &&
    (!search || [trip.reference,trip.vehicleCode,trip.driverName,trip.lastStop,trip.nextStop].some(value=>value?.toLocaleLowerCase().includes(search))))
  const mapTrips=mapView==='stops' && selectedGridTrip && !trips.some(row=>row.id===selectedGridTrip.id)
    ? [...trips,selectedGridTrip] : trips
  const trip=mapTrips.find(row=>row.id===tripId) ?? mapTrips[0]
  function filterTrips(value:LiveDelayFilter) {
    setStatus(value)
    setMapView('fleet')
    setSelectedGridTrip(undefined)
    grid.onPageChange(1)
  }
  function showStops(id:string,row?:ControlTrip) {
    setTripId(id)
    setMapView('stops')
    setSelectedGridTrip(row)
    map.current?.focus()
  }
  return <>
    <MetricTiles permissions={permissions} onDrill={onDrill} values={[
      {title:l('Active trips','الرحلات النشطة'),value:n(data.metrics.activeTrips),icon:'⇄',register:'active-trips'},
      {title:l('On schedule','حسب الجدول'),value:n(data.metrics.activeTrips-data.metrics.delayedTrips),
        icon:'✓',help:l('No recorded delay','دون تأخير مسجّل'),register:'on-schedule'},
      {title:l('Delayed or at risk','متأخرة أو معرضة للتأخير'),value:n(data.metrics.delayedTrips),icon:'◷',register:'delayed-trips'},
      {title:l('Unassigned orders','طلبات غير مخصصة'),value:n(data.metrics.unassignedOrders),icon:'▤',register:'unassigned-orders'},
    ]}/>
    <DashboardLayout dashboard="live" locale={locale} chartClassName="live-dashboard-charts" charts={[
      {id:'status',content:
        <LiveStatusChart metrics={data.metrics} loaded={data.trips.length} filter={status} onFilter={filterTrips} locale={locale}/>},
      {id:'stops',content:
        <LiveProgressChart trips={trips} selectedId={mapView==='stops'?trip?.id:undefined} onTrip={showStops} locale={locale}/>},
    ]}/>
    <div className="live-operations-overview">
      <div className="live-map-target ct-scroll-target" ref={map} tabIndex={-1} aria-label={l('Fleet map','خريطة الأسطول')}>
        <LiveFleetMap trips={mapTrips} trip={trip} mode={mapView} onTrip={id=>{setTripId(id);setSelectedGridTrip(undefined)}} onMode={setMapView} base={base}
          positions={status ? [] : data.positions?.filter(row => !search || row.vehicleCode.toLocaleLowerCase().includes(search))}
          activeVehicleIds={data.trips.flatMap(row => row.vehicleId ? [row.vehicleId] : [])}
          version={version} freshness={data.freshness} locale={locale} auto={auto} onAuto={setAuto} onDrill={onDrill}/>
      </div>
      <Block title={l('Exceptions & alerts','الاستثناءات والتنبيهات')} className="ct-compact-alerts ct-live-alerts"
        actions={<span className="ct-severity" data-level={alerts.length?'HIGH':undefined}>
          {n(totalAlerts(alerts))} {l('active','نشط')}</span>}>
        <AlertList alerts={alerts} locale={locale} permissions={permissions} onNavigate={onNavigate} onDrill={onDrill}/>
        <button className="small-button" type="button" aria-expanded={showAlerts} onClick={()=>setShowAlerts(value=>!value)}>
          {showAlerts ? appText(locale,'Close exception register','إغلاق سجل الاستثناءات','Fermer le registre des exceptions')
            : appText(locale,'Open exception register','فتح سجل الاستثناءات','Ouvrir le registre des exceptions')}
        </button>
      </Block>
    </div>
    {showAlerts && <Block title={l('Operational exceptions','استثناءات العمليات')}>
      <AlertRegister base={base} revision={version} group="OPERATIONS" locale={locale} permissions={permissions}
        onNavigate={onNavigate} onDrill={onDrill}/>
    </Block>}
    <Block title={l('Trips requiring attention','رحلات تتطلب متابعة')}
      text={l('Search dispatched and in-transit trips by vehicle, driver or recorded stop.',
        'ابحث عن الرحلات المرسلة والجارية حسب المركبة أو السائق أو المحطة المسجلة.')}>
      <div className="tr-filters">
        <TextField title={l('Trip, vehicle, driver or stop','رحلة أو مركبة أو سائق أو محطة')} type="search" value={page.search} onChange={event=>page.setSearch(event.target.value)} />
        <SelectField title={l('Delay filter','تصفية حسب التأخير')} value={status} onChange={event=>filterTrips(event.target.value as LiveDelayFilter)}>
          <option value="">{l('All active trips','كل الرحلات النشطة')}</option>
          <option value="DELAYED">{l('Delayed or at risk','متأخرة أو معرضة للتأخير')}</option>
          <option value="OTHER">{l('No recorded delay','دون تأخير مسجّل')}</option>
        </SelectField>
      </div>
      {page.error && <p className="tr-error" role="alert">{page.error}</p>}
      <div className="table-scroll"><GridTable gridId="live-trips" className="ct-table" remote={grid} aria-busy={page.loading}>
        <thead><tr>{columns.map(column=><th key={column.key} scope="col" data-grid-query={column.key}>{column.label}</th>)}</tr></thead>
        <tbody>{page.rows.length ? page.rows.map(trip=><tr key={trip.id}>
          <td><button className="text-button" type="button" onClick={()=>onDrill({type:'trip',id:trip.id})}>{trip.reference}</button>
            <small><Status value={trip.status} locale={locale} /></small>
            {trip.delayed && trip.status!=='DELAYED'&&<small className="ct-severity" data-level="HIGH">{l('At risk','معرضة للتأخير')}</small>}</td>
          <td>{trip.vehicleCode??'—'}<small>{trip.driverName}</small></td>
          <td>{trip.lastStop??l('Awaiting stop activity','بانتظار تسجيل المحطة')}<small>{localControlTime(trip.lastStopAt,locale)}</small></td>
          <td>{trip.nextStop??'—'}<small>{localControlTime(trip.latestEta,locale)}</small></td>
          <td>{n(trip.completedStops)} / {n(trip.totalStops)} {l('stops','محطات')}
            <button className="small-button live-map-trigger" type="button" onClick={()=>showStops(trip.id,trip)}>{l('Show on map','عرض على الخريطة')}</button></td>
        </tr>) : <tr><td colSpan={columns.length}><Empty locale={locale}>{page.loading
          ? l('Loading records…','جارٍ تحميل السجلات…') : l('No active trips match this view.','لا توجد رحلات نشطة تطابق هذا العرض.')}</Empty></td></tr>}</tbody>
      </GridTable></div>
    </Block>
    <LiveDeliveryCharts base={base} locale={locale} version={version} />
  </>
}

function Forecasting({ data,locale,permissions,onNavigate,canNavigate,onDrill,horizon,setHorizon,base,version,onOrder,enabledFeatures,preferenceScope,assistantSuspended }: ScopedViewProps&{
  data:ControlForecast; horizon:number; setHorizon:(days:number)=>void; base:string; version:number; onOrder?: (id: string)=>void
  enabledFeatures?: EnabledFeatures
  assistantSuspended?: boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const branchBase=base.slice(0,-'/control-tower'.length)
  const totalBooked=data.points.reduce((sum,row)=>sum+row.bookedOrders,0)
  const demand=data.points.reduce((sum,row)=>sum+row.demand,0)
  const insufficient=data.points.every(row=>row.historyProjection==null)
  const n=(value:number|null|undefined)=>formattedNumber(value,locale)
  const eligible=data.assignmentHints.length
  const assignment=data.assignmentHints[0]
  const count=(kind:AlertKind)=>n(totalAlerts(data.alerts.filter(alert=>alert.kind===kind)))
  const careVisible=permissions.includes('fleet_care.view')
  const maintenance=l(`${count('SERVICE_DUE')} service alerts and ${count('WORKSHOP_BLOCK')} workshop dispatch holds.`,
    `تنبيهات الصيانة ${count('SERVICE_DUE')}، وحالات إيقاف الإرسال من الورشة ${count('WORKSHOP_BLOCK')}.`)
  const fuel=l(`${count('FUEL_REVIEW')} fuel transactions flagged for review.`,
    `معاملات الوقود المحددة للمراجعة ${count('FUEL_REVIEW')}.`)
  const insights=[
    {key:'dispatch',icon:'✧',title:l('Dispatch optimizer','تحسين الإرسال'),
      text:assignment ? <>
        {l('Suggested starting point','اقتراح للبدء')} · <bdi>{assignment.orderReference}</bdi> ↔ <bdi>{assignment.vehicleCode}</bdi>
        <br />{l(`${n(eligible)} eligible assignment suggestions.`,`اقتراحات التخصيص المؤهلة ${n(eligible)}.`)}
      </> : l('No eligible assignments in the current branch view.','لا توجد تخصيصات مؤهلة في عرض الفرع الحالي.'),
      target:'Loads & Planning', action:l('Review load plan','مراجعة خطة الحمولة')},
    ...(careVisible ? [
      {key:'maintenance',icon:'⚙',title:l('Predictive maintenance','الصيانة التنبؤية'),text:maintenance,
        target:'Workshop & Maintenance',action:l('Open workshop','فتح الورشة')},
      {key:'fuel',icon:'⛽',title:l('Fuel anomaly watch','متابعة انحرافات الوقود'),text:fuel,
        target:'Fuel',action:l('Review fuel','مراجعة الوقود')},
    ] : []),
  ]
  return <>
    {enabledFeatures?.['ai.assistant'] === true && permissions.includes('transport.view') && <AskTmsOne locale={locale}
      base={base} version={version} preferenceScope={preferenceScope} canBill={permissions.includes('finance.view')} openOrder={onOrder} suspendVoice={assistantSuspended}
      canDraft={permissions.includes('transport.create') && enabledFeatures?.['ai.agents'] !== false}
      navigateAction={(screen,id)=>{
        if (screen==='orders' && id && onOrder) onOrder(id)
        else if (screen==='Route Optimization' && id) onDrill({type:'trip',id})
        else if (canNavigate(screen)) onNavigate?.(screen)
      }}
      openTrip={id=>onDrill({type:'trip',id})} openBilling={canNavigate('Customer Billing') ? ()=>onNavigate?.('Customer Billing') : undefined}
      openOrders={canNavigate('Orders') ? ()=>onNavigate?.('Orders') : undefined} topics={[
      {title:l('Pickup demand','طلب الاستلام'),answer:insufficient
        ? l(`${n(totalBooked)} pickups are booked in this horizon. More history is needed for a demand estimate.`,
          `عدد عمليات الاستلام المحجوزة ${n(totalBooked)}. يلزم مزيد من السجل لتقدير الطلب.`)
        : l(`Plan for ${n(demand)} pickups, including ${n(totalBooked)} already booked.`,
          `الطلب المستخدم للتخطيط ${n(demand)}، ويشمل ${n(totalBooked)} عملية استلام محجوزة.`)},
      {title:l('Delivery risks','مخاطر التسليم'),answer:l(
        `${count('DELAYED_TRIP')} active trips are delayed or at risk. ${count('MISSING_POD')} deliveries need proof follow-up.`,
        `الرحلات المتأخرة أو المعرّضة للتأخير ${count('DELAYED_TRIP')}، وعمليات التسليم التي تتطلّب متابعة الإثبات ${count('MISSING_POD')}.`)},
      ...(careVisible ? [
        {title:l('Fleet maintenance','صيانة الأسطول'),answer:maintenance},
        {title:l('Fuel review','مراجعة الوقود'),answer:fuel},
      ] : []),
    ]} />}
    <div className="ct-forecast-cards">
      {insights.map(insight=><article key={insight.key} className="panel ct-insight-card">
        <h2><span className="ct-insight-icon" aria-hidden="true">{insight.icon}</span>{insight.title}</h2>
        <p>{insight.text}</p>
        {canNavigate(insight.target) && <button className={insight.key==='dispatch'?'primary':'secondary'} type="button"
          onClick={()=>onNavigate?.(insight.target)}>{insight.action}</button>}
      </article>)}
    </div>
    {enabledFeatures?.['ai.agents'] !== false && <OperationsAgents base={branchBase+'/operations-agents'} locale={locale} version={version}
      canHistory={permissions.includes('audit.history')} onNavigate={onNavigate}/>}
    <LtlForecast base={branchBase+'/transport'} locale={locale} revision={version} onOrder={onOrder}/>
    <details className="panel ct-forecast-details">
    <summary>{l('Forecast details and supporting records','تفاصيل التوقع والسجلات المؤيدة')}</summary>
    <div className="ct-forecast-detail-content">
    <Metrics entries={[
      {label:l('Booked pickups in horizon','عمليات الاستلام المحجوزة خلال الفترة'),value:n(totalBooked)},
      {label:l('Estimated pickup demand','الطلب التقديري للاستلام'),value:insufficient?'—':n(demand)},
      {label:l('Available vehicles','المركبات المتاحة'),value:n(data.readyVehicles)},
      {label:l('Available drivers','السائقون المتاحون'),value:n(data.readyDrivers)},
    ]}/>
    <Block title={l('Demand and capacity outlook','توقعات الطلب والسعة')}
      text={l('Estimates use pickup history and current resource readiness. Figures refresh from the branch records.',
        'تعتمد التقديرات على سجل الاستلام وجاهزية الموارد الحالية. تُحدّث الأرقام من سجلات الفرع.')}
      actions={<SelectField title={l('Forecast horizon','أفق التوقع')} value={horizon} onChange={event=>setHorizon(Number(event.target.value))}>
        <option value={7}>{l('7 days','7 أيام')}</option><option value={14}>{l('14 days','14 يوماً')}</option>
      </SelectField>}>
      <p className="tr-note">{insufficient
        ? l('The last 28 days contain fewer than seven pickup dates with activity. The outlook shows booked demand until there is enough history.',
          'تتضمن آخر 28 يوماً أقل من سبعة أيام فيها عمليات استلام. يعرض التوقع الطلب المحجوز حتى تتوفر بيانات تاريخية كافية.')
        : l('Estimated demand uses the higher of booked pickups or the average for the same weekday in the previous four weeks.',
          'يستخدم الطلب المقدر الأعلى بين الاستلام المحجوز ومتوسط اليوم نفسه في الأسابيع الأربعة السابقة.')}</p>
      <div className="table-scroll"><GridTable gridId="planning-demand" className="ct-table">
        <thead><tr><th scope="col">{l('Service date','تاريخ الخدمة')}</th><th scope="col">{l('Booked pickups','الاستلام المحجوز')}</th>
          <th scope="col">{l('Weekday estimate','تقدير يوم الأسبوع')}</th><th scope="col">{l('Demand used for planning','الطلب المستخدم للتخطيط')}</th>
          <th scope="col">{l('Indicative capacity','السعة الاسترشادية')}</th><th scope="col">{l('Estimated shortfall','العجز المقدر')}</th></tr></thead>
        <tbody>{data.points.map(row=><tr key={row.date}><td>{shortDate(row.date,locale)}</td><td>{n(row.bookedOrders)}</td>
          <td>{n(row.historyProjection)}</td><td>{n(row.demand)}</td><td>{n(row.orderCapacity)}</td>
          <td>{row.shortfall != null && row.shortfall>0 ? <span className="ct-severity" data-level="HIGH">{n(row.shortfall)}</span> : n(row.shortfall)}</td>
        </tr>)}</tbody>
      </GridTable></div>
      <details className="ct-data-table"><summary>{l('Calculation and evidence','الحساب والأدلة')}</summary>
        <p>{n(data.historicalOrders)} {l('observed pickups over','عملية استلام مرصودة خلال')} {n(data.lookbackDays)} {l('days','يوماً')} · {n(data.nonzeroDemandDays)} {l('days with pickups','أيام فيها عمليات استلام')}.</p>
        {data.observedOrdersPerTrip==null ? <p>{l('Indicative capacity needs recent completed trips with recorded deliveries.','تتطلب السعة الاسترشادية رحلات مكتملة مؤخراً ذات عمليات تسليم مسجلة.')}</p>
          : <p>{l('Capacity assumes one trip per available vehicle and driver pair per day, multiplied by the average deliveries per completed trip.',
            'تفترض السعة رحلة واحدة يومياً لكل زوج من مركبة وسائق متاحين مضروبة في متوسط عمليات التسليم لكل رحلة مكتملة.')}
            {' ' + n(data.observedOrdersPerTrip) + ' ' + l('deliveries per trip from','عملية تسليم لكل رحلة من')} {n(data.completedTrips)} {l('completed trips.','رحلات مكتملة.')}</p>}
        <p>{l('Use the estimate to prioritize planning. Confirm equipment, working hours, loading and pickup windows before dispatch.',
          'استخدم التقدير لتحديد أولويات التخطيط. تحقق من المعدات وساعات العمل والتحميل ومواعيد الاستلام قبل الإرسال.')}</p>
      </details>
    </Block>
    <Block title={l('Vehicle assignment suggestions','اقتراحات تخصيص المركبات')}
      text={l('Suggestions match near-term unassigned orders to ready vehicle equipment and capacity. Dispatch confirms each assignment.',
        'تطابق الاقتراحات الطلبات غير المخصصة قريباً مع تجهيزات المركبات الجاهزة وسعتها. يؤكد التنسيق كل تخصيص.')}
      actions={<SourceButton screen="Loads & Planning" locale={locale} permissions={permissions} onNavigate={onNavigate}/>}>
      {data.assignmentHints.length ? <div className="table-scroll"><GridTable gridId="assignment-hints" className="ct-table">
        <thead><tr><th scope="col">{l('Order and pickup','الطلب والاستلام')}</th><th scope="col">{l('Route','المسار')}</th>
          <th scope="col">{l('Equipment','المعدات')}</th><th scope="col">{l('Suggested vehicle','المركبة المقترحة')}</th></tr></thead>
        <tbody>{data.assignmentHints.map(row=><tr key={row.orderId}>
          <td><b>{row.orderReference}</b><small>{localControlTime(row.pickupAt,locale)}</small></td>
          <td>{row.pickupLocation} → {row.deliveryLocation}</td><td>{choiceLabel(equipmentOptions,row.equipment,locale)}</td>
          <td><b>{row.vehicleCode}</b><small>{row.vehicleName}</small></td>
        </tr>)}</tbody>
      </GridTable></div> : <Empty locale={locale}>{l('No eligible suggestions in the current branch view.','لا توجد اقتراحات مؤهلة في عرض الفرع الحالي.')}</Empty>}
    </Block>
    <Block title={l('Evidence-based recommendations','توصيات مبنية على الأدلة')}
      text={l('Rules evaluate current trip, compliance, maintenance and billing records.','تقيّم القواعد سجلات الرحلات والامتثال والصيانة والفوترة الحالية.')}>
      <AlertList alerts={data.alerts} locale={locale} permissions={permissions} onNavigate={onNavigate} onDrill={onDrill} detail/>
    </Block>
    </div>
    </details>
  </>
}
