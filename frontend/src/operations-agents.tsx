import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory } from './record-history'
import { body, displayTime, errorText, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, SelectField, TextArea, TextField } from './transport-ui'
import './transport-advanced.css'

type Kind='TRIP_DRAFT'|'DRIVER_MESSAGE'|'POD_FOLLOW_UP'|'INVOICE_DRAFT'
type Grant={kind:Kind;canSubmit:boolean;canApprove:boolean;canReject?:boolean}
type Target={id:string;reference:string;detail:string}
type Input={kind:Kind;sourceId:string;duration:number|null;message:string|null;arabic:boolean}
type Snapshot={version:string;reference:string;detail:string;amount:string|null;currency:string|null;departure:string|null;arrival:string|null;
  driver:string|null;vehicle:string|null;message:string|null}
type Proposal={id:string;kind:Kind;input:Input;snapshot:Snapshot;receipt:{id:string;reference:string}|null;status:'PENDING'|'APPLIED'|'REJECTED';
  requestedBy:string;maker:string;reviewer:string|null;decisionNote:string|null;requestedAt:string;decidedAt:string|null;expiresAt:string;expired:boolean}
type Register={actor:string;actions:Grant[];proposals:Proposal[]}
const titles:Record<Kind,[string,string]>={
  TRIP_DRAFT:['Prepare trip draft','إعداد مسودة رحلة'],
  DRIVER_MESSAGE:['Message assigned driver','مراسلة السائق المعيّن'],
  POD_FOLLOW_UP:['Request proof of delivery','طلب إثبات التسليم'],
  INVOICE_DRAFT:['Prepare invoice draft','إعداد مسودة فاتورة'],
}
const explanations:Record<Kind,[string,string]>={
  TRIP_DRAFT:['Matches an unassigned booked order with available own-fleet resources. Approval creates a trip draft.',
    'يطابق طلباً محجوزاً غير معيّن مع موارد الأسطول المتاحة. ينشئ الاعتماد مسودة رحلة.'],
  DRIVER_MESSAGE:['Posts the reviewed message to the assigned trip in Driver Workspace.',
    'ينشر الرسالة التي تمت مراجعتها في الرحلة المعيّنة ضمن مساحة عمل السائق.'],
  POD_FOLLOW_UP:['Drafts a reminder for a final-delivery assignment with missing proof. The driver records the actual proof.',
    'يعد تذكيراً لرحلة التسليم النهائي التي ينقصها الإثبات. يسجل السائق إثبات التسليم الفعلي.'],
  INVOICE_DRAFT:['Uses signed delivery evidence and current pricing to prepare a draft. Invoice approval and issue follow the billing workflow.',
    'يستخدم إثبات التسليم الموقّع والتسعير الحالي لإعداد مسودة. يتبع اعتماد الفاتورة وإصدارها سير عمل الفوترة.'],
}
function SnapshotDetail({ snapshot,locale }: {snapshot:Snapshot;locale:Locale}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  return <>
    <Facts entries={[
      {label:l('Source record','السجل المصدر'),value:<bdi>{snapshot.reference}</bdi>},
      {label:l('Source details','تفاصيل المصدر'),value:snapshot.detail},
      ...(snapshot.vehicle?[{label:l('Vehicle','المركبة'),value:snapshot.vehicle}]:[]),
      ...(snapshot.driver?[{label:l('Driver','السائق'),value:snapshot.driver}]:[]),
      ...(snapshot.departure?[{label:l('Departure','المغادرة'),value:displayTime(snapshot.departure,locale)},
        {label:l('Expected arrival','الوصول المتوقع'),value:displayTime(snapshot.arrival,locale)}]:[]),
      ...(snapshot.amount&&snapshot.currency?[{label:l('Net amount','المبلغ الصافي'),value:money(Number(snapshot.amount),locale,snapshot.currency)}]:[]),
    ]}/>
    {snapshot.message&&<div className="tr-inset planning-message"><strong>{l('Message to send','الرسالة التي ستُرسل')}</strong>
      <p dir="auto">{snapshot.message}</p></div>}
  </>
}
export function OperationsAgents({base,locale,version,canHistory,onNavigate}:{
  base:string;locale:Locale;version:number;canHistory:boolean;onNavigate?:(target:string,id?:string)=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const title=(kind:Kind)=>l(...titles[kind])
  const [register,setRegister]=useState<Register>()
  const [revision,refresh]=useState(0)
  const [issue,setIssue]=useState('')
  const [create,setCreate]=useState(false)
  const [opened,setOpened]=useState<Proposal>()
  const [status,setStatus]=useState('PENDING')
  const statusName=(row:Proposal)=>row.status==='APPLIED'?l('Applied','تم التطبيق'):row.status==='REJECTED'?l('Rejected','مرفوض'):
    row.expired?l('Expired','منتهي الصلاحية'):l('Awaiting review','بانتظار المراجعة')
  const saved=()=>refresh(n=>n+1)
  useEffect(()=>{
    const abort=new AbortController()
    api<Register>(base,{signal:abort.signal}).then(value=>{setRegister(value);setIssue('')})
      .catch(failure=>{if(!abort.signal.aborted)setIssue(errorText(failure,locale))})
    return ()=>abort.abort()
  },[base,locale,revision,version])
  const options=register?.actions.filter(a=>a.canSubmit)??[]
  const reviewGrant=register?.actions.find(action=>action.kind===opened?.kind)
  const isReviewer=Boolean(opened&&register&&opened.requestedBy!==register.actor)
  const rows=register?.proposals.filter(row=>!status || row.status===status)??[]
  return <Block title={l('Operations agents & approvals','وكلاء العمليات والموافقات')} className="transport-board"
    actions={options.length>0&&<button className="primary" type="button" onClick={()=>setCreate(true)}>
      {l('New agent proposal','اقتراح وكيل جديد')}</button>}>
    <p className="tr-note">{l('Agents prepare actions from the selected branch for an independent reviewer. Choose an action and inspect its source before submitting.',
      'تُعد الوكلاء إجراءات من سجلات الفرع المختار لمراجع مستقل. اختر إجراءً وراجع مصدره قبل الإرسال.')}</p>
    {issue&&<p className="tr-error" role="alert">{issue}</p>}
    <SelectField title={l('Approval status','حالة الموافقة')} value={status} onChange={e=>setStatus(e.target.value)}>
      <option value="PENDING">{l('Pending','قيد المراجعة')}</option><option value="APPLIED">{l('Applied','تم التطبيق')}</option>
      <option value="REJECTED">{l('Rejected','مرفوض')}</option><option value="">{l('All decisions','جميع القرارات')}</option>
    </SelectField>
    {rows.length===0?<Empty locale={locale}>{register?l('No proposals in this view.','لا توجد اقتراحات في هذا العرض.'):
      l('Loading approval queue…','جارٍ تحميل قائمة الموافقات…')}</Empty>:
      <div className="table-scroll"><GridTable gridId="assistant-approvals">
        <thead><tr>{[l('Action','الإجراء'),l('Record','السجل'),l('Requested by','مقدم الطلب'),l('Status','الحالة'),l('Review','المراجعة')].map(h=><th key={h}>{h}</th>)}</tr></thead>
        <tbody>{rows.map(row=><tr key={row.id}><td>{title(row.kind)}</td><td><bdi>{row.snapshot.reference}</bdi></td>
          <td>{row.maker}</td><td>{statusName(row)}</td><td>
            <button className="small-button" type="button" onClick={()=>setOpened(row)}>{l('Open proposal','فتح الاقتراح')}</button>
          </td></tr>)}</tbody>
      </GridTable></div>}
    {create&&<AgentDraft base={base} locale={locale} options={options} onClose={()=>setCreate(false)}
      onSaved={proposal=>{setCreate(false);setOpened(proposal);setStatus('PENDING');saved()}}/>}
    {opened&&<AgentReview proposal={opened} base={base} locale={locale} status={statusName(opened)} canHistory={canHistory}
      mayReject={isReviewer&&Boolean(reviewGrant?.canReject??reviewGrant?.canApprove)}
      mayApprove={isReviewer&&Boolean(reviewGrant?.canApprove)}
      onClose={()=>setOpened(undefined)} onDecided={row=>{setOpened(row);saved()}} onNavigate={onNavigate}/>}
  </Block>
}

function AgentDraft({base,locale,options,onClose,onSaved}:{base:string;locale:Locale;options:Grant[];onClose:()=>void;onSaved:(row:Proposal)=>void}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [kind,setKind]=useState<Kind>(options[0].kind)
  const [list,setList]=useState<Target[]>()
  const [source,setSource]=useState('')
  const [review,setReview]=useState<{input:Input;expected:Snapshot;requestId:string}>()
  const results=useRef<HTMLElement>(null)
  useEffect(()=>{ if(review) results.current?.scrollIntoView({block:'start'}) },[review])
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  useEffect(()=>{
    const abort=new AbortController()
    api<Target[]>(base+'/candidates?kind='+kind,{signal:abort.signal}).then(setList)
      .catch(failure=>{if(!abort.signal.aborted)setError(errorText(failure,locale))})
    return ()=>abort.abort()
  },[base,kind,locale])
  async function preview(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setBusy(true);setReview(undefined);setError('')
    const fields=new FormData(event.currentTarget)
    const input={kind,sourceId:source,duration:kind==='TRIP_DRAFT'?Number(fields.get('duration')):null,
      message:kind==='DRIVER_MESSAGE'?String(fields.get('message')).trim():null,arabic:locale==='ar'}
    try { setReview({input,expected:await api<Snapshot>(base+'/preview',body('POST',input)),requestId:crypto.randomUUID()}) }
    catch(failure){setError(errorText(failure,locale))}
    finally{setBusy(false)}
  }
  async function send() {
    if(!review)return
    setBusy(true);setError('')
    try { onSaved(await api<Proposal>(base,body('POST',review))) }
    catch(failure){setError(errorText(failure,locale));setBusy(false)}
  }
  return <EntryDrawer wide title={l('New agent proposal','اقتراح وكيل جديد')} busy={busy} onClose={onClose}>
    <form onSubmit={preview} className="prototype-form" onChange={()=>setReview(undefined)}>
      <fieldset className="tr-grid" disabled={busy}>
        <SelectField title={l('Agent action','إجراء الوكيل')} value={kind}
          onChange={e=>{setKind(e.target.value as Kind);setSource('');setList(undefined);setError('')}}>
          {options.map(a=><option key={a.kind} value={a.kind}>{l(...titles[a.kind])}</option>)}
        </SelectField>
        <SelectField title={l('Source record','السجل المصدر')} value={source} onChange={e=>setSource(e.target.value)}>
          <option value="">{l('Choose a record','اختر سجلاً')}</option>
          {list?.map(row=><option value={row.id} key={row.id}>{row.reference} · {row.detail}</option>)}
        </SelectField>
        {kind==='TRIP_DRAFT'&&<TextField name="duration" title={l('Estimated trip minutes','دقائق الرحلة المقدرة')} type="number" required min={1} max={1440}/>}
        {kind==='DRIVER_MESSAGE'&&<TextArea name="message" title={l('Driver message','رسالة السائق')} required rows={4} maxLength={1000} wide/>}
      </fieldset>
      <p className="tr-note">{l(...explanations[kind])}</p>
      {list&&list.length===0&&<p>{l('No eligible records are available.','لا توجد سجلات مؤهلة.')}</p>}
      <div className="entry-actions"><button className="primary" disabled={!source||busy}>{l('Preview agent action','معاينة إجراء الوكيل')}</button></div>
    </form>
    {error&&<p className="tr-error" role="alert">{error}</p>}
    {review&&<section ref={results} className="planning-result" aria-label={l('Agent proposal preview','معاينة اقتراح الوكيل')}>
      <SnapshotDetail snapshot={review.expected} locale={locale}/>
      <button className="primary" type="button" disabled={busy} onClick={()=>void send()}>
        {l('Submit for approval','إرسال للموافقة')}</button>
    </section>}
  </EntryDrawer>
}

function AgentReview({proposal,base,locale,status,mayReject,mayApprove,canHistory,onClose,onDecided,onNavigate}:{
  proposal:Proposal;base:string;locale:Locale;status:string;mayReject:boolean;mayApprove:boolean;canHistory:boolean;
  onClose:()=>void;onDecided:(row:Proposal)=>void;
  onNavigate?:(target:string,id?:string)=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  async function decide(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const value=new FormData(event.currentTarget)
    const button=(event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement|null
    setBusy(true);setError('')
    try {
      onDecided(await api<Proposal>(base+'/'+proposal.id+'/decision',
        body('POST',{approve:button?.value==='approve',reason:value.get('reason')})))
    } catch(failure){setError(errorText(failure,locale))}
    finally{setBusy(false)}
  }
  const workspace=proposal.kind==='TRIP_DRAFT'?'Dispatch & Trips':proposal.kind==='INVOICE_DRAFT'?'Customer Billing':'Driver Workspace'
  return <EntryDrawer title={l(...titles[proposal.kind])} description={status} busy={busy} onClose={onClose} wide>
    <RecordDrawerHistory base={base} kind={'AGENT_'+proposal.kind} id={proposal.id} locale={locale} enabled={canHistory} busy={busy}>
    <SnapshotDetail snapshot={proposal.snapshot} locale={locale}/>
    <Facts entries={[
      {label:l('Requested by','مقدم الطلب'),value:proposal.maker},
      {label:l('Requested at','وقت الطلب'),value:displayTime(proposal.requestedAt,locale)},
      {label:l('Review expires','انتهاء المراجعة'),value:displayTime(proposal.expiresAt,locale)},
      ...(proposal.reviewer?[{label:l('Reviewed by','المراجع'),value:proposal.reviewer}]:[]),
      ...(proposal.decidedAt?[{label:l('Decision time','وقت القرار'),value:displayTime(proposal.decidedAt,locale)}]:[]),
      ...(proposal.decisionNote?[{label:l('Decision reason','سبب القرار'),value:proposal.decisionNote}]:[]),
    ]}/>
    {proposal.receipt&&<p className="tr-success" role="status">{l('Approved action completed','تم تنفيذ الإجراء المعتمد')} · <bdi>{proposal.receipt.reference}</bdi>
      {onNavigate&&<button type="button" className="small-button" onClick={()=>onNavigate(workspace,proposal.receipt!.id)}>
        {l('Open result workspace','فتح مساحة عمل النتيجة')}</button>}</p>}
    {proposal.status==='PENDING'&&((mayReject||mayApprove)?
      <form onSubmit={decide} className="prototype-form">
        {!mayApprove&&<p className="tr-note">{l('Turn on one-click scheduling to approve and apply this proposal.',
          'فعّل الجدولة بنقرة واحدة لاعتماد هذا الاقتراح وتنفيذه.')}</p>}
        <TextArea title={l('Decision reason','سبب القرار')} name="reason" required maxLength={1000} rows={3}/>
        <div className="entry-actions">
          {mayReject&&<button className="secondary" type="submit" value="reject" disabled={busy}>{l('Reject proposal','رفض الاقتراح')}</button>}
          {mayApprove&&<button className="primary" type="submit" value="approve" disabled={busy||proposal.expired}>{l('Approve and apply','اعتماد وتنفيذ')}</button>}
        </div>
      </form>:<p className="tr-note">{l('An authorized reviewer other than the requester must decide.','يجب أن يتخذ القرار مراجع مخوّل غير مقدم الطلب.')}</p>)}
    {error&&<p className="tr-error" role="alert">{error}</p>}
    </RecordDrawerHistory>
  </EntryDrawer>
}
