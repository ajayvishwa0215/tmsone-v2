import { regionalDate } from './regional'
import { useEffect, useState } from 'react'
import { api } from './api'
import { WorkspaceRegister } from './commercial-register'
import { formatLocale, errorText, formattedNumber, label, type Locale } from './transport-model'
import { Empty, Status } from './transport-ui'
import './digital-driver-schedule.css'

type View = 'daily' | 'weekly' | 'monthly'
type ScheduledTrip = {
  id: string; reference: string; status: string; driverId: string; helperId?: string | null;
  vehicleCode?: string | null; vehicleName?: string | null; cargoDescription?: string | null;
  startAt: string; endAt?: string | null; origin?: string | null; destination?: string | null;
}
type Schedule = { businessDate: string; trips: ScheduledTrip[] }
const views: { value: View; en: string; ar: string }[] = [
  { value: 'daily', en: 'Daily', ar: 'يومي' },
  { value: 'weekly', en: 'Weekly', ar: 'أسبوعي' },
  { value: 'monthly', en: 'Monthly', ar: 'شهري' },
]

function asDate(day: string) { return new Date(day + 'T00:00:00Z') }
function dayKey(date: Date) { return date.toISOString().slice(0, 10) }
function plusDays(day: string, amount: number) {
  const date = asDate(day)
  date.setUTCDate(date.getUTCDate() + amount)
  return dayKey(date)
}
function plusMonths(monthStart: string, amount: number) {
  const date = asDate(monthStart)
  date.setUTCMonth(date.getUTCMonth() + amount)
  return dayKey(date)
}
function mondayOffset(date: Date) { return (date.getUTCDay() + 6) % 7 }
function onDay(trip: ScheduledTrip, day: string) {
  return trip.startAt.slice(0, 10) === day ||
    (trip.startAt.slice(0, 10) < day && Boolean(trip.endAt && Date.parse(trip.endAt + 'Z') > asDate(day).getTime()))
}

