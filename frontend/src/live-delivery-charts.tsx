import { regionalDate } from './regional'
import { useState, type KeyboardEvent } from 'react'
import { appText } from './app-locale'
import { TripRecord, useControlRead } from './control-tower-detail'
import { localControlTime } from './control-tower-model'
import { DashboardLayout } from './dashboard-layout'
import { EntryDrawer } from './entry-drawer'
import { downloadGridExcel, GridExcelButton, useGridFeatureAccess } from './grid-advanced-controls'
import { errorText, formatLocale, formattedNumber } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty } from './transport-ui'
import './live-delivery-charts.css'

const periods = ['7d', '30d', '12m'] as const
type Period = typeof periods[number]
type DeliveryPoint = {
  date: string
  averageDeliveryHours: number | null
  measuredTrips: number
  onTimeTrips: number
  lateTrips: number
  cancelledTrips: number
  unratedTrips: number
}
type DeliveryHistory = {
  period: Period
  from: string
  to: string
  timezone: string
  points: DeliveryPoint[]
}
type PlotSeries = { label: string; tone: string }
type Outcome = 'ON_TIME' | 'LATE' | 'CANCELLED' | 'UNRATED'
type EvidenceKind = Outcome | 'ALL' | 'MEASURED'
type EvidenceSelection = { kind: EvidenceKind; from: string; to: string }
type EvidenceRow = {
  id: string; reference: string; outcome: Outcome; recordedAt: string
  appointmentAt: string | null; completedAt: string | null; startedAt: string | null
  proofAt: string | null; durationHours: number | null
}
type EvidencePage = EvidenceSelection & { timezone: string; page: number; hasMore: boolean; rows: EvidenceRow[] }

function evidenceLabel(locale: Locale, kind: EvidenceKind) {
  const labels: Record<EvidenceKind, [string, string, string]> = {
    MEASURED: ['Trips with measured duration', 'رحلات بمدة مسجّلة', 'Trajets avec durée mesurée'],
    ALL: ['Completed and cancelled trips', 'الرحلات المكتملة والملغاة', 'Trajets terminés et annulés'],
    ON_TIME: ['On time', 'في الموعد', 'À l’heure'],
    LATE: ['Late', 'متأخرة', 'En retard'],
    CANCELLED: ['Cancelled', 'ملغاة', 'Annulés'],
    UNRATED: ['Unrated', 'غير مقيّمة', 'Non évalués'],
  }
  return appText(locale, ...labels[kind])
}

function bucketEnd(start: string, rangeEnd: string, period: Period) {
  if (period !== '12m') return start
  const end = new Date(start + 'T00:00:00Z')
  end.setUTCMonth(end.getUTCMonth() + 1)
  end.setUTCDate(0)
  const lastDay = end.toISOString().slice(0, 10)
  return lastDay < rangeEnd ? lastDay : rangeEnd
}

