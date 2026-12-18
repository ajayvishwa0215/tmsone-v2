import { useSyncExternalStore } from 'react'

const storageKey = 'tmsone.import.show-csv'
const changeEvent = 'tmsone:csv-import-visibility'
let sessionValue = false

function readVisibility() {
  try {
    return window.localStorage.getItem(storageKey) === 'true'
  } catch {
    return sessionValue
  }
}

function setVisibility(visible: boolean) {
  sessionValue = visible
  try {
    window.localStorage.setItem(storageKey, String(visible))
  } catch {
    // The current browser session can still change this display preference.
  }
  window.dispatchEvent(new Event(changeEvent))
}

function subscribe(update: () => void) {
  const onStorage = (event: StorageEvent) => { if (event.key === storageKey || event.key === null) update() }
  window.addEventListener('storage', onStorage)
  window.addEventListener(changeEvent, update)
  return () => {
    window.removeEventListener('storage', onStorage)
    window.removeEventListener(changeEvent, update)
  }
}

export function useCsvImportVisibility(): [boolean, (visible: boolean) => void] {
  return [useSyncExternalStore(subscribe, readVisibility), setVisibility]
}
