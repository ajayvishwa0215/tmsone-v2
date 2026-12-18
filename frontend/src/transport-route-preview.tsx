import { useEffect, useRef, useState } from 'react'
import { choiceLabel, displayTime, formattedNumber, label, money, stopTypes } from './transport-model'
import type { Locale, Route, Stop } from './transport-model'
import { Empty, Status, StopSequence } from './transport-ui'
import './transport-route-preview.css'

const stopHeights = [62, 37, 54, 33, 59, 45]

function stopPosition(length: number, step: number, direction: number) {
  const x = length === 1 ? 50 : 9 + 82 * step / (length - 1)
  return { x: direction === 1 ? x : 100 - x, y: stopHeights[step % stopHeights.length] }
}

export function RouteStopMap({ stops, locale }: { stops: Stop[]; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [selected, setSelected] = useState(0)
  const map = useRef<HTMLDivElement>(null)
  const viewport = useRef<HTMLDivElement>(null)
  const trace = useRef<HTMLCanvasElement>(null)
  const index = Math.min(selected, stops.length - 1)
  const active = stops[index]
  const direction = locale === 'ar' ? -1 : 1

  useEffect(() => {
    const board = map.current
    const canvas = trace.current
    const painter = canvas?.getContext('2d')
    if (!board || !canvas || !painter) return
    const draw = () => {
      const { clientWidth: width, clientHeight: height } = board
      const scale = Math.min(window.devicePixelRatio || 1, 2)
      canvas.width = width * scale
      canvas.height = height * scale
      painter.scale(scale, scale)
      painter.lineCap = 'round'
      const points = stops.map((_, step) => {
        const position = stopPosition(stops.length, step, direction)
        return { x: width * position.x / 100, y: height * position.y / 100 }
      })
      for (let i = 1; i < points.length; i++) {
        const start = points[i - 1]
        const end = points[i]
        const bend = (start.x + end.x) / 2
        painter.beginPath()
        painter.moveTo(start.x, start.y)
        painter.bezierCurveTo(bend, start.y, bend, end.y, end.x, end.y)
        painter.lineWidth = 12
        painter.strokeStyle = 'rgba(44, 208, 229, 0.17)'
        painter.setLineDash([])
        painter.stroke()
        const completed = stops[i].status === 'COMPLETED'
        painter.lineWidth = completed ? 4 : 3
        painter.strokeStyle = completed ? '#62e6b3' : '#67dcff'
        painter.setLineDash(completed ? [] : [6, 5])
        painter.stroke()
      }
    }
    draw()
    const observer = new ResizeObserver(draw)
    observer.observe(board)
    return () => observer.disconnect()
  }, [direction, stops])

  if (!active) return <Empty locale={locale}>{l('Add trip stops to see the route preview.', 'أضف محطات الرحلة لمعاينة المسار.')}</Empty>

  function select(step: number) {
    setSelected(step)
    const scroller = viewport.current
    const board = map.current
    if (board && scroller) scroller.scrollLeft = board.clientWidth * stopPosition(stops.length, step, direction).x / 100 - scroller.clientWidth / 2
  }

  return <div className="route-map-view">
    <div ref={viewport} className="route-map-scroll" dir="ltr">
      <div ref={map} className="route-map-board" style={{ minInlineSize: Math.max(0, (stops.length - 1) * 62) }} dir={locale === 'ar' ? 'rtl' : 'ltr'}>
        <canvas ref={trace} aria-hidden="true" />
        <div className="route-map-context"><span aria-hidden="true" />{l('Stop sequence preview', 'معاينة تسلسل المحطات')}</div>
        {stops.map((stop, step) => {
          const point = stopPosition(stops.length, step, direction)
          return <button key={stop.id} type="button" className="route-map-pin" data-status={stop.status}
            style={{ left: point.x + '%', top: point.y + '%' }} aria-pressed={step === index}
            title={stop.location} aria-label={`${l('Stop', 'المحطة')} ${formattedNumber(step + 1, locale)} · ${stop.location}`}
            onClick={() => select(step)}>
            {formattedNumber(step + 1, locale)}
            {step === index && <bdi className="route-map-pin-label" data-edge={point.x > 50 ? 'right' : 'left'} aria-hidden="true">{stop.location}</bdi>}
          </button>
        })}
        <div className="route-map-legend">
          <span><i />{l('Planned segment', 'مرحلة مخططة')}</span>
          {stops.some(stop => stop.status === 'COMPLETED') && <span><i />{l('Completed segment', 'مرحلة مكتملة')}</span>}
        </div>
      </div>
    </div>
    <div className="route-map-inspector">
      <div className="route-stop-detail" aria-live="polite">
        <div className="route-stop-caption">
          <small>{l('Stop', 'المحطة')} {formattedNumber(index + 1, locale)} / {formattedNumber(stops.length, locale)} · {choiceLabel(stopTypes, active.type, locale)}</small>
          <Status value={active.status} locale={locale} />
        </div>
        <strong><bdi>{active.location}</bdi></strong>
        <small>{active.completedAt ? l('Completed', 'أُكملت') : active.arrivedAt ? l('Arrived', 'وصلت') : l('Appointment', 'الموعد')} · {displayTime(active.completedAt ?? active.arrivedAt ?? active.appointmentAt, locale)}</small>
      </div>
      <div className="route-map-nav">
        <button type="button" className="small-button" aria-label={l('Previous stop', 'المحطة السابقة')}
          disabled={index === 0} onClick={() => select(index - 1)}>{direction === 1 ? '‹' : '›'}</button>
        <button type="button" className="small-button" aria-label={l('Next stop', 'المحطة التالية')}
          disabled={index === stops.length - 1} onClick={() => select(index + 1)}>{direction === 1 ? '›' : '‹'}</button>
      </div>
    </div>
    <p className="tr-note">{l('Schematic preview of scheduled stops. Live traffic and road geometry require a routing provider.', 'معاينة تخطيطية للمحطات المجدولة. تتطلب حركة المرور ومسارات الطرق مزود توجيه.')}</p>
    <details className="route-stop-list">
      <summary>{l('View all trip stops', 'عرض جميع محطات الرحلة')}</summary>
      <StopSequence stops={stops} locale={locale} showStatus />
    </details>
  </div>
}

const routeMeasures = [
  { key: 'duration', en: 'Duration', ar: 'المدة', value: (route: Route) => route.durationMinutes },
  { key: 'distance', en: 'Distance', ar: 'المسافة', value: (route: Route) => route.distanceKm },
  { key: 'cost', en: 'Fuel + tolls', ar: 'الوقود والرسوم', value: (route: Route) => route.fuel + route.tolls },
] as const

export function RouteComparisonChart({ routes, selected, onSelect, locale, currency }: {
  routes: Route[]; selected: number; onSelect: (index: number) => void; locale: Locale; currency: string
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [metric, setMetric] = useState<(typeof routeMeasures)[number]>(routeMeasures[0])
  const max = Math.max(1, ...routes.map(metric.value))
  const amount = (value: number) => metric.key === 'cost' ? money(value, locale, currency)
    : formattedNumber(value, locale) + ' ' + (metric.key === 'distance' ? l('km', 'كم') : l('min', 'د'))
  return <div className="route-comparison-chart">
    <div className="route-chart-controls" role="group" aria-label={l('Chart measure', 'مقياس الرسم البياني')}>
      {routeMeasures.map(option => <button className="small-button" type="button" key={option.key}
        aria-pressed={option.key === metric.key} onClick={() => setMetric(option)}>{l(option.en, option.ar)}</button>)}
    </div>
    <ol className="route-chart-series" aria-label={l('Compare route estimates', 'قارن تقديرات المسار')}>
      {routes.map((route, index) => {
        const value = metric.value(route)
        return <li key={index}>
          <button type="button" aria-pressed={selected === index} className="route-chart-row"
            onClick={() => onSelect(index)} aria-label={route.routeName + ' · ' + amount(value)}>
            <span><bdi>{route.routeName}</bdi><strong>{amount(value)}</strong></span>
            <i aria-hidden="true"><i style={{ inlineSize: (100 * value / max) + '%' }} /></i>
          </button>
        </li>
      })}
    </ol>
  </div>
}
