import { GridTable } from './grid-table'
import { useEffect, useState, type FormEvent } from 'react'
import { api } from './api'
import { updateCommercial } from './commercial-shared'
import { EntryDrawer } from './entry-drawer'
import { MasterPicker } from './master-data-picker'
import { RecordDrawerHistory, RecordHistoryButton } from './record-history'
import { Block, Empty, SelectField, TextField } from './transport-ui'
import { errorText, label } from './transport-model'
import type { Locale } from './transport-model'

const providers = {
  NETSUITE: ['Oracle NetSuite', 'أوراكل نت سويت'],
  ZOHO_BOOKS: ['Zoho Books', 'زوهو بوكس'],
} as const
const documents = {
  INVOICE: ['Customer invoice', 'فاتورة العميل'], CREDIT_NOTE: ['Credit note', 'إشعار دائن'],
  VENDOR_BILL: ['Vendor bill', 'فاتورة المورد'], EXPENSE: ['Expense', 'مصروف'],
} as const
const kinds = {
  CHARGE_CODE: ['Charge code', 'رمز الرسم'], EXPENSE_CODE: ['Expense code', 'رمز المصروف'],
  CUSTOMER: ['Customer', 'عميل'], CARRIER: ['Carrier', 'ناقل'], TAX: ['Tax category', 'فئة الضريبة'],
  DIMENSION: ['Reporting dimension', 'بُعد التقارير'],
} as const
const targets = {
  ITEM: ['Item', 'بند'], ACCOUNT: ['Ledger account', 'حساب دفتر الأستاذ'], CUSTOMER: ['Customer', 'عميل'],
  VENDOR: ['Vendor', 'مورد'], TAX: ['Tax', 'ضريبة'], DIMENSION: ['Dimension', 'بُعد'],
} as const

type Mapping = { id: string; provider: string; destination: string; documentType: string; sourceKind: string; sourceCode: string;
  targetType: string; externalId: string; accountId: string | null; effectiveFrom: string; effectiveUntil: string | null; active: boolean }
type Workspace = { businessDate: string; mappings: Mapping[]; candidates: { id: string; reference: string; type: string; date: string }[] }
type SourceChoice = { code: string; name: string; nameAr: string | null; active: boolean }
type SourceGroups = Record<string, { choices: SourceChoice[]; targetTypes: string[] }>
type Check = { saved: boolean; rows: number; issues: { row: number; problem: string }[] }
type ExportCheck = { reference: string; status: string; date: string; ready: boolean;
  checks: { sourceKind: string; sourceCode: string; mapping: Mapping | null }[] }
type Copy = (en: string, ar: string) => string

function optionLabel(value: string, options: Readonly<Record<string, readonly [string,string]>>, locale: Locale) {
  const text = options[value]
  return text ? label(locale,...text) : value
}
function optionRows(options: Readonly<Record<string, readonly [string,string]>>, locale: Locale) {
  return Object.entries(options).map(([value,text]) => <option key={value} value={value}>{label(locale,...text)}</option>)
}
function text(form: FormData, key: string) { return String(form.get(key) ?? '').trim() }

