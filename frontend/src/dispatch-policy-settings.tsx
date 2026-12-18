import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { body, choiceLabel, displayTime, errorText, formattedNumber, label, textOf } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, SelectField, TextArea, TextField, choices } from './transport-ui'
import { DispatchEvidenceDetails, DispatchFindings } from './dispatch-policy-findings'
import { customsScopes, initialRules, modes, policyLabel } from './dispatch-policy-model'
import type { Assessment, Mode, Policy, Registry, Rules } from './dispatch-policy-model'
import './dispatch-policy.css'

export function DispatchPolicySettings({ base, locale, canConfigure, canViewHistory, timeZone }: {
  base: string; locale: Locale; canConfigure: boolean; canViewHistory: boolean; timeZone: string
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [data,setData] = useState<Registry>()
  const [selected,setSelected] = useState('')
  const [tripId,setTripId] = useState('')
  const [preview,setPreview] = useState<Assessment>()
  const [create,setCreate] = useState(false)
  const [revision,setRevision] = useState(0)
  const [busy,setBusy] = useState(false)
  const [notice,setNotice] = useState('')
  const [error,setError] = useState('')
  const path = `${base}/dispatch-policies`
  const version = data?.versions.find(item => item.id===selected) ?? data?.active ?? data?.versions[0]

  useEffect(() => {
    const abort = new AbortController()
    api<Registry>(path,{signal:abort.signal}).then(result => {
      if (!abort.signal.aborted) setData(result)
    }).catch(failure => {
      if (!abort.signal.aborted) setError(errorText(failure,locale))
    })
    return () => abort.abort()
  },[path,locale,revision])

  async function previewTrip(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!version || !tripId || busy) return
    setPreview(undefined); setError(''); setNotice(''); setBusy(true)
    try {
      setPreview(await api<Assessment>(`${path}/${version.id}/preview/${tripId}`))
    } catch (failure) {
      setError(errorText(failure,locale))
    } finally {
      setBusy(false)
    }
  }

  async function publish() {
    if (!version || busy) return
    setError(''); setNotice(''); setBusy(true)
    try {
      await api<Policy>(`${path}/${version.id}/publish`,{method:'POST'})
      setRevision(value=>value+1)
      setPreview(undefined)
      setNotice(l('Policy version published.', 'تم نشر إصدار السياسة.'))
    } catch (failure) {
      setError(errorText(failure,locale))
    } finally {
      setBusy(false)
    }
  }

  return <Block title={l('Versioned dispatch rules','قواعد الإرسال ذات الإصدارات')} className="dispatch-policy"
    text={l('Publish dated rules for this branch. Standard trip readiness checks always apply.', 'انشر قواعد مؤرخة لهذا الفرع. تُطبق فحوصات جاهزية الرحلات الأساسية دائماً.')}
    actions={canConfigure && <button type="button" className="primary" disabled={!data||busy} onClick={()=>setCreate(true)}>
      {l('New policy version','إصدار سياسة جديد')}
    </button>}>
    {error && <p role="alert" className="tr-error">{error}</p>}
    {notice && <p role="status" className="tr-success">{notice}</p>}
    {!data ? <Empty locale={locale}>{l('Loading dispatch policies…','جارٍ تحميل سياسات الإرسال…')}</Empty> : <>
      <Facts entries={[
        { label:l('Effective today','الساري اليوم'), value:data.active
          ? `${l('Version','الإصدار')} ${formattedNumber(data.active.version,locale)} · ${data.active.effectiveOn}`
          : l('Standard dispatch checks','فحوصات الإرسال الأساسية') },
        { label:l('Publishing approval','اعتماد النشر'), value:data.independentApproval
          ? l('Separate approver','معتمد مستقل') : l('Branch policy manager','مدير السياسة في الفرع') },
      ]}/>
      {version && <div className="tr-stack">
        <div className="tr-filters">
          <SelectField title={l('Policy version','إصدار السياسة')} value={version.id} disabled={busy} onChange={event=>{
            setSelected(event.target.value); setPreview(undefined); setError(''); setNotice('')
          }}>
            {data.versions.map(item=><option key={item.id} value={item.id}>
              {l('Version','الإصدار')} {formattedNumber(item.version,locale)} · {item.effectiveOn} · {item.publishedAt ? l('Published','منشور') : l('Draft','مسودة')}
            </option>)}
          </SelectField>
          <RecordHistoryButton base={base} kind="DISPATCH_POLICY" id={version.id} locale={locale}
            label={l('Policy history','سجل السياسة')} enabled={canViewHistory} timeZone={timeZone}
            title={l('Dispatch policy version','إصدار سياسة الإرسال')+' '+formattedNumber(version.version,locale)}/>
          {canConfigure && !version.publishedAt && <button type="button" className="secondary" disabled={busy} onClick={()=>void publish()}>
            {l('Approve and publish','اعتماد ونشر')}
          </button>}
        </div>
        <PolicySummary version={version} locale={locale}/>
        {data.trips.length>0 && <form onSubmit={previewTrip} className="tr-filters">
          <SelectField searchable={locale} title={l('Trip to test','الرحلة للاختبار')} value={tripId} disabled={busy} onChange={event=>{
            setTripId(event.target.value); setPreview(undefined)
          }}>
            <option value="">{l('Choose a draft or planned trip','اختر رحلة مسودة أو مخططة')}</option>
            {data.trips.map(item=><option key={item.id} value={item.id}>{item.reference}</option>)}
          </SelectField>
          <button className="secondary" type="submit" disabled={busy||!tripId}>
            {l('Test this version','اختبر هذا الإصدار')}
          </button>
        </form>}
        {preview && <section aria-label={l('Policy test results','نتائج اختبار السياسة')}>
          <p className="tr-note">{l('Simulation only. Uses current trip evidence.','محاكاة فقط تستخدم أدلة الرحلة الحالية.')}</p>
          <DispatchFindings findings={preview.findings} locale={locale}/>
          {preview.evidence && <DispatchEvidenceDetails evidence={preview.evidence} locale={locale}/>}
        </section>}
      </div>}
      {!version && <Empty locale={locale}>{l('The branch has no saved dispatch policy versions.','لا توجد إصدارات محفوظة لسياسة الإرسال في هذا الفرع.')}</Empty>}
      {create && <PolicyDraft path={path} locale={locale} businessDate={data.businessDate} copy={version?.rules}
        onClose={()=>setCreate(false)} onSave={saved=>{
          setData({...data,versions:[saved,...data.versions]})
          setSelected(saved.id); setCreate(false); setPreview(undefined); setError('')
          setNotice(l('Policy draft created.', 'تم إنشاء مسودة السياسة.'))
        }}/>}
    </>}
  </Block>
}

