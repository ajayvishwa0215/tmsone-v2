import { monthFirst, regionalLocale } from './regional'
import { Children, Fragment, cloneElement, isValidElement, useLayoutEffect, useMemo, useRef, useState } from 'react'
import type { ComponentPropsWithoutRef, CSSProperties, ReactElement, ReactNode } from 'react'
import { downloadGridExcel, GridAdvancedFilters, GridExcelButton, useGridFeatureAccess } from './grid-advanced-controls'
import type { GridFilterColumn, GridRule } from './grid-advanced-controls'
import { useGridColumnLayout } from './grid-column-layout'
import { appText, isLocale } from './app-locale'
import { documentLocale, formatLocale, label } from './transport-model'
import type { Locale } from './transport-model'
import './grid-table.css'

type Element = ReactElement<{
  children?: ReactNode
  colSpan?: number
  rowSpan?: number
  style?: CSSProperties
  hidden?: boolean
  'data-grid-row'?: string
  'data-grid-static'?: boolean
  'data-grid-column'?: string
  'data-grid-query'?: string
  'data-grid-label'?: string
  'data-grid-source-column'?: number
  'aria-sort'?: 'ascending' | 'descending'
  gridRow?: boolean
  gridRowAttributes?: GridRowAttributes
  gridColumnOrder?: readonly number[]
  gridHiddenColumns?: readonly number[]
}>
export type GridRowAttributes = { 'data-grid-row'?: string; hidden?: boolean }
type Cell = { text: string; value: string }
type Column = { key: string; queryKey: string; label: string; sortable: boolean; index: number; actionWidth?: number }
type Snapshot = { columns: Column[]; rows: Record<string, Cell[]> }
type Sort = { column: string; direction: 'ascending' | 'descending' }
export type RemoteGrid = {
  locale: Locale
  total: number
  page: number
  pageSize: number
  loading?: boolean
  onPageChange: (page: number) => void
  onPageSizeChange: (size: number) => void
  sort?: Sort
  sortColumns?: readonly string[]
  onSortChange: (sort: Sort | undefined) => void
  search?: string
  searchColumn?: string
  onSearchChange?: (search: string, column?: string) => void
  rules?: GridRule[]
  filterColumns?: GridFilterColumn[]
  onRulesChange?: (rules: GridRule[]) => void
  onExport?: (columns: { key: string; label: string }[]) => Promise<void>
}
type Props = ComponentPropsWithoutRef<'table'> & {
  pagination?: boolean
  resetKey?: string
  pageResetKey?: string
  gridId?: string
  remote?: RemoteGrid
}

const initial: Snapshot = { columns: [], rows: {} }
const elements = (value: ReactNode): Element[] => Children.toArray(value)
  .filter(isValidElement)
  .flatMap(node => node.type === Fragment ? elements((node as Element).props.children) : [node as Element])
const plain = (value: string) => value.replace(/[\u061c\u200e\u200f]/g, '').trim().replace(/\s+/g, ' ')
const searchText = (value: string) => plain(value.normalize('NFKD')).toLowerCase()
  .replace(/\p{M}/gu, '')
  .replace(/[\u0660-\u0669]/g, digit => String(digit.charCodeAt(0) - 0x660))
  .replace(/[\u06f0-\u06f9]/g, digit => String(digit.charCodeAt(0) - 0x6f0))
const monthIndexes = new Map<string, number>(['en-GB', 'ar', 'ar-MA', 'fr-FR'].flatMap(locale => Array.from({ length: 12 }, (_, month) => {
  const date = new Date(Date.UTC(2020, month, 1))
  return (['short', 'long'] as const).map(length => [
    searchText(new Intl.DateTimeFormat(locale, { timeZone: 'UTC', month: length }).format(date)), month
  ] as const)
}).flat()))

const commaLocales = new Map<string, boolean>()
function decimalComma(locale: string) {
  if (!commaLocales.has(locale)) commaLocales.set(locale, new Intl.NumberFormat(locale).format(1.5).includes(','))
  return commaLocales.get(locale)
}