export function MasterAccounting({ locale,url,canConfigure = false,canViewHistory = false }: {
  locale: Locale; url: string; canConfigure?: boolean; canViewHistory?: boolean
}) {
  const l = (en: string,ar: string) => label(locale,en,ar)
  const [workspace,setWorkspace] = useState<Workspace>()
  const [revision,setRevision] = useState(0)
  const [provider,setProvider] = useState('')
  const [destination,setDestination] = useState('')
  const [pane,setPane] = useState<'new'|'import'|'check'|Mapping>()
  const [error,setError] = useState('')
  const [notice,setNotice] = useState('')
  useEffect(() => {
    let active = true
    api<Workspace>(url).then(data => { if (active) { setWorkspace(data); setError('') } })
      .catch(problem => { if (active) setError(errorText(problem,locale)) })
    return () => { active=false }
  },[url,locale,revision])
  const mappings = workspace?.mappings.filter(row => (!provider || row.provider===provider)
    && row.destination.toLowerCase().includes(destination.trim().toLowerCase())) ?? []
  function saved(count: number) {
    setNotice(count===1 ? l('Mapping saved.','تم حفظ الربط.') : l(count+' mapping versions saved.', 'تم حفظ '+count+' إصدارًا للربط.'))
    setPane(undefined)
    setRevision(value => value+1)
  }
  return <section>
    <Block title={l('Accounting mappings','روابط المحاسبة')}>
      <p className="tr-note">{l('Map operational codes to your accounting organization and validate a document against its effective mappings.',
        'اربط الرموز التشغيلية بالمؤسسة المحاسبية وتحقق من المستند باستخدام الروابط السارية.')}</p>
      <div className="tr-form">
        <SelectField title={l('Accounting provider','النظام المحاسبي')} value={provider} onChange={event=>setProvider(event.target.value)}>
          <option value="">{l('All providers','كل الأنظمة')}</option>{optionRows(providers,locale)}
        </SelectField>
        <TextField title={l('Filter by destination company','تصفية حسب الشركة المستهدفة')} value={destination}
          onChange={event=>setDestination(event.target.value)} maxLength={80}/>
      </div>
      <div className="entry-actions">
        <button className="secondary" type="button" disabled={!workspace} onClick={()=>setPane('check')}>{l('Validate document','تحقق من المستند')}</button>
        {canConfigure && <><button className="secondary" type="button" onClick={()=>setPane('import')}>{l('Import CSV','استيراد CSV')}</button>
          <button className="primary" type="button" onClick={()=>setPane('new')}>{l('New mapping','ربط جديد')}</button></>}
      </div>
      {error && <p className="tr-error" role="alert">{error}</p>}
      {notice && <p className="tr-success" role="status">{notice}</p>}
      {!workspace && !error && <p role="status">{l('Loading mappings…','جارٍ تحميل الروابط…')}</p>}
      {workspace && (mappings.length ? <div className="table-scroll"><GridTable gridId="accounting-mappings">
        <thead><tr>{[l('Provider / company','النظام / الشركة'),l('Document','المستند'),l('Source','المصدر'),
          l('External ID','المعرف الخارجي'),l('Effective dates','تواريخ السريان'),l('Status','الحالة')].map(heading => <th key={heading}>{heading}</th>)}
          {(canConfigure || canViewHistory) && <th>{l('Actions','الإجراءات')}</th>}</tr></thead>
        <tbody>{mappings.map(row => <tr key={row.id}><td>{optionLabel(row.provider,providers,locale)} · {row.destination}</td>
          <td>{optionLabel(row.documentType,documents,locale)}</td><td>{optionLabel(row.sourceKind,kinds,locale)} · {row.sourceCode}</td>
          <td>{optionLabel(row.targetType,targets,locale)} · {row.externalId}</td><td>{row.effectiveFrom}{row.effectiveUntil && ' → '+row.effectiveUntil}</td>
          <td>{row.active?l('Active','نشط'):l('Inactive','غير نشط')}</td>
          {(canConfigure || canViewHistory) && <td><div className="tr-actions">
            {canConfigure && <button type="button" className="secondary" onClick={()=>setPane(row)}>{l('Edit mapping','تحرير الربط')}</button>}
            <RecordHistoryButton base={url} kind="ACCOUNTING_MAPPING" id={row.id} title={row.sourceCode} locale={locale} enabled={canViewHistory} />
          </div></td>}</tr>)}</tbody>
      </GridTable></div> : <Empty locale={locale}>{l('No accounting mappings found.','لم يتم العثور على روابط محاسبية.')}</Empty>)}
    </Block>
    {pane==='check' && workspace && <ValidateForm url={url} locale={locale} workspace={workspace} close={()=>setPane(undefined)}/>}
    {pane==='import' && <ImportForm url={url} locale={locale} date={workspace?.businessDate} close={()=>setPane(undefined)} saved={saved}/>}
    {(pane==='new'||typeof pane==='object') && <MappingForm key={url + (typeof pane==='object' ? pane.id : '/new')}
      url={url} locale={locale} date={workspace?.businessDate} canViewHistory={canViewHistory}
      record={typeof pane==='object'?pane:undefined} close={()=>setPane(undefined)} saved={saved}/>}
  </section>
}

