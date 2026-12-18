import { workspaceCurrency } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { useServerRegister } from './server-register'
import type { ServerRegisterPage } from './server-register'
import type { GridFilterColumn } from './grid-advanced-controls'
import { appText } from './app-locale'
import { choiceLabel, equipmentOptions, errorText, eventTypes, formattedNumber, label, money, stopTypes, tripAttendanceEvents } from './transport-model'
import type { Locale } from './transport-model'
import { Empty, Facts, Status } from './transport-ui'
import { alertConfig, localControlTime, registerConfig, severityLabel, shortDate } from './control-tower-model'
import type { ControlAlert, ControlDrill, ControlRegister, ControlRow, ControlTripDetail, DrillSelection } from './control-tower-model'

export type ControlNavigate = (target: string) => void
export type OpenDrill = (target: DrillSelection) => void
export type Metric = {
  title: string; value: string; help?: string; icon?: string; register?: ControlDrill['kind']; onSelect?: () => void
}

export function MetricTiles({ values,permissions,onDrill }: { values: Metric[]; permissions: string[]; onDrill: OpenDrill }) {
  return <div className="ct-metrics">
    {values.map(tile=>{
      const register=tile.register
      const action=tile.onSelect ?? (register && permissions.includes(registerConfig[register].permission)
        ? ()=>onDrill({type:'register',register}) : undefined)
      const content=<><span className="ct-metric-caption">
        {tile.icon && <i className="ct-metric-icon" aria-hidden="true">{tile.icon}</i>}{tile.title}
      </span><strong>{tile.value}</strong>{tile.help && <small>{tile.help}</small>}</>
      return action
        ? <button className="panel ct-metric ct-interactive" data-register={register} key={tile.title} type="button" onClick={action}>
          <span className="ct-metric-link" aria-hidden="true">↗</span>{content}
        </button>
        : <article className="panel ct-metric" data-register={register} key={tile.title}>{content}</article>
    })}
  </div>
}

export function useControlRead<T>(path: string, version: number | string) {
  const [result,setResult] = useState<{path: string; data?: T; error?: unknown}>()
  useEffect(()=>{
    let active=true
    const controller=new AbortController()
    api<T>(path,{signal:controller.signal}).then(data=>{
      if (active) setResult({path,data})
    }).catch(error=>{
      if (active) setResult({path,error})
    })
    return ()=>{ active=false; controller.abort() }
  }, [path,version])
  return result?.path === path ? result : undefined
}

const screenAccess: Record<string,string> = {
  'Orders':'transport.view','Dispatch & Trips':'transport.view','Tracking & POD':'transport.view','Loads & Planning':'transport.view',
  'Route Optimization':'transport.view','Vehicles & Availability':'fleet.view','Compliance & Safety':'fleet.view',
  'Workshop & Maintenance':'fleet_care.view','Fuel':'fleet_care.view','Customer Billing':'finance.view','Driver Workspace':'digital.view',
}
const screensAr: Record<string,string> = {
  'Orders':'الطلبات','Dispatch & Trips':'الإرسال والرحلات','Tracking & POD':'التتبع وإثبات التسليم','Loads & Planning':'الحمولات والتخطيط',
  'Route Optimization':'تحسين المسار','Vehicles & Availability':'المركبات والتوافر','Compliance & Safety':'الامتثال والسلامة',
  'Workshop & Maintenance':'الورشة والصيانة','Fuel':'الوقود','Customer Billing':'فوترة العملاء','Driver Workspace':'مساحة عمل السائق',
}

export function SourceButton({ screen, locale, permissions, onNavigate }: {
  screen: string; locale: Locale; permissions: string[]; onNavigate?: ControlNavigate
}) {
  if (!onNavigate || !permissions.includes(screenAccess[screen] ?? 'transport.view')) return null
  return <button type="button" className="small-button" onClick={()=>onNavigate(screen)}>
    {label(locale,'Open '+screen,'فتح '+(screensAr[screen] ?? screen))}
  </button>
}

