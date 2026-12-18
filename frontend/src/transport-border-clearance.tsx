import { regionalDate } from './regional'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, api } from './api'
import { branchTime } from './digital-carrier-model'
import { EntryDrawer } from './entry-drawer'
import { body, choiceLabel, formatLocale, label, optionalText, textOf } from './transport-model'
import type { Locale, Trip } from './transport-model'
import { Block, Facts, TextArea, TextField } from './transport-ui'

type BorderAction = 'REGISTER' | 'HOLD' | 'RELEASE' | 'CONTINUE' | 'HANDOFF'
type BorderStatus = 'PENDING' | 'ARRIVED' | 'HELD' | 'RELEASED' | 'CONTINUED' | 'HANDED_OFF'
type BorderHistory = {
  action: BorderAction
  occurredAt: string
  originCountry?: string | null
  destinationCountry?: string | null
  brokerName?: string | null
  declarationReference?: string | null
  reason?: string | null
  releaseReference?: string | null
  releaseAuthority?: string | null
  carrierName?: string | null
  vehicleRegistration?: string | null
  handoffReference?: string | null
  sealReference?: string | null
  plannedDispatchAt?: string | null
  targetTripId?: string | null
  targetTripReference?: string | null
  vehicleCode?: string | null
  eta?: string | null
}

export type BorderCheckpoint = {
  stopId: string
  location: string
  stopStatus: string
  status: BorderStatus
  canAct: boolean
  history: BorderHistory[]
}

const statuses = [
  { value: 'PENDING', en: 'Awaiting arrival', ar: 'بانتظار الوصول' },
  { value: 'ARRIVED', en: 'Awaiting customs clearance', ar: 'بانتظار التخليص الجمركي' },
  { value: 'HELD', en: 'Customs hold', ar: 'إيقاف جمركي' },
  { value: 'RELEASED', en: 'Customs released', ar: 'أفرجت الجمارك' },
  { value: 'CONTINUED', en: 'Continued with same truck', ar: 'تمت المتابعة بالشاحنة نفسها' },
  { value: 'HANDED_OFF', en: 'Handed off to carrier', ar: 'تم تسليم العهدة إلى الناقل' },
]
const decisions: Record<BorderAction, [string, string]> = {
  REGISTER: ['Register crossing', 'تسجيل المعبر'],
  HOLD: ['Record customs hold', 'تسجيل إيقاف جمركي'],
  RELEASE: ['Record customs release', 'تسجيل الإفراج الجمركي'],
  CONTINUE: ['Continue with same truck', 'المتابعة بالشاحنة نفسها'],
  HANDOFF: ['Record carrier handoff', 'تسجيل تسليم العهدة إلى الناقل'],
}
const outcomes: Record<BorderAction, [string, string]> = {
  REGISTER: ['Crossing registered', 'تم تسجيل المعبر'],
  HOLD: ['Customs hold recorded', 'تم تسجيل الإيقاف الجمركي'],
  RELEASE: ['Customs release recorded', 'تم تسجيل الإفراج الجمركي'],
  CONTINUE: ['Crossing completed', 'تم عبور الحدود'],
  HANDOFF: ['Cargo handed off', 'تم تسليم عهدة البضاعة'],
}

function localTime(value: string, locale: Locale, timeZone: string) {
  if (!/(?:Z|[+-]\d\d:\d\d)$/i.test(value)) return value.replace('T', ' ')
  const date = new Date(value)
  return Number.isNaN(date.valueOf()) ? value : regionalDate(formatLocale(locale), {
    timeZone, dateStyle: 'medium', timeStyle: 'short',
  }).format(date)
}

function countryName(code: string, locale: Locale) {
  return new Intl.DisplayNames([locale], { type: 'region' }).of(code) ?? code
}

