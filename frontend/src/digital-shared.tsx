import { api } from './api'
import type { Locale } from './transport-model'

export type DigitalActor = { kind: 'INTERNAL' | 'CUSTOMER' | 'CARRIER' | 'DRIVER'; subjectId?: string | null; displayName: string }
export type DigitalWorkspaceProps = { tenantId: string; branchId: string; locale: Locale; permissions: string[]; actor: DigitalActor }

export function digitalUrl({ tenantId, branchId }: Pick<DigitalWorkspaceProps, 'tenantId' | 'branchId'>) {
  return `/api/v1/tenants/${tenantId}/branches/${branchId}/digital`
}

export function digitalWrite<T>(path: string, method: 'POST' | 'PUT', payload: object) {
  return api<T>(path, { method, body: JSON.stringify(payload) })
}

export function digitalPermission(permissions: string[], action: string) {
  return permissions.includes('digital.' + action)
}
