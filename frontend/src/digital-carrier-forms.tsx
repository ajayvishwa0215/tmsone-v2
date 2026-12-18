import { useState, type FormEvent, type ReactNode } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { digitalWrite } from './digital-shared'
import { MasterPicker } from './master-data-picker'
import { errorText, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { SelectField, TextArea, TextField } from './transport-ui'
import { branchTime, carrierWord, dateTime, equipment, inputTime, lane, optional, sameEndpoint, text, tonnes } from './digital-carrier-model'
import type { Carrier, Detail, Offer, Register, Reply, Tender } from './digital-carrier-model'

type FormScope = { locale: Locale; base: string; onClose: () => void }
type Props = FormScope & { saved: (detail?: Detail) => void }

type EditorProps<Result> = Omit<FormScope, 'base'> & {
  saved: (result: Result) => void
  title: string; children: ReactNode; submit: (data: FormData) => Promise<Result>
  pageDescription?: string; submitText?: string
}

function Editor<Result>({ title, children, submit, onClose, saved, locale, pageDescription, submitText }: EditorProps<Result>) {
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    setBusy(true)
    setError('')
    try { const result = await submit(new FormData(event.currentTarget)); saved(result) }
    catch (reason) { setError(errorText(reason,locale)); setBusy(false) }
  }
  const form = <form onSubmit={save} aria-busy={busy || undefined}>
    <fieldset className="tr-grid" disabled={busy}>
      {error && <p className="tr-error tr-wide" role="alert">{error}</p>}
      {children}
    </fieldset>
    <div className="entry-actions">
      <button type="button" className="secondary" onClick={onClose} disabled={busy}>{label(locale,'Cancel','إلغاء')}</button>
      <button type="submit" className="primary" disabled={busy}>{submitText ?? label(locale,'Save','حفظ')}</button>
    </div>
  </form>
  return <EntryDrawer title={title} description={pageDescription} wide={Boolean(pageDescription)} onClose={onClose} busy={busy}>{form}</EntryDrawer>
}

type IntakeCarrierRegistration = {
  path: string; version: number; defaults: Partial<Pick<Carrier, 'code' | 'name' | 'contactName' | 'email' | 'phone'>>
}

