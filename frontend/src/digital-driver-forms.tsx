import { useState, type FormEvent, type ReactNode } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { digitalWrite } from './digital-shared'
import { choiceLabel, conditions, errorText, label, optionalText, signatures, textOf } from './transport-model'
import type { Locale } from './transport-model'
import { choices, SelectField, TextArea, TextField } from './transport-ui'
import { actionNames, branchInputNow, expenseTypes, incidentTypes, inspectionChecks, severityChoices } from './digital-driver-model'
import type { DriverDetail, DriverForm, DriverWorkspaceData } from './digital-driver-model'

const attendanceErrors: Record<string, [string, string]> = {
  DRIVER_ALREADY_CHECKED_OUT: ['You have already checked out of this assignment.', 'لقد سجّلت انتهاء هذا التكليف بالفعل.'],
  DRIVER_CHECK_IN_REQUIRES_DISPATCH: ['Check in after the trip has been dispatched.', 'سجّل بدء الرحلة بعد إرسالها.'],
  DRIVER_CHECK_IN_REQUIRED: ['Check in before you check out of the trip.', 'سجّل بدء الرحلة قبل تسجيل انتهائها.'],
  DRIVER_CHECK_OUT_REQUIRES_DELIVERY: ['Complete delivery before you check out of the trip.', 'أكمل التسليم قبل تسجيل انتهاء الرحلة.'],
}

