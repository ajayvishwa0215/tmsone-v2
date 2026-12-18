import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { errorText, formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, SelectField, TextField } from './transport-ui'
import { ConnectorEditor, ErpSimulatorForm, PreviewForm } from './integration-center-forms'
import { RecordHistoryButton } from './record-history'
import { deliveryStates, erpSimulatorConnectorKey, erpSimulatorMode, formatTime, integrationWord, queryMatches, scopeLabel, statuses } from './integration-center-model'
import type { Connector, Delivery, Health, IntegrationProps, QueueEvent, Receipt, Registry } from './integration-center-model'
import { standardConnectorProfiles, validateConnectorSample } from './integration-standard-profiles'
import { MapProviderSetup } from './maps-provider'
import type { StandardConnectorProfile } from './integration-standard-profiles'
import './integration-center.css'

type Tab='connectors'|'outbox'|'deliveries'
type Focus={ kind:'connector'; record:Connector } | { kind:'event'; record:QueueEvent } | { kind:'delivery'; record:Receipt }
const retryPollIntervalMs=2500
const retryPollWindowMs=180_000

function awaitingSimulatorRetry(delivery:Delivery) {
  return delivery.executionMode===erpSimulatorMode && delivery.status==='RETRY'
}

export function IntegrationCenterWorkspace({tenantId,branchId,locale,permissions,onAccountingMappings}:IntegrationProps & {onAccountingMappings?:()=>void}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  if(!tenantId||!branchId)return <Block title={l('Integration Center','مركز التكامل')}>
    <Empty locale={locale}>{l('Choose a branch to view its connector configuration and queue.','اختر فرعًا لعرض إعدادات الموصل وقائمة الانتظار.')}</Empty>
  </Block>
  const base='/api/v1/tenants/'+tenantId+'/branches/'+branchId+'/integrations'
  return <IntegrationRegister key={base} base={base} branchId={branchId} locale={locale} permissions={permissions} onAccountingMappings={onAccountingMappings}/>
}

