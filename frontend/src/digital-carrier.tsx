import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { api } from './api'
import { WorkspaceRegister } from './commercial-register'
import { EntryDrawer } from './entry-drawer'
import { digitalPermission, digitalUrl } from './digital-shared'
import type { DigitalWorkspaceProps } from './digital-shared'
import { RecordHistoryButton } from './record-history'
import { TransactionPrintButton } from './transaction-print'
import { errorText, formattedNumber, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, Metrics, SelectField, TextField } from './transport-ui'
import { carrierWord, dateTime, day, lane, matching, statuses, tonnes } from './digital-carrier-model'
import type { Carrier, Detail, Offer, Register, Reply, Tender } from './digital-carrier-model'
import { CarrierActionForm, CarrierCapacityForm, CarrierInviteForm, CarrierProfileForm, CarrierReplyForm, CarrierTenderForm } from './digital-carrier-forms'
import './digital-carrier.css'

type Tab = 'tenders' | 'profiles' | 'capacity' | 'settlements'
type Action = { kind: 'action'; title: string; path: string; action: string; answer?: Reply; carrierId?: string; needsNote?: boolean;
  detail?: boolean; deleteInvite?: boolean }
type Editor = Action | { kind: 'profile'; record?: Carrier } | { kind: 'offer'; record?: Offer } |
  { kind: 'tender'; record?: Tender } | { kind: 'invite' } | { kind: 'reply' }