function sortValue(value: string, locale: Locale): string | number | null {
  const text = searchText(value)
  if (!text || /^(?:—|–|-)$/.test(text)) return null
  const numberText = text.replace(/^(?:[a-z]{3} |[$€£])/i, '').replace(/(?:\s*(?:%|km|kg|t|aed|usd|eur|mad|ltr|l|طن|كم|كغ|٪))$/i, '')
    .replace('−', '-')
  const numeric = decimalComma(regionalLocale(locale)) && /^-?(?:\d+|\d{1,3}(?: \d{3})+)(?:,\d+)?$/.test(numberText)
    ? numberText.replaceAll(' ', '').replace(',', '.')
    : numberText.replace(/[٬,](?=(?:\d{2},)*\d{3}(?:\D|$))/g, '').replace('٫', '.')
  if (/^-?\d+(?:\.\d+)?$/.test(numeric)) return Number(numeric)
  const iso = text.match(/^\d{4}-\d{2}-\d{2}(?:[t ]\d\d:\d\d(?::\d\d(?:\.\d+)?)?(?:z|[+-]\d\d:\d\d)?)?\b/i)?.[0]
  if (iso) {
    const parsed = Date.parse(iso)
    if (Number.isFinite(parsed)) return parsed
  }
  const date = text.match(/^(\d{1,2})\/([0-9]{1,2})\/(\d{4})(?:[,، ]+(\d{1,2}):(\d{2})(?:\s*(am|pm|ص|م))?)?/u)
    ?? text.match(/^(\d{1,2}) ([^\d]+?) (\d{4})(?:[,، ]+(\d{1,2}):(\d{2})(?:\s*(am|pm|ص|م))?)?/u)
  if (date && monthFirst() && /^\d+$/.test(date[2])) [date[1],date[2]] = [date[2],date[1]]
  const month = date ? /^\d+$/.test(date[2]) ? Number(date[2]) - 1 : monthIndexes.get(date[2]) : undefined
  if (date && month != null && month >= 0 && month < 12) {
    const hour = Number(date[4] ?? 0)
    const clock = date[6] ? hour % 12 + (['pm', 'م'].includes(date[6]) ? 12 : 0) : hour
    return Date.UTC(Number(date[3]), month, Number(date[1]), clock, Number(date[5] ?? 0))
  }
  return text
}

function afterSort(a: Cell | undefined, b: Cell | undefined, direction: Sort['direction'], collator: Intl.Collator, locale: Locale) {
  const left = sortValue(a?.value ?? '', locale)
  const right = sortValue(b?.value ?? '', locale)
  if (left == null || right == null) return Number(left == null) - Number(right == null)
  const compare = typeof left === 'number' && typeof right === 'number'
    ? left - right : collator.compare(String(left), String(right))
  return direction === 'ascending' ? compare : -compare
}

function cellText(node: Node, includeHiddenRoot = false): string {
  if (node.nodeType === Node.TEXT_NODE) return node.textContent ?? ''
  if (node instanceof HTMLElement && (node.getAttribute('aria-hidden') === 'true' || node.hidden && !includeHiddenRoot)) return ''
  if (node instanceof HTMLSelectElement) return Array.from(node.selectedOptions, option => option.label).join(' ')
  if (node instanceof HTMLInputElement) return ['checkbox', 'radio'].includes(node.type) ? '' : node.value
  if (node instanceof HTMLTextAreaElement) return node.value
  return Array.from(node.childNodes, child => cellText(child)).filter(Boolean).join(' ')
}

