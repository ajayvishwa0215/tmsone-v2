import { useEffect, useId, useRef, useState } from 'react'
import type { KeyboardEvent } from 'react'
import { appText } from './app-locale'
import type { Locale } from './transport-model'
import { ShellGlyph } from './workspace-shell'
import './workspace-search-palette.css'

export type WorkspaceSearchResult = {
  id: string
  name: string
  group: string
  details?: string
  kind?: 'screen' | 'document'
}

type Props = {
  locale: Locale
  query: string
  onQuery: (value: string) => void
  screens: readonly WorkspaceSearchResult[]
  documents: readonly WorkspaceSearchResult[]
  documentsFirst?: boolean
  documentState?: 'loading' | 'error'
  onNavigate: (result: WorkspaceSearchResult) => void
  onOpenChange?: (open: boolean) => void
  scopeLabel?: string
}

const paths = {
  document: 'M6 3h8l4 4v14H6zM14 3v5h4M9 12h6m-6 4h6',
  screen: 'M4 5h16v14H4zm0 4h16m-11 0v10',
  up: 'm7 11 5-5 5 5m-5-5v12',
  down: 'm7 13 5 5 5-5m-5 5V6',
  enter: 'M19 5v9H6m5-5-5 5 5 5',
}

function SearchGlyph({ name }: { name: keyof typeof paths }) {
  return <svg className={name === 'enter' ? 'palette-enter' : undefined} width="18" height="18" viewBox="0 0 24 24"
    fill="none" stroke="currentColor" strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round"
    aria-hidden="true" focusable="false"><path d={paths[name]} /></svg>
}