function IntegrationRegister({base,branchId,locale,permissions,onAccountingMappings}:{
  base:string;branchId:string;locale:Locale;permissions:string[];onAccountingMappings?:()=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const configure=permissions.includes('integrations.configure')
  const dispatch=permissions.includes('integrations.dispatch')
  const canHistory=permissions.includes('integrations.view')&&permissions.includes('audit.history')
  const [data,setData]=useState<Registry>()
  const [tab,setTab]=useState<Tab>('connectors')
  const [focus,setFocus]=useState<Focus>()
  const [editor,setEditor]=useState<{record?:Connector;profile?:StandardConnectorProfile}>()
  const [preview,setPreview]=useState<QueueEvent>()
  const [simulatorForm,setSimulatorForm]=useState(false)
  const [query,setQuery]=useState('')
  const [status,setStatus]=useState('')
  const [localOnly,setLocalOnly]=useState(false)
  const [filtersOpen,setFiltersOpen]=useState(false)
  const [error,setError]=useState('')
  const [notice,setNotice]=useState('')
  const [loading,setLoading]=useState(false)
  const [rev,reload]=useState(0)
  const listing=useRef<HTMLElement>(null)
  const retryingDeliveryId=focus?.kind==='delivery' && awaitingSimulatorRetry(focus.record.delivery) ? focus.record.delivery.id : undefined
  const pollRetry=!loading && (retryingDeliveryId!==undefined || tab!=='outbox' && !!data?.deliveries.some(awaitingSimulatorRetry))

  useEffect(()=>{
    let alive=true
    api<Registry>(base).then(value=>{if(alive){setData(value);setError('')}})
      .catch(reason=>{if(alive)setError(errorText(reason,locale))})
    return ()=>{alive=false}
  },[base,locale,rev])

  useEffect(()=>{
    if (!pollRetry) return
    const controller=new AbortController()
    const stopAt=Date.now()+retryPollWindowMs
    let timer:number

    async function checkRetry() {
      try {
        if (retryingDeliveryId) {
          const record=await api<Receipt>(base+'/deliveries/'+retryingDeliveryId,{signal:controller.signal})
          if (controller.signal.aborted) return
          setFocus(current=>current?.kind==='delivery' && current.record.delivery.id===retryingDeliveryId
            && awaitingSimulatorRetry(current.record.delivery) && current.record.delivery.attempts<=record.delivery.attempts
            ? {kind:'delivery',record} : current)
          if (!awaitingSimulatorRetry(record.delivery)) reload(value=>value+1)
        } else {
          const registry=await api<Registry>(base,{signal:controller.signal})
          if (!controller.signal.aborted) setData(registry)
        }
      } catch {
        // Keep the visible history and check again while an automatic retry is pending.
      } finally {
        if (!controller.signal.aborted && Date.now()<stopAt) timer=window.setTimeout(checkRetry,retryPollIntervalMs)
      }
    }

    timer=window.setTimeout(checkRetry,retryPollIntervalMs)
    return ()=>{
      controller.abort()
      window.clearTimeout(timer)
    }
  },[base,pollRetry,retryingDeliveryId,rev])
  function choose(next:Tab, nextStatus='', previews=false) {
    setQuery('');setStatus(nextStatus);setLocalOnly(previews);setFocus(undefined)
    setEditor(undefined);setPreview(undefined);setSimulatorForm(false);setNotice('');setTab(next)
  }
  function openRegistry(next:Tab, nextStatus='', previews=false) {
    choose(next,nextStatus,previews)
    listing.current?.focus({preventScroll:true})
    listing.current?.scrollIntoView({block:'nearest'})
  }
  function saved(record:Connector) {
    setEditor(undefined)
    setFocus({kind:'connector',record})
    setNotice(l('Connector metadata saved.','تم حفظ بيانات الموصل.'))
    reload(value=>value+1)
  }
  function previewed(record:Receipt) {
    choose('deliveries')
    setFocus({kind:'delivery',record})
    reload(value=>value+1)
  }
  async function inspect(kind:'event'|'delivery',id:string) {
    if (loading) return
    setLoading(true)
    setError('')
    setEditor(undefined)
    setPreview(undefined)
    try {
      if(kind==='event'){setFocus({kind,record:await api<QueueEvent>(base+'/events/'+id)})}
      else setFocus({kind,record:await api<Receipt>(base+'/deliveries/'+id)})
    }catch(reason){setError(errorText(reason,locale))}
    finally{setLoading(false)}
  }
  async function toggle(record:Connector) {
    setLoading(true)
    setError('')
    try {
      const updated=await api<Connector>(base+'/connectors/'+record.id+'/actions',{
        method:'POST',body:JSON.stringify({action:record.status==='ACTIVE'?'PAUSE':'ACTIVATE'}),
      })
      setFocus({kind:'connector',record:updated})
      setNotice(l('Connector state updated.','تم تحديث حالة الموصل.'))
      reload(value=>value+1)
    }catch(reason){setError(errorText(reason,locale))}
    finally{setLoading(false)}
  }
  async function runLocal(path:string) {
    setLoading(true)
    setError('')
    try{previewed(await api<Receipt>(base+path,{method:'POST'}))}
    catch(reason){setError(errorText(reason,locale))}
    finally{setLoading(false)}
  }

  if(!data)return <Block title={l('Integration Center','مركز التكامل')}>
    {error?<><p className="tr-error" role="alert">{error}</p>
      <button type="button" className="secondary" onClick={()=>reload(value=>value+1)}>{l('Try again','حاول مرة أخرى')}</button></>
      : <Empty locale={locale}>{l('Loading connectors and queue…','جار تحميل الموصلات وقائمة الانتظار…')}</Empty>}
  </Block>

  const names:Record<Tab,string>={connectors:l('Connector registry','سجل الموصلات'),outbox:l('Event outbox','صندوق الأحداث الصادرة'),deliveries:l('Delivery attempts','محاولات الإرسال')}
  const stateOptions=tab==='outbox'?statuses:tab==='deliveries'?deliveryStates:['DRAFT','ACTIVE','PAUSED','ERROR']
  const following=(value:string)=>!status||value===status
  const {connectors,pendingEvents,failedEvents,localPreviews,failedPreviews}=data.counts
  const canUseSimulator=data.erpSimulatorEnabled&&dispatch&&permissions.includes('finance.view')
  const previewConnectors=data.connectors.filter(item=>item.key!==erpSimulatorConnectorKey)
  const review=()=>failedEvents ? openRegistry('outbox','FAILED') : openRegistry('deliveries',failedPreviews?'FAILED':'',!!failedPreviews)
  const counts=[
    {label:l('Registered connectors','الموصلات المسجلة'),value:connectors,open:()=>openRegistry('connectors')},
    {label:l('Attention needed','تحتاج إلى مراجعة'),value:failedEvents+failedPreviews,open:review},
    {label:l('Pending outbox events','الأحداث قيد الانتظار'),value:pendingEvents,open:()=>openRegistry('outbox','PENDING')},
    {label:l('Local previews','المعاينات المحلية'),value:localPreviews,open:()=>openRegistry('deliveries','',true)},
  ]
  const latest=new Map<string,Delivery>()
  for (const attempt of data.deliveries) {
    const previous=latest.get(attempt.connectorId)
    if (!previous || Date.parse(attempt.completedAt??attempt.createdAt)>Date.parse(previous.completedAt??previous.createdAt)) {
      latest.set(attempt.connectorId,attempt)
    }
  }
  return <div className="tr-workspace integration-center integration-register">
    <div className="tr-metrics int-overview" aria-label={l('Integration summary','ملخص التكامل')}>
      {counts.map(item=><button key={item.label} type="button" className="panel tr-metric"
        disabled={loading} onClick={item.open}><small>{item.label}</small><strong>{formattedNumber(item.value,locale)}</strong></button>)}
    </div>
    <MapProviderSetup url={base.replace(/\/integrations$/,'/maps')} locale={locale} configure={configure}
      branchId={branchId} canViewHistory={canHistory}/>
    {error && <p className="tr-error" role="alert">{error}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
    <section className="int-registry" ref={listing} tabIndex={-1} aria-labelledby="integration-register-title">
      <div className="int-register-heading">
        <h2 id="integration-register-title">{tab==='connectors'?l('Integration Center','مركز التكامل'):names[tab]}</h2>
        <div className="tr-actions">
          {canUseSimulator && tab!=='outbox' && <button type="button" className="secondary" disabled={loading}
            onClick={()=>{setEditor(undefined);setFocus(undefined);setPreview(undefined);setSimulatorForm(true)}}>
            {l('Run ERP simulation','تشغيل محاكاة ERP')}
          </button>}
          {tab==='connectors' ? <>
            {onAccountingMappings && <button type="button" className="secondary" onClick={onAccountingMappings}>
              {l('Accounting mappings','الربط المحاسبي')}
            </button>}
            <button type="button" className="secondary" aria-expanded={filtersOpen} aria-controls="integration-filters"
              onClick={()=>setFiltersOpen(value=>!value)}>{l('Filters','عوامل التصفية')}</button>
            <button type="button" className="secondary" disabled={loading} onClick={()=>openRegistry('outbox')}>
              {l('View workflow','عرض سير العمل')}
            </button>
            {configure && <button type="button" className="primary" disabled={loading}
              onClick={()=>{setEditor({});setFocus(undefined);setPreview(undefined)}}>{l('+ Add connector','+ إضافة موصل')}</button>}
          </> : <>
            {(Object.keys(names) as Tab[]).filter(key=>key!==tab).map(key=>
              <button key={key} type="button" className="secondary" disabled={loading} onClick={()=>openRegistry(key)}>{names[key]}</button>)}
          </>}
        </div>
      </div>
      <div className="panel int-register-table">
      {(tab!=='connectors'||filtersOpen) && <div className="int-query" id="integration-filters">
        <div className="tr-filters int-filters">
          <TextField title={l('Search','بحث')} type="search" value={query} onChange={event=>setQuery(event.target.value)}/>
          <SelectField title={l('Status','الحالة')} value={status} onChange={event=>setStatus(event.target.value)}>
            <option value="">{l('All statuses','كل الحالات')}</option>
            {stateOptions.map(value=><option key={value} value={value}>{integrationWord(value,locale)}</option>)}
          </SelectField>
          {tab==='deliveries' && <label className="int-checkbox"><input type="checkbox" checked={localOnly}
            onChange={event=>setLocalOnly(event.target.checked)}/>{l('Local previews only','المعاينات المحلية فقط')}</label>}
          <button type="button" className="secondary" disabled={loading} onClick={()=>reload(value=>value+1)}>{l('Refresh','تحديث')}</button>
        </div>
      </div>}
      {tab==='connectors' && <Table gridId="integration-connectors" labels={[l('Connector','الموصل'),l('Data domains','مجالات البيانات'),l('Latest recorded attempt','آخر محاولة مسجلة'),l('Health','الحالة'),l('Action','الإجراء')]} locale={locale}>
        {data.connectors.filter(item=>following(item.status)&&queryMatches(query,item.key,connectorLabel(item,locale),integrationWord(item.provider,locale))).map(item=>{
          const attempt=latest.get(item.id)
          return <tr key={item.id}>
            <td><b>{connectorLabel(item,locale)}</b><small>{item.key} · {integrationWord(item.provider,locale)}</small></td>
            <td>{item.domains.map(domain=>integrationWord(domain,locale)).join(' · ')}<small>{integrationWord(item.direction,locale)}</small></td>
            <td>{formatTime(attempt?.completedAt??attempt?.createdAt,locale)}
              {attempt && <small>{integrationWord(attempt.executionMode,locale)} · {integrationWord(attempt.status,locale)}</small>}
            </td>
            <td><Badge value={item.status} locale={locale} text={item.key===erpSimulatorConnectorKey && item.status==='ACTIVE'
              ? l('Simulator active','المحاكي مفعّل') : undefined}/></td>
            <td><button type="button" className="small-button int-record-action" disabled={loading}
              aria-label={l('Open connector','فتح الموصل')+' · '+connectorLabel(item,locale)}
              onClick={()=>{setFocus({kind:'connector',record:item});setEditor(undefined);setPreview(undefined)}}>
              {l('Open connector','فتح الموصل')}
            </button></td>
          </tr>
        })}
      </Table>}
      {tab==='outbox' && <Table gridId="integration-outbox" labels={[l('Event','الحدث'),l('Entity','الكيان'),l('Schema','إصدار المخطط'),l('Queued','أضيف إلى القائمة'),l('State','الحالة')]} locale={locale}>
        {data.events.filter(item=>following(item.status)&&queryMatches(query,item.eventKey,item.entityId,item.entityType)).map(item=>
          <tr key={item.id}><td><button type="button" className="text-button" aria-disabled={loading} aria-haspopup="dialog"
            onClick={()=>void inspect('event',item.id)}>{item.eventKey}</button></td>
            <td>{item.entityType}<small>{item.entityId}</small></td><td>v{item.schemaVersion}</td><td>{formatTime(item.createdAt,locale)}</td>
            <td><Badge value={item.status} locale={locale}/></td></tr>)}
      </Table>}
      {tab==='deliveries' && <Table gridId="integration-deliveries" labels={[l('Message / connector','الرسالة / الموصل'),l('Execution','التنفيذ'),l('Attempts','المحاولات'),l('Outcome','النتيجة'),l('Completed','وقت الاكتمال')]} locale={locale}>
        {data.deliveries.filter(item=>(!localOnly||item.executionMode==='LOCAL_PREVIEW')&&following(item.status)&&queryMatches(query,
          item.messageType,integrationWord(item.messageType,locale),item.connectorName,item.sourceEventId,item.invoiceReference)).map(item=>
          <tr key={item.id}><td><button type="button" className="text-button" aria-disabled={loading} aria-haspopup="dialog"
            onClick={()=>void inspect('delivery',item.id)}>{item.invoiceReference ? <bdi>{item.invoiceReference}</bdi> : integrationWord(item.messageType,locale)}</button>
            <small>{item.executionMode===erpSimulatorMode ? integrationWord(item.messageType,locale) : item.connectorName}</small></td>
            <td>{integrationWord(item.executionMode,locale)}</td><td>{formattedNumber(item.attempts,locale)}</td>
            <td><Badge value={item.status} locale={locale}/></td><td>{formatTime(item.completedAt,locale)}</td></tr>)}
      </Table>}
      </div>
    </section>
    {focus && <EntryDrawer title={focus.kind==='connector' ? connectorLabel(focus.record,locale) : focus.kind==='event'
      ? focus.record.eventKey : focus.record.delivery.executionMode===erpSimulatorMode
        ? l('ERP acknowledgement','إقرار استلام ERP') : focus.record.delivery.messageType}
      wide busy={loading} onClose={()=>setFocus(undefined)}>
      <div className="int-details">
      {error && <p className="tr-error" role="alert">{error}</p>}
      {notice && <p className="tr-success" role="status">{notice}</p>}
      {focus.kind==='connector' && <ConnectorDetail key={focus.record.id} record={focus.record} locale={locale}
        actions={<>
          <RecordHistoryButton label={l('History','السجل')} base={base} kind="CONNECTOR" id={focus.record.id} locale={locale} enabled={canHistory} title={focus.record.name} />
          {configure && focus.record.key!==erpSimulatorConnectorKey && <>
            <button type="button" className="secondary" disabled={loading} onClick={()=>setEditor({record:focus.record})}>{l('Edit metadata and mappings','تعديل البيانات والتعيينات')}</button>
            <button type="button" className="secondary" disabled={loading} onClick={()=>void toggle(focus.record)}>
              {focus.record.status==='ACTIVE'?l('Pause local previews','إيقاف المعاينات المحلية'):l('Enable local previews','تفعيل المعاينات المحلية')}
            </button>
            <button type="button" className="primary" disabled={loading}
              onClick={()=>void runLocal('/connectors/'+focus.record.id+'/test')}>{l('Test configuration locally','اختبار الإعداد محليًا')}</button>
          </>}
        </>}/>}
      {focus.kind==='event' && <Block title={l('Event envelope','بيانات الحدث')} actions={<>
        <RecordHistoryButton label={l('History','السجل')} base={base} kind="OUTBOX_EVENT" id={focus.record.id} locale={locale}
          enabled={canHistory} title={focus.record.eventKey} />
        {dispatch && <button type="button" className="primary" disabled={!previewConnectors.length||loading}
          onClick={()=>setPreview(focus.record)}>{l('Preview locally','معاينة محلية')}</button>}
      </>}>
        <Facts entries={[
          {label:l('Event ID','معرّف الحدث'),value:focus.record.id},
          {label:l('Source entity','الكيان المصدر'),value:focus.record.entityType+' · '+focus.record.entityId},
          {label:l('Schema version','إصدار المخطط'),value:'v'+focus.record.schemaVersion},
          {label:l('Status','الحالة'),value:<Badge value={focus.record.status} locale={locale}/>},
          {label:l('Queued','أضيف إلى القائمة'),value:formatTime(focus.record.createdAt,locale)},
          {label:l('Published','نُشر'),value:formatTime(focus.record.publishedAt,locale)},
        ]}/>
      </Block>}
      {focus.kind==='delivery' && <ReceiptDetail record={focus.record} locale={locale} actions={<>
        <RecordHistoryButton label={l('History','السجل')} base={base} kind="INTEGRATION_DELIVERY" id={focus.record.delivery.id} locale={locale}
          enabled={canHistory} title={focus.record.delivery.messageType + ' · ' + focus.record.delivery.connectorName} />
        {dispatch && focus.record.delivery.executionMode==='LOCAL_PREVIEW' && focus.record.delivery.status==='FAILED' &&
          <button type="button" className="primary" disabled={loading}
            onClick={()=>void runLocal('/deliveries/'+focus.record.delivery.id+'/retry')}>{l('Retry locally','إعادة المحاولة محليًا')}</button>}
        {canUseSimulator && focus.record.delivery.executionMode===erpSimulatorMode && !awaitingSimulatorRetry(focus.record.delivery) && <>
          {focus.record.automaticRetry && focus.record.delivery.status==='SUCCEEDED' &&
            <button type="button" className="secondary" disabled={loading}
              onClick={()=>void runLocal('/deliveries/'+focus.record.delivery.id+'/simulate-timeout')}>
              {l('Simulate a timeout','محاكاة انتهاء المهلة')}
            </button>}
          <button type="button" className="primary" disabled={loading}
            onClick={()=>void runLocal('/deliveries/'+focus.record.delivery.id+'/retry')}>{l('Retry simulation','إعادة تشغيل المحاكاة')}</button>
        </>}
      </>}/>}
      </div>
    </EntryDrawer>}
    {editor && <ConnectorEditor base={base} locale={locale} record={editor.record} profile={editor.profile}
      canHistory={canHistory} onSave={saved} cancel={()=>setEditor(undefined)}/>}
    {preview && <PreviewForm base={base} locale={locale} eventRecord={preview} connectors={previewConnectors}
      onSave={previewed} cancel={()=>setPreview(undefined)}/>}
    {simulatorForm && canUseSimulator && <ErpSimulatorForm base={base} locale={locale} onSave={previewed}
      cancel={()=>setSimulatorForm(false)}/>}
    {tab==='connectors' && <Block title={l('GPS and maps setup','إعداد التتبع والخرائط')}>
      <div className="int-standard-profiles">
        {standardConnectorProfiles.map(profile=>{
          const record=data.connectors.find(item=>item.key===profile.key && item.provider===profile.provider)
          const gps=profile.provider==='GPS_TELEMATICS'
          return <article className="int-standard-profile" key={profile.key}>
            <div className="int-standard-heading">
              <h3>{integrationWord(profile.provider,locale)}</h3>
              {record ? <Badge value={record.status} locale={locale}/>
                : <span>{l('Preset available','الإعداد المسبق متاح')}</span>}
            </div>
            <p>{gps
              ? l('Inbound vehicle positions, fix times, speed and odometer readings.','استقبال مواقع المركبات وأوقات تحديد الموقع والسرعة وقراءات عداد المسافة.')
              : l('Route endpoints, distances, durations and traffic-adjusted estimates.','نقاط بداية ونهاية المسار والمسافات والمدد والتقديرات حسب حركة المرور.')}</p>
            {(record || configure) && <button type="button" className="secondary" disabled={loading} onClick={()=>{
              setPreview(undefined)
              setNotice('')
              if(record) {
                setEditor(undefined)
                setFocus({kind:'connector',record})
              } else {
                setFocus(undefined)
                setEditor({profile})
              }
            }}>{record
              ? l('Open configuration','فتح الإعداد')
              : gps ? l('Prepare GPS connector','تهيئة موصل التتبع') : l('Prepare maps connector','تهيئة موصل الخرائط')}</button>}
          </article>
        })}
      </div>
      <p className="int-provider-status">{l('Provider connection pending. Use the local sample to check the field mappings before provider acceptance.',
        'اتصال المزود قيد الانتظار. استخدم العينة المحلية للتحقق من تعيينات الحقول قبل اختبار قبول المزود.')}</p>
    </Block>}
    {tab==='connectors' && <div className="int-support">
      <Block title={l('Workflow overview','نظرة عامة على سير العمل')}>
        <p>{l('Review connector mappings, queued events and delivery attempts for ERP, telematics, fuel cards, EDI and driver mobile data.',
          'راجع تعيينات الموصلات والأحداث قيد الانتظار ومحاولات الإرسال لبيانات تخطيط الموارد والتتبع وبطاقات الوقود والتبادل الإلكتروني وتطبيق السائق.')}</p>
        <div className="tr-actions">
          <button type="button" className="secondary" disabled={loading} onClick={()=>openRegistry('outbox')}>{l('View event outbox','عرض صندوق الأحداث الصادرة')}</button>
          <button type="button" className="secondary" disabled={loading} onClick={()=>openRegistry('deliveries')}>{l('View delivery attempts','عرض محاولات الإرسال')}</button>
        </div>
      </Block>
      <Block title={l('Integration review','مراجعة التكامل')} className="int-review">
        <p>{l(
          `${formattedNumber(failedEvents,locale)} failed outbox events and ${formattedNumber(failedPreviews,locale)} failed local previews.`,
          `${formattedNumber(failedEvents,locale)} حدثًا صادرًا فاشلًا و${formattedNumber(failedPreviews,locale)} معاينة محلية فاشلة.`)}</p>
        <button type="button" className="secondary" disabled={loading} onClick={review}>{l('Review','مراجعة')}</button>
        <p className="int-deferred-note">{l('Local previews validate configurations and event mappings. ERP, fuel-card, EDI and other provider connections are deferred.',
          'تتحقق المعاينات المحلية من الإعدادات وتعيينات الأحداث. اتصالات تخطيط الموارد وبطاقات الوقود والتبادل الإلكتروني وسائر المزودين مؤجلة.')}</p>
      </Block>
    </div>}
  </div>
}

function connectorLabel(record:Connector,locale:Locale) {
  return record.key===erpSimulatorConnectorKey ? integrationWord(erpSimulatorMode,locale) : record.name
}

function ConnectorDetail({record,locale,actions}:{record:Connector;locale:Locale;actions:ReactNode}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const profile=standardConnectorProfiles.find(item=>item.provider===record.provider)
  return <Block title={l('Connector details','تفاصيل الموصل')} actions={actions}>
    <Facts entries={[
      {label:l('Connector key','مفتاح الموصل'),value:record.key},
      {label:l('Provider','المزود'),value:integrationWord(record.provider,locale)},
      {label:l('Direction','الاتجاه'),value:integrationWord(record.direction,locale)},
      {label:l('State','الحالة'),value:<Badge value={record.status} locale={locale} text={record.key===erpSimulatorConnectorKey && record.status==='ACTIVE'
        ? l('Simulator active','المحاكي مفعّل') : undefined}/>},
      {label:l('Adapter version','إصدار الموائم'),value:record.adapterVersion},
      {label:l('Endpoint metadata','بيانات عنوان المزود'),value:record.endpoint},
      {label:l('Credential reference','مرجع بيانات الاعتماد'),value:record.hasSecretReference?l('Saved privately','محفوظ بشكل خاص'):l('None','لا يوجد')},
      {label:l('Data domains','مجالات البيانات'),value:record.domains.map(domain=>integrationWord(domain,locale)).join(' · ')},
    ]}/>
    {!!record.mappings.length&&<Table gridId="integration-field-mappings" labels={[l('Provider field','حقل المزود'),l('tmsOne.ai field','حقل tmsOne.ai')]} locale={locale}>
      {record.mappings.map(item=><tr key={item.target}><td><bdi>{item.source}</bdi></td><td><bdi>{item.target}</bdi></td></tr>)}
    </Table>}
    {profile && <ConnectorSampleCheck profile={profile} record={record} locale={locale}/>}
  </Block>
}

function ConnectorSampleCheck({profile,record,locale}:{profile:StandardConnectorProfile;record:Connector;locale:Locale}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [showResult,setShowResult]=useState(false)
  const checks=showResult ? validateConnectorSample(profile,record.mappings) : []
  const passed=checks.every(check=>check.valid)
  return <section className="int-sample-check">
    <div className="int-standard-heading">
      <h3>{l('Standard payload check','فحص الحمولة القياسية')}</h3>
      <button type="button" className="secondary" onClick={()=>setShowResult(show=>!show)} aria-expanded={showResult}>
        {showResult ? l('Hide sample result','إخفاء نتيجة العينة') : l('Validate sample payload','التحقق من حمولة العينة')}
      </button>
    </div>
    <p>{l('Checks these field mappings against the built-in sample. It uses no provider connection.',
      'يفحص تعيينات الحقول باستخدام العينة المضمنة دون اتصال بالمزود.')}</p>
    {showResult && <>
      <p role="status" data-sample-result={passed ? 'passed' : 'failed'}>
        <Badge value={passed ? 'SUCCEEDED' : 'FAILED'} locale={locale}/>{' '}
        {passed ? l('Standard sample matched all required fields.','طابقت العينة القياسية جميع الحقول المطلوبة.')
          : l('Review missing or invalid fields for the standard sample.','راجع الحقول الناقصة أو غير الصالحة في العينة القياسية.')}
      </p>
      <Table gridId="integration-mapping-preview" labels={[l('tmsOne.ai field','حقل tmsOne.ai'),l('Source path','مسار المصدر'),l('Sample value','قيمة العينة'),l('Result','النتيجة')]} locale={locale}>
        {checks.map(check=><tr key={check.target}>
          <td><bdi>{check.target}</bdi></td>
          <td><bdi>{check.source ?? '—'}</bdi></td>
          <td><bdi>{check.value ?? '—'}</bdi></td>
          <td><Badge value={check.valid ? 'SUCCEEDED' : 'FAILED'} locale={locale}/></td>
        </tr>)}
      </Table>
    </>}
  </section>
}

function ReceiptDetail({record,locale,actions}:{record:Receipt;locale:Locale;actions:ReactNode}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const simulator=record.delivery.executionMode===erpSimulatorMode
  const acknowledgement=record.erpAcknowledgement
  const automaticRetry=record.automaticRetry
  const invoiceReference=acknowledgement?.invoiceReference??record.delivery.invoiceReference
  return <Block title={l('Delivery details','تفاصيل الإرسال')} text={simulator
    ? l('Local simulation. Approval and payment remain manual.','محاكاة محلية. يظل الاعتماد والدفع يدويين.')
    : record.delivery.messageType+' · '+record.delivery.connectorName} actions={actions}>
    <Facts entries={[
      {label:l('Execution mode','نوع التنفيذ'),value:integrationWord(record.delivery.executionMode,locale)},
      {label:l('Outcome','النتيجة'),value:<Badge value={record.delivery.status} locale={locale}/>},
      {label:l('Created','تاريخ الإنشاء'),value:formatTime(record.delivery.createdAt,locale)},
      ...(simulator ? [
        {label:l('Invoice reference','مرجع الفاتورة'),value:invoiceReference && <bdi>{invoiceReference}</bdi>},
        ...(automaticRetry ? [
          {label:l('Automatic retries used','المحاولات التلقائية المستخدمة'),value:formattedNumber(automaticRetry.used,locale)},
          {label:l('Automatic retry limit','الحد الأقصى لإعادة المحاولات التلقائية'),value:formattedNumber(automaticRetry.limit,locale)},
          ...(record.delivery.status==='RETRY' && automaticRetry.nextAttemptAt ? [
            {label:l('Next automatic retry','إعادة المحاولة التلقائية التالية'),value:formatTime(automaticRetry.nextAttemptAt,locale)},
          ] : []),
        ] : []),
        ...(acknowledgement ? [
          {label:l('Acknowledgement ID','معرّف إقرار الاستلام'),value:<bdi dir="ltr">{acknowledgement.acknowledgementId}</bdi>},
          {label:l('Acknowledgement status','حالة إقرار الاستلام'),value:<Badge value={acknowledgement.status} locale={locale}/>},
          {label:l('Acknowledged at','وقت إقرار الاستلام'),value:formatTime(acknowledgement.acknowledgedAt,locale)},
        ] : []),
      ] : [{label:l('Source event','الحدث الأصلي'),value:record.delivery.sourceEventId}]),
    ]}/>
    {simulator && <h3>{l('Retry history','سجل إعادة المحاولة')}</h3>}
    <Table gridId="integration-delivery-attempts" locale={locale} labels={[l('Attempt','المحاولة'),l('Outcome','النتيجة'),l('Result','التفاصيل'),l('Operator','المشغّل'),l('Completed','وقت الاكتمال')]}>
      {record.attempts.map(item=><tr key={item.attemptNo}><td>{formattedNumber(item.attemptNo,locale)}</td><td><Badge value={item.outcome} locale={locale}/></td>
        <td>{integrationWord(item.summary,locale)}</td><td>{item.actor}</td><td>{formatTime(item.completedAt,locale)}</td></tr>)}
    </Table>
  </Block>
}

export function SystemHealthWorkspace({tenantId,branchId,locale}:IntegrationProps) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const [health,setHealth]=useState<Health>()
  const [error,setError]=useState('')
  const [loading,setLoading]=useState(true)
  const [rev,reload]=useState(0)
  const [platform,setPlatform]=useState(false)
  const args=tenantId&&branchId&&!platform?'?'+new URLSearchParams({tenant:tenantId,branch:branchId}).toString():''
  useEffect(()=>{
    let alive=true
    api<Health>('/api/v1/system/details'+args).then(result=>{if(alive){setHealth(result);setError('');setLoading(false)}})
      .catch(reason=>{if(alive){setError(errorText(reason,locale));setLoading(false)}})
    return ()=>{alive=false}
  },[args,locale,rev])
  const size=(value:number)=>formattedNumber(Math.round(value/(1024*1024)),locale)+' MB'
  const queue=health?.queue
  return <div className="tr-workspace integration-center">
    <Block title={l('Service diagnostics','تشخيص الخدمات')} text={health?l('Checked','تم الفحص')+' · '+formatTime(health.checkedAt,locale):undefined} actions={<>
      {tenantId&&branchId&&<label className="int-checkbox"><input type="checkbox" checked={platform} disabled={loading}
        onChange={event=>{setPlatform(event.target.checked);setLoading(true)}}/>{l('Platform-wide totals','إجماليات المنصة')}</label>}
      <button type="button" className="secondary" disabled={loading} onClick={()=>{setLoading(true);reload(value=>value+1)}}>{l('Refresh','تحديث')}</button>
    </>}>
      {error && <p className="tr-error" role="alert">{error}</p>}
      {loading && <Empty locale={locale}>{l('Checking service health…','جار فحص حالة الخدمات…')}</Empty>}
      {health && <><p><Badge value={health.status} locale={locale}/></p>
        <div className="int-health-grid">
          {health.checks.map(item=><article key={item.key} className="int-health-item">
            <b>{integrationWord(item.key,locale)}</b><Badge value={item.status} locale={locale}/>
            <p>{integrationWord(item.detail,locale)}</p>
            {item.durationMs!=null&&<small>{formattedNumber(item.durationMs,locale)} ms</small>}
          </article>)}
        </div></>}
    </Block>
    {health&&<>
      <Block title={l('Runtime','بيئة التشغيل')}>
        <Facts entries={[
          {label:l('JVM heap used','ذاكرة JVM المستخدمة'),value:size(health.jvm.heapUsedBytes)},
          {label:l('JVM heap maximum','الحد الأقصى لذاكرة JVM'),value:size(health.jvm.heapMaxBytes)},
          {label:l('Available processors','المعالجات المتاحة'),value:formattedNumber(health.jvm.processors,locale)},
          {label:l('Uptime (minutes)','مدة التشغيل (دقائق)'),value:formattedNumber(Math.floor(health.jvm.uptimeMs/60000),locale)},
        ]}/>
      </Block>
      {queue&&<Block title={l('Integration queues','قوائم التكامل')} text={scopeLabel(queue.scope,locale)}>
        <Facts entries={[
          {label:l('Outbox pending','الأحداث قيد الانتظار'),value:queue.outbox.pending},
          {label:l('Outbox published','الأحداث المنشورة'),value:queue.outbox.published},
          {label:l('Outbox failed','الأحداث الفاشلة'),value:queue.outbox.failed},
          {label:l('Provider deliveries queued','إرسالات المزود قيد الانتظار'),value:queue.deliveries.pending},
          {label:l('Provider deliveries completed','إرسالات المزود المكتملة'),value:queue.deliveries.succeeded},
          {label:l('Provider deliveries failed','إرسالات المزود الفاشلة'),value:queue.deliveries.failed},
          {label:l('Local previews succeeded','المعاينات المحلية الناجحة'),value:queue.deliveries.localSucceeded},
          {label:l('Local previews failed','المعاينات المحلية الفاشلة'),value:queue.deliveries.localFailed},
          {label:l('Last local preview','آخر معاينة محلية'),value:formatTime(queue.deliveries.lastLocalPreviewAt,locale)},
        ]}/>
      </Block>}
      <Block title={l('Workers','العمليات الخلفية')}>
        <Table gridId="integration-workers" labels={[l('Worker','العملية'),l('Status','الحالة')]} locale={locale}>
          {health.workers.map(item=><tr key={item.key}><td>{integrationWord(item.key,locale)}</td><td><Badge value={item.status} locale={locale}/></td></tr>)}
        </Table>
      </Block>
    </>}
  </div>
}

function Table({gridId,labels,locale,children}:{gridId:string;labels:string[];locale:Locale;children:ReactNode[]}) {
  if(!children.length)return <Empty locale={locale}/>
  return <div className="table-scroll"><GridTable gridId={gridId}><thead><tr>{labels.map(item=><th key={item} scope="col">{item}</th>)}</tr></thead><tbody>{children}</tbody></GridTable></div>
}

function Badge({value,locale,text}:{value:string;locale:Locale;text?:string}) {
  return <span className="tr-status int-chip" data-status={value}>{text??integrationWord(value,locale)}</span>
}
