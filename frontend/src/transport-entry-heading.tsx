import { useEffect, useRef } from 'react'

export function TransportEntryHeading({ title, eyebrow, description, backLabel, navLabel, busy, onBack, refresh }: {
  title: string
  eyebrow: string
  description: string
  backLabel: string
  navLabel: string
  busy: boolean
  onBack: () => void
  refresh?: { label: string; run: () => void }
}) {
  const heading = useRef<HTMLHeadingElement>(null)

  useEffect(() => {
    heading.current?.focus({ preventScroll: true })
    window.scrollTo({ top: 0 })
  }, [])

  return <>
    <nav className="crumb transport-builder-crumb" aria-label={navLabel}>
      <button type="button" onClick={onBack} disabled={busy}>{backLabel}</button>
      <span aria-hidden="true">›</span><span aria-current="page">{title}</span>
    </nav>
    <header className="transport-builder-hero">
      <div>
        <span className="eyebrow"><span aria-hidden="true">✦ </span>{eyebrow}</span>
        <h1 ref={heading} tabIndex={-1}>{title}</h1>
        <p>{description}</p>
      </div>
      {refresh && <button type="button" className="refresh" disabled={busy} onClick={refresh.run}>{refresh.label}</button>}
    </header>
  </>
}
