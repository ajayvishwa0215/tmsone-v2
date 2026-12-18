import { useEffect, useId, useRef, useState } from 'react'
import type { PointerEvent as ReactPointerEvent, ReactNode } from 'react'
import { createPortal } from 'react-dom'
import type { Locale } from './transport-model'

type Position = { x: number; y: number }
type Drag = { pointer: number; startX: number; startY: number; bounds: DOMRect; position?: Position }
const inset = 12
const clamp = (value: number) => Math.min(1, Math.max(0, value))

function readPosition(key: string): Position | undefined {
  try {
    const saved = JSON.parse(localStorage.getItem(key) ?? 'null')
    if (saved && Number.isFinite(saved.x) && Number.isFinite(saved.y)) {
      return { x: clamp(saved.x), y: clamp(saved.y) }
    }
  } catch { /* Use the default corner when a saved position is unavailable. */ }
}

function positionFrom(bounds: DOMRect, dx: number, dy: number): Position {
  return {
    x: clamp((bounds.left + dx - inset) / Math.max(1, document.documentElement.clientWidth - bounds.width - 2 * inset)),
    y: clamp((bounds.top + dy - inset) / Math.max(1, document.documentElement.clientHeight - bounds.height - 2 * inset)),
  }
}

export function DynaCompanion({ preferenceKey, locale, label, note, showNoteWhenTucked, children, onOpen, onTuck }: {
  preferenceKey: string
  locale: Locale
  label: string
  note?: ReactNode
  showNoteWhenTucked?: boolean
  children: ReactNode
  onOpen: () => void
  onTuck: () => void
}) {
  const positionKey = preferenceKey + ':position'
  const tuckedKey = preferenceKey + ':tucked'
  const launcherId = useId()
  const [position, setPosition] = useState(() => readPosition(positionKey))
  const [tucked, setTucked] = useState(() => {
    try { return localStorage.getItem(tuckedKey) === 'yes' } catch { return false }
  })
  const holder = useRef<HTMLDivElement>(null)
  const drag = useRef<Drag>(undefined)
  const dragged = useRef(false)
  const pointerListeners = useRef<AbortController>(undefined)
  useEffect(() => () => pointerListeners.current?.abort(), [])

  function savePosition(next: Position) {
    setPosition(next)
    try { localStorage.setItem(positionKey, JSON.stringify(next)) } catch { /* This visit only. */ }
  }

  function startDrag(event: ReactPointerEvent<HTMLButtonElement>) {
    const bounds = holder.current?.getBoundingClientRect()
    if (!bounds || event.button !== 0 || !event.isPrimary) return
    dragged.current = false
    drag.current = { pointer: event.pointerId, startX: event.clientX, startY: event.clientY, bounds }
    pointerListeners.current?.abort()
    const listeners = new AbortController()
    pointerListeners.current = listeners
    const options = { signal: listeners.signal, capture: true }
    window.addEventListener('pointermove', moveDrag, options)
    window.addEventListener('pointerup', endDrag, options)
    window.addEventListener('pointercancel', endDrag, options)
    event.currentTarget.setPointerCapture(event.pointerId)
  }

  function toggleTucked() {
    const next = !tucked
    setTucked(next)
    if (next) onTuck()
    try { localStorage.setItem(tuckedKey, next ? 'yes' : 'no') } catch { /* This visit only. */ }
  }

  function moveDrag(event: PointerEvent) {
    const current = drag.current
    if (!current || current.pointer !== event.pointerId) return
    const dx = event.clientX - current.startX
    const dy = event.clientY - current.startY
    if (!dragged.current && Math.hypot(dx, dy) < 5) return
    dragged.current = true
    current.position = positionFrom(current.bounds, dx, dy)
    setPosition(current.position)
  }

  function endDrag(event: PointerEvent) {
    const current = drag.current
    if (!current || current.pointer !== event.pointerId) return
    drag.current = undefined
    pointerListeners.current?.abort()
    const dx = event.clientX - current.startX
    const dy = event.clientY - current.startY
    const finalPosition = event.type === 'pointerup' && (dragged.current || Math.hypot(dx, dy) >= 5)
      ? positionFrom(current.bounds, dx, dy) : current.position
    if (finalPosition) {
      dragged.current = true
      savePosition(finalPosition)
    }
  }

  const placement = position ? {
    left: tucked ? undefined : `calc(${position.x * 100}% + ${(1 - 2 * position.x) * inset}px)`,
    top: `calc(${position.y * 100}% + ${(1 - 2 * position.y) * inset}px)`,
    transform: `translate(${tucked ? 0 : -position.x * 100}%, ${-position.y * 100}%)`,
  } : undefined
  const toggleLabel = locale === 'ar'
    ? tucked ? 'إظهار مساعد داينا المصغّر' : 'طي مساعد داينا المصغّر'
    : tucked ? 'Slide out Dyna companion' : 'Tuck away Dyna companion'
  return createPortal(<div className="dyna-companion" ref={holder} lang={locale} dir={locale === 'ar' ? 'rtl' : 'ltr'}
    data-positioned={position ? true : undefined} data-tucked={tucked} data-dragging={!!drag.current && dragged.current}
    data-note-side={position ? position.x < .5 ? 'right' : 'left' : undefined} style={placement}>
    {(!tucked || showNoteWhenTucked) && note}
    <div className="dyna-companion__launcher">
      <button className="dyna-companion__button" id={launcherId} type="button" aria-label={label} title={label}
        disabled={tucked} aria-hidden={tucked || undefined}
        aria-haspopup="dialog" data-dyna-companion onPointerDown={startDrag}
        onClick={event => {
          if (dragged.current && event.detail > 0) { dragged.current = false; return }
          onOpen()
        }} onKeyDown={event => {
          const moves: Record<string, [number, number]> = {
            ArrowLeft: [-24, 0], ArrowRight: [24, 0], ArrowUp: [0, -24], ArrowDown: [0, 24],
          }
          const move = moves[event.key]
          const bounds = holder.current?.getBoundingClientRect()
          if (!move || !bounds || event.altKey || event.ctrlKey || event.metaKey) return
          event.preventDefault()
          savePosition(positionFrom(bounds, ...move))
        }}>{children}</button>
      <button className="dyna-companion__slide" type="button" data-dyna-slide-toggle
        aria-label={toggleLabel} title={toggleLabel} aria-expanded={!tucked} aria-controls={launcherId} onClick={toggleTucked}>
        <svg viewBox="0 0 16 16" width="16" height="16" aria-hidden="true" fill="none" stroke="currentColor" strokeWidth="1.7"
          strokeLinecap="round" strokeLinejoin="round"><path d={tucked ? 'M10 4 6 8l4 4' : 'm6 4 4 4-4 4'} /></svg>
      </button>
    </div>
  </div>, document.body)
}
