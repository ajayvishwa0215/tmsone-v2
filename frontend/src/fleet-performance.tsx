import { regionalDate } from './regional'
import { useEffect, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { branchNow, humanTime, type FleetContext, type FleetResource } from './fleet-management-model'
import { GridTable } from './grid-table'
import { formatLocale, formattedNumber, label, money, type Locale } from './transport-model'
import { Empty, SelectField, TextField } from './transport-ui'
import './fleet-performance.css'

type Cadence = 'DAILY' | 'WEEKLY' | 'MONTHLY'
type Group = 'movement' | 'fuel' | 'safety' | 'execution'
type Period = { from: string; through: string }
type Metric = { key: string; group: Group; value: number | null; unit: string; sampleSize: number | null }
type Score = { value: number; dimensions: string[] }
type ExceptionEvent = { kind: string; at: string | null; reference: string | null; location: string | null; source: string }
type Observation = {
  metrics: Metric[]; exceptions: ExceptionEvent[]; actions: string[]; vehicles: string[]; routes: string[]; score: Score | null
  exceptionCounts: Record<string, number>; sampleData: boolean
}
type Report = {
  subject: { id: string; code: string; name: string; kind: string; defaultVehicle: string | null }
  timezone: string; currency: string; cadence: Cadence; currentPeriod: Period; previousPeriod: Period
  current: Observation; previous: Observation
}
type ReportQuery = { cadence: Cadence; through: string }
type Translation = [en: string, ar: string]

const cadences: Record<Cadence, Translation> = {
  DAILY: ['Daily', 'يومي'], WEEKLY: ['Weekly', 'أسبوعي'], MONTHLY: ['Monthly', 'شهري'],
}
const groupNames: Record<Group, Translation> = {
  movement: ['Utilization & movement', 'الاستخدام والحركة'],
  fuel: ['Fuel & operating costs', 'الوقود وتكاليف التشغيل'],
  safety: ['Safety & compliance', 'السلامة والامتثال'],
  execution: ['Execution & productivity', 'التنفيذ والإنتاجية'],
}
const names: Record<string, Translation> = {
  distanceKm: ['Recorded distance', 'المسافة المسجلة'],
  plannedTrips: ['Planned trips', 'الرحلات المخططة'],
  dispatchedTrips: ['Dispatched trips', 'الرحلات المرسلة'],
  completedTrips: ['Completed trips', 'الرحلات المكتملة'],
  plannedRouteKm: ['Planned route distance', 'مسافة المسار المخططة'],
  tripElapsedHours: ['Elapsed trip time', 'الوقت المنقضي في الرحلات'],
  runningHours: ['Engine running time', 'مدة تشغيل المحرك'],
  uptimePercent: ['Recorded operational uptime', 'نسبة الجاهزية التشغيلية المسجلة'],
  recordedAvailabilityHours: ['Availability history coverage', 'تغطية سجل التوافر'],
  fuelLitres: ['Fuel filled', 'كمية الوقود المعبأة'],
  measuredFuelLitres: ['Measured fuel used', 'استهلاك الوقود المقاس'],
  fuelEfficiency: ['Measured fuel efficiency', 'كفاءة الوقود المقاسة'],
  fuelSpend: ['Recorded fuel spend', 'تكلفة الوقود المسجلة'],
  idleMinutes: ['Engine idling', 'مدة تشغيل المحرك في وضع الخمول'],
  operatingCost: ['Recorded operating cost', 'تكلفة التشغيل المسجلة'],
  costPerKm: ['Recorded cost per km', 'التكلفة المسجلة لكل كيلومتر'],
  maintenanceSpend: ['Recorded maintenance spend', 'تكلفة الصيانة المسجلة'],
  breakdownSpend: ['Recorded breakdown spend', 'تكلفة الأعطال المسجلة'],
  breakdowns: ['Recorded breakdowns', 'الأعطال المسجلة'],
  onTimeStopsPercent: ['On-time stops', 'المحطات في الموعد'],
  inspectionsCompleted: ['Completed inspections', 'الفحوص المكتملة'],
  inspectionsDue: ['Inspections due', 'الفحوص المستحقة'],
  servicesDue: ['Services due', 'الصيانة المستحقة'],
  serviceCompleted: ['Services completed', 'عمليات الصيانة المكتملة'],
  speedingEvents: ['Speeding events', 'حالات تجاوز السرعة'],
  harshDrivingEvents: ['Harsh driving events', 'حالات القيادة العنيفة'],
  routeDeviations: ['Route deviations', 'الانحرافات عن المسار'],
  geofenceDeviations: ['Geofence deviations', 'تجاوزات النطاق الجغرافي'],
  latestGpsSpeed: ['Last GPS speed reading', 'آخر قراءة سرعة عبر نظام تحديد المواقع'],
  preTripChecks: ['Recorded pre-trip checks', 'فحوص ما قبل الرحلة المسجلة'],
  preTripPassRate: ['Pre-trip check pass rate', 'نسبة اجتياز فحوص ما قبل الرحلة'],
  safetyIncidents: ['Recorded safety incidents', 'حوادث السلامة المسجلة'],
  harshBraking: ['Harsh braking', 'الفرملة الحادة'],
  harshAcceleration: ['Rapid acceleration', 'التسارع الحاد'],
  harshCornering: ['Harsh cornering', 'الانعطاف الحاد'],
  followingDistanceEvents: ['Unsafe following distance', 'حالات مسافة التتابع غير الآمنة'],
  trafficViolations: ['Traffic and parking violations', 'مخالفات المرور والوقوف'],
  dutyCompliance: ['Hours-of-service compliance', 'الامتثال لساعات الخدمة'],
  fuelFilledLitres: ['Driver-attributed fuel filled', 'الوقود المعبأ والمنسوب إلى السائق'],
  driverFuelEfficiency: ['Driver fuel efficiency', 'كفاءة الوقود لدى السائق'],
  idleHours: ['Engine idling', 'مدة تشغيل المحرك في وضع الخمول'],
  brakeDefects: ['Reported brake defects', 'عيوب الفرامل المبلغ عنها'],
  tyreDefects: ['Reported tyre defects', 'عيوب الإطارات المبلغ عنها'],
  completedStops: ['Completed stops', 'المحطات المكتملة'],
  onTimePickup: ['On-time pickup', 'الاستلام في الموعد'],
  onTimeDelivery: ['On-time delivery', 'التسليم في الموعد'],
  averageTransitMinutes: ['Average transit time', 'متوسط وقت الرحلة'],
  averageDwellMinutes: ['Average stop dwell', 'متوسط وقت البقاء في المحطة'],
}

const eventNames: Record<string, Translation> = {
  lateStop: ['Late stop', 'تأخر في المحطة'],
  latePickup: ['Late pickup', 'استلام متأخر'],
  lateDelivery: ['Late delivery', 'تسليم متأخر'],
  breakdown: ['Breakdown', 'عطل'],
  inspectionDue: ['Inspection due', 'فحص مستحق'],
  serviceDue: ['Service due', 'صيانة مستحقة'],
  failedPreTripCheck: ['Failed pre-trip check', 'عدم اجتياز فحص ما قبل الرحلة'],
  safetyIncident: ['Safety incident', 'حادث سلامة'],
  cargoDamage: ['Cargo damage', 'تلف الحمولة'],
  siteIssue: ['Site issue', 'مشكلة في الموقع'],
  otherIncident: ['Other incident', 'حادث آخر'],
  speeding: ['Speeding', 'تجاوز السرعة'],
  harshBraking: ['Harsh braking', 'الفرملة الحادة'],
  harshAcceleration: ['Rapid acceleration', 'التسارع الحاد'],
  harshCornering: ['Harsh cornering', 'الانعطاف الحاد'],
  followingDistance: ['Unsafe following distance', 'مسافة تتابع غير آمنة'],
  trafficViolation: ['Traffic or parking violation', 'مخالفة مرور أو وقوف'],
  routeDeviation: ['Route deviation', 'انحراف عن المسار'],
  geofenceDeviation: ['Geofence deviation', 'تجاوز النطاق الجغرافي'],
  dutyLimit: ['Recorded duty limit exceeded', 'تجاوز حد ساعات الخدمة المسجل'],
}
const actionNames: Record<string, Translation> = {
  reviewVehicleSchedule: ['Review stop windows and allow a buffer where arrivals were late.', 'راجع المواعيد في المحطات وأضف وقتًا احتياطيًا حيث تأخر الوصول.'],
  reviewBreakdowns: ['Review the breakdown records with the workshop and prioritize any repeat defects.', 'راجع سجلات الأعطال مع الورشة وأعطِ الأولوية للعيوب المتكررة.'],
  checkInspectionRenewal: ['Review the due inspections and assign an owner to complete them.', 'راجع الفحوص المستحقة وحدد مسؤولًا لإتمامها.'],
  scheduleVehicleService: ['Book the due maintenance in the workshop and confirm vehicle availability.', 'احجز الصيانة المستحقة في الورشة وأكّد موعد توفر المركبة.'],
  reviewStopScheduling: ['Compare late arrivals with appointment windows and agree on a scheduling buffer for affected stops.', 'قارن التأخير بمواعيد الوصول واتفق على وقت احتياطي للمحطات المتأثرة.'],
  coachPreTripChecks: ['Review failed checks with the driver and verify corrective work before the next dispatch.', 'راجع الفحوص غير المجتازة مع السائق وتحقق من الإصلاحات قبل الإرسال التالي.'],
  reviewSafetyIncidents: ['Review the recorded incidents with the driver and agree on a follow-up coaching target.', 'راجع الحوادث المسجلة مع السائق واتفق على هدف تدريبي للمتابعة.'],
  inspectWearItems: ['Ask the workshop to check reported brake and tyre defects before the next assignment.', 'اطلب من الورشة فحص عيوب الفرامل والإطارات المبلغ عنها قبل التكليف التالي.'],
  captureMoreDriverData: ['Record stop arrivals and pre-trip results to establish a performance baseline.', 'سجّل أوقات الوصول ونتائج فحوص ما قبل الرحلة لتحديد خط أساس للأداء.'],
  reviewDrivingEvents: ['Review the recorded driving events with the driver and agree on a coaching target.', 'راجع أحداث القيادة المسجلة مع السائق واتفق معه على هدف تدريبي.'],
  reviewRouteDeviations: ['Review the affected route or geofence with dispatch.', 'راجع المسار أو النطاق الجغرافي المتأثر مع فريق الإرسال.'],
  reviewDutyLogs: ['Review the recorded duty hours and adjust the next shift if needed.', 'راجع ساعات الخدمة المسجلة وعدّل الوردية التالية عند الحاجة.'],
}
const unitNames: Record<string, Translation> = {
  km: ['km', 'كم'], hours: ['h', 'ساعة'], minutes: ['min', 'دقيقة'], litres: ['L', 'لتر'],
  kmPerL: ['km/L', 'كم/لتر'], kph: ['km/h', 'كم/س'],
}

function translated(values: Record<string, Translation>, key: string, locale: Locale) {
  const fallback = key.replace(/([a-z])([A-Z])/g, '$1 $2').replaceAll('_', ' ')
  return values[key]?.[locale === 'ar' ? 1 : 0] ?? fallback.charAt(0).toUpperCase() + fallback.slice(1)
}

function formatMetric(metric: Metric | undefined, locale: Locale, currency: string) {
  if (metric?.value == null) return '—'
  const { value, unit } = metric
  if (unit === 'percent') return new Intl.NumberFormat(formatLocale(locale), {
    style: 'percent', maximumFractionDigits: 1,
  }).format(value / 100)
  if (unit === 'currency' || unit === 'currencyPerKm') {
    return money(value, locale, currency) + (unit === 'currencyPerKm' ? label(locale, '/km', '/كم') : '')
  }
  return formattedNumber(value, locale) + (unit in unitNames ? ' ' + translated(unitNames, unit, locale) : '')
}

function formatPeriod(period: Period, locale: Locale) {
  const date = regionalDate(formatLocale(locale), { timeZone: 'UTC', dateStyle: 'medium' })
  const from = new Date(period.from + 'T00:00:00Z')
  const through = new Date(period.through + 'T00:00:00Z')
  return period.from === period.through ? date.format(from) : date.formatRange(from, through)
}

function Scorecard({ report, locale }: { report: Report; locale: Locale }) {
  const { current, previous } = report
  const l = (en: string, ar: string) => label(locale, en, ar)
  const comparable = current.score && previous.score
    && current.score.dimensions.length === previous.score.dimensions.length
    && current.score.dimensions.every(dimension => previous.score?.dimensions.includes(dimension))
  const delta = comparable && current.score && previous.score ? current.score.value - previous.score.value : null
  const signed = (value: number) => new Intl.NumberFormat(formatLocale(locale), {
    signDisplay: 'exceptZero', maximumFractionDigits: 1,
  }).format(value)
  return <section className="performance-panel performance-score" aria-label={l('Driver score & trend', 'درجة السائق واتجاه الأداء')}>
    <h3>{l('Driver score & trend', 'درجة السائق واتجاه الأداء')}</h3>
    <div className="performance-score__values">
      {([['current', current.score], ['previous', previous.score]] as const).map(([period, score]) => {
        const name = period === 'current' ? l('Selected period', 'الفترة المحددة') : l('Previous period', 'الفترة السابقة')
        return <div key={period}>
          <p><span>{name}</span><strong><bdi>{score ? formattedNumber(score.value, locale) + ' / 100' : '—'}</bdi></strong></p>
          {score && <meter aria-label={name} min={0} max={100} value={score.value} />}
        </div>
      })}
    </div>
    <p className="performance-note">
      {delta !== null ? <>{l('Change from previous period', 'التغير عن الفترة السابقة')} <strong><bdi>{signed(delta)}</bdi> {l('points', 'نقطة')}</strong></>
        : current.score && previous.score ? l('The two scores cover different measures.', 'تغطي الدرجتان مقاييس مختلفة.')
        : l('A trend needs scores from both periods.', 'يتطلب عرض الاتجاه وجود درجات للفترتين.')}
    </p>
    {current.score && <p className="performance-note">{l('Measures used', 'المقاييس المستخدمة')}{' · '}
      {current.score.dimensions.map(key => translated(names, key, locale)).join(l(', ', '، '))}
    </p>}
  </section>
}

function MetricsByGroup({ report, driver, locale }: { report: Report; driver: boolean; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const groups: Group[] = driver ? ['safety', 'fuel', 'execution'] : ['movement', 'fuel', 'safety']
  const earlierMetrics = new Map(report.previous.metrics.map(metric => [metric.key, metric]))
  return groups.map(group => {
    const metrics = report.current.metrics.filter(metric => metric.group === group)
    const groupTitle = group === 'fuel' && driver ? l('Fuel & vehicle care', 'الوقود والعناية بالمركبة')
      : translated(groupNames, group, locale)
    return <section className="performance-panel" key={group} aria-label={groupTitle} data-performance-group={group}>
      <h3>{groupTitle}</h3>
      {metrics.length ? <dl className="performance-metrics">
        {metrics.map(metric => {
          const previous = earlierMetrics.get(metric.key)
          return <div key={metric.key} className="performance-metric" data-metric={metric.key}>
            <dt>{translated(names, metric.key, locale)}</dt>
            <dd className="performance-metric__value" data-available={metric.value != null}>
              {metric.value == null ? l('Unavailable', 'غير متاح') : <bdi>{formatMetric(metric, locale, report.currency)}</bdi>}
            </dd>
            <dd className="performance-note">
              {l('Previous', 'السابق')} <bdi>{formatMetric(previous, locale, report.currency)}</bdi>
              {metric.sampleSize != null && <> · {l('Records', 'السجلات')} <bdi>{formattedNumber(metric.sampleSize, locale)}</bdi></>}
            </dd>
          </div>
        })}
      </dl> : <Empty locale={locale}>{l('No measures available for this section.', 'لا توجد مقاييس متاحة لهذا القسم.')}</Empty>}
    </section>
  })
}

function Exceptions({ report, locale }: { report: Report; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [kind, setKind] = useState('')
  const rows = report.current.exceptions
  const counts = report.current.exceptionCounts
  const displayed = rows.filter(row => !kind || row.kind === kind)
  const total = Object.values(counts).reduce((sum, count) => sum + count, 0)
  return <section className="performance-panel" aria-label={l('Exceptions & events', 'الاستثناءات والأحداث')}>
    <h3>{l('Exceptions & events', 'الاستثناءات والأحداث')}</h3>
    {total > rows.length && <p className="performance-note">
      {l('Incidents in period', 'الحوادث في الفترة')} <bdi>{formattedNumber(total, locale)}</bdi>
      {' · '}{l('Most recent shown', 'أحدث الحوادث المعروضة')} <bdi>{formattedNumber(rows.length, locale)}</bdi>
    </p>}
    {total > 0 && <div className="performance-exception-filters tr-no-print" role="group"
      aria-label={l('Filter by exception type', 'تصفية حسب نوع الاستثناء')}>
      <button type="button" className="small-button" aria-pressed={!kind} onClick={() => setKind('')}>{l('All types', 'كل الأنواع')}</button>
      {Object.entries(counts).map(([key, count]) => <button key={key} type="button" className="small-button"
        aria-pressed={kind === key} onClick={() => setKind(kind === key ? '' : key)}>
        {translated(eventNames, key, locale)} <bdi>{formattedNumber(count, locale)}</bdi>
      </button>)}
    </div>}
    {kind && <p className="performance-print-only performance-note">{translated(eventNames, kind, locale)}</p>}
    {displayed.length ? <div className="table-wrap performance-exception-table">
      <GridTable gridId={report.subject.kind === 'DRIVER' ? 'driver-exceptions' : 'vehicle-exceptions'} resetKey={kind} aria-label={l('Recorded exceptions', 'الاستثناءات المسجلة')}>
        <thead><tr>
          <th scope="col">{l('Event', 'الحدث')}</th>
          <th scope="col">{l('When', 'الوقت')}</th>
          <th scope="col">{l('Location', 'الموقع')}</th>
          <th scope="col">{l('Reference', 'المرجع')}</th>
        </tr></thead>
        <tbody>{displayed.map((item, index) => <tr key={index}>
          <td>{translated(eventNames, item.kind, locale)}{item.source === 'SAMPLE' && <span className="performance-sample-tag">{l('Sample', 'عينة')}</span>}</td>
          <td>{item.at ? <time dateTime={item.at}>{item.at.length === 10 ? formatPeriod({ from: item.at, through: item.at }, locale)
            : humanTime(item.at, locale, report.timezone)}</time> : '—'}</td>
          <td>{item.location ? <bdi>{item.location}</bdi> : '—'}</td><td>{item.reference ? <bdi>{item.reference}</bdi> : '—'}</td>
        </tr>)}</tbody>
      </GridTable>
    </div> : <Empty locale={locale}>{l('No matching exceptions in the available records for this period.', 'لا توجد استثناءات مطابقة في السجلات المتاحة لهذه الفترة.')}</Empty>}
  </section>
}

export function FleetPerformanceDrawer({ base, locale, context, items, driver, initialId, initialCadence, initialThrough, onClose }: {
  base: string; locale: Locale; context: Pick<FleetContext, 'timezone' | 'name' | 'nameAr'>
  items: Pick<FleetResource, 'id' | 'kind' | 'code' | 'name'>[]; driver: boolean; initialId?: string
  initialCadence?: Cadence; initialThrough?: string; onClose: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const today = branchNow(context.timezone).slice(0, 10)
  const records = items.filter(item => item.kind === (driver ? 'DRIVER' : 'VEHICLE'))
  const [resourceId, setResourceId] = useState(records.some(item => item.id === initialId) ? initialId ?? '' : '')
  const [cadence, setCadence] = useState<Cadence>(initialCadence ?? 'MONTHLY')
  const [through, setThrough] = useState(initialThrough ?? today)
  const [request, setRequest] = useState<ReportQuery>({ cadence, through })
  const [load, setLoad] = useState<{ key: string; report?: Report; unavailable?: boolean }>()
  const requestKey = resourceId ? base + '/resources/' + encodeURIComponent(resourceId) + '/performance?'
    + new URLSearchParams({ cadence: request.cadence, through: request.through }) : ''

  useEffect(() => {
    if (!requestKey) return
    const abort = new AbortController()
    api<Report>(requestKey, { signal: abort.signal })
      .then(report => { if (!abort.signal.aborted) setLoad({ key: requestKey, report }) })
      .catch(failure => {
        if (!abort.signal.aborted) setLoad({ key: requestKey, unavailable: failure instanceof ApiError && [403, 404].includes(failure.status) })
      })
    return () => abort.abort()
  }, [requestKey, request])

  const current = load?.key === requestKey ? load : undefined
  const report = current?.report
  const pending = Boolean(requestKey && !current)
  const loadReport = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setLoad(undefined)
    setRequest({ cadence, through })
  }
  const title = driver ? l('Driver performance', 'أداء السائق') : l('Vehicle performance', 'أداء المركبة')
  return <EntryDrawer title={title} onClose={onClose} wide>
    <div className="fleet-performance" lang={locale} aria-busy={pending}>
      <form className="performance-filters" onSubmit={loadReport}>
        <SelectField searchable={locale} title={driver ? l('Driver', 'السائق') : l('Vehicle', 'المركبة')}
          value={resourceId} onChange={event => { setLoad(undefined); setResourceId(event.target.value) }}>
          <option value="">{driver ? l('Choose a driver', 'اختر سائقًا') : l('Choose a vehicle', 'اختر مركبة')}</option>
          {records.map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
        </SelectField>
        <SelectField title={l('Reporting cadence', 'وتيرة التقرير')} value={cadence}
          onChange={event => setCadence(event.target.value as Cadence)}>
          {Object.keys(cadences).map(key => <option key={key} value={key}>{translated(cadences, key, locale)}</option>)}
        </SelectField>
        <TextField title={l('Period ends', 'نهاية الفترة')} type="date" required min="1900-01-01" max={today}
          value={through} onChange={event => setThrough(event.target.value)} />
        <button type="submit" className="primary" disabled={!resourceId || pending}>{l('Apply period', 'تطبيق الفترة')}</button>
      </form>
      {!resourceId && <Empty locale={locale}>{driver ? l('Choose a driver to see their performance.', 'اختر سائقًا لعرض أدائه.')
        : l('Choose a vehicle to see its performance.', 'اختر مركبة لعرض أدائها.')}</Empty>}
      {pending && <p className="tr-note" role="status">{l('Loading performance report…', 'جارٍ تحميل تقرير الأداء…')}</p>}
      {current && !report && <p className="tr-error" role="alert">{current.unavailable
        ? l('The selected record is unavailable for this branch or access level.', 'السجل المحدد غير متاح لهذا الفرع أو لمستوى الوصول الحالي.')
        : l('The performance report could not be loaded. Apply the period to try again.', 'تعذّر تحميل تقرير الأداء. أعد تطبيق الفترة للمحاولة مرة أخرى.')}</p>}
      {report && <div className="performance-report tr-printable" key={requestKey}>
        <h2 className="performance-print-only">{title}</h2>
        <section className="performance-summary" aria-label={l('Report context', 'سياق التقرير')}>
          <div className="performance-summary__heading">
            <div>
              <p className="performance-note">{locale === 'ar' && context.nameAr ? context.nameAr : context.name}</p>
              <h3><bdi>{report.subject.name}</bdi></h3>
              <bdi className="performance-id">{report.subject.code}</bdi>
              <button type="button" className="small-button tr-no-print performance-print"
                onClick={() => window.print()}>{l('Print / save PDF', 'طباعة / حفظ PDF')}</button>
            </div>
            <dl className="performance-periods">
              <div><dt>{l('Selected period', 'الفترة المحددة')}</dt><dd>{formatPeriod(report.currentPeriod, locale)}</dd></div>
              <div><dt>{l('Previous period', 'الفترة السابقة')}</dt><dd>{formatPeriod(report.previousPeriod, locale)}</dd></div>
            </dl>
          </div>
          {(report.current.sampleData || report.previous.sampleData) && <p className="performance-sample-notice">
            <strong>{l('Simulated data', 'بيانات محاكاة')}</strong>{' · '}
            {report.current.sampleData && report.previous.sampleData
              ? l('Both periods include simulated telemetry or duty records.', 'تتضمن الفترتان سجلات محاكاة للتتبع أو ساعات الخدمة.')
              : report.current.sampleData
                ? l('The selected period includes simulated telemetry or duty records.', 'تتضمن الفترة المحددة سجلات محاكاة للتتبع أو ساعات الخدمة.')
                : l('The previous period includes simulated telemetry or duty records.', 'تتضمن الفترة السابقة سجلات محاكاة للتتبع أو ساعات الخدمة.')}
          </p>}
          <dl className="performance-context">
            {driver && report.subject.defaultVehicle && <div><dt>{l('Default vehicle', 'المركبة الافتراضية')}</dt>
              <dd><bdi>{report.subject.defaultVehicle}</bdi></dd></div>}
            {driver && <div><dt>{l('Vehicles in period', 'المركبات في الفترة')}</dt>
              <dd>{report.current.vehicles.length ? report.current.vehicles.map(vehicle => <bdi key={vehicle}>{vehicle}</bdi>) : '—'}</dd></div>}
            <div><dt>{l('Lanes in period', 'المسارات في الفترة')}</dt>
              <dd>{report.current.routes.length ? report.current.routes.map(route => <bdi key={route}>{route}</bdi>) : '—'}</dd></div>
          </dl>
        </section>
        {driver && <Scorecard report={report} locale={locale} />}
        <MetricsByGroup report={report} driver={driver} locale={locale} />
        <Exceptions report={report} locale={locale} />
        <section className="performance-panel" aria-label={driver ? l('Coaching & action plan', 'التدريب وخطة العمل') : l('Follow-up actions', 'إجراءات المتابعة')}>
          <h3>{driver ? l('Coaching & action plan', 'التدريب وخطة العمل') : l('Follow-up actions', 'إجراءات المتابعة')}</h3>
          {report.current.actions.length ? <ul className="performance-actions">
            {report.current.actions.map(action => <li key={action}>{translated(actionNames, action, locale)}</li>)}
          </ul> : <Empty locale={locale}>{l('No follow-up actions were generated from the available records.', 'لم تُقترح إجراءات متابعة بناءً على السجلات المتاحة.')}</Empty>}
        </section>
        <details className="performance-panel performance-coverage">
          <summary>{l('How to read this report', 'كيفية قراءة التقرير')}</summary>
          <ul>
            <li>{l('Unavailable means there are insufficient observations or the source is outside your permissions.', 'غير متاح يعني عدم توفر سجلات كافية أو أن المصدر خارج صلاحياتك.')}</li>
            <li>{l('Fuel filled comes from recorded transactions. Confirming a speeding event requires the applicable speed limit or a verified event record.',
              'تأتي كمية الوقود المعبأة من المعاملات المسجلة. يتطلب تأكيد تجاوز السرعة معرفة الحد المطبق أو وجود سجل حدث موثّق.')}</li>
            {driver ? <>
              <li>{l('Punctuality and dwell use explicitly recorded arrivals. The pre-trip pass rate uses the latest check per trip in the period.',
                'يستند الالتزام بالمواعيد ووقت البقاء إلى الوصول المسجل صراحةً. وتستند نسبة اجتياز فحوص ما قبل الرحلة إلى أحدث فحص لكل رحلة في الفترة.')}</li>
              <li>{l('The score averages the available punctuality and pre-trip pass rates with equal weight. Each included rate needs at least one eligible observation.',
                'تحسب الدرجة متوسط نسب الالتزام بالمواعيد واجتياز فحوص ما قبل الرحلة المتاحة بأوزان متساوية. وتتطلب كل نسبة مستخدمة سجلًا مؤهلًا واحدًا على الأقل.')}</li>
              <li>{l('Driver fuel efficiency uses distance and fuel measured for the same driver. Duty compliance compares logged minutes with the limit recorded for each day.',
                'تستند كفاءة وقود السائق إلى المسافة والوقود المقاسين للسائق نفسه. ويقارن الامتثال لساعات الخدمة الدقائق المسجلة بالحد المحدد لكل يوم.')}</li>
            </>
              : <>
                <li>{l('Elapsed trip time uses departure and delivery timestamps. Route distance is the planned distance.',
                  'يستند الوقت المنقضي في الرحلة إلى وقتي المغادرة والتسليم. ومسافة المسار هي المسافة المخططة.')}</li>
                <li>{l('Uptime uses recorded manual availability history. Measured fuel efficiency uses full-fill intervals when available, or paired distance and consumption records.',
                  'تستند الجاهزية التشغيلية إلى سجل التوافر اليدوي. وتُحسب كفاءة الوقود من فترات التعبئة الكاملة عند توفرها، أو من سجلات المسافة والاستهلاك المتطابقة.')}</li>
                <li>{l('Cost per kilometre divides posted fleet ledger costs by the distance between odometer readings in the period.',
                  'تُحسب تكلفة الكيلومتر بقسمة تكاليف الأسطول المرحّلة على المسافة بين قراءات العداد خلال الفترة.')}</li>
              </>}
          </ul>
        </details>
      </div>}
    </div>
  </EntryDrawer>
}
