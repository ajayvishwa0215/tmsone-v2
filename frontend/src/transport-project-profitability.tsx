import { useEffect, useState } from 'react'
import { api } from './api'
import { billingWord } from './commercial-billing-model'
import { costCategoryLabel, costSourceLabel } from './commercial-costing'
import { Amount, commercialDate } from './commercial-shared'
import { GridTable } from './grid-table'
import { documentLocale, errorText, label } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Metrics } from './transport-ui'

export type ProjectFinanceLinks = {
  canExport: boolean
  openInvoice?: (id: string) => void
  openSettlement?: (id: string) => void
  openCosts?: (tripId: string) => void
}

type Invoice = {
  id: string; reference: string; documentType: string; status: string; currency: string
  invoiceDate: string; projectNetAmount: number; totalAmount: number; orderReferences: string[]
}
type DriverSettlement = {
  id: string; reference: string; status: string; currency: string; serviceOn: string
  tripId: string; tripReference: string; payeeName: string; netAmount: number; paymentReference: string | null
}
type PostedCost = {
  sourceId: string; sourceType: string; reference: string | null; tripId: string; tripReference: string
  category: string; incurredOn: string; amount: number; tripAmount: number
}
type Profitability = {
  currency: string
  totals: { issuedRevenue: number; postedCost: number; contribution: number; marginPercent: number | null }
  invoices: Invoice[]; settlements: DriverSettlement[]; costs: PostedCost[]
}

