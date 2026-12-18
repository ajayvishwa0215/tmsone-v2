import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { body, displayTime, errorText, label, money, textOf } from './transport-model'
import type { Locale, Lookups, Trip } from './transport-model'
import { Block, Facts, SelectField, TextArea, TextField } from './transport-ui'

type Decision = 'APPROVE' | 'REJECT' | 'WITHDRAW'
type Recovery = {
  id: string; status: 'PENDING' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN'; carrierName: string; tenderReference: string
  vehicle: string; driver: string; handoffLocation: string; releaseReference: string; reason: string
  awardAmount: number; carrierPayable: number; currency: string; financialNote: string
  submittedBy: string; createdAt: string; reviewer?: string; decidedAt?: string; decisionNote?: string
  mayApprove: boolean; mayReject: boolean; mayWithdraw: boolean
}

export function CarrierRecoveryDrawer({ trip, base, locale, lookups, onClose, refresh }: {
  trip: Trip; base: string; locale: Locale; lookups: Lookups; onClose: () => void; refresh: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const path = `${base}/trips/${trip.id}/carrier-recoveries`
  const [records, setRecords] = useState<Recovery[] | null>(null)
  const [requestKey, setRequestKey] = useState(() => crypto.randomUUID())
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [selected, setSelected] = useState<{ record: Recovery; action: Decision } | null>(null)
  const canRequest = trip.carrierAwardId && trip.vehicleId && trip.driverId &&
    ['DISPATCHED', 'IN_TRANSIT', 'DELAYED'].includes(trip.status) && records && !records.some(record => record.status === 'PENDING')

  useEffect(() => {
    const controller = new AbortController()
    api<Recovery[]>(path, { signal: controller.signal }).then(setRecords).catch(failure => {
      if (!controller.signal.aborted) setError(errorText(failure, locale))
    })
    return () => controller.abort()
  }, [path, locale])

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    setNotice('')
    try {
      if (selected) {
        await api(`${path}/${selected.record.id}/actions`, body('POST', { action: selected.action, note: textOf(form, 'note') }))
        setNotice(l('Recovery decision recorded.', 'تم تسجيل قرار الاسترداد.'))
        setSelected(null)
      } else {
        await api(path, body('POST', {
          requestKey, expectedAwardId: trip.carrierAwardId, expectedVehicleId: trip.vehicleId, expectedDriverId: trip.driverId,
          vehicleId: textOf(form, 'vehicleId'), driverId: textOf(form, 'driverId'), handoffLocation: textOf(form, 'handoffLocation'),
          releaseReference: textOf(form, 'releaseReference'), reason: textOf(form, 'reason'),
          carrierPayable: Number(textOf(form, 'carrierPayable')), financialNote: textOf(form, 'financialNote'),
          safetyConfirmed: form.has('safetyConfirmed'),
        }))
        setRequestKey(crypto.randomUUID())
        setNotice(l('Recovery submitted for independent review.', 'أُرسل طلب الاسترداد للمراجعة المستقلة.'))
      }
      setRecords(await api<Recovery[]>(path))
      refresh()
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  function decisionLabel(action: Decision) {
    switch (action) {
      case 'APPROVE': return l('Approve takeover', 'اعتمد الاستلام')
      case 'REJECT': return l('Reject request', 'ارفض الطلب')
      case 'WITHDRAW': return l('Withdraw request', 'اسحب الطلب')
    }
  }

  const statusLabels = {
    PENDING: l('Pending review', 'بانتظار المراجعة'), APPROVED: l('Approved', 'معتمد'),
    REJECTED: l('Rejected', 'مرفوض'), WITHDRAWN: l('Withdrawn', 'مسحوب'),
  }

  return <EntryDrawer title={l('Awarded carrier recovery', 'استرداد الرحلة من الناقل')} description={trip.reference} onClose={onClose} wide busy={busy}>
    {records === null && !error && <p role="status">{l('Loading recovery records…', 'جارٍ تحميل سجلات الاسترداد…')}</p>}
    {records?.map(record => <Block key={record.id} title={`${record.carrierName} · ${statusLabels[record.status]}`} actions={<div className="tr-actions">
      {record.mayApprove && <button className="primary" type="button" disabled={busy}
        onClick={() => setSelected({ record, action: 'APPROVE' })}>{decisionLabel('APPROVE')}</button>}
      {record.mayReject && <button className="secondary" type="button" disabled={busy}
        onClick={() => setSelected({ record, action: 'REJECT' })}>{decisionLabel('REJECT')}</button>}
      {record.mayWithdraw && <button className="secondary" type="button" disabled={busy}
        onClick={() => setSelected({ record, action: 'WITHDRAW' })}>{decisionLabel('WITHDRAW')}</button>}
    </div>}>
      <Facts entries={[
        { label: l('Tender', 'المناقصة'), value: record.tenderReference },
        { label: l('Replacement vehicle and driver', 'المركبة والسائق البديلان'), value: `${record.vehicle} · ${record.driver}` },
        { label: l('Custody transfer', 'نقل العهدة'), value: `${record.handoffLocation} · ${record.releaseReference}` },
        { label: l('Award amount', 'قيمة الترسية'), value: money(record.awardAmount, locale, record.currency) },
        { label: l('Carrier payable', 'المستحق للناقل'), value: money(record.carrierPayable, locale, record.currency) },
        { label: l('Reason', 'السبب'), value: record.reason },
        { label: l('Payable basis or waiver', 'أساس الاستحقاق أو التنازل'), value: record.financialNote },
        { label: l('Requested by', 'مقدم الطلب'), value: `${record.submittedBy} · ${displayTime(record.createdAt, locale)}` },
        { label: l('Decision', 'القرار'), value: record.reviewer
          ? `${record.reviewer} · ${displayTime(record.decidedAt, locale)} · ${record.decisionNote}` : undefined },
      ]} />
    </Block>)}
    {selected ? <form onSubmit={submit} key={selected.action + selected.record.id}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{decisionLabel(selected.action)}</legend>
        <TextArea title={l('Decision reason', 'سبب القرار')} name="note" maxLength={2000} required />
      </fieldset>
      <div className="entry-actions tr-actions">
        <button type="button" className="secondary" disabled={busy} onClick={() => setSelected(null)}>{l('Back', 'رجوع')}</button>
        <button type="submit" className="primary" disabled={busy}>{decisionLabel(selected.action)}</button>
      </div>
    </form> : canRequest && <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Request company fleet takeover', 'اطلب استلام الرحلة بأسطول الشركة')}</legend>
        <SelectField searchable={locale} title={l('Owned or leased vehicle', 'مركبة مملوكة أو مستأجرة')} name="vehicleId" required defaultValue="">
          <option value="" disabled>{l('Select vehicle', 'اختر مركبة')}</option>
          {lookups.vehicles.filter(item => ['OWNED', 'LEASED'].includes(item.ownership ?? '') &&
            (item.availability === 'AVAILABLE' || item.id === trip.vehicleId))
            .map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
        </SelectField>
        <SelectField searchable={locale} title={l('Primary driver', 'السائق الرئيسي')} name="driverId" required defaultValue="">
          <option value="" disabled>{l('Select driver', 'اختر سائقاً')}</option>
          {lookups.drivers.filter(item => (item.availability === 'AVAILABLE' || item.id === trip.driverId) && item.id !== trip.helperId)
            .map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
        </SelectField>
        <TextField title={l('Cargo handoff location', 'موقع نقل عهدة البضاعة')} name="handoffLocation" maxLength={240} required />
        <TextField title={l('Agreed release reference', 'مرجع الإفراج المتفق عليه')} name="releaseReference" maxLength={120} required />
        <TextArea title={l('Reason and cargo custody details', 'السبب وتفاصيل عهدة البضاعة')} name="reason" maxLength={2000} required />
        <TextField title={l('Agreed carrier payable', 'المبلغ المستحق للناقل')} name="carrierPayable" type="number" min="0" step="0.01" required />
        <TextArea title={l('Payable basis or waiver', 'أساس الاستحقاق أو التنازل')} name="financialNote" maxLength={2000} required />
        <p className="tr-wide tr-note">{l('A positive payable requires financial approval and a later settlement.', 'يتطلب المبلغ المستحق اعتماداً مالياً وتسوية لاحقة.')}</p>
        <label className="tr-wide"><input type="checkbox" name="safetyConfirmed" required /> {l('Carrier release and safe custody transfer confirmed.', 'تم تأكيد إفراج الناقل والنقل الآمن للعهدة.')}</label>
      </fieldset>
      <div className="tr-actions entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l('Submit recovery request', 'أرسل طلب الاسترداد')}</button>
      </div>
    </form>}
    {error && <p className="tr-error" role="alert">{error}</p>}
    {notice && <p className="tr-success" role="status">{notice}</p>}
  </EntryDrawer>
}