export function LiveDeliveryCharts({ base, locale, version }: { base: string; locale: Locale; version: number }) {
  const [period, setPeriod] = useState<Period>('7d')
  const [inspection, setInspection] = useState<(EvidenceSelection & { base: string })>()
  const result = useControlRead<DeliveryHistory>(base + '/delivery-performance?period=' + period, version)
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const n = (value: number | null) => formattedNumber(value, locale)
  const rangeNames: Record<Period, string> = {
    '7d': l('Last 7 days', 'آخر 7 أيام', '7 derniers jours'),
    '30d': l('Last 30 days', 'آخر 30 يومًا', '30 derniers jours'),
    '12m': l('Last 12 months', 'آخر 12 شهرًا', '12 derniers mois'),
  }
  const points = result?.data?.points ?? []
  const averageValues = points.map(point => [point.averageDeliveryHours])
  const totals = points.reduce((sum, point) => ({
    hours: sum.hours + (point.averageDeliveryHours ?? 0) * point.measuredTrips,
    measuredTrips: sum.measuredTrips + point.measuredTrips,
  }), { hours: 0, measuredTrips: 0 })
  const performanceSeries: (PlotSeries & { outcome: Outcome; key: 'onTimeTrips' | 'lateTrips' | 'cancelledTrips' | 'unratedTrips' })[] = [
    { key: 'onTimeTrips', label: evidenceLabel(locale, 'ON_TIME'), tone: 'on-time', outcome: 'ON_TIME' },
    { key: 'lateTrips', label: evidenceLabel(locale, 'LATE'), tone: 'late', outcome: 'LATE' },
    { key: 'cancelledTrips', label: evidenceLabel(locale, 'CANCELLED'), tone: 'cancelled', outcome: 'CANCELLED' },
    { key: 'unratedTrips', label: evidenceLabel(locale, 'UNRATED'), tone: 'unrated', outcome: 'UNRATED' },
  ]
  const performanceValues = points.map(point => performanceSeries.map(item => point[item.key]))
  const periodPicker = <select className="ct-trend-period" aria-label={l('Delivery chart period', 'فترة رسوم التسليم', 'Période des graphiques de livraison')}
    value={period} onChange={event => setPeriod(event.currentTarget.value as Period)}>
    {periods.map(value => <option key={value} value={value}>{rangeNames[value]}</option>)}
  </select>
  const readState = result?.error != null
    ? <p className="tr-error" role="alert">{errorText(result.error, locale)}</p>
    : <Empty locale={locale}>{l('Loading delivery history…', 'جارٍ تحميل سجل التسليم…', 'Chargement de l’historique des livraisons…')}</Empty>
  const averageSeries = [{ label: l('Average hours', 'متوسط الساعات', 'Heures moyennes'), tone: 'time' }]
  const viewTrips = l('View trips', 'عرض الرحلات', 'Voir les trajets')
  function inspect(kind: EvidenceKind, date?: string) {
    const range = result?.data
    if (!range) return
    setInspection({ base, kind, from: date ?? range.from, to: date ? bucketEnd(date, range.to, period) : range.to })
  }
  return <><DashboardLayout dashboard="live" locale={locale} chartClassName="live-delivery-charts" charts={[
    { id: 'average-delivery-time', content: <Block className="live-history-card"
      title={l('Average Delivery Time (hours)', 'متوسط مدة التسليم (بالساعات)', 'Durée moyenne de livraison (heures)')}
      text={l('From recorded departure or dispatch to the last proof of delivery.',
        'من وقت المغادرة أو الإرسال المسجّل حتى آخر إثبات تسليم.',
        'Du départ ou de l’expédition enregistrés jusqu’à la dernière preuve de livraison.')} actions={periodPicker}>
      {!result?.data ? readState : totals.measuredTrips === 0
        ? <Empty locale={locale}>{l('No completed trips have a recorded delivery duration in this period.',
          'لا توجد رحلات مكتملة بمدة تسليم مسجّلة خلال هذه الفترة.',
          'Aucun trajet terminé avec une durée de livraison enregistrée sur cette période.')}</Empty>
        : <>
          <div className="live-history-total">
            <button type="button" className="live-history-figure" data-delivery-drill="MEASURED" aria-haspopup="dialog"
              onClick={() => inspect('MEASURED')}>
              <strong>{n(totals.hours / totals.measuredTrips)}</strong>
              <span>{l('Average hours', 'متوسط الساعات', 'Heures moyennes')}</span>
              <span className="live-history-figure-action">{viewTrips}</span>
            </button>
            <small>{n(totals.measuredTrips)} {l('trips with measured duration', 'رحلات بمدة مسجّلة', 'trajets avec durée mesurée')}</small>
          </div>
          <PeriodPlot key={period} points={points} values={averageValues} series={averageSeries}
            onInspect={date => inspect('MEASURED', date)}
            period={period} locale={locale} samples={points.map(point => point.measuredTrips)} />
        </>}
    </Block> },
    { id: 'trip-performance', content: <Block className="live-history-card"
      title={l('Trip Performance', 'أداء الرحلات', 'Performance des trajets')}
      text={l('Final delivery stops compared with their scheduled appointment. Unrated trips lack comparable times.',
        'مقارنة وقت محطة التسليم الأخيرة بموعدها المحدد. الرحلات غير المقيّمة تفتقر إلى أوقات قابلة للمقارنة.',
        'Le dernier arrêt de livraison est comparé à son rendez-vous. Les trajets non évalués manquent d’horaires comparables.')}
      actions={<span className="live-history-range">{rangeNames[period]}</span>}>
      {!result?.data ? readState : !performanceValues.some(values => values.some(value => value > 0))
        ? <Empty locale={locale}>{l('No completed or cancelled trips in this period.',
          'لا توجد رحلات مكتملة أو ملغاة خلال هذه الفترة.',
          'Aucun trajet terminé ou annulé sur cette période.')}</Empty>
        : <>
          <ul className="live-history-legend" aria-label={l('Trip totals', 'إجماليات الرحلات', 'Totaux des trajets')}>
            {performanceSeries.map(({ label, tone, key, outcome }) => <li key={key} data-tone={tone}>
              <button type="button" className="live-history-figure" data-delivery-drill={outcome} aria-haspopup="dialog"
                title={viewTrips} onClick={() => inspect(outcome)}>
                <span>{label}</span><strong>{n(points.reduce((sum, point) => sum + point[key], 0))}</strong>
              </button>
            </li>)}
          </ul>
          <PeriodPlot key={period} points={points} values={performanceValues} series={performanceSeries}
            onInspect={date => inspect('ALL', date)} period={period} locale={locale} />
        </>}
    </Block> },
  ]} />
    {inspection?.base === base && <DeliveryEvidence key={base + inspection.kind + inspection.from + inspection.to}
      base={base} locale={locale} selection={inspection} onClose={() => setInspection(undefined)} />}
  </>
}

