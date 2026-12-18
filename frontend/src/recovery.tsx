import { useState, type FormEvent } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import { SignInFrame } from './sign-in'
import type { Locale } from './transport-model'
import { TextField } from './transport-ui'

type RecoveryCode = { username: string; code: string; expiresAt: string }

const recoveryText = {
  en: {
    title: 'Recover your password', help: 'Ask your administrator for a one-time recovery code. Enter it here with your username and new password.',
    username: 'Username', code: 'Recovery code', password: 'New password', confirm: 'Confirm new password',
    mismatch: 'The passwords do not match.', save: 'Set new password', saving: 'Saving…', back: 'Back to sign in',
    success: 'Your password was updated. Sign in with your new password.', failed: 'Password recovery could not be completed.',
    issue: 'Recovery code', issuing: 'Creating code…', issueTitle: 'One-time recovery code',
    issueHelp: 'Give this code directly to the user. It expires after 15 minutes and can be used once.',
    copy: 'Copy code', copied: 'Copied', copyFailed: 'Select the code to copy it.', close: 'Close',
  },
  ar: {
    title: 'استعادة كلمة المرور', help: 'اطلب من المسؤول رمز استعادة للاستخدام مرة واحدة. أدخل الرمز واسم المستخدم وكلمة المرور الجديدة.',
    username: 'اسم المستخدم', code: 'رمز الاستعادة', password: 'كلمة المرور الجديدة', confirm: 'تأكيد كلمة المرور الجديدة',
    mismatch: 'كلمتا المرور غير متطابقتين.', save: 'تعيين كلمة مرور جديدة', saving: 'جارٍ الحفظ…', back: 'العودة إلى تسجيل الدخول',
    success: 'تم تحديث كلمة المرور. سجّل الدخول بكلمة المرور الجديدة.', failed: 'تعذّر إكمال استعادة كلمة المرور.',
    issue: 'رمز الاستعادة', issuing: 'جارٍ إنشاء الرمز…', issueTitle: 'رمز استعادة للاستخدام مرة واحدة',
    issueHelp: 'سلّم الرمز للمستخدم مباشرة. تنتهي صلاحيته بعد ١٥ دقيقة ويمكن استخدامه مرة واحدة.',
    copy: 'نسخ الرمز', copied: 'تم النسخ', copyFailed: 'حدّد الرمز لنسخه.', close: 'إغلاق',
  },
  fr: {
    title: 'Récupérer votre mot de passe', help: 'Demandez un code à usage unique à votre administrateur. Saisissez-le avec votre identifiant et votre nouveau mot de passe.',
    username: 'Identifiant', code: 'Code de récupération', password: 'Nouveau mot de passe', confirm: 'Confirmer le nouveau mot de passe',
    mismatch: 'Les mots de passe ne correspondent pas.', save: 'Définir le nouveau mot de passe', saving: 'Enregistrement…', back: 'Retour à la connexion',
    success: 'Votre mot de passe a été modifié. Connectez-vous avec le nouveau mot de passe.', failed: 'La récupération du mot de passe a échoué.',
    issue: 'Code de récupération', issuing: 'Création du code…', issueTitle: 'Code de récupération à usage unique',
    issueHelp: 'Remettez ce code directement à l’utilisateur. Il expire après 15 minutes et ne peut servir qu’une fois.',
    copy: 'Copier le code', copied: 'Copié', copyFailed: 'Sélectionnez le code pour le copier.', close: 'Fermer',
  },
}