function BorderEditor({ endpoint, locale, decision, checkpoint, trip, timeZone, countryCode, onClose, onSaved, onReload }: {
  endpoint: string; locale: Locale; decision: BorderAction; checkpoint: BorderCheckpoint
  trip: Trip; timeZone: string; countryCode?: string; onClose: () => void; onSaved: () => void; onReload: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [requestKey] = useState(() => crypto.randomUUID())
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const command = { action: decision, requestKey }
    const eta = optionalText(form, 'eta')
    const reason = textOf(form, 'reason')
    const originCountry = textOf(form, 'originCountry').toUpperCase()
    const destinationCountry = textOf(form, 'destinationCountry').toUpperCase()
    const requests = {
      REGISTER: { originCountry, destinationCountry, brokerName: optionalText(form, 'brokerName'),
        declarationReference: optionalText(form, 'declarationReference') },
      HOLD: { reason, eta },
      RELEASE: { releaseReference: textOf(form, 'releaseReference'), releaseAuthority: textOf(form, 'releaseAuthority'), eta },
      CONTINUE: {},
      HANDOFF: { carrierName: textOf(form, 'carrierName'), vehicleRegistration: textOf(form, 'vehicleRegistration'),
        handoffReference: textOf(form, 'handoffReference'), reason, sealReference: optionalText(form, 'sealReference'),
        plannedDispatchAt: textOf(form, 'plannedDispatchAt') },
    }
    if (decision === 'REGISTER' && originCountry === destinationCountry) {
      setError(l('Choose different origin and destination countries.', 'اختر بلدَي منشأ ووجهة مختلفين.'))
      return
    }
    setBusy(true)
    setError('')
    try {
      await api<BorderCheckpoint>(`${endpoint}/${checkpoint.stopId}/actions`, body('POST', { ...command, ...requests[decision] }))
      onSaved()
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 409) {
        setError(l('This action is unavailable in the current trip state. Refresh the crossing and review the recorded decisions.',
          'هذا الإجراء غير متاح في حالة الرحلة الحالية. حدّث المعبر وراجع القرارات المسجلة.'))
        onReload()
      } else if (failure instanceof ApiError && failure.status === 400) {
        setError(l('Check the required evidence and make sure any scheduled time is current or in the future.',
          'تحقق من البيانات المطلوبة ومن أن أي موعد مجدول هو الوقت الحالي أو في المستقبل.'))
      } else {
        setError(l('Could not save the border decision. Please try again.', 'تعذر حفظ قرار المعبر. يرجى المحاولة مرة أخرى.'))
      }
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={l(...decisions[decision])} description={`${trip.reference} · ${checkpoint.location}`} onClose={onClose} busy={busy}
    className="tr-border-editor">
    <form className="tr-no-print" onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Crossing details', 'تفاصيل المعبر')}</legend>
        {decision === 'REGISTER' && <>
          <TextField title={l('Origin country code', 'رمز بلد المنشأ')} name="originCountry" list="border-country-codes"
            defaultValue={countryCode} autoCapitalize="characters" maxLength={2} pattern="[A-Za-z]{2}" required />
          <TextField title={l('Destination country code', 'رمز بلد الوجهة')} name="destinationCountry" list="border-country-codes"
            autoCapitalize="characters" maxLength={2} pattern="[A-Za-z]{2}" required />
          <datalist id="border-country-codes">
            {['AE', 'SA', 'KE', 'TZ'].map(code => <option key={code} value={code}>{countryName(code, locale)}</option>)}
          </datalist>
          <TextField title={l('Customs broker', 'المخلص الجمركي')} name="brokerName" maxLength={180} />
          <TextField title={l('Declaration reference', 'مرجع البيان الجمركي')} name="declarationReference" maxLength={120} />
        </>}
        {(decision === 'HOLD' || decision === 'HANDOFF') && <TextArea required name="reason" maxLength={2000}
          title={decision === 'HOLD' ? l('Hold reason', 'سبب الإيقاف') : l('Handoff notes and cargo condition', 'ملاحظات تسليم العهدة وحالة البضاعة')} />}
        {decision === 'RELEASE' && <>
          <p className="tr-note tr-wide">{l('Enter the release confirmed by the authority or broker.', 'أدخل الإفراج المؤكد من الجهة المختصة أو المخلص الجمركي.')}</p>
          <TextField title={l('Release reference', 'مرجع الإفراج')} name="releaseReference" maxLength={120} required />
          <TextField title={l('Release authority or broker', 'جهة الإفراج أو المخلص الجمركي')} name="releaseAuthority" maxLength={180} required />
        </>}
        {(decision === 'HOLD' || decision === 'RELEASE') && <TextField
          title={`${l('Revised delivery ETA', 'موعد التسليم المتوقع بعد التحديث')} (${timeZone})`} name="eta" type="datetime-local" />}
        {decision === 'CONTINUE' && <p className="tr-note tr-wide">
          {l('Confirm the original vehicle is continuing. This completes the checkpoint on this trip.', 'أكد استمرار المركبة الأصلية. سيُكمل هذا المعبر في الرحلة الحالية.')}
          {trip.vehicleName && <> · <bdi>{trip.vehicleName}</bdi></>}
        </p>}
        {decision === 'HANDOFF' && <>
          <p className="tr-note tr-wide">{l('This records custody and creates a linked trip draft for onward dispatch.',
            'يسجّل هذا نقل العهدة وينشئ مسودة رحلة مرتبطة للإرسال إلى الوجهة التالية.')}</p>
          <TextField title={l('Receiving carrier', 'الناقل المستلم')} name="carrierName" maxLength={180} required />
          <TextField title={l('Vehicle registration', 'رقم تسجيل المركبة')} name="vehicleRegistration" maxLength={40} required />
          <TextField title={l('Handoff reference', 'مرجع تسليم العهدة')} name="handoffReference" maxLength={120} required />
          <TextField title={l('Seal reference', 'مرجع الختم')} name="sealReference" maxLength={120} />
          <TextField title={`${l('Onward dispatch', 'موعد إرسال الرحلة التالية')} (${timeZone})`} name="plannedDispatchAt"
            type="datetime-local" defaultValue={branchTime(timeZone, 60)} required />
        </>}
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions tr-submit entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l(...decisions[decision])}</button>
      </div>
    </form>
  </EntryDrawer>
}

