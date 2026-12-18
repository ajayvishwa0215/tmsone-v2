type Region = { countryCode?: string; currency?: string; timezone?: string; dateFormat?: string }
let active: Region = {}

// One active workspace per browser tab. Replace the entire profile on every scope change.
export function useWorkspaceRegion(organisation?: Region, branch?: Region) {
  active = {
    countryCode: organisation?.countryCode,
    currency: organisation?.currency?.trim(),
    timezone: branch?.timezone || organisation?.timezone || 'UTC',
    dateFormat: branch?.dateFormat && branch.dateFormat !== 'INHERIT' ? branch.dateFormat : organisation?.dateFormat,
  }
}

export const monthFirst = () => active.dateFormat === 'MDY'
export const workspaceCurrency = () => active.currency ?? ''
export const workspaceCountry = () => active.countryCode ?? ''
export const workspaceZone = () => active.timezone || 'UTC'
// Use the configured zone, since a fixed abbreviation can be wrong for the appointment date.
export const branchTimeLabel = (label: string) => `${label} (\u2066${workspaceZone()}\u2069)`
export const regionalLocale = (language: string) =>
  /^[A-Z]{2}$/.test(workspaceCountry()) ? language + '-' + workspaceCountry() : language

// Preserve explicitly supplied zones. Calendar-only values use UTC to avoid moving to another day.
export function regionalDate(language: string, options: Intl.DateTimeFormatOptions) {
  const timeZone = options.timeZone ?? workspaceZone()
  const mode = active.dateFormat
  if (!options.dateStyle || !mode || mode === 'AUTO' || options.dateStyle === 'full' || options.dateStyle === 'long') {
    return new Intl.DateTimeFormat(language, { ...options, timeZone, calendar: 'gregory' })
  }
  const date = new Intl.DateTimeFormat('en-GB', { timeZone, year:'numeric', month:'2-digit', day:'2-digit' })
  const time = options.timeStyle && new Intl.DateTimeFormat(language, { timeZone, timeStyle:options.timeStyle })
  function format(value: Date | number = new Date()) {
    const [day,month,year] = date.format(value).split('/')
    const result = mode === 'ISO' ? [year,month,day].join('-') : mode === 'MDY' ? [month,day,year].join('/') : [day,month,year].join('/')
    return result + (time ? ' ' + time.format(value) : '')
  }
  return { format, formatRange: (start: Date | number, end: Date | number) => format(start) + ' – ' + format(end) }
}

const clocks = new Map<string, Intl.DateTimeFormat>()
function wallTime(ms: number, zone: string) {
  let clock = clocks.get(zone)
  if (!clock) {
    clock = new Intl.DateTimeFormat('sv-SE', { timeZone: zone, year:'numeric', month:'2-digit', day:'2-digit',
      hour:'2-digit', minute:'2-digit', second:'2-digit', hourCycle:'h23', numberingSystem:'latn' })
    clocks.set(zone, clock)
  }
  return clock.format(ms).replace(' ', 'T')
}

export function localInput(value?: string | null, zone = workspaceZone()) {
  if (!value) return ''
  if (!/(Z|[+-]\d\d:\d\d)$/i.test(value)) return value.slice(0,16)
  const ms = Date.parse(value)
  return Number.isFinite(ms) ? wallTime(ms,zone).slice(0,16) : ''
}

// Convert wall time using the offset at the requested date, including seasonal changes.
// Reject nonexistent local times and prefer the earlier instant during a repeated hour.
export function branchInstant(value?: string | null, zone = workspaceZone()) {
  if (!value) return NaN
  if (/(Z|[+-]\d\d:\d\d)$/i.test(value)) return Date.parse(value)
  const target = Date.parse(value + (value.length === 10 ? 'T00:00Z' : 'Z'))
  if (!Number.isFinite(target)) return NaN
  const seconds = Math.floor(target / 1000) * 1000
  const offset = (at: number) => Date.parse(wallTime(at,zone) + 'Z') - at
  const first = seconds - offset(seconds - 86400000)
  if (first + offset(first) === seconds) return first + (target - seconds)
  const second = seconds - offset(seconds + 86400000)
  return second + offset(second) === seconds ? second + (target - seconds) : NaN
}
