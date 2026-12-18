import { useEffect, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { body, label, type Locale } from './transport-model'
import { TextField } from './transport-ui'

export const currentAccountEmailPath = '/api/v1/auth/me/email'
export type AccountEmail = { email: string | null }

type AccountEmailFormProps = {
  locale: Locale
  path: string
  current?: AccountEmail
  onSaved: (account: AccountEmail) => void
}

export function AccountEmailDrawer({ name, onClose, ...form }: AccountEmailFormProps & {
  name: string
  onClose: () => void
}) {
  const [busy, setBusy] = useState(false)
  return <EntryDrawer className="account-email-drawer"
    title={label(form.locale, 'Edit account email', 'تعديل بريد الحساب')} description={name} busy={busy} onClose={onClose}>
    <AccountEmailForm {...form} busy={busy} setBusy={setBusy} onClose={onClose} />
  </EntryDrawer>
}

export function AccountEmailForm({ locale, path, current, onSaved, busy, setBusy, onClose }: AccountEmailFormProps & {
  busy: boolean
  setBusy: (busy: boolean) => void
  onClose?: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saved, setSaved] = useState(current)
  const [value, setValue] = useState<string | undefined>()
  const [loadFailed, setLoadFailed] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState(false)
  const email = value ?? saved?.email ?? ''

  useEffect(() => {
    if (current) return
    const request = new AbortController()
    setLoadFailed(false)
    api<AccountEmail>(path, { signal: request.signal }).then(result => {
      if (!request.signal.aborted) setSaved(result)
    }).catch(() => {
      if (!request.signal.aborted) setLoadFailed(true)
    })
    return () => request.abort()
  }, [current, path, attempt])

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const address = email.trim()
    if (!saved || busy || address === (saved.email ?? '')) return
    setBusy(true)
    setError('')
    setNotice(false)
    try {
      const result = await api<AccountEmail>(path, body('PUT', { email: address, expectedEmail: saved.email }))
      setSaved(result)
      setValue(undefined)
      setNotice(true)
      onSaved(result)
    } catch (failure) {
      if (failure instanceof ApiError && failure.code === 'EMAIL_IN_USE') {
        setError(l('This email address is already in use.', 'عنوان البريد الإلكتروني مستخدم بالفعل.'))
      } else if (failure instanceof ApiError && failure.status === 409) {
        setError(l('The account email changed. Reload the page and try again.', 'تغيّر بريد الحساب. أعد تحميل الصفحة وحاول مجددًا.'))
      } else if (failure instanceof ApiError && failure.status === 400) {
        setError(l('Enter a valid email address.', 'أدخل عنوان بريد إلكتروني صالحًا.'))
      } else if (failure instanceof ApiError && failure.status === 403) {
        setError(l('You do not have permission to change this account email.', 'ليست لديك صلاحية تغيير بريد هذا الحساب.'))
      } else {
        setError(l('Could not save the email address.', 'تعذّر حفظ عنوان البريد الإلكتروني.'))
      }
    } finally { setBusy(false) }
  }

  return loadFailed ? <>
      <p className="tr-error" role="alert">{l('Could not load the account email.', 'تعذّر تحميل بريد الحساب.')}</p>
      <button className="secondary" type="button" onClick={() => setAttempt(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>
    </> : !saved ? <p role="status">{l('Loading account email…', 'جارٍ تحميل بريد الحساب…')}</p> : <form onSubmit={save} aria-busy={busy}>
      <TextField title={l('Email address', 'عنوان البريد الإلكتروني')} name="email" dir="ltr" type="email"
        autoComplete="email" maxLength={254} disabled={busy} value={email} onChange={event => {
          setValue(event.target.value)
          setError('')
          setNotice(false)
        }} />
      <p className="tr-note">{l('Operational email alerts use this address. Clear the field to remove it.',
        'تستخدم تنبيهات العمليات هذا العنوان. امسح الحقل لإزالته.')}</p>
      {error && <p className="tr-error" role="alert">{error}</p>}
      {notice && <p className="tr-success" role="status">{l('Account email saved.', 'تم حفظ بريد الحساب.')}</p>}
      <div className={onClose ? 'entry-actions' : 'tr-actions'}>
        {onClose && <button className="secondary" type="button" disabled={busy} onClick={onClose}>{l('Close', 'إغلاق')}</button>}
        <button className="primary" type="submit" disabled={busy || email.trim() === (saved.email ?? '')}>
          {busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save email', 'حفظ البريد الإلكتروني')}
        </button>
      </div>
    </form>
}
