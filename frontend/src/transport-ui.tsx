import type { InputHTMLAttributes, ReactNode, SelectHTMLAttributes, TextareaHTMLAttributes } from 'react'
import { choiceLabel, displayTime, formattedNumber, label, statuses, stopTypes } from './transport-model'
import type { Choice, Locale, Resource, Stop } from './transport-model'
import { SearchableLov } from './searchable-lov'
import { ShellGlyph } from './workspace-shell'

export function Block({ title, text, actions, children, className = '' }: {
  title: string
  text?: string
  actions?: ReactNode
  children: ReactNode
  className?: string
}) {
  return <section className={`panel tr-panel ${className}`}>
    <div className="panel-head tr-heading">
      <div><h2>{title}</h2>{text && <p>{text}</p>}</div>
      {actions && <div className="tr-actions">{actions}</div>}
    </div>
    {children}
  </section>
}

export function TextField({ title, wide, ...props }: InputHTMLAttributes<HTMLInputElement> & { title: string; wide?: boolean }) {
  return <label className={`tr-field${wide ? ' tr-wide' : ''}`}>
    <span>{title}</span>
    <input className="field" {...props} />
  </label>
}

export function SelectField({ title, wide, searchable, children, ...props }: SelectHTMLAttributes<HTMLSelectElement> & {
  title: string; wide?: boolean; searchable?: Locale
}) {
  const fieldClass = `tr-field${wide ? ' tr-wide' : ''}`
  if (searchable && !props.multiple && (props.size ?? 1) <= 1) return <div className={fieldClass}>
    <span>{title}</span><SearchableLov locale={searchable} label={title} className="field" {...props}>{children}</SearchableLov>
  </div>
  return <label className={fieldClass}><span>{title}</span><select className="field" {...props}>{children}</select></label>
}

export function TextArea({ title, wide = true, ...props }: TextareaHTMLAttributes<HTMLTextAreaElement> & { title: string; wide?: boolean }) {
  return <label className={`tr-field${wide ? ' tr-wide' : ''}`}><span>{title}</span><textarea className="field" {...props} /></label>
}

export function choices(options: Choice[], locale: Locale, current?: string | null) {
  return <>
    {current && !options.some(option => option.value === current) && <option value={current}>{current.replaceAll('_', ' ')}</option>}
    {options.map(option => <option key={option.value} value={option.value}>{label(locale, option.en, option.ar)}</option>)}
  </>
}

export function resources(items: Resource[], locale: Locale) {
  return items.map(item => {
    const info = [
      item.capacityTonnes != null && `${formattedNumber(item.capacityTonnes, locale)} ${label(locale, 't', 'طن')}`,
      item.capacityPallets != null && `${formattedNumber(item.capacityPallets, locale)} ${label(locale, 'pallets', 'منصات')}`,
      item.expiryDate && `${label(locale, 'expires', 'انتهاء')} ${item.expiryDate}`,
      item.availability && item.availability !== 'AVAILABLE' && choiceLabel(statuses, item.availability, locale),
    ].filter(Boolean)
    return <option key={item.id} value={item.id}>{item.code} · {item.name}{info.length ? ` · ${info.join(' · ')}` : ''}</option>
  })
}

export function Empty({ locale, children }: { locale: Locale; children?: ReactNode }) {
  return <p className="tr-empty">{children ?? label(locale, 'No matching records.', 'لا توجد سجلات مطابقة.')}</p>
}

export function Status({ value, locale }: { value: string; locale: Locale }) {
  return <span className="tr-status" data-status={value}>{choiceLabel(statuses, value, locale)}</span>
}

export function StopSequence({ stops, locale, showStatus = false }: { stops: Stop[]; locale: Locale; showStatus?: boolean }) {
  if (!stops.length) return <Empty locale={locale}>{label(locale, 'No scheduled stops.', 'لا توجد محطات مجدولة.')}</Empty>
  return <ol className="transport-stop-sequence" aria-label={label(locale, 'Scheduled stop sequence', 'تسلسل المحطات المجدولة')}>
    {stops.map(stop => <li key={stop.id} data-status={showStatus ? stop.status : undefined}>
      <b className="transport-stop-number">{formattedNumber(stop.sequence, locale)}</b>
      <div><b>{stop.location}</b>
        <small className="tr-secondary">{choiceLabel(stopTypes, stop.type, locale)} · {displayTime(stop.appointmentAt, locale)}</small>
        {showStatus && <Status locale={locale} value={stop.status} />}
      </div>
    </li>)}
  </ol>
}

export function Metrics({ entries }: { entries: { label: string; value: ReactNode }[] }) {
  return <div className="tr-metrics">{entries.map(entry => <div className="panel tr-metric" key={entry.label}>
    <small>{entry.label}</small><strong>{entry.value}</strong>
  </div>)}</div>
}

export function Facts({ entries }: { entries: { label: string; value: ReactNode }[] }) {
  return <dl className="tr-facts">
    {entries.map(entry => <div key={entry.label}><dt>{entry.label}</dt><dd>{entry.value ?? '—'}</dd></div>)}
  </dl>
}

export function SearchBar({ locale, text, setText, status, setStatus, values, onRefresh }: {
  locale: Locale
  text: string
  setText: (value: string) => void
  status: string
  setStatus: (value: string) => void
  values: string[]
  onRefresh?: () => void
}) {
  const searchLabel = label(locale, 'Search records', 'البحث في السجلات')
  const statusLabel = label(locale, 'Status', 'الحالة')
  const allStatuses = label(locale, 'All statuses', 'كل الحالات')
  return <div className="tr-filters tr-register-toolbar">
    <label className="tr-field tr-register-search">
      <ShellGlyph name="search" />
      <input className="field" type="search" aria-label={searchLabel} placeholder={searchLabel} value={text} onChange={event => setText(event.target.value)} />
    </label>
    {values.length > 0 && (values.length <= 4
      ? <div className="tr-register-status" role="group" aria-label={statusLabel}>
        <button type="button" aria-label={allStatuses} aria-pressed={!status} onClick={() => setStatus('')}>{label(locale, 'All', 'الكل')}</button>
        {values.map(value => <button type="button" key={value} aria-pressed={status === value}
          onClick={() => setStatus(value)}>{choiceLabel(statuses, value, locale)}</button>)}
      </div>
      : <select className="field tr-register-select" aria-label={statusLabel} value={status} onChange={event => setStatus(event.target.value)}>
      <option value="">{allStatuses}</option>
      {values.map(value => <option key={value} value={value}>{choiceLabel(statuses, value, locale)}</option>)}
    </select>)}
    {onRefresh && <button type="button" className="small-button" onClick={onRefresh}>{label(locale, '↻ Refresh', '↻ تحديث')}</button>}
  </div>
}
