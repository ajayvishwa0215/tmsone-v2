import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { RecordHistoryButton } from './record-history'
import { body, documentLocale, errorText, label } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Facts, TextField } from './transport-ui'

export type MapProviderStatus={routingConfigured:boolean;geocodingConfigured:boolean;routingEnabled:boolean;geocodingEnabled:boolean}
export type Place={label:string;latitude:number;longitude:number}
type Check={routing:string;geocoding:string}

export function mapsError(error:unknown,locale:Locale) {
  if (error instanceof ApiError) {
    if (error.status===409&&locale==='ar') return 'فعّل المزود أو أعد معاينة المسار بعد التغييرات.'
    if (error.status===422) return label(locale,'No permitted truck route was found. Check the stops and vehicle dimensions.',
      'لم يجد مزود التوجيه مساراً مسموحاً للشاحنة. تحقق من المحطات وأبعاد المركبة.')
    if (error.status===429) return label(locale,'The maps provider is busy. Try again shortly.','مزود الخرائط مشغول. حاول بعد قليل.')
    if (error.status===502||error.status===504) return label(locale,'The maps provider did not complete the request. Retry or use the local estimate.',
      'لم يُكمل مزود الخرائط الطلب. أعد المحاولة أو استخدم التقدير المحلي.')
  }
  return errorText(error,locale)
}

export function MapProviderSetup({url,locale,configure,branchId,canViewHistory}:{
  url:string;locale:Locale;configure:boolean;branchId:string;canViewHistory:boolean
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [status,setStatus]=useState<MapProviderStatus>()
  const [check,setCheck]=useState<Check>()
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [saved,setSaved]=useState(false)
  useEffect(()=>{
    const abort=new AbortController()
    api<MapProviderStatus>(url,{signal:abort.signal}).then(setStatus)
      .catch(failure=>{if(!abort.signal.aborted)setError(mapsError(failure,locale))})
    return ()=>abort.abort()
  },[url,locale])
  async function save(event:FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form=new FormData(event.currentTarget)
    setBusy(true);setError('');setSaved(false)
    try {
      setStatus(await api<MapProviderStatus>(url,body('PUT',{routingEnabled:form.has('routing'),geocodingEnabled:form.has('geocoding')})))
      setSaved(true)
    } catch(failure) { setError(mapsError(failure,locale)) }
    finally { setBusy(false) }
  }
  async function probe() {
    setBusy(true);setError('');setCheck(undefined)
    try { setCheck(await api<Check>(url+'/check',{method:'POST'})) }
    catch(failure) { setError(mapsError(failure,locale)) }
    finally { setBusy(false) }
  }
  const result=(value?:string)=>value==='REACHABLE'?l('Reachable','يمكن الوصول'):value==='NOT_CONFIGURED'?l('Endpoint required','يتطلب عنوان المزود'):
    value==='INVALID_RESPONSE'?l('Unexpected response','استجابة غير متوقعة'):l('Unreachable','يتعذر الوصول')
  const state=(configured:boolean,enabled:boolean)=>!configured?l('Endpoint required','يتطلب عنوان المزود'):
    enabled?l('Enabled for this branch','مفعّل لهذا الفرع'):l('Ready to enable','جاهز للتفعيل')
  return <Block title={l('Routing and address providers','مزودو التوجيه والعناوين')}
    actions={canViewHistory && <RecordHistoryButton base={url} kind="MAP_SETTINGS" id={branchId} locale={locale}
      label={l('Map settings history','سجل إعدادات الخرائط')}/>}>
    <p className="tr-note">{l('Valhalla provides truck directions and matrices. Photon searches addresses. Service endpoints are managed in the deployment.',
      'يوفر Valhalla توجيه الشاحنات ومصفوفات المسافة والوقت. يبحث Photon عن العناوين. تُدار عناوين الخدمات عند النشر.')}</p>
    {status&&<Facts entries={[
      {label:'Valhalla',value:state(status.routingConfigured,status.routingEnabled)+(check?' · '+result(check.routing):'')},
      {label:'Photon',value:state(status.geocodingConfigured,status.geocodingEnabled)+(check?' · '+result(check.geocoding):'')},
    ]}/>}
    {configure&&status&&<form onSubmit={save}>
      <fieldset className="tr-grid" disabled={busy}>
        <label><input type="checkbox" name="routing" defaultChecked={status.routingEnabled}
          disabled={!status.routingConfigured}/> {l('Enable truck routing','تفعيل توجيه الشاحنات')}</label>
        <label><input type="checkbox" name="geocoding" defaultChecked={status.geocodingEnabled}
          disabled={!status.geocodingConfigured}/> {l('Enable address lookup','تفعيل البحث عن العناوين')}</label>
      </fieldset>
      <div className="entry-actions">
        <button className="secondary" type="button" disabled={busy||(!status.routingConfigured&&!status.geocodingConfigured)}
          onClick={()=>void probe()}>{l('Check provider connectivity','التحقق من اتصال المزودين')}</button>
        <button className="primary" disabled={busy||(!status.routingConfigured&&!status.geocodingConfigured)}>
          {l('Save branch maps settings','حفظ إعدادات خرائط الفرع')}</button>
      </div>
    </form>}
    {saved&&<p className="tr-success" role="status">{l('Branch maps settings saved.','تم حفظ إعدادات خرائط الفرع.')}</p>}
    {error&&<p className="tr-error" role="alert">{error}</p>}
  </Block>
}

export function AddressLookup({url,locale,location,onUse}:{url:string;locale:Locale;location:string;onUse:(place:Place)=>void}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [address,setAddress]=useState(location)
  const [results,setResults]=useState<Place[]>()
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  async function search() {
    if(address.trim().length<3)return
    setBusy(true);setError('');setResults(undefined)
    try { setResults(await api<Place[]>(url+'/geocode',body('POST',{address:address.trim(),language:documentLocale(locale)}))) }
    catch(failure) { setError(mapsError(failure,locale)) }
    finally { setBusy(false) }
  }
  return <details className="tr-span">
    <summary>{l('Find address coordinates','البحث عن إحداثيات العنوان')}</summary>
    <div className="tr-grid">
      <TextField title={l('Address query','العنوان للبحث')} maxLength={180} value={address}
        onChange={event=>{setAddress(event.target.value);setResults(undefined)}}/>
      <button type="button" className="small-button" disabled={busy||address.trim().length<3}
        onClick={()=>void search()}>{l('Search addresses','البحث عن العناوين')}</button>
    </div>
    {results&&(results.length?<ul className="tr-linked">{results.map((place,index)=><li key={index}>
      <bdi>{place.label}</bdi><button type="button" className="small-button" onClick={()=>onUse(place)}>
        {l('Use coordinates','استخدام الإحداثيات')}</button>
    </li>)}</ul>:<p className="tr-note">{l('No matching address. Refine the search or enter coordinates.','لا يوجد عنوان مطابق. عدّل البحث أو أدخل الإحداثيات.')}</p>)}
    {error&&<p className="tr-error" role="alert">{error}</p>}
  </details>
}
