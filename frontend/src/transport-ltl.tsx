import { regionalDate } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { formatLocale, body, displayTime, errorText, formattedNumber, label } from './transport-model'
import type { Load, Locale, Order } from './transport-model'
import { Block, Empty, Facts, SelectField, Status, TextField } from './transport-ui'
import './transport-advanced.css'

type Candidate={id:string;code:string;name:string;payload:number;loadPercent:number}
type Preview={fingerprint:string;references:string[];origin:string;destination:string;latestPickup:string;estimatedDelivery:string;
  weight:number;pallets:number;vehicles:Candidate[];blockers:string[]}
type Input={orderIds:string[];pickupTolerance:number;travelMinutes:number}

export function LtlDrawer({base,locale,orders,selected,onClose,onApplied}:{
  base:string;locale:Locale;orders:Order[];selected:string[];onClose:()=>void;onApplied:(load:Load)=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(v:number)=>formattedNumber(v,locale)
  const [selection,setSelection]=useState(selected.slice(0,20))
  const [review,setReview]=useState<{input:Input;plan:Preview;requestId:string}>()
  const [vehicleId,setVehicle]=useState('')
  const results=useRef<HTMLElement>(null)
  useEffect(()=>{ if(review) results.current?.scrollIntoView({block:'start'}) },[review])
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const urls=base+'/ltl'
  async function preview(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form=new FormData(event.currentTarget)
    const input={orderIds:selection,pickupTolerance:Number(form.get('tolerance')),travelMinutes:Number(form.get('minutes'))}
    setBusy(true)
    setError('')
    setReview(undefined)
    try {
      const plan=await api<Preview>(urls+'/preview',body('POST',input))
      setReview({input,plan,requestId:crypto.randomUUID()})
      setVehicle(plan.vehicles[0]?.id??'')
    } catch (failure) { setError(errorText(failure,locale)) }
    finally { setBusy(false) }
  }
  async function apply() {
    if(!review||!vehicleId)return
    setBusy(true)
    setError('')
    try {
      const load=await api<Load>(urls+'/apply',body('POST',{input:review.input,fingerprint:review.plan.fingerprint,
        requestId:review.requestId,vehicleId}))
      onApplied(load)
    } catch(failure) { setError(errorText(failure,locale)); setBusy(false) }
  }
  const issues:Record<string,string>={
    UNAVAILABLE_OR_DEDICATED:l('Choose available shared-service orders. Dedicated and full-truckload orders are excluded.',
      'اختر طلبات خدمة مشتركة متاحة. تُستبعد الطلبات المخصصة وحمولات الشاحنة الكاملة.'),
    DIFFERENT_LANES:l('Choose orders with the same pickup and delivery lane.','اختر طلبات بنفس مسار الاستلام والتسليم.'),
    APPOINTMENTS:l('The selected appointments do not fit the pickup tolerance and estimated travel time.',
      'لا تتناسب المواعيد المختارة مع فترة سماح الاستلام ومدة السفر المقدرة.'),
    INCOMPATIBLE_EQUIPMENT:l('The required equipment types differ.','تختلف أنواع المعدات المطلوبة.'),
    MISSING_WEIGHT:l('Enter the weight on each order before consolidating.','أدخل وزن كل طلب قبل التجميع.'),
    NO_CAPACITY:l('No ready vehicle meets the equipment, payload, pallet and time constraints.',
      'لا تستوفي أي مركبة جاهزة قيود المعدات والوزن والمنصات والوقت.'),
  }
  const plan=review?.plan
  return <EntryDrawer wide title={l('LTL consolidation','تجميع الشحنات الجزئية')} busy={busy} onClose={onClose}>
    <form className="prototype-form" onSubmit={preview} onChange={()=>setReview(undefined)}>
      <p className="tr-note">{l('Select shared-service orders for the same lane. The latest pickup sets the departure estimate. Saving creates a normal load you can reallocate or cancel before assigning a trip.',
        'اختر طلبات خدمة مشتركة على نفس المسار. يحدد آخر استلام المغادرة المقدرة. ينشئ الحفظ حمولة عادية يمكنك إعادة تخصيصها أو إلغاؤها قبل تعيين رحلة.')}</p>
      <fieldset className="tr-grid" disabled={busy}>
        <TextField name="tolerance" title={l('Maximum pickup gap (minutes)','أقصى فرق بين الاستلامات (دقيقة)')} type="number" defaultValue={60} min={0} max={120} required/>
        <TextField name="minutes" title={l('Travel and dwell estimate (minutes)','المدة المقدرة للسفر والانتظار (دقيقة)')} type="number" min={1} max={1440} required/>
      </fieldset>
      <fieldset className="planning-select-list" disabled={busy}>
        <legend>{l('Select at least two booked orders','اختر طلبين محجوزين على الأقل')}</legend>
        {orders.slice(0,150).map(o=><label key={o.id}>
          <input type="checkbox" checked={selection.includes(o.id)} disabled={selection.length>=20&&!selection.includes(o.id)}
            onChange={e=>setSelection(ids=>e.target.checked?[...ids,o.id]:ids.filter(id=>id!==o.id))}/>
          <bdi>{o.reference}</bdi> · {o.pickupLocation} → {o.deliveryLocation}
        </label>)}
      </fieldset>
      <div className="entry-actions"><button className="primary" disabled={busy||selection.length<2}>
        {l('Preview consolidation','معاينة التجميع')}</button></div>
    </form>
    {error&&<p className="tr-error" role="alert">{error}</p>}
    {plan&&<section ref={results} className="planning-result" aria-label={l('Consolidation result','نتيجة التجميع')}>
      <p><bdi>{plan.origin}</bdi> → <bdi>{plan.destination}</bdi> · <bdi>{plan.references.join(', ')}</bdi></p>
      <Facts entries={[
        {label:l('Weight / pallets','الوزن / المنصات'),value:n(plan.weight)+' '+l('t','طن')+' / '+n(plan.pallets)},
        {label:l('Estimated delivery','التسليم المتوقع'),value:displayTime(plan.estimatedDelivery,locale)},
        {label:l('Loads avoided if approved','الحمولات التي يتم تجنبها عند الموافقة'),value:plan.blockers.length?'—':n(plan.references.length-1)},
      ]}/>
      {!!plan.blockers.length&&<ul className="tr-error">{plan.blockers.map(code=><li key={code}>{issues[code]??code}</li>)}</ul>}
      {!plan.blockers.length&&<div className="entry-actions">
        <SelectField searchable={locale} title={l('Suitable vehicle','مركبة مناسبة')} value={vehicleId} disabled={busy} onChange={e=>setVehicle(e.target.value)}>
          {plan.vehicles.map(v=><option key={v.id} value={v.id}>{v.code} · {v.name} · {n(v.loadPercent)}%</option>)}
        </SelectField>
        <button type="button" className="primary" disabled={busy||!vehicleId} onClick={()=>void apply()}>{l('Approve and create load','اعتماد وإنشاء الحمولة')}</button>
      </div>}
    </section>}
  </EntryDrawer>
}

type Lane={origin:string;destination:string;orders:number}
type Day={day:string;booked:number;forecastOrders:number|null;projectedTonnes:number;history:boolean}
type Forecast={businessDate:string;historyDays:number;lanes:Lane[];selected:Lane|null;days:Day[];historicalOrders:number}
type Source={id:string;reference:string;status:string;pickupAt:string;weightTonnes:number}
const laneId=(lane:Lane)=>JSON.stringify([lane.origin,lane.destination])

export function LtlForecast({base,locale,revision=0,onOrder}:{base:string;locale:Locale;revision?:number;onOrder?:(id:string)=>void}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const n=(v:number)=>formattedNumber(v,locale)
  const [data,setData]=useState<Forecast>()
  const [days,setDays]=useState('7')
  const [lane,setLane]=useState('')
  const [chosen,setChosen]=useState('')
  const [records,setRecords]=useState<Source[]>()
  const [error,setError]=useState('')
  const [explain,setExplain]=useState('')
  const url=base+'/ltl/forecast'
  useEffect(()=>{
    const abort=new AbortController()
    const params=new URLSearchParams({days})
    if(lane) {
      const [origin,destination]=JSON.parse(lane)
      params.set('origin',origin)
      params.set('destination',destination)
    }
    api<Forecast>(url+'?'+params,{signal:abort.signal}).then(result=>{setData(result);setError('')})
      .catch(failure=>{if(!abort.signal.aborted)setError(errorText(failure,locale))})
    return ()=>abort.abort()
  },[days,lane,locale,revision,url])
  useEffect(()=>{
    if(!chosen||!data?.selected)return
    const abort=new AbortController()
    const params=new URLSearchParams({day:chosen,origin:data.selected.origin,destination:data.selected.destination})
    api<Source[]>(url+'/orders?'+params,{signal:abort.signal}).then(rows=>{setRecords(rows);setExplain('')})
      .catch(failure=>{if(!abort.signal.aborted)setExplain(errorText(failure,locale))})
    return ()=>abort.abort()
  },[chosen,data?.selected,locale,url])
  function clearSelection() { setChosen(''); setRecords(undefined); setExplain('') }
  const formatDay=(day:string)=>regionalDate(formatLocale(locale),{weekday:'short',day:'numeric',month:'short',timeZone:'UTC'})
    .format(new Date(day+'T00:00:00Z'))
  const future=data?.days.filter(row=>!row.history)??[]
  const maximum=Math.max(1,...future.map(row=>row.forecastOrders??row.booked))
  function showDay(day:string) { setRecords(undefined);setExplain('');setChosen(day) }
  return <Block title={l('LTL lane demand forecast','توقع الطلب على مسارات الشحن الجزئي')} className="transport-board">
    <p className="tr-note">{l('The forecast averages eight matching weekdays, including zero-volume days. Confirmed bookings are carried forward as a minimum. Select a bar or date to see its orders.',
      'يحسب التوقع متوسط ثمانية أيام مماثلة من الأسبوع، بما فيها الأيام بلا حجم. تُستخدم الحجوزات المؤكدة كحد أدنى. اختر عموداً أو تاريخاً لعرض طلباته.')}</p>
    {error&&<p className="tr-error" role="alert">{error}</p>}
    {!data?.selected?<Empty locale={locale}>{data?l('No eligible lane orders in the forecast window.','لا توجد طلبات مسارات مؤهلة في فترة التوقع.'):
      l('Loading lane demand…','جارٍ تحميل طلب المسارات…')}</Empty>:<>
      <div className="tr-grid">
        <SelectField searchable={locale} title={l('Forecast lane','مسار التوقع')} value={lane||laneId(data.selected)} onChange={e=>{setLane(e.target.value);clearSelection()}}>
          {data.lanes.map(row=><option value={laneId(row)} key={laneId(row)}>{row.origin} → {row.destination}</option>)}
        </SelectField>
        <SelectField title={l('Projection days','أيام التوقع')} value={days} onChange={e=>{setDays(e.target.value);clearSelection()}}>
          {[7,14].map(d=><option key={d} value={d}>{n(d)}</option>)}
        </SelectField>
      </div>
      <p className="tr-note">{data.historicalOrders?l('Historical orders','الطلبات التاريخية')+' · '+n(data.historicalOrders)
        :l('No lane history yet. Only booked volume is shown.','لا يوجد سجل سابق للمسار. تُعرض الحجوزات فقط.')}</p>
      <div className="planning-forecast-chart">{future.map(row=><button className="planning-forecast-day" type="button" key={row.day}
        onClick={()=>showDay(row.day)} aria-pressed={chosen===row.day} aria-label={formatDay(row.day)+' · '+n(row.forecastOrders??row.booked)}>
        <b>{n(row.forecastOrders??row.booked)}</b><span className="planning-forecast-track" aria-hidden="true">
          <span style={{height:100*(row.forecastOrders??row.booked)/maximum+'%'}}><i style={{height:100*row.booked/Math.max(1,row.forecastOrders??row.booked)+'%'}}/></span>
        </span><time dateTime={row.day}>{formatDay(row.day)}</time></button>)}</div>
      <details><summary>{l('Daily figures and history','الأرقام اليومية والسجل التاريخي')}</summary>
        <div className="table-scroll"><GridTable gridId="ltl-demand-forecast"><thead><tr>{[l('Day','اليوم'),l('Recorded orders','الطلبات المسجلة'),l('Forecast orders','الطلبات المتوقعة'),l('Weight (t)','الوزن (طن)')].map(s=><th key={s}>{s}</th>)}</tr></thead>
        <tbody>{[...future,...data.days.filter(row=>row.history).reverse()].map(row=><tr key={row.day}>
          <td><button className="small-button" type="button" onClick={()=>showDay(row.day)}>{formatDay(row.day)}</button></td>
          <td>{n(row.booked)}</td><td>{row.forecastOrders==null?'—':n(row.forecastOrders)}</td><td>{n(row.projectedTonnes)}</td>
        </tr>)}</tbody></GridTable></div>
      </details>
      {chosen&&<section className="planning-result" aria-label={l('Forecast source orders','الطلبات المصدر للتوقع')}>
        <h3>{l('Recorded orders','الطلبات المسجلة')} · {formatDay(chosen)}</h3>
        {explain?<p className="tr-error" role="alert">{explain}</p>:!records?
          <p>{l('Loading orders…','جارٍ تحميل الطلبات…')}</p>:!records.length?<p>{l('No recorded orders on this day.','لا توجد طلبات مسجلة في هذا اليوم.')}</p>:
          <ul className="tr-linked">{records.map(o=><li key={o.id}>
            {onOrder?<button className="small-button" type="button" onClick={()=>onOrder(o.id)}><bdi>{o.reference}</bdi></button>:<bdi>{o.reference}</bdi>}
            <span>{n(o.weightTonnes)} {l('t','طن')}</span><Status value={o.status} locale={locale}/>
          </li>)}</ul>}
      </section>}
    </>}
  </Block>
}
