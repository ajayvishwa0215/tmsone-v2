import { useMemo } from 'react'
import { choiceLabel, displayTime, equipmentOptions, formattedNumber, label, money, serviceOptions } from './transport-model'
import type { Locale, Order, Resource, Trip } from './transport-model'
import { suggestConsolidatedLoads } from './transport-load-suggestions'
import type { LoadSuggestion } from './transport-load-suggestions'
import { Block, Empty, Facts } from './transport-ui'
import './transport-load-suggestions.css'

export function LoadSuggestionPanel({ orders, vehicles, trips, locale, currency, onReview }: {
  orders: Order[]
  vehicles: Resource[]
  trips: Trip[]
  locale: Locale
  currency: string
  onReview?: (suggestion: LoadSuggestion) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const n = (value: number | null | undefined) => formattedNumber(value, locale)
  const suggestions = useMemo(() => suggestConsolidatedLoads(orders, vehicles, trips), [orders, vehicles, trips])

  return <Block title={l('Suggested load groups', 'مجموعات الحمولات المقترحة')} className="load-suggestions"
    text={l('Booked orders on the same lane and service, with pickup times within one hour and a compatible available vehicle.',
      'طلبات محجوزة على المسار نفسه وبالخدمة نفسها، بمواعيد استلام ضمن ساعة واحدة ومركبة متاحة ومتوافقة.')}>
    {!suggestions.length ? <Empty locale={locale}>{l('No groups meet the pickup, equipment and recorded vehicle capacity checks.', 'لا توجد مجموعات تستوفي شروط الاستلام والمعدات وسعة المركبة المسجلة.')}</Empty>
      : <div className="load-suggestion-grid">{suggestions.map(suggestion => {
        const order = suggestion.orders[0]
        const route = suggestion.laneEstimate
        return <article className="tr-inset load-suggestion-card" key={suggestion.orders.map(item => item.id).join('/')}>
          <h3><bdi>{order.pickupLocation}</bdi> {l('→', '←')} <bdi>{order.deliveryLocation}</bdi></h3>
          <p className="load-suggestion-service">{choiceLabel(serviceOptions, order.serviceType, locale)} · {choiceLabel(equipmentOptions, suggestion.equipment, locale)}</p>
          <Facts entries={[
            { label: l('Available vehicle', 'المركبة المتاحة'), value: <bdi>{suggestion.vehicle.code} · {suggestion.vehicle.name}</bdi> },
            { label: l('Weight / limit', 'الوزن / الحد'), value: `${n(suggestion.weightTonnes)} / ${n(suggestion.vehicle.capacityTonnes)} ${l('t', 'طن')}` },
            ...(suggestion.pallets ? [{ label: l('Pallets / limit', 'المنصات / الحد'), value: `${n(suggestion.pallets)} / ${n(suggestion.vehicle.capacityPallets)}` }] : []),
            { label: l('Booked revenue', 'الإيراد المحجوز'), value: money(suggestion.orders.reduce((sum, item) => sum + item.rate, 0), locale, currency) },
            { label: l('Pickup appointments', 'مواعيد الاستلام'), value: suggestion.firstPickupAt === suggestion.lastPickupAt
              ? displayTime(suggestion.firstPickupAt, locale)
              : <>{displayTime(suggestion.firstPickupAt, locale)} <span aria-hidden="true">–</span> {displayTime(suggestion.lastPickupAt, locale)}</> },
            { label: l('First delivery deadline', 'أول موعد نهائي للتسليم'), value: displayTime(suggestion.earliestDeliveryAt, locale) },
          ]} />
          <details className="load-suggestion-orders">
            <summary>{n(suggestion.orders.length)} {l('orders', 'طلبات')}</summary>
            <ul className="tr-linked">{suggestion.orders.map(item => <li key={item.id}>
              <div><bdi><strong>{item.reference}</strong></bdi> · {item.customerName}<small className="tr-secondary">{item.cargoDescription}</small></div>
              <span>{displayTime(item.pickupAt, locale)}</span>
            </li>)}</ul>
          </details>
          <p className="tr-note">{route ? <>
            <strong>{l('Saved estimate used to check delivery timing', 'التقدير المحفوظ للتحقق من توقيت التسليم')}</strong><br />
            <bdi>{route.reference}</bdi> · {displayTime(route.plannedDispatchAt, locale)} · {n(route.distanceKm)} {l('km', 'كم')} · {n(route.durationMinutes)} {l('min', 'دقيقة')}
          </> : l('No prior same-lane estimate is recorded.', 'لا يوجد تقدير سابق مسجل للمسار نفسه.')}</p>
          {onReview && <div className="tr-actions"><button type="button" className="secondary" onClick={() => onReview(suggestion)}>
            {l('Review suggested load', 'مراجعة الحمولة المقترحة')}
          </button></div>}
        </article>
      })}</div>}
    </Block>
}