function actionColumnWidths(table: HTMLTableElement) {
  const widths = new Map<number, number>()
  if (!table.hasAttribute('data-grid-custom-width')) return widths

  const actionSelector = ':is(.tr-actions, .member-actions, .tenant-register__actions, .fleet-resource-row-actions, :is(button, a):is(.small-button, .primary, .secondary))'
  for (const action of table.querySelectorAll<HTMLElement>(`tbody :is(td, th) > ${actionSelector}`)) {
    const cell = action.parentElement as HTMLTableCellElement
    if (cell.colSpan !== 1 || cell.closest('table') !== table) continue

    const actionWidth = action.getBoundingClientRect().width
    if (!actionWidth) continue
    const style = getComputedStyle(cell)
    const width = Math.ceil(actionWidth + parseFloat(style.paddingInlineStart) + parseFloat(style.paddingInlineEnd))
    widths.set(cell.cellIndex, Math.max(widths.get(cell.cellIndex) ?? 0, width))
  }
  return widths
}

function capture(table: HTMLTableElement, readRows: boolean): Snapshot {
  const actionWidths = actionColumnWidths(table)
  const header = table.tHead?.rows.item(0)
  const displayed = Array.from(header?.cells ?? [], (cell, position) => {
    const index = Number(cell.dataset.gridSourceColumn ?? position)
    const label = plain(cell.dataset.gridLabel ?? cellText(cell.querySelector('.grid-column-label') ?? cell))
    const key = cell.dataset.gridColumn ?? String(index)
    return {
      key, queryKey: cell.dataset.gridQuery ?? key, label, index, actionWidth: actionWidths.get(position),
      sortable: !!label && cell.colSpan === 1 && !cell.querySelector('button:not(.grid-sort,.grid-column-handle),input,select,textarea')
        && !/^(action|actions|open|ouvrir|select|sélectionner|إجراء|الإجراء|الإجراءات|فتح|تحديد)$/i.test(label),
    }
  })
  const columns = [...displayed].sort((left, right) => left.index - right.index)
  const rows: Snapshot['rows'] = {}
  if (!readRows) return { columns, rows }
  for (const body of table.tBodies) for (const row of body.rows) {
    const key = row.dataset.gridRow
    if (key == null) continue
    const cells = Array.from(row.cells)
    if (cells.length !== columns.length || cells.some(cell => cell.colSpan !== 1 || cell.rowSpan !== 1)) continue
    const values: Cell[] = []
    cells.forEach((cell, position) => {
      const column = displayed[position]
      const text = column.sortable ? plain(cellText(cell, true)) : ''
      values[column.index] = { text, value: column.sortable
        ? cell.dataset.gridValue ?? cell.querySelector('time[datetime]')?.getAttribute('datetime') ?? text : '' }
    })
    rows[key] = values
  }
  return { columns, rows }
}

function filterColumnFor(column: Column, rows: Cell[][], locale: Locale): GridFilterColumn {
  const { key, label, index } = column
  const values = rows.map(row => row[index]?.value ?? '').filter(value => sortValue(value, locale) != null)
  if (/^(status|state|priority|type|availability|statut|état|priorité|disponibilité|الحالة|النوع|الأولوية|التوفر)$/iu.test(label)) {
    const options = [...new Set(values)].sort(new Intl.Collator(locale, { numeric: true }).compare)
    if (options.length && options.length <= 20 && options.every(option => option.length <= 160)) {
      return { key, label, kind: 'choice', options }
    }
  }
  if (values.length && values.every(value => /^\d{4}-\d\d-\d\d(?:$|[t ])/i.test(searchText(value))
    || /^(?:\d{1,2}\/\d{1,2}\/\d{4}|\d{1,2} [^\d]+? \d{4})/u.test(searchText(value)) && typeof sortValue(value, locale) === 'number')) {
    return { key, label, kind: 'date' }
  }
  if (values.length && values.every(value => typeof sortValue(value, locale) === 'number')
    && !/\b(?:id|ref|reference|code|serial|phone|plate|index|identifiant|référence|série|téléphone|immatriculation)\b|رمز|مرجع|معرف|هاتف|لوحة/i.test(label)
    && !values.some(value => /^0\d+$/u.test(searchText(value)))) return { key, label, kind: 'number' }
  return { key, label, kind: 'text' }
}

