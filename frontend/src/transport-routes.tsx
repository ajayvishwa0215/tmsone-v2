import { branchInstant } from './regional'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api } from './api'
import { RecordHistoryButton } from './record-history'
import { body, choiceLabel, displayTime, errorText, formattedNumber, label, money, objectives } from './transport-model'
import type { Lookups, Route, Trip } from './transport-model'
import type { WorkspaceActions } from './transport-orders'
import { Block, Empty, Facts, SelectField, TextField, choices } from './transport-ui'
import { RouteComparisonChart, RouteStopMap } from './transport-route-preview'
import { LinehaulPlanner, TripRoadMap } from './transport-linehaul'

type RouteDraft = { key: string; routeName: string; distanceKm: string; durationMinutes: string; emptyKm: string; tolls: string; fuel: string }

const routeObjectives = [...objectives, { value: 'COST', en: 'Lowest fuel and tolls', ar: 'أقل تكلفة للوقود والرسوم' }]

function makeDraft(route?: Route | null): RouteDraft {
  return {
    key: crypto.randomUUID(), routeName: route?.routeName ?? '', distanceKm: route ? String(route.distanceKm) : '',
    durationMinutes: route ? String(route.durationMinutes) : '', emptyKm: String(route?.emptyKm ?? 0),
    tolls: String(route?.tolls ?? 0), fuel: String(route?.fuel ?? 0),
  }
}

function routeCandidate(draft: RouteDraft, objective: string): Route {
  return {
    routeName: draft.routeName.trim(),
    distanceKm: Number(draft.distanceKm),
    durationMinutes: Number(draft.durationMinutes),
    emptyKm: Number(draft.emptyKm),
    tolls: Number(draft.tolls),
    fuel: Number(draft.fuel),
    objective,
  }
}

function dateValue(value?: string | null) {
  if (!value) return null
  const ms = branchInstant(value)
  return Number.isNaN(ms) ? null : ms
}

