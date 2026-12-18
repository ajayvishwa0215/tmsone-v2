import { GridTable } from './grid-table'
import { useControlRead } from './control-tower-detail'
import { shortDate } from './control-tower-model'
import { errorText, formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'

type RankingRequest = { days: number; limit: number }
type LaneRanking = {
  from: string
  to: string
  lanes: { origin: string; destination: string; orders: number }[]
}

export function laneRankingQuestion(question: string): RankingRequest | undefined {
  const normalized = question.replace(/[٠-٩۰-۹]/g, digit => String(digit.charCodeAt(0) & 15))
  if (!/\blanes?\b|المسار|مسارات/.test(normalized)) return
  if (!/\b(top|busiest|most|count|volume|rank)\b|أعلى|أكبر|أكثر|ترتيب|عدد/.test(normalized)) return
  if (/\b(revenue|profit|cost|distance)\b|إيراد|ربح|تكلفة|مسافة/.test(normalized)) return
  const limit = Number(normalized.match(/(?:\btop\s+|أعلى\s+|أكبر\s+)(\d+)/)?.[1] ?? 10)
  const days = Number(normalized.match(/(?:\b(?:last|past)\s+|(?:آخر|اخر)\s+)(\d+)\s+(?:days?\b|يوم|أيام)/)?.[1] ?? 30)
  return { days: Math.max(1,Math.min(90,days)), limit: Math.max(1,Math.min(20,limit)) }
}

export function LaneRankingAnswer({ base, version, locale, selection }: {
  base: string; version: number; locale: Locale; selection: RankingRequest
}) {
  const l = (en: string,ar: string) => label(locale,en,ar)
  const result=useControlRead<LaneRanking>(`${base}/lane-ranking?days=${selection.days}&limit=${selection.limit}`,version)
  if (result?.error != null) return <p className="tr-error" role="alert">{errorText(result.error,locale)}</p>
  if (!result?.data) return <p className="tr-note">{l('Counting orders by lane…','جارٍ عد الطلبات حسب المسار…')}</p>
  const { from,to,lanes }=result.data
  return <section className="ct-lane-answer" aria-label={l('Lane ranking by orders','ترتيب المسارات حسب الطلبات')}>
    <h3>{l('Busiest lanes by order count','أكثر المسارات نشاطاً حسب عدد الطلبات')}</h3>
    <p className="tr-note">{shortDate(from,locale)} – {shortDate(to,locale)} · {l('By scheduled pickup date','حسب تاريخ الاستلام المجدول')}</p>
    {lanes.length ? <div className="table-scroll"><GridTable gridId="top-lanes" className="ct-table">
      <thead><tr>
        <th scope="col">{l('Pickup','الاستلام')}</th><th scope="col">{l('Delivery','التسليم')}</th><th scope="col">{l('Orders','الطلبات')}</th>
      </tr></thead>
      <tbody>{lanes.map(row=><tr key={JSON.stringify([row.origin,row.destination])}>
        <td><bdi>{row.origin}</bdi></td><td><bdi>{row.destination}</bdi></td><td>{formattedNumber(row.orders,locale)}</td>
      </tr>)}</tbody>
    </GridTable></div> : <p className="tr-note">{l('No orders have a scheduled pickup in this period.','لا توجد طلبات بتاريخ استلام مجدول في هذه الفترة.')}</p>}
  </section>
}
