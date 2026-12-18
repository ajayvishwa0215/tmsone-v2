import { GridTable } from './grid-table'
import { useState } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory } from './record-history'
import { body, displayTime, errorText, formattedNumber, label } from './transport-model'
import type { Locale, Order } from './transport-model'
import { SelectField, TextField } from './transport-ui'
import './transport-schedule.css'

type Mode = 'OWN_FLEET' | 'SUBHIRE' | 'MIXED'
type Allocation = 'OWN_FLEET' | 'SUBHIRE' | 'UNASSIGNED'
type Reason = 'ORDER_UNAVAILABLE' | 'PICKUP_PASSED' | 'DELIVERY_WINDOW' | 'FLEET_UNAVAILABLE' | 'TENDER_DEADLINE' | 'NO_CARRIER_CAPACITY'
type Line = {
  orderId: string; reference: string; origin: string; destination: string; departure: string; arrival: string; deadline: string | null
  allocation: Allocation; vehicle: string | null; driver: string | null; carrier: string | null; responseDue: string | null; reason: Reason | null
}
type Proposal = { id: string; expiresAt: string; plan: { lines: Line[] } }
type Receipt = {
  created: { orderId: string; orderReference: string; tripId: string; tripReference: string; tenderId: string | null; tenderReference: string | null }[]
}

const reasons: Record<Reason, [string, string]> = {
  ORDER_UNAVAILABLE: ['Order has already been assigned or changed', 'سبق تخصيص الطلب أو تغيرت حالته'],
  PICKUP_PASSED: ['Pickup appointment has passed', 'انقضى موعد الاستلام'],
  DELIVERY_WINDOW: ['The entered duration exceeds the delivery window', 'المدة المدخلة تتجاوز نافذة التسليم'],
  FLEET_UNAVAILABLE: ['No available vehicle and driver meet the recorded constraints', 'لا تتوفر مركبة وسائق يستوفيان القيود المسجلة'],
  TENDER_DEADLINE: ['Insufficient time for a carrier response before pickup', 'لا يوجد وقت كافٍ لرد الناقل قبل الاستلام'],
  NO_CARRIER_CAPACITY: ['No open carrier capacity matches the lane, equipment, weight and time', 'لا تتوفر سعة لدى ناقل تطابق المسار والمعدات والوزن والوقت'],
}

