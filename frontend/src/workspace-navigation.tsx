import { useEffect, useId, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { appText } from './app-locale'
import { defaultApplicationIcon } from './application-branding'
import { ProductLogo } from './product-logo'
import { readStoredPreference } from './stored-preferences'
import type { Locale } from './transport-model'
import './workspace-navigation.css'

type NavigationGroup<Page extends string> = {
  id: string
  label: string
  items: { id: Page; label: string; icon: ReactNode }[]
}

const railPreference = 'tmsone.navigation.compact'
const groupPreference = 'tmsone.navigation.sections'

const groupMarks: Record<string, { arabic: string; path: string }> = {
  'CONTROL TOWER': { arabic: 'برج التحكم', path: 'M3 16a9 9 0 1 1 18 0m-9-1 4-5M5 20h14' },
  'ORDER INTAKE': { arabic: 'استلام الطلبات', path: 'M4 12h4l2 3h4l2-3h4M4 12l2-6h12l2 6v6H4z' },
  'TRANSPORT MANAGEMENT': { arabic: 'عمليات النقل', path: 'M2 5h13v11H2zM15 9h3l4 4v3h-7M5 18a2 2 0 1 0 0-.01M17 18a2 2 0 1 0 0-.01' },
  'FLEET MANAGEMENT': { arabic: 'إدارة الأسطول', path: 'M4 4h16v15H4zM4 8h16M8 12h1m3 0h4m-8 3h1m3 0h4' },
  'FLEET CARE': { arabic: 'العناية بالأسطول', path: 'M13.5 5.5a5 5 0 0 0-5.7 6.2L3 16.5a2.5 2.5 0 0 0 3.5 3.5l4.8-4.8a5 5 0 0 0 6.2-5.7l-3 3-3-3z' },
  'TRANSPORT COMMERCIALS & PROFITABILITY': { arabic: 'الفوترة والإقفال', path: 'M4 4h16v16H4zM8 8h8M8 12h5m-5 4h8' },
  'DIGITAL ECOSYSTEM': { arabic: 'الشركاء والمستندات', path: 'M4 5h6v6H4zM14 13h6v6h-6zM7 11v5h7M17 13V8h-7' },
  'BUSINESS INTELLIGENCE': { arabic: 'التقارير والرؤى', path: 'M4 4v16h16M8 16v-3m4 3V9m4 7V6' },
  'SHARED DATA & INTEGRATION': { arabic: 'الإعدادات والتكاملات', path: 'M9 3v5m6-5v5m-8 0h10v4a5 5 0 0 1-5 5v4m-5-9V8' },
  'MASTER DATA': { arabic: 'البيانات الرئيسية والأسعار', path: 'M4 4h16v16H4zM4 9h16M4 14h16M9 9v11' },
  'IAM & ADMINISTRATION': { arabic: 'الهوية والإدارة', path: 'M12 3l7 3v5a9 9 0 0 1-7 9 9 9 0 0 1-7-9V6z' },
}

const frenchGroups: Record<string, string> = {
  'CONTROL TOWER': 'Tour de contrôle',
  'ORDER INTAKE': 'Réception des commandes',
  'TRANSPORT MANAGEMENT': 'Opérations de transport',
  'FLEET MANAGEMENT': 'Gestion de la flotte',
  'FLEET CARE': 'Entretien de la flotte',
  'TRANSPORT COMMERCIALS & PROFITABILITY': 'Facturation et clôture',
  'DIGITAL ECOSYSTEM': 'Partenaires et documents',
  'BUSINESS INTELLIGENCE': 'Rapports et pilotage',
  'SHARED DATA & INTEGRATION': 'Paramètres et intégrations',
  'MASTER DATA': 'Référentiels et tarifs',
  'IAM & ADMINISTRATION': 'Identités et administration',
}

export function workspaceGroupLabel(id: string, english: string, locale: Locale) {
  return appText(locale, english, groupMarks[id]?.arabic ?? english, frenchGroups[id] ?? english)
}

function readPreference(key: string) {
  try {
    return readStoredPreference(key)
  } catch {
    return null
  }
}

function writePreference(key: string, value: string) {
  try {
    window.localStorage.setItem(key, value)
  } catch {
    // A blocked preference store should still allow navigation in this tab.
  }
}

export function useWorkspaceRail(): [boolean, () => void] {
  const [collapsed, setCollapsed] = useState(() => readPreference(railPreference) === 'true')
  useEffect(() => writePreference(railPreference, String(collapsed)), [collapsed])
  return [collapsed, () => setCollapsed(previous => !previous)]
}

function readSections(): Record<string, boolean> {
  try {
    const stored: unknown = JSON.parse(readPreference(groupPreference) || '{}')
    return stored && typeof stored === 'object' && !Array.isArray(stored)
      ? Object.fromEntries(Object.entries(stored).filter(([, value]) => typeof value === 'boolean'))
      : {}
  } catch {
    return {}
  }
}

function NavigationMark({ path }: { path: string }) {
  return <svg className="workspace-nav-mark" viewBox="0 0 24 24" fill="none" stroke="currentColor"
    strokeWidth="1.65" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d={path} />
  </svg>
}

export function WorkspaceNavigation<Page extends string>({
  groups, active, locale, query, onQuery, onNavigate, collapsed, onToggleRail, mobileOpen, onCloseMobile, productLogo, appIcon,
}: {
  groups: NavigationGroup<Page>[]
  active?: Page
  locale: Locale
  query: string
  onQuery: (value: string) => void
  onNavigate: (page: Page) => void
  collapsed: boolean
  onToggleRail: () => void
  mobileOpen: boolean
  onCloseMobile: () => void
  productLogo?: string
  appIcon?: string
}) {
  const [sections, setSections] = useState(readSections)
  const search = useRef<HTMLInputElement>(null)
  const sectionPrefix = useId()
  const searching = Boolean(query.trim())
  const compact = collapsed && !mobileOpen
  const activeGroupId = groups.find(group => group.items.some(item => item.id === active))?.id
  const label = (english: string, arabic: string, french: string) => appText(locale, english, arabic, french)
  const railLabel = collapsed ? label('Expand sidebar', 'توسيع القائمة الجانبية', 'Développer la barre latérale')
    : label('Collapse sidebar', 'طي القائمة الجانبية', 'Réduire la barre latérale')
  const searchLabel = label('Search navigation', 'البحث في قائمة التنقل', 'Rechercher dans le menu')
  const defaultIcon = <img className="workspace-nav-logo" src={defaultApplicationIcon} alt="" width="37" height="37" />

  useEffect(() => writePreference(groupPreference, JSON.stringify(sections)), [sections])
  useEffect(() => {
    if (activeGroupId) setSections(previous => previous[activeGroupId] === false
      ? { ...previous, [activeGroupId]: true } : previous)
  }, [active, activeGroupId])
  useEffect(() => {
    if (mobileOpen && window.matchMedia('(max-width: 850px)').matches) search.current?.focus()
  }, [mobileOpen])

  function closeMobile() {
    onCloseMobile()
    document.querySelector<HTMLButtonElement>('.mobile-navigation-toggle')?.focus()
  }

  function openSearch() {
    onToggleRail()
    window.requestAnimationFrame(() => search.current?.focus())
  }

  return <aside className="sidebar workspace-sidebar" id="tmsone-menu"
    aria-label={label('tmsOne.ai workspace navigation', 'قائمة التنقل في tmsOne.ai', 'Navigation dans tmsOne.ai')}
    onKeyDown={event => {
      if (mobileOpen && event.key === 'Escape') closeMobile()
    }}>
    <div className="workspace-nav-brand">
      {compact ? <ProductLogo url={appIcon} className="workspace-nav-logo" fallback={defaultIcon} />
        : <ProductLogo url={productLogo} className="workspace-nav-product-logo" fallback={<>
          {defaultIcon}
          <div className="workspace-nav-wordmark">
            <span dir="ltr">tmsOne<strong>.ai</strong></span>
            <small>{label('Transport & Fleet OS', 'نظام تشغيل النقل والأسطول', 'Gestion du transport et de la flotte')}</small>
          </div>
        </>} />}
      <button type="button" className="workspace-nav-toggle" onClick={onToggleRail}
        aria-label={railLabel} aria-controls="tmsone-navigation-list" aria-expanded={!collapsed} title={railLabel}>
        <NavigationMark path={collapsed ? 'M3 5h18v14H3zM8 5v14m5-10 3 3-3 3' : 'M3 5h18v14H3zM8 5v14m8-10-3 3 3 3'} />
      </button>
      <button type="button" className="workspace-mobile-close" onClick={closeMobile}
        aria-label={label('Close navigation', 'إغلاق قائمة التنقل', 'Fermer le menu de navigation')}>
        <NavigationMark path="m6 6 12 12M6 18 18 6" />
      </button>
    </div>
    <label className="workspace-nav-search">
      <NavigationMark path="M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14m5 12 4 4" />
      <input ref={search} id="tmsone-menu-query" type="search" value={query} aria-label={searchLabel}
        onChange={event => onQuery(event.target.value)} placeholder={label('Search menu…', 'البحث في القائمة…', 'Rechercher dans le menu…')} />
    </label>
    <button type="button" className="workspace-nav-search-icon" aria-label={searchLabel} title={searchLabel}
      onClick={openSearch}>
      <NavigationMark path="M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14m5 12 4 4" />
    </button>
    <nav id="tmsone-navigation-list" aria-label={label('Modules', 'الوحدات', 'Modules')}>
      {groups.map(group => {
        const activeGroup = group.id === activeGroupId
        const open = !compact && (searching || (sections[group.id] ?? activeGroup))
        const sectionId = sectionPrefix + group.id.toLowerCase().replace(/[^a-z0-9]+/g, '-')
        const marks = groupMarks[group.id]
        const groupLabel = workspaceGroupLabel(group.id, group.label, locale)
        return <section className="workspace-nav-section" key={group.id}>
          <button type="button" className="workspace-nav-group" data-active={activeGroup}
            aria-controls={sectionId} aria-expanded={open} aria-label={groupLabel}
            aria-disabled={searching && !compact || undefined} title={groupLabel}
            onClick={() => {
              if (searching && !compact) return
              if (compact) onToggleRail()
              setSections(previous => ({ ...previous, [group.id]: compact || !open }))
            }}>
            <NavigationMark path={marks?.path ?? 'M4 4h16v16H4zM4 10h16m-10 0v10'} />
            <span className="workspace-nav-section-label">{groupLabel}</span>
            <span className="workspace-nav-chevron"><NavigationMark path="m7 10 5 5 5-5" /></span>
          </button>
          <div id={sectionId} className="workspace-nav-items" hidden={!open}>
            {group.items.map(item => <button key={item.id} type="button" className="workspace-nav-item"
              aria-current={item.id === active ? 'page' : undefined} aria-label={item.label} title={item.label}
              onClick={() => onNavigate(item.id)}>
              <span className="workspace-nav-item-icon" aria-hidden="true">{item.icon}</span>
              <span className="workspace-nav-item-label">{item.label}</span>
            </button>)}
          </div>
        </section>
      })}
      {!groups.length && <p className="workspace-nav-empty" role="status">
        {label('No matching modules', 'لا توجد وحدات مطابقة', 'Aucun module correspondant')}
      </p>}
    </nav>
  </aside>
}
