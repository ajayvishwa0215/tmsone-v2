import { appText } from './app-locale'
import { formatLocale, money } from './transport-model'
import type { Locale } from './transport-model'
import { billingWord } from './commercial-billing-model'
import type { DraftInvoicePreview, InvoiceTaxComponent, InvoiceTaxLine } from './commercial-billing-model'
import { Facts } from './transport-ui'

export function taxRateText(rate: number, locale: Locale) {
  return new Intl.NumberFormat(formatLocale(locale), { style: 'percent', maximumFractionDigits: 4 }).format(rate / 100)
}

function componentName(component: InvoiceTaxComponent, locale: Locale) {
  if (component.code === 'DEFAULT_TAX') return appText(locale, 'Default tax', 'الضريبة الافتراضية', 'Taxe par défaut')
  return (locale === 'ar' ? component.nameAr || component.name : component.name) || component.code
}

export function InvoiceTaxBreakdown({ components, currency, locale }: {
  components?: InvoiceTaxComponent[]; currency: string; locale: Locale
}) {
  if (!components?.length) return null
  return <section className="cb-tax-breakdown">
    <h3>{appText(locale, 'Tax breakdown', 'تفاصيل الضريبة', 'Détail des taxes')}</h3>
    <Facts entries={components.map(component => ({
      label: componentName(component, locale) + ' · ' + taxRateText(component.rate, locale),
      value: money(component.amount, locale, currency),
    }))} />
  </section>
}

export function InvoiceLineTax({ line, currency, locale }: { line: InvoiceTaxLine; currency: string; locale: Locale }) {
  const category = (locale === 'ar' ? line.taxCategoryNameAr || line.taxCategoryName : line.taxCategoryName) || line.taxCategoryCode
  return <>
    {line.taxAmount == null ? '—' : money(line.taxAmount, locale, currency)}
    {category && <small>{category}</small>}
    {category && line.taxComponents?.map((component, index) => <small key={component.code + '/' + index}>
      {componentName(component, locale)} · {taxRateText(component.rate, locale)} · {money(component.amount, locale, currency)}
    </small>)}
  </>
}

export function InvoiceDraftTaxPreview({ data, currency, locale }: { data: DraftInvoicePreview; currency: string; locale: Locale }) {
  const amount = (value?: number) => value == null ? '—' : money(value, locale, currency)
  return <section className="tr-wide cb-tax-preview" aria-live="polite">
    <h3>{appText(locale, 'Invoice preview', 'معاينة الفاتورة', 'Aperçu de la facture')}</h3>
    <Facts entries={[
      { label: appText(locale, 'Net amount', 'المبلغ الصافي', 'Montant hors taxes'), value: amount(data.netAmount) },
      { label: appText(locale, 'Tax', 'الضريبة', 'Taxes'), value: amount(data.taxAmount) },
      { label: appText(locale, 'Invoice total', 'إجمالي الفاتورة', 'Total de la facture'), value: amount(data.totalAmount) },
    ]} />
    <InvoiceTaxBreakdown components={data.taxComponents} currency={currency} locale={locale} />
    <details>
      <summary>{appText(locale, 'Review charges and tax', 'مراجعة الرسوم والضريبة', 'Vérifier les frais et les taxes')}</summary>
      <div className="table-wrap cb-table"><table>
        <thead><tr>
          <th scope="col">{appText(locale, 'Charge', 'الرسم', 'Frais')}</th>
          <th scope="col">{appText(locale, 'Net amount', 'المبلغ الصافي', 'Montant hors taxes')}</th>
          <th scope="col">{appText(locale, 'Tax', 'الضريبة', 'Taxes')}</th>
        </tr></thead>
        <tbody>{data.lines.map((line, index) => <tr key={index}>
          <td>{line.description || billingWord(line.chargeCode, locale)}
            {line.orderReference && <small><bdi>{line.orderReference}</bdi></small>}</td>
          <td>{amount(line.net)}</td><td><InvoiceLineTax line={line} currency={currency} locale={locale} /></td>
        </tr>)}</tbody>
      </table></div>
    </details>
  </section>
}
