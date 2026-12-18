import { useEffect, useState } from 'react'
import { api } from './api'
import { downloadGridExcel, useGridFeatureAccess } from './grid-advanced-controls'
import type { GridFilterColumn, GridRule } from './grid-advanced-controls'
import { errorText } from './transport-model'
import type { Locale } from './transport-model'

export type RegisterKind = 'orders' | 'loads' | 'trips'
export type RegisterSort = { column: string; direction: 'ascending' | 'descending' }
type Scope = { activeOnly?: boolean; eligibleOnly?: boolean; availableOnly?: boolean; loadId?: string }
type RegisterQuery = Scope & {
  page: number; pageSize: number; search?: string; status?: string; sort?: string; direction?: 'asc' | 'desc'
  searchColumn?: string; filters?: string
}
export type RegisterPage<T> = {
  rows: T[]; total: number; page: number; pageSize: number; statusCounts: Record<string, number>
  summary?: { assignedLoads?: number; unplannedOrders?: number }
}
type RegisterContext = { base: string; kind: RegisterKind; locale: Locale; revision: number; scope?: Scope }

function queryParams(query: RegisterQuery | Scope) {
  return new URLSearchParams(Object.entries(query).filter(([, value]) => value !== undefined && value !== '')
    .map(([key, value]) => [key, String(value)]))
}

export function useTransportRegister<T>({ base, kind, locale, revision, scope }: RegisterContext) {
  const { advancedFilters } = useGridFeatureAccess()
  const [search, setSearchDraft] = useState('')
  const [appliedSearch, setAppliedSearch] = useState('')
  const [searchColumn, setSearchColumn] = useState<string>()
  const [status, setStatusDraft] = useState('')
  const [sort, setSortDraft] = useState<RegisterSort>()
  const [rules, setRuleDraft] = useState<GridRule[]>([])
  const [page, setPage] = useState(1)
  const [pageSize, setPageSizeDraft] = useState(25)
  const query: RegisterQuery = { ...scope, page, pageSize, search: appliedSearch, status, searchColumn,
    sort: sort?.column, direction: sort ? sort.direction === 'ascending' ? 'asc' : 'desc' : undefined,
    filters: advancedFilters && rules.length ? JSON.stringify(rules) : undefined }
  const pendingSearch = appliedSearch !== search.trim()
  useEffect(() => {
    if (!pendingSearch) return
    const timer = window.setTimeout(() => setAppliedSearch(search.trim()), search.trim() ? 250 : 0)
    return () => window.clearTimeout(timer)
  }, [search, pendingSearch])

  const endpoint = `${base}/${kind}/register`
  const context = `${endpoint}?${queryParams(scope ?? {})}`
  const url = `${endpoint}?${queryParams(query)}`
  const [result, setResult] = useState<{ context: string; url: string; revision: number; data?: RegisterPage<T>; failure?: unknown }>()
  useEffect(() => {
    if (pendingSearch) return
    const controller = new AbortController()
    void api<RegisterPage<T>>(url, { signal: controller.signal }).then(data => {
      if (controller.signal.aborted) return
      setResult({ context, url, revision, data })
      if (data.page !== page) setPage(data.page)
      else if (!data.rows.length && page > 1) setPage(Math.max(1, Math.ceil(data.total / pageSize)))
    }).catch(failure => {
      if (!controller.signal.aborted) setResult({ context, url, revision, failure })
    })
    return () => controller.abort()
  }, [pendingSearch, context, url, revision, page, pageSize])

  const matching = result?.context === context ? result : undefined
  const current = matching?.url === url && matching.revision === revision && !pendingSearch
  const loading = !current
  const data = matching?.data
  const error = current && matching?.failure ? errorText(matching.failure, locale) : ''
  const setSearch = (value: string, column?: string) => { setPage(1); setSearchDraft(value); setSearchColumn(column || undefined) }
  const setStatus = (value: string) => { setPage(1); setStatusDraft(value) }
  const setRules = (next: GridRule[]) => { setPage(1); setRuleDraft(next) }

  return {
    rows: data?.rows ?? [], data, loading, error, search, setSearch, status, setStatus,
    filtersActive: Boolean(search || status || advancedFilters && rules.length),
    grid(filterColumns: GridFilterColumn[], sortColumns: readonly string[]) {
      return { locale, total: data?.total ?? 0, page: data?.page ?? 1, pageSize, loading, onPageChange: setPage,
        onPageSizeChange: (size: number) => { setPage(1); setPageSizeDraft(size) },
        sort, sortColumns, onSortChange: (next?: RegisterSort) => { setPage(1); setSortDraft(next) },
        rules: advancedFilters ? rules : [], onRulesChange: setRules, filterColumns, search, searchColumn, onSearchChange: setSearch,
        onExport: (columns: { key: string; label: string }[]) => downloadGridExcel(`${endpoint}.xlsx`, `${kind}.xlsx`, { query, columns, locale }),
      }
    },
  }
}

export function useTransportRead<T>(url: string | undefined, revision: number) {
  const [result, setResult] = useState<{ url: string; revision: number; data?: T; failure?: unknown }>()
  useEffect(() => {
    if (!url) return
    const controller = new AbortController()
    void api<T>(url, { signal: controller.signal }).then(data => {
      if (!controller.signal.aborted) setResult({ url, revision, data })
    }).catch(failure => { if (!controller.signal.aborted) setResult({ url, revision, failure }) })
    return () => controller.abort()
  }, [url, revision])
  const matching = url && result?.url === url ? result : undefined
  return { data: matching?.data, failure: matching?.revision === revision ? matching.failure : undefined,
    loading: Boolean(url && matching?.revision !== revision) }
}
