import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react'
import type { CSSProperties, KeyboardEvent, ReactNode, SelectHTMLAttributes } from 'react'
import { appText } from './app-locale'
import type { Locale } from './transport-model'
import { normalizeSearch } from './workspace-search'
import './searchable-lov.css'

type Option = { value: string; label: string; search: string; disabled: boolean }
type Selection = Pick<Option, 'value' | 'label'>

type Props = Omit<SelectHTMLAttributes<HTMLSelectElement>, 'multiple' | 'size'> & {
  locale: Locale
  label: string
  rootClassName?: string
  triggerClassName?: string
  hideChevron?: boolean
  triggerContent?: (selectedLabel: string) => ReactNode
  matchText?: (value: string) => string
}

const emptySelection: Selection = { value: '', label: '' }

function searchableText(value: string) {
  return normalizeSearch(value.replace(/[٠-٩۰-۹]/g, digit => String(digit.charCodeAt(0) - (digit >= '۰' ? 0x6f0 : 0x660))))
}

function readOptions(select: HTMLSelectElement, matchText?: Props['matchText']): Option[] {
  return Array.from(select.options).filter(option => !option.hidden).map(option => ({
    value: option.value,
    label: option.label,
    search: searchableText([option.label, option.getAttribute('data-search'), option.parentElement?.getAttribute('label'),
      matchText?.(option.value)].filter(Boolean).join(' ')),
    disabled: option.disabled || (option.parentElement instanceof HTMLOptGroupElement && option.parentElement.disabled),
  }))
}

function readSelection(select: HTMLSelectElement): Selection {
  return { value: select.value, label: select.selectedOptions[0]?.label ?? '' }
}

function panelPosition(trigger: HTMLButtonElement, locale: Locale): CSSProperties {
  const bounds = trigger.getBoundingClientRect()
  const viewport = window.visualViewport
  const left = viewport?.offsetLeft ?? 0
  const top = viewport?.offsetTop ?? 0
  const width = viewport?.width ?? window.innerWidth
  const height = viewport?.height ?? window.innerHeight
  const margin = 10
  const gap = 6
  const panelWidth = Math.min(Math.max(bounds.width, 236), width - 2 * margin)
  const inlineStart = locale === 'ar' ? bounds.right - panelWidth : bounds.left
  const below = top + height - bounds.bottom - gap - margin
  const above = bounds.top - top - gap - margin
  const placeAbove = below < 230 && above > below
  return {
    left: Math.min(Math.max(inlineStart, left + margin), left + width - margin - panelWidth),
    width: panelWidth,
    top: placeAbove ? 'auto' : Math.max(top + margin, bounds.bottom + gap),
    bottom: placeAbove ? window.innerHeight - bounds.top + gap : 'auto',
    maxHeight: Math.max(90, Math.min(352, placeAbove ? above : below)),
  }
}

function Chevron() {
  return <svg className="lov-chevron" width="15" height="15" viewBox="0 0 16 16" fill="none" stroke="currentColor"
    strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
    <path d="m4 6 4 4 4-4" />
  </svg>
}

