import { createContext, useContext, useEffect, useId, useRef, useState } from 'react'
import type { CSSProperties, DragEvent, KeyboardEvent, PointerEvent } from 'react'
import { label } from './transport-model'
import type { Locale } from './transport-model'

export const GridLayoutScope = createContext('')
export const GridLayoutEnabled = createContext(false)

type LayoutColumn = { key: string; label: string; movable: boolean; actionWidth?: number }
type Preference = { order: string[]; widths: Record<string, number>; hidden: string[] }
type Resize = { key: string; start: number; initial: number; widths: Record<string, number> }
const dragType = 'application/x-tmsone-grid-column'
const layoutChange = 'tmsone-grid-columns-change'
const empty: Preference = { order: [], widths: {}, hidden: [] }
const minWidth = 80
const maxWidth = 1200
const clampWidth = (size: number) => Math.max(minWidth, Math.min(maxWidth, Math.round(size)))
const list = (value: unknown): string[] => Array.isArray(value) ? value.filter(item => typeof item === 'string') : []

function readLayout(key: string): Preference {
  if (!key) return empty
  try {
    const saved = JSON.parse(localStorage.getItem(key) ?? 'null')
    if (Array.isArray(saved)) return { ...empty, order: list(saved) }
    if (!saved || typeof saved !== 'object') return empty
    const widths = Object.fromEntries(Object.entries(saved.widths ?? {}).flatMap(([column, width]) =>
      typeof width === 'number' && Number.isFinite(width) ? [[column, clampWidth(width)]] : []))
    return { order: list(saved.order), widths, hidden: list(saved.hidden) }
  } catch {
    return empty
  }
}

