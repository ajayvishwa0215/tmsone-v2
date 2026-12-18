import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { EntryDrawer } from './entry-drawer'
import { choiceLabel, equipmentOptions, formattedNumber, label, money } from './transport-model'
import type { Locale, Order, Resource, Trip } from './transport-model'
import { Facts, SelectField, TextField } from './transport-ui'
import { compareFleet, pickupInstant } from './transport-packing-model'
import type { Box, PackingResult, PackedTruck } from './transport-packing-model'
import './transport-advanced.css'

const colors=['#45a9f2','#ffb75b','#56d7bd','#c6a4f2','#ef839e','#dcde79']
function PackingCanvas({load,locale}:{load:PackedTruck;locale:Locale}) {
  const [rotation,setRotation]=useState(35)
  const canvas=useRef<HTMLCanvasElement>(null)
  useEffect(()=>{
    const ctx=canvas.current?.getContext('2d')
    if(!ctx)return
    const w=640, h=360, dims=load.truck.inside, angle=rotation*Math.PI/180
    ctx.clearRect(0,0,w,h)
    const scale=Math.min(530/(dims.length+dims.width),245/(dims.height+(dims.length+dims.width)*.52))
    const xy=(x:number,y:number,z:number):[number,number]=>{
      const a=x-dims.length/2, b=y-dims.width/2
      return [w/2+(Math.cos(angle)*a-Math.sin(angle)*b)*scale, h*.66+(.49*(Math.sin(angle)*a+Math.cos(angle)*b)-z)*scale]
    }
    const polygon=(points:[number,number][],fill:string,stroke:string)=>{
      ctx.beginPath()
      points.forEach(([x,y],i)=>i===0?ctx.moveTo(x,y):ctx.lineTo(x,y))
      ctx.closePath(); ctx.fillStyle=fill; ctx.fill(); ctx.strokeStyle=stroke; ctx.stroke()
    }
    polygon([xy(0,0,0),xy(dims.length,0,0),xy(dims.length,dims.width,0),xy(0,dims.width,0)],'#dce8f5','#526783')
    ctx.setLineDash([4,4])
    polygon([xy(0,0,dims.height),xy(dims.length,0,dims.height),xy(dims.length,dims.width,dims.height),xy(0,dims.width,dims.height)],'transparent','#6682a4')
    for(const [x,y] of [[0,0],[dims.length,0],[dims.length,dims.width],[0,dims.width]]) {
      ctx.beginPath(); ctx.moveTo(...xy(x,y,0)); ctx.lineTo(...xy(x,y,dims.height)); ctx.stroke()
    }
    ctx.setLineDash([])
    const depth=(b:Box)=>Math.sin(angle)*(b.x+b.length/2)+Math.cos(angle)*(b.y+b.width/2)+b.z*.6
    for(const box of [...load.boxes].sort((a,b)=>depth(a)-depth(b))) {
      const {x,y,z,length,width,height}=box
      const tone=colors[load.cargo.findIndex(a=>a.order.id===box.orderId)%colors.length]
      polygon([xy(x,y+width,z),xy(x+length,y+width,z),xy(x+length,y+width,z+height),xy(x,y+width,z+height)],tone+'cc','#244660')
      const front=Math.sin(angle)>=0?x+length:x
      polygon([xy(front,y,z),xy(front,y+width,z),xy(front,y+width,z+height),xy(front,y,z+height)],tone+'a6','#244660')
      polygon([xy(x,y,z+height),xy(x+length,y,z+height),xy(x+length,y+width,z+height),xy(x,y+width,z+height)],tone,'#244660')
    }
  },[load,rotation])
  const l=(en:string,ar:string)=>label(locale,en,ar)
  return <div>
    <canvas ref={canvas} width={640} height={360} className="planning-packing-canvas" role="img"
      aria-label={l('Three-dimensional load view. Detailed box positions follow.','عرض ثلاثي الأبعاد للحمولة. تليه مواقع الصناديق بالتفصيل.')}/>
    <label className="planning-rotation">{l('Rotate load view','تدوير عرض الحمولة')} <input type="range" min={-70} max={80} value={rotation}
      onChange={e=>setRotation(Number(e.target.value))}/></label>
  </div>
}
export function PackingDrawer({orders,vehicles,trips,selection,locale,currency,onClose,onReview}:{
  orders:Order[]; vehicles:Resource[]; trips:Trip[]; selection:string[]; locale:Locale; currency:string;
  onClose:()=>void; onReview:(ids:string[],vehicle:Resource)=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [picked,setPicked]=useState(selection.slice(0,8))
  const [fleet,setFleet]=useState<string[]>([])
  const [results,setResults]=useState<PackingResult[]>([])
  const [scenario,setScenario]=useState(0)
  const [vehicleIndex,setVehicleIndex]=useState(0)
  const [error,setError]=useState('')
  const resultHeading=useRef<HTMLElement>(null)
  useEffect(()=>{ if(results.length) resultHeading.current?.scrollIntoView({block:'start'}) },[results])
  const selectedOrders=picked.flatMap(id=>orders.find(o=>o.id===id)??[])
  const used=new Set(trips.filter(t=>['DRAFT','PLANNED','DISPATCHED','IN_TRANSIT','DELAYED'].includes(t.status))
    .filter(t=>!t.plannedDispatchAt || selectedOrders.some(o=>Math.abs(pickupInstant(t.plannedDispatchAt)-pickupInstant(o.pickupAt))<86400000))
    .map(t=>t.vehicleId))
  const available=vehicles.filter(v=>v.availability==='AVAILABLE'&&v.capacityTonnes&&v.ownership!=='SUBCONTRACTED'&&!used.has(v.id)
    && selectedOrders.every(o=>Boolean(o.pickupAt) && (!v.expiryDate||v.expiryDate>=o.pickupAt!.slice(0,10))))
  const selectedTrucks=fleet.flatMap(id=>available.find(v=>v.id===id)??[])
  const result=results[scenario], load=result?.trucks[vehicleIndex]
  function run(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    const fields=new FormData(event.currentTarget)
    const value=(prefix:string,key:string)=>Number(fields.get(prefix+key))
    const dims=(key:string)=>({length:value('length',key),width:value('width',key),height:value('height',key)})
    const cargo=selectedOrders.map(order=>({order,dimensions:dims(order.id),count:value('count',order.id),unitKg:value('kg',order.id),
      turn:fields.has('turn'+order.id),stack:fields.has('stack'+order.id)}))
    if(cargo.reduce((sum,c)=>sum+c.count,0)>48){
      setError(l('Compare up to 48 pieces per run.','قارن ما يصل إلى ٤٨ قطعة في كل تشغيل.')); return
    }
    const truckData=selectedTrucks.map(vehicle=>({vehicle,inside:dims(vehicle.id),doorWidth:value('doorW',vehicle.id),doorHeight:value('doorH',vehicle.id),cost:value('cost',vehicle.id)}))
    if(truckData.some(t=>t.doorWidth>t.inside.width||t.doorHeight>t.inside.height)){
      setError(l('Door size cannot exceed the vehicle interior.','لا يمكن أن تتجاوز أبعاد الباب الأبعاد الداخلية.')); return
    }
    setResults(compareFleet(cargo,truckData)); setScenario(0); setVehicleIndex(0)
  }
  function dims(id:string, defaults?: {length?:number|null;width?:number|null;height?:number|null}) {
    return [
      {key:'length',title:l('Length (cm)','الطول (سم)'),max:1700,value:defaults?.length},
      {key:'width',title:l('Width (cm)','العرض (سم)'),max:300,value:defaults?.width},
      {key:'height',title:l('Height (cm)','الارتفاع (سم)'),max:380,value:defaults?.height},
    ].map(({key,title,max,value})=><TextField key={key} name={key+id}
        title={title} type="number" required min={1} max={max} defaultValue={value ?? ''}/>)
  }
  const n=(v:number)=>formattedNumber(v,locale)
  return <EntryDrawer wide title={l('Fleet mix & 3D packing','مزيج الأسطول والتعبئة ثلاثية الأبعاد')} onClose={onClose}>
    <form className="prototype-form" onSubmit={run} onChange={()=>setResults([])}>
      <p className="tr-note">{l('Compare up to six available vehicles and eight booked orders. Enter measured interior, door and piece dimensions. Review loading order, axle limits and securing with the loading team.',
        'قارن حتى ست مركبات متاحة وثمانية طلبات محجوزة. أدخل قياسات الحيز الداخلي والأبواب والقطع. راجع ترتيب التحميل وأحمال المحاور والتثبيت مع فريق التحميل.')}</p>
      <div className="planning-select-list">
        <h3>{l('Booked orders','الطلبات المحجوزة')}</h3>
        {orders.slice(0,100).map(o=><label key={o.id}><input type="checkbox" checked={picked.includes(o.id)}
          disabled={picked.length>=8&&!picked.includes(o.id)} onChange={e=>setPicked(ids=>e.target.checked?[...ids,o.id]:ids.filter(id=>id!==o.id))}/>
          <bdi>{o.reference}</bdi> · {o.customerName} · {n(o.weightTonnes)} {l('t','طن')}</label>)}
      </div>
      {selectedOrders.map(o=>{
        const commodity=o.masterSnapshot?.commodity?.details, packageUnit=o.masterSnapshot?.package?.details
        const count=(commodity||packageUnit)&&Number.isInteger(o.quantity)&&o.quantity>0&&o.quantity<=48?o.quantity:1
        const length=Number(packageUnit?.lengthCm??commodity?.lengthCm),width=Number(packageUnit?.widthCm??commodity?.widthCm)
        const height=Number(packageUnit?.heightCm??commodity?.heightCm)
        const kg=(commodity||packageUnit)?Math.ceil(o.weightTonnes*1000/count):0
        return <fieldset className="tr-grid tr-inset" key={o.id}>
          <legend><bdi>{o.reference}</bdi> · {o.cargoDescription}</legend>
          <TextField name={'count'+o.id} title={l('Identical pieces','عدد القطع المتماثلة')} type="number" required min={1} max={48} defaultValue={count}/>
          <TextField name={'kg'+o.id} title={l('Weight per piece (kg)','وزن القطعة (كغ)')} type="number" min={1} max={50000} required defaultValue={kg||''}/>
          {dims(o.id,{length:length?Math.ceil(length):null,width:width?Math.ceil(width):null,height:height?Math.ceil(height):null})}
          <label><input type="checkbox" name={'turn'+o.id} defaultChecked={packageUnit?.rotatable!==false}/> {l('Allow 90° floor rotation','السماح بالدوران الأفقي ٩٠°')}</label>
          <label><input type="checkbox" name={'stack'+o.id} defaultChecked={packageUnit?.stackable===true&&Number(packageUnit.maxStackLayers??2)>=2}/> {l('Allow two layers of this piece','السماح بطبقتين من هذه القطعة')}</label>
        </fieldset>
      })}
      <div className="planning-select-list">
        <h3>{l('Available vehicles','المركبات المتاحة')}</h3>
        {available.length===0&&<p>{l('No eligible vehicles for the selected appointments.','لا توجد مركبات مؤهلة للمواعيد المحددة.')}</p>}
        {available.map(v=><label key={v.id}><input type="checkbox" checked={fleet.includes(v.id)} disabled={fleet.length>=6&&!fleet.includes(v.id)}
          onChange={e=>setFleet(ids=>e.target.checked?[...ids,v.id]:ids.filter(id=>id!==v.id))}/>
          <bdi>{v.code}</bdi> · {choiceLabel(equipmentOptions,v.equipment,locale)} · {n(v.capacityTonnes??0)} {l('t','طن')}</label>)}
      </div>
      {selectedTrucks.map(v=><fieldset className="tr-grid tr-inset" key={v.id}>
        <legend><bdi>{v.code}</bdi> · {l('Measured interior','الأبعاد الداخلية المقاسة')}</legend>
        {dims(v.id,{length:v.insideLengthCm,width:v.insideWidthCm,height:v.insideHeightCm})}
        <TextField name={'doorW'+v.id} title={l('Door width (cm)','عرض الباب (سم)')} type="number" min={1} max={300} required defaultValue={v.doorWidthCm ?? ''}/>
        <TextField name={'doorH'+v.id} title={l('Door height (cm)','ارتفاع الباب (سم)')} type="number" min={1} max={380} required defaultValue={v.doorHeightCm ?? ''}/>
        <TextField name={'cost'+v.id} title={l('Estimated trip cost','تكلفة الرحلة التقديرية')+' · '+currency} type="number" min={0} max={1000000} step=".01" required/>
      </fieldset>)}
      {error&&<p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions"><button className="primary" disabled={!selectedTrucks.length||!selectedOrders.length}>
        {l('Compare fleets and pack','مقارنة الأساطيل وتعبئة الحمولة')}
      </button></div>
    </form>
    {result&&<section ref={resultHeading} className="planning-result" aria-label={l('Packing results','نتائج التعبئة')}>
      <SelectField title={l('Fleet alternative','بديل الأسطول')} value={String(scenario)}
        onChange={e=>{setScenario(Number(e.target.value));setVehicleIndex(0)}}>
        {results.map((candidate,i)=><option key={i} value={i}>{i===0?l('Recommended','موصى به'):l('Alternative','بديل')+' '+n(i+1)}
          {' · '+n(candidate.trucks.length)+' '+l('vehicles','مركبات')+' · '+money(candidate.cost,locale,currency)}</option>)}
      </SelectField>
      <Facts entries={[
        {label:l('Estimated cost','التكلفة المقدرة'),value:money(result.cost,locale,currency)},
        {label:l('Unplaced orders','الطلبات غير المعبأة'),value:n(result.unplaced.length)},
      ]}/>
      {!!result.unplaced.length&&<p className="tr-error">{l('No position in this mix meets the size, door, payload, pallet, lane or timing limits for','لا يوجد موضع في هذا المزيج يستوفي قيود الأبعاد أو الباب أو الوزن أو عدد المنصات أو المسار أو الوقت للطلبات')}
        {' '}<bdi>{result.unplaced.map(c=>c.order.reference).join(', ')}</bdi>.</p>}
      {load&&<>
        <SelectField searchable={locale} title={l('Vehicle view','عرض المركبة')} value={String(vehicleIndex)} onChange={e=>setVehicleIndex(Number(e.target.value))}>
          {result.trucks.map((row,index)=><option key={row.truck.vehicle.id} value={index}>{row.truck.vehicle.code}</option>)}
        </SelectField>
        <PackingCanvas load={load} locale={locale}/>
        <Facts entries={[
          {label:l('Loading weight (kg)','وزن التحميل (كغ)'),value:n(load.kg)},
          {label:l('Packed pieces','القطع المعبأة'),value:n(load.boxes.length)},
        ]}/>
        <details><summary>{l('Box positions · cm','مواضع الصناديق · سم')}</summary>
          <div className="table-scroll"><GridTable gridId="load-packing-placements"><thead><tr>{[l('Order','الطلب'),l('Piece','القطعة'),'X','Y','Z','L × W × H'].map(title=><th key={title}>{title}</th>)}</tr></thead>
            <tbody>{load.boxes.map(b=><tr key={b.orderId+b.serial}><td><bdi>{load.cargo.find(c=>c.order.id===b.orderId)?.order.reference}</bdi></td>
              {[b.serial,b.x,b.y,b.z].map((v,i)=><td key={i}>{n(v)}</td>)}<td><bdi>{[b.length,b.width,b.height].join(' × ')}</bdi></td></tr>)}</tbody>
          </GridTable></div>
        </details>
        <div className="entry-actions"><button className="primary" type="button" onClick={()=>onReview(load.cargo.map(c=>c.order.id),load.truck.vehicle)}>
          {l('Review vehicle load','مراجعة حمولة المركبة')}
        </button></div>
      </>}
    </section>}
  </EntryDrawer>
}
