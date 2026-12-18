import { useEffect, useState } from 'react'
import { api } from './api'
import { driverTime } from './digital-driver-model'
import { EntryDrawer } from './entry-drawer'
import { formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import './driver-assignment-notifications.css'

type Notification = {
  id: string
  tripId: string
  reference: string
  kind: 'ASSIGNED' | 'UPDATED'
  assignmentRole: 'PRIMARY' | 'HELPER'
  plannedDispatchAt: string | null
  createdAt: string
  read: boolean
}
type Inbox = { unreadCount: number; notifications: Notification[] }

export function DriverAssignmentNotifications({ base, locale, onOpenTrip }: {
  base: string
  locale: Locale
  onOpenTrip: (tripId: string) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [open, setOpen] = useState(false)
  const [revision, setRevision] = useState(0)
  const [inbox, setInbox] = useState<Inbox>()
  const [pending, setPending] = useState<string>()
  const [loadFailed, setLoadFailed] = useState(false)
  const [readFailed, setReadFailed] = useState(false)
  const endpoint = base + '/notifications'

  useEffect(() => {
    let request: AbortController | undefined
    const refresh = () => {
      if (document.visibilityState !== 'visible') return
      request?.abort()
      const current = new AbortController()
      request = current
      void api<Inbox>(endpoint, { signal: current.signal }).then(result => {
        if (current.signal.aborted) return
        setInbox(result)
        setLoadFailed(false)
      }).catch(() => {
        if (!current.signal.aborted) setLoadFailed(true)
      })
    }
    refresh()
    const timer = window.setInterval(refresh, 30_000)
    document.addEventListener('visibilitychange', refresh)
    return () => {
      request?.abort()
      window.clearInterval(timer)
      document.removeEventListener('visibilitychange', refresh)
    }
  }, [endpoint, revision])

  async function markRead(notification: Notification) {
    setPending(notification.id)
    setReadFailed(false)
    try {
      await api(endpoint + '/' + notification.id + '/read', { method: 'PUT' })
      setInbox(current => current && {
        unreadCount: Math.max(0, current.unreadCount - Number(current.notifications.some(row => row.id === notification.id && !row.read))),
        notifications: current.notifications.map(row => row.id === notification.id ? { ...row, read: true } : row),
      })
    } catch {
      setReadFailed(true)
    } finally {
      setPending(undefined)
      setRevision(value => value + 1)
    }
  }

  const title = l('Assignment notifications', 'إشعارات التكليفات')
  const unread = inbox?.unreadCount ?? 0
  const visibleCount = formattedNumber(unread, locale)
  return <>
    <div className="driver-notifications-trigger">
      <button type="button" className="secondary" aria-label={title} aria-haspopup="dialog" aria-expanded={open}
        aria-description={unread ? l(visibleCount + ' unread', visibleCount + ' غير مقروءة') : undefined}
        onClick={() => { setOpen(true); setRevision(value => value + 1) }}>
        {title}
        {unread > 0 && <span className="driver-notifications-badge" aria-hidden="true">{visibleCount}</span>}
      </button>
    </div>
    {open && <EntryDrawer title={title} onClose={() => setOpen(false)}>
      <div data-driver-notifications="" className="driver-notifications-inbox" dir={locale === 'ar' ? 'rtl' : 'ltr'}>
        <div className="driver-notifications-toolbar">
          <p role="status">{inbox ? l(visibleCount + ' unread', visibleCount + ' غير مقروءة')
            : !loadFailed && l('Checking for assignments…', 'جارٍ التحقق من التكليفات…')}</p>
          <button type="button" className="secondary" onClick={() => setRevision(value => value + 1)}>{l('Refresh', 'تحديث')}</button>
        </div>
        {loadFailed && <p className="tr-error" role="alert">{l('Unable to load notifications. Try refreshing.', 'تعذّر تحميل الإشعارات. حاول التحديث.')}</p>}
        {readFailed && <p className="tr-error" role="alert">{l('Unable to mark this notification as read.', 'تعذّر تعليم هذا الإشعار كمقروء.')}</p>}
        {inbox && !inbox.notifications.length && <p>{l('You have no assignment notifications.', 'ليس لديك إشعارات تكليفات.')}</p>}
        {!!inbox?.notifications.length && <ul className="driver-record-list">
          {inbox.notifications.map(row => <li key={row.id} data-notification-id={row.id} data-unread={!row.read}>
            <div className="driver-record-head">
              <h3>{row.kind === 'ASSIGNED' ? l('New trip assignment', 'تكليف برحلة جديدة')
                : l('Trip assignment updated', 'تم تحديث تكليف الرحلة')} · <bdi>{row.reference}</bdi></h3>
              {!row.read && <span className="driver-notifications-unread">{l('Unread', 'غير مقروء')}</span>}
            </div>
            <p>{row.assignmentRole === 'PRIMARY' ? l('Primary driver', 'السائق الأساسي') : l('Co-driver', 'السائق المساعد')} · <time>{driverTime(row.createdAt, locale)}</time></p>
            {row.plannedDispatchAt && <p>{l('Planned dispatch', 'وقت الإرسال المخطط')} · <time>{driverTime(row.plannedDispatchAt, locale)}</time></p>}
            <div className="tr-actions">
              <button type="button" className="secondary" onClick={() => {
                setOpen(false)
                onOpenTrip(row.tripId)
                if (!row.read) void markRead(row)
              }}>{l('Open trip', 'فتح الرحلة')}</button>
              {!row.read && <button type="button" className="secondary" disabled={!!pending}
                onClick={() => void markRead(row)}>{l('Mark as read', 'تعليم كمقروء')}</button>}
            </div>
          </li>)}
        </ul>}
      </div>
    </EntryDrawer>}
  </>
}
