import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { appText } from './app-locale'
import { readStoredPreference } from './stored-preferences'
import type { Locale } from './transport-model'
import './workspace-theme.css'

const themeKey = 'tmsone.workspace.theme'
const preferenceQuery = '(prefers-color-scheme: dark)'
const options = [
  { id: 'slate', en: 'tmsOne.ai Slate', ar: 'أردوازي tmsOne.ai', fr: 'Ardoise tmsOne.ai', browser: '#283851' },
  { id: 'light', en: 'Harbour Blue', ar: 'أزرق الميناء', fr: 'Bleu portuaire', browser: '#11336f' },
  { id: 'teal', en: 'Coastal Teal', ar: 'أخضر ساحلي', fr: 'Bleu sarcelle', browser: '#114846' },
  { id: 'dark', en: 'Midnight', ar: 'منتصف الليل', fr: 'Minuit', browser: '#111b2a' },
  { id: 'ink-brass', en: 'Ink & Brass', ar: 'الحبر والنحاس الأصفر', fr: 'Encre et laiton', browser: '#141b28' },
  { id: 'porcelain', en: 'Porcelain', ar: 'الخزف', fr: 'Porcelaine', browser: '#45413d' },
  { id: 'bordeaux', en: 'Bordeaux', ar: 'بوردو', fr: 'Bordeaux', browser: '#321d29' },
  { id: 'dune-copper', en: 'Dune Copper', ar: 'نحاس الكثبان', fr: 'Dune cuivrée', browser: '#382620' },
  { id: 'arctic-glass', en: 'Arctic Glass', ar: 'الزجاج القطبي', fr: 'Verre polaire', browser: '#ecf4fc' },
  { id: 'system', en: 'Match system', ar: 'حسب النظام', fr: 'Utiliser le thème du système', browser: '#11336f' },
] as const
type ThemeChoice = (typeof options)[number]['id']
const defaultTheme: ThemeChoice = 'slate'

function readTheme(): ThemeChoice {
  try {
    const saved = readStoredPreference(themeKey)
    return options.find(option => option.id === saved)?.id ?? defaultTheme
  } catch {
    // The theme remains selectable when browser storage is unavailable.
  }
  return defaultTheme
}

function applyTheme(choice: ThemeChoice, prefersDark: boolean) {
  const active = choice === 'system' ? (prefersDark ? 'dark' : 'light') : choice
  document.documentElement.dataset.theme = active
  const color = options.find(option => option.id === active)?.browser
  if (color) document.querySelector('meta[name="theme-color"]')?.setAttribute('content', color)
}

applyTheme(readTheme(), window.matchMedia(preferenceQuery).matches)

export function WorkspaceThemeButton({ locale }: { locale: Locale }) {
  const [choice, setChoice] = useState(readTheme)
  const [open, setOpen] = useState(false)
  const wrapper = useRef<HTMLDivElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const menu = useRef<HTMLDivElement>(null)
  const name = appText(locale, 'Theme', 'المظهر', 'Thème')

  useLayoutEffect(() => {
    const preference = window.matchMedia(preferenceQuery)
    const update = () => applyTheme(choice, preference.matches)
    update()
    preference.addEventListener('change', update)
    return () => preference.removeEventListener('change', update)
  }, [choice])

  useLayoutEffect(() => {
    const popup = menu.current
    if (!open || !popup) return

    const viewport = window.visualViewport
    const fit = () => {
      const left = (viewport?.offsetLeft ?? 0) + 8
      const bottom = (viewport?.offsetTop ?? 0) + (viewport?.height ?? window.innerHeight) - 8
      const width = Math.max(0, (viewport?.width ?? window.innerWidth) - 16)
      popup.style.maxInlineSize = `${width}px`
      popup.style.translate = 'none'
      const bounds = popup.getBoundingClientRect()
      const edge = Math.min(Math.max(bounds.left, left), left + width - bounds.width)
      popup.style.translate = `${edge - bounds.left}px`
      popup.style.maxBlockSize = `${Math.max(0, bottom - bounds.top)}px`
    }
    fit()
    window.addEventListener('resize', fit)
    viewport?.addEventListener('resize', fit)
    viewport?.addEventListener('scroll', fit)
    return () => {
      window.removeEventListener('resize', fit)
      viewport?.removeEventListener('resize', fit)
      viewport?.removeEventListener('scroll', fit)
    }
  }, [open])

  useEffect(() => {
    if (!open) return

    const onPointerDown = (event: PointerEvent) => {
      if (event.target instanceof Node && !wrapper.current?.contains(event.target)) setOpen(false)
    }
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape' && document.activeElement && wrapper.current?.contains(document.activeElement)) {
        setOpen(false)
        trigger.current?.focus()
      }
    }
    document.addEventListener('pointerdown', onPointerDown)
    document.addEventListener('keydown', onKeyDown)
    return () => {
      document.removeEventListener('pointerdown', onPointerDown)
      document.removeEventListener('keydown', onKeyDown)
    }
  }, [open])

  const select = (next: ThemeChoice) => {
    setChoice(next)
    try {
      window.localStorage.setItem(themeKey, next)
    } catch {
      // The selected theme still applies to the current page.
    }
    setOpen(false)
    trigger.current?.focus()
  }

  return <div ref={wrapper} className="workspace-theme" onBlur={event => {
    const next = event.relatedTarget
    if (next instanceof Node && !event.currentTarget.contains(next)) setOpen(false)
  }}>
    <button ref={trigger} type="button" className="shell-tool workspace-theme-trigger" title={name} aria-label={name}
      aria-expanded={open} onClick={() => setOpen(value => !value)}>
      <span aria-hidden="true" className="workspace-theme-swatch" data-palette={choice} />
    </button>
    {open && <div ref={menu} className="workspace-theme-menu" role="group" aria-label={name}>
      <span className="workspace-theme-heading">{name}</span>
      {options.map(option => <button type="button" className="workspace-theme-option" key={option.id} aria-pressed={choice === option.id}
        onClick={() => select(option.id)}>
        <span className="workspace-theme-swatch" aria-hidden="true" data-palette={option.id} />
        <bdi className="workspace-theme-label">{option[locale]}</bdi>
        {option.id === defaultTheme && <span className="workspace-theme-default">
          {appText(locale, 'Default', 'افتراضي', 'Par défaut')}
        </span>}
        {choice === option.id && <span className="workspace-theme-check" aria-hidden="true">✓</span>}
      </button>)}
    </div>}
  </div>
}