function BackwardDispatchPreview({ appointment, duration, planned, locale }: {
  appointment: number; duration: number; planned: number | null; locale: WorkspaceActions['locale']
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [buffer, setBuffer] = useState('0')
  const minutes = Number(buffer)
  const valid = Number.isInteger(minutes) && minutes >= 0 && minutes <= 1440
  const appointmentTime = new Date(appointment).toISOString()
  const dispatch = valid ? new Date(appointment - (duration + minutes) * 60_000).toISOString() : null
  const gap = dispatch && planned !== null ? Math.round((new Date(dispatch).valueOf() - planned) / 60_000) : null

  return <details className="tr-inset route-backward-plan">
    <summary>{l('Plan backward from the final appointment', 'التخطيط العكسي من الموعد النهائي')}</summary>
    <TextField title={l('Extra time buffer (minutes)', 'هامش الوقت الإضافي (بالدقائق)')} type="number" min="0" max="1440" step="1"
      value={buffer} onChange={event => setBuffer(event.target.value)} />
    <Facts entries={[
      { label: l('Final appointment', 'الموعد النهائي'), value: <time dateTime={appointmentTime}>{displayTime(appointmentTime, locale)}</time> },
      { label: l('Latest estimated dispatch', 'آخر وقت تقديري للإرسال'), value: dispatch ?
        <time dateTime={dispatch} className="route-backward-departure">{displayTime(dispatch, locale)}</time> : '—' },
    ]} />
    {!valid && <p className="tr-error" role="alert">{l('Enter a whole number from 0 to 1,440.', 'أدخل عدداً صحيحاً من ٠ إلى ١٤٤٠.')}</p>}
    {gap !== null && <p className="tr-note">{gap < 0
      ? l(`The planned departure is ${formattedNumber(-gap, locale)} minutes after that time.`, `تتأخر المغادرة المخططة ${formattedNumber(-gap, locale)} دقيقة عن ذلك الوقت.`)
      : l(`The planned departure allows ${formattedNumber(gap, locale)} additional minutes.`, `تتيح المغادرة المخططة ${formattedNumber(gap, locale)} دقيقة إضافية.`)}</p>}
    <p className="tr-note">{l('This estimate uses the selected route duration and the extra buffer. Review the trip sheet and confirm stop windows and resources before changing dispatch.',
      'يستخدم التقدير مدة المسار المحدد والهامش الإضافي. راجع ورقة الرحلة وتحقق من أوقات المحطات والموارد قبل تغيير الإرسال.')}</p>
  </details>
}

function RouteComparison({ trip, base, locale, currency, canUpdate, refresh }:
  Pick<WorkspaceActions, 'base' | 'locale' | 'currency' | 'canUpdate' | 'refresh'> & { trip: Trip }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [objective, setObjective] = useState(trip.route?.objective ?? 'BALANCED')
  const [drafts, setDrafts] = useState([makeDraft(trip.route), makeDraft()])
  const [ranked, setRanked] = useState<Route[]>([])
  const [selected, setSelected] = useState(0)
  const results = useRef<HTMLDivElement>(null)
  const input = useRef<HTMLDivElement>(null)
  const [error, setError] = useState('')
  const [saveError, setSaveError] = useState('')
  const [saving, setSaving] = useState(false)
  const [saved, setSaved] = useState(false)
  const [fuelPrice, setFuelPrice] = useState('')
  const [fuelEconomy, setFuelEconomy] = useState('')
  const maySave = canUpdate && ['DRAFT', 'PLANNED'].includes(trip.status)
  const finalStop = trip.stops.at(-1)
  const start = dateValue(trip.plannedDispatchAt)
  const lastAppointment = dateValue(finalStop?.appointmentAt)
  const etaFor = (candidate: Route) => start === null ? null : new Date(start + candidate.durationMinutes * 60000).toISOString()
  const lateFor = (candidate: Route) => start === null || lastAppointment === null ? null : Math.round((start + candidate.durationMinutes * 60000 - lastAppointment) / 60000)
  const active = ranked[selected] ?? trip.route
  const late = active ? lateFor(active) : null
  const n = (value: number) => formattedNumber(value, locale)

  useEffect(() => {
    if (ranked.length) results.current?.focus()
  }, [ranked])

  function clearComparison() {
    setRanked([])
    setSelected(0)
    setSaveError('')
    setSaved(false)
  }

  function update(key: string, field: keyof Omit<RouteDraft, 'key'>, value: string) {
    setDrafts(items => items.map(item => item.key === key ? { ...item, [field]: value } : item))
    clearComparison()
  }

  function compare(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const candidates = drafts.filter(draft => draft.routeName.trim() || draft.distanceKm || draft.durationMinutes).map(draft => routeCandidate(draft, objective))
    setError('')
    setSaveError('')
    setSaved(false)
    setSelected(0)
    if (!candidates.length || candidates.some(candidate => !candidate.routeName || candidate.distanceKm <= 0
        || !Number.isInteger(candidate.durationMinutes) || candidate.durationMinutes <= 0 || candidate.emptyKm > candidate.distanceKm)) {
      setRanked([])
      setError(l('Enter a name, positive distance, and duration for each route. Empty distance cannot exceed total distance.', 'أدخل الاسم والمسافة الموجبة والمدة لكل مسار. لا يجوز أن تتجاوز المسافة الفارغة إجمالي المسافة.'))
      return
    }
    const maxCost = Math.max(1, ...candidates.map(item => item.fuel + item.tolls))
    const maxTime = Math.max(...candidates.map(item => item.durationMinutes))
    const score = (item: Route) => {
      switch (objective) {
        case 'FUEL': return item.fuel
        case 'FASTEST': return item.durationMinutes
        case 'TOLLS': return item.tolls
        case 'COST': return item.fuel + item.tolls
        default: return (lateFor(item) ?? 0) > 0 ? 2 + (lateFor(item) ?? 0) / maxTime
          : 0.55 * ((item.fuel + item.tolls) / maxCost) + 0.45 * (item.durationMinutes / maxTime)
      }
    }
    setRanked(candidates.sort((left, right) => score(left) - score(right)
      || (left.fuel + left.tolls) - (right.fuel + right.tolls) || left.durationMinutes - right.durationMinutes))
  }

  async function choose(route: Route) {
    setSaving(true)
    setSaveError('')
    setSaved(false)
    try {
      await api(`${base}/trips/${trip.id}/route`, body('PUT', route))
      setSaved(true)
      refresh()
    } catch (failure) {
      setSaveError(errorText(failure, locale))
    } finally {
      setSaving(false)
    }
  }

  return <>
    <Block title={l('Ranked route alternatives', 'بدائل المسار مرتبة')} className="route-comparison-panel"
        actions={<button type="button" className="small-button" onClick={() => input.current?.focus()}>
          {l('Edit estimates', 'تعديل التقديرات')}
        </button>}>
        <div ref={results} className="transport-route-results" role="region" tabIndex={-1} aria-label={l('Ranked route alternatives', 'بدائل المسار مرتبة')}>
          {saveError && <p className="tr-error" role="alert">{saveError}</p>}
          {saved && <p className="tr-success" role="status">{l('Route saved to trip sheet.', 'تم حفظ المسار في ورقة الرحلة.')}</p>}
          {active ? <div className="route-selection-card">
            <div className="route-selection-heading">
              <b>{ranked.length > 1 ? selected === 0 ? l('Recommended route', 'المسار الموصى به') : l('Alternative', 'البديل') + ' ' + n(selected + 1)
                : ranked.length === 1 ? l('Only estimate', 'التقدير الوحيد') : l('Saved route', 'المسار المحفوظ')}</b>
            </div>
            <h3><bdi>{active.routeName}</bdi></h3>
            <p>{choiceLabel(routeObjectives, active.objective, locale)}</p>
            <Facts entries={[
              { label: l('Distance / empty km', 'المسافة / كم فارغ'), value: `${n(active.distanceKm)} / ${formattedNumber(active.emptyKm, locale)}` },
              { label: l('Duration', 'المدة'), value: `${n(active.durationMinutes)} ${l('min', 'د')}` },
              { label: l('Fuel estimate', 'تقدير الوقود'), value: money(active.fuel, locale, currency) },
              { label: l('Estimated tolls', 'الرسوم التقديرية'), value: money(active.tolls, locale, currency) },
              { label: l('Estimated arrival', 'الوصول المتوقع'), value: displayTime(etaFor(active), locale) },
              { label: l('Final appointment', 'الموعد النهائي'), value: late === null ? '—' : late > 0
                ? <span className="tr-danger">{n(late)} {l('min late', 'د تأخير')}</span>
                : `${n(Math.abs(late))} ${l('min buffer', 'د هامش')}` },
            ]} />
            {lastAppointment !== null && <BackwardDispatchPreview appointment={lastAppointment} duration={active.durationMinutes}
              planned={start} locale={locale} />}
            {ranked.length > 0 && <div className="route-selection-actions">
              {maySave ? <button type="button" className="primary" onClick={() => void choose(active)} disabled={saving}>
                {l('Use this route', 'استخدم هذا المسار')}
              </button> : <small className="tr-secondary">{l('Read only', 'للقراءة فقط')}</small>}
            </div>}
          </div> : <Empty locale={locale}>{l('No route estimates for this trip.', 'لا توجد تقديرات مسار لهذه الرحلة.')}</Empty>}
          {ranked.length > 1 && <RouteComparisonChart routes={ranked} selected={selected} onSelect={setSelected} locale={locale} currency={currency} />}
          <p className="tr-note">{ranked.length
            ? l('Ranking uses the entered route estimates. Arrival times use the planned departure and estimated duration.', 'يعتمد الترتيب على تقديرات المسار المدخلة. وتحتسب أوقات الوصول من المغادرة المخططة والمدة المقدرة.')
            : l('Enter at least two estimates to see a recommendation and compare trade-offs.', 'أدخل تقديرين على الأقل لعرض توصية ومقارنة البدائل.')}</p>
        </div>
    </Block>
    <div ref={input} tabIndex={-1} className="route-alternatives-input">
    <Block title={l('Compare route alternatives', 'مقارنة بدائل المسار')}
      text={l('Enter candidate route estimates from a dispatcher or navigation provider. Duration includes travel and planned dwell time.', 'أدخل تقديرات المسارات من مسؤول الإرسال أو مزود الملاحة. تشمل المدة السفر والانتظار المخطط.')}>
      <form className="prototype-form route-compare-form" onSubmit={compare} aria-busy={saving}>
        <fieldset className="tr-grid" disabled={saving}>
          <legend>{l('Comparison settings', 'إعدادات المقارنة')}</legend>
          <SelectField title={l('Optimization goal', 'هدف التحسين')} value={objective} onChange={event => { setObjective(event.target.value); clearComparison() }}>
            {choices(routeObjectives, locale, objective)}
          </SelectField>
          <TextField title={`${l('Fuel price per litre', 'سعر الوقود لكل لتر')} (${currency})`} type="number" min="0.01" step="0.01" value={fuelPrice} onChange={event => setFuelPrice(event.target.value)} />
          <TextField title={l('Vehicle efficiency (km/L)', 'كفاءة المركبة (كم/لتر)')} type="number" min="0.01" step="0.01" value={fuelEconomy} onChange={event => setFuelEconomy(event.target.value)} />
        </fieldset>
        <div className="tr-route-options">{drafts.map((draft, index) => <div key={draft.key} className="tr-inset">
          <div className="tr-leg-header">
            <h3>{l('Alternative', 'البديل')} {index + 1}</h3>
            <button className="small-button tr-danger" type="button" disabled={saving || drafts.length < 2} onClick={() => {
              setDrafts(items => items.filter(item => item.key !== draft.key)); clearComparison()
            }}>{l('Remove', 'إزالة')}</button>
          </div>
          <fieldset className="tr-grid" disabled={saving}>
            <TextField title={l('Route name / road corridor', 'اسم المسار / ممر الطرق')} maxLength={180} value={draft.routeName} onChange={event => update(draft.key, 'routeName', event.target.value)} wide />
            <TextField title={l('Distance (km)', 'المسافة (كم)')} type="number" min="0.01" step="0.01" value={draft.distanceKm} onChange={event => update(draft.key, 'distanceKm', event.target.value)} />
            <TextField title={l('Duration (minutes)', 'المدة (دقيقة)')} type="number" min="1" max="100800" step="1" value={draft.durationMinutes} onChange={event => update(draft.key, 'durationMinutes', event.target.value)} />
            <TextField title={l('Empty distance (km)', 'المسافة الفارغة (كم)')} type="number" min="0" step="0.01" value={draft.emptyKm} onChange={event => update(draft.key, 'emptyKm', event.target.value)} />
            <TextField title={`${l('Fuel cost', 'تكلفة الوقود')} (${currency})`} type="number" min="0" step="0.01" value={draft.fuel} onChange={event => update(draft.key, 'fuel', event.target.value)} />
            <TextField title={`${l('Tolls', 'الرسوم')} (${currency})`} type="number" min="0" step="0.01" value={draft.tolls} onChange={event => update(draft.key, 'tolls', event.target.value)} />
            <div className="tr-field"><span>{l('Fuel estimate', 'تقدير الوقود')}</span>
              <button type="button" className="small-button" disabled={!Number(draft.distanceKm) || !Number(fuelPrice) || !Number(fuelEconomy)}
                onClick={() => update(draft.key, 'fuel', (Number(draft.distanceKm) * Number(fuelPrice) / Number(fuelEconomy)).toFixed(2))}>
                {l('Calculate fuel cost', 'حساب تكلفة الوقود')}
              </button>
            </div>
          </fieldset>
        </div>)}</div>
        {error && <p className="tr-error" role="alert">{error}</p>}
        <div className="entry-actions">
          <button type="button" className="secondary" disabled={saving || drafts.length >= 8} onClick={() => { setDrafts(items => [...items, makeDraft()]); clearComparison() }}>{l('+ Add alternative', '+ إضافة بديل')}</button>
          <button type="submit" className="primary" disabled={saving}>{l('Calculate and compare routes', 'احسب وقارن المسارات')}</button>
        </div>
      </form>
    </Block>
    </div>
  </>
}

export function RoutesWorkspace({ trips, lookups, initialId, ...actions }: WorkspaceActions & { trips: Trip[]; lookups: Lookups; initialId?: string }) {
  const { locale, onNavigate } = actions
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [tripId, setTripId] = useState(initialId ?? trips.find(item => item.status === 'PLANNED' || item.status === 'DRAFT')?.id ?? '')
  const trip = trips.find(item => item.id === tripId)
  return <div className="route-optimization" data-route-selected={Boolean(trip)}>
    <Block title={trip ? `${l('Trip route scenario', 'سيناريو مسار الرحلة')} · ${trip.reference}` : l('Choose a trip to compare routes', 'اختر رحلة لمقارنة المسارات')}
      actions={trip && <>
        <RecordHistoryButton base={actions.base} kind="TRIP" id={trip.id} title={trip.reference} locale={locale} enabled={actions.canViewHistory} />
        <LinehaulPlanner key={trip.id} trip={trip} vehicle={lookups.vehicles.find(item=>item.id===trip.vehicleId)}
          driver={lookups.drivers.find(item=>item.id===trip.driverId)} {...actions} />
        <button className="secondary" type="button" onClick={() => onNavigate('trips', trip.id)}>{l('Open trip sheet', 'فتح ورقة الرحلة')}</button>
      </>}>
      {trips.length ? <div className="route-trip-select">
        <SelectField searchable={locale} title={l('Trip', 'الرحلة')} value={trip?.id ?? ''} onChange={event => setTripId(event.target.value)}>
          <option value="">{l('Select trip', 'اختر الرحلة')}</option>
          {trips.map(item => <option value={item.id} key={item.id}>{item.reference} · {item.cargoDescription}</option>)}
        </SelectField>
      </div> : <Empty locale={locale}>{l('Create a trip draft before comparing route alternatives.', 'أنشئ مسودة رحلة قبل مقارنة البدائل.')}</Empty>}
      {trip && <>
        <TripRoadMap key={trip.id} base={actions.base} trip={trip} locale={locale}
          fallback={<RouteStopMap stops={trip.stops} locale={locale}/>} />
        <Facts entries={[
          { label: l('Vehicle / load', 'المركبة / الحمولة'), value: <><bdi>{trip.vehicleName || l('Unassigned', 'غير معين')}</bdi> · {formattedNumber(trip.weightTonnes, locale)} {l('t', 'طن')}</> },
          { label: l('Planned departure', 'المغادرة المخططة'), value: displayTime(trip.plannedDispatchAt, locale) },
        ]} />
      </>}
    </Block>
    {trip && <RouteComparison key={trip.id} trip={trip} {...actions} />}
  </div>
}