function matchesRule(cell: Cell | undefined, rule: GridRule, kind: GridFilterColumn['kind'], locale: Locale) {
  const raw = cell?.value ?? ''
  const comparable = sortValue(raw, locale)
  if (rule.operator === 'empty') return comparable == null
  if (rule.operator === 'notEmpty') return comparable != null
  if (comparable == null) return false
  if (kind === 'date' || kind === 'number') {
    const target = sortValue(rule.value ?? '', locale)
    if (typeof comparable !== 'number' || typeof target !== 'number') return false
    const display = cell?.text ? sortValue(cell.text, locale) : comparable
    const value = kind === 'date' ? Math.floor((typeof display === 'number' ? display : comparable) / 86400000) * 86400000 : comparable
    if (rule.operator === 'gte') return value >= target
    if (rule.operator === 'lte') return value <= target
    return value === target
  }
  const options = [searchText(cell?.text ?? ''), searchText(raw)]
  const target = searchText(rule.value ?? '')
  if (rule.operator === 'oneOf') return rule.values?.some(value => options.includes(searchText(value))) ?? false
  if (rule.operator === 'contains') return options.some(value => value.includes(target))
  if (rule.operator === 'startsWith') return options.some(value => value.startsWith(target))
  return options.includes(target)
}

export function GridTable({ children, className, pagination, resetKey, ...tableProps }: Props) {
  return <GridTableControls key={resetKey} {...tableProps} className={className} pagination={pagination}>
    {children}
  </GridTableControls>
}

export function GridFilterIcon() {
  return <svg aria-hidden="true" width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.4">
    <path d="M2 3.5h12l-4.5 5v3.5l-3 1V8.5z" strokeLinejoin="round" />
  </svg>
}

