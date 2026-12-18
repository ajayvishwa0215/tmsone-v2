import { useEffect, useId, useRef, type ReactNode } from 'react'
import { label, type Locale } from './transport-model'
import './digital-form-page.css'

export type DigitalFormPageSize = 'request' | 'account' | 'response' | 'proof'

export function DigitalFormPage({ title, description, locale, size, children }: {
  title: string
  description: string
  locale: Locale
  size: DigitalFormPageSize
  children: ReactNode
}) {
  const heading = useRef<HTMLHeadingElement>(null)
  const titleId = useId()

  useEffect(() => {
    heading.current?.focus({ preventScroll: true })
    heading.current?.scrollIntoView({ block: 'nearest' })
  }, [])

  return <section className={`digital-form-page digital-form-page--${size}`} aria-labelledby={titleId}>
    <header className="digital-form-page__hero">
      <div className="digital-form-page__context">{label(locale, 'Partner collaboration', 'التعاون مع الشركاء')}</div>
      <h1 id={titleId} tabIndex={-1} ref={heading}>{title}</h1>
      <p>{description}</p>
    </header>
    <div className="digital-form-page__card">{children}</div>
  </section>
}
