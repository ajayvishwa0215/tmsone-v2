import { useEffect, useState, type FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory } from './record-history'
import { errorText, label } from './transport-model'
import type { Locale } from './transport-model'
import { SelectField, TextField } from './transport-ui'
import { directions, domains, integrationWord, providers, text } from './integration-center-model'
import type { Connector, ErpDraftInvoice, Mapping, QueueEvent, Receipt } from './integration-center-model'
import { profileMappings } from './integration-standard-profiles'
import type { StandardConnectorProfile } from './integration-standard-profiles'

type Shared = { base: string; locale: Locale; cancel: () => void }

export function ErpSimulatorForm({base,locale,onSave,cancel}:Shared & {onSave:(receipt:Receipt)=>void}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [invoices,setInvoices]=useState<ErpDraftInvoice[]>()
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [loadError,setLoadError]=useState('')
  const [refresh,setRefresh]=useState(0)

  useEffect(()=>{
    const request=new AbortController()
    api<ErpDraftInvoice[]>(base+'/erp-simulator/invoices',{signal:request.signal}).then(setInvoices).catch(reason=>{
      if (!request.signal.aborted) setLoadError(errorText(reason,locale))
    })
    return ()=>request.abort()
  },[base,locale,refresh])

  async function simulate(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const invoiceId=text(new FormData(event.currentTarget),'invoiceId')
    if (!invoices?.some(invoice=>invoice.id===invoiceId)) return
    setBusy(true)
    setError('')
    try {
      onSave(await api<Receipt>(base+'/erp-simulator/deliveries',{
        method:'POST',body:JSON.stringify({invoiceId}),
      }))
    } catch(reason) {
      setError(errorText(reason,locale))
      setBusy(false)
    }
  }

  return <EntryDrawer title={l('Local ERP simulator','محاكي ERP المحلي')}
    description={l('Test the acknowledgement of a customer invoice draft. Approval and payment remain manual.',
      'اختبر إقرار استلام مسودة فاتورة عميل. يظل الاعتماد والدفع يدويين.')}
    busy={busy} onClose={cancel}>
    <form onSubmit={simulate}>
      {loadError && <>
        <p className="tr-error" role="alert">{loadError}</p>
        <button type="button" className="secondary" onClick={()=>{setLoadError('');setRefresh(value=>value+1)}}>
          {l('Try again','حاول مرة أخرى')}
        </button>
      </>}
      {!invoices && !loadError && <p className="tr-note" role="status">{l('Loading draft invoices…','جارٍ تحميل مسودات الفواتير…')}</p>}
      {invoices?.length===0 && <p className="tr-note" role="status">
        {l('This branch has no eligible customer invoice drafts.','لا توجد مسودات فواتير عملاء مؤهلة في هذا الفرع.')}
      </p>}
      {!!invoices?.length && <SelectField title={l('Draft invoice','مسودة الفاتورة')} name="invoiceId" required disabled={busy}>
        <option value="">{l('Choose a draft invoice','اختر مسودة فاتورة')}</option>
        {invoices.map(invoice=><option key={invoice.id} value={invoice.id}>{invoice.reference}</option>)}
      </SelectField>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={cancel}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy||!invoices?.length||!!loadError}>
          {l('Send to simulator','إرسال إلى المحاكي')}
        </button>
      </div>
    </form>
  </EntryDrawer>
}