export function DigitalCarrierWorkspace({ tenantId,branchId,locale,permissions,actor }: DigitalWorkspaceProps) {
  const base=digitalUrl({tenantId,branchId})+'/carriers'
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const external=actor.kind==='CARRIER'
  const canHistory=actor.kind==='INTERNAL' && permissions.includes('digital.view') && permissions.includes('audit.history')
  const allowed=(action:string)=>!external && digitalPermission(permissions,action)
  const [data,setData]=useState<Register>()
  const [tab,setTab]=useState<Tab>('tenders')
  const [selection,setSelection]=useState<string>()
  const [detail,setDetail]=useState<Detail>()
  const [profile,setProfile]=useState<Carrier>()
  const [editor,setEditor]=useState<Editor>()
  const [query,setQuery]=useState('')
  const [status,setStatus]=useState('')
  const [error,setError]=useState('')
  const [detailsError,setDetailsError]=useState('')
  const [notice,setNotice]=useState('')
  const [epoch,reload]=useState(0)

  useEffect(()=>{
    let current=true
    api<Register>(base).then(result=>{if(current){setData(result);setError('')}})
      .catch(reason=>{if(current)setError(errorText(reason,locale))})
    return ()=>{current=false}
  },[base,epoch,locale])

  useEffect(()=>{
    if (!selection) return
    let current=true
    api<Detail>(base+'/tenders/'+selection).then(result=>{if(current){setDetail(result);setDetailsError('')}})
      .catch(reason=>{if(current)setDetailsError(errorText(reason,locale))})
    return ()=>{current=false}
  },[base,selection,epoch,locale])

  function switchTo(next:Tab) {
    setQuery('');setStatus('');setProfile(undefined);setSelection(undefined);setDetail(undefined)
    setEditor(undefined);setNotice('');setDetailsError('');setTab(next)
  }

  function openTender(id:string) {
    setEditor(undefined)
    setNotice('')
    setDetailsError('')
    if (selection!==id) setDetail(undefined)
    setSelection(id)
  }
  function closeTender() {
    setSelection(undefined);setDetail(undefined);setEditor(undefined)
  }

  function saved(result?:Detail) {
    setEditor(undefined)
    setProfile(undefined)
    setNotice(l('Changes saved.','تم حفظ التغييرات.'))
    if(result){setTab('tenders');setDetail(result);setSelection(result.tender.id)}
    reload(value=>value+1)
  }

  if(!data) return <Block title={l('Carrier network','شبكة الناقلين')}>
    {error ? <><p className="tr-error" role="alert">{error}</p><button type="button" className="secondary" onClick={()=>reload(value=>value+1)}>{l('Try again','حاول مرة أخرى')}</button></>
      : <Empty locale={locale}>{l('Loading carriers and tenders…','جار تحميل الناقلين والعطاءات…')}</Empty>}
  </Block>

  const profileAction=(item:Carrier,action:string,title:string,needsNote=false)=>setEditor({
    kind:'action',title,path:'/profiles/'+item.id+'/actions',action,needsNote,
  })
  const tenderAction=(action:string,title:string,needsNote=false,answer?:Reply,carrierId?:string)=>detail && setEditor({
    kind:'action',title,path:'/tenders/'+detail.tender.id+'/actions',action,needsNote,answer,carrierId,detail:true,
  })
  const eligible=data.carriers.some(item=>item.eligible)
  const canOffer=external ? eligible : allowed('create') && eligible
  const list={
    tenders:data.tenders.filter(item=>matching(query,item.reference,item.tripReference,item.origin,item.destination,item.equipment)&&(!status||item.displayStatus===status)),
    profiles:data.carriers.filter(item=>matching(query,item.name,item.code,item.serviceRegions,item.email)&&(!status||item.status===status)),
    capacity:data.capacity.filter(item=>matching(query,item.carrierName,item.origin,item.destination,item.vehicleReference)&&(!status||item.status===status)),
    settlements:data.settlements.filter(item=>matching(query,item.reference,item.carrierName,item.tripReference,item.sourceReference)&&(!status||item.status===status)),
  }
  const tabs: {key:Tab; title:string; options:string[]}[]=[
    {key:'tenders',title:l('Tender board','لوحة العطاءات'),options:statuses},
    {key:'profiles',title:l(external?'Company profile':'Carrier directory',external?'ملف الشركة':'دليل الناقلين'),options:['ONBOARDING','ACTIVE','SUSPENDED']},
    {key:'capacity',title:l('Lane capacity','سعة المسارات'),options:['OPEN','CLOSED']},
    {key:'settlements',title:l('Carrier settlements','تسويات الناقلين'),options:['APPROVED','SETTLED']},
  ]
  const current=tabs.find(item=>item.key===tab)!
  const formProps={locale,base,saved,onClose:()=>setEditor(undefined)}
  const actionButtons=tab==='tenders' && allowed('create') ? <button type="button" className="primary" disabled={!data.trips.length} onClick={()=>setEditor({kind:'tender'})}>{l('Create tender','إنشاء عطاء')}</button>
    : tab==='profiles' && allowed('create') ? <button type="button" className="primary" onClick={()=>setEditor({kind:'profile'})}>{l('Register carrier','تسجيل ناقل')}</button>
    : tab==='capacity' && canOffer ? <button type="button" className="primary" onClick={()=>setEditor({kind:'offer'})}>{l('Add capacity','إضافة سعة')}</button> : undefined
  return <div className="tr-workspace carrier-network">
    <Metrics entries={[
      {label:l(external?'Eligible carrier accounts':'Eligible carriers',external?'حسابات الناقل المؤهلة':'الناقلون المؤهلون'),value:formattedNumber(data.carriers.filter(item=>item.eligible).length,locale)},
      {label:l('Open tenders','العطاءات المفتوحة'),value:formattedNumber(data.tenders.filter(item=>item.displayStatus==='OPEN').length,locale)},
      {label:l('Awarded tenders','العطاءات المرسّاة'),value:formattedNumber(data.tenders.filter(item=>item.status==='AWARDED').length,locale)},
      {label:l('Approved or paid settlements','التسويات المعتمدة أو المدفوعة'),value:formattedNumber(data.settlements.length,locale)},
    ]} />
    <div className="carrier-tabs" role="group" aria-label={l('Carrier network workspaces','مساحات عمل الناقلين')}>
      {tabs.map(item=><button key={item.key} type="button" className={item.key===tab?'primary':'secondary'} aria-pressed={item.key===tab} onClick={()=>switchTo(item.key)}>{item.title}</button>)}
    </div>
    {error && <p className="tr-error" role="alert">{error}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
    <WorkspaceRegister title={current.title} actions={actionButtons}
      text={tab==='tenders' ? l('Publish trip opportunities to selected carriers, review responses and record the award on the trip.','انشر فرص الرحلات للناقلين المحددين وراجع الردود وسجل الترسية على الرحلة.')
        : tab==='settlements' ? l('Approved and paid commercial settlements linked to carrier awards.','التسويات التجارية المعتمدة والمدفوعة المرتبطة بترسية الناقلين.') : undefined}>
      <div className="tr-filters carrier-filter">
        <TextField title={l('Search records','بحث في السجلات')} type="search" value={query} onChange={event=>setQuery(event.target.value)} />
        <SelectField title={l('Status','الحالة')} value={status} onChange={event=>setStatus(event.target.value)}>
          <option value="">{l('All statuses','كل الحالات')}</option>
          {current.options.map(item=><option key={item} value={item}>{carrierWord(item,locale)}</option>)}
        </SelectField>
        <button type="button" className="secondary" onClick={()=>reload(value=>value+1)}>{l('Refresh','تحديث')}</button>
      </div>
      {tab==='tenders' && allowed('create') && !data.trips.length && <p className="tr-note">{l('Plan a trip with pickup and delivery stops to create a tender.','خطط لرحلة بمحطتي تحميل وتسليم لإنشاء عطاء.')}</p>}
      {tab==='tenders' && <CarrierTable gridId="carrier-tenders" locale={locale} labels={[l('Tender / trip','العطاء / الرحلة'),l('Lane and equipment','المسار والمعدات'),l('Pickup / deadline','التحميل / آخر موعد'),l('Budget','الميزانية'),l('Status','الحالة')]}>
        {list.tenders.map(item=><tr key={item.id}><td><button type="button" className="text-button" aria-haspopup="dialog" onClick={()=>openTender(item.id)}>{item.reference}</button>
          <small>{item.tripReference}</small></td><td>{lane(item.origin,item.destination)}<small>{carrierWord(item.equipment,locale)} · {tonnes(item.weightTonnes,locale)}</small></td>
          <td>{dateTime(item.pickupAt,locale)}<small>{dateTime(item.responseDueAt,locale)}</small></td>
          <td>{money(item.budget,locale,item.currency)}</td><td><Chip value={item.displayStatus} locale={locale} /></td></tr>)}
      </CarrierTable>}
      {tab==='profiles' && <CarrierTable gridId="carrier-profiles" locale={locale} labels={[l('Company / code','الشركة / الرمز'),l('Contact','جهة الاتصال'),l('Service regions','مناطق الخدمة'),l('Compliance','الامتثال'),l('Status','الحالة')]}>
        {list.profiles.map(item=><tr key={item.id}><td><button type="button" className="text-button" aria-haspopup="dialog" onClick={()=>setProfile(item)}>{item.name}</button><small>{item.code}</small></td>
          <td>{item.contactName}<small>{item.email}</small></td><td>{item.serviceRegions}</td>
          <td>{item.eligible?l('Eligible','مؤهل'):l('Review required','تجب المراجعة')}</td><td><Chip value={item.status} locale={locale} /></td></tr>)}
      </CarrierTable>}
      {tab==='capacity' && <CarrierTable gridId="carrier-capacity" locale={locale} labels={[l('Carrier / lane','الناقل / المسار'),l('Capacity','السعة'),l('Availability window','نافذة التوفر'),l('Status','الحالة'),l('Actions','إجراءات')]}>
        {list.capacity.map(item=><tr key={item.id}><td>{item.carrierName}<small>{lane(item.origin,item.destination)}</small></td>
          <td>{formattedNumber(item.units,locale)} · {tonnes(item.payloadTonnes,locale)}<small>{carrierWord(item.equipment,locale)} · {item.vehicleReference ?? '—'}</small></td>
          <td>{dateTime(item.availableFrom,locale)}<small>{dateTime(item.availableUntil,locale)}</small></td><td><Chip value={item.status} locale={locale} /></td><td>
            {item.status==='OPEN' && (external || allowed('update')) && <div className="tr-actions">
              <button type="button" className="small-button" onClick={()=>setEditor({kind:'offer',record:item})}>{l('Edit','تعديل')}</button>
              <button type="button" className="small-button" onClick={()=>setEditor({kind:'action',title:l('Close capacity offer','إغلاق عرض السعة'),path:'/capacity/'+item.id+'/close',action:'CLOSE'})}>{l('Close','إغلاق')}</button>
            </div>}
          </td></tr>)}
      </CarrierTable>}
      {tab==='settlements' && <CarrierTable gridId="carrier-settlements" locale={locale} labels={[l('Settlement / trip','التسوية / الرحلة'),l('Carrier','الناقل'),l('Service date','تاريخ الخدمة'),l('Net payable','صافي المستحق'),l('Status','الحالة')]}>
        {list.settlements.map(item=><tr key={item.id}><td>{item.reference}<small>{item.tripReference} · {item.sourceReference ?? '—'}</small></td>
          <td>{item.carrierName}</td><td>{day(item.serviceOn)}</td><td>{money(item.netAmount,locale,item.currency)}</td>
          <td><Chip value={item.status} locale={locale} />{item.settledAt && <small>{dateTime(item.settledAt,locale)}</small>}</td></tr>)}
      </CarrierTable>}
    </WorkspaceRegister>
    {profile && <EntryDrawer title={profile.name} description={profile.code} onClose={()=>setProfile(undefined)}><Block title={l('Carrier profile','ملف الناقل')} actions={<>
      <RecordHistoryButton base={base} kind="CARRIER" id={profile.id} locale={locale} enabled={canHistory} title={profile.name} />
      {allowed('update') && <button type="button" className="secondary" onClick={()=>setEditor({kind:'profile',record:profile})}>{l('Edit profile','تعديل الملف')}</button>}
      {allowed('approve') && profile.status==='ONBOARDING' && <button type="button" className="primary" onClick={()=>profileAction(profile,'APPROVE',l('Approve onboarding','اعتماد التسجيل'))}>{l('Approve','اعتماد')}</button>}
      {allowed('approve') && profile.status==='ACTIVE' && <button type="button" className="secondary" onClick={()=>profileAction(profile,'SUSPEND',l('Suspend carrier','إيقاف الناقل'),true)}>{l('Suspend','إيقاف')}</button>}
      {allowed('approve') && profile.status==='SUSPENDED' && <button type="button" className="secondary" onClick={()=>profileAction(profile,'REOPEN',l('Reopen onboarding','إعادة فتح التسجيل'))}>{l('Reopen onboarding','إعادة فتح التسجيل')}</button>}
    </>}>
      <Facts entries={[
        {label:l('Contact','جهة الاتصال'),value:profile.contactName+' · '+profile.email},
        {label:l('Phone','الهاتف'),value:profile.phone},
        {label:l('Lanes / service regions','المسارات / مناطق الخدمة'),value:profile.serviceRegions},
        {label:l('Fleet equipment','معدات الأسطول'),value:profile.equipmentCapabilities?.map(code=>carrierWord(code,locale)).join(' · ')},
        {label:l('Service notes','ملاحظات الخدمة'),value:profile.services},
        {label:l('Payment terms','شروط الدفع'),value:profile.paymentTermsDays==null?'—':profile.paymentTermsDays+' '+l('days','يوم')},
        {label:l('Trade licence','الرخصة التجارية'),value:[profile.tradeLicence,profile.licenceExpiresOn].filter(Boolean).join(' · ') || '—'},
        {label:l('Insurance','التأمين'),value:[profile.insuranceReference,profile.insuranceExpiresOn].filter(Boolean).join(' · ') || '—'},
        {label:l('Supporting document reference','مرجع المستند الداعم'),value:profile.documentReference},
        {label:l('Notes','ملاحظات'),value:profile.notes},
      ]}/>
    </Block></EntryDrawer>}
    {selection && <EntryDrawer wide title={detail?.tender.reference ?? data.tenders.find(item=>item.id===selection)?.reference ?? l('Tender details','تفاصيل العطاء')}
      description={detail ? lane(detail.tender.origin,detail.tender.destination) : undefined} onClose={closeTender}>
      {detail ? <TenderDetail detail={detail} locale={locale} external={external} update={allowed('update')} approve={allowed('approve')}
        base={base} canHistory={canHistory} openEditor={setEditor} action={tenderAction} /> : detailsError
          ? <p className="tr-error" role="alert">{detailsError}</p>
          : <Empty locale={locale}>{l('Loading tender…','جار تحميل العطاء…')}</Empty>}
    </EntryDrawer>}
    {editor && <>
      {editor.kind==='profile' && <CarrierProfileForm {...formProps} profile={editor.record} saved={()=>saved()} />}
      {editor.kind==='offer' && <CarrierCapacityForm {...formProps} data={data} offer={editor.record} external={external} />}
      {editor.kind==='tender' && <CarrierTenderForm {...formProps} data={data} tender={editor.record} />}
      {editor.kind==='invite' && detail && <CarrierInviteForm {...formProps} data={data} detail={detail} />}
      {editor.kind==='reply' && detail && <CarrierReplyForm {...formProps} data={data} detail={detail} external={external} subjectId={actor.subjectId} />}
      {editor.kind==='action' && <CarrierActionForm {...formProps} {...editor} currency={data.currency} />}
    </>}
  </div>
}

function TenderDetail({detail,locale,external,update,approve,openEditor,action,base,canHistory}:{
  detail:Detail;locale:Locale;external:boolean;update:boolean;approve:boolean;openEditor:(editor:Editor)=>void;
  action:(key:string,title:string,needsNote?:boolean,answer?:Reply,carrierId?:string)=>void
  base:string;canHistory:boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const t=detail.tender
  const open=t.displayStatus==='OPEN' && t.tripStatus==='PLANNED'
  const draft=t.status==='DRAFT'
  return <Block title={l('Tender details','تفاصيل العطاء')} text={t.tripReference} actions={<>
    <RecordHistoryButton base={base} kind="TENDER" id={t.id} locale={locale} enabled={canHistory} title={t.reference} />
    {update && draft && <button type="button" className="secondary" onClick={()=>openEditor({kind:'tender',record:t})}>{l('Edit draft','تعديل المسودة')}</button>}
    {update && (open || draft) && <button type="button" className="secondary" onClick={()=>openEditor({kind:'invite'})}>{l('Invite carriers','دعوة الناقلين')}</button>}
    {update && draft && <button type="button" className="primary" disabled={!detail.invitations.length} onClick={()=>action('PUBLISH',l('Publish to invited carriers','النشر للناقلين المدعوين'))}>{l('Publish tender','نشر العطاء')}</button>}
    {(external || update) && open && <button type="button" className="primary" onClick={()=>openEditor({kind:'reply'})}>{external?l('Respond','الرد'):l('Record response','تسجيل رد')}</button>}
    {update && (t.status==='OPEN' || draft) && <button type="button" className="secondary" onClick={()=>action(draft?'CANCEL':'CLOSE',draft?l('Cancel draft','إلغاء المسودة'):l('Close tender','إغلاق العطاء'),true)}>{draft?l('Cancel draft','إلغاء المسودة'):l('Close tender','إغلاق العطاء')}</button>}
    {approve && t.status==='AWARDED' && t.tripStatus==='PLANNED' && <button type="button" className="secondary" onClick={()=>action('REVOKE',l('Revoke carrier award','إلغاء ترسية الناقل'),true)}>{l('Revoke award','إلغاء الترسية')}</button>}
  </>}>
    <Facts entries={[
      {label:l('Tender status','حالة العطاء'),value:<Chip value={t.displayStatus} locale={locale}/>},
      {label:l('Trip status','حالة الرحلة'),value:carrierWord(t.tripStatus,locale)},
      {label:l('Cargo and equipment','الحمولة والمعدات'),value:[t.cargoSummary,carrierWord(t.equipment,locale),tonnes(t.weightTonnes,locale)].filter(Boolean).join(' · ')},
      {label:l('Pickup and response deadline','التحميل والموعد النهائي للرد'),value:dateTime(t.pickupAt,locale)+' / '+dateTime(t.responseDueAt,locale)},
      {label:l('Budget','الميزانية'),value:money(t.budget,locale,t.currency)},
      {label:l('Transport requirements','متطلبات النقل'),value:t.requirements},
    ]}/>
    <h3>{l('Invitations','الدعوات')}</h3>
    <CarrierTable gridId="tender-invitations" locale={locale} labels={[l('Carrier','الناقل'),l('Invited at','وقت الدعوة'),l('Message','الرسالة'),l('Actions','إجراءات')]}>
      {detail.invitations.map(item=><tr key={item.carrierId}><td>{item.carrierName}</td><td>{dateTime(item.invitedAt,locale)}</td><td>{item.note ?? '—'}</td>
        <td>{update && draft && <button type="button" className="small-button" onClick={()=>openEditor({
          kind:'action',title:l('Remove draft invitation','إزالة الدعوة من المسودة')+' · '+item.carrierName,
          path:'/tenders/'+t.id+'/invitations/'+item.carrierId,action:'REMOVE',detail:true,deleteInvite:true,
        })}>{l('Remove','إزالة')}</button>}</td></tr>)}
    </CarrierTable>
    <h3>{l('Response history','سجل الردود')}</h3>
    <CarrierTable gridId="tender-bids" locale={locale} labels={[l('Carrier / revision','الناقل / المراجعة'),l('Decision','القرار'),l('Rate / availability','السعر / التوفر'),l('Vehicle / notes','المركبة / الملاحظات'),l('Actions','إجراءات')]}>
      {detail.responses.map(item=><tr key={item.id}><td>{item.carrierName}<small>#{item.revision} · {dateTime(item.submittedAt,locale)}</small></td>
        <td><Chip value={item.decision} locale={locale}/></td>
        <td>{money(item.quotedRate,locale,t.currency)}<small>{item.availability && carrierWord(item.availability,locale)}{item.revisedPickupAt && ' · '+dateTime(item.revisedPickupAt,locale)}</small></td>
        <td>{item.vehicleReference ?? '—'}<small>{item.notes}</small></td>
        <td>{approve && t.status==='OPEN' && t.tripStatus==='PLANNED' && item.current && item.decision==='ACCEPT' && item.availability!=='SUBJECT_TO_CONFIRMATION' &&
          <button type="button" className="primary" onClick={()=>action('AWARD',l('Confirm carrier award','تأكيد ترسية الناقل'),false,item)}>{l('Award','ترسية')}</button>}
          {update && open && item.current && item.decision==='CLARIFY' &&
          <button type="button" className="small-button" onClick={()=>action('CLARIFICATION',l('Reply to carrier','الرد على الناقل'),true,undefined,item.carrierId)}>{l('Reply','رد')}</button>}
        </td></tr>)}
    </CarrierTable>
    <h3>{l('Award history','سجل الترسية')}</h3>
    <CarrierTable gridId="tender-awards" locale={locale} labels={[l('Carrier','الناقل'),l('Pickup / vehicle','التحميل / المركبة'),l('Agreed rate','السعر المتفق عليه'),l('Status','الحالة'),
      ...(!external ? [l('Actions', 'إجراءات')] : [])]}>
      {detail.awards.map(item=><tr key={item.id}><td>{item.carrierName}<small>{dateTime(item.awardedAt,locale)}</small></td><td>{dateTime(item.pickupAt,locale)}<small>{item.vehicleReference}</small></td>
        <td>{money(item.amount,locale,item.currency)}</td><td><Chip value={item.status} locale={locale}/><small>{item.revocationReason ?? item.notes}</small></td>
        {!external && <td>{item.status === 'AWARDED' && <TransactionPrintButton base={base} type="CARRIER_AWARD" id={item.id}
          locale={locale} caption={l('Print confirmation', 'طباعة تأكيد الترسية')} reference={t.reference} className="small-button" />}</td>}
      </tr>)}
    </CarrierTable>
    <h3>{l('Tender activity','نشاط العطاء')}</h3>
    <CarrierTable gridId="tender-events" locale={locale} labels={[l('When','الوقت'),l('Action','الإجراء'),l('Carrier / notes','الناقل / الملاحظات')]}>
      {detail.activity.map(item=><tr key={item.id}><td>{dateTime(item.occurredAt,locale)}</td><td>{carrierWord(item.action,locale)}</td><td>{item.carrierName ?? '—'}<small>{item.note}</small></td></tr>)}
    </CarrierTable>
  </Block>
}

function CarrierTable({gridId,locale,labels,children}:{gridId:string;locale:Locale;labels:string[];children:ReactNode[]}) {
  if(!children.length)return <Empty locale={locale}/>
  return <div className="table-scroll"><GridTable gridId={gridId}><thead><tr>{labels.map(item=><th key={item} scope="col">{item}</th>)}</tr></thead><tbody>{children}</tbody></GridTable></div>
}

function Chip({value,locale}:{value:string;locale:Locale}) {
  return <span className="tr-status carrier-chip" data-status={value}>{carrierWord(value,locale)}</span>
}
