import { useEffect, useState } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { label, statuses, type Locale } from './transport-model'

export type IntakeDocumentKind = 'ORDER' | 'DELIVERY_NOTE' | 'CARRIER_INVOICE'
type DocumentSource = 'REGISTER' | 'POD' | 'TRIP_FILE' | 'COMPLIANCE' | 'INVOICE'
export type SearchDocument = {
  id: string
  title: string
  subtitle?: string
  status?: string
} & (
  { type: 'ORDER' | 'LOAD' | 'TRIP' | 'PROFORMA' } |
  { type: 'INVOICE'; kind: 'INVOICE' | 'CREDIT_NOTE' } |
  { type: 'DOCUMENT'; source: DocumentSource } |
  { type: 'INTAKE'; kind: IntakeDocumentKind }
)

type DocumentSearch = { key: string; items: SearchDocument[]; error?: boolean }
const emptyDocuments: SearchDocument[] = []

export function useWorkspaceDocuments(tenant: string, branch: string, scope: string, input: string) {
  const query = input.trim().slice(0, 120)
  const canSearch = Boolean(tenant && branch && query.length >= 2 && /[\p{L}\p{N}]/u.test(query))
  const key = JSON.stringify([scope, query])
  const [result, setResult] = useState<DocumentSearch>()
  useEffect(() => {
    if (!canSearch) {
      setResult(undefined)
      return
    }
    const request = new AbortController()
    const timer = window.setTimeout(() => {
      const path = `/api/v1/tenants/${tenant}/branches/${branch}/search/documents?` + new URLSearchParams({ q: query })
      void api<{ items: SearchDocument[] }>(path, { signal: request.signal, cache: 'no-store' })
        .then(({ items }) => { if (!request.signal.aborted) setResult({ key, items }) })
        .catch(() => { if (!request.signal.aborted) setResult({ key, items: [], error: true }) })
    }, 180)
    return () => { window.clearTimeout(timer); request.abort() }
  }, [tenant, branch, canSearch, key, query])
  const current = canSearch && result?.key === key ? result : undefined
  return {
    items: current?.items ?? emptyDocuments,
    state: (canSearch && !current ? 'loading' : current?.error ? 'error' : undefined) as 'loading' | 'error' | undefined,
  }
}

const recordTitles: Record<SearchDocument['type'] | IntakeDocumentKind, [string, string, string]> = {
  ORDER: ['Transport order', 'طلب نقل', 'Ordre de transport'],
  LOAD: ['Load', 'حمولة', 'Chargement'],
  TRIP: ['Trip', 'رحلة', 'Trajet'],
  INVOICE: ['Customer invoice', 'فاتورة عميل', 'Facture client'],
  PROFORMA: ['Proforma invoice', 'فاتورة مبدئية', 'Facture pro forma'],
  DOCUMENT: ['Document', 'مستند', 'Document'],
  INTAKE: ['Uploaded document', 'مستند مرفوع', 'Document importé'],
  DELIVERY_NOTE: ['Delivery note', 'إشعار تسليم', 'Bon de livraison'],
  CARRIER_INVOICE: ['Carrier invoice', 'فاتورة ناقل', 'Facture transporteur'],
}

const recordStatuses: Record<string, [string, string, string]> = {
  ACTIVE: ['Active', 'نشط', 'Actif'],
  APPROVED: ['Approved', 'معتمد', 'Approuvé'],
  ARCHIVED: ['Archived', 'مؤرشف', 'Archivé'],
  CONFIRMED: ['Confirmed', 'مؤكد', 'Confirmé'],
  CONVERTED: ['Converted', 'محوّل', 'Converti'],
  ISSUED: ['Issued', 'صادر', 'Émis'],
  OPEN: ['Open', 'مفتوح', 'Ouvert'],
  REJECTED: ['Rejected', 'مرفوض', 'Rejeté'],
  REVIEW: ['Needs review', 'يتطلب مراجعة', 'À examiner'],
  VOID: ['Void', 'ملغى', 'Annulé'],
}
const documentTitles: Partial<Record<DocumentSource, [string, string, string]>> = {
  POD: ['Proof of delivery', 'إثبات التسليم', 'Preuve de livraison'],
  TRIP_FILE: ['Trip attachment', 'مرفق رحلة', 'Pièce jointe au trajet'],
  COMPLIANCE: ['Compliance document', 'مستند امتثال', 'Document de conformité'],
  INVOICE: recordTitles.INVOICE,
}

export function documentSearchResult(item: SearchDocument, locale: Locale) {
  const status = item.status ? recordStatuses[item.status] : undefined
  const transportStatus = statuses.find(entry => entry.value === item.status)
  const state = status ? appText(locale, ...status)
    : transportStatus ? label(locale, transportStatus.en, transportStatus.ar) : undefined
  const title = item.type === 'DOCUMENT' ? documentTitles[item.source] ?? recordTitles.DOCUMENT
    : item.type === 'INTAKE' ? recordTitles[item.kind] ?? recordTitles.INTAKE
    : item.type === 'INVOICE' && item.kind === 'CREDIT_NOTE' ? ['Credit note', 'إشعار دائن', 'Avoir'] as const
    : recordTitles[item.type]
  return {
    id: `document:${item.type}:${item.type === 'DOCUMENT' ? item.source + ':' : ''}${item.id}`,
    name: item.title,
    group: appText(locale, title[0], title[1], title[2]),
    details: [item.subtitle, state].filter(Boolean).join(' · ') || undefined,
  }
}