export function DriverRecordForm({ form, locale, path, workspace, trip, onSaved, onCancel }: {
  form: DriverForm; locale: Locale; path: string; workspace: DriverWorkspaceData; trip: DriverDetail
  onSaved: (trip: DriverDetail) => void; onCancel: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [condition, setCondition] = useState('GOOD')
  const [signature, setSignature] = useState('RECEIVER_SIGNED')
  const [failedCheck, setFailedCheck] = useState(true)
  const [proofKey] = useState(() => crypto.randomUUID())
  const [pendingProof, setPendingProof] = useState<FormData | null>(null)
  const time = branchInputNow(workspace.timezone)

  const eventTime = (title: string) => <TextField title={title + ' (' + workspace.timezone + ')'} name="occurredAt"
    type="datetime-local" defaultValue={time} required />
  const notes = (title = l('Notes', 'ملاحظات'), required = false, maxLength = 1000) =>
    <TextArea title={title} name="note" required={required} maxLength={maxLength} />

  let title = ''
  let fields: ReactNode = null
  if (form.kind === 'action') {
    title = l(...actionNames[form.action])
    const actual = ['DEPART', 'CHECK_IN', 'ARRIVE_STOP', 'COMPLETE_STOP', 'DELAY', 'UPDATE_ETA', 'CLOSE'].includes(form.action)
    const eta = ['DEPART', 'UPDATE_ETA', 'DELAY'].includes(form.action)
    const attendance = form.action === 'TRIP_CHECK_IN' || form.action === 'TRIP_CHECK_OUT'
    fields = <>
      {form.stop && <p className="tr-wide driver-record-context">{form.stop.sequence} · {form.stop.location}</p>}
      {actual && eventTime(l('Actual date and time', 'التاريخ والوقت الفعليان'))}
      {attendance && <p className="tr-wide tr-note">{l('The time is recorded when you save.', 'يُسجّل الوقت عند الحفظ.')} <bdi>{workspace.timezone}</bdi></p>}
      {(attendance || form.action === 'CHECK_IN') && <TextField title={l('Current site or location', 'الموقع الحالي')}
        name="location" required={!attendance} maxLength={240} />}
      {form.action === 'COMPLETE_STOP' && form.stop?.type === 'PICKUP' && <TextField
        title={l('Actual loaded quantity', 'الكمية المحملة فعلياً')} name="loadedQuantity" type="number"
        defaultValue={form.stop.quantity ?? undefined} min="0" step="0.001" max="99999999999.999" required />}
      {eta && <TextField title={l('Estimated arrival', 'الوصول المتوقع') + ' (' + workspace.timezone + ')'} name="eta"
        type="datetime-local" required={form.action === 'UPDATE_ETA'} />}
      {notes(form.action === 'DELAY' || form.action === 'RETURN_CLOSE' ? l('Reason', 'السبب') : undefined,
        form.action === 'DELAY' || form.action === 'RETURN_CLOSE')}
    </>
  } else if (form.kind === 'inspection') {
    title = l('Pre-trip inspection', 'الفحص قبل الرحلة')
    fields = <>
      <fieldset className="driver-checks tr-wide" onChange={(event) => {
        const inputs = event.currentTarget.querySelectorAll<HTMLInputElement>('input')
        setFailedCheck([...inputs].some(input => !input.checked))
      }}>
        <legend>{l('Mark each completed safety check', 'حدد كل فحص سلامة مكتمل')}</legend>
        {inspectionChecks.map(item => <label key={item.name}><input type="checkbox" name={item.name} />{label(locale, item.en, item.ar)}</label>)}
      </fieldset>
      {notes(l('Checks needing attention or other notes', 'الفحوص التي تتطلب الانتباه أو ملاحظات أخرى'), failedCheck, 2000)}
    </>
  } else if (form.kind === 'incident') {
    title = l('Report an incident', 'الإبلاغ عن حادث')
    fields = <>
      {eventTime(l('When the incident occurred', 'وقت وقوع الحادث'))}
      <TextField title={l('Location', 'الموقع')} name="location" required maxLength={240} />
      <SelectField title={l('Incident type', 'نوع الحادث')} name="incidentType">{choices(incidentTypes, locale)}</SelectField>
      <SelectField title={l('Severity', 'درجة الخطورة')} name="severity" defaultValue="MEDIUM">{choices(severityChoices, locale)}</SelectField>
      <TextArea title={l('What happened?', 'ماذا حدث؟')} name="details" required maxLength={3000} />
    </>
  } else if (form.kind === 'proof') {
    title = l('Capture proof of delivery', 'تسجيل إثبات التسليم')
    fields = <>
      <p className="driver-record-context tr-wide">{form.order.reference} · {form.order.customerName} · {form.order.deliveryLocation}</p>
      <TextField title={l('Receiver full name', 'الاسم الكامل للمستلم')} name="receiver" required maxLength={180} />
      <TextField title={l('Delivered at', 'وقت التسليم') + ' (' + workspace.timezone + ')'} name="deliveredAt" type="datetime-local" required defaultValue={time} />
      <SelectField title={l('Delivery condition', 'حالة التسليم')} name="condition" value={condition} onChange={event => setCondition(event.target.value)}>
        {choices(conditions, locale)}
      </SelectField>
      <SelectField title={l('Signature or confirmation', 'التوقيع أو التأكيد')} name="signature" value={signature} onChange={event => setSignature(event.target.value)}>
        {choices(signatures, locale)}
      </SelectField>
      <p className="tr-wide">{l('Remaining quantity', 'الكمية المتبقية')} · {form.order.remainingQuantity ?? form.order.quantity} {form.order.unit}</p>
      <TextField title={l('Quantity received on this attempt', 'الكمية المستلمة في هذه المحاولة')} type="number" name="deliveredQuantity"
        max={form.order.remainingQuantity ?? form.order.quantity} min={condition === 'PART_DELIVERY' ? '0.001' : '0'} step="0.001"
        required={condition === 'PART_DELIVERY'} />
      <TextField title={l('Signed delivery reference', 'مرجع إثبات التسليم الموقّع')} name="reference" maxLength={120} />
      <TextField title={l('Signed document or delivery photo (up to 8 MB)', 'مستند موقّع أو صورة التسليم (حتى 8 ميغابايت)')}
        type="file" name="file" accept=".pdf,.jpg,.jpeg,.png,.webp,.gif" wide />
      <TextArea title={l('Condition, discrepancy or signature notes', 'ملاحظات الحالة أو الاختلاف أو التوقيع')}
        name="notes" required={condition !== 'GOOD' || signature === 'UNAVAILABLE'} maxLength={4000} />
    </>
  } else if (form.kind === 'message') {
    title = l('Trip conversation', 'محادثة الرحلة')
    fields = <TextArea title={l('Message', 'الرسالة')} name="message" maxLength={3000} required />
  } else if (form.kind === 'expense') {
    title = l('Submit a fuel or road toll claim', 'تقديم مطالبة وقود أو رسوم طرق')
    fields = <>
      <SelectField title={l('Expense type', 'نوع المصروف')} name="category">{choices(expenseTypes, locale)}</SelectField>
      <TextField title={l('Expense date', 'تاريخ المصروف')} name="incurredOn" type="date" defaultValue={workspace.businessDate} max={workspace.businessDate} required />
      <TextField title={l('Amount', 'المبلغ') + ' (' + workspace.currency + ')'} name="amount" type="number" min="0.01" step="0.01" max="99999999999999.99" required />
      <TextField title={l('Receipt reference', 'مرجع الإيصال')} name="reference" maxLength={120} required />
      <TextField title={l('Receipt photo or PDF (up to 8 MB)', 'صورة الإيصال أو ملف PDF (حتى 8 ميغابايت)')}
        name="file" type="file" accept=".pdf,.jpg,.jpeg,.png" wide />
      <TextArea title={l('Notes', 'ملاحظات')} name="notes" maxLength={2000} />
    </>
  } else if (form.kind === 'reviewExpense') {
    title = form.decision === 'VERIFY' ? l('Verify expense', 'التحقق من المصروف') : l('Return expense claim', 'إعادة مطالبة المصروف')
    fields = <>
      <p className="tr-wide driver-record-context">{choiceLabel(expenseTypes, form.expense.category, locale)} · {form.expense.reference}</p>
      {form.decision === 'VERIFY' && <p className="tr-wide driver-record-context">{form.expense.category === 'FUEL'
        ? l('Verification matches the receipt to an existing fuel fill on this trip.', 'يربط التحقق الإيصال بعملية تعبئة وقود موجودة لهذه الرحلة.')
        : l('Verification posts or matches the road toll in Job Costing.', 'يضيف التحقق رسوم الطرق أو يطابقها في تكاليف المهمة.')}</p>}
      {notes(l('Review note', 'ملاحظة المراجعة'), form.decision === 'RETURN', 2000)}
    </>
  } else if (form.kind === 'resolveIncident') {
    title = l('Resolve incident', 'معالجة الحادث')
    fields = notes(l('Resolution', 'الإجراء المتخذ'), true, 2000)
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const data = pendingProof ?? new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      let result: DriverDetail
      switch (form.kind) {
        case 'action': {
          const quantity = textOf(data, 'loadedQuantity')
          result = await digitalWrite(path + '/actions', 'POST', {
            action: form.action, stopId: form.stop?.id, note: optionalText(data, 'note'),
            occurredAt: optionalText(data, 'occurredAt'), eta: optionalText(data, 'eta'),
            location: optionalText(data, 'location'), loadedQuantity: quantity ? Number(quantity) : undefined,
          })
          break
        }
        case 'inspection':
          result = await digitalWrite(path + '/inspections', 'POST', {
            ...Object.fromEntries(inspectionChecks.map(check => [check.name, data.has(check.name)])), note: optionalText(data, 'note'),
          })
          break
        case 'incident':
          result = await digitalWrite(path + '/incidents', 'POST', Object.fromEntries(data.entries()))
          break
        case 'message':
          result = await digitalWrite(path + '/messages', 'POST', { message: textOf(data, 'message') })
          break
        case 'proof':
        case 'expense': {
          const file = data.get('file')
          if (file instanceof File && file.size > 8 * 1024 * 1024) throw new Error(l('Choose a file of 8 MB or less.', 'اختر ملفاً لا يتجاوز 8 ميغابايت.'))
          if (!(file instanceof File) || file.size === 0) data.delete('file')
          if (form.kind === 'proof') {
            if (!textOf(data, 'deliveredQuantity')) data.delete('deliveredQuantity')
            data.set('requestKey', proofKey)
            data.set('expectedRemainingQuantity', String(form.order.remainingQuantity ?? form.order.quantity))
            setPendingProof(data)
          }
          result = await api(form.kind === 'proof' ? path + '/orders/' + form.order.id + '/proof' : path + '/expenses',
            { method: 'POST', body: data, signal: form.kind === 'proof' ? AbortSignal.timeout(30_000) : undefined })
          break
        }
        case 'reviewExpense':
          result = await digitalWrite(path + '/expenses/' + form.expense.id + '/review', 'POST',
            { decision: form.decision, note: optionalText(data, 'note') })
          break
        case 'resolveIncident':
          result = await digitalWrite(path + '/incidents/' + form.incident.id + '/resolve', 'POST', { note: textOf(data, 'note') })
          break
      }
      onSaved(result)
    } catch (failure) {
      const receiptUnclear = form.kind === 'proof' && (failure instanceof TypeError ||
        failure instanceof SyntaxError || (failure instanceof DOMException && failure.name === 'TimeoutError') ||
        (failure instanceof ApiError && failure.status >= 500))
      const attendanceError = failure instanceof ApiError && failure.code ? attendanceErrors[failure.code] : undefined
      if (!receiptUnclear) setPendingProof(null)
      setError(receiptUnclear
        ? l('The connection dropped before tmsOne.ai confirmed receipt. Keep this form open and retry the same proof when connected.',
          'انقطع الاتصال قبل تأكيد الاستلام. أبقِ النموذج مفتوحاً وأعد إرسال الإثبات نفسه عند عودة الاتصال.')
        : attendanceError ? l(...attendanceError) : errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={title} description={trip.reference} onClose={onCancel} busy={busy}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy || Boolean(pendingProof)}>{fields}</fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={onCancel}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{busy ? l('Saving…', 'جارٍ الحفظ…')
          : pendingProof ? l('Retry same proof', 'أعد إرسال الإثبات نفسه') : l('Save update', 'حفظ التحديث')}</button>
      </div>
    </form>
  </EntryDrawer>
}
