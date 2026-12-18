import { useEffect, useState } from 'react'
import { api } from './api'
import { downloadGridExcel, useGridFeatureAccess } from './grid-advanced-controls'
import type { GridFilterColumn, GridRule } from './grid-advanced-controls'
import type { RemoteGrid } from './grid-table'
import { errorText } from './transport-model'
import type { Locale } from './transport-model'

export type ServerRegisterSort = { column: string; direction: 'ascending' | 'descending' }
export type ServerRegisterScope = Record<string, string | number | boolean | undefined>
export type ServerRegisterPage<T> = { rows: T[]; total: number; page: number; pageSize: number }

type RegisterContext = {
  endpoint?: string; locale: Locale; revision: number; scope?: ServerRegisterScope
  filename?: string; exportEndpoint?: string | false
}

function queryParams(query: ServerRegisterScope) {
  return new URLSearchParams(Object.entries(query)
    .filter(([, value]) => value !== undefined && value !== '')
    .map(([key, value]) => [key, String(value)]))
}

export function useServerRegister<T, Page extends ServerRegisterPage<T> = ServerRegisterPage<T>>({
  endpoint, locale, revision, scope, filename = 'register.xlsx', exportEndpoint,
}: RegisterContext) {
  const { advancedFilters } = useGridFeatureAccess()
  const [search, setSearchDraft] = useState('')
  const [appliedSearch, setAppliedSearch] = useState('')
  const [searchColumn, setSearchColumn] = useState<string>()
  const [status, setStatusDraft] = useState('')
  const [sort, setSortDraft] = useState<ServerRegisterSort>()
  const [rules, setRuleDraft] = useState<GridRule[]>([])
  const [page, setPage] = useState(1)
  const [pageSize, setPageSizeDraft] = useState(25)
  const query = {
    ...scope, page, pageSize, search: appliedSearch, status, searchColumn, sort: sort?.column,
    direction: sort ? sort.direction === 'ascending' ? 'asc' : 'desc' : undefined,
    filters: advancedFilters && rules.length ? JSON.stringify(rules) : undefined,
  }
  const pendingSearch = appliedSearch !== search.trim()
  useEffect(() => {
    if (!pendingSearch) return
    const timer = window.setTimeout(() => setAppliedSearch(search.trim()), search.trim() ? 250 : 0)
    return () => window.clearTimeout(timer)
  }, [search, pendingSearch])

  const context = endpoint && `${endpoint}?${queryParams(scope ?? {})}`
  const url = endpoint && `${endpoint}?${queryParams(query)}`
  const [result, setResult] = useState<{ context?: string; url: string; revision: number; data?: Page; failure?: unknown }>()
  useEffect(() => {
    if (!url || pendingSearch) return
    const controller = new AbortController()
    void api<Page>(url, { signal: controller.signal }).then(data => {
      if (controller.signal.aborted) return
      setResult({ context, url, revision, data })
      if (data.page !== page) setPage(data.page)
    }).catch(failure => {
      if (!controller.signal.aborted) setResult({ context, url, revision, failure })
    })
    return () => controller.abort()
  }, [pendingSearch, context, url, revision, page])

  const matching = result?.context === context ? result : undefined
  const current = matching?.url === url && matching?.revision === revision && !pendingSearch
  const loading = Boolean(endpoint && !current)
  const data = matching?.data
  const error = current && matching?.failure ? errorText(matching.failure, locale) : ''
  const setSearch = (value: string, column?: string) => {
    setPage(1)
    setSearchDraft(value)
    setSearchColumn(column || undefined)
  }
  const setStatus = (value: string) => { setPage(1); setStatusDraft(value) }
  const setRules = (next: GridRule[]) => { setPage(1); setRuleDraft(next) }
  const download = exportEndpoint ?? (endpoint ? `${endpoint}.xlsx` : undefined)

  return {
    rows: data?.rows ?? [], data, loading, error, search, setSearch, status, setStatus, setPage,
    resetFilters() { setSearch(''); setStatus(''); setRules([]) },
    filtersActive: Boolean(search || status || advancedFilters && rules.length),
    grid(filterColumns: GridFilterColumn[], sortColumns: readonly string[]): RemoteGrid {
      return {
        locale, total: data?.total ?? 0, page: data?.page ?? 1, pageSize, loading, onPageChange: setPage,
        onPageSizeChange: size => { setPage(1); setPageSizeDraft(size) },
        sort, sortColumns, onSortChange: next => { setPage(1); setSortDraft(next) },
        rules: advancedFilters ? rules : [], onRulesChange: setRules, filterColumns, search, searchColumn,
        onSearchChange: setSearch, onExport: download ? columns => downloadGridExcel(download, filename, { query, columns, locale }) : undefined,
      }
    },
  }
}
