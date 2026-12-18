import type { Locale } from './transport-model'

const localePreference = 'tmsone.workspace.locale'

export const languageNames: Record<Locale, string> = { en: 'English', ar: 'العربية', fr: 'Français' }

export function isLocale(value: unknown): value is Locale {
  return typeof value === 'string' && Object.hasOwn(languageNames, value)
}

export function readAppLocale(): Locale | null {
  try {
    const stored = window.localStorage.getItem(localePreference)
    return isLocale(stored) ? stored : null
  } catch {
    return null
  }
}

export function saveAppLocale(locale: Locale) {
  try {
    window.localStorage.setItem(localePreference, locale)
  } catch {
    // The selected language remains active for this tab.
  }
}

export function appText(locale: Locale, en: string, ar: string, fr: string) {
  return { en, ar, fr }[locale]
}
