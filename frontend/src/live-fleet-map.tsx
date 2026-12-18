import { useState, type CSSProperties } from 'react'
import { useControlRead } from './control-tower-detail'
import type { OpenDrill } from './control-tower-detail'
import { localControlTime } from './control-tower-model'
import type { ControlFreshness, ControlMetrics, ControlTrip, ControlTripDetail, FleetVehiclePosition } from './control-tower-model'
import { isMapCoordinate, TmsOneMap } from './tmsone-map'
import type { MapPoint } from './tmsone-map'
import { formatLocale, choiceLabel, formattedNumber, label, stopTypes } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, SelectField, Status } from './transport-ui'
import './live-fleet-map.css'

export type LiveDelayFilter = '' | 'DELAYED' | 'OTHER'
export type LiveMapView = 'fleet' | 'stops'

export function LiveStatusChart({ metrics,loaded,filter,onFilter,locale }: {
  metrics:ControlMetrics; loaded:number; filter:LiveDelayFilter; onFilter:(filter:LiveDelayFilter)=>void; locale:Locale
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const active=metrics.activeTrips
  const delayed=Math.max(0,Math.min(active,metrics.delayedTrips))
  const number=(value:number)=>formattedNumber(value,locale)
  const percent=new Intl.NumberFormat(formatLocale(locale),{style:'percent'})
  const groups=[
    {key:'OTHER',name:l('No recorded delay','دون تأخير مسجّل'),count:active-delayed},
    {key:'DELAYED',name:l('Delayed or at risk','متأخرة أو معرضة للتأخير'),count:delayed},
  ] as const
  const selected=groups.find(group=>group.key===filter)
  return <Block className="live-status-panel" title={l('Trip status mix','توزيع حالات الرحلات')}
    actions={filter && <button className="small-button" type="button" onClick={()=>onFilter('')}>{l('Clear filter','إلغاء التصفية')}</button>}>
    <div className="live-status-layout">
      <div className="live-status-ring" data-filter={filter} data-empty={active===0} aria-hidden="true"
        style={{'--live-ready-share':`${active?(active-delayed)/active*100:0}%`} as CSSProperties}>
        <div className="live-status-ring__value">
          <strong>{number(selected?.count??active)}</strong>
          <span>{selected ? percent.format(active?selected.count/active:0) : l('Active trips','رحلات نشطة')}</span>
        </div>
      </div>
      <div className="live-status-options" role="group" aria-label={l('Filter fleet map and trip register by status','تصفية مخطط الأسطول وسجل الرحلات حسب الحالة')}>
        {groups.map(group=><button key={group.key} type="button" data-kind={group.key}
          aria-pressed={filter===group.key} onClick={()=>onFilter(filter===group.key?'':group.key)}>
          <span className="live-status-label"><i aria-hidden="true"/>{group.name}</span>
          <span className="live-status-options__value">
            <strong>{number(group.count)}</strong>
            <small>{active ? percent.format(group.count/active) : '—'}</small>
          </span>
        </button>)}
      </div>
    </div>
    <p className="live-status-caption">{!active
      ? l('No active trips for this branch.','لا توجد رحلات نشطة في هذا الفرع.')
      : loaded<active
        ? l(`Branch totals. The map previews ${number(loaded)} of ${number(active)} active trips before filtering.`,
          `إجماليات الفرع. تعرض الخريطة ${number(loaded)} من أصل ${number(active)} رحلة نشطة قبل التصفية.`)
        : l('Choose a status to filter the fleet map and trip register.','اختر حالة لتصفية خريطة الأسطول وسجل الرحلات.')}</p>
  </Block>
}

export function LiveProgressChart({ trips,selectedId,onTrip,locale }: {
  trips:ControlTrip[]; selectedId?:string; onTrip:(id:string)=>void; locale:Locale
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  const completed=trips.reduce((sum,trip)=>sum+trip.completedStops,0)
  const total=trips.reduce((sum,trip)=>sum+trip.totalStops,0)
  const percent=new Intl.NumberFormat(formatLocale(locale),{style:'percent'})
  return <Block className="live-progress-panel" title={l('Stop completion by trip','اكتمال المحطات حسب الرحلة')}
    text={l('Select a trip to show its recorded stop sequence on the map.','اختر رحلة لعرض تسلسل محطاتها المسجّل على الخريطة.')}
    actions={trips.length>0 && <span className="live-progress-total"><bdi dir="ltr">{n(completed)} / {n(total)}</bdi>
      {l('stops completed in this view','محطة مكتملة في هذا العرض')}</span>}>
    {trips.length===0 ? <Empty locale={locale}>{l('No active trips match this view.','لا توجد رحلات نشطة تطابق هذا العرض.')}</Empty> :
      <div className="live-progress-chart">
        <div className="live-progress-axis" aria-hidden="true">
          <span>{l('Trip','الرحلة')}</span>
          <div>{[0,.5,1].map(value=><span key={value}>{percent.format(value)}</span>)}</div>
          <span>{l('Stops','المحطات')}</span>
        </div>
        <ul className="live-progress-rows">
          {trips.map(trip=><li key={trip.id}>
            <button type="button" data-live-progress-trip={trip.id} aria-current={trip.id===selectedId||undefined}
              aria-label={l(`${trip.reference} · Show on map · ${n(trip.completedStops)} of ${n(trip.totalStops)} stops complete`,
                `${trip.reference} · عرض على الخريطة · اكتملت ${n(trip.completedStops)} من أصل ${n(trip.totalStops)} محطات`)}
              onClick={()=>onTrip(trip.id)}>
              <span className="live-progress-label"><bdi>{trip.reference}</bdi>
                {trip.vehicleCode && <small><bdi>{trip.vehicleCode}</bdi></small>}</span>
              <span className="live-progress-plot" aria-hidden="true" data-risk={trip.delayed}>
                <span style={{inlineSize:`${trip.totalStops?Math.min(100,trip.completedStops/trip.totalStops*100):0}%`}}/>
              </span>
              <span className="live-progress-count"><bdi dir="ltr">{trip.totalStops ? `${n(trip.completedStops)} / ${n(trip.totalStops)}` : '—'}</bdi>
                <span aria-hidden="true">{locale==='ar'?'←':'→'}</span></span>
            </button>
          </li>)}
        </ul>
      </div>}
  </Block>
}

export function LiveFleetMap({ trips,trip,positions,activeVehicleIds,mode,onMode,onTrip,base,version,freshness,locale,auto,onAuto,onDrill }: {
  trips:ControlTrip[]; trip?:ControlTrip; mode:LiveMapView; onMode:(mode:LiveMapView)=>void; onTrip:(id:string)=>void;
  positions?:FleetVehiclePosition[]; activeVehicleIds?:string[];
  base:string; version:number; freshness:ControlFreshness; locale:Locale; auto:boolean;
  onAuto:(enabled:boolean)=>void; onDrill:OpenDrill
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const activeVehicleSet = new Set(activeVehicleIds)
  const mappedTrips = mode === 'stops' && trip ? [trip] : trips
  const mapped: MapPoint[] = mappedTrips.flatMap(row => {
    const fix = row.position
    if (!fix || !isMapCoordinate(fix.longitude, fix.latitude)) return []
    const reference = [row.vehicleCode, row.reference].filter(Boolean).join(' · ')
    const lastFix = localControlTime(fix.observedAt, locale, freshness.timezone)
    return [{ id: row.id, longitude: fix.longitude, latitude: fix.latitude, label: reference,
      title: [reference, lastFix, fix.stale ? l('Old GPS fix', 'آخر موقع قديم') : l('GPS fix', 'موقع GPS')].join(' · '),
      tone: fix.stale || row.delayed ? 'warning' : 'normal' }]
  })
  if (mode === 'fleet') {
    positions?.forEach(({ vehicleId, vehicleCode, position }) => {
      if (activeVehicleSet.has(vehicleId) || !isMapCoordinate(position.longitude, position.latitude)) return
      mapped.push({ id: vehicleId, longitude: position.longitude, latitude: position.latitude, label: vehicleCode,
        title: [vehicleCode, localControlTime(position.observedAt, locale, freshness.timezone),
          position.stale ? l('Old GPS fix','آخر موقع قديم') : l('GPS fix','موقع GPS')].join(' · '),
        tone: position.stale ? 'warning' : 'normal', selectable: false })
    })
  }
  const fallback = !trip ? <Empty locale={locale}>{l('No active trips match this view.','لا توجد رحلات نشطة تطابق هذا العرض.')}</Empty>
    : mode === 'stops' ? null : <FleetProgressMap trips={trips} tripId={trip.id} onTrip={onTrip} locale={locale}/>

  return <Block className="live-map-panel" title={l('Fleet map','خريطة الأسطول')}
    actions={<label className="ct-toggle"><input type="checkbox" checked={auto} onChange={event=>onAuto(event.target.checked)} />
      {l('Refresh every 30 seconds','تحديث كل 30 ثانية')}</label>}>
    <div className="live-map-toolbar">
      <div className="live-map-tabs" role="group" aria-label={l('Map views','طرق عرض الخريطة')}>
        <button type="button" aria-pressed={mode==='fleet'} onClick={()=>onMode('fleet')}>{l('Fleet overview','نظرة عامة على الأسطول')}</button>
        <button type="button" aria-pressed={mode==='stops'} disabled={!trip} onClick={()=>onMode('stops')}>{l('Trip stops','محطات الرحلة')}</button>
      </div>
      {trip && <SelectField searchable={locale} title={l('Active trip or vehicle','الرحلة أو المركبة النشطة')} value={trip.id}
        onChange={event=>onTrip(event.target.value)}>
        {trips.map(row=><option value={row.id} key={row.id}>{[row.reference,row.vehicleCode].filter(Boolean).join(' · ')}</option>)}
      </SelectField>}
    </div>
    <div className="live-map-stage">
      <TmsOneMap locale={locale} label={l('Fleet GPS positions','مواقع الأسطول من GPS')} points={mapped}
        selectedId={trip?.id} onSelect={onTrip} fallback={fallback}/>
      {mode === 'stops' && trip && <>
        <span className="live-map-scale">{l('Recorded stop sequence','تسلسل المحطات المسجّل')}</span>
        <TripStopMap key={trip.id} trip={trip} base={base} version={version} freshness={freshness} locale={locale}/>
      </>}
    </div>
    <p className="live-map-caption">{mapped.length
      ? l('Last received GPS positions. Orange markers indicate old fixes or trips at risk.',
        'آخر مواقع GPS الواردة. تشير العلامات البرتقالية إلى مواقع قديمة أو رحلات معرضة للتأخير.')
      : l('No GPS fixes received for this view. The schematic reflects recorded trip progress.',
        'لم ترد مواقع GPS لهذا العرض. يبين المخطط التقدم المسجّل في الرحلات.')}</p>
    {trip && <TripSnapshot trip={trip} freshness={freshness} locale={locale} onDrill={onDrill}/>}
  </Block>
}

function FleetProgressMap({ trips,tripId,onTrip,locale }: {
  trips:ControlTrip[]; tripId:string; onTrip:(id:string)=>void; locale:Locale
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const zones=[
    {title:l('No completed stops','لا توجد محطات مكتملة'),trips:[] as ControlTrip[]},
    {title:l('Stops in progress','المحطات قيد التنفيذ'),trips:[] as ControlTrip[]},
    {title:l('All stops complete','جميع المحطات مكتملة'),trips:[] as ControlTrip[]},
  ]
  for (const row of trips) {
    const zone=row.completedStops<=0 ? zones[0] : row.completedStops<row.totalStops ? zones[1] : zones[2]
    zone.trips.push(row)
  }
  return <div className="live-map-zones">
    {zones.map(zone=><section className="live-map-zone" key={zone.title}>
      <h3>{zone.title}<span>{formattedNumber(zone.trips.length,locale)}</span></h3>
      {zone.trips.length ? <div className="live-map-pins">
        {zone.trips.map(row=><button key={row.id} type="button" className="live-vehicle-pin" aria-pressed={tripId===row.id}
          data-risk={row.delayed} aria-label={[row.vehicleCode,row.reference,row.delayed && l('Delayed or at risk','متأخرة أو معرضة للتأخير')].filter(Boolean).join(' · ')}
          onClick={()=>onTrip(row.id)}>
          <i aria-hidden="true"/><bdi>{row.vehicleCode ?? row.reference}</bdi>{row.vehicleCode && <small><bdi>{row.reference}</bdi></small>}
        </button>)}
      </div> : <p className="live-map-empty">{l('No trips','لا توجد رحلات')}</p>}
    </section>)}
  </div>
}

function TripStopMap({ trip,base,version,freshness,locale }: {
  trip:ControlTrip; base:string; version:number; freshness:ControlFreshness; locale:Locale
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [stopId,setStopId]=useState<string>()
  const result=useControlRead<ControlTripDetail>(base+'/trips/'+trip.id,version)
  if (result?.error) return <Empty locale={locale}>{l('Trip stops are unavailable. Refresh to try again.','محطات الرحلة غير متاحة. حدّث الصفحة لإعادة المحاولة.')}</Empty>
  if (!result?.data) return <Empty locale={locale}>{l('Loading trip stops…','جارٍ تحميل محطات الرحلة…')}</Empty>
  const {stops}=result.data
  const stop=stops.find(row=>row.id===stopId) ?? stops.find(row=>row.status!=='COMPLETED') ?? stops.at(-1)
  if (!stop) return <Empty locale={locale}>{l('No stops on this trip.','لا توجد محطات لهذه الرحلة.')}</Empty>
  return <>
    <ol className="live-stop-map" aria-label={l('Stops in trip order','المحطات حسب ترتيب الرحلة')}>
      {stops.map(row=><li key={row.id} data-status={row.status}>
        <button type="button" aria-pressed={row.id===stop.id} onClick={()=>setStopId(row.id)}>
          <strong>{formattedNumber(row.sequence,locale)}</strong><span>{row.location}</span>
        </button>
      </li>)}
    </ol>
    <div className="live-selected-stop" aria-live="polite">
      <div><small>{choiceLabel(stopTypes,stop.type,locale)}</small><strong>{stop.location}</strong></div>
      <Status value={stop.status} locale={locale}/>
      {(stop.completedAt||stop.arrivedAt||stop.appointmentAt) &&
        <small>{stop.completedAt ? l('Completed','مكتملة') : stop.arrivedAt ? l('Arrived','تم الوصول') : l('Appointment','الموعد')}
          {' · '}{localControlTime(stop.completedAt??stop.arrivedAt??stop.appointmentAt,locale,freshness.timezone)}</small>}
    </div>
  </>
}

function TripSnapshot({ trip,freshness,locale,onDrill }: {
  trip:ControlTrip; freshness:ControlFreshness; locale:Locale; onDrill:OpenDrill
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  return <div className="live-trip-snapshot">
    <div className="live-snapshot-head">
      <h3><bdi>{trip.reference}</bdi>{trip.vehicleCode && <> · <bdi>{trip.vehicleCode}</bdi></>}</h3>
      <Status value={trip.status} locale={locale}/>
      {trip.delayed && trip.status!=='DELAYED' && <span className="ct-severity" data-level="HIGH">{l('At risk','معرضة للتأخير')}</span>}
      <button className="small-button" type="button" onClick={()=>onDrill({type:'trip',id:trip.id})}>{l('Open trip','فتح الرحلة')}</button>
    </div>
    <dl>
      <div><dt>{l('Last recorded stop','آخر محطة مسجّلة')}</dt><dd>{trip.lastStop??'—'}</dd></div>
      <div><dt>{l('Next planned stop','المحطة المخططة التالية')}</dt><dd>{trip.nextStop??'—'}</dd></div>
      <div><dt>{l('Latest ETA','آخر وقت وصول متوقع')}</dt><dd>{localControlTime(trip.latestEta,locale,freshness.timezone)}</dd></div>
      <div><dt>{l('Stops completed','المحطات المكتملة')}</dt><dd><bdi dir="ltr">{n(trip.completedStops)} / {n(trip.totalStops)}</bdi></dd></div>
      {trip.position && <div><dt>{l('Last GPS fix','آخر موقع GPS')}</dt>
        <dd>{localControlTime(trip.position.observedAt,locale,freshness.timezone)}
          {trip.position.stale && <> · {l('Old fix','موقع قديم')}</>}</dd></div>}
    </dl>
  </div>
}
