import type { ReactNode } from 'react'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import './dashboard-layout.css'

type DashboardChart = { id: string; content: ReactNode }

export function DashboardLayout({ dashboard, locale, charts, chartClassName, aside }: {
  dashboard: 'executive' | 'role' | 'live'; locale: Locale; charts: DashboardChart[]
  chartClassName: string; aside?: ReactNode
}) {
  return <section className="dashboard-layout" data-dashboard-layout={dashboard} aria-label={label(locale, 'Charts', 'الرسوم البيانية')}>
    <div className={`dashboard-layout-charts ${chartClassName}`}>
      {charts.map(({ id, content }) => <div key={id} className="dashboard-layout-chart" data-dashboard-chart={id}>
        {content}
      </div>)}
      {aside}
    </div>
  </section>
}
