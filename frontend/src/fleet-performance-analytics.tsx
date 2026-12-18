import { regionalDate } from './regional'
import { useEffect, useState, type CSSProperties, type FormEvent } from 'react'
import { api } from './api'
import { FleetPerformanceDrawer } from './fleet-performance'
import { GridTable } from './grid-table'
import { formatLocale, errorText, formattedNumber, label, money, type Locale } from './transport-model'
import { Block, Empty, SelectField, TextField } from './transport-ui'
import './fleet-performance-analytics.css'

type Cadence = 'DAILY' | 'WEEKLY' | 'MONTHLY'
type Period = { from: string; through: string }
type Cell = { value: number | null; resources: number; sampleData: boolean }
type Point = { period: Period; metrics: Partial<Record<string, Cell>> }
type Row = { id: string; code: string; name: string; kind: 'VEHICLE' | 'DRIVER'; metrics: Point['metrics'] }
type Report = {
  timezone: string; currency: string; businessDate: string; branchName: string; branchNameAr: string | null
  cadence: Cadence; selectedBucket: number; metrics: string[]; trend: Point[]; rows: Row[]; sampleData: boolean
}
type Query = { cadence: Cadence; through?: string; bucket?: number }
type Translation = [en: string, ar: string]
type Metric = { name: Translation; unit?: Translation; percent?: boolean; currency?: boolean }
type Props = { tenantId: string; branchId: string; locale: Locale; driver: boolean; onBack: () => void }

const cadences: Record<Cadence, Translation> = {
  DAILY: ['Daily', 'يومي'], WEEKLY: ['Weekly', 'أسبوعي'], MONTHLY: ['30-day periods', 'فترات من 30 يومًا'],
}
const cadenceDays: Record<Cadence, number> = { DAILY: 1, WEEKLY: 7, MONTHLY: 30 }
const metrics: Record<string, Metric> = {
  completedTrips: { name: ['Completed trips', 'الرحلات المكتملة'] },
  plannedTrips: { name: ['Planned trips', 'الرحلات المخططة'] },
  completedStops: { name: ['Completed stops', 'المحطات المكتملة'] },
  onTimeStopsPercent: { name: ['On-time stops', 'المحطات في الموعد'], percent: true },
  onTimePickup: { name: ['On-time pickup', 'الاستلام في الموعد'], percent: true },
  onTimeDelivery: { name: ['On-time delivery', 'التسليم في الموعد'], percent: true },
  distanceKm: { name: ['Recorded distance', 'المسافة المسجلة'], unit: ['km', 'كم'] },
  operatingCost: { name: ['Recorded operating cost', 'تكلفة التشغيل المسجلة'], currency: true },
  fuelLitres: { name: ['Fuel filled', 'كمية الوقود المعبأة'], unit: ['L', 'لتر'] },
  runningHours: { name: ['Engine running time', 'مدة تشغيل المحرك'], unit: ['h', 'ساعة'] },
  idleMinutes: { name: ['Engine idling', 'مدة تشغيل المحرك في وضع الخمول'], unit: ['min', 'دقيقة'] },
  idleHours: { name: ['Engine idling', 'مدة تشغيل المحرك في وضع الخمول'], unit: ['h', 'ساعة'] },
  fuelEfficiency: { name: ['Measured fuel efficiency', 'كفاءة الوقود المقاسة'], unit: ['km/L', 'كم/لتر'] },
  driverFuelEfficiency: { name: ['Driver fuel efficiency', 'كفاءة الوقود لدى السائق'], unit: ['km/L', 'كم/لتر'] },
  dutyCompliance: { name: ['Hours-of-service compliance', 'الامتثال لساعات الخدمة'], percent: true },
  preTripPassRate: { name: ['Pre-trip check pass rate', 'نسبة اجتياز فحوص ما قبل الرحلة'], percent: true },
}

function metricName(key: string, locale: Locale) {
  const metric = metrics[key]
  return metric ? label(locale, ...metric.name) : key
}

function metricValue(value: number | null | undefined, key: string, locale: Locale, currency: string) {
  if (value == null) return '—'
  const metric = metrics[key]
  if (metric?.percent) {
    return new Intl.NumberFormat(formatLocale(locale), { style: 'percent', maximumFractionDigits: 1 }).format(value / 100)
  }
  if (metric?.currency) return money(value, locale, currency)
  return formattedNumber(value, locale) + (metric?.unit ? ' ' + label(locale, ...metric.unit) : '')
}

function dateFormat(locale: Locale, compact = false) {
  return regionalDate(formatLocale(locale), {
    timeZone: 'UTC', ...(compact ? { day: 'numeric', month: 'short' } : { dateStyle: 'medium' }),
  })
}

function isoDay(value: string) {
  return new Date(value + 'T00:00:00Z')
}

function periodText(period: Period, locale: Locale) {
  const format = dateFormat(locale)
  return period.from === period.through
    ? format.format(isoDay(period.through))
    : format.formatRange(isoDay(period.from), isoDay(period.through))
}