function MappingForm({ url,locale,date,record,canViewHistory,close,saved }: {
  url: string; locale: Locale; date?: string; record?: Mapping; canViewHistory: boolean; close: ()=>void; saved: (count:number)=>void
}) {
  const l = (en: string,ar: string) => label(locale,en,ar)
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  const [documentType,setDocumentType] = useState(record?.documentType ?? 'INVOICE')
  const [sourceKind,setSourceKind] = useState(record?.sourceKind ?? 'CHARGE_CODE')
  const [targetType,setTargetType] = useState(record?.targetType ?? '')
  const [sourceGroups,setSourceGroups] = useState<SourceGroups>()
  const [lookupFailed,setLookupFailed] = useState(false)
  const [lookupRevision,setLookupRevision] = useState(0)
  const [customCode,setCustomCode] = useState(false)
  useEffect(() => {
    if (record) return
    const request = new AbortController()
    api<SourceGroups>(`${url}/source-choices?documentType=${encodeURIComponent(documentType)}`, { signal: request.signal })
      .then(groups => { if (!request.signal.aborted) setSourceGroups(groups) })
      .catch(() => { if (!request.signal.aborted) setLookupFailed(true) })
    return () => request.abort()
  }, [url,record,documentType,lookupRevision])
  const group = sourceGroups?.[sourceKind]
  const targetTypes = record ? Object.keys(targets) : group?.targetTypes ?? []
  const choices = group?.choices.map(choice => ({
    id: choice.code, code: choice.code,
    name: choice.name + (choice.active ? '' : ' (inactive)'),
    nameAr: (choice.nameAr ?? choice.name) + (choice.active ? '' : ' (غير نشط)'),
  })) ?? []
  const customAllowed = sourceKind==='TAX' || sourceKind==='DIMENSION'
  const sourcePlaceholder = lookupFailed ? l('Source codes unavailable','رموز المصدر غير متاحة')
    : !group ? l('Loading source codes…','جارٍ تحميل رموز المصدر…')
      : choices.length ? l('Choose a source code','اختر رمز المصدر') : l('No saved source codes','لا توجد رموز مصدر محفوظة')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || (!record && !group)) return
    const form=new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      const input = record ? { provider:record.provider,destination:record.destination,documentType:record.documentType,
        sourceKind:record.sourceKind,sourceCode:record.sourceCode,effectiveFrom:record.effectiveFrom } : {
        provider:text(form,'provider'),destination:text(form,'destination'),documentType:text(form,'documentType'),
        sourceKind:text(form,'sourceKind'),sourceCode:text(form,'sourceCode'),effectiveFrom:text(form,'effectiveFrom'),
      }
      const check=await updateCommercial<Check>(url,'PUT',{ ...input, targetType:text(form,'targetType'),externalId:text(form,'externalId'),
        accountId:text(form,'accountId')||null,effectiveUntil:text(form,'effectiveUntil')||null,active:form.get('active')==='on' })
      if (check.saved) saved(check.rows)
      else setError(check.issues[0]?.problem ?? l('Review the mapping fields.','راجع حقول الربط.'))
    } catch (problem) { setError(errorText(problem,locale)) }
    finally { setBusy(false) }
  }
  return <EntryDrawer title={record?l('Edit accounting mapping','تحرير الربط المحاسبي'):l('New accounting mapping','ربط محاسبي جديد')}
    busy={busy} onClose={close}>
    <RecordDrawerHistory base={url} kind="ACCOUNTING_MAPPING" id={record?.id} locale={locale} enabled={canViewHistory} busy={busy}>
    <form className="tr-form" onSubmit={submit}>
      <SelectField title={l('Accounting provider','النظام المحاسبي')} name="provider" disabled={!!record} defaultValue={record?.provider}>
        {optionRows(providers,locale)}
      </SelectField>
      <TextField title={l('Destination company code','رمز الشركة المستهدفة')} name="destination" maxLength={80} readOnly={!!record}
        defaultValue={record?.destination} required/>
      <SelectField title={l('Document type','نوع المستند')} name="documentType" disabled={!!record} value={documentType} onChange={event=>{
        setDocumentType(event.target.value)
        setSourceKind('CHARGE_CODE')
        setTargetType('')
        setCustomCode(false)
        setSourceGroups(undefined)
        setLookupFailed(false)
        setError('')
      }}>
        {optionRows(documents,locale)}
      </SelectField>
      <SelectField title={l('Source kind','نوع المصدر')} name="sourceKind" disabled={!!record || !sourceGroups} value={sourceKind}
        onChange={event=>{ setSourceKind(event.target.value); setTargetType(''); setCustomCode(false); setError('') }}>
        {Object.keys(kinds).filter(kind => record || !sourceGroups || sourceGroups[kind]).map(kind =>
          <option key={kind} value={kind}>{optionLabel(kind,kinds,locale)}</option>)}
      </SelectField>
      {record ? <TextField title={l('tmsOne.ai code','رمز tmsOne.ai')} readOnly value={record.sourceCode}/> : <div>
        {customCode ? <TextField title={l('tmsOne.ai code','رمز tmsOne.ai')} name="sourceCode" maxLength={80}
          pattern="[A-Za-z0-9][A-Za-z0-9_.\-]{0,79}" required /> :
          <MasterPicker key={`${documentType}/${sourceKind}`} locale={locale} title={l('tmsOne.ai code','رمز tmsOne.ai')}
            items={choices} name="sourceCode" required empty={sourcePlaceholder}/>}
        {group && customAllowed && <button className="small-button" type="button" onClick={()=>setCustomCode(value=>!value)}>
          {customCode ? l('Choose a saved code','اختر رمزًا محفوظًا') : l('Enter a new code','أدخل رمزًا جديدًا')}
        </button>}
        {lookupFailed && <p className="tr-error" role="alert">
          {l('Could not load source codes.','تعذر تحميل رموز المصدر.')} {' '}
          <button className="small-button" type="button" onClick={()=>{ setLookupFailed(false); setLookupRevision(value=>value+1) }}>
            {l('Retry','إعادة المحاولة')}
          </button>
        </p>}
      </div>}
      <SelectField title={l('Accounting target','الهدف المحاسبي')} name="targetType" required disabled={!record && !group}
        value={targetType || targetTypes[0] || ''} onChange={event=>setTargetType(event.target.value)}>
        {targetTypes.map(type => <option key={type} value={type}>{optionLabel(type,targets,locale)}</option>)}
      </SelectField>
      <TextField title={l('External ID','المعرف الخارجي')} name="externalId" maxLength={100} defaultValue={record?.externalId} required/>
      <TextField title={l('Ledger account ID, if applicable','معرف الحساب عند الاقتضاء')} name="accountId" maxLength={100}
        defaultValue={record?.accountId ?? ''}/>
      <TextField title={l('Effective from','ساري من')} name="effectiveFrom" type="date" defaultValue={record?.effectiveFrom ?? date}
        readOnly={!!record} required/>
      <TextField title={l('Effective until','ساري حتى')} name="effectiveUntil" type="date" defaultValue={record?.effectiveUntil ?? ''}/>
      <label><input type="checkbox" name="active" defaultChecked={record?.active ?? true}/>{' '}{l('Active','نشط')}</label>
      {error && <p className="tr-error tr-wide" role="alert">{error}</p>}
      <div className="tr-wide"><Actions l={l} busy={busy} disabled={!record && !group} close={close} title={l('Save mapping','حفظ الربط')}/></div>
    </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}