export function ProjectProfitability({ url, locale, links }: { url: string; locale: Locale; links: ProjectFinanceLinks }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [report, setReport] = useState<Profitability>()
  const [failure, setFailure] = useState('')
  const [revision, setRevision] = useState(0)
  const refresh = () => setRevision(value => value + 1)

  useEffect(() => {
    const abort = new AbortController()
    setFailure('')
    setReport(undefined)
    api<Profitability>(url, { signal: abort.signal })
      .then(result => { if (!abort.signal.aborted) setReport(result) })
      .catch(error => { if (!abort.signal.aborted) setFailure(errorText(error, locale)) })
    return () => abort.abort()
  }, [url, locale, revision])

  const refreshButton = <button type="button" className="small-button" onClick={refresh} disabled={!report && !failure}>
    {l('Refresh P&L', 'تحديث الربح والخسارة')}
  </button>
  const title = l('Project profit and loss', 'أرباح وخسائر المشروع')
  if (!report) return <Block title={title} actions={refreshButton}>
    {failure ? <p role="alert" className="tr-error">{failure}</p>
      : <p role="status">{l('Loading project finances…', 'جارٍ تحميل بيانات المشروع المالية…')}</p>}
  </Block>

  const { currency, totals, invoices, settlements, costs } = report
  const amount = (value: number, code = currency, signed = false) => <Amount value={value} currency={code} locale={locale} signed={signed} />
  const percent = totals.marginPercent == null ? '—' : new Intl.NumberFormat(locale, {
    style: 'percent', maximumFractionDigits: 2,
  }).format(totals.marginPercent / 100)
  const reference = (text: string, open?: () => void) => open
    ? <button type="button" className="text-button" onClick={open}><bdi>{text}</bdi></button>
    : <bdi>{text}</bdi>
  const status = (value: string) => <span className="tr-status" data-status={value}>{billingWord(value, locale)}</span>

  return <div className="project-details" data-project-pnl="">
    <Block title={title} actions={<>
      {refreshButton}
      {links.canExport && <>
        <a className="secondary" href={url + '/export.pdf?locale=' + documentLocale(locale)}>{l('Export PDF', 'تصدير PDF')}</a>
        <a className="secondary" href={url + '/export.xlsx?locale=' + documentLocale(locale)}>{l('Export Excel', 'تصدير Excel')}</a>
      </>}
    </>} text={l(
      'Issued net revenue includes credit notes and excludes tax. Posted costs use current trip allocations, including the project’s share of shared trips.',
      'يشمل صافي الإيراد الصادر الإشعارات الدائنة ويستبعد الضريبة. تعتمد التكاليف المسجلة على التوزيع الحالي للرحلات، بما فيه حصة المشروع من الرحلات المشتركة.',
    )}>
      <Metrics entries={[
        { label: l('Issued net revenue', 'صافي الإيراد الصادر'), value: <span data-pnl-metric="issuedRevenue">{amount(totals.issuedRevenue)}</span> },
        { label: l('Posted costs', 'التكاليف المسجلة'), value: <span data-pnl-metric="postedCost">{amount(totals.postedCost)}</span> },
        { label: l('Contribution', 'المساهمة'), value: <span data-pnl-metric="contribution">{amount(totals.contribution, currency, true)}</span> },
        { label: l('Margin', 'الهامش'), value: <span data-pnl-metric="marginPercent">{percent}</span> },
      ]} />
    </Block>

    <Block title={l('Linked invoices and credit notes', 'الفواتير والإشعارات الدائنة المرتبطة')}>
      {invoices.length ? <div className="table-scroll"><GridTable gridId="pnl-invoices" pagination data-pnl-table="invoices"><thead><tr>
        <th scope="col">{l('Document', 'المستند')}</th><th scope="col">{l('Project orders', 'طلبات المشروع')}</th>
        <th scope="col">{l('Document date', 'تاريخ المستند')}</th><th scope="col">{l('Status', 'الحالة')}</th>
        <th scope="col">{l('Project net', 'صافي حصة المشروع')}</th><th scope="col">{l('Document total', 'إجمالي المستند')}</th>
      </tr></thead><tbody>{invoices.map(invoice => <tr key={invoice.id}>
        <td>{reference(invoice.reference, links.openInvoice?.bind(null, invoice.id))}
          <small className="tr-secondary">{billingWord(invoice.documentType, locale)}</small></td>
        <td><bdi>{invoice.orderReferences.join(' · ') || '—'}</bdi></td>
        <td data-grid-value={invoice.invoiceDate}>{commercialDate(invoice.invoiceDate, locale)}</td>
        <td>{status(invoice.status)}</td>
        <td data-grid-value={invoice.projectNetAmount}>{amount(invoice.projectNetAmount, invoice.currency)}</td>
        <td data-grid-value={invoice.totalAmount}>{amount(invoice.totalAmount, invoice.currency)}</td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{l('No linked invoices or credit notes.', 'لا توجد فواتير أو إشعارات دائنة مرتبطة.')}</Empty>}
    </Block>

    <Block title={l('Driver settlements', 'تسويات السائقين')} text={l(
      'Amounts are shown for the whole settlement. Its posted project share appears in the costs table.',
      'المبالغ المعروضة تخص التسوية كاملة، وتظهر حصة المشروع المسجلة في جدول التكاليف.',
    )}>
      {settlements.length ? <div className="table-scroll"><GridTable gridId="pnl-settlements" pagination data-pnl-table="settlements"><thead><tr>
        <th scope="col">{l('Settlement', 'التسوية')}</th><th scope="col">{l('Trip', 'الرحلة')}</th>
        <th scope="col">{l('Driver', 'السائق')}</th><th scope="col">{l('Service date', 'تاريخ الخدمة')}</th>
        <th scope="col">{l('Status', 'الحالة')}</th><th scope="col">{l('Net payable', 'صافي المستحق')}</th>
        <th scope="col">{l('Payment reference', 'مرجع السداد')}</th>
      </tr></thead><tbody>{settlements.map(settlement => <tr key={settlement.id}>
        <td>{reference(settlement.reference, links.openSettlement?.bind(null, settlement.id))}</td>
        <td><bdi>{settlement.tripReference}</bdi></td><td>{settlement.payeeName}</td>
        <td data-grid-value={settlement.serviceOn}>{commercialDate(settlement.serviceOn, locale)}</td>
        <td>{status(settlement.status)}</td><td data-grid-value={settlement.netAmount}>{amount(settlement.netAmount, settlement.currency)}</td>
        <td><bdi>{settlement.paymentReference ?? '—'}</bdi></td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{l('No linked driver settlements.', 'لا توجد تسويات سائقين مرتبطة.')}</Empty>}
    </Block>

    <Block title={l('Posted costs', 'التكاليف المسجلة')} text={l(
      'This view excludes estimates and costs allocated only to vehicles.',
      'يستبعد هذا العرض التقديرات والتكاليف الموزعة على المركبات فقط.',
    )}>
      {costs.length ? <div className="table-scroll"><GridTable gridId="pnl-costs" pagination data-pnl-table="costs"><thead><tr>
        <th scope="col">{l('Source reference', 'مرجع المصدر')}</th><th scope="col">{l('Cost category', 'فئة التكلفة')}</th>
        <th scope="col">{l('Trip', 'الرحلة')}</th><th scope="col">{l('Incurred date', 'تاريخ التكلفة')}</th>
        <th scope="col">{l('Project share', 'حصة المشروع')}</th>
      </tr></thead><tbody>{costs.map(cost => <tr key={[cost.tripId, cost.sourceType, cost.sourceId, cost.category].join('/')}>
        <td><bdi>{cost.reference ?? '—'}</bdi><small className="tr-secondary">{costSourceLabel(cost.sourceType, locale)}</small></td>
        <td>{costCategoryLabel(cost.category, locale)}</td>
        <td>{reference(cost.tripReference, links.openCosts?.bind(null, cost.tripId))}</td>
        <td data-grid-value={cost.incurredOn}>{commercialDate(cost.incurredOn, locale)}</td>
        <td data-grid-value={cost.amount}>{amount(cost.amount)}
          {cost.amount !== cost.tripAmount && <small className="tr-secondary">{l('Trip allocation', 'مخصص الرحلة')} · {amount(cost.tripAmount)}</small>}</td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{l('No costs posted to this project’s trips.', 'لا توجد تكاليف مسجلة لرحلات المشروع.')}</Empty>}
    </Block>
  </div>
}
