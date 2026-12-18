const namespace = 'tmsone'
const preferenceNamespace = /^[a-z][a-z0-9-]{1,31}$/
const uuid = '[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}'
const notificationScope = new RegExp(`^:notification-receipts:${uuid}:${uuid}:${uuid}$`, 'i')
const rememberedUsernameKey = 'tmsone.sign-in.username'

function jsonMatches(value: string, check: (parsed: unknown) => boolean) {
  try {
    return check(JSON.parse(value))
  } catch {
    return false
  }
}

function legacyValueCheck(suffix: string): ((value: string) => boolean) | undefined {
  switch (suffix) {
    case '.sign-in.username':
      return value => value.length <= 120 && value.trim().length > 0 && !/[\u0000-\u001f\u007f]/.test(value)
    case '.sign-in.design':
    case '.workspace.theme':
      return value => /^[a-z][a-z0-9-]{0,31}$/.test(value)
    case '.navigation.compact':
      return value => value === 'true' || value === 'false'
    case '.navigation.sections':
      return value => jsonMatches(value, data => data !== null && typeof data === 'object' && !Array.isArray(data)
        && Object.values(data).every(item => typeof item === 'boolean'))
    default:
      if (notificationScope.test(suffix)) {
        return value => jsonMatches(value, data => Array.isArray(data) && data.every(item => typeof item === 'string'))
      }
  }
}

function legacyPreferences(storage: Storage, key: string) {
  if (!key.startsWith(namespace)) return []
  const suffix = key.slice(namespace.length)
  const valid = legacyValueCheck(suffix)
  if (!valid) return []
  const matches: { key: string, namespace: string, value: string }[] = []
  // localStorage is origin-scoped. For receipts, the suffix also contains the full account and branch scope.
  for (let index = 0; index < storage.length; index += 1) {
    const candidate = storage.key(index)
    if (candidate === null || candidate === key || !candidate.endsWith(suffix)) continue
    const previousNamespace = candidate.slice(0, candidate.length - suffix.length)
    if (!preferenceNamespace.test(previousNamespace)) continue
    const value = storage.getItem(candidate)
    if (value !== null && valid(value)) matches.push({ key: candidate, namespace: previousNamespace, value })
  }
  return matches
}

export function readStoredPreference(key: string, migrateValue?: (value: string, previousNamespace: string) => string) {
  const storage = window.localStorage
  const current = storage.getItem(key)
  if (current !== null) return current

  const matches = legacyPreferences(storage, key)
  if (matches.length !== 1) return null

  const [previous] = matches
  const value = migrateValue ? migrateValue(previous.value, previous.namespace) : previous.value
  try {
    storage.setItem(key, value)
    storage.removeItem(previous.key)
  } catch {
    // The saved value remains readable if the browser cannot migrate it.
  }
  return value
}

export function readRememberedUsername() {
  try {
    return readStoredPreference(rememberedUsernameKey, (saved, previousNamespace) => {
      const normalized = saved.toLowerCase()
      if (normalized === `${previousNamespace}.staging.admin`) return 'tmsone.staging.admin'
      if (normalized === `${previousNamespace}.admin`) return 'tmsone.admin'
      return saved
    }) ?? ''
  } catch {
    return ''
  }
}

export function writeRememberedUsername(username: string) {
  try {
    const storage = window.localStorage
    if (username) {
      storage.setItem(rememberedUsernameKey, username)
      return
    }
    const matches = legacyPreferences(storage, rememberedUsernameKey)
    if (matches.length > 1) {
      // An explicit empty preference prevents an ambiguous legacy value from returning later.
      storage.setItem(rememberedUsernameKey, '')
      return
    }
    storage.removeItem(rememberedUsernameKey)
    if (matches.length === 1) storage.removeItem(matches[0].key)
  } catch {
    // Sign-in still works when browser storage is unavailable.
  }
}