function DeliveryEvidence({ base, locale, selection, onClose }: {
  base: string; locale: Locale; selection: EvidenceSelection; onClose: () => void
}) {
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const n = (value: number | null) => formattedNumber(value, locale)
  const { from, to, kind } = selection
  const { excelExport } = useGridFeatureAccess()
  const [page, setPage] = useState(1)
  const [revision, setRevision] = useState(0)
  const [trip, setTrip] = useState<EvidenceRow>()
  const drillPath = base + '/delivery-performance/drill'
  const filters = { from, to, kind }
  const evidence = useControlRead<EvidencePage>(drillPath + '?' + new URLSearchParams({ ...filters, page: String(page) }), revision)
  const formatter = regionalDate(formatLocale(locale), {
    dateStyle: 'medium', timeZone: 'UTC', calendar: 'gregory',
  })
  const date = (value: string) => formatter.format(new Date(value + 'T00:00:00Z'))
  const range = from === to ? date(from) : formatter.formatRange(new Date(from + 'T00:00:00Z'), new Date(to + 'T00:00:00Z'))
  const measured = kind === 'MEASURED'
  const headings = [
    l('Trip', 'الرحلة', 'Trajet'),
    ...(measured ? [] : [l('Result', 'النتيجة', 'Résultat')]),
    l('Recorded date', 'التاريخ المسجّل', 'Date enregistrée'),
    ...(measured ? [
      l('Departure or dispatch', 'المغادرة أو الإرسال', 'Départ ou expédition'),
      l('Last proof of delivery', 'آخر إثبات تسليم', 'Dernière preuve de livraison'),
      l('Hours', 'الساعات', 'Heures'),
    ] : [
      l('Final appointment', 'الموعد الأخير', 'Dernier rendez-vous'),
      l('Final stop completed', 'اكتمال المحطة الأخيرة', 'Dernier arrêt terminé'),
    ]),
  ]
  return <EntryDrawer wide title={l('Trips behind this figure', 'الرحلات وراء هذا الرقم', 'Trajets inclus dans ce chiffre')}
    description={evidenceLabel(locale, kind)} onClose={onClose} className="delivery-evidence-drawer">
    <p className="tr-note" data-delivery-drill-range data-from={from} data-to={to} data-kind={kind}>
      {range}{evidence?.data?.timezone && <> · <bdi dir="ltr">{evidence.data.timezone}</bdi></>}
    </p>
    {trip ? <>
      <button type="button" className="secondary" onClick={() => setTrip(undefined)}>
        {l('Back to filtered trips', 'العودة إلى الرحلات المصفّاة', 'Retour aux trajets filtrés')}
      </button>
      <TripRecord path={base + '/trips/' + trip.id + (trip.outcome === 'CANCELLED' ? '?includeCancelled=true' : '')} locale={locale} />
    </> : evidence?.error != null ? <>
      <p className="tr-error" role="alert">{errorText(evidence.error, locale)}</p>
      <button type="button" className="secondary" onClick={() => setRevision(value => value + 1)}>{l('Try again', 'إعادة المحاولة', 'Réessayer')}</button>
    </> : !evidence?.data ? <Empty locale={locale}>{l('Loading trips…', 'جارٍ تحميل الرحلات…', 'Chargement des trajets…')}</Empty>
    : <>
      {excelExport && <GridExcelButton locale={locale} disabled={!evidence.data.rows.length && page === 1}
        onExport={() => downloadGridExcel(drillPath + '.xlsx?' + new URLSearchParams({ ...filters, locale }),
          `tmsOne.ai-trips-${from}-${to}-${kind.toLowerCase()}.xlsx`)} />}
      {evidence.data.rows.length ? <div className="table-scroll">
        <table className="ct-table">
          <thead><tr>{headings.map(heading => <th key={heading} scope="col">{heading}</th>)}</tr></thead>
          <tbody>{evidence.data.rows.map(row => <tr key={row.id}>
            <td><button className="text-button" type="button" onClick={() => setTrip(row)}><bdi>{row.reference}</bdi></button></td>
            {!measured && <td>{evidenceLabel(locale, row.outcome)}</td>}
            <td>{localControlTime(row.recordedAt, locale)}</td>
            {measured ? <>
              <td>{localControlTime(row.startedAt, locale)}</td>
              <td>{localControlTime(row.proofAt, locale)}</td>
              <td>{n(row.durationHours)}</td>
            </> : <>
              <td>{localControlTime(row.appointmentAt, locale)}</td>
              <td>{localControlTime(row.completedAt, locale)}</td>
            </>}
          </tr>)}</tbody>
        </table>
      </div> : <Empty locale={locale}>{l('No trips match the selected dates and result.',
        'لا توجد رحلات تطابق التواريخ والنتيجة المحددة.', 'Aucun trajet ne correspond aux dates et au résultat sélectionnés.')}</Empty>}
      {(page > 1 || evidence.data.hasMore) && <div className="tr-actions delivery-evidence-pages">
        <button className="secondary" type="button" disabled={page===1}
          onClick={() => setPage(value => value-1)}>{l('Previous page', 'الصفحة السابقة', 'Page précédente')}</button>
        <span aria-live="polite">{l('Page', 'صفحة', 'Page')} {n(page)}</span>
        <button className="secondary" type="button" disabled={!evidence.data.hasMore}
          onClick={() => setPage(value => value+1)}>{l('Next page', 'الصفحة التالية', 'Page suivante')}</button>
      </div>}
    </>}
  </EntryDrawer>
}

