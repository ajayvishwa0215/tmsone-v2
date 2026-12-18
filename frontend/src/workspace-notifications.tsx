import { formatLocale } from './transport-model'
import { useEffect, useId, useRef, useState } from 'react'
import type { CSSProperties } from 'react'
import { api } from './api'
import { alertConfig, localControlTime, severityLabel, totalAlerts } from './control-tower-model'
import { readStoredPreference } from './stored-preferences'
import type { ControlAlert, ControlOverview } from './control-tower-model'
import type { Locale } from './transport-model'
import './workspace-notifications.css'

type NotificationProps = {
  locale: Locale
  userId: string
  tenantId: string
  branchId: string
  enabled: boolean
  canNavigate: (screen: string) => boolean
  onNavigate: (screen: string) => void
}

const receiptLimit = 500
const refreshInterval = 60_000

function loadReceipts(key: string): string[] {
  try {
    const stored: unknown = JSON.parse(readStoredPreference(key) ?? '[]')
    return Array.isArray(stored)
      ? stored.filter((value): value is string => typeof value === 'string').slice(-receiptLimit)
      : []
  } catch {
    return []
  }
}

function alertId(alert: ControlAlert) {
  return [alert.kind, alert.entityId, alert.happenedAt, alert.severity].join(':')
}

export function WorkspaceNotifications(props: NotificationProps) {
  const scope = `${props.userId}:${props.tenantId}:${props.branchId}`
  return <BranchNotifications key={scope} {...props} storageKey={`tmsone:notification-receipts:${scope}`} />
}