export function DigitalDriverSchedule({ base, locale, businessDate, driverId, version, selectedTrip, onOpen }: {
  base: string; locale: Locale; businessDate: string; driverId?: string | null; version: number;
  selectedTrip?: string; onOpen: (id: string) => void;
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [view, setView] = useState<View>('daily')
  const [date, setDate] = useState(businessDate)
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ request: string; data?: Schedule; error?: unknown }>()
  const day = asDate(date)
  const first = view === 'daily' ? date : view === 'weekly' ? plusDays(date, -mondayOffset(day)) : date.slice(0, 7) + '-01'
  const last = view === 'daily' ? first : view === 'weekly' ? plusDays(first, 6) : plusDays(plusMonths(first, 1), -1)
  const endpoint = `${base}/schedule?from=${first}&to=${last}`
  const request = `${endpoint}/${version}/${revision}`

  useEffect(() => {
    function refreshOnReturn() {
      if (document.visibilityState === 'visible') setRevision(value => value + 1)
    }
    document.addEventListener('visibilitychange', refreshOnReturn)
    return () => document.removeEventListener('visibilitychange', refreshOnReturn)
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    api<Schedule>(endpoint, { signal: controller.signal }).then(data => {
      if (!controller.signal.aborted) setResult({ request, data })
    }).catch(error => {
      if (!controller.signal.aborted) setResult({ request, error })
    })
    return () => controller.abort()
  }, [endpoint, request])

  const current = result?.request === request ? result : undefined
  const today = current?.data?.businessDate ?? businessDate
  const formatterLocale = formatLocale(locale)
  const fullDate = regionalDate(formatterLocale, { dateStyle: 'full', timeZone: 'UTC' })
  const mediumDate = regionalDate(formatterLocale, { dateStyle: 'medium', timeZone: 'UTC' })
  const fullMonth = regionalDate(formatterLocale, { year: 'numeric', month: 'long', timeZone: 'UTC' })
  const weekday = regionalDate(formatterLocale, { weekday: 'short', timeZone: 'UTC' })
  const time = regionalDate(formatterLocale, { timeStyle: 'short', timeZone: 'UTC' })
  const dateAndTime = regionalDate(formatterLocale, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })
  const range = view === 'daily' ? fullDate.format(day) : view === 'monthly' ? fullMonth.format(day)
    : mediumDate.formatRange(asDate(first), asDate(last))
  const dayCount = view === 'daily' ? 1 : view === 'weekly' ? 7 : asDate(last).getUTCDate()
  const dayKeys = Array.from({ length: dayCount }, (_, index) => plusDays(first, index))
  const trips = current?.data?.trips ?? []
  const calendarDays = dayKeys.map(key => ({ key, trips: trips.filter(trip => onDay(trip, key)) }))
  const agenda = view === 'weekly' ? calendarDays.filter(item => item.trips.length) : calendarDays.filter(item => item.key === date && item.trips.length)

  function move(by: number) {
    setDate(view === 'monthly' ? plusMonths(first, by) : plusDays(date, view === 'weekly' ? by * 7 : by))
  }

  function showDay(key: string) {
    setDate(key)
    if (view === 'weekly') setView('daily')
  }

  function timeOn(value: string, key: string) {
    return (value.slice(0, 10) === key ? time : dateAndTime).format(new Date(value + 'Z'))
  }

  return <WorkspaceRegister title={l('My schedule', 'جدولي')} className="driver-schedule">
    <section data-driver-schedule={view} aria-label={l('Driver schedule', 'جدول السائق')}>
      <div className="driver-schedule__toolbar">
        <div className="driver-schedule__views" role="group" aria-label={l('Schedule view', 'طريقة عرض الجدول')}>
          {views.map(item => <button className={view === item.value ? 'primary' : 'secondary'} type="button" key={item.value}
            data-schedule-view={item.value} aria-pressed={view === item.value} onClick={() => setView(item.value)}>{label(locale, item.en, item.ar)}</button>)}
        </div>
        <div className="driver-schedule__period" role="group" aria-label={l('Navigate schedule', 'التنقل في الجدول')}>
          <button className="small-button" type="button" data-schedule-previous onClick={() => move(-1)}
            aria-label={view === 'daily' ? l('Previous day', 'اليوم السابق') : view === 'weekly' ? l('Previous week', 'الأسبوع السابق') : l('Previous month', 'الشهر السابق')}>
            <span aria-hidden="true">{locale === 'ar' ? '›' : '‹'}</span>
          </button>
          <strong aria-live="polite" data-schedule-period>{range}</strong>
          <button className="small-button" type="button" data-schedule-next onClick={() => move(1)}
            aria-label={view === 'daily' ? l('Next day', 'اليوم التالي') : view === 'weekly' ? l('Next week', 'الأسبوع التالي') : l('Next month', 'الشهر التالي')}>
            <span aria-hidden="true">{locale === 'ar' ? '‹' : '›'}</span>
          </button>
          <button className="secondary" type="button" data-schedule-today onClick={() => setDate(today)}>{l('Today', 'اليوم')}</button>
        </div>
      </div>

      {current?.error ? <p className="tr-error" role="alert">
        {errorText(current.error, locale)} <button type="button" className="small-button" onClick={() => setRevision(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>
      </p> : !current?.data ? <p role="status">{l('Loading schedule…', 'جارٍ تحميل الجدول…')}</p> : <>
        {view === 'monthly' && <div className="driver-schedule__weekdays" aria-hidden="true">
          {Array.from({ length: 7 }, (_, index) => {
            const key = plusDays(first, index - mondayOffset(asDate(first)))
            return <span key={key}>{weekday.format(asDate(key))}</span>
          })}
        </div>}
        {view !== 'daily' && <ul className="driver-schedule__days" aria-label={range}>
          {view === 'monthly' && Array.from({ length: mondayOffset(asDate(first)) }, (_, index) => <li aria-hidden="true" key={'empty-' + index} />)}
          {calendarDays.map(({ key, trips }) => {
            const cell = asDate(key)
            const count = formattedNumber(trips.length, locale)
            return <li key={key}><button type="button" data-schedule-day={key} aria-current={key === today ? 'date' : undefined}
              aria-pressed={view === 'monthly' ? key === date : undefined} onClick={() => showDay(key)}
              aria-label={`${fullDate.format(cell)} · ${l('Trips', 'الرحلات')} ${count}`}>
              {view === 'weekly' && <small>{weekday.format(cell)}</small>}
              <span>{formattedNumber(cell.getUTCDate(), locale)}</span>
              {trips.length > 0 && <small className="driver-schedule__day-count" aria-hidden="true">{count}</small>}
            </button></li>
          })}
        </ul>}
        {view === 'monthly' && <h3 className="driver-schedule__day-heading">{fullDate.format(day)}</h3>}
        {!agenda.length ? <Empty locale={locale}>{view === 'weekly' ? l('No trips scheduled this week.', 'لا توجد رحلات مجدولة هذا الأسبوع.')
          : l('No trips scheduled for this day.', 'لا توجد رحلات مجدولة لهذا اليوم.')}</Empty> : agenda.map(item => <section key={item.key}
          className="driver-schedule__agenda" aria-label={fullDate.format(asDate(item.key))}>
          {view === 'weekly' && <h3>{fullDate.format(asDate(item.key))}</h3>}
          <ul className="driver-trip-list">
            {item.trips.map(trip => <li key={trip.id}>
              <button className="driver-trip" type="button" data-scheduled-trip={trip.id} onClick={() => onOpen(trip.id)}
                aria-haspopup="dialog" aria-expanded={selectedTrip === trip.id} aria-controls={selectedTrip === trip.id ? 'driver-trip-detail' : undefined}>
                <span>
                  <strong><bdi>{trip.reference}</bdi></strong>
                  <small><time dateTime={trip.startAt}>{timeOn(trip.startAt, item.key)}</time>
                    {trip.endAt && <> – <time dateTime={trip.endAt}>{timeOn(trip.endAt, item.key)}</time></>}
                    {trip.helperId === driverId && <> · {l('Co-driver', 'السائق المساعد')}</>}</small>
                  {(trip.origin || trip.destination) && <small><bdi>{trip.origin || trip.destination}</bdi>
                    {trip.origin && trip.destination && trip.origin !== trip.destination && <>{l(' → ', ' ← ')}<bdi>{trip.destination}</bdi></>}</small>}
                  {(trip.vehicleCode || trip.vehicleName || trip.cargoDescription) && <small>
                    <bdi>{trip.vehicleCode || trip.vehicleName}</bdi>
                    {(trip.vehicleCode || trip.vehicleName) && trip.cargoDescription && ' · '}{trip.cargoDescription}</small>}
                </span>
                <Status locale={locale} value={trip.status} />
              </button>
            </li>)}
          </ul>
        </section>)}
      </>}
    </section>
  </WorkspaceRegister>
}
