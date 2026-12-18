import { regionalDate } from './regional'
import { useEffect, useState } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { fleetError } from './fleet-management-model'
import { formatLocale, type Locale } from './transport-model'
import { Block, Empty, SelectField } from './transport-ui'
import './fuel-consumption-chart.css'

type Period = '7d' | '30d' | '12m'
type Point = { date: string; litres: number; fills: number }
type Consumption = { period: Period; from: string; to: string; points: Point[] }
export type FuelConsumptionRange = { from: string; to: string; vehicleId?: string }

function axisStep(maximum: number) {
  const magnitude = 10 ** Math.floor(Math.log10(maximum / 4))
  return Math.ceil(maximum / (4 * magnitude)) * magnitude
}

export function FuelConsumptionChart({ base, vehicleId, revision, depotRevision, locale, onOpenFills }: {
  base: string; vehicleId?: string; revision: number; depotRevision: number; locale: Locale
  onOpenFills: (range: FuelConsumptionRange) => void
}) {
  const t = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const [period, setPeriod] = useState<Period>('7d')
  const [selectedDate, setSelectedDate] = useState('')
  const [result, setResult] = useState<{ query: string; data?: Consumption; error?: unknown }>()
  const query = base + '/consumption?' + new URLSearchParams(vehicleId ? { period, vehicleId } : { period })
  const loaded = result?.query === query ? result : undefined

  useEffect(() => {
    const controller = new AbortController()
    api<Consumption>(query, { signal: controller.signal })
      .then(data => { if (!controller.signal.aborted) setResult({ query, data }) })
      .catch((error: unknown) => { if (!controller.signal.aborted) setResult({ query, error }) })
    return () => controller.abort()
  }, [query, revision, depotRevision])

  const points = loaded?.data?.points ?? []
  const latest = points.filter(point => point.fills > 0).at(-1)
  const selected = points.find(point => point.date === selectedDate) ?? latest
  const litres = points.reduce((sum, point) => sum + point.litres, 0)
  const format = formatLocale(locale)
  const number = new Intl.NumberFormat(format, { maximumFractionDigits: 3 })
  const shortDate = regionalDate(format, period === '12m'
    ? { month: 'short', timeZone: 'UTC' }
    : { month: 'short', day: 'numeric', timeZone: 'UTC' })
  const date = regionalDate(format, period === '12m'
    ? { month: 'long', year: 'numeric', timeZone: 'UTC' }
    : { dateStyle: 'medium', timeZone: 'UTC' })
  const unit = t('L', 'لتر', 'L')
  const step = latest ? axisStep(Math.max(...points.map(point => point.litres))) : 1
  const ticks = [4, 3, 2, 1, 0].map(index => index * step)
  const dateValue = (point: Point) => new Date(point.date + 'T00:00:00Z')
  const viewFills = t('View fuel fills', 'عرض تعبئات الوقود', 'Voir les pleins')

  function openPoint(point: Point) {
    if (!loaded?.data) return
    setSelectedDate(point.date)
    let to = point.date
    if (period === '12m') {
      const end = dateValue(point)
      end.setUTCMonth(end.getUTCMonth() + 1, 0)
      to = end.toISOString().slice(0, 10)
      if (to > loaded.data.to) to = loaded.data.to
    }
    onOpenFills({ from: point.date, to, vehicleId })
  }

  return <Block title={t('Fuel Consumption', 'استهلاك الوقود', 'Consommation de carburant')}
    className="fuel-consumption" actions={
      <SelectField title={t('Consumption period', 'فترة استهلاك الوقود', 'Période de consommation')} value={period}
        onChange={event => { setPeriod(event.target.value as Period); setSelectedDate('') }}>
        <option value="7d">{t('Last 7 days', 'آخر ٧ أيام', '7 derniers jours')}</option>
        <option value="30d">{t('Last 30 days', 'آخر ٣٠ يومًا', '30 derniers jours')}</option>
        <option value="12m">{t('Last 12 months', 'آخر ١٢ شهرًا', '12 derniers mois')}</option>
      </SelectField>
    }>
    <div className="fuel-consumption-total">
      <strong>{latest && loaded?.data ? <button type="button" className="text-button fuel-consumption-total-link"
        data-fuel-chart-range="period" aria-haspopup="dialog" aria-label={`${viewFills} · ${number.format(litres)} ${unit}`}
        onClick={() => loaded.data && onOpenFills({ from: loaded.data.from, to: loaded.data.to, vehicleId })}>
        {number.format(litres)} {unit}
      </button> : '—'}</strong>
      <span>{t('Recorded vehicle fills, excluding AdBlue.', 'تعبئات المركبات المسجّلة باستثناء أدبلو.',
        'Pleins de véhicules enregistrés, hors AdBlue.')}</span>
    </div>
    {!loaded ? <p role="status">{t('Loading fuel consumption…', 'جارٍ تحميل استهلاك الوقود…', 'Chargement de la consommation…')}</p>
      : loaded.error != null ? <p className="tr-error" role="alert">{fleetError(loaded.error, locale)}</p>
      : !selected ? <Empty locale={locale}>{t('No fuel fills recorded for this period.', 'لا توجد تعبئات وقود مسجّلة في هذه الفترة.',
        'Aucun plein enregistré sur cette période.')}</Empty>
      : <>
        <div className="fuel-consumption-scroll">
          <div className="fuel-consumption-plot" data-period={period}>
            <div className="fuel-consumption-axis" aria-hidden="true">
              {ticks.map(tick => <span key={tick}>{number.format(tick)}</span>)}
            </div>
            <div className="fuel-consumption-columns" aria-label={t('Litres by period', 'اللترات حسب الفترة', 'Litres par période')}>
              {points.map((point, index) => {
                const label = shortDate.format(dateValue(point))
                const description = date.format(dateValue(point)) + ' · ' + number.format(point.litres) + ' ' + unit
                return <button type="button" className="fuel-consumption-column" key={point.date} title={`${viewFills} · ${description}`}
                  data-fuel-chart-range="bucket" data-date={point.date} aria-haspopup="dialog" aria-label={`${viewFills} · ${description}`}
                  aria-pressed={selected.date === point.date} onClick={() => openPoint(point)}>
                  <span className="fuel-consumption-meter" aria-hidden="true">
                    <span style={{ blockSize: `${100 * point.litres / ticks[0]}%` }} data-empty={point.litres === 0} />
                  </span>
                  <small aria-hidden="true">{period === '30d' && index % 5 !== 0 ? '' : label}</small>
                </button>
              })}
            </div>
          </div>
        </div>
        <div className="fuel-consumption-detail" aria-live="polite">
          <span>{date.format(dateValue(selected))}</span>
          <strong>{number.format(selected.litres)} {unit}</strong>
          <span>{number.format(selected.fills)} {t('fills', 'تعبئات', 'pleins')}</span>
        </div>
      </>}
  </Block>
}
