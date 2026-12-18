import { regionalDate } from './regional'
import { useEffect, useState } from 'react'
import { api } from './api'
import type { DocumentKind, PrintBlock } from './document-designer-model'
import { documentLocale, errorText, formatLocale } from './transport-model'
import type { Locale } from './transport-model'

type SampleValue = string | number | boolean | null
export type PrintSampleSection = {
  key: string
  details?: Record<string, string> | null
  records?: Record<string, string>[] | null
  totalRows?: number | null
}
export type PrintSampleSupplement = {
  afterSection?: string | null
  heading?: string | null
  text?: string | null
  facts?: { label: string; value: string }[] | null
}
export type PrintSample = {
  title: string
  reference?: string | null
  values: Record<string, SampleValue>
  bodySections: PrintSampleSection[]
  supplements?: PrintSampleSupplement[]
}

export function usePrintSample(base: string, type: DocumentKind, locale: Locale) {
  const path = base + '/preview-data?' + new URLSearchParams({ type, locale: documentLocale(locale) })
  const [request, setRequest] = useState<{ path: string; sample?: PrintSample; error?: string }>()
  useEffect(() => {
    const abort = new AbortController()
    api<PrintSample>(path, { signal: abort.signal }).then(sample => {
      if (!abort.signal.aborted) setRequest({ path, sample })
    }).catch(reason => {
      if (!abort.signal.aborted) setRequest({ path, error: errorText(reason, locale) })
    })
    return () => abort.abort()
  }, [path, locale])
  return request?.path === path ? request : undefined
}

export function formatPrintField(block: PrintBlock, values: PrintSample['values'], locale: Locale) {
  const value = block.field ? values[block.field] : null
  if (value == null) return '–'
  if (!block.format || block.format === 'DEFAULT') return String(value)
  const language = formatLocale(locale)
  if (block.format.startsWith('DATE_')) {
    const date = String(value).match(/^\d{4}-\d{2}-\d{2}(?=$|[T ])/u)?.[0]
    if (!date) return String(value)
    if (block.format === 'DATE_ISO') return date
    const time = new Date(date + 'T00:00:00Z')
    return Number.isNaN(time.getTime()) ? String(value) : regionalDate(language, {
      dateStyle: block.format === 'DATE_LONG' ? 'long' : 'medium', timeZone: 'UTC',
    }).format(time)
  }
  if (!['string', 'number'].includes(typeof value) || String(value).trim() === '') return String(value)
  const number = Number(value)
  if (!Number.isFinite(number)) return String(value)
  const digits = block.format === 'NUMBER_0' ? 0 : 2
  const amount = new Intl.NumberFormat(language, { minimumFractionDigits: digits, maximumFractionDigits: digits }).format(number)
  return block.format === 'CURRENCY' && values.currency ? String(values.currency) + ' ' + amount : amount
}

export function printBlockHasValue(block: PrintBlock, values: PrintSample['values']) {
  const condition = block.visibleWhen
  if (condition) {
    const text = String(values[condition.field] ?? '').trim()
    if (condition.operator === 'PRESENT' && !text || condition.operator === 'EMPTY' && text
      || condition.operator === 'EQUALS' && (!text || text !== condition.value)) return false
  }
  return !block.whenEmpty || !!String(values[block.field ?? ''] ?? '').trim()
}