export function ConnectorEditor({base,locale,record,profile,onSave,cancel,canHistory}:Shared & {
  record?: Connector; profile?: StandardConnectorProfile; onSave:(record:Connector)=>void; canHistory:boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [mappings,setMappings]=useState<Mapping[]>(record?.mappings ?? (profile ? profileMappings(profile) : []))
  const [clearSecret,setClearSecret]=useState(false)
  const [saving,setSaving]=useState(false)
  const [error,setError]=useState('')
  const updateMapping=(index:number,field:keyof Mapping,value:string)=>setMappings(rows=>rows.map((row,position)=>position===index?{...row,[field]:value}:row))
  async function save(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setError('')
    const form=new FormData(event.currentTarget)
    const selected=form.getAll('domains')
    if (!selected.length) { setError(l('Select at least one data domain.','اختر مجال بيانات واحدًا على الأقل.'));return }
    setSaving(true)
    try {
      onSave(await api<Connector>(base+'/connectors'+(record?'/'+record.id:''),{
        method:record?'PUT':'POST',
        body:JSON.stringify({key:text(form,'key'),name:text(form,'name'),provider:record?.provider ?? profile?.provider ?? text(form,'provider'),
          direction:text(form,'direction'),domains:selected,adapterVersion:text(form,'version'),endpoint:text(form,'endpoint')||null,
          secretReference:clearSecret?null:text(form,'secretReference')||null,clearSecretReference:clearSecret,mappings}),
      }))
    }catch(reason){setError(errorText(reason,locale));setSaving(false)}
  }
  return <EntryDrawer title={record?l('Edit connector metadata','تعديل بيانات الموصل'):l('Register connector','تسجيل موصل')}
    description={l('Configure provider details and field mappings for local previews.', 'اضبط بيانات المزود وتعيينات الحقول للمعاينات المحلية.')}
    busy={saving} onClose={cancel} wide>
    <RecordDrawerHistory base={base} kind="CONNECTOR" id={record?.id} locale={locale} enabled={canHistory} busy={saving}>
    <form onSubmit={save}>
      <fieldset className="tr-grid" disabled={saving}>
      <legend>{l('Connector settings','إعدادات الموصل')}</legend>
      <TextField title={l('Connector key','مفتاح الموصل')} name="key" defaultValue={record?.key ?? profile?.key} required maxLength={80}
        pattern="[A-Za-z0-9][A-Za-z0-9_\-]*" readOnly={!!record}/>
      <TextField title={l('Display name','اسم العرض')} name="name"
        defaultValue={record?.name ?? (profile && integrationWord(profile.provider,locale))} required maxLength={160}/>
      <SelectField title={l('Provider type','نوع المزود')} name="provider" defaultValue={record?.provider ?? profile?.provider ?? 'ERP'}
        disabled={!!record || !!profile}>
        {providers.map(provider=><option value={provider} key={provider}>{integrationWord(provider,locale)}</option>)}
      </SelectField>
      <SelectField title={l('Direction','اتجاه البيانات')} name="direction" defaultValue={record?.direction ?? profile?.direction ?? 'OUTBOUND'}>
        {directions.map(value=><option value={value} key={value}>{integrationWord(value,locale)}</option>)}
      </SelectField>
      <TextField title={l('Adapter version','إصدار الموائم')} name="version" defaultValue={record?.adapterVersion ?? '1.0'} maxLength={30} required/>
      <TextField title={l('Provider HTTPS endpoint (optional)','عنوان HTTPS للمزود (اختياري)')} name="endpoint" type="url"
        defaultValue={record?.endpoint ?? ''} maxLength={500} inputMode="url" dir="ltr"/>
      <TextField title={l('Credential reference (optional)','مرجع بيانات الاعتماد (اختياري)')} name="secretReference" autoComplete="off"
        placeholder={record?.hasSecretReference?l('Leave blank to retain the reference','اتركه فارغًا للاحتفاظ بالمرجع'):profile?.credentialHint ?? 'vault:tmsone/erp'}
        maxLength={180} disabled={clearSecret} dir="ltr"/>
      {record?.hasSecretReference && <label className="int-checkbox"><input type="checkbox" checked={clearSecret}
        onChange={event=>setClearSecret(event.target.checked)}/>{l('Remove saved reference','إزالة المرجع المحفوظ')}</label>}
      <p className="tr-note tr-wide">{l('Example credential reference','مثال على مرجع بيانات الاعتماد')} <bdi>{profile?.credentialHint ?? 'vault:tmsone/erp'}</bdi></p>
      </fieldset>
      <fieldset className="int-options" disabled={saving}><legend>{l('Data domains','مجالات البيانات')}</legend>
        {domains.map(domain=><label key={domain} className="int-checkbox"><input type="checkbox" name="domains" value={domain}
          defaultChecked={(record?.domains ?? profile?.domains)?.includes(domain) ?? false}/>{integrationWord(domain,locale)}</label>)}
      </fieldset>
      <fieldset className="int-mappings" disabled={saving}><legend>{l('Field mappings','تعيينات الحقول')}</legend>
        {mappings.map((item,index)=><div className="int-mapping-row" key={index}>
          <TextField title={l('Provider field','حقل المزود')} maxLength={100} value={item.source}
            onChange={event=>updateMapping(index,'source',event.target.value)} required/>
          <TextField title={l('tmsOne.ai field','حقل tmsOne.ai')} maxLength={100} value={item.target}
            onChange={event=>updateMapping(index,'target',event.target.value)} required/>
          <button type="button" className="small-button" onClick={()=>setMappings(rows=>rows.filter((_,position)=>position!==index))}>{l('Remove','إزالة')}</button>
        </div>)}
        <button type="button" className="secondary" disabled={mappings.length>=30}
          onClick={()=>setMappings(rows=>[...rows,{source:'',target:''}])}>{l('Add mapping','إضافة تعيين')}</button>
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={cancel}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{l('Save connector','حفظ الموصل')}</button>
      </div>
    </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

export function PreviewForm({base,locale,eventRecord,connectors,onSave,cancel}:Shared & {
  eventRecord:QueueEvent;connectors:Connector[];onSave:(receipt:Receipt)=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  async function save(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setBusy(true)
    setError('')
    const form=new FormData(event.currentTarget)
    try {
      onSave(await api<Receipt>(base+'/events/'+eventRecord.id+'/preview',{
        method:'POST',body:JSON.stringify({connectorId:text(form,'connectorId')}),
      }))
    }catch(reason){setError(errorText(reason,locale));setBusy(false)}
  }
  return <EntryDrawer title={l('Preview event locally','معاينة الحدث محليًا')} description={eventRecord.eventKey} onClose={cancel} busy={busy}>
    <form onSubmit={save}>
      <SelectField title={l('Connector','الموصل')} name="connectorId" required disabled={busy}>
        <option value="">{l('Choose connector','اختر الموصل')}</option>
        {connectors.map(item=><option key={item.id} value={item.id}>{item.name} · {integrationWord(item.status,locale)}</option>)}
      </SelectField>
      <p className="tr-note tr-wide">{l('The result is logged as a local attempt. The source outbox event keeps its current status.',
        'تُسجّل النتيجة كمحاولة محلية. يحتفظ حدث صندوق الصادر الأصلي بحالته الحالية.')}</p>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" onClick={cancel} disabled={busy}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l('Run local preview','تشغيل المعاينة المحلية')}</button>
      </div>
    </form>
  </EntryDrawer>
}