function ImportForm({ url,locale,date,close,saved }: {
  url:string; locale:Locale; date?:string; close:()=>void; saved:(count:number)=>void
}) {
  const l = (en:string,ar:string)=>label(locale,en,ar)
  const [file,setFile] = useState<File>()
  const [check,setCheck] = useState<Check>()
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  function download() {
    const columns='provider,destination,document_type,source_kind,source_code,target_type,external_id,account_id,effective_from,effective_until,active'
    const row=['NETSUITE','DXB_SANDBOX','INVOICE','CHARGE_CODE','BASE','ITEM','1001','',date ?? '2026-01-01','','true']
    const object=URL.createObjectURL(new Blob(['\uFEFF',columns+'\r\n',row.join(',')+'\r\n'],{type:'text/csv;charset=utf-8'}))
    const link=document.createElement('a')
    link.href=object
    link.download='tmsOne.ai-accounting-mappings.csv'
    link.click()
    setTimeout(()=>URL.revokeObjectURL(object),1000)
  }
  async function process(commit:boolean) {
    if (!file || busy) return
    const payload=new FormData()
    payload.set('file',file)
    setError('')
    setBusy(true)
    try {
      const result=await api<Check>(url+'/imports'+(commit?'':'/preview'),{method:'POST',body:payload})
      setCheck(result)
      if (result.saved) saved(result.rows)
    } catch (problem) { setError(errorText(problem,locale)) }
    finally { setBusy(false) }
  }
  return <EntryDrawer title={l('Import accounting mappings','استيراد الروابط المحاسبية')} busy={busy} onClose={close}>
    <div className="tr-form">
      <TextField title={l('Mapping CSV','ملف ربط CSV')} type="file" accept=".csv,text/csv" onChange={event=>{
        setFile(event.target.files?.[0]); setCheck(undefined); setError('')
      }}/>
      <button className="secondary" type="button" onClick={download}>{l('Download CSV template','تنزيل قالب CSV')}</button>
      {error && <p className="tr-error tr-wide" role="alert">{error}</p>}
      {check && (check.issues.length
        ? <ul className="tr-error tr-wide">{check.issues.map(issue=><li key={issue.row}>{l('Row','الصف')} {issue.row} · {issue.problem}</li>)}</ul>
        : <p className="tr-success tr-wide" role="status">{check.rows} · {l('Rows ready to import','صفوف جاهزة للاستيراد')}</p>)}
      <div className="entry-actions tr-wide">
        <button type="button" className="secondary" disabled={busy} onClick={close}>{l('Cancel','إلغاء')}</button>
        <button type="button" className="secondary" disabled={busy||!file} onClick={()=>void process(false)}>{l('Preview CSV','معاينة CSV')}</button>
        <button type="button" className="primary" disabled={busy||!check||check.issues.length>0} onClick={()=>void process(true)}>{l('Import valid mappings','استيراد الروابط الصحيحة')}</button>
      </div>
    </div>
  </EntryDrawer>
}

