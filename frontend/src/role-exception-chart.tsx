import { useId } from 'react'
import { alertConfig, severityLabel, totalAlerts } from './control-tower-model'
import type { AlertKind, ControlAlert } from './control-tower-model'
import { formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import './role-exception-chart.css'

export type RoleExceptionFilter = AlertKind | 'CRITICAL'

const severityLevels = ['CRITICAL', 'HIGH', 'MEDIUM'] as const

export function RoleExceptionChart({ alerts, matching, filter, locale, onFilter, onReview }: {
  alerts: ControlAlert[]
  matching: ControlAlert[]
  filter?: RoleExceptionFilter
  locale: Locale
  onFilter: (filter?: RoleExceptionFilter) => void
  onReview: () => void
}) {
  const titleId = useId()
  const l = (en: string, ar: string) => label(locale, en, ar)
  const n = (value: number) => formattedNumber(value, locale)
  const categories = [...new Map(alerts.map(alert => [alert.kind, alert])).values()]
    .sort((a, b) => b.totalOfKind - a.totalOfKind)
  const scale = Math.max(1, ...categories.map(item => item.totalOfKind))
  const total = filter === 'CRITICAL' ? matching.length : totalAlerts(matching)
  const summaryTitle = filter === 'CRITICAL' ? l('Listed critical alerts', 'التنبيهات الحرجة المعروضة')
    : filter ? l(...alertConfig[filter].title) : l('All categories', 'جميع الفئات')
  const severities = severityLevels.map(level => ({ level, count: matching.filter(alert => alert.severity === level).length }))
    .filter(item => item.count > 0)

  return <section className="panel tr-panel ct-role-chart" aria-labelledby={titleId} data-role-exception-chart>
    <header className="ct-role-chart__header">
      <div>
        <h2 id={titleId}>{l('Exceptions by category', 'الاستثناءات حسب الفئة')}</h2>
        <p>{l('Select a bar to filter the exceptions for this role.', 'اختر شريطًا لتصفية الاستثناءات الخاصة بهذا الدور.')}</p>
      </div>
      {filter && <button className="small-button" type="button" onClick={() => onFilter()} data-role-exception-reset>
        {l('Clear selection', 'مسح التحديد')}
      </button>}
    </header>
    {categories.length ? <div className="ct-role-chart__body">
      <ul className="ct-role-chart__bars" aria-label={l('Exception counts', 'عدد الاستثناءات')}>
        {categories.map(item => {
          const name = l(...alertConfig[item.kind].title)
          const isSelected = item.kind === filter
          return <li key={item.kind}>
            <button type="button" className="ct-role-chart__bar" data-role-exception-kind={item.kind} data-group={item.group}
              aria-pressed={isSelected} aria-label={`${name} · ${n(item.totalOfKind)}`}
              onClick={() => onFilter(isSelected ? undefined : item.kind)}>
              <span>{name}</span><strong>{n(item.totalOfKind)}</strong>
              <span className="ct-role-chart__track" aria-hidden="true">
                <i style={{ inlineSize: `${100 * item.totalOfKind / scale}%` }} />
              </span>
            </button>
          </li>
        })}
      </ul>
      <div className="ct-role-chart__summary" data-role-exception-summary>
        <div aria-live="polite">
          <h3>{summaryTitle}</h3>
          <p className="ct-role-chart__total"><strong>{n(total)}</strong> {total === 1 ? l('exception', 'استثناء') : l('exceptions', 'استثناءات')}</p>
        </div>
        {severities.length > 0 && <>
          <div className="ct-role-chart__severity-strip" aria-hidden="true">
            {severities.map(item => <span key={item.level} data-level={item.level} style={{ flex: item.count }} />)}
          </div>
          <ul className="ct-role-chart__severity-legend" aria-label={l('Severity of listed exceptions', 'خطورة الاستثناءات المعروضة')}>
            {severities.map(item => <li key={item.level} data-level={item.level}>
              {severityLabel(item.level, locale)} <strong>{n(item.count)}</strong>
            </li>)}
          </ul>
          {matching.length < total && <p className="ct-role-chart__sample">
            {l(`Severity shown for ${n(matching.length)} listed exceptions.`, `مستوى الخطورة معروض لـ ${n(matching.length)} من الاستثناءات المدرجة.`)}
          </p>}
        </>}
        {matching.length > 0 && <button type="button" className="secondary" onClick={onReview} data-role-exception-review>
          {l('Review exceptions', 'مراجعة الاستثناءات')} <span aria-hidden="true">↓</span>
        </button>}
      </div>
    </div> : <p className="ct-role-chart__empty">{l('No open exceptions for this role.', 'لا توجد استثناءات مفتوحة لهذا الدور.')}</p>}
  </section>
}
