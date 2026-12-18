import { useEffect, useState } from 'react'
import { api } from './api'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import { Block } from './transport-ui'
import { FleetCompliance } from './fleet-management-compliance'
import { FleetResources } from './fleet-management-resources'
import { fleetError } from './fleet-management-model'
import type { FleetComplianceRecord, FleetComplianceRules, FleetContext, FleetPage, FleetResource } from './fleet-management-model'
import './fleet-management.css'

type FleetManagementProps = {
  tenantId: string; branchId: string; locale: Locale; page: FleetPage; permissions: string[]
  initialId?: string
  onLifecycle: (vehicleId: string) => void
}

type FleetData = { context: FleetContext; resources: FleetResource[]; records: FleetComplianceRecord[]; rules: FleetComplianceRules | null }

export function FleetManagementWorkspace(props: FleetManagementProps) {
  return <BranchFleetManagement key={[props.tenantId, props.branchId, props.page].join(':')} {...props} />
}

function BranchFleetManagement({ tenantId, branchId, locale, page, permissions, onLifecycle, initialId }: FleetManagementProps) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const base = '/api/v1/tenants/' + tenantId + '/branches/' + branchId + '/fleet'
  const [data, setData] = useState<FleetData | null>(null)
  const [error, setError] = useState('')
  const [revision, setRevision] = useState(0)
  const refresh = () => setRevision(value => value + 1)
  useEffect(() => {
    let live = true
    setError('')
    const kind = page === 'drivers' ? 'DRIVER' : page === 'vehicles' ? 'ASSET' : 'ALL'
    Promise.all([
      api<FleetContext>(base + '/context'),
      api<FleetResource[]>(base + '/resources?kind=' + kind),
      page === 'compliance' ? api<FleetComplianceRecord[]>(base + '/compliance') : Promise.resolve([]),
      page === 'compliance' ? api<FleetComplianceRules>(base + '/compliance-rules') : Promise.resolve(null),
    ]).then(([context, resources, records, rules]) => {
      if (live) setData({ context, resources, records, rules })
    }).catch(failure => { if (live) setError(fleetError(failure, locale)) })
    return () => { live = false }
  }, [base, locale, page, revision])

  return <div className="tr-workspace fleet-management">
    {error && <Block title={l('Fleet workspace could not be loaded', 'تعذر تحميل مساحة عمل الأسطول')}
      actions={<button className="small-button" type="button" onClick={refresh}>{l('Retry', 'إعادة المحاولة')}</button>}>
      <p className="tr-error" role="alert">{error}</p>
    </Block>}
    {!data && !error && <p role="status">{l('Loading fleet records…', 'جارٍ تحميل سجلات الأسطول…')}</p>}
    {data && (page === 'compliance' ? data.rules && <FleetCompliance base={base} branchId={branchId} locale={locale} context={data.context}
      items={data.resources} records={data.records} rules={data.rules} permissions={permissions} refresh={refresh} initialId={initialId} />
      : <FleetResources base={base} locale={locale} context={data.context} items={data.resources} driver={page === 'drivers'}
          permissions={permissions} onLifecycle={onLifecycle} refresh={refresh} initialId={initialId} />)}
  </div>
}