function PolicySummary({ version, locale }: { version: Policy; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const rules = version.rules
  const mode = (value: Mode) => choiceLabel(modes,value,locale)
  const n = (value: number | null) => formattedNumber(value,locale)
  return <div className="tr-inset">
    <p><span className="dispatch-policy-badge">{version.publishedAt ? l('Published','منشور') : l('Draft','مسودة')}</span> · <bdi>{version.changeReason}</bdi></p>
    <Facts entries={[
      { label:l('Author','المؤلف'), value:<><bdi>{version.author}</bdi> · {displayTime(version.createdAt,locale)}</> },
      { label:l('Published by','نشره'), value:version.publishedAt && <><bdi>{version.approver}</bdi> · {displayTime(version.publishedAt,locale)}</> },
      { label:policyLabel('CUSTOMS',locale), value:[mode(rules.customsMode),rules.customsMode!=='OFF' && choiceLabel(customsScopes,rules.customsScope,locale)].filter(Boolean).join(' · ') },
      { label:policyLabel('WEIGHT',locale), value:[mode(rules.weightMode),rules.weightMode!=='OFF' && `${n(rules.maxWeightTonnes)} ${l('t','طن')}`,
        rules.weightMode!=='OFF' && rules.weightReadingRequired && l('Measured reading required','القراءة المقاسة مطلوبة')].filter(Boolean).join(' · ') },
      { label:policyLabel('REEFER',locale), value:[mode(rules.reeferMode),rules.reeferMode!=='OFF' && `${n(rules.minTempC)} – ${n(rules.maxTempC)} °C`].filter(Boolean).join(' · ') },
      { label:policyLabel('CREDENTIAL_BUFFER',locale), value:[mode(rules.readinessMode),rules.readinessMode!=='OFF' && `${n(rules.minimumValidityDays)} ${l('days','أيام')}`].filter(Boolean).join(' · ') },
    ]}/>
  </div>
}

function PolicyDraft({ path, locale, businessDate, copy, onClose, onSave }: {
  path:string; locale:Locale; businessDate:string; copy?:Rules; onClose:()=>void; onSave:(policy:Policy)=>void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [rules,setRules] = useState<Rules>(copy ?? initialRules)
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  function update<K extends keyof Rules>(key: K, value: Rules[K]) {
    setRules(current=>({...current,[key]:value}))
  }
  function modeField(key: 'customsMode'|'weightMode'|'reeferMode'|'readinessMode', title: string) {
    return <SelectField title={title} value={rules[key]} onChange={event=>update(key,event.target.value as Mode)}>{choices(modes,locale)}</SelectField>
  }
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    if (rules.reeferMode!=='OFF' && rules.minTempC!=null && rules.maxTempC!=null && rules.minTempC>rules.maxTempC) {
      setError(l('Set the minimum temperature at or below the maximum.', 'اضبط درجة الحرارة الدنيا بحيث لا تتجاوز الحد الأقصى.'))
      return
    }
    setBusy(true); setError('')
    try {
      onSave(await api<Policy>(path,body('POST',{
        effectiveOn:textOf(form,'effectiveOn'),changeReason:textOf(form,'changeReason'),
        rules:{...rules,weightException:rules.weightMode==='BLOCK'&&rules.weightException,
          reeferException:rules.reeferMode==='BLOCK'&&rules.reeferException},
      })))
    } catch (failure) {
      setError(errorText(failure,locale))
    } finally {
      setBusy(false)
    }
  }
  return <EntryDrawer title={l('New dispatch policy version','إصدار جديد لسياسة الإرسال')} onClose={onClose} busy={busy} wide>
    <form className="dispatch-policy-form" onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Effective date and reason','تاريخ السريان والسبب')}</legend>
        <TextField title={l('Effective on','يسري اعتباراً من')} type="date" name="effectiveOn" defaultValue={businessDate} min={businessDate} required/>
        <TextArea title={l('Change reason','سبب التغيير')} name="changeReason" maxLength={500} rows={2} required/>
      </fieldset>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{policyLabel('CUSTOMS',locale)}</legend>
        {modeField('customsMode',l('Customs rule','القاعدة الجمركية'))}
        <SelectField title={l('Trip scope','نطاق الرحلات')} disabled={rules.customsMode==='OFF'} value={rules.customsScope}
          onChange={event=>update('customsScope',event.target.value as Rules['customsScope'])}>{choices(customsScopes,locale)}</SelectField>
      </fieldset>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{policyLabel('WEIGHT',locale)}</legend>
        {modeField('weightMode',l('Weight rule','قاعدة الوزن'))}
        <TextField title={l('Weight ceiling (t)','حد الوزن (طن)')} type="number" min=".001" max="500" step=".001"
          required={rules.weightMode!=='OFF'} disabled={rules.weightMode==='OFF'} value={rules.maxWeightTonnes??''}
          onChange={event=>update('maxWeightTonnes',event.target.value ? Number(event.target.value) : null)}/>
        <label className="tr-check"><input type="checkbox" checked={rules.weightReadingRequired} disabled={rules.weightMode==='OFF'}
          onChange={event=>update('weightReadingRequired',event.target.checked)}/>{l('Require a measured weight','اشترط الوزن المقاس')}</label>
        <label className="tr-check"><input type="checkbox" checked={rules.weightMode==='BLOCK'&&rules.weightException} disabled={rules.weightMode!=='BLOCK'}
          onChange={event=>update('weightException',event.target.checked)}/>{l('Allow policy weight exception','السماح باستثناء حد وزن السياسة')}</label>
      </fieldset>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{policyLabel('REEFER',locale)}</legend>
        {modeField('reeferMode',l('Temperature rule','قاعدة درجة الحرارة'))}
        <TextField title={l('Minimum (°C)','الحد الأدنى (°م)')} type="number" min="-100" max="80" step=".01"
          required={rules.reeferMode!=='OFF'} disabled={rules.reeferMode==='OFF'} value={rules.minTempC??''}
          onChange={event=>update('minTempC',event.target.value ? Number(event.target.value) : null)}/>
        <TextField title={l('Maximum (°C)','الحد الأقصى (°م)')} type="number" min="-100" max="80" step=".01"
          required={rules.reeferMode!=='OFF'} disabled={rules.reeferMode==='OFF'} value={rules.maxTempC??''}
          onChange={event=>update('maxTempC',event.target.value ? Number(event.target.value) : null)}/>
        <label className="tr-check"><input type="checkbox" checked={rules.reeferMode==='BLOCK'&&rules.reeferException} disabled={rules.reeferMode!=='BLOCK'}
          onChange={event=>update('reeferException',event.target.checked)}/>{l('Allow policy reefer exception','السماح باستثناء قاعدة التبريد')}</label>
        <TextField title={l('Maximum reading age (minutes)','أقصى عمر للقراءة (دقائق)')} type="number" min="1" max="1440" step="1"
          required value={rules.evidenceMaxAgeMinutes||''} onChange={event=>update('evidenceMaxAgeMinutes',Number(event.target.value))}/>
      </fieldset>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{policyLabel('CREDENTIAL_BUFFER',locale)}</legend>
        {modeField('readinessMode',l('Credential validity rule','قاعدة صلاحية الاعتمادات'))}
        <TextField title={l('Days of remaining validity','أيام الصلاحية المتبقية')} type="number" min="1" max="90" step="1"
          required value={rules.minimumValidityDays||''} onChange={event=>update('minimumValidityDays',Number(event.target.value))}/>
      </fieldset>
      {error && <p role="alert" className="tr-error">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={onClose}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l('Save policy draft','حفظ مسودة السياسة')}</button>
      </div>
    </form>
  </EntryDrawer>
}