export function CarrierProfileForm(props: Omit<FormScope, 'base'> & { saved: (record: Carrier) => void } & (
  { base: string; profile?: Carrier; intake?: never } | { intake: IntakeCarrierRegistration; base?: never; profile?: never }
)) {
  const {base,locale,profile,intake} = props
  const defaults = profile ?? intake?.defaults
  const l = (en:string,ar:string) => label(locale,en,ar)
  return <Editor {...props} title={intake ? l('Add carrier','إضافة ناقل')
    : profile ? l('Edit carrier profile','تعديل ملف الناقل') : l('Register a carrier','تسجيل ناقل')}
    pageDescription={intake ? l('Check the carrier details before saving this branch profile for onboarding.',
      'تحقق من بيانات الناقل قبل حفظ ملفه في الفرع لاستكمال تسجيله.') : undefined}
    submitText={intake ? l('Save and select','حفظ وتحديد') : undefined} submit={data => {
    const carrier = {
      code:text(data,'code'), name:text(data,'name'), contactName:text(data,'contactName'), email:text(data,'email'),
      phone:optional(data,'phone'), serviceRegions:text(data,'regions'), services:optional(data,'services'),
      tradeLicence:optional(data,'licence'), licenceExpiresOn:optional(data,'licenceDate'), insuranceReference:optional(data,'insurance'),
      insuranceExpiresOn:optional(data,'insuranceDate'), documentReference:optional(data,'document'), notes:optional(data,'notes'),
      operatingProfile:{
        paymentTermsDays:text(data,'paymentTermsDays')===''?null:Number(text(data,'paymentTermsDays')),
        equipmentCapabilities:data.getAll('equipmentCapability').map(String),
        handlesDangerousGoods:data.has('handlesDangerousGoods'),crossBorder:data.has('crossBorder'),
        temperatureMonitoring:data.has('temperatureMonitoring'),
      },
    }
    return intake ? digitalWrite<Carrier>(intake.path+'/masters/carrier','POST',{ version:intake.version,carrier })
      : digitalWrite<Carrier>(base+'/profiles'+(profile ? '/'+profile.id : ''),profile ? 'PUT' : 'POST',carrier)
  }}>
    <TextField title={l('Company name','اسم الشركة')} name="name" defaultValue={defaults?.name} maxLength={180} required />
    <TextField title={l('Carrier code','رمز الناقل')} name="code" defaultValue={defaults?.code} readOnly={!!profile} pattern={'[A-Za-z0-9][A-Za-z0-9_\\-]*'} maxLength={40} required />
    <TextField title={l('Contact name','اسم جهة الاتصال')} name="contactName" defaultValue={defaults?.contactName} maxLength={180} required />
    <TextField title={l('Business email','البريد المهني')} name="email" type="email" defaultValue={defaults?.email} maxLength={254} required />
    <TextField title={l('Phone','الهاتف')} name="phone" type="tel" defaultValue={defaults?.phone ?? ''} maxLength={50} />
    <TextField title={l('Service regions','مناطق الخدمة')} name="regions" defaultValue={profile?.serviceRegions} maxLength={280} required />
    <TextField title={l('Service notes','ملاحظات الخدمة')} name="services" defaultValue={profile?.services ?? ''} maxLength={500} wide />
    <TextField title={l('Payment terms (days)','شروط الدفع (أيام)')} name="paymentTermsDays" type="number" min={0} max={365} step={1} defaultValue={profile?.paymentTermsDays ?? ''}/>
    <fieldset className="tr-wide tr-inset">
      <legend>{l('Approved equipment capabilities','المعدات المعتمدة')}</legend>
      <div className="tr-grid">{equipment.filter(code=>code!=='ANY').map(code=><label className="tr-check" key={code}>
        <input type="checkbox" name="equipmentCapability" value={code} defaultChecked={profile?.equipmentCapabilities?.includes(code)}/>
        {carrierWord(code,locale)}
      </label>)}</div>
    </fieldset>
    <label className="tr-check"><input type="checkbox" name="crossBorder" defaultChecked={profile?.crossBorder}/>{l('Cross-border service','خدمة عبر الحدود')}</label>
    <label className="tr-check"><input type="checkbox" name="handlesDangerousGoods" defaultChecked={profile?.handlesDangerousGoods}/>{l('Dangerous goods handling','مناولة المواد الخطرة')}</label>
    <label className="tr-check"><input type="checkbox" name="temperatureMonitoring" defaultChecked={profile?.temperatureMonitoring}/>{l('Temperature monitoring','مراقبة درجة الحرارة')}</label>
    <h3 className="entry-section">{l('Licensing and insurance','الترخيص والتأمين')}</h3>
    <TextField title={l('Trade licence reference','مرجع الرخصة التجارية')} name="licence" defaultValue={profile?.tradeLicence ?? ''} maxLength={120} />
    <TextField title={l('Licence expiry','انتهاء الرخصة')} name="licenceDate" type="date" defaultValue={profile?.licenceExpiresOn ?? ''} />
    <TextField title={l('Insurance reference','مرجع التأمين')} name="insurance" defaultValue={profile?.insuranceReference ?? ''} maxLength={120} />
    <TextField title={l('Insurance expiry','انتهاء التأمين')} name="insuranceDate" type="date" defaultValue={profile?.insuranceExpiresOn ?? ''} />
    <TextField title={l('Supporting document reference','مرجع المستند الداعم')} name="document" defaultValue={profile?.documentReference ?? ''} maxLength={160} wide />
    <TextArea title={l('Notes','ملاحظات')} name="notes" defaultValue={profile?.notes ?? ''} maxLength={2000} />
  </Editor>
}

