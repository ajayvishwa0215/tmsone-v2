import { useEffect, useState } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { label, type Locale } from './transport-model'
import { Block, TextField } from './transport-ui'

const ssoStartPath = '/api/v1/auth/sso/start/organisation'
const ssoCallbackPath = '/api/v1/auth/sso/callback/organisation'
type SsoStatus = { enabled: boolean; providerName: string; signInUrl: string; callbackUrl?: string }

function useSsoStatus() {
  const [status, setStatus] = useState<SsoStatus | null>()
  useEffect(() => {
    const request = new AbortController()
    void api<SsoStatus>('/api/v1/auth/sso/status', { signal: request.signal })
      .then(result => { if (!request.signal.aborted) setStatus(result) })
      .catch(() => { if (!request.signal.aborted) setStatus(null) })
    return () => request.abort()
  }, [])
  return status
}

export function SsoSignIn({ locale, busy }: { locale: Locale; busy: boolean }) {
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const status = useSsoStatus()
  const [failed] = useState(() => new URLSearchParams(window.location.search).get('sso') === 'failed')
  const enabled = status?.enabled && status.signInUrl === ssoStartPath

  useEffect(() => {
    if (!failed) return
    const url = new URL(window.location.href)
    url.searchParams.delete('sso')
    window.history.replaceState(window.history.state, '', url)
  }, [failed])

  return <div className="sign-in__sso" aria-busy={status === undefined}>
    <button className="sign-in__sso-action" type="button" disabled={!enabled || busy}
      aria-describedby={!enabled && status !== undefined ? 'sso-availability' : undefined}
      onClick={() => { if (enabled && !busy) window.location.assign(ssoStartPath) }}>
      {l('Sign in with SSO', 'تسجيل الدخول الموحّد', 'Se connecter par authentification unique')}
    </button>
    {!enabled && status !== undefined && <small id="sso-availability">{status === null
      ? l('Single sign-on is currently unavailable.', 'تسجيل الدخول الموحّد غير متاح حاليًا.', 'L’authentification unique est actuellement indisponible.')
      : l('Single sign-on requires provider setup.', 'يتطلب تسجيل الدخول الموحّد إعداد موفّر الهوية.',
        'L’authentification unique nécessite la configuration d’un fournisseur d’identité.')}</small>}
    {failed && <small className="sign-in__error" role="alert">{l(
      'Single sign-on could not sign you in. Try again or use your password.',
      'تعذّر تسجيل دخولك عبر تسجيل الدخول الموحّد. حاول مرة أخرى أو استخدم كلمة المرور.',
      'L’authentification unique a échoué. Réessayez ou utilisez votre mot de passe.',
    )}</small>}
  </div>
}

export function SsoSettings({ locale }: { locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const status = useSsoStatus()
  const [copyResult, setCopyResult] = useState<'copied' | 'failed'>()
  const callback = status?.callbackUrl || new URL(ssoCallbackPath, window.location.origin).href
  const caption = status?.enabled ? l('Configured', 'تم الإعداد')
    : status === undefined ? l('Checking…', 'جارٍ التحقّق…')
    : status === null ? l('Status unavailable', 'الحالة غير متاحة') : l('Provider setup required', 'يلزم إعداد موفّر الهوية')

  async function copyCallback() {
    try {
      await navigator.clipboard.writeText(callback)
      setCopyResult('copied')
    } catch {
      setCopyResult('failed')
    }
  }

  return <Block title={l('Single sign-on (SSO)', 'تسجيل الدخول الموحّد (SSO)')}
    actions={<span className="tr-status" role="status">{caption}</span>}>
    {status?.enabled && <p>{l('Identity provider', 'موفّر الهوية')} · <bdi>{status.providerName}</bdi></p>}
    <p className="tr-note">{l(
      'Register this callback URL with your identity provider. Your deployment administrator configures the provider and links eligible tmsOne.ai accounts.',
      'سجّل عنوان إعادة التوجيه هذا لدى موفّر الهوية. يُعدّ مسؤول النشر الموفّر ويربط حسابات tmsOne.ai المصرّح لها.',
    )}</p>
    <TextField title={l('Callback URL', 'عنوان إعادة التوجيه')} value={callback} readOnly dir="ltr" />
    <div className="tr-actions">
      <button className="secondary" type="button" onClick={() => void copyCallback()}>{l('Copy callback URL', 'نسخ عنوان إعادة التوجيه')}</button>
      {copyResult && <span role="status">{copyResult === 'copied'
        ? l('Copied', 'تم النسخ') : l('Select the URL to copy it.', 'حدّد عنوان إعادة التوجيه لنسخه.')}</span>}
    </div>
  </Block>
}
