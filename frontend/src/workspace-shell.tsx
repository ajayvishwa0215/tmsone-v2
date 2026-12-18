import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { appText, isLocale, languageNames } from './app-locale'
import { SearchableLov } from './searchable-lov'
import type { Locale } from './transport-model'
import './workspace-lov.css'

const glyphs = {
  workspace: 'M4 20V9l8-5 8 5v11H4Zm5 0v-6h6v6M4 11h16',
  branch: 'M4 20h16M6 20V8h6v12m0-8h6v8M8.5 11h1m-1 3h1m5 1h1',
  search: 'M10.5 17a6.5 6.5 0 1 1 0-13 6.5 6.5 0 0 1 0 13Zm5-1.5 4 4',
  chevron: 'm7 10 5 5 5-5',
  language: 'M4 5h10m-5-2v2m3.5 0C12 9.5 8.5 13 4 15m2-7c1.2 2.2 3.2 4.1 5.5 5.5M13 21l4-10 4 10m-6.5-3h5',
  fullscreen: 'M8 4H4v4m12-4h4v4M4 16v4h4m12-4v4h-4',
  restore: 'M4 9h5V4m6 0v5h5M4 15h5v5m6 0v-5h5',
  help: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM9.5 9a2.5 2.5 0 1 1 4 2c-1.1.8-1.5 1.2-1.5 2m0 3h.01',
  newTab: 'M14 4h6v6m0-6-9 9m6 0v6H5V7h6',
  menu: 'M4 6h16M4 12h16M4 18h16',
  signout: 'M11 4H5v16h6m2-4 4-4-4-4m-4 4h8',
  password: 'M8 10V7a4 4 0 1 1 8 0v3M6 10h12v10H6zM12 14v2',
  voice: 'M9 5a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0Zm-4 6a7 7 0 0 0 14 0m-7 7v4m-3 0h6',
  mail: 'M4 6h16v12H4zm0 1 8 6 8-6',
  settings: 'M9.7 6.1 10.3 3.9h3.4l.6 2.2 1.6.9 2.2-.5 1.7 2.9-1.6 1.7v1.8l1.6 1.7-1.7 2.9-2.2-.5-1.6.9-.6 2.2h-3.4l-.6-2.2-1.6-.9-2.2.5-1.7-2.9 1.6-1.7v-1.8L4.2 9.4l1.7-2.9 2.2.5 1.6-.9ZM14.7 12a2.7 2.7 0 1 1-5.4 0 2.7 2.7 0 0 1 5.4 0Z',
}

export function ShellGlyph({ name }: { name: keyof typeof glyphs }) {
  return <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor"
    strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
    <path d={glyphs[name]} />
  </svg>
}

export function LanguagePicker({ className, locale, onChange }: {
  className: string; locale: Locale; onChange: (value: Locale) => void
}) {
  return <label className={className}>
    <ShellGlyph name="language" />
    <select className="language-picker-select" value={locale} aria-label={appText(locale, 'Language', 'اللغة', 'Langue')} onChange={event => {
      if (isLocale(event.target.value)) onChange(event.target.value)
    }}>
      {Object.entries(languageNames).map(([code, name]) => <option key={code} lang={code} value={code}>{name}</option>)}
    </select>
  </label>
}

export function ScopePicker({ title, name, value, disabled, onChange, children, logo, locale }: {
  title: string; name: 'workspace' | 'branch'; value: string; disabled: boolean
  onChange: (value: string) => void; children: ReactNode; logo?: string; locale: Locale
}) {
  const [failedLogo, setFailedLogo] = useState<string>()
  return <div className={`shell-scope shell-scope--${name}`} data-disabled={disabled || undefined}>
    <span className="shell-scope__icon" aria-hidden="true">{logo && logo !== failedLogo
      ? <img key={logo} className="shell-scope__logo" src={logo} alt="" onError={() => setFailedLogo(logo)} />
      : <ShellGlyph name={name} />}</span>
    <span className="shell-scope__label" aria-hidden="true">{title}</span>
    <SearchableLov locale={locale} label={title} value={value} disabled={disabled} hideChevron
      onChange={event => onChange(event.target.value)}>{children}</SearchableLov>
    <span className="shell-scope__chevron" aria-hidden="true"><ShellGlyph name="chevron" /></span>
  </div>
}