export function AlertList({ alerts, locale, permissions, onNavigate, onDrill, detail = false }: {
  alerts: ControlAlert[]; locale: Locale; permissions: string[]; onNavigate?: ControlNavigate; onDrill: OpenDrill; detail?: boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [expanded,setExpanded]=useState(false)
  const visible=expanded ? alerts : alerts.slice(0,8)
  return alerts.length ? <>
    <ul className="ct-alerts">
      {visible.map(alert=>{
        const info=alertConfig[alert.kind]
        return <li key={alert.kind + alert.entityId}>
          <div className="ct-alert-row">
            <div>
              <span className="ct-severity" data-level={alert.severity}>{severityLabel(alert.severity,locale)}</span>
              <h3>{l(...info.title)} · {alert.reference}</h3>
              <p>{[alert.subject,
                alert.happenedAt && (['SERVICE_DUE','COMPLIANCE_DUE'].includes(alert.kind)
                  ? shortDate(alert.happenedAt,locale) : localControlTime(alert.happenedAt,locale)),
                alert.quantity != null && alert.kind === 'DELAYED_TRIP' ? l('Delay estimate','التأخير التقديري') + ' · ' + formattedNumber(alert.quantity,locale) + ' ' + l('min','دقيقة') : null,
                alert.quantity != null && alert.kind === 'SERVICE_DUE' ? l('Distance to service','المسافة إلى الصيانة') + ' · ' + formattedNumber(alert.quantity,locale) + ' ' + l('km','كم') : null,
              ].filter(Boolean).join(' · ')}</p>
              {detail && <><p className="ct-evidence">{l(...info.evidence)}</p><p>{l(...info.next)}</p></>}
            </div>
            <div className="ct-alert-actions">
              {alert.tripId && permissions.includes('transport.view') && <button className="small-button" type="button"
                onClick={()=>alert.tripId && onDrill({type:'trip',id:alert.tripId})}>{l('View trip','عرض الرحلة')}</button>}
              <SourceButton screen={info.screen} locale={locale} permissions={permissions} onNavigate={onNavigate} />
            </div>
          </div>
        </li>
      })}
    </ul>
    {alerts.length>8 && <button className="secondary" type="button" onClick={()=>setExpanded(value=>!value)}>
      {expanded ? l('Show fewer alerts','عرض تنبيهات أقل') : l('Show more alerts','عرض مزيد من التنبيهات')}
    </button>}
  </> : <Empty locale={locale}>{l('No visible exceptions need attention.','لا توجد استثناءات ظاهرة تتطلب الانتباه.')}</Empty>
}

type AlertPageRow = Omit<ControlAlert,'group'|'totalOfKind'> & { id: string }

export function AlertRegister({ base, revision, locale, permissions, onNavigate, onDrill, group, kinds, severity }: {
  base: string; revision: number; locale: Locale; permissions: string[]; onNavigate?: ControlNavigate; onDrill: OpenDrill
  group?: string; kinds?: string; severity?: string
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const page=useServerRegister<AlertPageRow>({
    endpoint:base+'/register/alerts/page',locale,revision,scope:{alertGroup:group,alertKinds:kinds,alertSeverity:severity},
    filename:'control-tower-exceptions.xlsx',
  })
  const columns: GridFilterColumn[]=[
    {key:'reference',label:appText(locale,'Reference','المرجع','Référence'),kind:'text'},
    {key:'kind',label:appText(locale,'Exception','الاستثناء','Exception'),kind:'choice',options:Object.keys(alertConfig)},
    {key:'severity',label:appText(locale,'Severity','الخطورة','Gravité'),kind:'choice',options:['CRITICAL','HIGH','MEDIUM']},
    {key:'subject',label:appText(locale,'Details','التفاصيل','Détails'),kind:'text'},
    {key:'happenedAt',label:appText(locale,'Recorded or due','مسجل أو مستحق','Date enregistrée ou échéance'),kind:'date'},
  ]
  return <>
    {page.error && <p className="tr-error" role="alert">{page.error}</p>}
    <div className="table-scroll"><GridTable gridId="control-tower-exceptions" className="ct-table"
      remote={page.grid([...columns],columns.map(column=>column.key))} aria-busy={page.loading}>
      <thead><tr>{columns.map(column=><th key={column.key} scope="col" data-grid-query={column.key}>{column.label}</th>)}
        <th scope="col">{appText(locale,'Actions','الإجراءات','Actions')}</th></tr></thead>
      <tbody>{page.rows.length ? page.rows.map(alert=>{
        const info=alertConfig[alert.kind]
        const date=['SERVICE_DUE','COMPLIANCE_DUE'].includes(alert.kind)
          ? shortDate(alert.happenedAt,locale) : localControlTime(alert.happenedAt,locale)
        return <tr key={alert.kind+alert.id}>
          <td><bdi>{alert.reference}</bdi></td>
          <td>{l(...info.title)}</td>
          <td><span className="ct-severity" data-level={alert.severity}>{severityLabel(alert.severity,locale)}</span></td>
          <td>{alert.subject || '—'}<small>{l(...info.evidence)}</small></td>
          <td>{date}</td>
          <td>{alert.tripId && permissions.includes('transport.view') && <button className="small-button" type="button"
            onClick={()=>alert.tripId && onDrill({type:'trip',id:alert.tripId})}>{l('View trip','عرض الرحلة')}</button>}
            <SourceButton screen={info.screen} locale={locale} permissions={permissions} onNavigate={onNavigate}/></td>
        </tr>
      }) : <tr><td colSpan={columns.length+1}><Empty locale={locale}>{page.loading
        ? l('Loading records…','جارٍ تحميل السجلات…') : l('No exceptions match this view.','لا توجد استثناءات تطابق هذا العرض.')}</Empty></td></tr>}</tbody>
    </GridTable></div>
  </>
}

const readinessReason=[
  { value:'ACTIVE_TRIP', en:'Assigned to an active trip', ar:'مكلفة برحلة جارية' },
  { value:'BASE_STATUS', en:'Fleet status', ar:'حالة الأسطول' },
  { value:'WORK_ORDER', en:'Blocking work order', ar:'أمر عمل مانع' },
  { value:'TYRE', en:'Tyre issue', ar:'مشكلة في الإطار' },
  { value:'EXPIRY', en:'Expired credential', ar:'اعتماد منتهي' },
  { value:'COMPLIANCE', en:'Compliance hold', ar:'إيقاف بسبب الامتثال' },
  { value:'READY', en:'Ready', ar:'جاهزة' },
]
const statusesForControl=[
  { value:'DISPATCHED', en:'Dispatched', ar:'تم الإرسال' },
  { value:'DEPARTED', en:'Departed', ar:'غادرت' },
  { value:'STOP_ARRIVED', en:'Arrived at stop', ar:'تم الوصول إلى المحطة' },
  { value:'STOP_COMPLETED', en:'Stop completed', ar:'تم إكمال المحطة' },
  { value:'POD_RECORDED', en:'Proof recorded', ar:'تم تسجيل الإثبات' },
  { value:'DELIVERED', en:'Delivered', ar:'تم التسليم' },
  { value:'CLOSED', en:'Closed', ar:'مغلقة' },
  { value:'PLANNED', en:'Planned', ar:'مخططة' },
  ...eventTypes,
  ...tripAttendanceEvents,
]

export function ControlDrilldown({ selection, base, locale, permissions, onNavigate, onDrill, onClose }: {
  selection: DrillSelection; base: string; locale: Locale; permissions: string[];
  onNavigate?: ControlNavigate; onDrill: OpenDrill; onClose: ()=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const date=selection.type==='register' ? selection.date : undefined
  const title=selection.type==='trip' ? l('Trip and recorded stops','الرحلة والمحطات المسجلة')
    : date && selection.register==='issued-revenue' ? l('Issued net revenue','صافي الإيراد المفوتر')
    : l(...registerConfig[selection.register].title)
  const screen=selection.type==='trip'?'Dispatch & Trips':registerConfig[selection.register].screen
  return <EntryDrawer wide title={date ? title+' · '+shortDate(date,locale) : title} onClose={onClose}>
    <div className="tr-stack"><div className="tr-actions">
      <SourceButton screen={screen} locale={locale} permissions={permissions} onNavigate={onNavigate}/>
    </div>
    {selection.type==='trip' ? <TripRecord path={base+'/trips/'+selection.id} locale={locale}/>
      : <RegisterRows key={selection.register+'/'+(date ?? '')} base={base} kind={selection.register} date={date}
          locale={locale} onDrill={onDrill}/>}
    </div>
  </EntryDrawer>
}

export function TripRecord({ path, locale }: { path: string; locale: Locale }) {
  const [version,setVersion]=useState(0)
  const result=useControlRead<ControlTripDetail>(path,version)
  const l=(en:string,ar:string)=>label(locale,en,ar)
  if (result?.error != null) return <>
    <p className="tr-error" role="alert">{errorText(result.error,locale)}</p>
    <button className="secondary" type="button" onClick={()=>setVersion(value=>value+1)}>{l('Try again','إعادة المحاولة')}</button>
  </>
  return result?.data ? <TripRoute detail={result.data} locale={locale}/>
    : <Empty locale={locale}>{l('Loading records…','جارٍ تحميل السجلات…')}</Empty>
}

function RegisterRows({ base, kind, date, locale, onDrill }: {
  base: string; kind: ControlRegister; date?: string; locale: Locale; onDrill: OpenDrill
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [version,setVersion]=useState(0)
  const page=useServerRegister<ControlRow,ServerRegisterPage<ControlRow> & ControlDrill>({
    endpoint:base+'/register/'+kind+'/page',locale,revision:version,scope:{date},filename:kind+'.xlsx',
  })
  const trips=['active-trips','delayed-trips','on-schedule','completed-trips'].includes(kind)
  const finance=kind==='issued-revenue'
  const columns=[
    {key:'reference',label:appText(locale,'Reference','المرجع','Référence'),kind:'text'},
    {key:'status',label:appText(locale,'Status','الحالة','Statut'),kind:'text'},
    {key:'support',label:appText(locale,'Supporting information','المعلومات الداعمة','Informations complémentaires'),kind:'text'},
    {key:'schedule',label:finance ? appText(locale,'Net amount','المبلغ الصافي','Montant net')
      : appText(locale,'Scheduled or recorded','الموعد المخطط أو المسجل','Date prévue ou enregistrée'),kind:finance?'number':'date'},
  ] as const
  return <>
    {page.error && <div className="tr-actions">
      <p className="tr-error" role="alert">{page.error}</p>
      <button className="secondary" type="button" onClick={()=>setVersion(value=>value+1)}>{l('Try again','إعادة المحاولة')}</button>
    </div>}
    <div className="table-scroll"><GridTable gridId={kind} className="ct-table"
      remote={page.grid([...columns],columns.map(column=>column.key))} aria-busy={page.loading}>
      <thead><tr>{columns.map(column=><th key={column.key} scope="col" data-grid-query={column.key}>{column.label}</th>)}</tr></thead>
      <tbody>{page.rows.length ? page.rows.map(row=>{
        const location=row.pickupLocation&&row.deliveryLocation ? row.pickupLocation+' → '+row.deliveryLocation : row.nextStop
        const time=row.issuedAt??row.latestEta??row.pickupAt??row.deliveryAt
        return <tr key={row.id}>
          <td>{trips ? <button className="text-button" type="button" onClick={()=>onDrill({type:'trip',id:row.id})}>{row.reference}</button> : <b>{row.reference}</b>}</td>
          <td><Status value={row.status} locale={locale}/></td>
          <td>{[row.subject,row.vehicleCode,row.driverName,location,row.tripReference,row.description,
            row.readinessReason && choiceLabel(readinessReason,row.readinessReason,locale),
            row.equipment && choiceLabel(equipmentOptions,row.equipment,locale)].filter(Boolean).join(' · ') || '—'}</td>
          <td data-grid-value={finance ? row.netAmount ?? undefined : row.targetDate ?? time ?? undefined}>{finance && row.netAmount != null ? money(row.netAmount,locale,page.data?.freshness.currency ?? workspaceCurrency())
            : row.targetDate ? shortDate(row.targetDate,locale) : localControlTime(time,locale)}</td>
        </tr>
      }) : <tr><td colSpan={columns.length}><Empty locale={locale}>{page.loading
        ? l('Loading records…','جارٍ تحميل السجلات…') : l('No records match this view.','لا توجد سجلات تطابق هذا العرض.')}</Empty></td></tr>}</tbody>
    </GridTable></div>
  </>
}

function TripRoute({ detail, locale }: { detail: ControlTripDetail; locale: Locale }) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  return <>
    <div className="ct-trip-heading"><h3>{detail.reference}</h3><Status value={detail.status} locale={locale}/></div>
    <Facts entries={[
      {label:l('Vehicle','المركبة'),value:[detail.vehicleCode,detail.vehicleName].filter(Boolean).join(' · ') || null},
      {label:l('Driver','السائق'),value:detail.driverName},
      {label:l('Latest recorded stop','آخر محطة مسجلة'),value:detail.lastStop},
      {label:l('Last stop update','آخر تحديث للمحطة'),value:localControlTime(detail.lastStopAt,locale)},
      {label:l('Next planned stop','المحطة التالية المخططة'),value:detail.nextStop},
      {label:l('Recorded ETA','الوصول المتوقع المسجل'),value:localControlTime(detail.latestEta,locale)},
      {label:l('Promised delivery','موعد التسليم الموعود'),value:localControlTime(detail.promisedDelivery,locale)},
      {label:l('Selected route','المسار المحدد'),value:detail.routeName},
    ]}/>
    <h3>{l('Route progress from stop events','تقدم المسار حسب أحداث المحطات')}</h3>
    {detail.stops.length ? <ol className="ct-route" aria-label={l('Ordered trip stops','ترتيب محطات الرحلة')}>
      {detail.stops.map(stop=><li key={stop.id} data-state={stop.status}>
        <span className="ct-route-number">{formattedNumber(stop.sequence,locale)}</span>
        <div><b>{stop.location}</b><p>{choiceLabel(stopTypes,stop.type,locale)} · <Status value={stop.status} locale={locale}/></p>
          <small>{localControlTime(stop.completedAt??stop.arrivedAt??stop.appointmentAt,locale)}</small></div>
      </li>)}
    </ol> : <Empty locale={locale}>{l('No stops are recorded for this trip.','لا توجد محطات مسجلة لهذه الرحلة.')}</Empty>}
    <h3>{l('Recent trip events','أحداث الرحلة الأخيرة')}</h3>
    {detail.events.length ? <ol className="tr-timeline">{detail.events.map(event=><li key={event.id}>
      <b>{choiceLabel(statusesForControl,event.eventType,locale)}</b>
      <time className="tr-secondary">{localControlTime(event.occurredAt,locale)}</time>
      {event.note && <p>{event.note}</p>}
    </li>)}</ol> : <Empty locale={locale} />}
  </>
}