export function CarrierCapacityForm(props: Props & { data: Register; offer?: Offer; external: boolean }) {
  const {base,locale,data,offer,external} = props
  const l = (en:string,ar:string) => label(locale,en,ar)
  const [originId,setOrigin] = useState(offer?.originLocationId ?? '')
  const [destinationId,setDestination] = useState(offer?.destinationLocationId ?? '')
  const locations = data.locations ?? []
  const locationText = (id:string,savedId?:string | null,savedName?:string) =>
    !id || id===savedId ? savedName : locations.find(row=>row.id===id)?.name
  return <Editor {...props} title={offer ? l('Edit capacity offer','تعديل عرض السعة') : l('Record available capacity','تسجيل السعة المتاحة')} submit={async form => {
    await digitalWrite(base+'/capacity'+(offer ? '/'+offer.id : ''),offer ? 'PUT' : 'POST',{
      carrierId:offer?.carrierId ?? optional(form,'carrierId'), origin:text(form,'origin'),destination:text(form,'destination'),
      originLocationId:originId || null,destinationLocationId:destinationId || null,
      equipment:text(form,'equipment'),availableFrom:text(form,'from'),availableUntil:text(form,'until'),units:Number(text(form,'units')),
      payloadTonnes:Number(text(form,'weight')),vehicleReference:optional(form,'vehicle'),notes:optional(form,'notes'),
    })
    return undefined
  }}>
    {!external && <SelectField searchable={locale} title={l('Carrier','الناقل')} name="carrierId" required defaultValue={offer?.carrierId ?? ''} disabled={!!offer}>
      <option value="">{l('Choose carrier','اختر الناقل')}</option>
      {data.carriers.filter(row => row.eligible || row.id === offer?.carrierId).map(row => <option value={row.id} key={row.id}>{row.name}</option>)}
    </SelectField>}
    {(locations.length > 0 || originId || destinationId) && <>
      <MasterPicker title={l('Saved origin','نقطة الانطلاق المحفوظة')} locale={locale} items={locations}
        value={originId} onChange={setOrigin} empty={l('Enter a one-off origin','أدخل نقطة انطلاق لمرة واحدة')} />
      <MasterPicker title={l('Saved destination','الوجهة المحفوظة')} locale={locale} items={locations}
        value={destinationId} onChange={setDestination} empty={l('Enter a one-off destination','أدخل وجهة لمرة واحدة')} />
    </>}
    <TextField key={'origin:'+originId} title={l('Lane origin','نقطة الانطلاق')} name="origin"
      defaultValue={locationText(originId,offer?.originLocationId,offer?.origin)} readOnly={!!originId} required maxLength={240} />
    <TextField key={'destination:'+destinationId} title={l('Lane destination','الوجهة')} name="destination"
      defaultValue={locationText(destinationId,offer?.destinationLocationId,offer?.destination)} readOnly={!!destinationId} required maxLength={240} />
    <SelectField title={l('Equipment','المعدات')} name="equipment" defaultValue={offer?.equipment ?? 'ANY'}>
      {equipment.map(item => <option value={item} key={item}>{carrierWord(item,locale)}</option>)}
    </SelectField>
    <TextField title={l('Available from','متاح من')} name="from" type="datetime-local" defaultValue={inputTime(offer?.availableFrom) || branchTime(data.timezone)} required />
    <TextField title={l('Available until','متاح حتى')} name="until" type="datetime-local" defaultValue={inputTime(offer?.availableUntil) || branchTime(data.timezone,1440)} required />
    <TextField title={l('Available vehicles','المركبات المتاحة')} name="units" type="number" min={1} max={10000} defaultValue={offer?.units ?? 1} required />
    <TextField title={l('Payload per vehicle (t)','حمولة كل مركبة (طن)')} name="weight" type="number" min="0.001" step="0.001" defaultValue={offer?.payloadTonnes} required />
    <TextField title={l('Specific vehicle reference','مرجع المركبة المحددة')} name="vehicle" defaultValue={offer?.vehicleReference ?? ''} maxLength={120} />
    <TextArea title={l('Notes','ملاحظات')} name="notes" defaultValue={offer?.notes ?? ''} maxLength={2000} />
  </Editor>
}