export function WorkspaceHelp({ locale, chapter }: { locale: Locale; chapter: string }) {
  const title = appText(locale, 'Help', 'المساعدة', 'Aide')
  const manual = appText(locale, 'index.html', 'ar/index.html', 'fr/index.html')
  const base = '/help/user-manual/' + manual
  const chapterUrl = base + '#' + chapter
  useEffect(() => {
    function openManual(event: KeyboardEvent) {
      if (event.key !== 'F1' || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || event.defaultPrevented) return
      event.preventDefault()
      if (!event.repeat) window.open(chapterUrl, '_blank', 'noopener,noreferrer')
    }
    window.addEventListener('keydown', openManual)
    return () => window.removeEventListener('keydown', openManual)
  }, [chapterUrl])
  const links = [
    { href: chapterUrl, shortcut: 'F1', label: appText(locale, 'User Manual', 'دليل المستخدم', 'Manuel utilisateur') },
    { href: base + '?search=1', label: appText(locale, 'Search Help', 'البحث في المساعدة', 'Rechercher dans l’aide') },
  ]
  return <details className="shell-help" onBlur={event => {
    if (!event.currentTarget.contains(event.relatedTarget)) event.currentTarget.open = false
  }} onKeyDown={event => {
    if (event.key === 'Escape' && event.currentTarget.open) {
      event.stopPropagation()
      event.currentTarget.open = false
      event.currentTarget.querySelector('summary')?.focus()
    }
  }}>
    <summary className="shell-tool" aria-label={title} title={title}><ShellGlyph name="help" /></summary>
    <div className="shell-popover shell-help__menu">
      {links.map(link => <a key={link.href} href={link.href} target="_blank" rel="noopener noreferrer"
        aria-keyshortcuts={link.shortcut}
        title={appText(locale, 'Opens in a new tab', 'يفتح في علامة تبويب جديدة', 'S’ouvre dans un nouvel onglet')}
        onClick={event => {
          const details = event.currentTarget.closest('details')
          if (details) {
            details.open = false
            details.querySelector('summary')?.focus()
          }
        }}>
        {link.label}<ShellGlyph name="newTab" />
      </a>)}
    </div>
  </details>
}

export function WorkspaceAccount({ locale, name, role, signOut, openDynaSettings, openEmailSettings, openChangePassword }: {
  locale: Locale; name: string; role: string; signOut: () => void; openDynaSettings?: () => void
  openEmailSettings?: () => void; openChangePassword: () => void
}) {
  const initials = name.trim().split(/\s+/).slice(0, 2).map(part => Array.from(part)[0]).join('').toUpperCase() || 'R'
  return <details className="shell-account" onBlur={event => {
    if (!event.currentTarget.contains(event.relatedTarget)) event.currentTarget.open = false
  }} onKeyDown={event => {
    if (event.key === 'Escape' && event.currentTarget.open) {
      event.stopPropagation()
      event.currentTarget.open = false
      event.currentTarget.querySelector('summary')?.focus()
    }
  }}>
    <summary aria-label={appText(locale, 'Account menu', 'قائمة الحساب', 'Menu du compte')} title={name}>
      <span className="shell-avatar" aria-hidden="true">{initials}</span>
      <span className="shell-account__identity"><b>{name}</b><small>{role}</small></span>
      <ShellGlyph name="chevron" />
    </summary>
    <div className="shell-popover shell-account__menu">
      {openEmailSettings && <button type="button" data-account-email-settings onClick={event => {
        const details = event.currentTarget.closest('details')
        if (details) {
          details.open = false
          details.querySelector('summary')?.focus()
        }
        openEmailSettings()
      }}><ShellGlyph name="mail" />{appText(locale, 'Email settings', 'إعدادات البريد الإلكتروني', 'Paramètres de messagerie')}</button>}
      {openDynaSettings && <button type="button" data-dyna-account-settings onClick={event => {
        const details = event.currentTarget.closest('details')
        if (details) {
          details.open = false
          details.querySelector('summary')?.focus()
        }
        openDynaSettings()
      }}><ShellGlyph name="settings" />{appText(locale, 'Dyna settings', 'إعدادات داينا', 'Paramètres de Dyna')}</button>}
      <button type="button" data-account-change-password onClick={event => {
        const details = event.currentTarget.closest('details')
        if (details) {
          details.open = false
          details.querySelector('summary')?.focus()
        }
        openChangePassword()
      }}><ShellGlyph name="password" />{appText(locale, 'Change password', 'تغيير كلمة المرور', 'Modifier le mot de passe')}</button>
      <button type="button" onClick={signOut}><ShellGlyph name="signout" />{appText(locale, 'Sign out', 'تسجيل الخروج', 'Se déconnecter')}</button>
    </div>
  </details>
}

export function FullscreenAction({ locale }: { locale: Locale }) {
  const [active, setActive] = useState(Boolean(document.fullscreenElement))
  const [failed, setFailed] = useState(false)
  useEffect(() => {
    const update = () => { setActive(Boolean(document.fullscreenElement)); setFailed(false) }
    document.addEventListener('fullscreenchange', update)
    return () => document.removeEventListener('fullscreenchange', update)
  }, [])
  if (!document.fullscreenEnabled) return null

  async function toggle() {
    setFailed(false)
    try {
      if (document.fullscreenElement) await document.exitFullscreen()
      else await document.documentElement.requestFullscreen()
    } catch {
      setFailed(true)
    }
  }

  const title = active ? appText(locale, 'Exit full screen', 'الخروج من ملء الشاشة', 'Quitter le plein écran')
    : appText(locale, 'Enter full screen', 'ملء الشاشة', 'Passer en plein écran')
  return <div className="shell-fullscreen">
    <button type="button" className="shell-tool" aria-pressed={active} aria-label={title} title={title} onClick={() => void toggle()}>
      <ShellGlyph name={active ? 'restore' : 'fullscreen'} />
    </button>
    {failed && <p className="shell-popover shell-fullscreen__notice" role="status">
      {appText(locale, 'The browser could not switch full screen.', 'تعذّر تغيير وضع ملء الشاشة في المتصفح.', 'Le navigateur n’a pas pu changer le mode d’affichage.')}
    </p>}
  </div>
}
