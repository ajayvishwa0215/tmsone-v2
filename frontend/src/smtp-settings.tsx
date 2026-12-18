import { useEffect, useId, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { body, label, type Locale } from './transport-model'
import { Block, SelectField, TextField } from './transport-ui'
import { settingsLinks } from './workspace-search'

const smtpPath = '/api/v1/system/smtp'
type Security = 'STARTTLS' | 'TLS' | 'NONE'
type SmtpRelay = { host: string; port: number; from: string; security: Security; username: string }
type Settings = SmtpRelay & {
  source: 'GLOBAL_SETTINGS' | 'DEPLOYMENT' | 'UNCONFIGURED'
  passwordConfigured: boolean
  canStorePassword: boolean
  revision: number
}
type Draft = Omit<SmtpRelay, 'port'> & { port: string }

function toDraft(settings: Settings): Draft {
  return {
    host: settings.host, port: String(settings.port), from: settings.from,
    security: settings.security, username: settings.username,
  }
}

export function SmtpSettings({ locale }: { locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [saved, setSaved] = useState<Settings>()
  const [attempt, setAttempt] = useState(0)
  const [loadingFailed, setLoadingFailed] = useState(false)

  useEffect(() => {
    const request = new AbortController()
    setLoadingFailed(false)
    void api<Settings>(smtpPath, { signal: request.signal, cache: 'no-store' }).then(settings => {
      if (request.signal.aborted) return
      setSaved(settings)
    }).catch(() => {
      if (!request.signal.aborted) setLoadingFailed(true)
    })
    return () => request.abort()
  }, [attempt])

  function reload() {
    setSaved(undefined)
    setAttempt(value => value + 1)
  }

  const status = saved?.source === 'GLOBAL_SETTINGS' ? l('Configured in Global Settings', 'تم الضبط في الإعدادات العامة')
    : saved?.source === 'DEPLOYMENT' ? l('Using deployment settings', 'تُستخدم إعدادات النشر')
    : saved ? l('Relay not configured', 'خادم الإرسال غير مُعدّ') : undefined
  return <Block title={l('SMTP setup', 'إعداد SMTP')}
    text={l('Configure the outgoing mail relay used by operational alerts across all organisations.',
      'اضبط خادم البريد الصادر المستخدم لإرسال تنبيهات العمليات لجميع المؤسسات.')}
    actions={status && <span data-smtp-source={saved?.source} className="tr-status" role="status">{status}</span>}>
    {loadingFailed ? <>
      <p role="alert" className="tr-error">{l('Could not load SMTP settings.', 'تعذّر تحميل إعدادات SMTP.')}</p>
      <button type="button" className="secondary" onClick={reload}>{l('Retry', 'إعادة المحاولة')}</button>
    </> : !saved ? <p role="status">{l('Loading SMTP settings…', 'جارٍ تحميل إعدادات SMTP…')}</p>
      : <SmtpForm locale={locale} saved={saved} onSaved={setSaved} reload={reload} />}
  </Block>
}

function SmtpForm({ locale, saved, onSaved, reload }: {
  locale: Locale; saved: Settings; onSaved: (settings: Settings) => void; reload: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const passwordHint = useId()
  const [draft, setDraft] = useState(() => toDraft(saved))
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [confirmReset, setConfirmReset] = useState(false)
  const [notice, setNotice] = useState<'saved' | 'reset'>()
  const [error, setError] = useState<number>()

  function update<K extends keyof Draft>(field: K, value: Draft[K]) {
    setDraft(current => ({ ...current, [field]: value }))
    if (field !== 'from') setPassword('')
    setNotice(undefined)
    setError(undefined)
    setConfirmReset(false)
  }
  const relay: SmtpRelay = {
    host: draft.host.trim().toLowerCase(), port: Number(draft.port), from: draft.from.trim(), security: draft.security,
    username: draft.security === 'NONE' ? '' : draft.username.trim(),
  }
  const hasLogin = relay.username.length > 0
  const canReusePassword = saved.passwordConfigured && relay.host === saved.host && relay.port === saved.port
    && relay.security === saved.security && relay.username === saved.username
  const changed = saved.source === 'UNCONFIGURED' || relay.host !== saved.host || relay.port !== saved.port
    || relay.from !== saved.from || relay.security !== saved.security || relay.username !== saved.username || (hasLogin && password !== '')
  const canSave = !busy && !confirmReset && changed && relay.host !== '' && relay.from !== ''
    && Number.isInteger(relay.port) && relay.port >= 1 && relay.port <= 65535
    && (!hasLogin || (saved.canStorePassword && (canReusePassword || password !== '')))

  async function commit(reset: boolean) {
    if (busy) return
    setBusy(true)
    setNotice(undefined)
    setError(undefined)
    try {
      const settings = reset
        ? await api<Settings>(`${smtpPath}?revision=${saved.revision}`, { method: 'DELETE' })
        : await api<Settings>(smtpPath, body('PUT', {
          ...relay, revision: saved.revision, ...(hasLogin && password ? { password } : {}),
        }))
      onSaved(settings)
      setDraft(toDraft(settings))
      setPassword('')
      setConfirmReset(false)
      setNotice(reset ? 'reset' : 'saved')
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.status : 0)
    } finally {
      setBusy(false)
    }
  }

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (canSave) void commit(false)
  }

  return <form className="smtp-settings" onSubmit={save} aria-busy={busy}>
    <fieldset className="tr-grid" disabled={busy}>
      <TextField name="host" title={l('SMTP host', 'مضيف SMTP')} value={draft.host} maxLength={253}
        required dir="ltr" autoComplete="off" spellCheck={false} onChange={event => update('host', event.target.value)} />
      <TextField name="port" title={l('Port', 'المنفذ')} value={draft.port} type="number" min={1} max={65535}
        required dir="ltr" onChange={event => update('port', event.target.value)} />
      <SelectField name="security" title={l('Connection security', 'أمان الاتصال')} value={draft.security}
        onChange={event => update('security', event.target.value as Security)}>
        <option value="STARTTLS">STARTTLS</option>
        <option value="TLS">{l('TLS (implicit)', 'TLS (ضمني)')}</option>
        <option value="NONE">{l('None (unauthenticated relay)', 'بدون تشفير (خادم إرسال دون مصادقة)')}</option>
      </SelectField>
      <TextField name="from" title={l('Sender email', 'البريد الإلكتروني للمرسل')} value={draft.from}
        type="email" maxLength={254} required dir="ltr" autoComplete="off" onChange={event => update('from', event.target.value)} />
      <TextField name="username" title={l('SMTP username', 'اسم مستخدم SMTP')} value={draft.username}
        maxLength={254} dir="ltr" autoComplete="off" disabled={draft.security === 'NONE'}
        onChange={event => update('username', event.target.value)} />
      <TextField name="password" title={l('SMTP password', 'كلمة مرور SMTP')} value={password}
        type="password" maxLength={512} dir="ltr" autoComplete="new-password" aria-describedby={passwordHint}
        required={hasLogin && !canReusePassword && saved.canStorePassword}
        disabled={!hasLogin || !saved.canStorePassword} onChange={event => {
          setPassword(event.target.value)
          setNotice(undefined)
          setError(undefined)
        }} />
    </fieldset>
    <p id={passwordHint} className="tr-note">{!saved.canStorePassword
      ? l('To save an SMTP password here, initialise the deployment encryption key.',
        'لحفظ كلمة مرور SMTP هنا، قم بتهيئة مفتاح تشفير النشر.')
      : canReusePassword ? l('A password is saved for this relay. Leave the password field blank to keep it.',
        'توجد كلمة مرور محفوظة لخادم الإرسال. اترك الحقل فارغاً للاحتفاظ بها.')
      : l('Leave the username blank if your relay allows sending without authentication.',
        'اترك اسم المستخدم فارغاً إذا كان خادم الإرسال يسمح بالإرسال دون مصادقة.')}</p>
    {error !== undefined && <p className="tr-error" role="alert">{error === 409
      ? l('Reload the settings to check for changes before trying again.', 'أعد تحميل الإعدادات للتحقق من التغييرات قبل المحاولة مجدداً.')
      : error === 400 ? l('Check the relay details and required credentials.', 'تحقّق من تفاصيل خادم الإرسال وبيانات المصادقة المطلوبة.')
      : error === 403 ? l('Platform administrator access is required.', 'يلزم وصول مسؤول المنصة.')
      : l('Could not save SMTP settings.', 'تعذّر حفظ إعدادات SMTP.')}</p>}
    {notice && <p className="tr-success" role="status">{notice === 'saved'
      ? l('SMTP settings saved.', 'تم حفظ إعدادات SMTP.')
      : l('SMTP override removed.', 'تمت إزالة إعداد SMTP المخصص.')}</p>}
    {confirmReset && <p className="tr-note" role="status">{l(
      'Remove the saved relay and use any SMTP configuration supplied by the deployment?',
      'هل تريد إزالة خادم الإرسال المحفوظ واستخدام إعداد SMTP المحدّد في النشر إن وُجد؟')}</p>}
    <div className="tr-actions">
      <button type="submit" className="primary" data-smtp-save disabled={!canSave}>
        {busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save SMTP settings', 'حفظ إعدادات SMTP')}</button>
      {saved.source === 'GLOBAL_SETTINGS' && (confirmReset ? <>
        <button type="button" className="secondary" data-smtp-confirm-reset disabled={busy} onClick={() => void commit(true)}>
          {l('Confirm reset', 'تأكيد إعادة الضبط')}</button>
        <button type="button" className="secondary" disabled={busy} onClick={() => setConfirmReset(false)}>
          {l('Cancel', 'إلغاء')}</button>
      </> : <button type="button" className="secondary" data-smtp-reset disabled={busy} onClick={() => setConfirmReset(true)}>
        {l('Reset to deployment settings', 'العودة إلى إعدادات النشر')}</button>)}
      {error === 409 && <button type="button" className="secondary" disabled={busy} onClick={reload}>
        {l('Reload settings', 'إعادة تحميل الإعدادات')}</button>}
      <a href={settingsLinks.notifications}>{l('Open Notifications & Email to send a test', 'افتح الإشعارات والبريد الإلكتروني لإرسال رسالة اختبار')}</a>
    </div>
  </form>
}