export function CarrierTenderForm(props: Props & { data: Register; tender?: Tender }) {
  const {base,locale,data,tender} = props
  const [tripId,setTrip] = useState(tender?.tripId ?? '')
  const [pickup,setPickup] = useState(inputTime(tender?.pickupAt))
  const trip = data.trips.find(item => item.id === tripId)
  const l = (en:string,ar:string) => label(locale,en,ar)
  return <Editor {...props} title={tender ? l('Edit tender draft','تعديل مسودة العطاء') : l('Create trip tender','إنشاء عطاء للرحلة')} submit={form => {
    return digitalWrite<Detail>(base+'/tenders'+(tender ? '/'+tender.id : ''),tender ? 'PUT' : 'POST',{
      tripId,pickupAt:text(form,'pickup'),responseDueAt:text(form,'due'),budget:Number(text(form,'budget')),
      requirements:optional(form,'requirements'),carrierIds:form.getAll('carriers'),
    })
  }}>
    <SelectField searchable={locale} title={l('Planned trip','الرحلة المخططة')} value={tripId} disabled={!!tender} required onChange={event => {
      const next = data.trips.find(item => item.id === event.target.value)
      setTrip(event.target.value)
      setPickup(inputTime(next?.plannedDispatchAt))
    }}>
      <option value="">{l('Choose planned trip','اختر رحلة مخططة')}</option>
      {tender && <option value={tender.tripId}>{tender.tripReference} · {lane(tender.origin,tender.destination)}</option>}
      {data.trips.map(item => <option key={item.id} value={item.id}>{item.reference} · {lane(item.origin,item.destination)}</option>)}
    </SelectField>
    <TextField title={l('Pickup date and time','تاريخ ووقت التحميل')} name="pickup" type="datetime-local" step={1} value={pickup} onChange={event => setPickup(event.target.value)} required />
    <TextField title={l('Response deadline','آخر موعد للرد')} name="due" type="datetime-local" defaultValue={inputTime(tender?.responseDueAt)} required />
    <TextField title={l('Tender budget','ميزانية العطاء')+' · '+data.currency} name="budget" type="number" min={0} step="0.01" defaultValue={tender?.budget} required />
    {trip && <p className="tr-note tr-wide">{[trip.cargoDescription,trip.equipment && carrierWord(trip.equipment,locale)].filter(Boolean).join(' · ')}</p>}
    {!tender && <CarrierCheckboxes locale={locale} carriers={data.carriers.filter(row => row.eligible)} />}
    <TextArea title={l('Transport requirements','متطلبات النقل')} name="requirements" defaultValue={tender?.requirements ?? ''} maxLength={2000} />
  </Editor>
}

export function CarrierInviteForm(props: Props & { detail: Detail; data: Register }) {
  const {base,locale,detail,data} = props
  const l = (en:string,ar:string) => label(locale,en,ar)
  return <Editor {...props} title={l('Invite eligible carriers','دعوة الناقلين المؤهلين')} submit={form => digitalWrite<Detail>(base+'/tenders/'+detail.tender.id+'/invitations','POST',{
    carrierIds:form.getAll('carriers'),note:optional(form,'note'),
  })}>
    <CarrierCheckboxes locale={locale} carriers={data.carriers.filter(row => row.eligible && !detail.invitations.some(invite => invite.carrierId===row.id))} />
    <TextArea title={l('Message shown with the invitation','الرسالة المرفقة بالدعوة')} name="note" maxLength={1500} />
  </Editor>
}

function CarrierCheckboxes({ carriers,locale }: { carriers: Carrier[]; locale: Locale }) {
  return <fieldset className="carrier-checks tr-wide"><legend>{label(locale,'Carriers to invite','الناقلون المدعوون')}</legend>
    {carriers.length ? carriers.map(item => <label key={item.id}><input type="checkbox" name="carriers" value={item.id} /> {item.name}</label>)
      : <p>{label(locale,'No additional eligible carriers.','لا يوجد ناقلون مؤهلون إضافيون.')}</p>}
  </fieldset>
}

