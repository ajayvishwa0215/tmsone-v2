import { useCallback, useSyncExternalStore } from 'react'

const changeEvent = 'tmsone:voice-auto-search'
const visitPreferences = new Map<string, boolean>()

function subscribe(listener: () => void) {
  window.addEventListener(changeEvent, listener)
  window.addEventListener('storage', listener)
  return () => {
    window.removeEventListener(changeEvent, listener)
    window.removeEventListener('storage', listener)
  }
}

export function useVoiceAutoSearch(scope: string) {
  const key = 'tmsone.voice-auto-search:' + scope
  const read = useCallback(() => {
    const forThisVisit = visitPreferences.get(key)
    if (forThisVisit !== undefined) return forThisVisit
    try { return localStorage.getItem(key) === 'true' } catch { return false }
  }, [key])
  const enabled = useSyncExternalStore(subscribe, read)
  function setEnabled(value: boolean) {
    try {
      localStorage.setItem(key, String(value))
      visitPreferences.delete(key)
    } catch {
      visitPreferences.set(key, value)
    }
    window.dispatchEvent(new Event(changeEvent))
  }
  return [enabled, setEnabled] as const
}

