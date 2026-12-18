import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { KeyboardEvent } from 'react'
import { AlertRegister, MetricTiles } from './control-tower-detail'
import type { ControlNavigate, Metric, OpenDrill } from './control-tower-detail'
import { alertConfig, shortDate, totalAlerts } from './control-tower-model'
import type { ControlOverview, ControlRegister, RecentTrip } from './control-tower-model'
import { formatLocale, formattedNumber, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty } from './transport-ui'
import { DashboardLayout } from './dashboard-layout'
import { useServerRegister } from './server-register'
import { appText } from './app-locale'
import './executive-dashboard.css'

type DashboardAccess = {
  locale: Locale; permissions: string[]; onNavigate?: ControlNavigate; canNavigate: (target: string) => boolean; onDrill: OpenDrill
}

export function ExecutiveDashboard({ data,base,version,locale,permissions,onNavigate,canNavigate,onDrill,history,onHistory,showRevenue }: DashboardAccess & {
  data: ControlOverview; base: string; version: number; history: number; onHistory: (days: number) => void; showRevenue: boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  const { metrics,fleet,alerts,freshness }=data
  const trendTitle=showRevenue ? l('Trips & revenue trend','اتجاه الرحلات والإيراد') : l('Trip activity trend','اتجاه حركة الرحلات')
  const [showAlerts,setShowAlerts]=useState(false)
  const exceptionHeading=useRef<HTMLHeadingElement>(null)
  useEffect(()=>{
    if (showAlerts) exceptionHeading.current?.focus()
  },[showAlerts])
  const utilization=fleet.total ? Math.round(fleet.busy/fleet.total*100) : 0
  const alertCount=totalAlerts(alerts)
  const canForecast=canNavigate('AI & Forecasting')
  const values: Metric[]=[
    {title:l('Trips in progress','الرحلات قيد التنفيذ'),value:n(metrics.activeTrips),icon:'⇄',help:n(metrics.delayedTrips)+' '+l('delayed or at risk','متأخرة أو معرضة للتأخير'),register:'active-trips'},
    {title:l('Available trucks','الشاحنات المتاحة'),value:n(fleet.available),icon:'▣',help:n(utilization)+'% '+l('fleet utilization','استخدام الأسطول'),register:'available-vehicles'},
    {title:l('Orders to dispatch','الطلبات بانتظار الإرسال'),value:n(metrics.ordersToDispatch),icon:'▤',help:n(metrics.unassignedOrders)+' '+l('awaiting assignment','بانتظار التكليف'),register:'dispatch-orders'},
    {title:l('Workshop jobs','أعمال الورشة'),value:n(metrics.workshopJobs),icon:'⚙',help:n(fleet.workshop)+' '+l('vehicles in workshop','مركبات في الورشة'),register:'workshop'},
    {title:l('Open exceptions','الاستثناءات المفتوحة'),value:n(alertCount),icon:'⚠',help:l('View exceptions by priority','عرض الاستثناءات حسب الأولوية'),onSelect:()=>setShowAlerts(true)},
  ]
  if (showRevenue && metrics.issuedNetRevenue!=null) values.push({
    title:l("Today’s net revenue",'صافي إيرادات اليوم'),value:money(metrics.issuedNetRevenue,locale,freshness.currency),
    icon:'↗',help:l('Issued invoices, excluding tax','الفواتير الصادرة دون الضريبة'),register:'issued-revenue',
  })
  return <div className="ct-executive">
    <MetricTiles values={values} permissions={permissions} onDrill={onDrill} />
    <DashboardLayout dashboard="executive" locale={locale} chartClassName="ct-executive-grid" charts={[
      {id:'trend',content:
        <ExecutiveTrend key={showRevenue ? 'with-revenue' : 'trip-activity'} data={data} locale={locale}
          history={history} onHistory={onHistory} permissions={permissions} onDrill={onDrill}
          title={trendTitle} showRevenue={showRevenue} />},
      {id:'fleet',content:
        <ExecutiveFleet fleet={fleet} locale={locale} canViewFleet={permissions.includes('fleet.view')} onDrill={onDrill} />},
    ]}/>
    <div className="ct-executive-bottom">
      {permissions.includes('transport.view') && <RecentActivity base={base} version={version} locale={locale}
        onDrill={onDrill} onNavigate={onNavigate} />}
      <div className="ct-executive-side">
        <Block className="ct-exec-priority" title={l('Priority actions','الإجراءات ذات الأولوية')} actions={
          <button className="ct-priority-count" type="button" aria-label={l('All open exceptions','كل الاستثناءات المفتوحة')}
            onClick={()=>setShowAlerts(true)}>{n(alertCount)}</button>}>
          {alerts.length ? <ul className="ct-priority-list">{alerts.slice(0,3).map(alert=>{
            const config=alertConfig[alert.kind]
            const open=()=>{
              if(alert.tripId && permissions.includes('transport.view')) onDrill({type:'trip',id:alert.tripId})
              else if(canNavigate(config.screen)) onNavigate?.(config.screen)
              else setShowAlerts(true)
            }
            const summary=alert.kind==='DELAYED_TRIP' && alert.quantity!=null ? n(alert.quantity)+' '+l('min late','دقيقة تأخير') : alert.subject
            return <li key={alert.kind+alert.entityId}><button type="button" onClick={open}>
              <i data-level={alert.severity} aria-hidden="true" /><span><b>{l(...config.title)}</b>
              <small><bdi>{alert.reference}</bdi>{summary ? ' · '+summary : ''}</small></span><span aria-hidden="true">›</span>
            </button></li>
          })}</ul> : <Empty locale={locale}>{l('No exceptions need attention.','لا توجد استثناءات تتطلب الانتباه.')}</Empty>}
          {canForecast && <button className="small-button" type="button" onClick={()=>onNavigate?.('AI & Forecasting')}>✧ {l('AI recommendations','توصيات الذكاء الاصطناعي')}</button>}
        </Block>
        <Block className="ct-exec-briefing" title={l('tmsOne.ai · Daily briefing','tmsOne.ai · الموجز اليومي')}>
          <p>{l(
            `Fleet utilization is ${n(utilization)}%. ${n(metrics.delayedTrips)} trips are delayed or at risk and ${n(metrics.unassignedOrders)} orders are awaiting assignment.`,
            `استخدام الأسطول ${n(utilization)}٪. عدد الرحلات المتأخرة أو المعرّضة للتأخير ${n(metrics.delayedTrips)}، وعدد الطلبات بانتظار التكليف ${n(metrics.unassignedOrders)}.`,
          )}</p>
          {canForecast && <button className="primary" type="button" onClick={()=>onNavigate?.('AI & Forecasting')}>{l('Review recommendations','مراجعة التوصيات')}</button>}
        </Block>
      </div>
    </div>
    {showAlerts && <section className="panel tr-panel ct-exceptions">
      <div className="panel-head tr-heading"><h2 tabIndex={-1} ref={exceptionHeading}>{l('Open exceptions','الاستثناءات المفتوحة')}</h2>
        <button className="small-button" type="button" onClick={()=>setShowAlerts(false)}>{l('Close','إغلاق')}</button></div>
      <AlertRegister base={base} revision={version} locale={locale} permissions={permissions} onNavigate={onNavigate} onDrill={onDrill} />
    </section>}
  </div>
}

type FleetRegister = Extract<ControlRegister, 'busy-vehicles' | 'available-vehicles' | 'unavailable-vehicles'>

function ExecutiveFleet({ fleet,locale,canViewFleet,onDrill }: {
  fleet: ControlOverview['fleet']; locale: Locale; canViewFleet: boolean; onDrill: OpenDrill
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  const percent=new Intl.NumberFormat(formatLocale(locale),{style:'percent',maximumFractionDigits:1})
  const share=(count:number)=>fleet.total>0 ? count/fleet.total : 0
  const [active,setActive]=useState<FleetRegister>('busy-vehicles')
  const [preview,setPreview]=useState<FleetRegister>()
  const segments=[
    { key:'busy-vehicles', tone:'busy', label:l('On trip','في رحلة'), count:fleet.busy },
    { key:'available-vehicles', tone:'ready', label:l('Available','متاحة'), count:fleet.available },
    { key:'unavailable-vehicles', tone:'blocked', label:l('Unavailable','غير متاحة'), count:fleet.workshop+fleet.unavailable },
  ] as const
  const selected=segments.find(segment=>segment.key===active) ?? segments[0]
  const current=segments.find(segment=>segment.key===preview) ?? selected
  const availableEnd=100*share(fleet.busy+fleet.available)
  const ringStyle={ background:fleet.total>0
    ? `conic-gradient(var(--fleet-busy) 0 ${100*share(fleet.busy)}%, var(--fleet-ready) 0 ${availableEnd}%, var(--fleet-blocked) 0)`
    : 'var(--rw-border)' }
  const center=<span className="ct-fleet-ring-center"><strong>{fleet.total ? percent.format(share(current.count)) : '—'}</strong>
    <small>{current.label}</small></span>
  const open=()=>onDrill({type:'register',register:selected.key})
  return <Block className="ct-exec-fleet" title={l('Fleet availability','توافر الأسطول')}
    actions={<span className="ct-panel-meta">{l('Branch fleet','أسطول الفرع')} · {n(fleet.total)}</span>}>
    {fleet.total ? <div className="ct-exec-availability" data-fleet-tone={current.tone}>
      <div className="ct-fleet-visual">
        {canViewFleet ? <button className="ct-ring ct-ring-action" type="button" style={ringStyle} aria-label={l('View vehicles: ','عرض المركبات: ')+selected.label}
          onClick={open}>{center}</button> : <div className="ct-ring" style={ringStyle}>{center}</div>}
      </div>
      <ul className="ct-exec-fleet-legend">
        {segments.map(segment=><li key={segment.key} data-fleet-tone={segment.tone}>
          <button type="button" data-fleet-segment={segment.key} aria-pressed={active===segment.key}
            onPointerEnter={event=>{if(event.pointerType==='mouse') setPreview(segment.key)}} onPointerLeave={()=>setPreview(undefined)}
            onFocus={()=>setPreview(segment.key)} onBlur={()=>setPreview(undefined)} onClick={()=>{setActive(segment.key);setPreview(undefined)}}>
            <span>{segment.label}</span><strong>{n(segment.count)}</strong><small>{percent.format(share(segment.count))}</small>
          </button>
        </li>)}
      </ul>
      {canViewFleet && <button type="button" className="small-button ct-fleet-records" onClick={open}>
        {l('View vehicles','عرض المركبات')} · {selected.label}
      </button>}
    </div> : <Empty locale={locale}>{l('No vehicles are registered for this branch.','لا توجد مركبات مسجلة لهذا الفرع.')}</Empty>}
  </Block>
}

function trendLimit(value:number) {
  if (value<=0) return 0
  const unit=10**Math.floor(Math.log10(value))
  return ([1,2,5,10].find(step=>step*unit>=value) ?? 10)*unit
}

type TrendScale = { min: number; max: number; zero: number }
type TrendMetric = 'trips' | 'revenue' | 'pickups'

function trendScale(values:number[], minimumPeak:number):TrendScale {
  const lowest=Math.min(0,...values)
  const min=lowest<0 ? -trendLimit(-lowest) : 0
  const max=Math.max(min===0 ? minimumPeak : 0,trendLimit(Math.max(0,...values)))
  return { min,max,zero:-min*100/(max-min) }
}

function TrendMark({ value,scale }: { value:number; scale:TrendScale }) {
  const height=Math.abs(value)*100/(scale.max-scale.min)
  return <span className="ct-exec-chart-track" aria-hidden="true">
    <i className="ct-chart-zero" style={{insetBlockEnd:scale.zero+'%'}} />
    {value!==0 && <i className="ct-chart-bar" data-negative={value<0 || undefined}
      style={{blockSize:height+'%',insetBlockEnd:(scale.zero-(value<0 ? height : 0))+'%'}} />}
  </span>
}

function TrendAxis({ scale,format }: { scale:TrendScale; format:(value:number)=>string }) {
  return <span className="ct-exec-axis">
    <small>{format(scale.max)}</small>
    {scale.min<0 && scale.max>0 && <small className="ct-exec-axis-zero" style={{insetBlockEnd:scale.zero+'%'}}>{format(0)}</small>}
    <small>{format(scale.min)}</small>
  </span>
}

function ExecutiveTrend({ data,locale,history,onHistory,permissions,onDrill,title,showRevenue }: {
  data: ControlOverview; locale: Locale; history: number; onHistory: (days: number) => void; permissions: string[]; onDrill: OpenDrill
  title: string; showRevenue: boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  const [showContext,setShowContext]=useState(false)
  const context=showRevenue ? 'revenue' : 'pickups'
  const metric=showContext ? context : 'trips'
  const compact=new Intl.NumberFormat(formatLocale(locale),{notation:'compact',maximumFractionDigits:1})
  const metrics={
    trips:{toggle:l('Trips','الرحلات'),label:l('Completed trips','الرحلات المكتملة'),field:'completedTrips'},
    revenue:{toggle:l('Revenue','الإيراد'),label:l('Net revenue','صافي الإيراد'),field:'issuedNetRevenue'},
    pickups:{toggle:l('Pickups','الاستلام'),label:l('Booked pickups','عمليات الاستلام المجدولة'),field:'orderedPickups'},
  } as const
  const value=(day:ControlOverview['trend'][number],key:TrendMetric)=>day[metrics[key].field]
  const values=data.trend.map(day=>value(day,metric) ?? 0)
  const scale=trendScale(values,1)
  const amount=(value:number|undefined,key:TrendMetric)=>key==='revenue' ? money(value,locale,data.freshness.currency) : formattedNumber(value,locale)
  const [selected,setSelected]=useState('')
  const [hovered,setHovered]=useState('')
  const selectedDay=data.trend.find(day=>day.date===selected) ?? [...data.trend].reverse().find(day=>day.completedTrips || value(day,context)) ?? data.trend.at(-1)
  const hoverDay=data.trend.find(day=>day.date===hovered)
  const visibleDay=hoverDay ?? selectedDay
  const canOpenTrips=permissions.includes('transport.view')
  const shownMetrics=['trips',context] as const
  const tableMetrics=showRevenue ? [...shownMetrics,'pickups'] as const : shownMetrics
  function move(event:KeyboardEvent<HTMLButtonElement>,index:number) {
    const steps:Record<string,number>={ArrowLeft:locale==='ar'?1:-1,ArrowRight:locale==='ar'?-1:1}
    const next=event.key==='Home' ? 0 : event.key==='End' ? data.trend.length-1 : index+(steps[event.key] ?? 0)
    if (next===index || next<0 || next>=data.trend.length) return
    event.preventDefault()
    setSelected(data.trend[next].date)
    setHovered('')
    const buttons=event.currentTarget.parentElement?.querySelectorAll<HTMLButtonElement>('[data-trend-date]')
    buttons?.[next]?.focus()
  }
  return <Block className="ct-exec-trend" title={title}
    actions={<select className="ct-trend-period" aria-label={l('Trend period','فترة الاتجاهات')} value={history}
      onChange={event=>onHistory(Number(event.target.value))}>
      {[7,14,30].map(day=><option key={day} value={day}>{l(`Last ${n(day)} days`,`آخر ${n(day)} أيام`)}</option>)}
    </select>}>
    <div className="ct-trend-controls">
      <div className="ct-trend-total" aria-live="polite">
        <strong><bdi>{amount(values.reduce((sum,day)=>sum+day,0),metric)}</bdi></strong>
        <span>{metrics[metric].label}</span>
      </div>
      <div className="ct-trend-switch" role="group" aria-label={l('Trend metric','مقياس الاتجاه')}>
        {shownMetrics.map(key=><button key={key} type="button" data-trend-metric={key} aria-pressed={metric===key}
          onClick={()=>{setShowContext(key!=='trips');setHovered('')}}>{metrics[key].toggle}</button>)}
      </div>
    </div>
    {data.trend.length>0 ? <div className="ct-trend-plot">
    <div className="ct-trend-axes" aria-hidden="true"><TrendAxis scale={scale} format={metric==='revenue' ? number=>compact.format(number) : n} /></div>
    <div className="ct-chart-scroll">
      <div className="ct-exec-chart" data-series={metric} role="group" aria-label={l('Select a day to inspect activity','اختر يوماً لمراجعة النشاط')}
      style={{gridTemplateColumns:`repeat(${data.trend.length},minmax(${data.trend.length>7 ? 27 : 32}px,1fr))`}}>
      {data.trend.map((point,index)=>{
        const tooltip=[shortDate(point.date,locale),...shownMetrics.map(key=>metrics[key].label+' '+amount(value(point,key),key))].join(' · ')
        const showDate=data.trend.length<=7 || index===data.trend.length-1 || index%Math.ceil(data.trend.length/5)===0
        return <button className="ct-exec-chart-day" key={point.date} type="button" aria-label={tooltip} data-trend-date={point.date}
          aria-pressed={selectedDay?.date===point.date} tabIndex={selectedDay?.date===point.date?0:-1} onKeyDown={event=>move(event,index)}
          onPointerEnter={event=>{if(event.pointerType==='mouse') setHovered(point.date)}} onPointerLeave={()=>setHovered('')} onFocus={()=>setHovered(point.date)}
          onBlur={()=>setHovered('')} onClick={()=>{setSelected(point.date);setHovered('')}}>
          <TrendMark value={values[index]} scale={scale} />
          <small aria-hidden="true">{showDate && shortDate(point.date,locale)}</small>
        </button>
      })}
      </div>
    </div>
    </div> : <Empty locale={locale}>{l('No trend records are available for this period.','لا تتوفر بيانات للاتجاه خلال هذه الفترة.')}</Empty>}
    {visibleDay && <div className="ct-chart-inspection" data-trend-inspection={visibleDay.date}>
      <time dateTime={visibleDay.date}>{shortDate(visibleDay.date,locale)}</time>
      {shownMetrics.map(key=><span key={key} data-series={key}>{metrics[key].label} <strong><bdi>{amount(value(visibleDay,key),key)}</bdi></strong></span>)}
    </div>}
    {selectedDay && (canOpenTrips || showRevenue) && <div className="ct-chart-drill">
      <span>{l('Records for','سجلات')} {shortDate(selectedDay.date,locale)}</span>
      {canOpenTrips && <button className="small-button" type="button" onClick={()=>onDrill({type:'register',register:'completed-trips',date:selectedDay.date})}>
        {l('View trips','عرض الرحلات')}</button>}
      {showRevenue && <button className="small-button" type="button" onClick={()=>onDrill({type:'register',register:'issued-revenue',date:selectedDay.date})}>
        {l('View invoices','عرض الفواتير')}</button>}
      {!showRevenue && canOpenTrips && <button className="small-button" type="button" onClick={()=>onDrill({type:'register',register:'booked-pickups',date:selectedDay.date})}>
        {l('View pickups','عرض عمليات الاستلام')}</button>}
    </div>}
    <details className="ct-data-table">
      <summary>{l('View trend values','عرض قيم الاتجاه')}</summary>
      <div className="table-scroll"><GridTable gridId={showRevenue ? 'trips-revenue-trend' : 'trip-activity-trend'} className="ct-table ct-compact-table">
        <thead><tr><th data-grid-column="date">{l('Date','التاريخ')}</th>
          {tableMetrics.map(key=><th key={key} data-grid-column={key}>{metrics[key].label}</th>)}</tr></thead>
        <tbody>{data.trend.map(point=><tr key={point.date}>
          <td>{shortDate(point.date,locale)}</td>{tableMetrics.map(key=><td key={key}><bdi>{amount(value(point,key),key)}</bdi></td>)}
        </tr>)}</tbody>
      </GridTable></div>
      {showRevenue && canOpenTrips && selectedDay && <div className="ct-chart-drill">
        <span>{l('Records for','سجلات')} {shortDate(selectedDay.date,locale)}</span>
        <button className="small-button" type="button" onClick={()=>onDrill({type:'register',register:'booked-pickups',date:selectedDay.date})}>
          {l('View pickups','عرض عمليات الاستلام')}</button>
      </div>}
    </details>
  </Block>
}

function RecentActivity({ base,version,locale,onDrill,onNavigate }: {
  base: string; version: number; locale: Locale; onDrill: OpenDrill; onNavigate?: ControlNavigate
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const page=useServerRegister<RecentTrip>({
    endpoint:base+'/register/recent-trips/page',locale,revision:version,filename:'recent-trip-activity.xlsx',
  })
  const columns=[
    {key:'reference',label:appText(locale,'Trip ID','رقم الرحلة','ID du trajet')},
    {key:'orderReference',label:appText(locale,'Order','الطلب','Commande')},
    {key:'vehicleCode',label:appText(locale,'Vehicle','المركبة','Véhicule')},
    {key:'driverName',label:appText(locale,'Driver','السائق','Conducteur')},
    {key:'route',label:appText(locale,'Route','المسار','Itinéraire')},
  ]
  return <Block className="ct-exec-recent" title={l('Recent trip activity','آخر نشاط للرحلات')} actions={
    onNavigate && <button className="small-button" type="button" onClick={()=>onNavigate('Dispatch & Trips')}>{l('All trips','كل الرحلات')} {locale==='ar'?'←':'→'}</button>}>
    <div className="table-scroll"><GridTable gridId="recent-trip-activity" className="ct-table ct-compact-table ct-recent-table"
      remote={page.grid(columns,columns.map(column=>column.key))} aria-busy={page.loading}>
      <thead><tr>{columns.map(column=><th scope="col" key={column.key} data-grid-query={column.key}>{column.label}</th>)}</tr></thead>
      <tbody>{page.rows.length ? page.rows.map(trip=><tr key={trip.id}>
        <td><button className="text-button" type="button" onClick={()=>onDrill({type:'trip',id:trip.id})}><bdi>{trip.reference}</bdi></button></td>
        <td><bdi>{trip.orderReference || '—'}</bdi>{trip.orderCount>1 && ' +'+formattedNumber(trip.orderCount-1,locale)}</td>
        <td><bdi>{trip.vehicleCode ?? '—'}</bdi></td><td>{trip.driverName ?? '—'}</td>
        <td>{trip.routeName || [trip.origin,trip.destination].filter(Boolean).join(locale==='ar'?' ← ':' → ') || '—'}</td>
      </tr>) : <tr><td colSpan={columns.length}><Empty locale={locale}>{page.loading
        ? l('Loading records…','جارٍ تحميل السجلات…') : page.error || l('No trips match this view.','لا توجد رحلات تطابق هذا العرض.')}</Empty></td></tr>}</tbody>
    </GridTable></div>
    {page.error && page.rows.length>0 && <p className="tr-error" role="alert">{page.error}</p>}
  </Block>
}
