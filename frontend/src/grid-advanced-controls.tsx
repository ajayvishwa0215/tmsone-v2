import { createContext, useContext, useState } from 'react'
import { ApiError, csrfToken } from './api'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import './grid-advanced-controls.css'

type Operator = 'contains' | 'equals' | 'startsWith' | 'gte' | 'lte' | 'empty' | 'notEmpty' | 'oneOf'
export type GridRule = { column: string; operator: Operator; value?: string; values?: string[] }
export type GridFilterColumn = {
  key: string
  label: string
  kind?: 'text' | 'number' | 'date' | 'choice'
  options?: string[]
  optionLabels?: Record<string, string>
  operators?: Operator[]
}

type Access = { advancedFilters: boolean; excelExport: boolean; exportPath?: string }
export const GridFeatureAccess = createContext<Access>({ advancedFilters: false, excelExport: false })
export const useGridFeatureAccess = () => useContext(GridFeatureAccess)
export const gridRuleLimit = 8

const operatorLabels: Record<Operator, [string, string]> = {
  contains: ['Contains', 'يحتوي على'],
  equals: ['Equals', 'يساوي'],
  startsWith: ['Starts with', 'يبدأ بـ'],
  gte: ['On or above', 'أكبر من أو يساوي'],
  lte: ['On or below', 'أقل من أو يساوي'],
  empty: ['Is blank', 'فارغ'],
  notEmpty: ['Is not blank', 'غير فارغ'],
  oneOf: ['Is any of', 'أي من القيم التالية'],
}

function operatorsFor(column?: GridFilterColumn): Operator[] {
  if (column?.operators) return column.operators
  const blanks: Operator[] = ['empty', 'notEmpty']
  if (column?.kind === 'number' || column?.kind === 'date') return ['equals', 'gte', 'lte', ...blanks]
  if (column?.kind === 'choice') return ['oneOf', 'equals', 'contains', ...blanks]
  return ['contains', 'equals', 'startsWith', ...blanks]
}

function FilterIcon() {
  return <svg aria-hidden="true" width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.4">
    <path d="M2 3.5h12l-4.5 5v3.5l-3 1V8.5z" strokeLinejoin="round" />
  </svg>
}

export function GridAdvancedFilters({ locale, columns, rules, onChange, disabled }: {
  locale: Locale; columns: GridFilterColumn[]; rules: GridRule[]; onChange: (rules: GridRule[]) => void
  disabled?: boolean
}) {
  const [open, setOpen] = useState(false)
  const [columnKey, setColumnKey] = useState('')
  const [selectedOperator, setOperator] = useState<Operator>()
  const [value, setValue] = useState('')
  const [values, setValues] = useState<string[]>([])
  const l = (en: string, ar: string) => label(locale, en, ar)
  const column = columns.find(item => item.key === columnKey) ?? columns[0]
  const operators = operatorsFor(column)
  const operator = selectedOperator && operators.includes(selectedOperator) ? selectedOperator : operators[0]
  const noValue = operator === 'empty' || operator === 'notEmpty'
  const multiple = operator === 'oneOf'
  const number = column?.kind === 'number'
  const date = column?.kind === 'date'
  const limit = rules.length >= gridRuleLimit
  const literal = value.trim()
  const validNumber = /^[-−]?[0-9٠-٩۰-۹]+(?:[.٫,][0-9٠-٩۰-۹]+)?$/.test(literal)
  const validValue = noValue || (multiple ? values.length > 0
    : !!literal && (!number || validNumber) && (!date || /^\d{4}-\d{2}-\d{2}$/.test(literal)))
  function operatorLabel(op: Operator, kind?: GridFilterColumn['kind']) {
    if (op === 'gte' && kind === 'date') return l('On or after', 'في هذا التاريخ أو بعده')
    if (op === 'lte' && kind === 'date') return l('On or before', 'في هذا التاريخ أو قبله')
    if (op === 'gte') return l('At least', 'أكبر من أو يساوي')
    if (op === 'lte') return l('At most', 'أقل من أو يساوي')
    return l(...operatorLabels[op])
  }
  function chooseColumn(key: string) {
    setColumnKey(key)
    setOperator(undefined)
    setValue('')
    setValues([])
  }
  if (!columns.length) return null

  function addRule() {
    if (!column || !operator || limit || disabled || !validValue) return
    const rule: GridRule = { column: column.key, operator }
    if (multiple) rule.values = values
    else if (!noValue) rule.value = number ? normalizeGridDigits(literal).replace(/[,٫]/, '.').replace('−', '-') : literal
    if (!rules.some(item => JSON.stringify(item) === JSON.stringify(rule))) onChange([...rules, rule])
    setValue('')
    setValues([])
  }
  return <div className="grid-advanced-filters">
    <button type="button" className="grid-filter-button" aria-expanded={open} disabled={disabled}
      onClick={() => setOpen(previous => !previous)}><FilterIcon />{l('Advanced filters', 'تصفية متقدمة')}</button>
    {!!rules.length && <div className="grid-rule-chips" aria-label={l('Active filters', 'عوامل التصفية النشطة')}>
      {rules.map((rule, index) => {
        const source = columns.find(item => item.key === rule.column)
        const displayValue = (item: string) => source?.optionLabels?.[item] ?? item
        const label = [source?.label ?? rule.column, operatorLabel(rule.operator, source?.kind),
          rule.values?.map(displayValue).join(' / ') ?? (rule.value && displayValue(rule.value))].filter(Boolean).join(' ')
        return <button type="button" className="grid-rule-chip" key={`${rule.column}:${index}`} title={label}
          aria-label={l(`Remove filter ${label}`, `إزالة عامل التصفية ${label}`)}
          onClick={() => onChange(rules.filter((_, position) => index !== position))}>
          <bdi>{label}</bdi><span aria-hidden="true">×</span>
        </button>
      })}
      <button type="button" className="grid-filter-button" onClick={() => onChange([])}>{l('Clear advanced filters', 'مسح التصفية المتقدمة')}</button>
    </div>}
    {open && column && <div className="grid-rule-builder" role="group" aria-label={l('Add a column filter', 'إضافة عامل تصفية للعمود')}>
      <label>{l('Column', 'العمود')}
        <select value={column.key} onChange={event => chooseColumn(event.target.value)}>
          {columns.map(item => <option key={item.key} value={item.key}>{item.label}</option>)}
        </select>
      </label>
      <label>{l('Condition', 'الشرط')}
        <select value={operator} onChange={event => { setOperator(event.target.value as Operator); setValue(''); setValues([]) }}>
          {operators.map(op => <option key={op} value={op}>{operatorLabel(op, column.kind)}</option>)}
        </select>
      </label>
      {multiple ? <fieldset className="grid-rule-options">
        <legend>{l('Values', 'القيم')}</legend>
        {column.options?.map(option => <label key={option}><input type="checkbox" checked={values.includes(option)}
          onChange={event => setValues(current => event.target.checked ? [...current, option] : current.filter(item => item !== option))} />
          <span>{column.optionLabels?.[option] ?? option}</span></label>)}
      </fieldset> : operator === 'equals' && column.optionLabels ? <label>{l('Value', 'القيمة')}
        <select value={value} onChange={event => setValue(event.target.value)}>
          <option value="">{l('Select…', 'اختر…')}</option>
          {column.options?.map(option => <option key={option} value={option}>
            {column.optionLabels?.[option] ?? option}
          </option>)}
        </select>
      </label> : !noValue && <label>{l('Value', 'القيمة')}
        <input type={date ? 'date' : 'text'} inputMode={number ? 'decimal' : undefined} maxLength={160}
          value={value} onChange={event => setValue(event.target.value)} onKeyDown={event => {
            if (event.key === 'Enter') { event.preventDefault(); addRule() }
          }} />
      </label>}
      <button type="button" className="grid-filter-button" onClick={addRule} disabled={disabled || limit || !validValue}>
        {l('Add filter', 'إضافة عامل تصفية')}
      </button>
      {limit && <small role="status">{l('Up to 8 filters per grid.', 'يمكن إضافة ما يصل إلى ٨ عوامل تصفية لكل جدول.')}</small>}
    </div>}
  </div>
}