export function SearchableLov({ locale, label, rootClassName, triggerClassName, hideChevron = false, triggerContent,
  className, children, onChange, onInvalid, value, defaultValue, disabled, required, tabIndex, matchText, ...nativeProps }: Props) {
  const native = useRef<HTMLSelectElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const panel = useRef<HTMLDivElement>(null)
  const input = useRef<HTMLInputElement>(null)
  const root = useRef<HTMLDivElement>(null)
  const id = useId()
  const [selection, setSelection] = useState(emptySelection)
  const [options, setOptions] = useState<Option[]>([])
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [highlight, setHighlight] = useState<string>()
  const [invalid, setInvalid] = useState(false)
  const [position, setPosition] = useState<CSSProperties>()
  const listId = id + '-list'
  const valueId = id + '-value'
  const validationId = id + '-validation'
  const searchLabel = appText(locale, 'Search options', 'ابحث في الخيارات', 'Rechercher une option')
  const requiredText = appText(locale, 'Select an option to continue.', 'اختر أحد الخيارات للمتابعة.', 'Sélectionnez une option pour continuer.')
  const queryText = searchableText(query)
  const matches = useMemo(() => {
    if (!queryText) return options
    const words = queryText.split(' ')
    const compact = words.join('')
    return options.filter(option => words.every(word => option.search.includes(word)) ||
      (compact.length > 1 && option.search.replaceAll(' ', '').includes(compact)))
  }, [options, queryText])
  const candidates = useMemo(() => matches.filter(option => !option.disabled), [matches])
  const preferredValue = queryText ? highlight : highlight ?? selection.value
  const active = candidates.find(option => option.value === preferredValue) ?? candidates[0]
  const optionId = (position: number) => listId + '-' + position
  const activeId = active ? optionId(matches.indexOf(active)) : undefined

  function syncSelection(select: HTMLSelectElement) {
    const next = readSelection(select)
    setSelection(current => current.value === next.value && current.label === next.label ? current : next)
  }

  useLayoutEffect(() => {
    const select = native.current
    if (!select) return
    syncSelection(select)
    if (open) setOptions(readOptions(select, matchText))
    if (select.validity.valid) setInvalid(false)
  }, [children, value, defaultValue, required, open, matchText])

  useEffect(() => {
    const select = native.current
    const form = select?.form
    if (!select || !form) return
    function reset() {
      setOpen(false)
      setInvalid(false)
      if (select) queueMicrotask(() => syncSelection(select))
    }
    form.addEventListener('reset', reset)
    return () => form.removeEventListener('reset', reset)
  }, [nativeProps.form])

  useLayoutEffect(() => {
    const flyout = panel.current
    const button = trigger.current
    if (!flyout || !button || !open || disabled) return
    const move = (event?: Event) => {
      if (event?.target instanceof Node && flyout.contains(event.target)) return
      setPosition(panelPosition(button, locale))
    }
    move()
    const popover = typeof flyout.showPopover === 'function'
    if (popover) flyout.showPopover()
    input.current?.focus({ preventScroll: true })
    window.addEventListener('resize', move)
    window.addEventListener('scroll', move, true)
    window.visualViewport?.addEventListener('resize', move)
    window.visualViewport?.addEventListener('scroll', move)
    const outside = (event: PointerEvent) => {
      if (event.target instanceof Node && !root.current?.contains(event.target)) setOpen(false)
    }
    const toggle = (event: Event) => {
      if ((event as ToggleEvent).newState === 'closed') setOpen(false)
    }
    document.addEventListener('pointerdown', outside, true)
    if (popover) flyout.addEventListener('toggle', toggle)
    return () => {
      if (popover) {
        flyout.removeEventListener('toggle', toggle)
        flyout.hidePopover()
      }
      document.removeEventListener('pointerdown', outside, true)
      window.removeEventListener('resize', move)
      window.removeEventListener('scroll', move, true)
      window.visualViewport?.removeEventListener('resize', move)
      window.visualViewport?.removeEventListener('scroll', move)
    }
  }, [open, disabled, locale])

  useLayoutEffect(() => {
    if (open && activeId) document.getElementById(activeId)?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  }, [open, activeId, query])

  function show() {
    if (disabled || open) return
    setQuery('')
    setHighlight(undefined)
    setOpen(true)
  }

  function close(restoreFocus: boolean) {
    setOpen(false)
    if (restoreFocus) trigger.current?.focus({ preventScroll: true })
  }

  function choose(option: Option) {
    const select = native.current
    if (!select || option.disabled) return
    if (select.value !== option.value) {
      select.value = option.value
      select.dispatchEvent(new Event('change', { bubbles: true }))
    }
    close(true)
  }

  function onSearchKey(event: KeyboardEvent<HTMLInputElement>) {
    if (event.nativeEvent.isComposing) return
    if (event.key === 'Escape') {
      event.preventDefault()
      event.stopPropagation()
      close(true)
    } else if (event.key === 'Enter') {
      event.preventDefault()
      if (active) choose(active)
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault()
      const direction = event.key === 'ArrowDown' ? 1 : -1
      if (!active) return
      const next = Math.min(candidates.length - 1, Math.max(0, candidates.indexOf(active) + direction))
      setHighlight(candidates[next].value)
    }
  }

  const expanded = open && !disabled
  const describedBy = [nativeProps['aria-describedby'], !triggerContent && valueId].filter(Boolean).join(' ') || undefined
  return <div ref={root} className={['searchable-lov', rootClassName].filter(Boolean).join(' ')} lang={locale}
    dir={locale === 'ar' ? 'rtl' : 'ltr'} onBlur={event => {
      if (event.relatedTarget instanceof Node && !event.currentTarget.contains(event.relatedTarget)) setOpen(false)
    }}>
    <select {...nativeProps} ref={native} value={value} defaultValue={defaultValue} required={required} disabled={disabled}
      className="lov-native" tabIndex={-1} aria-hidden="true"
      onChange={event => {
        if (value === undefined) syncSelection(event.currentTarget)
        setInvalid(!event.currentTarget.validity.valid)
        onChange?.(event)
      }}
      onInvalid={event => {
        onInvalid?.(event)
        if (event.defaultPrevented) return
        event.preventDefault()
        setInvalid(true)
        const select = event.currentTarget
        const first = select.form?.querySelector('input:invalid, select:invalid, textarea:invalid')
        if (!first || first === select) show()
      }}>{children}</select>
    <button ref={trigger} type="button" className={['lov-trigger searchable-lov__trigger', className, triggerClassName].filter(Boolean).join(' ')}
      title={selection.label || label} aria-label={label} aria-invalid={invalid || undefined}
      aria-describedby={describedBy}
      aria-haspopup="listbox" aria-expanded={expanded} aria-controls={expanded ? listId : undefined}
      onClick={() => expanded ? close(true) : show()} disabled={disabled} tabIndex={tabIndex}
      onKeyDown={event => {
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') { event.preventDefault(); show() }
      }}>
      {triggerContent ? triggerContent(selection.label) : <>
        <bdi id={valueId} className="lov-value">{selection.label || appText(locale, 'Select…', 'اختر…', 'Sélectionner…')}</bdi>
        {!hideChevron && <Chevron />}
      </>}
    </button>
    <div ref={panel} className="lov-panel" popover="manual" data-open={expanded || undefined} style={position}>
      {expanded && <>
        <div className="lov-searchbox">
          <svg width="17" height="17" viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.4"
            strokeLinecap="round" aria-hidden="true" focusable="false"><circle cx="8.4" cy="8.4" r="5.3" /><path d="m12.4 12.4 4.1 4.1" /></svg>
          <input ref={input} className="lov-query" type="search" dir="auto" role="combobox" aria-autocomplete="list" aria-expanded="true"
            aria-controls={listId} aria-activedescendant={activeId} aria-label={searchLabel}
            aria-describedby={invalid ? validationId : undefined} autoComplete="off" maxLength={160}
            placeholder={searchLabel} value={query} onKeyDown={onSearchKey}
            onChange={event => { setQuery(event.target.value); setHighlight(undefined) }} />
        </div>
        {invalid && <p id={validationId} className="lov-invalid" role="alert">{requiredText}</p>}
        <ul id={listId} className="lov-options" role="listbox" aria-label={label}>
          {matches.map((option, index) => <li key={option.value + ':' + index} id={optionId(index)} className="lov-option"
            role="option" aria-selected={selection.value === option.value} aria-disabled={option.disabled || undefined}
            data-active={active === option || undefined} data-value={option.value}
            onPointerDown={event => { if (event.pointerType === 'mouse') event.preventDefault() }}
            onClick={() => choose(option)}>
            <bdi>{option.label}</bdi>
            {selection.value === option.value && <span className="lov-check" aria-hidden="true">✓</span>}
          </li>)}
        </ul>
        {!matches.length && <p className="lov-empty" role="status">
          {appText(locale, 'No matching options.', 'لا توجد خيارات مطابقة.', 'Aucune option correspondante.')}
        </p>}
      </>}
    </div>
  </div>
}

