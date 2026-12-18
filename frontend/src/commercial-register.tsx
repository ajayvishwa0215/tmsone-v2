import { useId, type ReactNode } from 'react'
import './commercial-register.css'

export function WorkspaceRegister({ title, text, actions, children, className = '' }: {
  title: string
  text?: string
  actions?: ReactNode
  children: ReactNode
  className?: string
}) {
  const titleId = useId()

  return <section className="workspace-register" aria-labelledby={titleId}>
    <header className="workspace-register__header">
      <div><h2 id={titleId}>{title}</h2>{text && <p>{text}</p>}</div>
      {actions && <div className="tr-actions">{actions}</div>}
    </header>
    <div className={`panel workspace-register__body ${className}`}>
      {children}
    </div>
  </section>
}