function TrendChart({ report, metric, locale, onBucket }: {
  report: Report; metric: string; locale: Locale; onBucket: (index: number) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const values = report.trend.map(point => point.metrics[metric]?.value).filter(value => value != null)
  const minimum = Math.min(0, ...values)
  const maximum = Math.max(0, ...values, metrics[metric]?.percent && values.length ? 100 : 0)
  const position = (value: number) => (value - minimum) / (maximum - minimum || 1) * 100
  const zero = position(0)
  const shortDate = dateFormat(locale, true)
  const title = metricName(metric, locale)
  const format = (value?: number | null) => metricValue(value, metric, locale, report.currency)

  return <div className="fleet-trend-scroll">
    <div className="fleet-trend-chart" role="group" aria-label={title}>
      <div className="fleet-trend-buckets" style={{ '--fleet-trend-buckets': report.trend.length } as CSSProperties}>
        {report.trend.map((point, index) => {
          const cell = point.metrics[metric]
          const value = cell?.value
          const valueText = value == null ? l('Unavailable', 'غير متاح') : format(value)
          const caption = [periodText(point.period, locale), valueText,
            cell?.value != null && l(`${formattedNumber(cell.resources, locale)} with data`, `${formattedNumber(cell.resources, locale)} لديها بيانات`),
            cell?.sampleData && l('Includes simulated data', 'يشمل بيانات محاكاة')].filter(Boolean).join(' · ')
          return <button key={point.period.through} type="button" className="fleet-trend-bucket"
            data-sample={!!cell?.sampleData} data-missing={value == null} aria-pressed={index === report.selectedBucket}
            aria-label={caption} title={caption} onClick={() => onBucket(index)}>
            <bdi className="fleet-trend-bucket-value" aria-hidden="true">{format(value)}</bdi>
            <span className="fleet-trend-plot" aria-hidden="true">
              <span className="fleet-trend-zero" style={{ insetBlockEnd: zero + '%' }} />
              {value != null && <span className="fleet-trend-bar" style={{
                insetBlockEnd: Math.min(zero, position(value)) + '%',
                blockSize: Math.abs(position(value) - zero) + '%',
              }} />}
              {value == null && <span className="fleet-trend-missing" style={{ insetBlockEnd: zero + '%' }} />}
            </span>
            <time dateTime={point.period.through}>{shortDate.format(isoDay(point.period.through))}</time>
          </button>
        })}
      </div>
    </div>
  </div>
}

export function FleetPerformanceAnalytics({ tenantId, branchId, locale, driver, onBack }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const title = driver ? l('Driver performance', 'أداء السائقين') : l('Vehicle performance', 'أداء المركبات')
  const base = '/api/v1/tenants/' + tenantId + '/branches/' + branchId
  const [cadence, setCadence] = useState<Cadence>('WEEKLY')
  const [through, setThrough] = useState<string>()
  const [query, setQuery] = useState<Query>({ cadence: 'WEEKLY' })
  const [report, setReport] = useState<Report>()
  const [metricKey, setMetricKey] = useState('')
  const [pending, setPending] = useState(true)
  const [error, setError] = useState('')
  const [opened, setOpened] = useState<string>()

  useEffect(() => {
    const controller = new AbortController()
    const params = new URLSearchParams({ kind: driver ? 'DRIVER' : 'VEHICLE', cadence: query.cadence })
    if (query.through) params.set('through', query.through)
    if (query.bucket != null) params.set('bucket', String(query.bucket))
    setPending(true)
    setError('')
    api<Report>(base + '/analytics/reports/fleet-performance?' + params, { signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) setReport(result) })
      .catch(reason => { if (!controller.signal.aborted) setError(errorText(reason, locale)) })
      .finally(() => { if (!controller.signal.aborted) setPending(false) })
    return () => controller.abort()
  }, [base, driver, locale, query])

  const metric = report?.metrics.includes(metricKey) ? metricKey : report?.metrics[0]
  const selected = report?.trend[report.selectedBucket]
  const point = metric ? selected?.metrics[metric] : undefined
  const last = report?.trend.at(-1)?.period.through
  const orderedMetrics = report?.metrics ?? []
  const secondary = orderedMetrics.filter(key => key !== metric).slice(0, 2)
  const columns = metric ? [metric, ...secondary] : []
  const periodEnd = through ?? report?.businessDate ?? ''
  const earliestEnd = new Date(Date.UTC(1900, 0, 1 + 7 * cadenceDays[cadence])).toISOString().slice(0, 10)

  function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setQuery({ cadence, through: periodEnd })
  }

  function selectBucket(index: number) {
    if (!report || index === report.selectedBucket && !error) return
    setQuery({ cadence: report.cadence, through: last, bucket: index })
  }

  return <section className="fleet-trend-workspace" lang={locale} aria-label={title} aria-busy={pending}>
    <Block title={title} className="fleet-trend-panel"
      text={driver ? l('Compare driver performance across this branch and open individual reports.', 'قارن أداء السائقين في هذا الفرع وافتح تقاريرهم الفردية.')
        : l('Compare vehicle performance across this branch and open individual reports.', 'قارن أداء المركبات في هذا الفرع وافتح تقاريرها الفردية.')}
      actions={<button className="small-button" type="button" onClick={onBack}>{l('Report catalog', 'دليل التقارير')}</button>}>
      <form className="fleet-trend-controls" onSubmit={apply}>
        <SelectField title={l('Reporting cadence', 'وتيرة التقرير')} value={cadence} onChange={event => setCadence(event.target.value as Cadence)}>
          {Object.entries(cadences).map(([value, translated]) => <option key={value} value={value}>{l(...translated)}</option>)}
        </SelectField>
        <TextField title={l('Trend ending on', 'نهاية فترة الاتجاه')} type="date" min={earliestEnd} max={report?.businessDate} required
          value={periodEnd} onChange={event => setThrough(event.target.value)} />
        <button type="submit" className="primary" disabled={pending}>{l('Apply', 'تطبيق')}</button>
      </form>
      {report?.sampleData && <p className="fleet-trend-sample-note">
        <strong>{l('Includes simulated data', 'يشمل بيانات محاكاة')}</strong>{' · '}
        {l('Marked periods and cells include simulated readings.', 'تتضمن الفترات والخلايا المميزة قراءات محاكاة.')}
      </p>}
      {pending && <p className="tr-note" role="status">{l('Loading performance analytics…', 'جارٍ تحميل تحليلات الأداء…')}</p>}
      {error && <p className="tr-error" role="alert">{error}</p>}
    </Block>
    {report && metric && <Block title={l('Branch trend', 'اتجاه الأداء في الفرع')} className="fleet-trend-panel"
      text={l('Select a period to see the vehicles or drivers behind its results.', 'اختر فترة لعرض المركبات أو السائقين المرتبطين بنتائجها.')}
      actions={<SelectField title={l('Trend metric', 'مؤشر الاتجاه')} value={metric} onChange={event => setMetricKey(event.target.value)}>
        {orderedMetrics.map(key => <option key={key} value={key}>{metricName(key, locale)}</option>)}
      </SelectField>}>
      <TrendChart report={report} metric={metric} locale={locale} onBucket={selectBucket} />
      {selected && <div className="fleet-trend-selection" aria-live="polite">
        <div><span>{l('Selected period', 'الفترة المحددة')}</span><strong>{periodText(selected.period, locale)}</strong></div>
        <div><span>{metricName(metric, locale)}</span><strong><bdi>{metricValue(point?.value, metric, locale, report.currency)}</bdi></strong></div>
        <div><span>{driver ? l('Drivers with data', 'السائقون الذين لديهم بيانات') : l('Vehicles with data', 'المركبات التي لديها بيانات')}</span>
          <strong><bdi>{point?.value != null ? formattedNumber(point.resources, locale) : '—'}</bdi></strong></div>
      </div>}
    </Block>}
    {report && selected && <Block className="fleet-trend-panel" title={driver ? l('Drivers', 'السائقون') : l('Vehicles', 'المركبات')}
      text={periodText(selected.period, locale)}>
      {report.rows.length ? <div className="table-wrap">
        <GridTable gridId={driver ? 'driver-breakdown' : 'vehicle-breakdown'} pagination aria-label={driver ? l('Driver breakdown', 'تفاصيل السائقين') : l('Vehicle breakdown', 'تفاصيل المركبات')}
          resetKey={[report.cadence, selected.period.through, metric].join(':')}>
          <thead><tr>
            <th scope="col" data-grid-column="code">{l('Code', 'الرمز')}</th>
            <th scope="col" data-grid-column="name">{l('Name', 'الاسم')}</th>
            {columns.map(key => <th key={key} scope="col" data-grid-column={key}>{metricName(key, locale)}</th>)}
            <th scope="col" data-grid-column="action">{l('Action', 'الإجراء')}</th>
          </tr></thead>
          <tbody>{report.rows.map(row => <tr key={row.id}>
            <td><bdi>{row.code}</bdi></td><td><bdi>{row.name}</bdi></td>
            {columns.map(key => <td key={key} data-grid-value={row.metrics[key]?.value ?? '—'}>
              <bdi>{metricValue(row.metrics[key]?.value, key, locale, report.currency)}</bdi>
              {row.metrics[key]?.sampleData && <span className="fleet-trend-sample-tag">{l('Sample', 'عينة')}</span>}
            </td>)}
            <td><button type="button" className="small-button" disabled={pending} onClick={() => setOpened(row.id)}
              aria-label={l('Open report', 'فتح التقرير') + ' · ' + row.code}>{l('Open report', 'فتح التقرير')}</button></td>
          </tr>)}</tbody>
        </GridTable>
      </div> : <Empty locale={locale}>{driver ? l('No drivers in this branch.', 'لا يوجد سائقون في هذا الفرع.') : l('No vehicles in this branch.', 'لا توجد مركبات في هذا الفرع.')}</Empty>}
    </Block>}
    {report && selected && opened && <FleetPerformanceDrawer base={base + '/fleet'} locale={locale} driver={driver}
      context={{ timezone: report.timezone, name: report.branchName, nameAr: report.branchNameAr }} items={report.rows}
      initialId={opened} initialCadence={report.cadence} initialThrough={selected.period.through} onClose={() => setOpened(undefined)} />}
  </section>
}