export function WorkspaceSearch({ locale, query, onQuery, screens, documents, documentsFirst, documentState, onNavigate, onOpenChange, scopeLabel }: Props) {
  const t = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const dialog = useRef<HTMLDialogElement>(null)
  const opener = useRef<HTMLButtonElement>(null)
  const input = useRef<HTMLInputElement>(null)
  const previousFocus = useRef<HTMLElement>(null)
  const backdropPressed = useRef(false)
  const [open, setOpen] = useState(false)
  const [activeId, setActiveId] = useState<string>()
  const dialogId = useId()
  const resultsId = useId()
  const screenGroup = { kind: 'screen' as const, label: t('Screens', 'الشاشات', 'Écrans'), entries: screens }
  const documentGroup = { kind: 'document' as const, label: t('Documents', 'المستندات', 'Documents'), entries: documents }
  const groups = documentsFirst ? [documentGroup, screenGroup] : [screenGroup, documentGroup]
  const items = groups.flatMap(group => group.entries.map(entry => ({ ...entry, kind: group.kind })))
  const index = Math.max(0, items.findIndex(item => item.id === activeId))
  const active = items[index]
  const optionId = (position: number) => resultsId + '-' + position
  const activeOption = open && active ? optionId(index) : undefined
  const title = t('Search tmsOne.ai', 'البحث في tmsOne.ai', 'Rechercher dans tmsOne.ai')
  const hint = t('Search screens, references or filenames', 'ابحث عن الشاشات أو المراجع أو أسماء الملفات',
    'Rechercher un écran, une référence ou un fichier')

  useEffect(() => {
    if (activeOption) document.getElementById(activeOption)?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  }, [activeOption])

  function show() {
    const surface = dialog.current
    if (!surface || surface.open) return
    const focused = document.activeElement
    previousFocus.current = focused instanceof HTMLElement && focused !== document.body ? focused : opener.current
    surface.showModal()
    setOpen(true)
    onOpenChange?.(true)
    input.current?.focus({ preventScroll: true })
  }

  function dismiss() {
    dialog.current?.close()
    setOpen(false)
    setActiveId(undefined)
    onQuery('')
    onOpenChange?.(false)
    const restore = previousFocus.current?.isConnected ? previousFocus.current : opener.current
    restore?.focus({ preventScroll: true })
  }

  function choose(item: WorkspaceSearchResult | undefined = active) {
    if (!item) return
    dismiss()
    onNavigate(item)
  }

  function move(step: number) {
    if (!items.length) return
    setActiveId(items[(index + step + items.length) % items.length].id)
  }

  function onSearchKey(event: KeyboardEvent<HTMLInputElement>) {
    if (event.nativeEvent.isComposing) return
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault()
      move(event.key === 'ArrowDown' ? 1 : -1)
    } else if (event.key === 'Enter' && active) {
      event.preventDefault()
      choose()
    }
  }

  return <>
    <div className="shell-search workspace-search-trigger">
      <button ref={opener} id="tmsone-workspace-search" type="button" className="shell-search__field"
        aria-label={title} aria-haspopup="dialog" aria-controls={dialogId} aria-expanded={open}
        aria-keyshortcuts="Control+K Meta+K" title={title} onClick={show}>
        <ShellGlyph name="search" /><span>{t('Search…', 'بحث…', 'Rechercher…')}</span><kbd aria-hidden="true">Ctrl K</kbd>
      </button>
    </div>
    <dialog ref={dialog} id={dialogId} className="workspace-search-palette" lang={locale}
      dir={locale === 'ar' ? 'rtl' : 'ltr'} aria-labelledby={dialogId + '-title'}
      onCancel={event => { event.preventDefault(); dismiss() }}
      onKeyDown={event => {
        if (event.key !== 'Escape' || event.nativeEvent.isComposing) return
        event.preventDefault()
        event.stopPropagation()
        dismiss()
      }}
      onPointerDown={event => { backdropPressed.current = event.target === event.currentTarget }}
      onClick={event => {
        if (event.target === event.currentTarget && backdropPressed.current) dismiss()
        backdropPressed.current = false
      }}>
      <header className="workspace-search-palette__header">
        <div className="workspace-search-palette__heading">
          <h2 id={dialogId + '-title'}>{title}</h2>
          {scopeLabel && <span className="workspace-search-palette__scope" title={scopeLabel}><bdi>{scopeLabel}</bdi></span>}
        </div>
        <label className="workspace-search-palette__field">
          <ShellGlyph name="search" />
          <input ref={input} type="search" role="combobox" aria-label={hint} aria-autocomplete="list"
            aria-expanded={open} aria-controls={resultsId} aria-activedescendant={activeOption}
            dir="auto" enterKeyHint="go" value={query} placeholder={hint} autoComplete="off" maxLength={120}
            onChange={event => { onQuery(event.target.value); setActiveId(undefined) }} onKeyDown={onSearchKey} />
        </label>
      </header>
      <div className="workspace-search-palette__scroll">
        <div role="listbox" id={resultsId} aria-label={t('Search results', 'نتائج البحث', 'Résultats de recherche')}>
          {groups.map(({ kind, label, entries }, groupIndex) => entries.length > 0 && (
            <div key={kind} className="workspace-search-palette__group" role="group" aria-labelledby={resultsId + '-' + kind}>
              <h3 id={resultsId + '-' + kind}>{label}</h3>
              {entries.map((item, position) => {
                const optionIndex = (groupIndex === 0 ? 0 : groups[0].entries.length) + position
                const selected = optionIndex === index
                return <button key={item.id} type="button" role="option" aria-selected={selected} tabIndex={-1}
                  id={optionId(optionIndex)} className="workspace-search-palette__option" data-result-kind={kind}
                  onMouseDown={event => event.preventDefault()} onClick={() => choose(items[optionIndex])}>
                  <span className="workspace-search-palette__icon"><SearchGlyph name={kind} /></span>
                  <span className="workspace-search-palette__result">
                    <strong><bdi>{item.name}</bdi></strong>
                    {(item.group || item.details) && <small>{item.group && <bdi>{item.group}</bdi>}
                      {item.group && item.details && <span aria-hidden="true"> · </span>}
                      {item.details && <bdi>{item.details}</bdi>}</small>}
                  </span>
                  {selected && <span className="workspace-search-palette__return"><SearchGlyph name="enter" /></span>}
                </button>
              })}
            </div>
          ))}
        </div>
        {documentState === 'loading' ? <p className="workspace-search-palette__status" role="status">
          {t('Searching documents…', 'جارٍ البحث في المستندات…', 'Recherche de documents…')}
        </p> : documentState === 'error' ? <p className="workspace-search-palette__status" role="status">
          {t('Document search is temporarily unavailable.', 'البحث في المستندات غير متاح مؤقتًا.',
            'La recherche de documents est temporairement indisponible.')}
        </p> : !items.length && <p className="workspace-search-palette__status" role="status">
          {t('No matching screens or documents.', 'لا توجد شاشات أو مستندات مطابقة.', 'Aucun écran ni document correspondant.')}
        </p>}
      </div>
      <footer className="workspace-search-palette__footer">
        <div className="workspace-search-palette__navigation">
          <button type="button" disabled={!items.length} aria-label={t('Previous result', 'النتيجة السابقة', 'Résultat précédent')}
            onClick={() => { move(-1); input.current?.focus({ preventScroll: true }) }}><kbd><SearchGlyph name="up" /></kbd></button>
          <button type="button" disabled={!items.length} aria-label={t('Next result', 'النتيجة التالية', 'Résultat suivant')}
            onClick={() => { move(1); input.current?.focus({ preventScroll: true }) }}><kbd><SearchGlyph name="down" /></kbd></button>
          <span>{t('Navigate', 'تنقّل', 'Parcourir')}</span>
        </div>
        <button className="workspace-search-palette__open" type="button" disabled={!active} onClick={() => choose()}>
          <kbd><SearchGlyph name="enter" /></kbd>{t('Open', 'فتح', 'Ouvrir')}
        </button>
        <button className="workspace-search-palette__close" type="button" onClick={dismiss}>
          <kbd aria-hidden="true">Esc</kbd>{t('Close', 'إغلاق', 'Fermer')}
        </button>
      </footer>
    </dialog>
  </>
}