export function ScheduleDrawer({ base, locale, currency, eligible, selected, allowSubhire, canViewHistory, onClose, onApply, onTrip }: {
  base: string; locale: Locale; currency: string; eligible: Order[]; selected: string[]; allowSubhire: boolean; canViewHistory: boolean
  onClose: () => void; onApply: () => void; onTrip: (id: string) => void
}) {
  const l=(en: string, ar: string) => label(locale,en,ar)
  const [orderIds,setOrderIds]=useState(() => selected.filter(id => eligible.some(order=>order.id===id)).slice(0,50))
  const [mode,setMode]=useState<Mode>('OWN_FLEET')
  const [duration,setDuration]=useState('60')
  const [lead,setLead]=useState('30')
  const [budget,setBudget]=useState('')
  const [query,setQuery]=useState('')
  const [proposal,setProposal]=useState<Proposal>()
  const [receipt,setReceipt]=useState<Receipt>()
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const count=proposal?.plan.lines.filter(line=>line.allocation!=='UNASSIGNED').length ?? 0
  const search=query.trim().toLocaleLowerCase()
  const list=eligible.filter(order=>[order.reference,order.customerName,order.pickupLocation,order.deliveryLocation]
    .some(value=>value?.toLocaleLowerCase().includes(search)))
  const allocationName=(value: Allocation)=>value==='OWN_FLEET' ? l('Own fleet','الأسطول الداخلي')
    : value==='SUBHIRE' ? l('Subhire','ناقل متعاقد') : l('Unassigned','غير مخصص')

  function changed() {
    setProposal(undefined)
    setError('')
  }

  async function run(apply: boolean) {
    if (busy || (apply && !proposal)) return
    setBusy(true)
    setError('')
    try {
      if (apply && proposal) {
        const result=await api<Receipt>(`${base}/schedule-proposals/${proposal.id}/apply`,{method:'POST'})
        setReceipt(result)
        onApply()
      } else {
        setProposal(await api<Proposal>(`${base}/schedule-proposals`,body('POST',{
          orderIds,mode,durationMinutes:Number(duration),
          ...(mode!=='OWN_FLEET' ? { tenderLeadMinutes:Number(lead),tenderBudget:budget } : {}),
        })))
      }
    } catch(reason) {
      if (reason instanceof ApiError && reason.status===409 && !reason.code) {
        setProposal(undefined)
        setError(l('Orders or resources changed, or the proposal expired. Generate a fresh proposal.','تغيرت الطلبات أو الموارد أو انتهت صلاحية الاقتراح. أنشئ اقتراحاً جديداً.'))
      } else setError(errorText(reason,locale))
    } finally { setBusy(false) }
  }

  return <EntryDrawer wide title={l('One-click scheduling','الجدولة بنقرة واحدة')}
    description={l('Review proposed assignments for booked orders before creating trip or tender drafts.','راجع التخصيصات المقترحة للطلبات المحجوزة قبل إنشاء مسودات الرحلات أو العطاءات.')}
    onClose={onClose} busy={busy}>
    <RecordDrawerHistory base={base} kind="SCHEDULE_PROPOSAL" id={proposal?.id} locale={locale} enabled={canViewHistory} busy={busy}>
    <div className="tr-stack schedule-drawer">
      {receipt ? <>
        <p role="status" className="tr-success">{l('Schedule applied. Drafts are ready for review.','تم تطبيق الجدول. المسودات جاهزة للمراجعة.')}</p>
        <ul className="tr-linked schedule-receipt">{receipt.created.map(row=><li key={row.tripId}>
          <div><strong><bdi>{row.tripReference}</bdi></strong> · <bdi>{row.orderReference}</bdi>
            {row.tenderReference && <small className="tr-secondary">{l('Draft tender','مسودة عطاء')} · <bdi>{row.tenderReference}</bdi></small>}</div>
          <button type="button" className="secondary" onClick={()=>onTrip(row.tripId)}>{l('Open trip','فتح الرحلة')}</button>
        </li>)}</ul>
        {receipt.created.some(row=>row.tenderId) && <p className="tr-note">{l('Open Carrier Network to review and publish the draft tenders.','افتح شبكة الناقلين لمراجعة مسودات العطاءات ونشرها.')}</p>}
        <div className="entry-actions"><button type="button" className="primary" onClick={onClose}>{l('Done','تم')}</button></div>
      </> : <>
        <form onSubmit={event=>{event.preventDefault();void run(false)}}>
          <fieldset className="tr-grid" disabled={busy}>
            <legend>{l('Scheduling inputs','مدخلات الجدولة')}</legend>
            <SelectField title={l('Capacity source','مصدر السعة')} value={mode} onChange={event=>{setMode(event.target.value as Mode);changed()}}>
              <option value="OWN_FLEET">{l('Own fleet','الأسطول الداخلي')}</option>
              {allowSubhire && <><option value="MIXED">{l('Own fleet, then subhire','الأسطول الداخلي ثم الناقلون')}</option>
                <option value="SUBHIRE">{l('Subhires only','الناقلون المتعاقدون فقط')}</option></>}
            </SelectField>
            <TextField title={l('Estimated trip duration (minutes)','مدة الرحلة المقدرة (بالدقائق)')} type="number" required
              min="1" max="1440" value={duration} onChange={event=>{setDuration(event.target.value);changed()}} />
            {mode!=='OWN_FLEET' && <>
              <TextField title={l('Carrier response lead time (minutes)','المهلة لرد الناقل (بالدقائق)')} type="number" required
                min="15" max="1440" value={lead} onChange={event=>{setLead(event.target.value);changed()}} />
              <TextField title={l('Tender budget per order','ميزانية العطاء لكل طلب')+' · '+currency} type="number" required
                min="0.01" max="99999999999999.99" step="0.01" value={budget} onChange={event=>{setBudget(event.target.value);changed()}} />
            </>}
          </fieldset>
          <p className="tr-note">{l('The duration entered applies to each selected order. Use it to account for driving, loading and unloading.','تطبق المدة المدخلة على كل طلب محدد. استخدمها لتغطية القيادة والتحميل والتفريغ.')}</p>
          {mode !== 'SUBHIRE' && <p className="tr-note">{l(
            'Among eligible drivers, scheduling prefers fewer assigned minutes across the pickup day and the preceding six days.',
            'تُفضّل الجدولة السائق المؤهل الذي لديه أقل دقائق عمل مجدولة خلال يوم الاستلام والأيام الستة السابقة.',
          )}</p>}
          <TextField title={l('Search booked orders','البحث في الطلبات المحجوزة')} type="search" value={query}
            onChange={event=>setQuery(event.target.value)} />
          <p className="tr-note">{formattedNumber(orderIds.length,locale)} / {formattedNumber(50,locale)} {l('orders selected','طلباً محدداً')}</p>
          <div className="table-wrap schedule-orders"><GridTable gridId="scheduling-orders">
            <thead><tr><th scope="col">{l('Select','تحديد')}</th><th scope="col">{l('Order / customer','الطلب / العميل')}</th>
              <th scope="col">{l('Lane','المسار')}</th><th scope="col">{l('Pickup','الاستلام')}</th></tr></thead>
            <tbody>{list.map(order=>{
              const chosen=orderIds.includes(order.id)
              return <tr key={order.id}><td><input type="checkbox" aria-label={order.reference} checked={chosen}
                disabled={busy || (!chosen && orderIds.length>=50)} onChange={()=>{setOrderIds(previous=>chosen
                  ? previous.filter(id=>id!==order.id) : [...previous,order.id]);changed()}} /></td>
                <td><strong><bdi>{order.reference}</bdi></strong><small className="tr-secondary">{order.customerName}</small></td>
                <td><bdi>{order.pickupLocation}</bdi> {l('→','←')} <bdi>{order.deliveryLocation}</bdi></td>
                <td>{displayTime(order.pickupAt,locale)}</td></tr>
            })}</tbody>
          </GridTable></div>
          {!list.length && <p className="tr-note">{l('No booked orders match the search.','لا توجد طلبات محجوزة تطابق البحث.')}</p>}
          <div className="tr-actions tr-submit"><button type="submit" className="primary" disabled={busy || !orderIds.length}>
            {l('Generate schedule','إنشاء الجدول المقترح')}</button></div>
        </form>
        {proposal && <section className="schedule-proposal tr-stack" aria-label={l('Schedule proposal','الجدول المقترح')}>
          <h3>{l('Schedule proposal','الجدول المقترح')}</h3>
          <div className="table-scroll"><GridTable gridId="scheduling-proposal"><thead><tr>
            <th scope="col">{l('Order','الطلب')}</th><th scope="col">{l('Plan and timing','الخطة والتوقيت')}</th>
            <th scope="col">{l('Assignment or reason','التخصيص أو السبب')}</th>
          </tr></thead><tbody>{proposal.plan.lines.map(line=><tr key={line.orderId}>
            <td><bdi>{line.reference}</bdi></td>
            <td><strong>{allocationName(line.allocation)}</strong><small className="tr-secondary">
              {displayTime(line.departure,locale)} – {displayTime(line.arrival,locale)}</small></td>
            <td>{line.reason ? l(...reasons[line.reason]) : line.carrier ? <><bdi>{line.carrier}</bdi>
              <small className="tr-secondary">{l('Reply by','الرد قبل')} {displayTime(line.responseDue,locale)}</small></>
              : <><bdi>{line.vehicle}</bdi><small className="tr-secondary"><bdi>{line.driver}</bdi></small></>}</td>
          </tr>)}</tbody></GridTable></div>
          <p className="tr-note">{l('Applying this proposal creates drafts for assigned rows. Carrier awards and dispatch require their normal approvals.',
            'يؤدي تطبيق الاقتراح إلى إنشاء مسودات للصفوف المخصصة. تتطلب ترسية العطاءات والإرسال الموافقات المعتادة.')}</p>
        </section>}
        {error && <p className="tr-error" role="alert">{error}</p>}
        <div className="entry-actions">
          <button type="button" className="secondary" disabled={busy} onClick={onClose}>{l('Cancel','إلغاء')}</button>
          {proposal && <button type="button" className="primary" disabled={busy || !count} onClick={()=>void run(true)}>
            {l('Apply schedule','تطبيق الجدول')}</button>}
        </div>
      </>}
    </div>
    </RecordDrawerHistory>
  </EntryDrawer>
}
