import { useSyncExternalStore } from 'react'
import { appText } from './app-locale'
import type { Locale } from './transport-model'

interface BrowserInstallPrompt extends Event {
  prompt(): Promise<unknown>
}

const standalone = window.matchMedia('(display-mode: standalone)')
const listeners = new Set<() => void>()
let installPrompt: BrowserInstallPrompt | null = null

function notify() {
  listeners.forEach(listener => listener())
}

window.addEventListener('beforeinstallprompt', event => {
  event.preventDefault()
  installPrompt = event as BrowserInstallPrompt
  notify()
})
window.addEventListener('appinstalled', () => {
  installPrompt = null
  notify()
})

if ('serviceWorker' in navigator && window.isSecureContext) {
  void navigator.serviceWorker.register('/service-worker.js').catch(error => {
    console.warn('tmsOne.ai app registration was unavailable.', error)
  })
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  standalone.addEventListener('change', listener)
  return () => {
    listeners.delete(listener)
    standalone.removeEventListener('change', listener)
  }
}

function canInstall() {
  return installPrompt !== null && !standalone.matches
}

async function install() {
  const availablePrompt = installPrompt
  if (!availablePrompt) return
  installPrompt = null
  notify()
  try {
    await availablePrompt.prompt()
  } catch (error) {
    console.warn('The browser could not show the tmsOne.ai install prompt.', error)
  }
}

export function InstallAppAction({ locale }: { locale: Locale }) {
  const available = useSyncExternalStore(subscribe, canInstall)
  if (!available) return null
  return <button type="button" className="secondary install-app-action" onClick={() => void install()}>
    {appText(locale, 'Install app', 'تثبيت التطبيق', 'Installer l’application')}
  </button>
}
