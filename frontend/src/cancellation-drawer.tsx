import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { masterText, readMasters, transportMasterUrl } from './master-data-catalog'
import type { MasterChoice } from './master-data-catalog'
import { MasterPicker } from './master-data-picker'
import { body, errorText, label, optionalText } from './transport-model'
import type { Locale } from './transport-model'
import { TextArea } from './transport-ui'

type CancellationReason = MasterChoice & { requiresNotes: boolean }

export function useCancellationReasons<T>(path: string | undefined,
  load: (path: string, signal: AbortSignal) => Promise<T[]>) {
  const [result, setResult] = useState<{ path: string; choices: T[]; failed: boolean }>()
  useEffect(() => {
    if (!path) return
    const request = new AbortController()
    load(path, request.signal)
      .then(choices => { if (!request.signal.aborted) setResult({ path, choices, failed: false }) })
      .catch(() => { if (!request.signal.aborted) setResult({ path, choices: [], failed: true }) })
    return () => request.abort()
  }, [path, load])
  return result?.path === path ? result : undefined
}

export function readCancellationReasons(path: string, signal: AbortSignal) {
  return api<CancellationReason[]>(path, { signal })
}

async function transportReasons(path: string, signal: AbortSignal): Promise<CancellationReason[]> {
  const rows = await readMasters(path, 'REASON_CODE', signal)
  return rows.filter(item => item.active && masterText(item, 'context') === 'CANCELLATION').map(item => ({
    id: item.id, code: item.code, name: item.name, nameAr: item.nameAr, requiresNotes: item.details.requiresNotes === true,
  }))
}

export function CancellationFields({ locale, choices, failed, maxLength = 4000, withdrawal = false }: {
  locale: Locale; choices: CancellationReason[]; failed: boolean; maxLength?: number; withdrawal?: boolean
}) {
  const [reason, setReason] = useState('')
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <>
    {choices.length > 0 && <MasterPicker locale={locale} name="reasonCodeId" items={choices} value={reason}
      onChange={setReason} required wide title={withdrawal ? l('Withdrawal reason', 'سبب السحب') : l('Cancellation reason', 'سبب الإلغاء')} />}
    {failed && <p className="tr-note tr-wide" role="status">
      {l('Reason codes could not be loaded. Enter the reason in the notes.', 'تعذر تحميل رموز الأسباب. أدخل السبب في الملاحظات.')}
    </p>}
    {!failed && !choices.length && <p className="tr-note tr-wide">
      {l('No active reason codes are available. You can record a note.', 'لا تتوفر رموز أسباب نشطة. يمكنك تسجيل ملاحظة.')}
    </p>}
    <TextArea title={l('Notes', 'الملاحظات')} name="note" maxLength={maxLength}
      required={failed || choices.find(item => item.id === reason)?.requiresNotes} wide />
  </>
}

export function CancellationDrawer({ base, endpoint, locale, title, reference, explanation, onClose, onSaved }: {
  base: string; endpoint: string; locale: Locale; title: string; reference: string; explanation?: string
  onClose: () => void; onSaved: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const reasons = useCancellationReasons(transportMasterUrl(base), transportReasons)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || !reasons) return
    const form = new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    try {
      await api(endpoint, body('POST', { action: 'CANCEL', reasonCodeId: optionalText(form, 'reasonCodeId'), note: optionalText(form, 'note') }))
      onSaved()
    } catch (failure) {
      setError(errorText(failure, locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={title} description={reference} busy={busy} onClose={onClose}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Cancellation details', 'تفاصيل الإلغاء')}</legend>
        {explanation && <p className="tr-note tr-wide">{explanation}</p>}
        {reasons ? <CancellationFields locale={locale} choices={reasons.choices} failed={reasons.failed} />
          : <p className="tr-note tr-wide" role="status">{l('Loading reason codes…', 'جارٍ تحميل رموز الأسباب…')}</p>}
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={onClose}>{l('Back', 'رجوع')}</button>
        <button type="submit" className="primary" disabled={busy || !reasons}>{l('Confirm cancellation', 'تأكيد الإلغاء')}</button>
      </div>
    </form>
  </EntryDrawer>
}