export function CarrierReplyForm(props: Props & { detail: Detail; data: Register; external: boolean; subjectId?: string | null }) {
  const {base,locale,detail,data,external,subjectId} = props
  const [carrier,setCarrier] = useState(subjectId ?? (detail.invitations.length === 1 ? detail.invitations[0].carrierId : ''))
  const [decision,setDecision] = useState('ACCEPT')
  const [availability,setAvailability] = useState('CONFIRMED')
  const [revisedPickup,setRevisedPickup] = useState('')
  const l = (en:string,ar:string) => label(locale,en,ar)
  const tender = detail.tender
  const pickup = availability === 'REVISED_WINDOW' ? revisedPickup : tender.pickupAt.slice(0,16)
  const offers = data.capacity.filter(item => item.carrierId === carrier && item.status === 'OPEN'
    && (item.equipment === tender.equipment || item.equipment === 'ANY' || tender.equipment === 'ANY')
    && sameEndpoint(item.origin,item.originLocationId,tender.origin,tender.originLocationId)
    && sameEndpoint(item.destination,item.destinationLocationId,tender.destination,tender.destinationLocationId)
    && item.availableFrom.slice(0,16) <= pickup && pickup < item.availableUntil.slice(0,16)
    && (tender.weightTonnes == null || item.payloadTonnes >= tender.weightTonnes))
  return <Editor {...props} title={external ? l('Tender response','الرد على العطاء') : l('Record carrier response','تسجيل رد الناقل')}
    pageDescription={tender.reference+' · '+lane(tender.origin,tender.destination)}
    submitText={l('Submit response','إرسال الرد')}
    submit={form => digitalWrite<Detail>(base+'/tenders/'+tender.id+'/responses','POST',{
    carrierId:external ? null : carrier,decision,quotedRate:decision === 'ACCEPT' ? Number(text(form,'rate')) : null,
    availability:decision === 'ACCEPT' ? availability : null,capacityId:optional(form,'capacityId'),
    vehicleReference:optional(form,'vehicle'),revisedPickupAt:optional(form,'revised'),notes:optional(form,'notes'),
  })}>
    <p className="tr-note tr-wide">{[
      tender.cargoSummary, tonnes(tender.weightTonnes,locale), carrierWord(tender.equipment,locale),
      l('Pickup','التحميل')+' '+dateTime(tender.pickupAt,locale), l('Budget','الميزانية')+' '+money(tender.budget,locale,tender.currency),
    ].filter(Boolean).join(' · ')}</p>
    {!external && <div className="tr-wide"><SelectField searchable={locale} title={l('Invited carrier','الناقل المدعو')} required value={carrier} onChange={event=>setCarrier(event.target.value)}>
      <option value="">{l('Choose carrier','اختر الناقل')}</option>
      {detail.invitations.map(item => <option key={item.carrierId} value={item.carrierId}>{item.carrierName}</option>)}
    </SelectField></div>}
    <SelectField title={l('Decision','القرار')} value={decision} onChange={event=>setDecision(event.target.value)}>
      {['ACCEPT','DECLINE','CLARIFY'].map(item => <option key={item} value={item}>{carrierWord(item,locale)}</option>)}
    </SelectField>
    {decision === 'ACCEPT' && <>
      <TextField title={l('Quoted rate','السعر المعروض')+' · '+tender.currency} name="rate" type="number" min={0} step="0.01" required />
      <SelectField searchable={locale} title={l('Vehicle / capacity offer','عرض المركبة / السعة')} name="capacityId" key={carrier+pickup}>
        <option value="">{l('Use own vehicle or offer rate only','استخدم مركبة خاصة أو اذكر السعر فقط')}</option>
        {offers.map(item => <option key={item.id} value={item.id}>{item.vehicleReference ?? lane(item.origin,item.destination)} · {item.payloadTonnes} t</option>)}
      </SelectField>
      <SelectField title={l('Availability','التوفر')} value={availability} onChange={event=>setAvailability(event.target.value)}>
        {['CONFIRMED','REVISED_WINDOW','SUBJECT_TO_CONFIRMATION'].map(item => <option key={item} value={item}>{carrierWord(item,locale)}</option>)}
      </SelectField>
      <TextField title={l('Proposed vehicle reference','مرجع المركبة المقترحة')} name="vehicle" maxLength={120} />
      {availability === 'REVISED_WINDOW' && <TextField title={l('Revised pickup time','وقت التحميل المعدل')} type="datetime-local" name="revised" value={revisedPickup} onChange={event=>setRevisedPickup(event.target.value)} required />}
    </>}
    <TextArea title={l('Notes, exclusions or clarification','ملاحظات أو استثناءات أو توضيح')} name="notes" required={decision==='CLARIFY'} maxLength={2000} />
  </Editor>
}

export function CarrierActionForm(props: Props & { title: string; path: string; action: string; needsNote?: boolean;
  answer?: Reply; carrierId?: string; detail?: boolean; deleteInvite?: boolean; currency: string }) {
  const {base,locale,title,path,action,needsNote,answer,carrierId,detail,deleteInvite,currency} = props
  return <Editor {...props} title={title} submit={async form => {
    if (deleteInvite) return api<Detail>(base+path,{method:'DELETE'})
    const result=await digitalWrite<Detail>(base+path,'POST',{action,responseId:answer?.id,carrierId,notes:optional(form,'notes')})
    return detail ? result : undefined
  }}>
    {answer && <p className="tr-note tr-wide">{answer.carrierName} · {money(answer.quotedRate,locale,currency)}</p>}
    {!deleteInvite && !path.startsWith('/capacity/') && <TextArea title={label(locale,'Notes or reason','ملاحظات أو سبب')} name="notes" maxLength={2000} required={needsNote} />}
  </Editor>
}