export const normalizeGridDigits = (value: string) => value
  .replace(/[٠-٩]/g, digit => String(digit.charCodeAt(0) - 0x660))
  .replace(/[۰-۹]/g, digit => String(digit.charCodeAt(0) - 0x6f0))

export function GridExcelButton({ locale, count, disabled, onExport }: {
  locale: Locale; count?: number; disabled?: boolean; onExport: () => void | Promise<void>
}) {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<'limit' | 'failed'>()
  const l = (en: string, ar: string) => label(locale, en, ar)
  async function save() {
    setBusy(true)
    setError(undefined)
    try { await onExport() }
    catch (cause) { setError(cause instanceof ApiError && [413, 422].includes(cause.status) ? 'limit' : 'failed') }
    finally { setBusy(false) }
  }
  return <div className="grid-excel">
    <button type="button" className="grid-filter-button grid-excel-button" disabled={disabled || busy || count === 0}
      onClick={() => void save()} title={l('Export all matching rows with visible columns', 'تصدير جميع الصفوف المطابقة بالأعمدة المعروضة')}>
      <svg aria-hidden="true" width="15" height="15" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.4">
        <path d="M8 2v8m-3-3 3 3 3-3M3 10v3.5h10V10" strokeLinecap="round" strokeLinejoin="round" />
      </svg>
      {busy ? l('Preparing Excel…', 'جارٍ إعداد Excel…') : l('Export Excel', 'تصدير Excel')}
    </button>
    {error && <small role="alert" className="tr-error">{error === 'limit'
      ? l('Narrow the filters and try the export again.', 'ضيّق نطاق التصفية وأعد محاولة التصدير.')
      : l('The Excel file could not be downloaded.', 'تعذر تنزيل ملف Excel.')}</small>}
  </div>
}

export async function downloadGridExcel(path: string, filename: string, body?: unknown) {
  const request = body == null ? {} : {
    method: 'POST', body: JSON.stringify(body),
    headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': await csrfToken() },
  }
  const response = await fetch(path, request)
  if (!response.ok || !response.headers.get('content-type')?.includes('spreadsheetml')) throw new ApiError(response.status)
  const url = URL.createObjectURL(await response.blob())
  const element = document.createElement('a')
  element.href = url
  element.download = filename
  element.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}