export function useGridColumnLayout(gridId: string, columns: readonly LayoutColumn[], locale: Locale) {
  const scope = useContext(GridLayoutScope)
  const featureEnabled = useContext(GridLayoutEnabled)
  const instance = useId()
  const storageKey = gridId && scope ? `tmsone.grid.columns:${scope}:${gridId}` : ''
  const [saved, setSaved] = useState(() => ({ key: storageKey, preference: readLayout(storageKey) }))
  const [expanded, setExpanded] = useState(false)
  const [target, setTarget] = useState<{ key: string; side: 'before' | 'after' }>()
  const [notice, setNotice] = useState('')
  const [sizing, setSizing] = useState<{ key: string; scope: string; widths: Record<string, number> }>()
  const resize = useRef<Resize>(undefined)
  const drag = useRef<string>(undefined)
  const l = (en: string, ar: string) => label(locale, en, ar)
  const defaults = columns.filter(column => column.movable).map(column => column.key)
  const enabled = Boolean(featureEnabled && gridId && defaults.length)
  const preference = enabled ? (saved.key === storageKey ? saved.preference : readLayout(storageKey)) : empty
  const movable = [...new Set(preference.order.filter(key => defaults.includes(key)).concat(defaults))]
  const available = new Set(defaults)
  const names = new Map(columns.map(column => [column.key, column.label]))
  const hiddenKeys = new Set(preference.hidden.filter(key => available.has(key)))
  if (movable.every(key => hiddenKeys.has(key))) hiddenKeys.delete(movable[0])
  const visibleMovable = movable.filter(key => !hiddenKeys.has(key))
  let nextMovable = 0
  const orderAll = columns.map(column => column.movable ? movable[nextMovable++] : column.key)
  const hidden = (key: string) => hiddenKeys.has(key)
  const order = orderAll.filter(key => !hidden(key))
  const preview = enabled && sizing?.scope === storageKey ? sizing : undefined
  const widths = preview?.widths ?? preference.widths
  const sized = orderAll.some(key => Object.hasOwn(widths, key))
  const actionWidths = new Map(columns.map(column => [column.key, column.actionWidth ?? 0]))
  const width = (key: string) => sized ? Math.max(widths[key] ?? 140, actionWidths.get(key) ?? 0) : undefined
  const tableProps = { 'data-grid-layout-instance': instance, 'data-grid-custom-width': sized || undefined, style: sized ? {
    '--grid-layout-width': `${order.reduce((total, key) => total + (width(key) ?? 0), 0)}px`,
  } as CSSProperties : undefined }
  const changed = movable.some((key, index) => key !== defaults[index]) || hiddenKeys.size > 0 || sized

  useEffect(() => {
    if (!storageKey) return
    const sync = () => setSaved({ key: storageKey, preference: readLayout(storageKey) })
    const storageChanged = (event: StorageEvent) => {
      if (event.key === storageKey || event.key == null) sync()
    }
    const layoutChanged = (event: Event) => {
      if ((event as CustomEvent<string>).detail === storageKey) sync()
    }
    window.addEventListener('storage', storageChanged)
    window.addEventListener(layoutChange, layoutChanged)
    return () => {
      window.removeEventListener('storage', storageChanged)
      window.removeEventListener(layoutChange, layoutChanged)
    }
  }, [storageKey])

  function save(next: Preference) {
    setSaved({ key: storageKey, preference: next })
    if (!storageKey) return
    try {
      if (next.order.length || next.hidden.length || Object.keys(next.widths).length) localStorage.setItem(storageKey, JSON.stringify(next))
      else localStorage.removeItem(storageKey)
      window.dispatchEvent(new CustomEvent(layoutChange, { detail: storageKey }))
    } catch { /* Keep the layout for this visit if browser storage is unavailable. */ }
  }

  function place(key: string, position: number) {
    const from = visibleMovable.indexOf(key)
    if (from < 0 || position < 0 || position >= visibleMovable.length || from === position) return
    const next = visibleMovable.filter(item => item !== key)
    next.splice(position, 0, key)
    let nextVisible = 0
    const nextOrder = movable.map(item => hidden(item) ? item : next[nextVisible++])
    save({ ...preference, order: nextOrder.every((item, index) => item === defaults[index]) ? [] : nextOrder })
    setNotice(l(`Moved ${names.get(key)}.`, `تم نقل ${names.get(key)}.`))
  }

  function clearDrag() {
    drag.current = undefined
    setTarget(undefined)
  }

  function sideOf(event: DragEvent<HTMLElement>) {
    const bounds = event.currentTarget.getBoundingClientRect()
    const leftOfCenter = event.clientX < bounds.left + bounds.width / 2
    return leftOfCenter !== (locale === 'ar') ? 'before' : 'after'
  }

  function headerProps(key: string) {
    const size = width(key)
    const configurable = enabled && available.has(key) && !hidden(key)
    const marker = { 'data-grid-layout-column': key, hidden: hidden(key) || undefined,
      'data-grid-column-resizable': configurable || undefined, 'data-grid-column-width': size,
      style: size ? { inlineSize: size, width: size } : undefined }
    if (!configurable || visibleMovable.length < 2) return marker
    return {
      ...marker,
      'data-grid-insertion': target?.key === key ? target.side : undefined,
      onDragOver(event: DragEvent<HTMLElement>) {
        if (!drag.current || drag.current === key) return
        event.preventDefault()
        event.dataTransfer.dropEffect = 'move'
        const side = sideOf(event)
        setTarget(previous => previous?.key === key && previous.side === side ? previous : { key, side })
      },
      onDragLeave(event: DragEvent<HTMLElement>) {
        if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) {
          setTarget(previous => previous?.key === key ? undefined : previous)
        }
      },
      onDrop(event: DragEvent<HTMLElement>) {
        const source = drag.current
        if (!source || !available.has(source)) return
        event.preventDefault()
        const slot = visibleMovable.indexOf(key) + (sideOf(event) === 'after' ? 1 : 0)
        place(source, slot - (visibleMovable.indexOf(source) < slot ? 1 : 0))
        clearDrag()
      },
    }
  }

  function handle(key: string) {
    if (!enabled || !available.has(key) || hidden(key) || visibleMovable.length < 2) return null
    const name = names.get(key)
    return <button type="button" className="grid-column-handle" data-grid-column-handle={key} draggable
      title={l('Drag or use the arrow keys to move this column', 'اسحب العمود أو استخدم مفاتيح الأسهم لتحريكه')}
      aria-label={l(`Move column ${name}`, `تحريك العمود ${name}`)} aria-keyshortcuts="ArrowLeft ArrowRight"
      onDragStart={event => {
        drag.current = key
        event.dataTransfer.setData(dragType, key)
        event.dataTransfer.effectAllowed = 'move'
      }} onDragEnd={clearDrag} onKeyDown={(event: KeyboardEvent<HTMLButtonElement>) => {
        if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return
        event.preventDefault()
        const later = event.key === (locale === 'ar' ? 'ArrowLeft' : 'ArrowRight')
        place(key, visibleMovable.indexOf(key) + (later ? 1 : -1))
      }}>
      <svg width="12" height="16" viewBox="0 0 12 16" aria-hidden="true" fill="currentColor">
        <path d="M3 3h2v2H3zm4 0h2v2H7zM3 7h2v2H3zm4 0h2v2H7zM3 11h2v2H3zm4 0h2v2H7z" />
      </svg>
    </button>
  }

  function measuredWidths() {
    const row = document.querySelector<HTMLTableElement>(`table[data-grid-layout-instance="${instance}"]`)?.tHead?.rows[0]
    const measured = Object.fromEntries(Array.from(row?.cells ?? []).flatMap(cell => {
      const key = cell.dataset.gridLayoutColumn
      const size = cell.getBoundingClientRect().width
      return key && size > 0 ? [[key, clampWidth(size)]] : []
    }))
    return { ...measured, ...preference.widths }
  }

  function adjustWidth(key: string, delta: number) {
    const measured = measuredWidths()
    const start = measured[key] ?? 140
    const next = clampWidth(start + delta)
    if (next === start) return
    save({ ...preference, widths: { ...measured, [key]: next } })
  }

  function resizeFromPointer(event: PointerEvent<HTMLSpanElement>) {
    const active = resize.current
    if (!active || !event.currentTarget.hasPointerCapture(event.pointerId)) return undefined
    const delta = (event.clientX - active.start) * (locale === 'ar' ? -1 : 1)
    return { ...active.widths, [active.key]: clampWidth(active.initial + delta) }
  }

  function resizeHandle(key: string) {
    if (!enabled || !available.has(key) || hidden(key)) return null
    return <span className="grid-column-resize" data-grid-column-resize={key} tabIndex={0} role="separator" aria-orientation="vertical"
      aria-label={l(`Resize column ${names.get(key)}`, `تغيير عرض العمود ${names.get(key)}`)}
      aria-valuemin={minWidth} aria-valuemax={maxWidth} aria-valuenow={width(key)} aria-keyshortcuts="ArrowLeft ArrowRight"
      title={l('Drag the edge or use the arrow keys to resize', 'اسحب الحافة أو استخدم مفاتيح الأسهم لتغيير العرض')}
      data-resizing={preview?.key === key || undefined}
      onPointerDown={event => {
        if (!event.isPrimary || event.button !== 0) return
        event.preventDefault()
        event.currentTarget.focus({ preventScroll: true })
        event.currentTarget.setPointerCapture(event.pointerId)
        const measured = measuredWidths()
        resize.current = { key, start: event.clientX, initial: measured[key] ?? 140, widths: measured }
      }} onPointerMove={event => {
        const next = resizeFromPointer(event)
        if (next) setSizing({ key, scope: storageKey, widths: next })
      }} onPointerUp={event => {
        const next = resizeFromPointer(event)
        if (next && resize.current && next[key] !== resize.current.initial) save({ ...preference, widths: next })
        resize.current = undefined
        setSizing(undefined)
      }} onLostPointerCapture={() => { resize.current = undefined; setSizing(undefined) }} onKeyDown={event => {
        if (event.key === 'Escape' && resize.current) {
          event.stopPropagation()
          resize.current = undefined
          setSizing(undefined)
          return
        }
        if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return
        event.preventDefault()
        const delta = event.key === (locale === 'ar' ? 'ArrowLeft' : 'ArrowRight') ? 16 : -16
        adjustWidth(key, delta)
      }} />
  }

  function toggleVisibility(key: string) {
    if (!hidden(key) && visibleMovable.length <= 1) return
    save({ ...preference, hidden: hidden(key) ? [...hiddenKeys].filter(item => item !== key) : [...hiddenKeys, key] })
  }

  const controls = enabled ? <>
    <button className="grid-filter-button" type="button" aria-expanded={expanded} data-grid-columns
      onClick={() => setExpanded(value => !value)}>{l('Columns', 'الأعمدة')}</button>
    <button className="grid-filter-button" type="button" disabled={!changed} data-grid-reset-columns onClick={() => {
      save(empty)
      setNotice(l('Default column layout restored.', 'تمت استعادة تخطيط الأعمدة الافتراضي.'))
    }}>{l('Reset columns', 'استعادة ترتيب الأعمدة')}</button>
    {expanded && <ol className="grid-column-options" aria-label={l('Column layout', 'تخطيط الأعمدة')}>
      {movable.map(key => <li key={key}>
        <label><input type="checkbox" data-grid-column-visibility={key} checked={!hidden(key)}
          disabled={!hidden(key) && visibleMovable.length === 1} onChange={() => toggleVisibility(key)}
          aria-label={l(`Show ${names.get(key)}`, `إظهار ${names.get(key)}`)} />{names.get(key)}</label>
        <button type="button" className="grid-filter-button" disabled={hidden(key) || visibleMovable.indexOf(key) === 0}
          onClick={() => place(key, visibleMovable.indexOf(key) - 1)}
          aria-label={l(`Move ${names.get(key)} earlier`, `حرّك ${names.get(key)} إلى موضع سابق`)}>↑</button>
        <button type="button" className="grid-filter-button" disabled={hidden(key) || visibleMovable.indexOf(key) === visibleMovable.length - 1}
          onClick={() => place(key, visibleMovable.indexOf(key) + 1)}
          aria-label={l(`Move ${names.get(key)} later`, `حرّك ${names.get(key)} إلى موضع لاحق`)}>↓</button>
        <button type="button" className="grid-filter-button" disabled={hidden(key) || width(key) === minWidth}
          onClick={() => adjustWidth(key, -16)} aria-label={l(`Make ${names.get(key)} narrower`, `ضيّق العمود ${names.get(key)}`)}
          title={l('Narrower', 'أضيق')}>−</button>
        <button type="button" className="grid-filter-button" disabled={hidden(key) || width(key) === maxWidth}
          onClick={() => adjustWidth(key, 16)} aria-label={l(`Make ${names.get(key)} wider`, `وسّع العمود ${names.get(key)}`)}
          title={l('Wider', 'أعرض')}>+</button>
      </li>)}
    </ol>}
    <span className="grid-column-notice" role="status">{notice}</span>
  </> : null

  return { order, orderAll, hidden, width, tableProps, headerProps, handle, resizeHandle, controls, resizing: Boolean(preview) }
}
