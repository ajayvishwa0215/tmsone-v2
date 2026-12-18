import { useEffect, useId, useRef } from 'react'
import type { ReactNode } from 'react'
import './entry-drawer.css'

export function EntryDrawer({ title, description, children, onClose, wide, busy, className, closeLabel }: {
  title: string
  description?: string
  children: ReactNode
  onClose: () => void
  wide?: boolean
  busy?: boolean
  className?: string
  closeLabel?: string
}) {
  const dialog = useRef<HTMLDialogElement>(null)
  const heading = useRef<HTMLHeadingElement>(null)
  const titleId = useId()
  const descriptionId = useId()

  useEffect(() => {
    const surface = dialog.current
    if (!surface) return
    const trigger = document.activeElement
    surface.showModal()
    heading.current?.focus({ preventScroll: true })
    return () => {
      surface.close()
      if (trigger instanceof HTMLElement && trigger.isConnected) trigger.focus({ preventScroll: true })
    }
  }, [])

  return <dialog ref={dialog} className={`entry-drawer${wide ? ' entry-drawer--wide' : ''}${className ? ' '+className : ''}`}
    aria-labelledby={titleId} aria-describedby={description ? descriptionId : undefined} aria-busy={busy || undefined}
    onCancel={event => {
      event.preventDefault()
      if (!busy) onClose()
    }}>
    <header className="entry-drawer__header">
      <div>
        <h2 id={titleId} ref={heading} tabIndex={-1}>{title}</h2>
        {description && <p id={descriptionId}>{description}</p>}
      </div>
      <button type="button" className="entry-drawer__close" aria-label={closeLabel} disabled={busy} onClick={onClose}>
        <span aria-hidden="true">×</span>
        <span className="entry-drawer__close-label entry-drawer__close-label--en">Close form</span>
        <span className="entry-drawer__close-label entry-drawer__close-label--ar">إغلاق النموذج</span>
      </button>
    </header>
    <div className="entry-drawer__content">{children}</div>
  </dialog>
}
