import { useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import type { Locale } from './transport-model'
import { TextField } from './transport-ui'

const copy = {
  en: {
    title: 'Change password', description: 'You’ll need to sign in again on every device after changing your password.',
    current: 'Current password', next: 'New password', confirm: 'Confirm new password',
    cancel: 'Cancel', save: 'Change password', saving: 'Changing password…',
    mismatch: 'The new passwords do not match.', incorrect: 'The current password is incorrect.',
    reused: 'Choose a password different from your current password.',
    policy: 'The new password does not meet your account’s requirements.',
    failed: 'Could not change your password. Try again.',
    ended: 'Your session ended. Sign in again to change your password.',
    throttled: 'Too many attempts. Wait a moment and try again.',
    minimumLength: (number: string) => `Use at least ${number} characters.`,
    uppercase: 'Add an uppercase letter.', lowercase: 'Add a lowercase letter.',
    number: 'Add a number.', special: 'Add a special character.',
    maximumBytes: 'Use no more than 72 bytes in each password.',
  },
  ar: {
    title: 'تغيير كلمة المرور', description: 'سجّل الدخول مجددًا على جميع أجهزتك بعد تغيير كلمة المرور.',
    current: 'كلمة المرور الحالية', next: 'كلمة المرور الجديدة', confirm: 'تأكيد كلمة المرور الجديدة',
    cancel: 'إلغاء', save: 'تغيير كلمة المرور', saving: 'جارٍ تغيير كلمة المرور…',
    mismatch: 'كلمتا المرور الجديدتان غير متطابقتين.', incorrect: 'كلمة المرور الحالية غير صحيحة.',
    reused: 'اختر كلمة مرور مختلفة عن كلمة المرور الحالية.',
    policy: 'كلمة المرور الجديدة لا تستوفي متطلبات حسابك.',
    failed: 'تعذّر تغيير كلمة المرور. حاول مجددًا.',
    ended: 'انتهت جلستك. سجّل الدخول مرة أخرى لتغيير كلمة المرور.',
    throttled: 'محاولات كثيرة. انتظر قليلًا ثم حاول مجددًا.',
    minimumLength: (number: string) => `استخدم ${number} حرفًا على الأقل.`,
    uppercase: 'أضف حرفًا كبيرًا.', lowercase: 'أضف حرفًا صغيرًا.',
    number: 'أضف رقمًا.', special: 'أضف رمزًا خاصًا.',
    maximumBytes: 'استخدم ٧٢ بايت كحد أقصى في كل كلمة مرور.',
  },
  fr: {
    title: 'Modifier le mot de passe', description: 'Après le changement, vous devrez vous reconnecter sur tous vos appareils.',
    current: 'Mot de passe actuel', next: 'Nouveau mot de passe', confirm: 'Confirmer le nouveau mot de passe',
    cancel: 'Annuler', save: 'Modifier le mot de passe', saving: 'Modification en cours…',
    mismatch: 'Les nouveaux mots de passe ne correspondent pas.', incorrect: 'Le mot de passe actuel est incorrect.',
    reused: 'Choisissez un mot de passe différent de votre mot de passe actuel.',
    policy: 'Le nouveau mot de passe ne répond pas aux exigences de votre compte.',
    failed: 'Impossible de changer votre mot de passe. Réessayez.',
    ended: 'Votre session a pris fin. Reconnectez-vous pour changer votre mot de passe.',
    throttled: 'Trop de tentatives. Patientez un instant, puis réessayez.',
    minimumLength: (number: string) => `Utilisez au moins ${number} caractères.`,
    uppercase: 'Ajoutez une lettre majuscule.', lowercase: 'Ajoutez une lettre minuscule.',
    number: 'Ajoutez un chiffre.', special: 'Ajoutez un caractère spécial.',
    maximumBytes: 'Utilisez au plus 72 octets par mot de passe.',
  },
} as const

const encoder = new TextEncoder()

function passwordError(failure: unknown, locale: Locale) {
  const text = copy[locale]
  if (!(failure instanceof ApiError)) return text.failed
  if (failure.status === 401) return text.ended
  if (failure.status === 429) return text.throttled
  if (failure.code === 'CURRENT_PASSWORD_INCORRECT') return text.incorrect
  if (failure.code === 'PASSWORD_REUSED') return text.reused
  if (failure.code !== 'PASSWORD_POLICY_VIOLATION') return text.failed

  const requirements = failure.problem?.requirements
  const minimum = failure.problem?.minimumLength
  if (!Array.isArray(requirements)) return text.policy

  const rules = {
    minimumLength: typeof minimum === 'number' ? text.minimumLength(new Intl.NumberFormat(locale).format(minimum)) : '',
    uppercase: text.uppercase, lowercase: text.lowercase, number: text.number, special: text.special,
    maximumBytes: text.maximumBytes,
  }
  return requirements.flatMap(key => typeof key === 'string' && Object.hasOwn(rules, key)
    ? [rules[key as keyof typeof rules]] : []).filter(Boolean).join(' ') || text.policy
}

export function ChangePasswordDrawer({ locale, onClose, onChanged }: {
  locale: Locale; onClose: () => void; onChanged: () => void
}) {
  const text = copy[locale]
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  async function change(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = event.currentTarget
    const fields = new FormData(form)
    const currentPassword = String(fields.get('currentPassword') ?? '')
    const newPassword = String(fields.get('newPassword') ?? '')
    if (newPassword !== fields.get('confirmPassword')) return setError(text.mismatch)
    if (encoder.encode(currentPassword).byteLength > 72 || encoder.encode(newPassword).byteLength > 72) {
      return setError(text.maximumBytes)
    }
    if (currentPassword === newPassword) return setError(text.reused)

    setBusy(true)
    setError('')
    try {
      await api('/api/v1/auth/me/password', { method: 'PUT', body: JSON.stringify({ currentPassword, newPassword }) })
    } catch (failure) {
      setError(passwordError(failure, locale))
      setBusy(false)
      return
    }
    form.reset()
    onChanged()
  }

  return <EntryDrawer className="change-password" title={text.title} description={text.description} closeLabel={text.cancel}
    busy={busy} onClose={onClose}>
    <form onSubmit={change} onChange={() => { if (error) setError('') }}>
      <fieldset className="tr-grid" aria-label={text.title} disabled={busy}>
        <TextField title={text.current} type="password" name="currentPassword" autoComplete="current-password"
          dir="ltr" maxLength={72} wide required />
        <TextField title={text.next} type="password" name="newPassword" autoComplete="new-password"
          dir="ltr" maxLength={72} wide required />
        <TextField title={text.confirm} type="password" name="confirmPassword" autoComplete="new-password"
          dir="ltr" maxLength={72} wide required />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button className="secondary" type="button" disabled={busy} onClick={onClose}>{text.cancel}</button>
        <button className="primary" type="submit" disabled={busy}>{busy ? text.saving : text.save}</button>
      </div>
    </form>
  </EntryDrawer>
}