export function PasswordRecovery({ locale, initialUsername, productLogo, copyrightText, onLanguageChange, onBack }: {
  productLogo?: string; copyrightText?: string
  locale: Locale; initialUsername: string; onLanguageChange: (next: Locale) => void; onBack: (username: string) => void
}) {
  const text = recoveryText[locale]
  const [username, setUsername] = useState(initialUsername)
  const [code, setCode] = useState('')
  const [password, setPassword] = useState('')
  const [confirm, setConfirm] = useState('')
  const [busy, setBusy] = useState(false)
  const [done, setDone] = useState(false)
  const [error, setError] = useState('')

  async function reset(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || done) return
    setError('')
    if (password !== confirm) {
      setError(text.mismatch)
      return
    }
    setBusy(true)
    try {
      await api('/api/v1/auth/recovery/reset', {
        method: 'POST', body: JSON.stringify({ username: username.trim(), code: code.trim(), password }),
      })
      setCode('')
      setPassword('')
      setConfirm('')
      setDone(true)
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : text.failed)
    } finally {
      setBusy(false)
    }
  }

  return <SignInFrame locale={locale} productLogo={productLogo} copyrightText={copyrightText} onLanguageChange={onLanguageChange}>
    <form className="sign-in__card" onSubmit={reset} aria-busy={busy} aria-labelledby="recovery-title">
      <div className="sign-in__heading">
        <h1 id="recovery-title">{text.title}</h1>
        {done ? <p role="status">{text.success}</p> : <p>{text.help}</p>}
      </div>
      {error && <p className="sign-in__error" role="alert">{error}</p>}
      {!done && <fieldset className="sign-in__fields sign-in__recovery" disabled={busy}>
        <TextField title={text.username} dir="ltr" autoComplete="username" required maxLength={120} value={username} onChange={e => setUsername(e.target.value)} />
        <TextField title={text.code} autoComplete="one-time-code" required dir="ltr" maxLength={60} value={code} onChange={e => setCode(e.target.value)} />
        <TextField title={text.password} type="password" autoComplete="new-password" required maxLength={72} value={password} onChange={e => setPassword(e.target.value)} />
        <TextField title={text.confirm} type="password" autoComplete="new-password" required maxLength={72} value={confirm} onChange={e => setConfirm(e.target.value)} />
        <button className="sign-in__submit" type="submit">{busy ? text.saving : text.save}</button>
      </fieldset>}
      <button className="sign-in__text-action" type="button" disabled={busy} onClick={() => onBack(username)}>{text.back}</button>
    </form>
  </SignInFrame>
}

export function RecoveryCodeButton({ tenantId, membershipId, locale }: { tenantId: string; membershipId: string; locale: Locale }) {
  const text = recoveryText[locale]
  const [busy, setBusy] = useState(false)
  const [issued, setIssued] = useState<RecoveryCode | null>(null)
  const [message, setMessage] = useState('')
  const close = () => { setIssued(null); setMessage('') }

  async function issue() {
    setBusy(true)
    setMessage('')
    try {
      setIssued(await api<RecoveryCode>(`/api/v1/tenants/${tenantId}/iam/password-recovery/${membershipId}`, { method: 'POST' }))
    } catch (failure) {
      setMessage(failure instanceof Error ? failure.message : text.failed)
    } finally {
      setBusy(false)
    }
  }

  return <>
    <button className="small-button" type="button" disabled={busy} onClick={() => void issue()}>{busy ? text.issuing : text.issue}</button>
    {message && !issued && <span className="iam-feedback iam-error" role="alert">{message}</span>}
    {issued && <EntryDrawer title={text.issueTitle} description={text.issueHelp} onClose={close}>
        <div className="tr-grid">
          <TextField title={text.username} dir="ltr" readOnly value={issued.username} />
          <TextField title={text.code} dir="ltr" readOnly value={issued.code} onClick={e => e.currentTarget.select()} />
        </div>
        <p><time dateTime={issued.expiresAt}>{new Intl.DateTimeFormat(locale, { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(issued.expiresAt))}</time></p>
        {message && <p role="status">{message}</p>}
        <div className="entry-actions">
          <button className="secondary" type="button" onClick={close}>{text.close}</button>
          <button className="primary" type="button" onClick={async () => {
            try { await navigator.clipboard.writeText(issued.code); setMessage(text.copied) }
            catch { setMessage(text.copyFailed) }
          }}>{text.copy}</button>
        </div>
    </EntryDrawer>}
  </>
}