export function BorderClearance({ endpoint, locale, trip, timeZone, countryCode, checkpoints, loading, failure, canDispatch, refresh, onOpenTrip }: {
  endpoint: string; locale: Locale; trip: Trip; timeZone: string; countryCode?: string
  checkpoints?: BorderCheckpoint[]; loading: boolean; failure: unknown; canDispatch: boolean; refresh: () => void; onOpenTrip: (id: string) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [editing, setEditing] = useState<{ checkpoint: BorderCheckpoint; decision: BorderAction }>()
  const [notice, setNotice] = useState<BorderAction>()
  const handoffSupported = trip.orderIds.length === 1 && !trip.loadId &&
    trip.stops.map(stop => stop.type).join(',') === 'PICKUP,BORDER_CHECKPOINT,DELIVERY'

  function available(checkpoint: BorderCheckpoint): BorderAction[] {
    if (!canDispatch || !checkpoint.canAct) return []
    switch (checkpoint.status) {
      case 'ARRIVED': return checkpoint.history.some(entry => entry.action === 'REGISTER') ? ['HOLD', 'RELEASE'] : ['REGISTER', 'HOLD', 'RELEASE']
      case 'HELD': return ['RELEASE']
      case 'RELEASED': return handoffSupported ? ['CONTINUE', 'HANDOFF'] : ['CONTINUE']
      default: return []
    }
  }

  return <Block title={l('Border clearance', 'التخليص الحدودي')} className="tr-border-clearance">
    {!!failure && <div className="tr-actions"><p className="tr-error" role="alert">
      {l('Could not load the border checkpoints.', 'تعذر تحميل نقاط العبور الحدودية.')}</p>
      <button className="small-button tr-no-print" type="button" onClick={refresh}>{l('Retry', 'إعادة المحاولة')}</button></div>}
    {loading && !checkpoints && <p className="tr-note" role="status">{l('Loading border checkpoints…', 'جارٍ تحميل نقاط العبور الحدودية…')}</p>}
    {notice && <p className="tr-success" role="status">{l(...outcomes[notice])}</p>}
    <ol className="tr-linked">
      {checkpoints?.map(checkpoint => {
        const hold = checkpoint.status === 'HELD' ? checkpoint.history.find(entry => entry.action === 'HOLD') : undefined
        const release = checkpoint.history.find(entry => entry.action === 'RELEASE')
        const onward = checkpoint.history.find(entry => entry.action === 'HANDOFF')
        const onwardId = onward?.targetTripId
        return <li key={checkpoint.stopId} className="tr-stop-summary tr-border-checkpoint" data-border-checkpoint={checkpoint.stopId}
          data-border-status={checkpoint.status}>
        <div>
          <bdi><b>{checkpoint.location}</b></bdi>
          <span className="tr-status tr-border-status" data-status={checkpoint.status}>{choiceLabel(statuses, checkpoint.status, locale)}</span>
          {checkpoint.stopStatus === 'PENDING' && canDispatch && <p>{l('Record arrival at the checkpoint in the leg sequence to start clearance.',
            'سجّل الوصول إلى المعبر في تسلسل المحطات لبدء التخليص.')}</p>}
          {hold?.reason && <p className="tr-border-hold" dir="auto">{hold.reason}</p>}
          {release?.releaseReference && <p className="tr-secondary">
            {l('Release reference', 'مرجع الإفراج')} · <bdi>{release.releaseReference}</bdi>
          </p>}
          {!!checkpoint.history.length && <details className="tr-border-history">
            <summary>{l('Clearance history', 'سجل التخليص')}</summary>
            <ol className="tr-timeline">
              {checkpoint.history.map(entry => <li key={entry.action + entry.occurredAt}>
                <b>{l(...outcomes[entry.action])}</b>
                <time dateTime={entry.occurredAt} className="tr-secondary">{localTime(entry.occurredAt, locale, timeZone)}</time>
                {entry.reason && <p dir="auto">{entry.reason}</p>}
                <Facts entries={[
                  ...(entry.originCountry && entry.destinationCountry ? [{ label: l('Corridor', 'مسار العبور'),
                    value: <><bdi>{countryName(entry.originCountry, locale)}</bdi> {l('→', '←')} <bdi>{countryName(entry.destinationCountry, locale)}</bdi></> }] : []),
                  ...([
                    [l('Customs broker', 'المخلص الجمركي'), entry.brokerName],
                    [l('Declaration reference', 'مرجع البيان الجمركي'), entry.declarationReference],
                    [l('Release reference', 'مرجع الإفراج'), entry.releaseReference],
                    [l('Release authority or broker', 'جهة الإفراج أو المخلص الجمركي'), entry.releaseAuthority],
                    [l('Receiving carrier', 'الناقل المستلم'), entry.carrierName],
                    [l('Vehicle registration', 'رقم تسجيل المركبة'), entry.vehicleRegistration],
                    [l('Handoff reference', 'مرجع تسليم العهدة'), entry.handoffReference],
                    [l('Seal reference', 'مرجع الختم'), entry.sealReference],
                    [l('Continuing vehicle', 'المركبة المتابعة'), entry.vehicleCode],
                    [l('Revised delivery ETA', 'موعد التسليم المتوقع بعد التحديث'), entry.eta && localTime(entry.eta, locale, timeZone)],
                    [l('Onward dispatch', 'موعد إرسال الرحلة التالية'), entry.plannedDispatchAt && localTime(entry.plannedDispatchAt, locale, timeZone)],
                  ] as const).filter(([, value]) => value != null).map(([field, value]) => ({ label: field, value: <bdi>{value}</bdi> })),
                ]} />
              </li>)}
            </ol>
          </details>}
        </div>
        <div className="tr-actions tr-no-print">
          {available(checkpoint).map(decision => <button type="button" key={decision} disabled={loading}
            className={decision === 'RELEASE' || decision === 'CONTINUE' ? 'primary' : 'secondary'}
            data-border-action={decision} onClick={() => setEditing({ checkpoint, decision })}>{l(...decisions[decision])}</button>)}
          {onwardId && <button type="button" className="secondary"
            onClick={() => onOpenTrip(onwardId)}>{l('Open onward trip', 'فتح الرحلة التالية')} · <bdi>{onward.targetTripReference}</bdi></button>}
        </div>
      </li>})}
    </ol>
    {editing && <BorderEditor endpoint={endpoint} locale={locale} trip={trip} timeZone={timeZone} countryCode={countryCode}
      {...editing} onClose={() => setEditing(undefined)} onReload={refresh} onSaved={() => {
        setNotice(editing.decision)
        setEditing(undefined)
        refresh()
      }} />}
  </Block>
}