function PeriodPlot({ points, values, series, period, locale, samples, onInspect }: {
  points: DeliveryPoint[]; values: (number | null)[][]; series: PlotSeries[]; period: Period; locale: Locale; samples?: number[]
  onInspect: (date: string) => void
}) {
  const monthly = period === '12m'
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const n = (value: number | null) => formattedNumber(value, locale)
  const displayDate = regionalDate(formatLocale(locale), {
    month: 'short', ...(monthly ? {} : { day: 'numeric' }), timeZone: 'UTC', calendar: 'gregory',
  })
  const detailDate = regionalDate(formatLocale(locale), {
    month: 'long', year: 'numeric', ...(monthly ? {} : { day: 'numeric' }), timeZone: 'UTC', calendar: 'gregory',
  })
  const [selection, setSelection] = useState<string>()
  const [hover, setHover] = useState<string>()
  const totals = values.map(row => row.reduce<number>((sum, value) => sum + (value ?? 0), 0))
  const highest = Math.max(1, ...totals)
  const unit = 10 ** Math.floor(Math.log10(highest / 4))
  const scaleStep = Math.max(samples ? .25 : 1, Math.ceil(highest / (4 * unit)) * unit)
  const scale = scaleStep * 4
  const currentIndex = points.findIndex(point => point.date === selection)
  const latestMeasured = values.reduce((latest, row, index) =>
    (samples ? row[0] !== null : totals[index] > 0) ? index : latest, -1)
  const selectedIndex = currentIndex >= 0 ? currentIndex : Math.max(0, latestMeasured)
  const hoverIndex = points.findIndex(point => point.date === hover)
  const visibleIndex = hoverIndex >= 0 ? hoverIndex : selectedIndex
  const details = (index: number) => series.map(({ label, tone }, seriesIndex) => ({
    label, tone, value: n(values[index][seriesIndex]),
  }))
  const sampleText = (count: number) => l(`${n(count)} measured trips`, `${n(count)} رحلة بقياس مسجّل`, `${n(count)} trajets mesurés`)
  const step = Math.ceil(points.length / (monthly ? 6 : 7))

  function move(event: KeyboardEvent<HTMLButtonElement>, index: number) {
    const direction = locale === 'ar' ? -1 : 1
    const offsets: Record<string, number> = { ArrowRight: direction, ArrowLeft: -direction }
    const target = event.key === 'Home' ? 0 : event.key === 'End' ? points.length - 1 : index + (offsets[event.key] ?? 0)
    if (target === index || target < 0 || target >= points.length) return
    event.preventDefault()
    setSelection(points[target].date)
    setHover(undefined)
    event.currentTarget.parentElement?.querySelectorAll<HTMLButtonElement>('button')[target]?.focus()
  }

  return <>
    <div className="live-history-plot">
      <div className="live-history-axis" aria-hidden="true">
        {[4, 3, 2, 1, 0].map(tick => <span key={tick}>{n(tick * scaleStep)}</span>)}
      </div>
      <div className="live-history-scroll" onPointerLeave={() => setHover(undefined)}>
        <div className="live-history-points" style={{ gridTemplateColumns: `repeat(${points.length}, minmax(${points.length > 12 ? 30 : 33}px, 1fr))` }}
          role="group" aria-label={l('History by period', 'السجل حسب الفترة', 'Historique par période')}>
          {points.map((point, index) => {
            const date = new Date(point.date + 'T00:00:00Z')
            const info = [detailDate.format(date), ...details(index).map(item => `${item.label} ${item.value}`)]
            if (samples) info.push(sampleText(samples[index]))
            return <button type="button" key={point.date} aria-label={info.join(' · ')} aria-haspopup="dialog"
              aria-pressed={selectedIndex === index} tabIndex={selectedIndex === index ? 0 : -1}
              onClick={() => { setSelection(point.date); onInspect(point.date) }} onKeyDown={event => move(event, index)}
              onPointerEnter={event => { if (event.pointerType === 'mouse') setHover(point.date) }}
              title={info.join(' · ')}>
              <span className="live-history-track" aria-hidden="true">
                <span className="live-history-stack">
                  {series.map(({ tone }, seriesIndex) => {
                    const value = values[index][seriesIndex]
                    return value != null && value > 0
                      ? <i key={tone} data-tone={tone} style={{ blockSize: `${100 * value / scale}%` }} />
                      : null
                  })}
                  {samples && values[index][0] === 0 && <i data-tone="time" className="live-history-zero" />}
                </span>
              </span>
              <small aria-hidden="true">{index % step === 0 || index === points.length - 1 ? displayDate.format(date) : ''}</small>
            </button>
          })}
        </div>
      </div>
    </div>
    <div className="live-history-detail" aria-live="polite">
      <time dateTime={points[visibleIndex].date}>{detailDate.format(new Date(points[visibleIndex].date + 'T00:00:00Z'))}</time>
      {details(visibleIndex).map(item => <span key={item.tone} data-tone={item.tone}>{item.label} <strong>{item.value}</strong></span>)}
      {samples && <small>{sampleText(samples[visibleIndex])}</small>}
      <button type="button" className="text-button live-history-detail-action" aria-haspopup="dialog"
        onClick={() => onInspect(points[selectedIndex].date)}>{l('View trips', 'عرض الرحلات', 'Voir les trajets')}</button>
    </div>
  </>
}
