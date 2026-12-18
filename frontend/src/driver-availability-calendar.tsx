import { regionalDate } from './regional'
import { useEffect, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { branchNow, json, nullable, text } from './fleet-management-model'
import { formatLocale, choiceLabel, formattedNumber, label, type Locale } from './transport-model'
import { Block, Empty, SelectField, Status, TextArea, TextField, choices } from './transport-ui'
import './driver-availability-calendar.css'

type AvailabilityKind = 'AVAILABLE' | 'UNAVAILABLE' | 'LEAVE'
type Driver = { id: string; code: string; name: string; shiftStart: string | null; shiftEnd: string | null }
type CalendarPeriod = {
  id: string; driverId: string; kind: AvailabilityKind; start: string; end: string; notes: string | null; version: number
}
type CalendarAssignment = {
  tripId: string; reference: string; driverId: string; role: 'PRIMARY' | 'HELPER'; start: string; end: string; status: string
}
type Calendar = { timeZone: string; from: string; to: string; drivers: Driver[]; periods: CalendarPeriod[]; assignments: CalendarAssignment[] }
type PeriodTask = { kind: 'add' } | { kind: 'edit' | 'remove'; period: CalendarPeriod }

const kinds = [
  { value: 'UNAVAILABLE', en: 'Unavailable', ar: 'غير متاح' },
  { value: 'LEAVE', en: 'Leave', ar: 'إجازة' },
  { value: 'AVAILABLE', en: 'Additional availability', ar: 'توفر إضافي' },
]
const calendarErrors: Record<string, [string, string]> = {
  CALENDAR_DATE_RANGE: ['Enter a valid start and end time. Use a period that has not already ended.', 'أدخل وقت بداية ونهاية صالحين لفترة لم تنتهِ بعد.'],
  CALENDAR_PERIOD_OVERLAP: ['This period overlaps another availability period for the driver.', 'تتداخل هذه الفترة مع فترة توفر أخرى للسائق.'],
  CALENDAR_ASSIGNMENT_CONFLICT: ['This change conflicts with a trip already assigned to the driver. Review their assignments first.', 'يتعارض هذا التغيير مع رحلة مُعيّنة للسائق. راجع التكليفات أولًا.'],
  CALENDAR_VERSION: ['This period was changed elsewhere. Close the form and refresh the calendar.', 'عُدّلت هذه الفترة من مكان آخر. أغلق النموذج وحدّث التقويم.'],
  CALENDAR_NOT_FOUND: ['This availability period is no longer in the calendar.', 'فترة التوفر هذه لم تعد موجودة في التقويم.'],
  CALENDAR_DRIVER_INVALID: ['Choose a driver from this branch.', 'اختر سائقًا من هذا الفرع.'],
}

function utcDay(date: string) { return new Date(date + 'T00:00:00Z') }
function addDays(date: string, amount: number) {
  const day = utcDay(date)
  day.setUTCDate(day.getUTCDate() + amount)
  return day.toISOString().slice(0, 10)
}
function shiftMonth(month: string, amount: number) {
  const day = utcDay(month + '-01')
  day.setUTCMonth(day.getUTCMonth() + amount)
  return day.toISOString().slice(0, 7)
}
function shownOn(item: { start: string; end: string }, date: string) {
  const midnight = (value: string) => Date.parse(value + 'T00:00:00Z')
  return Date.parse(item.start + 'Z') < midnight(addDays(date, 1)) && Date.parse(item.end + 'Z') > midnight(date)
}
function calendarError(reason: unknown, locale: Locale) {
  const message = reason instanceof ApiError && reason.code ? calendarErrors[reason.code] : undefined
  return message ? label(locale, ...message) : label(locale, 'The calendar request could not be completed. Try again.', 'تعذّر إكمال طلب التقويم. حاول مرة أخرى.')
}

export function DriverAvailabilityCalendar({ base, locale, timeZone, initialId, canUpdate, canViewTrips, onClose }: {
  base: string; locale: Locale; timeZone: string; initialId?: string; canUpdate: boolean; canViewTrips: boolean; onClose: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const now = branchNow(timeZone)
  const today = now.slice(0, 10)
  const [month, setMonth] = useState(today.slice(0, 7))
  const [selectedDate, setSelectedDate] = useState(today)
  const [selectedDriver, setSelectedDriver] = useState(initialId ?? '')
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<{ request: string; revision: number; calendar?: Calendar; error?: unknown }>()
  const [task, setTask] = useState<PeriodTask>()
  const [saved, setSaved] = useState<'saved' | 'removed'>()

  const first = month + '-01'
  const last = addDays(shiftMonth(month, 1) + '-01', -1)
  const endpoint = base + '/driver-calendar'
  const request = `${endpoint}?from=${first}&to=${last}`
  useEffect(() => {
    const controller = new AbortController()
    api<Calendar>(request, { signal: controller.signal })
      .then(calendar => { if (!controller.signal.aborted) setResult({ request, revision, calendar }) })
      .catch(error => { if (!controller.signal.aborted) setResult({ request, revision, error }) })
    return () => controller.abort()
  }, [request, revision])

  const current = result?.request === request && result.revision === revision ? result : undefined
  const calendar = current?.calendar
  const error = current?.error
  const driver = calendar?.drivers.find(item => item.id === selectedDriver) ?? calendar?.drivers[0]
  const periods = calendar?.periods.filter(item => item.driverId === driver?.id) ?? []
  const assignments = calendar?.assignments.filter(item => item.driverId === driver?.id) ?? []
  const dayPeriods = periods.filter(item => shownOn(item, selectedDate))
  const dayAssignments = assignments.filter(item => shownOn(item, selectedDate))
  const languageTag = formatLocale(locale)
  const monthName = regionalDate(languageTag, { month: 'long', year: 'numeric', timeZone: 'UTC' })
  const dateName = regionalDate(languageTag, { dateStyle: 'full', timeZone: 'UTC' })
  const weekday = regionalDate(languageTag, { weekday: 'short', timeZone: 'UTC' })
  const dateTime = regionalDate(languageTag, { dateStyle: 'medium', timeStyle: 'short', timeZone: 'UTC' })
  const dateAndTime = (value: string) => dateTime.format(new Date(value.slice(0, 16) + 'Z'))
  const monthDays = new Date(last + 'T00:00:00Z').getUTCDate()
  const leadingDays = (utcDay(first).getUTCDay() + 6) % 7
  const dayKeys = Array.from({ length: monthDays }, (_, index) => addDays(first, index))

  function changeMonth(next: string) {
    setMonth(next)
    setSelectedDate(today.startsWith(next) ? today : next + '-01')
    setSaved(undefined)
  }

  function afterWrite(outcome: 'saved' | 'removed') {
    setTask(undefined)
    setSaved(outcome)
    setRevision(value => value + 1)
  }

  return <>
    <EntryDrawer title={l('Driver availability calendar', 'تقويم توفر السائقين')} onClose={onClose} wide>
      <div className="driver-calendar" dir={locale === 'ar' ? 'rtl' : 'ltr'} data-driver-calendar>
        <div className="driver-calendar__controls">
          <SelectField title={l('Driver', 'السائق')} value={driver?.id ?? ''} disabled={!calendar?.drivers.length}
            onChange={event => { setSelectedDriver(event.target.value); setSaved(undefined) }}>
            {!driver && <option value="">{l('No driver selected', 'لم يتم اختيار سائق')}</option>}
            {calendar?.drivers.map(item => <option key={item.id} value={item.id}>{item.name} · {item.code}</option>)}
          </SelectField>
          <div className="driver-calendar__months">
            <button className="secondary" type="button" onClick={() => changeMonth(shiftMonth(month, -1))}>{l('Previous month', 'الشهر السابق')}</button>
            <button className="secondary" type="button" onClick={() => changeMonth(today.slice(0, 7))}>{l('This month', 'هذا الشهر')}</button>
            <button className="secondary" type="button" onClick={() => changeMonth(shiftMonth(month, 1))}>{l('Next month', 'الشهر التالي')}</button>
          </div>
        </div>
        <p className="tr-note">{l('Times use the branch time zone.', 'تُعرض الأوقات حسب المنطقة الزمنية للفرع.')} <bdi>{calendar?.timeZone ?? timeZone}</bdi>
          {driver?.shiftStart && driver.shiftEnd && <> · {l('Regular shift', 'الوردية المعتادة')} <bdi>{driver.shiftStart.slice(0, 5)} – {driver.shiftEnd.slice(0, 5)}</bdi></>}</p>
        {saved && <p className="tr-success" role="status">{saved === 'saved' ? l('Availability period saved.', 'تم حفظ فترة التوفر.')
          : l('Availability period removed.', 'تمت إزالة فترة التوفر.')}</p>}
        {error ? <div className="tr-error" role="alert">
          <p>{calendarError(error, locale)}</p><button type="button" className="small-button" onClick={() => setRevision(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>
        </div> : !calendar ? <p role="status">{l('Loading driver calendar…', 'جارٍ تحميل تقويم السائق…')}</p>
          : !driver ? <Empty locale={locale}>{l('Add a driver to view their calendar.', 'أضف سائقًا لعرض تقويمه.')}</Empty>
          : <>
            <Block title={monthName.format(utcDay(first))} className="driver-calendar__month"
              actions={canUpdate && <button className="primary" type="button" onClick={() => setTask({ kind: 'add' })}>
                {l('Add availability period', 'إضافة فترة توفر')}
              </button>}>
              <ul className="driver-calendar__legend" aria-label={l('Calendar legend', 'دليل التقويم')}>
                {canViewTrips && <li data-kind="assignment">{l('Trip assignments', 'تكليفات الرحلات')}</li>}
                <li data-kind="period">{l('Availability periods', 'فترات التوفر')}</li>
              </ul>
              <div className="driver-calendar__weekdays" aria-hidden="true">
                {Array.from({ length: 7 }, (_, index) => <span key={index}>{weekday.format(utcDay(addDays(first, index - leadingDays)))}</span>)}
              </div>
              <ul className="driver-calendar__days" aria-label={monthName.format(utcDay(first))}>
                {Array.from({ length: leadingDays }, (_, index) => <li key={'space-' + index} aria-hidden="true" />)}
                {dayKeys.map((date, index) => {
                  const tripCount = assignments.filter(row => shownOn(row, date)).length
                  const periodCount = periods.filter(row => shownOn(row, date)).length
                  const countLabel = [dateName.format(utcDay(date)), canViewTrips && l(`Trip assignments ${tripCount}`, `تكليفات الرحلات ${formattedNumber(tripCount, locale)}`),
                    l(`Availability periods ${periodCount}`, `فترات التوفر ${formattedNumber(periodCount, locale)}`)].filter(Boolean).join(' · ')
                  return <li key={date}><button type="button" data-date={date} aria-label={countLabel} aria-pressed={date === selectedDate}
                    aria-current={date === today ? 'date' : undefined} onClick={() => setSelectedDate(date)}>
                    <span className="driver-calendar__day-number">{formattedNumber(index + 1, locale)}</span>
                    <span className="driver-calendar__day-counts" aria-hidden="true">
                      {!!tripCount && <span data-kind="assignment">{formattedNumber(tripCount, locale)}</span>}
                      {!!periodCount && <span data-kind="period">{formattedNumber(periodCount, locale)}</span>}
                    </span>
                  </button></li>
                })}
              </ul>
            </Block>
            <Block title={dateName.format(utcDay(selectedDate))} className="driver-calendar__agenda">
              {!dayPeriods.length && !dayAssignments.length && <Empty locale={locale}>{l('There are no calendar entries for this day.', 'لا توجد سجلات في التقويم لهذا اليوم.')}</Empty>}
              {!!(dayPeriods.length || dayAssignments.length) && <ul className="driver-calendar__entries">
                {dayPeriods.map(period => <li key={period.id} data-calendar-period={period.kind}>
                  <div><strong>{choiceLabel(kinds, period.kind, locale)}</strong>
                    <small><bdi>{dateAndTime(period.start)}</bdi> – <bdi>{dateAndTime(period.end)}</bdi></small>
                    {period.notes && <p>{period.notes}</p>}</div>
                  {canUpdate && period.end.slice(0, 16) > now && <div className="tr-actions">
                    <button type="button" className="small-button" onClick={() => setTask({ kind: 'edit', period })}>{l('Edit period', 'تعديل الفترة')}</button>
                    <button type="button" className="small-button" onClick={() => setTask({ kind: 'remove', period })}>{l('Remove period', 'إزالة الفترة')}</button>
                  </div>}
                </li>)}
                {dayAssignments.map(assignment => <li key={assignment.tripId + ':' + assignment.role} data-calendar-assignment={assignment.role}>
                  <div><strong><bdi>{assignment.reference}</bdi> · {assignment.role === 'PRIMARY' ? l('Primary driver', 'السائق الأساسي') : l('Co-driver', 'السائق المساعد')}</strong>
                    <small><bdi>{dateAndTime(assignment.start)}</bdi> – <bdi>{dateAndTime(assignment.end)}</bdi></small></div>
                  <Status value={assignment.status} locale={locale} />
                </li>)}
              </ul>}
            </Block>
          </>}
      </div>
    </EntryDrawer>
    {canUpdate && driver && task && <PeriodEditor endpoint={endpoint} task={task} date={selectedDate}
      driver={driver} locale={locale} onClose={() => setTask(undefined)} onSaved={afterWrite} />}
  </>
}

function PeriodEditor({ endpoint, task, date, driver, locale, onClose, onSaved }: {
  endpoint: string; task: PeriodTask; date: string; driver: Driver; locale: Locale;
  onClose: () => void; onSaved: (outcome: 'saved' | 'removed') => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const period = task.kind === 'add' ? undefined : task.period
  const removing = task.kind === 'remove'
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving) return
    const fields = new FormData(event.currentTarget)
    const start = text(fields, 'start')
    const end = text(fields, 'end')
    if (!removing && start >= end) {
      setError(l('The end must be after the start.', 'يجب أن تكون النهاية بعد البداية.'))
      return
    }
    setSaving(true)
    setError('')
    try {
      if (removing && period) {
        await api(endpoint + '/' + period.id + '?version=' + period.version, { method: 'DELETE' })
      } else {
        const input = { version: period?.version, driverId: driver.id, kind: text(fields, 'kind'), start, end, notes: nullable(fields, 'notes') }
        await api(period ? endpoint + '/' + period.id : endpoint, json(period ? 'PUT' : 'POST', input))
      }
      onSaved(removing ? 'removed' : 'saved')
    } catch (reason) { setError(calendarError(reason, locale)) }
    finally { setSaving(false) }
  }

  return <EntryDrawer title={removing ? l('Remove availability period', 'إزالة فترة التوفر')
    : period ? l('Edit availability period', 'تعديل فترة التوفر') : l('Add availability period', 'إضافة فترة توفر')}
    description={`${driver.name} · ${driver.code}`} busy={saving} onClose={onClose}>
    <form onSubmit={submit} data-calendar-period-form>
      {removing ? <p>{l('Remove this period from the driver’s availability calendar?', 'هل تريد إزالة هذه الفترة من تقويم توفر السائق؟')}</p>
        : <fieldset className="tr-grid fleet-fieldset" disabled={saving}>
          <SelectField title={l('Availability type', 'نوع التوفر')} name="kind" defaultValue={period?.kind ?? 'UNAVAILABLE'} wide>
            {choices(kinds, locale)}
          </SelectField>
          <TextField type="datetime-local" title={l('Starts', 'البداية')} name="start" defaultValue={period?.start.slice(0, 16) ?? date + 'T00:00'} required />
          <TextField type="datetime-local" title={l('Ends', 'النهاية')} name="end" defaultValue={period?.end.slice(0, 16) ?? addDays(date, 1) + 'T00:00'} required />
          <TextArea title={l('Notes', 'ملاحظات')} name="notes" defaultValue={period?.notes ?? ''} maxLength={2000} />
        </fieldset>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={saving}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{removing ? l('Remove period', 'إزالة الفترة') : l('Save availability period', 'حفظ فترة التوفر')}</button>
      </div>
    </form>
  </EntryDrawer>
}
