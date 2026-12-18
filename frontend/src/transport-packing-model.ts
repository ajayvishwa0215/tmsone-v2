import { branchInstant } from './regional'
import type { Order, Resource } from './transport-model'

export type Dimensions = { length:number; width:number; height:number }
export type Cargo = { order:Order; dimensions:Dimensions; count:number; unitKg:number; turn:boolean; stack:boolean }
export type Truck = { vehicle:Resource; inside:Dimensions; doorWidth:number; doorHeight:number; cost:number }
export type Box = Dimensions & { x:number; y:number; z:number; orderId:string; serial:number; stack:boolean }
export type PackedTruck = { truck:Truck; boxes:Box[]; cargo:Cargo[]; kg:number; pallets:number }
export type PackingResult = { trucks:PackedTruck[]; unplaced:Cargo[]; cost:number }

export function pickupInstant(value:string|null|undefined) {
  return branchInstant(value)
}

const kg=(item:Cargo)=>Math.max(Math.ceil(item.order.weightTonnes*1000),item.count*item.unitKg)
const pallets=(item:Cargo)=>/^pallets?$|^plt$|^منصات?$|^طبليات?$/i.test(item.order.unit.trim())?item.order.quantity:0
function volume(size:Dimensions) { return size.length*size.width*size.height }
function lane(order:Order) { return [order.pickupLocation,order.deliveryLocation].map(x=>x.trim().replace(/\s+/g,' ').toLowerCase()).join('|') }
function overlaps(a:Box,b:Box) {
  return a.x<b.x+b.length && b.x<a.x+a.length && a.y<b.y+b.width && b.y<a.y+a.width
    && a.z<b.z+b.height && b.z<a.z+a.height
}
function put(previous:Box[],cargo:Cargo,truck:Truck,serial:number):Box|undefined {
  const {length,width,height}=cargo.dimensions
  const orientations=cargo.turn&&length!==width?[cargo.dimensions,{length:width,width:length,height}]:[cargo.dimensions]
  const xs=[...new Set([0,...previous.map(a=>a.x+a.length),...previous.map(a=>a.x)])].sort((a,b)=>a-b)
  const ys=[...new Set([0,...previous.map(a=>a.y+a.width),...previous.map(a=>a.y)])].sort((a,b)=>a-b)
  const tops=cargo.stack?previous.filter(b=>b.stack&&b.orderId===cargo.order.id&&b.z===0):[]
  const levels=[0,...new Set(tops.map(b=>b.height))].sort((a,b)=>a-b)
  for(const z of levels) for(const x of xs) for(const y of ys) for(const dim of orientations) {
    if(dim.width>truck.doorWidth||dim.height>truck.doorHeight||x+dim.length>truck.inside.length
        ||y+dim.width>truck.inside.width||z+dim.height>truck.inside.height) continue
    if(z>0&&!tops.some(b=>b.height===z && x>=b.x && y>=b.y && x+dim.length<=b.x+b.length && y+dim.width<=b.y+b.width)) continue
    const point={...dim,x,y,z,orderId:cargo.order.id,serial,stack:cargo.stack}
    if(!previous.some(box=>overlaps(box,point))) return point
  }
}
function attempt(item:Cargo,target:PackedTruck) {
  const equipment=target.truck.vehicle.equipment??'ANY'
  if(item.order.equipment!=='ANY'&&item.order.equipment!==equipment) return false
  if(target.cargo.some(other=>lane(other.order)!==lane(item.order))) return false
  const pickup=pickupInstant(item.order.pickupAt)
  if(!Number.isFinite(pickup)||target.cargo.some(other=>Math.abs(pickupInstant(other.order.pickupAt)-pickup)>3600000)) return false
  const latestPickup=Math.max(pickup,...target.cargo.map(other=>pickupInstant(other.order.pickupAt)))
  if([item,...target.cargo].some(other=>other.order.deliveryAt && pickupInstant(other.order.deliveryAt)<=latestPickup)) return false
  if(target.kg+kg(item)>Math.floor((target.truck.vehicle.capacityTonnes??0)*1000)) return false
  if(target.pallets+pallets(item)>(target.truck.vehicle.capacityPallets??0)) return false
  const boxes=[...target.boxes]
  for(let unit=0;unit<item.count;unit++) {
    const box=put(boxes,item,target.truck,unit+1)
    if(!box) return false
    boxes.push(box)
  }
  target.boxes=boxes
  target.cargo.push(item)
  target.kg+=kg(item)
  target.pallets+=pallets(item)
  return true
}
export function compareFleet(cargo:Cargo[],fleet:Truck[]):PackingResult[] {
  const orders=[
    [...cargo].sort((a,b)=>b.count*volume(b.dimensions)-a.count*volume(a.dimensions)),
    [...cargo].sort((a,b)=>kg(b)-kg(a)),
    [...cargo].sort((a,b)=>pickupInstant(a.order.pickupAt)-pickupInstant(b.order.pickupAt)),
  ]
  const sequences=[
    [...fleet].sort((a,b)=>a.cost-b.cost),
    [...fleet].sort((a,b)=>volume(b.inside)-volume(a.inside)),
    ...fleet.map(head=>[head,...fleet.filter(t=>t!==head).sort((a,b)=>a.cost-b.cost)]),
  ]
  const answers: PackingResult[]=[]
  const signatures=new Set<string>()
  for (const sequence of sequences) for(const demands of orders) {
    const trucks:PackedTruck[]=sequence.map(truck=>({truck,boxes:[],cargo:[],kg:0,pallets:0}))
    const unplaced=demands.filter(item=>!trucks.some(truck=>attempt(item,truck)))
    const used=trucks.filter(truck=>truck.cargo.length)
    const key=used.map(t=>t.truck.vehicle.id+'='+t.cargo.map(c=>c.order.id).sort().join(',')).sort().join('|')
    if(signatures.has(key)) continue
    signatures.add(key)
    answers.push({trucks:used,unplaced,cost:used.reduce((sum,t)=>sum+t.truck.cost,0)})
  }
  return answers.sort((a,b)=>a.unplaced.length-b.unplaced.length ||
    a.unplaced.reduce((sum,t)=>sum+t.count,0)-b.unplaced.reduce((sum,t)=>sum+t.count,0) ||
    a.cost-b.cost || a.trucks.length-b.trucks.length).slice(0,3)
}
