import { useEffect, useId, useRef, useState, type FormEvent, type ReactNode } from 'react'
import { InstallAppAction } from './install-app'
import { ProductLogo } from './product-logo'
import { readSignInDesign, signInDesigns } from './sign-in-design'
import { SsoSignIn } from './sso-sign-in'
import type { Locale } from './transport-model'
import { LanguagePicker, ShellGlyph } from './workspace-shell'
import './sign-in.css'

export type Credentials = { username: string; password: string; rememberMe: boolean }

const copy = {
  en: {
    product: 'Transport & Fleet OS', welcome: 'Sign in to', description: 'Access your transport workspace.',
    username: 'Username', password: 'Password', show: 'Show', hide: 'Hide',
    showPassword: 'Show password', hidePassword: 'Hide password', remember: 'Remember me on this device',
    forget: 'Forget saved username', passwordHelp: 'For password autofill, choose Save if your browser asks after sign-in.',
    forgot: 'Forgot password?', submit: 'Sign in', submitting: 'Signing in…', loading: 'Connecting to your workspace…',
    workspace: 'Resume in your last organisation. Switch from the header.',
    activeSession: 'You’re already signed in', activeSessionHelp: 'Sign out the other session and continue on this device?',
    confirmSession: 'Sign out other session and continue', cancel: 'Cancel',
  },
  ar: {
    product: 'نظام تشغيل النقل والأسطول', welcome: 'تسجيل الدخول إلى', description: 'ادخل إلى مساحة عمل النقل الخاصة بك.',
    username: 'اسم المستخدم', password: 'كلمة المرور', show: 'إظهار', hide: 'إخفاء',
    showPassword: 'إظهار كلمة المرور', hidePassword: 'إخفاء كلمة المرور', remember: 'تذكّرني على هذا الجهاز',
    forget: 'نسيان اسم المستخدم المحفوظ', passwordHelp: 'لملء كلمة المرور تلقائيًا، اختر «حفظ» إذا طلب المتصفح ذلك بعد تسجيل الدخول.',
    forgot: 'هل نسيت كلمة المرور؟', submit: 'تسجيل الدخول', submitting: 'جارٍ تسجيل الدخول…', loading: 'جارٍ الاتصال بمساحة عملك…',
    workspace: 'تابع في آخر مؤسسة استخدمتها وبدّل المؤسسة من الشريط العلوي.',
    activeSession: 'لديك جلسة تسجيل دخول نشطة', activeSessionHelp: 'هل تريد إنهاء الجلسة الأخرى والمتابعة على هذا الجهاز؟',
    confirmSession: 'إنهاء الجلسة الأخرى والمتابعة', cancel: 'إلغاء',
  },
  fr: {
    product: 'Gestion du transport et de la flotte', welcome: 'Connexion à', description: 'Accédez à votre espace de travail.',
    username: 'Identifiant', password: 'Mot de passe', show: 'Afficher', hide: 'Masquer',
    showPassword: 'Afficher le mot de passe', hidePassword: 'Masquer le mot de passe', remember: 'Se souvenir de moi sur cet appareil',
    forget: 'Oublier l’identifiant enregistré', passwordHelp: 'Pour remplir le mot de passe automatiquement, acceptez de l’enregistrer si votre navigateur vous le propose.',
    forgot: 'Mot de passe oublié ?', submit: 'Se connecter', submitting: 'Connexion…', loading: 'Connexion à votre espace de travail…',
    workspace: 'Retrouvez votre dernière organisation. Vous pouvez en changer depuis l’en-tête.',
    activeSession: 'Vous êtes déjà connecté', activeSessionHelp: 'Fermer l’autre session et continuer sur cet appareil ?',
    confirmSession: 'Fermer l’autre session et continuer', cancel: 'Annuler',
  },
} as const

export function SignInFrame({ locale, onLanguageChange, productLogo, copyrightText, children }: {
  locale: Locale; onLanguageChange: (next: Locale) => void; productLogo?: string; copyrightText?: string; children: ReactNode
}) {
  const design = readSignInDesign()
  const text = copy[locale]
  return <main className={`sign-in sign-in--${design}`} lang={locale} dir={locale === 'ar' ? 'rtl' : 'ltr'}>
    <div className="sign-in__scenery" aria-hidden="true" />
    <header className="sign-in__header">
      <div className="sign-in__brand">
        <ProductLogo url={productLogo} className="sign-in__product-logo" fallback={<>
          <img className="sign-in__default-icon" alt="" width="44" height="44" src="/icons/tmsone-192.png" />
          <div><strong dir="ltr">tmsOne<span>.ai</span></strong><span className="sign-in__product">{text.product}</span></div>
        </>} />
      </div>
      <LanguagePicker className="sign-in__language" locale={locale} onChange={onLanguageChange} />
    </header>
    <div className="sign-in__layout">
      <div className="sign-in__intro">
        <p className="sign-in__tagline">{signInDesigns[design].tagline[locale].map(line => <span key={line}>{line}</span>)}</p>
      </div>
      <div className="sign-in__form-area">
        {children}
        {copyrightText && <p className="sign-in__copyright"><bdi>{copyrightText}</bdi></p>}
      </div>
    </div>
  </main>
}

