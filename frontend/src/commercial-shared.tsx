import { regionalDate } from './regional'
import { api } from './api'
import { formatLocale, errorText, label, money } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty } from './transport-ui'

export type CommercialProps = { tenantId: string; branchId: string; locale: Locale; permissions: string[] }
export type CommercialContext = { currency: string; businessDate: string }
export type CostFocus = { tripId?: string; vehicleId?: string; from?: string; to?: string }

export function commercialUrl(props: Pick<CommercialProps, 'tenantId' | 'branchId'>) {
  return `/api/v1/tenants/${props.tenantId}/branches/${props.branchId}/commercial`
}

export function selectedPeriod(date: string) {
  const first = new Date(date + 'T00:00:00Z')
  first.setUTCDate(first.getUTCDate() - 29)
  return { from: first.toISOString().slice(0, 10), to: date }
}

export function updateCommercial<T>(url: string, method: 'POST' | 'PUT', body: object) {
  return api<T>(url, { method, body: JSON.stringify(body) })
}

export function hasCommercialPermission(permissions: string[], action: string) {
  return permissions.includes(`finance.${action}`)
}

export function Amount({ value, currency, locale, signed = false }: { value: number; currency: string; locale: Locale; signed?: boolean }) {
  return <span className={signed ? value < 0 ? 'commercial-negative' : value > 0 ? 'commercial-positive' : '' : ''}>
    {money(value, locale, currency)}
  </span>
}

export function CommercialLoad({ locale, error, retry }: { locale: Locale; error: unknown; retry: () => void }) {
  return <Block title={label(locale, 'Commercial workspace', 'مساحة العمليات التجارية')}>
    <Empty locale={locale}>{error ? errorText(error, locale) : label(locale, 'Loading branch records…', 'جارٍ تحميل سجلات الفرع…')}</Empty>
    {error != null && <button type="button" className="secondary" onClick={retry}>{label(locale, 'Try again', 'أعد المحاولة')}</button>}
  </Block>
}

export function commercialDate(value: string, locale: Locale) {
  return regionalDate(formatLocale(locale), {
    timeZone: 'UTC', dateStyle: 'medium',
  }).format(new Date(value + 'T00:00:00Z'))
}
