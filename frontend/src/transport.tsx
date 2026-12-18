import { workspaceCurrency } from './regional'
import { useEffect, useState } from 'react'
import { errorText, label } from './transport-model'
import type { Lookups, TransportPage, TransportProps, Trip } from './transport-model'
import { LoadsWorkspace, OrdersWorkspace } from './transport-orders'
import type { WorkspaceActions } from './transport-orders'
import { RoutesWorkspace } from './transport-routes'
import { TrackingWorkspace } from './transport-tracking'
import type { ProjectFinanceLinks } from './transport-project-profitability'
import { ProjectsWorkspace } from './transport-projects'
import { TripsWorkspace } from './transport-trips'
import { Block, Empty } from './transport-ui'
import { useTransportRead } from './transport-server-register'
import './transport.css'

type Props = TransportProps & {
  activeOnly?: boolean; initialId?: string; allowScheduling?: boolean; branchName?: string; timeZone?: string; countryCode?: string
  onOpenBilling?: (orderId: string) => void
  onOpenTripCosting?: (tripId: string) => void
  projectFinance?: ProjectFinanceLinks
  navigationRevision?: number
}
type Destination = { page: TransportPage; id?: string; mode?: 'new'; revision: number; navigationRevision: number }

function hashOrderId() {
  return /^#transport-tracking\/([0-9a-f-]{36})$/i.exec(window.location.hash)?.[1]
}

export function TransportWorkspace(props: Props) {
  const { tenantId, branchId, locale } = props
  if (!tenantId || !branchId) {
    return <div className="tr-workspace">
      <Block title={label(locale, 'Choose an assigned branch', 'اختر فرعاً مخصصاً لك')}>
        <Empty locale={locale}>{label(locale, 'Transport orders and resources are managed in the selected branch.', 'تُدار طلبات النقل والموارد في الفرع المحدد.')}</Empty>
      </Block>
    </div>
  }
  return <BranchTransport key={`${tenantId}/${branchId}`} {...props} />
}

function BranchTransport({ tenantId, branchId, page, locale, permissions, onNavigate, activeOnly = false, initialId: linkedId,
  allowScheduling = true, branchName = '', timeZone = 'UTC', countryCode, onOpenBilling, onOpenTripCosting, projectFinance, navigationRevision = 0 }: Props) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const base = `/api/v1/tenants/${tenantId}/branches/${branchId}/transport`
  const [revision, setRevision] = useState(0)
  const [destination, setDestination] = useState<Destination | null>(() => {
    if (linkedId) return { page, id: linkedId, revision: 0, navigationRevision }
    const id = hashOrderId()
    return id ? { page: 'tracking', id, revision: 0, navigationRevision } : null
  })
  const mayView = permissions.includes('transport.view')
  const readLookups = useTransportRead<Lookups>(mayView && page !== 'projects' && page !== 'tracking' ? `${base}/lookups` : undefined, revision)
  const readTrips = useTransportRead<Trip[]>(mayView && page === 'routes' ? `${base}/trips` : undefined, revision)
  const refreshing = readLookups.loading || readTrips.loading
  const failure = readLookups.failure || readTrips.failure
  const refresh = () => setRevision(value => value + 1)
  const current = destination?.page === page && destination.navigationRevision === navigationRevision ? destination : null
  const initialId = current?.id
  const viewKey = `${page}/${navigationRevision}/${current?.revision ?? 0}`

  useEffect(() => {
    function onHashChange() {
      const id = hashOrderId()
      if (!id) return
      setDestination(previous => ({ page: 'tracking', id, revision: (previous?.revision ?? 0) + 1, navigationRevision }))
      onNavigate('tracking')
    }
    window.addEventListener('hashchange', onHashChange)
    return () => window.removeEventListener('hashchange', onHashChange)
  }, [onNavigate, navigationRevision])

  const actions: WorkspaceActions = {
    base, locale, currency: readLookups.data?.currency?.trim() || workspaceCurrency(), refresh,
    canCreate: permissions.includes('transport.create'),
    canUpdate: permissions.includes('transport.update'),
    canViewHistory: permissions.includes('audit.history'),
    onNavigate: (nextPage, id, mode) => {
      setDestination(previous => ({ page: nextPage, id, mode, revision: (previous?.revision ?? 0) + 1, navigationRevision }))
      if (window.location.hash.startsWith('#transport-tracking/')) {
        if (nextPage === 'tracking' && id) history.replaceState(null, '', `#transport-tracking/${id}`)
        else history.replaceState(null, '', `${window.location.pathname}${window.location.search}`)
      }
      onNavigate(nextPage)
    },
  }

  return <div className="tr-workspace transport-workspace" aria-busy={mayView && refreshing}>
    {!mayView && <Empty locale={locale}>{l('Your role does not grant access to transport.', 'لا يمنحك دورك إمكانية الوصول إلى النقل.')}</Empty>}
    {mayView && !!failure && <div className="tr-feedback">
      <p className="tr-error" role="alert">{errorText(failure, locale)}</p>
      <button className="small-button" type="button" onClick={refresh}>{l('Retry', 'إعادة المحاولة')}</button>
    </div>}
    {mayView && refreshing && !readLookups.data && <p className="tr-note" role="status">{l('Loading branch transport data…', 'جارٍ تحميل بيانات نقل الفرع…')}</p>}
    {mayView && <>
      {page === 'projects' && <ProjectsWorkspace key={viewKey} {...actions}
        branchName={branchName} timeZone={timeZone} onOpenBilling={onOpenBilling} projectFinance={projectFinance} />}
      {page === 'orders' && readLookups.data && <OrdersWorkspace key={viewKey} {...actions} revision={revision} lookups={readLookups.data}
        initialId={initialId} countryCode={countryCode} />}
      {page === 'loads' && readLookups.data && <LoadsWorkspace key={viewKey} {...actions} revision={revision} lookups={readLookups.data}
        initialId={initialId} initialMode={current?.mode} allowScheduling={allowScheduling}
        allowSubhire={permissions.includes('digital.view') && permissions.includes('digital.create')} />}
      {page === 'routes' && readTrips.data && readLookups.data && <RoutesWorkspace key={viewKey} {...actions} trips={readTrips.data} lookups={readLookups.data} initialId={initialId} />}
      {page === 'trips' && readLookups.data && <TripsWorkspace key={`${viewKey}-${activeOnly}`} {...actions} revision={revision} canDispatch={permissions.includes('transport.dispatch')}
        canApprovePolicy={permissions.includes('settings.configure')}
        lookups={readLookups.data} initialId={initialId} initialMode={current?.mode} activeOnly={activeOnly} timeZone={timeZone} countryCode={countryCode} />}
      {page === 'tracking' && <TrackingWorkspace key={viewKey} {...actions} canDispatch={permissions.includes('transport.dispatch')}
        shipmentCostAccess={permissions.includes('finance.view') ? {
          canEditEstimate: permissions.includes('finance.update'),
          canEditActual: permissions.includes('finance.create'),
          onOpenTripCosting,
        } : undefined}
        initialId={initialId ?? hashOrderId()} revision={revision} timeZone={timeZone} onOpenBilling={onOpenBilling} />}
    </>}
  </div>
}