function ActiveSessionDialog({ locale, busy, error, onConfirm, onCancel }: {
  locale: Locale; busy: boolean; error: string; onConfirm: () => void; onCancel: () => void
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  const helpId = useId()
  const text = copy[locale]

  useEffect(() => {
    const surface = dialog.current
    surface?.showModal()
    return () => surface?.close()
  }, [])

  return <dialog className="sign-in__confirmation" ref={dialog} aria-labelledby={titleId} aria-describedby={helpId}
    aria-busy={busy || undefined} onCancel={event => { event.preventDefault(); if (!busy) onCancel() }}>
    <h2 id={titleId}>{text.activeSession}</h2>
    <p id={helpId}>{text.activeSessionHelp}</p>
    {error && <p className="sign-in__error" role="alert">{error}</p>}
    <div className="sign-in__confirmation-actions">
      <button className="sign-in__sso-action" type="button" disabled={busy} onClick={onCancel}>{text.cancel}</button>
      <button className="sign-in__submit" type="button" disabled={busy} onClick={onConfirm}>
        {busy ? text.submitting : text.confirmSession}
      </button>
    </div>
  </dialog>
}

export function SignIn({ locale, username, remembered, error, notice, busy, loading, productLogo, copyrightText,
  activeSession, onConfirmSession, onCancelSession, onForget, onLanguageChange, onRecover, onSignIn }: {
  locale: Locale; username: string; remembered: boolean; error: string; notice?: string; busy: boolean; loading: boolean
  productLogo?: string; copyrightText?: string
  activeSession?: 'password' | 'sso'; onConfirmSession: (credentials?: Credentials) => void; onCancelSession: () => void
  onForget: () => void; onLanguageChange: (next: Locale) => void
  onRecover: (username: string) => void; onSignIn: (credentials: Credentials) => void
}) {
  const [visible, setVisible] = useState(false)
  const [remember, setRemember] = useState(remembered)
  const usernameField = useRef<HTMLInputElement>(null)
  const passwordField = useRef<HTMLInputElement>(null)
  const wasConfirming = useRef(false)
  const text = copy[locale]

  useEffect(() => {
    if (activeSession) wasConfirming.current = true
    else if (wasConfirming.current && !busy) {
      wasConfirming.current = false
      const field = passwordField.current?.value ? passwordField.current : usernameField.current
      field?.focus({ preventScroll: true })
    }
  }, [activeSession, busy])

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || loading || activeSession) return
    const fields = new FormData(event.currentTarget)
    onSignIn({ username: String(fields.get('username') ?? ''), password: String(fields.get('password') ?? ''),
      rememberMe: fields.has('rememberMe') })
  }

  return <SignInFrame locale={locale} productLogo={productLogo} copyrightText={copyrightText} onLanguageChange={onLanguageChange}>
    {loading ? <div className="sign-in__card sign-in__loading" role="status">{text.loading}</div> :
      <form id="tmsone-sign-in" className="sign-in__card" method="post" action="/api/v1/auth/login"
        onSubmit={submit} aria-busy={busy} aria-labelledby="sign-in-title">
        <div className="sign-in__heading">
          <h1 id="sign-in-title">{text.welcome}{' '}
            <ProductLogo url={productLogo} className="sign-in__heading-logo" fallback={<bdi>tmsOne.ai</bdi>} />
          </h1>
          <p>{text.description}</p>
        </div>
        {error && !activeSession ? <p className="sign-in__error" role="alert">{error}</p>
          : notice && <p className="sign-in__notice" role="status">{notice}</p>}
        <fieldset className="sign-in__fields" disabled={busy || Boolean(activeSession)}>
          <div className="sign-in__field">
            <div className="sign-in__field-heading">
              <label htmlFor="signin-username">{text.username}</label>
              {remembered && <button className="sign-in__forget" type="button" disabled={busy} onClick={() => {
                if (usernameField.current) {
                  usernameField.current.value = ''
                  usernameField.current.focus()
                }
                if (passwordField.current) passwordField.current.value = ''
                setRemember(false)
                onForget()
              }}>{text.forget}</button>}
            </div>
            <input ref={usernameField} type="text" name="username" id="signin-username" dir="ltr" defaultValue={username}
              autoComplete="username" autoCapitalize="none" spellCheck={false} maxLength={120} required />
          </div>
          <div className="sign-in__field">
            <label htmlFor="signin-password">{text.password}</label>
            <div className="sign-in__password">
              <input ref={passwordField} type={visible ? 'text' : 'password'} dir="ltr" id="signin-password" name="password"
                autoComplete="current-password" maxLength={72} autoCapitalize="none" spellCheck={false} required />
              <button type="button" disabled={busy} onClick={() => setVisible(!visible)} aria-controls="signin-password"
                aria-label={visible ? text.hidePassword : text.showPassword}>{visible ? text.hide : text.show}</button>
            </div>
          </div>
          <div className="sign-in__options">
            <label className="sign-in__remember"><input type="checkbox" name="rememberMe" checked={remember} disabled={busy}
              onChange={event => setRemember(event.target.checked)} />{text.remember}</label>
            <button className="sign-in__text-action" type="button" disabled={busy}
              onClick={() => onRecover(usernameField.current?.value ?? '')}>{text.forgot}</button>
          </div>
          <button className="sign-in__submit" type="submit" disabled={busy}>{busy ? text.submitting : text.submit}<span aria-hidden="true">{locale === 'ar' ? '←' : '→'}</span></button>
          <p className="sign-in__password-help">{text.passwordHelp}</p>
          <SsoSignIn locale={locale} busy={busy} />
        </fieldset>
        <div className="sign-in__footer">
          <p className="sign-in__workspace"><ShellGlyph name="workspace" /><span>{text.workspace}</span></p>
          <InstallAppAction locale={locale} />
        </div>
      </form>}
    {!loading && activeSession && <ActiveSessionDialog locale={locale} busy={busy} error={error} onCancel={onCancelSession}
      onConfirm={() => onConfirmSession(activeSession === 'password' ? {
        username: usernameField.current?.value ?? '', password: passwordField.current?.value ?? '', rememberMe: remember,
      } : undefined)} />}
  </SignInFrame>
}
