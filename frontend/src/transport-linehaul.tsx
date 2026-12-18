import { GridTable } from './grid-table'
import { Fragment, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { body, displayTime, errorText, formattedNumber, label } from './transport-model'
import type { Locale, Resource, Trip } from './transport-model'
import { Facts, SelectField, TextField } from './transport-ui'
import { AddressLookup, mapsError } from './maps-provider'
import type { MapProviderStatus, Place } from './maps-provider'
import { TmsOneMap } from './tmsone-map'
import type { MapCoordinate } from './tmsone-map'

type Visit = { id:string; location:string; arrival:string; leaves:string; legMinutes:number }
type Run = { visits:Visit[]; distanceKm:number; dutyMinutes:number }
type Waypoint = {id:string;location:string;latitude:number;longitude:number}
type Matrix = {kilometres:number[][];seconds:number[][]}
type RoadView = {matrix:Matrix;matrixOrder:Waypoint[];geometry:MapCoordinate[];calculatedAt:string|null}
type Result = { fingerprint:string; baseline:Run|null; proposal:Run|null; departures:{departure:string;finish:string}[]; blockers:string[];
  roadPreviewId?:string;road?:RoadView }
type SavedRoad = {geometry:MapCoordinate[];waypoints:Waypoint[];calculatedAt:string}

const pointsForMap=(waypoints:Waypoint[])=>waypoints.map((point,index)=>({
  id:point.id,latitude:point.latitude,longitude:point.longitude,title:point.location,label:String(index+1),selectable:false,
}))

export function TripRoadMap({base,trip,locale,fallback}:{base:string;trip:Trip;locale:Locale;fallback:React.ReactNode}) {
  const [saved,setSaved]=useState<SavedRoad>()
  useEffect(()=>{
    const abort=new AbortController()
    api<SavedRoad|null>(base+'/trips/'+trip.id+'/linehaul/road',{signal:abort.signal})
      .then(value=>setSaved(value??undefined)).catch(()=>{if(!abort.signal.aborted)setSaved(undefined)})
    return ()=>abort.abort()
  },[base,trip])
  const l=(en:string,ar:string)=>label(locale,en,ar)
  return <TmsOneMap locale={locale} label={l('Trip road map','خريطة طريق الرحلة')} points={saved&&pointsForMap(saved.waypoints)}
    route={saved?.geometry} fallback={fallback}/>
}

function RoadMatrix({view,locale}:{view:RoadView;locale:Locale}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(value:number)=>formattedNumber(value,locale)
  return <details className="tr-inset">
    <summary>{l('Truck distance and time matrix','مصفوفة مسافة ووقت الشاحنة')}</summary>
    <div className="table-scroll">
      <GridTable gridId="road-distance-matrix" aria-label={l('Directional road matrix in kilometres and minutes','مصفوفة الطريق الاتجاهية بالكيلومترات والدقائق')}>
        <thead><tr><th scope="col" data-grid-column="origin">{l('From / to','من / إلى')}</th>
          {view.matrixOrder.map((site,index)=><th scope="col" key={site.id} data-grid-column={site.id} title={site.location}>
            {n(index+1)}</th>)}</tr></thead>
        <tbody>{view.matrixOrder.map((site,from)=><tr key={site.id}><th scope="row">{n(from+1)} · <bdi>{site.location}</bdi></th>
          {view.matrixOrder.map((target,to)=><td key={target.id}>{view.matrix.seconds[from][to]<0?l('Unreachable','غير قابل للوصول'):
            n(view.matrix.kilometres[from][to])+' / '+n(Math.ceil(view.matrix.seconds[from][to]/60))}</td>)}</tr>)}</tbody>
      </GridTable>
    </div>
  </details>
}
const landmarks: [RegExp, number, number][] = [
  [/jebel ali|جبل علي/i,25.01,55.08], [/al ain|العين/i,24.21,55.74], [/sharjah|الشارقة/i,25.35,55.42],
  [/abu dhabi|أبوظبي|أبو ظبي/i,24.46,54.38], [/fujairah|الفجيرة/i,25.12,56.33], [/ruwais|الرويس/i,24.11,52.73],
  [/dubai south|دبي الجنوب/i,24.91,55.16], [/dubai|دبي/i,25.20,55.27], [/hatta|حتا/i,24.81,56.11],
  [/ajman|عجمان/i,25.41,55.45], [/ras al khaimah|رأس الخيمة/i,25.78,55.94],
]
export function LinehaulPlanner({trip,vehicle,driver,base,locale,canUpdate,refresh}:{
  trip:Trip;vehicle?:Resource;driver?:Resource;base:string;locale:Locale;canUpdate:boolean;refresh:()=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(v:number)=>formattedNumber(v,locale)
  const [open,setOpen]=useState(false)
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [saved,setSaved]=useState(false)
  const [review,setReview]=useState<{input:object;result:Result}>()
  const [provider,setProvider]=useState<MapProviderStatus>()
  const [mode,setMode]=useState('estimate')
  const [coordinates,setCoordinates]=useState<Record<string,Place>>({})
  const results=useRef<HTMLElement>(null)
  useEffect(()=>{ if(review) results.current?.scrollIntoView({block:'start'}) },[review])
  const url=base+'/trips/'+trip.id+'/linehaul'
  const maps=base.replace(/\/transport$/,'/maps')
  useEffect(()=>{
    if(!open)return
    const abort=new AbortController()
    api<MapProviderStatus>(maps,{signal:abort.signal}).then(setProvider)
      .catch(()=>{if(!abort.signal.aborted)setProvider(undefined)})
    return ()=>abort.abort()
  },[maps,open])
  if (!['DRAFT','PLANNED'].includes(trip.status) || trip.stops.length<2 || trip.stops.length>9) return null

  async function preview(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form=new FormData(event.currentTarget)
    const number=(key:string)=>Number(form.get(key))
    const input={departure:form.get('departure'),speed:number('speed'),roadFactor:number('factor'),shiftMinutes:number('shift'),
      breakMinutes:number('pause'),occurrences:number('occurrences'),intervalDays:number('interval'),
      truck:mode==='road'?{heightM:number('height'),widthM:number('width'),lengthM:number('length'),grossTonnes:number('gross'),
        maxAxleTonnes:number('axleWeight'),axles:number('axles'),hazmat:form.has('hazmat')}:null,
      points:trip.stops.map(stop=>({id:stop.id,latitude:number('lat'+stop.id),longitude:number('lon'+stop.id),
        opens:form.get('open'+stop.id)||null,closes:form.get('close'+stop.id)||null,fixed:form.has('fixed'+stop.id)}))}
    setBusy(true)
    setError('')
    setSaved(false)
    setReview(undefined)
    try { setReview({ input, result:await api<Result>(url+'/preview',body('POST',input)) }) }
    catch (failure) { setError(mode==='road'?mapsError(failure,locale):errorText(failure,locale)) }
    finally { setBusy(false) }
  }
  async function apply() {
    if (!review) return
    setBusy(true)
    setError('')
    try {
      await api(url+'/apply',body('POST',{input:review.input,fingerprint:review.result.fingerprint,roadPreviewId:review.result.roadPreviewId??null}))
      setSaved(true)
      refresh()
    } catch (failure) { setError(mode==='road'?mapsError(failure,locale):errorText(failure,locale)) }
    finally { setBusy(false) }
  }
  const blockers:Record<string,string>={
    WINDOW_PRECEDENCE_OR_SHIFT:l('No stop sequence fits the appointment windows, pickup precedence, breaks and shift limit.',
      'لا يوجد ترتيب يتوافق مع المواعيد وأولوية الاستلام والاستراحات وحد الوردية.'),
    VEHICLE_UNAVAILABLE:l('The assigned vehicle is unavailable or expired.','المركبة المعيّنة غير متاحة أو صلاحيتها منتهية.'),
    PAYLOAD:l('The cargo exceeds the recorded payload capacity.','تتجاوز الحمولة السعة المسجّلة.'),
    EQUIPMENT:l('The assigned vehicle does not match the required equipment.','المركبة المعيّنة غير متوافقة مع المعدات المطلوبة.'),
    RESOURCE_OVERLAP:l('An assigned resource is already booked for another trip during this time.','أحد الموارد المعيّنة محجوز لرحلة أخرى خلال هذه الفترة.'),
    DRIVER_CALENDAR_UNAVAILABLE:l('An assigned driver or co-driver is unavailable during this time.','السائق المعيّن أو السائق المساعد غير متاح خلال هذه الفترة.'),
    ROAD_MATRIX_CONSTRAINTS:l('The truck matrix has no sequence that fits the operating windows and shift.','لا يوجد تسلسل في مصفوفة الشاحنة يناسب مواعيد التشغيل والوردية.'),
    ROAD_DIRECTIONS_CONSTRAINTS:l('The confirmed road legs no longer fit the operating windows and shift.','لم تعد مقاطع الطريق المؤكدة تناسب مواعيد التشغيل والوردية.'),
  }
  const result=review?.result
  const combination=trip.trailerId||trip.containerId
  const roadProfile=combination?undefined:vehicle
  const minute=(time:string)=>Number(time.slice(0,2))*60+Number(time.slice(3,5))
  const shift=driver?.shiftStart&&driver?.shiftEnd?(minute(driver.shiftEnd)-minute(driver.shiftStart)+1440)%1440:0
  return <>
    <button type="button" className="secondary" onClick={()=>{setOpen(true);setMode('estimate');setSaved(false);setReview(undefined);setError('')}}>
      {l('Optimize stops & linehaul','تحسين المحطات والنقل بين المدن')}
    </button>
    {open&&<EntryDrawer wide busy={busy} title={l('Optimize stops & linehaul','تحسين المحطات والنقل بين المدن')} onClose={()=>setOpen(false)}>
      <form id="linehaul-scenario" className="prototype-form" onSubmit={preview} onChange={()=>{setReview(undefined);setSaved(false)}}>
        <p className="tr-note">{mode==='road'
          ? l('Valhalla uses the mapped road network and the dimensions, weight and axle limits entered here. Confirm site coordinates and check local access restrictions before dispatch.',
              'يستخدم Valhalla شبكة الطرق المسجلة والأبعاد والوزن وحدود المحاور المدخلة هنا. أكّد إحداثيات الموقع وتحقق من قيود الدخول المحلية قبل الإرسال.')
          : l('Distances are estimates based on confirmed coordinates, a road factor and average speed. Verify dock windows and road restrictions before dispatch.',
              'تستند المسافات التقديرية إلى الإحداثيات المؤكدة ومعامل الطريق ومتوسط السرعة. تحقق من مواعيد الأرصفة وقيود الطرق قبل الإرسال.')}</p>
        <fieldset className="tr-grid" disabled={busy}>
          {provider?.routingConfigured&&provider.routingEnabled&&<SelectField title={l('Routing source','مصدر التوجيه')} value={mode}
            onChange={event=>{setMode(event.target.value);setError('')}}>
            <option value="road">{l('Valhalla truck routing','توجيه الشاحنات عبر Valhalla')}</option>
            <option value="estimate">{l('Local distance estimate','تقدير المسافة المحلي')}</option>
          </SelectField>}
          <TextField name="departure" required title={l('First departure','المغادرة الأولى')} type="datetime-local" defaultValue={trip.plannedDispatchAt?.slice(0,16)}/>
          {mode==='road'?<><input type="hidden" name="speed" value="65"/><input type="hidden" name="factor" value="1.25"/></>:<>
            <TextField name="speed" required title={l('Average speed (km/h)','متوسط السرعة (كم/س)')} type="number" defaultValue={65} min={10} max={120}/>
            <TextField name="factor" required title={l('Road distance factor','معامل مسافة الطريق')} type="number" defaultValue={1.25} min={1} max={3} step=".01"/>
          </>}
          <TextField name="shift" required title={l('Maximum shift (minutes)','الحد الأقصى للوردية (بالدقائق)')} type="number" defaultValue={shift>=15?shift:540} min={15} max={1440}/>
          <TextField name="pause" required title={l('Break allowance (minutes)','مدة الاستراحة (بالدقائق)')} type="number" defaultValue={45} min={0} max={60}/>
          <TextField name="occurrences" required title={l('Departures to preview','عدد المغادرات للمعاينة')} type="number" defaultValue={1} min={1} max={14}/>
          <TextField name="interval" required title={l('Days between departures','الأيام بين المغادرات')} type="number" defaultValue={1} min={1} max={14}/>
        </fieldset>
        {mode==='road'&&<fieldset className="tr-grid tr-inset" disabled={busy}>
          <legend>{l('Vehicle dimensions and limits','أبعاد المركبة وحدودها')}</legend>
          {roadProfile&&<p className="tr-note tr-wide">{l('Vehicle master defaults','القيم الافتراضية لسجل المركبة')} · <bdi>{roadProfile.code}</bdi></p>}
          {combination&&<p className="tr-note tr-wide">{l('Enter the dimensions of the loaded vehicle combination.','أدخل أبعاد مجموعة المركبة مع الحمولة.')}</p>}
          <TextField name="height" required title={l('Height (m)','الارتفاع (م)')} type="number" step=".01" min=".5" max="10" defaultValue={roadProfile?.heightM ?? ''}/>
          <TextField name="width" required title={l('Width (m)','العرض (م)')} type="number" step=".01" min=".5" max="8" defaultValue={roadProfile?.widthM ?? ''}/>
          <TextField name="length" required title={l('Length (m)','الطول (م)')} type="number" step=".01" min="1" max="40" defaultValue={roadProfile?.lengthM ?? ''}/>
          <TextField name="gross" required title={l('Gross loaded weight (t)','الوزن الإجمالي مع الحمولة (طن)')} type="number" step=".01" min="1" max="100" defaultValue={roadProfile?.grossTonnes ?? ''}/>
          <TextField name="axleWeight" required title={l('Maximum axle load (t)','أقصى حمل للمحور (طن)')} type="number" step=".01" min=".5" max="40" defaultValue={roadProfile?.maxAxleTonnes ?? ''}/>
          <TextField name="axles" required title={l('Number of axles','عدد المحاور')} type="number" min="2" max="20" defaultValue={roadProfile?.axles ?? ''}/>
          <label><input type="checkbox" name="hazmat"/> {l('Carries hazardous materials','ينقل مواد خطرة')}</label>
        </fieldset>}
        <h3>{l('Stop coordinates & dock windows','إحداثيات المحطات ومواعيد الأرصفة')}</h3>
        <p className="tr-note">{l('Known cities start with approximate coordinates. Adjust them to the site. Keep a saved appointment fixed or provide both limits for a movable stop.',
          'تبدأ المدن المعروفة بإحداثيات تقريبية. صححها حسب الموقع. ثبّت الموعد المحفوظ أو حدّد بداية ونهاية النافذة للمحطة القابلة للنقل.')}</p>
        {trip.stops.map((stop,index)=>{
          const place=landmarks.find(([pattern])=>pattern.test(stop.location))
          const resolved=coordinates[stop.id]
          const site=(stop as typeof stop & {locationSnapshot?:{details?:{latitude?:number;longitude?:number;operatingFrom?:string;operatingTo?:string}}}).locationSnapshot?.details
          const day=trip.plannedDispatchAt?.slice(0,10)
          const window=(time?:string)=>day&&time?day+'T'+time.slice(0,5):undefined
          return <fieldset className="tr-grid tr-inset" key={stop.id} disabled={busy}>
            <legend><bdi>{n(index+1)} · {stop.location}</bdi></legend>
            <Fragment key={resolved?[resolved.latitude,resolved.longitude].join(','):'manual'}>
              <TextField name={'lat'+stop.id} title={l('Latitude','خط العرض')} type="number" min={-90} max={90} step="any" required defaultValue={resolved?.latitude??site?.latitude??place?.[1]}/>
              <TextField name={'lon'+stop.id} title={l('Longitude','خط الطول')} type="number" min={-180} max={180} step="any" required defaultValue={resolved?.longitude??site?.longitude??place?.[2]}/>
            </Fragment>
            {provider?.geocodingConfigured&&provider.geocodingEnabled&&<AddressLookup url={maps} locale={locale} location={stop.location}
              onUse={value=>{setCoordinates(previous=>({...previous,[stop.id]:value}));setReview(undefined);setSaved(false)}}/>}
            <TextField name={'open'+stop.id} title={l('Window opens','بداية النافذة')} type="datetime-local" defaultValue={stop.appointmentAt?.slice(0,16)??window(site?.operatingFrom)}/>
            <TextField name={'close'+stop.id} title={l('Window closes','نهاية النافذة')} type="datetime-local" defaultValue={stop.appointmentAt?.slice(0,16)??((site?.operatingFrom??'')<(site?.operatingTo??'')?window(site?.operatingTo):undefined)}/>
            <label><input name={'fixed'+stop.id} type="checkbox" defaultChecked={Boolean(stop.appointmentAt)}/>{' '}{l('Keep position and saved appointment','ثبّت الموقع والموعد المحفوظ')}</label>
          </fieldset>
        })}
        <div className="entry-actions"><button className="primary" disabled={busy}>{l('Preview optimized linehaul','معاينة النقل المحسّن')}</button></div>
      </form>
      {error&&<p className="tr-error" role="alert">{error}</p>}
      {saved&&<p className="tr-success" role="status">{l('Route saved to the trip.','تم حفظ المسار في الرحلة.')}</p>}
      {result&&<section ref={results} aria-label={l('Linehaul results','نتائج النقل بين المدن')}>
        <Facts entries={[
          {label:l('Current sequence · km / min','التسلسل الحالي · كم / د'),value:result.baseline?n(result.baseline.distanceKm)+' / '+n(result.baseline.dutyMinutes):'—'},
          {label:l('Proposed sequence · km / min','التسلسل المقترح · كم / د'),value:result.proposal?n(result.proposal.distanceKm)+' / '+n(result.proposal.dutyMinutes):'—'},
        ]}/>
        {result.road&&<>
          {result.road.geometry.length>1&&<TmsOneMap locale={locale} label={l('Proposed truck route','مسار الشاحنة المقترح')}
            points={pointsForMap(result.road.matrixOrder)} route={result.road.geometry}/>}
          <RoadMatrix view={result.road} locale={locale}/>
          {result.road.calculatedAt&&<p className="tr-note">{l('Road route calculated','وقت حساب مسار الطريق')} · {displayTime(result.road.calculatedAt,locale)}</p>}
        </>}
        {!!result.blockers.length&&<ul className="tr-error">{result.blockers.map(code=><li key={code}>{blockers[code]??code}</li>)}</ul>}
        {result.proposal&&<ol className="tr-linked">{result.proposal.visits.map(visit=><li key={visit.id}>
          <strong><bdi>{visit.location}</bdi></strong><span>{displayTime(visit.arrival,locale)} – {displayTime(visit.leaves,locale)}</span>
        </li>)}</ol>}
        {result.departures.length>1&&<details><summary>{l('Recurring departures','المغادرات المتكررة')}</summary><ol>{result.departures.map(row=><li key={row.departure}>
          {displayTime(row.departure,locale)} – {displayTime(row.finish,locale)}
        </li>)}</ol><p className="tr-note">{l('Future occurrences are forecasts. Applying updates the selected trip only.','المغادرات المستقبلية تقديرية. التطبيق يحدّث الرحلة المختارة فقط.')}</p></details>}
        {canUpdate&&result.proposal&&!result.blockers.length&&<button type="button" className="primary" onClick={()=>void apply()} disabled={busy||saved}>
          {l('Apply to this trip','تطبيق على هذه الرحلة')}
        </button>}
      </section>}
    </EntryDrawer>}
  </>
}
