import type { ReactNode } from 'react'
import type { Locale } from './transport-model'
import { Block } from './transport-ui'
import './fleet-workbench.css'

export function FleetFilters({ locale, active, children }: {
  locale: Locale
  active: boolean
  children: ReactNode
}) {
  const ar = locale === 'ar'
  return <details className="fleet-register-filters">
    <summary>
      {ar ? 'عوامل التصفية' : 'Filters'}
      {active && <span>{ar ? 'مفعّلة' : 'Applied'}</span>}
    </summary>
    {children}
  </details>
}

export function FleetWorkflow({ title, description, action, insight }: {
  title: string
  description: string
  action?: ReactNode
  insight: ReactNode
}) {
  return <div className="fleet-workbench-supplement">
    <Block title={title}>
      <p>{description}</p>
      {action && <div className="tr-actions">{action}</div>}
    </Block>
    <div className="fleet-workbench-insight">{insight}</div>
  </div>
}
