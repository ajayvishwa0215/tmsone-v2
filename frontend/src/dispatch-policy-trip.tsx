import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { DispatchEvidenceDetails, DispatchFindings } from './dispatch-policy-findings'
import { clearanceOptions, policyLabel } from './dispatch-policy-model'
import type { Assessment, Evidence, ExceptionApproval, Review } from './dispatch-policy-model'
import { body, displayTime, errorText, formattedNumber, label, optionalNumber, optionalText, textOf } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, SelectField, TextArea, TextField, choices } from './transport-ui'
import './dispatch-policy.css'

export function TripDispatchPolicy({ base, tripId, revision, locale, mayRecordEvidence, mayApprove }: {
  base: string; tripId: string; revision: number; locale: Locale; mayRecordEvidence: boolean; mayApprove: boolean
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const path = `${base}/trips/${tripId}/dispatch-policy`
  const [data,setData] = useState<Review>()
  const [reload,setReload] = useState(0)
  const [evidence,setEvidence] = useState(false)
  const [exception,setException] = useState(false)
  const [error,setError] = useState('')
  const [notice,setNotice] = useState('')
  const current = data?.current

  useEffect(() => {
    const abort = new AbortController()
    api<Review>(path,{signal:abort.signal}).then(result=>{
      if (!abort.signal.aborted) { setData(result); setError('') }
    }).catch(failure=>{
      if (!abort.signal.aborted) setError(errorText(failure,locale))
    })
    return ()=>abort.abort()
  },[path,locale,revision,reload])

  return <Block title={l('Dispatch policy review','مراجعة سياسة الإرسال')} className="dispatch-policy tr-no-print"
    actions={current && <>
      {mayRecordEvidence && <button type="button" className="secondary" onClick={()=>setEvidence(true)}>
        {l('Record verified evidence','سجل الأدلة المتحقق منها')}
      </button>}
      {mayApprove && current.policy && current.mayApproveException && <button type="button" className="secondary" onClick={()=>setException(true)}>
        {l('Approve exception','اعتماد استثناء')}
      </button>}
    </>}>
    {error && <p className="tr-error" role="alert">{error}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
    {!data && !error && <Empty locale={locale}>{l('Loading policy decisions…','جارٍ تحميل قرارات السياسة…')}</Empty>}
    {current && <>
      <p className="tr-note">{current.policy
        ? `${l('Effective policy version','إصدار السياسة الساري')} ${formattedNumber(current.policy.version,locale)} · ${current.policy.effectiveOn}`
        : l('Standard dispatch checks apply. The branch has no effective additional policy.', 'تطبق فحوصات الإرسال الأساسية. لا توجد سياسة إضافية سارية للفرع.')}</p>
      <DispatchFindings findings={current.findings} locale={locale}/>
      {current.evidence && <DispatchEvidenceDetails evidence={current.evidence} locale={locale}/>}
      {current.exception && <ExceptionNote approval={current.exception} locale={locale}/>}
    </>}
    {data && <div className="dispatch-policy-history">
      <h3>{l('Dispatch decision history','سجل قرارات الإرسال')}</h3>
      {!data.history.length && <Empty locale={locale}>{l('No versioned dispatch attempts have been recorded.', 'لا توجد محاولات إرسال مسجلة وفق سياسة ذات إصدار.')}</Empty>}
      {data.history.map(item=><details className="tr-inset" key={item.id}>
        <summary><span className="dispatch-policy-badge" data-outcome={item.outcome}>{policyLabel(item.outcome,locale)}</span>
          {' · '}{l('Version','الإصدار')} {formattedNumber(item.version,locale)} · {displayTime(item.decidedAt,locale)} · <bdi>{item.evaluatedBy}</bdi>
        </summary>
        <DispatchFindings findings={item.findings} locale={locale}/>
        {item.evidence && <DispatchEvidenceDetails evidence={item.evidence} locale={locale}/>}
        {item.exception && <ExceptionNote approval={item.exception} locale={locale}/>}
      </details>)}
    </div>}
    {evidence && current && <EvidenceEditor path={path} locale={locale} prior={current.evidence}
      onClose={()=>setEvidence(false)} onSave={()=>{
        setEvidence(false); setNotice(l('Evidence revision accepted.', 'تم قبول مراجعة الأدلة.')); setReload(value=>value+1)
      }}/>}
    {exception && current?.policy && <ExceptionEditor path={path} locale={locale} assessment={current}
      onClose={()=>setException(false)} onSave={()=>{
        setException(false); setNotice(l('Exception approved for the current findings.', 'تم اعتماد الاستثناء للنتائج الحالية.')); setReload(value=>value+1)
      }}/>}
  </Block>
}

function ExceptionNote({ approval, locale }: { approval: ExceptionApproval; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  return <p className="tr-note"><strong>{l('Approved exception','الاستثناء المعتمد')}</strong> · <bdi>{approval.approvedBy}: {approval.reason}</bdi></p>
}

function EvidenceEditor({ path, locale, prior, onClose, onSave }: {
  path: string; locale: Locale; prior: Evidence | null; onClose: () => void; onSave: () => void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const saved = prior?.values
  const [clearance,setClearance] = useState(saved?.customsClearance ?? '')
  const [weight,setWeight] = useState(saved?.measuredWeightTonnes?.toString() ?? '')
  const [temp,setTemp] = useState(saved?.reeferTemperatureC?.toString() ?? '')
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    if (!clearance && !weight && !temp) {
      setError(l('Enter at least one verified item.', 'أدخل بنداً واحداً على الأقل تم التحقق منه.'))
      return
    }
    setBusy(true); setError('')
    try {
      await api<Evidence>(path+'/evidence',body('POST',{
        sourceReference:textOf(form,'source'),customsClearance:clearance||null,
        clearanceReference:clearance ? optionalText(form,'clearanceReference') : null,
        clearanceExpiresOn:clearance ? optionalText(form,'clearanceExpiresOn') : null,
        measuredWeightTonnes:optionalNumber(form,'weight'),reeferTemperatureC:optionalNumber(form,'temperature'),
        weightObservedAt:weight ? optionalText(form,'weightObservedAt') : null,
        temperatureObservedAt:temp ? optionalText(form,'temperatureObservedAt') : null,
      }))
      onSave()
    } catch (failure) {
      setError(errorText(failure,locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={l('Verified dispatch evidence','أدلة الإرسال المتحقق منها')}
    description={l('Enter readings and references checked against the source. Times use the branch time zone.',
      'أدخل القراءات والمراجع التي تحققت منها في المصدر. تستخدم الأوقات المنطقة الزمنية للفرع.')}
    onClose={onClose} busy={busy} wide>
    <form className="dispatch-policy-form" onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Evidence source and customs','مصدر الأدلة والجمارك')}</legend>
        <TextField title={l('Evidence source reference','مرجع مصدر الأدلة')} name="source" defaultValue={saved?.sourceReference} maxLength={240} required wide/>
        <SelectField title={l('Customs clearance result','نتيجة التخليص الجمركي')} value={clearance} onChange={event=>setClearance(event.target.value)}>
          <option value="">{l('No customs decision recorded','لم يسجل قرار جمركي')}</option>
          {choices(clearanceOptions,locale)}
        </SelectField>
        <TextField title={l('Clearance reference','مرجع التخليص')} name="clearanceReference" defaultValue={saved?.clearanceReference??''}
          maxLength={120} disabled={!clearance} required={clearance==='CLEARED'}/>
        <TextField title={l('Clearance valid through','صلاحية التخليص حتى')} name="clearanceExpiresOn" type="date"
          defaultValue={saved?.clearanceExpiresOn??''} disabled={!clearance} required={clearance==='CLEARED'}/>
      </fieldset>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Measured readings','القراءات المقاسة')}</legend>
        <TextField title={l('Measured weight (t)','الوزن المقاس (طن)')} name="weight" type="number" min=".001" max="500" step=".001"
          value={weight} onChange={event=>setWeight(event.target.value)}/>
        <TextField title={l('Weight observed at','وقت رصد الوزن')} name="weightObservedAt" type="datetime-local"
          defaultValue={saved?.weightObservedAt?.slice(0,16)??''} disabled={!weight} required={!!weight}/>
        <TextField title={l('Reefer reading (°C)','قراءة التبريد (°م)')} name="temperature" type="number" min="-100" max="80" step=".01"
          value={temp} onChange={event=>setTemp(event.target.value)}/>
        <TextField title={l('Temperature observed at','وقت رصد درجة الحرارة')} name="temperatureObservedAt" type="datetime-local"
          defaultValue={saved?.temperatureObservedAt?.slice(0,16)??''} disabled={!temp} required={!!temp}/>
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={busy}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l('Accept evidence','قبول الأدلة')}</button>
      </div>
    </form>
  </EntryDrawer>
}

function ExceptionEditor({ path,locale,assessment,onClose,onSave }: {
  path:string; locale:Locale; assessment:Assessment; onClose:()=>void; onSave:()=>void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const reason=textOf(new FormData(event.currentTarget),'reason')
    setBusy(true); setError('')
    try {
      await api<ExceptionApproval>(path+'/exception',body('POST',{
        reason,policyId:assessment.policy?.id,evidenceId:assessment.evidence?.id??null,
      }))
      onSave()
    } catch (failure) {
      setError(errorText(failure,locale))
    } finally {
      setBusy(false)
    }
  }
  return <EntryDrawer title={l('Approve policy exception','اعتماد استثناء السياسة')}
    description={l('Approval covers the current findings, evidence and trip revision for one dispatch.',
      'يغطي الاعتماد النتائج والأدلة ومراجعة الرحلة الحالية لإرسال واحد.')} onClose={onClose} busy={busy}>
    <form className="dispatch-policy-form" onSubmit={submit}>
      <TextArea title={l('Approval justification','مبرر الاعتماد')} name="reason" minLength={10} maxLength={500} rows={4} required disabled={busy}/>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={busy}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l('Approve exception','اعتماد استثناء')}</button>
      </div>
    </form>
  </EntryDrawer>
}