function BranchNotifications({ locale, tenantId, branchId, enabled, canNavigate, onNavigate, storageKey }:
  NotificationProps & { storageKey: string }) {
  const l = (en: string, ar: string) => locale === 'ar' ? ar : en
  const [open, setOpen] = useState(false)
  const [revision, setRevision] = useState(0)
  const [panelTop, setPanelTop] = useState(78)
  const [receipts, setReceipts] = useState(() => loadReceipts(storageKey))
  const [result, setResult] = useState<{ revision: number; data?: ControlOverview; failed?: boolean }>()
  const root = useRef<HTMLDivElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  const panelId = useId()
  const headingId = useId()
  const numberFormat = new Intl.NumberFormat(formatLocale(locale))
  const refresh = () => setRevision(value => value + 1)

  useEffect(() => {
    if (!enabled) return
    const request = new AbortController()
    const path = `/api/v1/tenants/${encodeURIComponent(tenantId)}/branches/${encodeURIComponent(branchId)}/control-tower/overview?days=7`
    void api<ControlOverview>(path, { signal: request.signal }).then(data => {
      if (!request.signal.aborted) setResult({ revision, data })
    }).catch(() => {
      if (!request.signal.aborted) setResult({ revision, failed: true })
    })
    return () => request.abort()
  }, [enabled, tenantId, branchId, revision])

  useEffect(() => {
    if (!enabled) return
    const timer = window.setInterval(() => {
      if (document.visibilityState === 'visible') setRevision(value => value + 1)
    }, refreshInterval)
    return () => window.clearInterval(timer)
  }, [enabled])

  useEffect(() => {
    const onStorage = (event: StorageEvent) => {
      if (event.key === storageKey || event.key === null) setReceipts(loadReceipts(storageKey))
    }
    window.addEventListener('storage', onStorage)
    return () => window.removeEventListener('storage', onStorage)
  }, [storageKey])

  useEffect(() => {
    if (!open) return
    const movePanel = () => setPanelTop((trigger.current?.getBoundingClientRect().bottom ?? 70) + 8)
    const dismiss = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false)
    }
    const escape = (event: KeyboardEvent) => {
      if (event.key !== 'Escape') return
      setOpen(false)
      trigger.current?.focus()
    }
    movePanel()
    heading.current?.focus({ preventScroll: true })
    document.addEventListener('pointerdown', dismiss)
    document.addEventListener('keydown', escape)
    window.addEventListener('resize', movePanel)
    return () => {
      document.removeEventListener('pointerdown', dismiss)
      document.removeEventListener('keydown', escape)
      window.removeEventListener('resize', movePanel)
    }
  }, [open])

  const data = enabled ? result?.data : undefined
  const alerts = data?.alerts.filter(alert => {
    const configuration = alertConfig[alert.kind]
    return configuration && canNavigate(configuration.screen)
  }) ?? []
  const loading = enabled && result?.revision !== revision
  const failed = enabled && result?.failed && !loading
  const read = new Set(receipts)
  const unread = alerts.filter(alert => !read.has(alertId(alert)))
  const total = totalAlerts(alerts)

  function markRead(ids: string[]) {
    const next = [...new Set([...loadReceipts(storageKey), ...receipts, ...ids])].slice(-receiptLimit)
    setReceipts(next)
    try {
      localStorage.setItem(storageKey, JSON.stringify(next))
    } catch {
      // Keep the current view usable when browser storage is unavailable.
    }
  }

  return <div className="rw-notifications" ref={root}
    style={{ '--rw-notifications-top': `${panelTop}px` } as CSSProperties}>
    <button type="button" className="rw-notifications__bell" ref={trigger} aria-expanded={open}
      aria-controls={open ? panelId : undefined} aria-haspopup="dialog"
      aria-label={unread.length ? l(`Notifications, ${numberFormat.format(unread.length)} unread`, `الإشعارات، ${numberFormat.format(unread.length)} غير مقروءة`) : l('Notifications', 'الإشعارات')}
      title={l('Notifications', 'الإشعارات')} onClick={() => setOpen(value => !value)}>
      <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.7"
        strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
        <path d="M18 8a6 6 0 0 0-12 0c0 5-1.4 6.4-2.3 7.6-.4.6 0 1.4.8 1.4h15c.8 0 1.2-.8.8-1.4C19.4 14.4 18 13 18 8Z" />
        <path d="M9.8 20a2.4 2.4 0 0 0 4.4 0" />
      </svg>
      {unread.length > 0 && <span className="rw-notifications__badge" aria-hidden="true">
        {unread.length > 99 ? `${numberFormat.format(99)}+` : numberFormat.format(unread.length)}
      </span>}
    </button>
    {open && <section className="rw-notifications__panel" id={panelId} role="dialog" aria-labelledby={headingId}>
      <header className="rw-notifications__header">
        <h2 id={headingId} ref={heading} tabIndex={-1}>{l('Notifications', 'الإشعارات')}</h2>
        <button type="button" className="rw-notifications__close" aria-label={l('Close notifications', 'إغلاق الإشعارات')} onClick={() => {
          setOpen(false)
          trigger.current?.focus()
        }}>×</button>
      </header>
      {enabled && <div className="rw-notifications__toolbar">
        <span aria-live="polite">{loading ? l('Checking for updates…', 'جارٍ التحقق من التحديثات…') : data
          ? l(`${numberFormat.format(unread.length)} unread`, `${numberFormat.format(unread.length)} غير مقروءة`)
          : l('Branch alerts', 'تنبيهات الفرع')}</span>
        <div className="rw-notifications__tools">
          <button type="button" onClick={refresh} disabled={loading}>{l('Refresh', 'تحديث')}</button>
          {unread.length > 0 && <button type="button" onClick={() => markRead(unread.map(alertId))}>
            {total > alerts.length ? l('Mark shown as read', 'تعليم المعروضة كمقروءة') : l('Mark all as read', 'تعليم الكل كمقروءة')}
          </button>}
        </div>
      </div>}
      {alerts.length > 0 ? <ul className="rw-notifications__list" aria-busy={loading || undefined}>
        {alerts.map(alert => {
          const info = alertConfig[alert.kind]
          const id = alertId(alert)
          const title = l(...info.title)
          return <li key={id}>
            <button type="button" className="rw-notifications__item" data-unread={!read.has(id)}
              title={l(`Open ${title} in ${info.screen}`, `فتح ${title}`)} onClick={() => {
                markRead([id])
                setOpen(false)
                trigger.current?.focus()
                onNavigate(info.screen)
              }}>
              <span className="rw-notifications__dot" data-level={alert.severity} aria-hidden="true" />
              <span className="rw-notifications__copy">
                <strong>{title} <bdi>{alert.reference}</bdi></strong>
                {alert.subject && <small><bdi>{alert.subject}</bdi></small>}
                <small>{severityLabel(alert.severity, locale)}{alert.happenedAt ? ` · ${localControlTime(alert.happenedAt, locale, data?.freshness.timezone)}` : ''}</small>
              </span>
              <span className="rw-notifications__arrow" aria-hidden="true">{locale === 'ar' ? '‹' : '›'}</span>
            </button>
          </li>
        })}
      </ul> : <p className="rw-notifications__message" role={failed ? 'alert' : 'status'}>
        {failed ? l('Could not load branch alerts. Try Refresh.', 'تعذّر تحميل تنبيهات الفرع. جرّب التحديث.')
          : loading ? l('Loading branch alerts…', 'جارٍ تحميل تنبيهات الفرع…')
          : !tenantId || !branchId ? l('Select a branch to see its notifications.', 'اختر فرعًا لعرض إشعاراته.')
          : l('No alerts for this workspace.', 'لا توجد تنبيهات لمساحة العمل هذه.')}
      </p>}
      {total > alerts.length && <p className="rw-notifications__limit">
        {l(`Showing ${numberFormat.format(alerts.length)} of ${numberFormat.format(total)} alerts.`, `عرض ${numberFormat.format(alerts.length)} من ${numberFormat.format(total)} تنبيهات.`)}
      </p>}
    </section>}
  </div>
}