function ValidateForm({url,locale,workspace,close}: {url:string;locale:Locale;workspace:Workspace;close:()=>void}) {
  const l = (en:string,ar:string)=>label(locale,en,ar)
  const [type,setType] = useState('INVOICE')
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  const [check,setCheck] = useState<ExportCheck>()
  async function validate(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const fields=new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    setCheck(undefined)
    try { setCheck(await updateCommercial<ExportCheck>(url+'/validate-export','POST',{
      provider:text(fields,'provider'),destination:text(fields,'destination'),documentType:type,documentId:text(fields,'documentId'),
    })) }
    catch (problem) { setError(errorText(problem,locale)) }
    finally { setBusy(false) }
  }
  return <EntryDrawer title={l('Validate accounting document','التحقق من المستند المحاسبي')} busy={busy} onClose={close}>
    <form className="tr-form" onSubmit={validate}>
      <SelectField title={l('Accounting provider','النظام المحاسبي')} name="provider">{optionRows(providers,locale)}</SelectField>
      <TextField title={l('Destination company code','رمز الشركة المستهدفة')} name="destination" maxLength={80} required/>
      <SelectField title={l('Document type','نوع المستند')} value={type} onChange={event=>{
        setType(event.target.value);setCheck(undefined)
      }}>{optionRows(documents,locale)}</SelectField>
      <SelectField key={type} title={l('tmsOne.ai document','مستند tmsOne.ai')} name="documentId" required>
        <option value="">{l('Select document','اختر مستندًا')}</option>
        {workspace.candidates.filter(row=>row.type===type).map(row=><option key={row.id} value={row.id}>{row.reference} · {row.date}</option>)}
      </SelectField>
      {error && <p className="tr-error tr-wide" role="alert">{error}</p>}
      {check && <div className="tr-wide">
        <p className={check.ready?'tr-success':'tr-error'} role="status">{check.reference} · {check.ready
          ? l('All required mappings resolved','تم التحقق من كل الروابط المطلوبة')
          : l('This document requires review','هذا المستند يتطلب المراجعة')}</p>
        <ul>{check.checks.map(row=><li key={row.sourceKind+':'+row.sourceCode}>
          {optionLabel(row.sourceKind,kinds,locale)} · {row.sourceCode} · {row.mapping?.externalId ?? l('Mapping required','الربط مطلوب')}
        </li>)}</ul>
      </div>}
      <div className="tr-wide"><Actions l={l} close={close} busy={busy} title={l('Check mappings','تحقق من الروابط')}/></div>
    </form>
  </EntryDrawer>
}

function Actions({l,close,busy,disabled=false,title}: {l:Copy;close:()=>void;busy:boolean;disabled?:boolean;title:string}) {
  return <div className="entry-actions"><button type="button" className="secondary" disabled={busy} onClick={close}>{l('Cancel','إلغاء')}</button>
    <button type="submit" className="primary" disabled={busy || disabled}>{title}</button></div>
}