function GridTableControls({ children, className, pagination, pageResetKey, gridId = '', remote, ...tableProps }: Props) {
  const table = useRef<HTMLTableElement>(null)
  const signature = useRef('')
  const [snapshot, setSnapshot] = useState(initial)
  const [localLocale, setLocale] = useState<Locale>('en')
  const [filtersOpen, setFiltersOpen] = useState(false)
  const [localQuery, setQuery] = useState('')
  const [localFilterColumn, setFilterColumn] = useState('')
  const [localSort, setSort] = useState<Sort>()
  const [localPageSize, setPageSize] = useState(25)
  const [localPage, setPage] = useState(1)
  const access = useGridFeatureAccess()
  const [localRules, setRules] = useState<GridRule[]>([])
  const locale = remote?.locale ?? localLocale
  const query = remote ? remote.search ?? '' : localQuery
  const filterColumn = remote ? remote.searchColumn ?? '' : localFilterColumn
  const sort = remote ? remote.sort : localSort
  const pageSize = remote?.pageSize ?? localPageSize
  const page = remote?.page ?? localPage
  const rules = remote ? remote.rules ?? [] : localRules
  const l = (en: string, ar: string) => label(locale, en, ar)
  useLayoutEffect(() => { setPage(1) }, [pageResetKey])

  // The existing cell renderers own formatting. Read their values without moving DOM nodes or
  // mounting a second table. React remains responsible for row order, focus and editor state.
  function readValues() {
    if (!table.current) return
    const lang = table.current.closest('[lang]')?.getAttribute('lang')
    if (!remote && lang) setLocale(isLocale(lang) ? lang : 'en')
    const next = capture(table.current, !remote)
    const serialized = JSON.stringify(next)
    if (serialized !== signature.current) {
      signature.current = serialized
      setSnapshot(next)
    }
  }
  const parts = elements(children)
  const heads = elements(parts.find(part => part.type === 'thead')?.props.children)
  const sourceHeaders = elements(heads[0]?.props.children)
  const body = parts.find(part => part.type === 'tbody')
  const sourceRows = elements(body?.props.children).map((element, index) => ({ element, key: element.key ?? String(index) }))
  const regularRows = sourceRows.every(({ element }) => {
    if (element.props.gridRow) return true
    if (element.type !== 'tr') return false
    const cells = elements(element.props.children)
    return cells.length === 1 && (cells[0].props.colSpan ?? 1) >= sourceHeaders.length
      || cells.length === sourceHeaders.length && cells.every(cell => (cell.props.colSpan ?? 1) === 1 && (cell.props.rowSpan ?? 1) === 1)
  })
  const layoutSupported = heads.length === 1 && regularRows && snapshot.columns.length === sourceHeaders.length
    && !parts.some(part => part.type === 'colgroup' || part.type === 'tfoot')
  const layout = useGridColumnLayout(layoutSupported ? gridId : '', snapshot.columns.map(column => ({ ...column, movable: column.sortable })), locale)
  const sourceIndex = new Map(snapshot.columns.map(column => [column.key, column.index]))
  const visualOrder = layoutSupported ? layout.orderAll.map(key => sourceIndex.get(key)!) : sourceHeaders.map((_, index) => index)
  const hiddenIndices = new Set(snapshot.columns.filter(column => layout.hidden(column.key)).map(column => column.index))
  const hiddenColumns = [...hiddenIndices]
  const visibleCount = Math.max(1, sourceHeaders.length - hiddenIndices.size)
  useLayoutEffect(() => { if (!layout.resizing) readValues() })
  const columns = useMemo(() => snapshot.columns.filter(column => column.sortable), [snapshot.columns])
  const searchColumns = remote?.filterColumns ?? columns
  const indexed = sourceRows.filter(row => !row.element.props.hidden && Object.hasOwn(snapshot.rows, row.key))
  const advancedColumns = useMemo(() => {
    if (!access.advancedFilters || remote) return remote?.filterColumns ?? []
    const rows = Object.values(snapshot.rows)
    return columns.map(column => filterColumnFor(column, rows, locale))
  }, [access.advancedFilters, columns, snapshot.rows, locale, remote])
  const appliedRules = !remote && access.advancedFilters ? rules.flatMap(rule => {
    const index = sourceIndex.get(rule.column)
    const column = advancedColumns.find(candidate => candidate.key === rule.column)
    return index == null || !column ? [] : [{ rule, index, kind: column.kind }]
  }) : []
  const exportColumns = access.excelExport ? visualOrder
    .filter(index => snapshot.columns[index]?.sortable && !hiddenIndices.has(index) &&
      (!remote || searchColumns.some(column => column.key === snapshot.columns[index].queryKey))) : []
  const columnIndex = (key?: string) => columns.find(column => column.key === key)?.index
  const filterIndex = columnIndex(filterColumn)
  const sortIndex = columnIndex(sort?.column)
  const term = searchText(query)
  const terms = term.split(' ').filter(Boolean)
  const matching = indexed.filter(({ key }) => {
    const cells = snapshot.rows[key]
    if (!appliedRules.every(({ rule, index, kind }) => matchesRule(cells[index], rule, kind, locale))) return false
    if (!terms.length) return true
    const scope = filterIndex == null ? cells : cells.slice(filterIndex, filterIndex + 1)
    const line = searchText(scope.map(cell => cell.text === cell.value ? cell.text : cell.text + ' ' + cell.value).join(' '))
    return terms.every(word => line.includes(word))
  })
  if (sort && sortIndex != null) {
    const collator = new Intl.Collator(locale, { numeric: true, sensitivity: 'base' })
    matching.sort((a, b) => afterSort(snapshot.rows[a.key][sortIndex], snapshot.rows[b.key][sortIndex], sort.direction, collator, locale))
  }
  const count = remote?.total ?? matching.length
  const pages = Math.max(1, Math.ceil(count / pageSize))
  const currentPage = Math.min(page, pages)
  const visible = !remote && pagination ? matching.slice((currentPage - 1) * pageSize, currentPage * pageSize) : matching
  const shown = new Set(visible.map(row => row.key))
  const ordered = remote ? sourceRows : [...visible, ...sourceRows.filter(row => !shown.has(row.key))]
  const hasFilters = terms.length > 0 || (remote ? rules.length : appliedRules.length) > 0
  const isFilteredEmpty = !remote && hasFilters && !!indexed.length && !count
  const number = (value: number) => new Intl.NumberFormat(formatLocale(locale)).format(value)

  function toggleSort(column: string) {
    const next: Sort | undefined = sort?.column !== column ? { column, direction: 'ascending' }
      : sort.direction === 'ascending' ? { column, direction: 'descending' } : undefined
    if (remote) {
      remote.onSortChange(next)
      return
    }
    setPage(1)
    setSort(next)
  }
  function filterGrid(search: string, column: string) {
    if (remote) {
      remote.onSearchChange?.(search, column || undefined)
      return
    }
    setPage(1)
    setQuery(search)
    setFilterColumn(column)
  }

  return <>
    {!!columns.length && <div className="grid-tools">
      {(!remote || remote.onSearchChange) && <button type="button" className="grid-filter-button" aria-expanded={filtersOpen}
        onClick={() => setFiltersOpen(open => !open)}>
        <GridFilterIcon />
        {term ? l('Filter active', 'التصفية نشطة') : l('Filter grid', 'تصفية الجدول')}
      </button>}
      {layout.controls}
      {access.advancedFilters && (!remote || remote.onRulesChange) && <GridAdvancedFilters locale={locale} columns={advancedColumns} rules={rules}
        onChange={next => { if (remote) remote.onRulesChange?.(next); else { setRules(next); setPage(1) } }} />}
      {access.excelExport && (remote ? remote.onExport : access.exportPath) && <GridExcelButton locale={locale} count={count}
        disabled={!exportColumns.length || remote?.loading}
        onExport={() => remote && remote.onExport ? remote.onExport(exportColumns.map(index => ({
          key: snapshot.columns[index].queryKey, label: snapshot.columns[index].label,
        }))) : downloadGridExcel(access.exportPath!, `tmsOne.ai-${gridId || 'grid'}.xlsx`, {
          locale: documentLocale(locale),
          columns: exportColumns.map(index => snapshot.columns[index].label),
          rows: matching.map(({ key }) => exportColumns.map(index => snapshot.rows[key][index].text)),
        })} />}
      {filtersOpen && <>
        <select value={filterColumn} onChange={event => filterGrid(query, event.target.value)}
          aria-label={l('Filter column', 'عمود التصفية')}>
          <option value="">{l('All columns', 'جميع الأعمدة')}</option>
          {searchColumns.map(column => <option value={column.key} key={column.key}>{column.label}</option>)}
        </select>
        <input type="search" aria-label={l('Filter rows', 'تصفية الصفوف')} placeholder={l('Find in grid…', 'ابحث في الجدول…')}
          value={query} onChange={event => filterGrid(event.target.value, filterColumn)} />
      </>}
      {(term || sort) && <button type="button" className="grid-filter-button" onClick={() => {
        filterGrid('', '')
        if (remote) remote.onSortChange(undefined); else setSort(undefined)
      }}>{l('Clear grid controls', 'مسح التصفية والترتيب')}</button>}
      {hasFilters && <small aria-live="polite">{l(`${number(count)} matching`, `${number(count)} مطابق`)}</small>}
    </div>}
    <table {...tableProps} {...layout.tableProps} style={{ ...tableProps.style, ...layout.tableProps.style }}
      ref={table} data-grid-id={gridId || undefined} className={`grid-table${className ? ' ' + className : ''}`} onChange={event => {
      tableProps.onChange?.(event)
      readValues()
    }}>
      {parts.map(part => {
        if (part.type === 'thead') {
          const [first, ...rest] = elements(part.props.children)
          if (!first || first.type !== 'tr') return part
          return cloneElement(part, {}, cloneElement(first, {}, visualOrder.map(index => {
            const cell = sourceHeaders[index]
            const column = snapshot.columns[index]
            if (!column || cell.type !== 'th') return cell
            const resize = layout.resizeHandle(column.key)
            const props = layout.headerProps(column.key)
            const header = { ...props, style: { ...cell.props.style, ...props.style },
              hidden: cell.props.hidden || props.hidden, 'data-grid-source-column': index }
            if (!column.sortable) return cloneElement(cell, header)
            const key = remote ? column.queryKey : column.key
            const direction = sort?.column === key ? sort.direction : undefined
            const handle = layout.handle(column.key)
            if (remote?.sortColumns && !remote.sortColumns.includes(key)) {
              return cloneElement(cell, header, <><span className="grid-column-heading">{handle}
                <span className="grid-column-label">{cell.props.children}</span></span>{resize}</>)
            }
            const sortButton = <button type="button" className="grid-sort"
              aria-label={appText(locale, `Sort by ${column.label}`, `ترتيب حسب ${column.label}`, `Trier par ${column.label}`)}
              onClick={() => toggleSort(key)}>
              <span className="grid-column-label">{cell.props.children}</span>
              <span className="grid-sort-icon" aria-hidden="true">{direction === 'ascending' ? '↑' : direction === 'descending' ? '↓' : '↕'}</span>
            </button>
            return cloneElement(cell, { ...header, 'aria-sort': direction }, <>
              <span className="grid-column-heading">{handle}{sortButton}</span>{resize}
            </>)
          })), rest)
        }
        if (part !== body || !sourceRows.every(({ element }) => element.type === 'tr' || element.props.gridRow)) return part
        const rendered = ordered.map(({ element, key }) => {
          const attributes = {
            'data-grid-row': element.props['data-grid-static'] ? undefined : key,
            hidden: element.props.hidden || !remote && Object.hasOwn(snapshot.rows, key) && !shown.has(key) || undefined,
          }
          if (element.props.gridRow) return cloneElement(element, { key, gridRowAttributes: attributes,
            gridColumnOrder: layoutSupported && gridId ? visualOrder : undefined, gridHiddenColumns: hiddenColumns })
          if (!layoutSupported || !gridId) return cloneElement(element, { key, ...attributes })
          const cells = elements(element.props.children)
          const displayedCells = cells.length === 1 && (cells[0].props.colSpan ?? 1) > 1
            ? [cloneElement(cells[0], { colSpan: visibleCount })]
            : visualOrder.map(index => hiddenIndices.has(index) ? cloneElement(cells[index], { hidden: true }) : cells[index])
          return cloneElement(element, { key, ...attributes }, displayedCells)
        })
        return cloneElement(part, {}, rendered, isFilteredEmpty && <tr>
          <td className="grid-empty" colSpan={visibleCount}>{l('No matching records.', 'لا توجد سجلات مطابقة.')}</td>
        </tr>)
      })}
    </table>
    {(pagination || remote) && <div className="transport-register-footer" aria-busy={remote?.loading || undefined}>
      <span role="status">{appText(locale, `${number(count)} records`, `${number(count)} سجلات`, `${number(count)} enregistrements`)}</span>
      <div className="transport-register-pagination">
        <label>{appText(locale, 'Rows per page', 'الصفوف لكل صفحة', 'Lignes par page')}
          <select className="field" value={pageSize} onChange={event => {
            const size = Number(event.target.value)
            if (remote) remote.onPageSizeChange(size); else { setPageSize(size); setPage(1) }
          }}>
            {[10, 25, 50].map(size => <option key={size} value={size}>{number(size)}</option>)}
          </select>
        </label>
        <button type="button" className="small-button grid-page-step" onClick={() => (remote?.onPageChange ?? setPage)(currentPage - 1)}
          disabled={currentPage === 1 || remote?.loading}
          aria-label={appText(locale, 'Previous page', 'الصفحة السابقة', 'Page précédente')}>{locale === 'ar' ? '›' : '‹'}</button>
        <span>{l(`Page ${number(currentPage)} / ${number(pages)}`, `الصفحة ${number(currentPage)} / ${number(pages)}`)}</span>
        <button type="button" className="small-button grid-page-step" onClick={() => (remote?.onPageChange ?? setPage)(currentPage + 1)}
          disabled={currentPage === pages || remote?.loading}
          aria-label={appText(locale, 'Next page', 'الصفحة التالية', 'Page suivante')}>{locale === 'ar' ? '‹' : '›'}</button>
      </div>
    </div>}
  </>
}
