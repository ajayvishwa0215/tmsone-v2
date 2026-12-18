import { Children, cloneElement, isValidElement, useState } from 'react'
import type { ReactNode } from 'react'
import { GridAdvancedFilters, GridExcelButton, useGridFeatureAccess } from './grid-advanced-controls'
import type { GridRule } from './grid-advanced-controls'
import { useGridColumnLayout } from './grid-column-layout'
import { GridFilterIcon } from './grid-table'
import { formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'

export type AnalyticsGridQuery = { q?: string; filterBy?: string; sortBy?: string; direction?: 'asc' | 'desc'; columnFilters?: GridRule[] }
export type AnalyticsGridColumn = { key: string; title: string; sortable?: boolean; movable?: boolean;
  kind?: 'text' | 'number' | 'date' | 'choice'; options?: string[] }

export function analyticsGridParams(offset: number, limit: number, query: AnalyticsGridQuery) {
  const parameters = new URLSearchParams({ offset: String(offset), limit: String(limit) })
  const { q, filterBy, sortBy, direction } = query
  for (const [key,value] of Object.entries({ q, filterBy, sortBy, direction })) if (value) parameters.set(key,value)
  return parameters
}

export function AnalyticsServerGrid({ gridId, columns, query, offset, limit, count, rowCount, busy, locale, onQuery, onExport, children }: {
  gridId: string; columns: AnalyticsGridColumn[]; query: AnalyticsGridQuery; offset: number; limit: number; count: number; rowCount: number;
  busy: boolean; locale: Locale; onQuery: (query: AnalyticsGridQuery, offset: number) => void;
  onExport?: (columns: string[]) => void | Promise<void>; children: ReactNode
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const number = (value: number) => formattedNumber(value,locale)
  const [expanded,setExpanded] = useState(false)
  const [filterBy,setFilterBy] = useState(query.filterBy ?? '')
  const [search,setSearch] = useState(query.q ?? '')
  const sortable = columns.filter(column => column.sortable !== false)
  const { advancedFilters, excelExport } = useGridFeatureAccess()
  const layout = useGridColumnLayout(gridId, columns.map(column => ({
    key: column.key, label: column.title, movable: column.movable ?? (column.sortable !== false),
  })), locale)
  const indices = new Map(columns.map((column, index) => [column.key, index]))
  const displayIndices = layout.order.map(key => indices.get(key)!)
  const filterColumns = sortable.map(column => ({ key:column.key, label:column.title, kind:column.kind, options:column.options }))
  const rules = advancedFilters ? query.columnFilters ?? [] : []
  const visibleExportColumns = layout.order.filter(key => columns[indices.get(key)!].sortable !== false)

  function sort(column: string) {
    if (busy) return
    if (query.sortBy !== column) onQuery({...query,sortBy:column,direction:'asc'},0)
    else if (query.direction !== 'desc') onQuery({...query,direction:'desc'},0)
    else onQuery({...query,sortBy:undefined,direction:undefined},0)
  }

  return <div className="analytics-server-grid" aria-busy={busy || undefined}>
    <div className="table-scroll">
      <form className="grid-tools" onSubmit={event => {
        event.preventDefault()
        if (!busy) onQuery({...query,q:search.trim() || undefined,filterBy:search.trim() ? filterBy || undefined : undefined},0)
      }}>
        <button type="button" className="grid-filter-button" aria-expanded={expanded} onClick={() => setExpanded(value => !value)}>
          <GridFilterIcon />
          {query.q ? l('Filter active','التصفية نشطة') : l('Filter grid','تصفية الجدول')}
        </button>
        {layout.controls}
        {advancedFilters && <GridAdvancedFilters locale={locale} columns={filterColumns} rules={rules} disabled={busy}
          onChange={columnFilters => onQuery({...query,columnFilters:columnFilters.length ? columnFilters : undefined},0)} />}
        {excelExport && onExport && <GridExcelButton locale={locale} count={count}
          disabled={busy || !count || !visibleExportColumns.length || count>1048575}
          onExport={() => onExport(visibleExportColumns)} />}
        {expanded && <>
          <select value={filterBy} onChange={event => setFilterBy(event.target.value)}
            aria-label={l('Filter column','عمود التصفية')}>
            <option value="">{l('All columns','جميع الأعمدة')}</option>
            {sortable.map(column => <option value={column.key} key={column.key}>{column.title}</option>)}
          </select>
          <input type="search" aria-label={l('Filter rows','تصفية الصفوف')} placeholder={l('Find in grid…','ابحث في الجدول…')} value={search}
            maxLength={160} onChange={event => setSearch(event.target.value)} />
          <button type="submit" className="grid-filter-button" aria-disabled={busy || undefined}>{l('Apply filter','تطبيق التصفية')}</button>
        </>}
        {(query.q || query.sortBy || rules.length>0) && <button type="button" className="grid-filter-button" aria-disabled={busy || undefined}
          onClick={() => { if (!busy) { setSearch(''); setFilterBy(''); onQuery({},0) } }}>
          {l('Clear grid controls','مسح التصفية والترتيب')}
        </button>}
        {(query.q || rules.length>0) && <small aria-live="polite">{l(`${number(count)} matching`,`${number(count)} مطابق`)}</small>}
      </form>
      <table {...layout.tableProps} className="grid-table" data-grid-id={gridId}><thead><tr>
        {displayIndices.map(index => {
          const column = columns[index]
          const direction = query.sortBy === column.key ? query.direction ?? 'asc' : undefined
          return <th key={column.key} scope="col" aria-sort={direction==='asc'?'ascending':direction==='desc'?'descending':undefined}
            {...layout.headerProps(column.key)}>
            <span className="grid-column-heading">
              {layout.handle(column.key)}
              {column.sortable === false ? column.title : <button type="button" className="grid-sort" aria-disabled={busy || undefined}
                aria-label={l(`Sort by ${column.title}`,`ترتيب حسب ${column.title}`)} onClick={() => sort(column.key)}>
                <span>{column.title}</span><span className="grid-sort-icon" aria-hidden="true">{direction==='asc'?'↑':direction==='desc'?'↓':'↕'}</span>
              </button>}
            </span>
            {layout.resizeHandle(column.key)}
          </th>
        })}
      </tr></thead><tbody>{rowCount ? Children.map(children, row => {
        if (!isValidElement<{ children?: ReactNode }>(row) || row.type !== 'tr') return row
        const cells = Children.toArray(row.props.children)
        return cells.length === columns.length ? cloneElement(row, {}, displayIndices.map(index => cells[index])) : row
      }) : <tr>
        <td className="grid-empty" colSpan={Math.max(1, displayIndices.length)}>{l('No matching records.','لا توجد سجلات مطابقة.')}</td>
      </tr>}</tbody></table>
    </div>
    {(count>limit || offset>0) && <div className="transport-register-footer analytics-pagination">
      <div className="transport-register-pagination" role="group" aria-label={l('Report pages','صفحات التقرير')}>
        <button type="button" className="small-button" aria-disabled={busy || offset===0}
          onClick={() => { if (!busy && offset>0) onQuery(query,Math.max(0,offset-limit)) }}>{l('Previous rows','الصفوف السابقة')}</button>
        <span>{number(rowCount ? offset+1 : 0)}–{number(offset+rowCount)} / {number(count)}</span>
        <button type="button" className="small-button" aria-disabled={busy || offset+limit>=count}
          onClick={() => { if (!busy && offset+limit<count) onQuery(query,offset+limit) }}>{l('Next rows','الصفوف التالية')}</button>
      </div>
    </div>}
  </div>
}
