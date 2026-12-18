import { useState } from 'react'
import { billingWord } from './commercial-billing-model'
import { WorkspaceRegister } from './commercial-register'
import { Amount, commercialDate, type CostFocus } from './commercial-shared'
import { EntryDrawer } from './entry-drawer'
import { GridTable } from './grid-table'
import { formatLocale, formattedNumber, label, type Locale } from './transport-model'
import { Empty, Facts, TextField } from './transport-ui'

type ShipmentLeg = {
  leg: 'INBOUND_ROAD' | 'MAIN' | 'OUTBOUND_ROAD'
  mode: 'ROAD' | 'RAIL' | 'WATER'
  reference: string | null
  tripId: string | null
  estimatedCost: number | null
  actualCost: number | null
}

type ShipmentProfitabilityRow = {
  orderId: string
  shipmentReference: string
  customer: string
  mode: 'RAIL' | 'WATER'
  serviceOn: string
  invoiceId: string | null
  invoiceReference: string | null
  invoiceStatus: 'DRAFT' | 'APPROVED' | 'ISSUED' | null
  projectedRevenue: number | null
  issuedRevenue: number | null
  estimatedCost: number | null
  actualCost: number | null
  estimatedLegCount: number
  actualLegCount: number
  projectedProfit: number | null
  projectedMarginPercent: number | null
  issuedProfit: number | null
  issuedMarginPercent: number | null
  legs: ShipmentLeg[]
}

export type ShipmentProfitabilityReport = {
  currency: string
  from: string
  to: string
  rows: ShipmentProfitabilityRow[]
  hasMore: boolean
}

type Actions = {
  onCosting: (focus: CostFocus) => void
  onBilling: (id?: string, orderId?: string) => void
  onTracking?: (orderId: string) => void
}

export function ShipmentProfitabilityRegister({ report, locale, onCosting, onBilling, onTracking }: Actions & {
  report: ShipmentProfitabilityReport
  locale: Locale
}) {
  const [search, setSearch] = useState('')
  const [selectedId, setSelectedId] = useState<string>()
  const l = (en: string, ar: string) => label(locale, en, ar)
  const query = search.trim().toLocaleLowerCase()
  const rows = report.rows.filter(row => [row.shipmentReference, row.customer, row.invoiceReference].some(value => value?.toLocaleLowerCase().includes(query)))
  const selected = report.rows.find(row => row.orderId === selectedId)
  const money = (value: number | null, marker: string, signed = false) => <bdi data-shipment-profit-value={marker} data-value={value ?? undefined}>
    {value == null ? '—' : <Amount value={value} currency={report.currency} locale={locale} signed={signed} />}
  </bdi>
  const percent = (value: number | null, marker: string) => <bdi data-shipment-profit-value={marker} data-value={value ?? undefined}>
    {value == null ? '—' : new Intl.NumberFormat(formatLocale(locale), { style: 'percent', maximumFractionDigits: 2 }).format(value / 100)}
  </bdi>
  const costCount = (value: number, count: number) => `${formattedNumber(value, locale)} / ${formattedNumber(count, locale)}`
  const transportMode = (value: ShipmentProfitabilityRow['mode']) => value === 'RAIL'
    ? l('Rail', 'السكك الحديدية') : l('Water', 'النقل المائي')
  const issued = l('Issued', 'من الإيراد الصادر')
  const projected = l('Projected', 'متوقعة')

  return <div className="tr-stack" data-shipment-profitability>
    <WorkspaceRegister title={l('Shipment profitability', 'ربحية الشحنات')}
      text={l('Figures use invoice amounts before tax. Draft and approved invoices show projected contribution. Issued credit notes reduce issued revenue.',
        'تعتمد الأرقام على مبالغ الفواتير قبل الضريبة. تعرض الفواتير المسودة والمعتمدة المساهمة المتوقعة. تُخصم الإشعارات الدائنة الصادرة من الإيراد الصادر.')}
      actions={report.rows.length > 0 && <TextField title={l('Find a shipment, customer or invoice', 'البحث عن شحنة أو عميل أو فاتورة')}
        type="search" value={search} onChange={event => setSearch(event.target.value)} />}>
      {report.hasMore && <p className="tr-note">{l('Only the most recent shipments are listed. Narrow the date range to review earlier shipments.',
        'تُعرض أحدث الشحنات فقط. قلّل نطاق التاريخ لمراجعة الشحنات الأقدم.')}</p>}
      {rows.length ? <div className="table-scroll"><GridTable gridId="shipment-profitability">
        <thead><tr>
          <th scope="col">{l('Shipment / customer', 'الشحنة / العميل')}</th>
          <th scope="col">{l('Service date', 'تاريخ الخدمة')}</th>
          <th scope="col">{l('Customer invoice', 'فاتورة العميل')}</th>
          <th scope="col">{l('Issued net', 'صافي الإيراد الصادر')}</th>
          <th scope="col">{l('Projected net', 'الصافي المتوقع')}</th>
          <th scope="col">{l('Actual cost', 'التكلفة الفعلية')}</th>
          <th scope="col">{l('Contribution', 'المساهمة')}</th>
          <th scope="col">{l('Margin', 'الهامش')}</th>
        </tr></thead>
        <tbody>{rows.map(row => <tr key={row.orderId} data-shipment-profit-row={row.shipmentReference}
          data-shipment-invoice-status={row.invoiceStatus ?? undefined}>
          <td><button type="button" className="text-button" data-open-shipment-profit aria-haspopup="dialog"
            onClick={() => setSelectedId(row.orderId)}><bdi>{row.shipmentReference}</bdi></button>
          <small className="commercial-cell-secondary"><bdi>{row.customer}</bdi> · {transportMode(row.mode)}</small></td>
          <td data-grid-value={row.serviceOn}>{commercialDate(row.serviceOn, locale)}</td>
          <td>{row.invoiceStatus ? <>
            <bdi>{row.invoiceReference}</bdi>
            <small className="commercial-cell-secondary">{billingWord(row.invoiceStatus, locale)}</small>
          </> : l('No invoice', 'لا توجد فاتورة')}</td>
          <td data-grid-value={row.issuedRevenue ?? undefined}>{money(row.issuedRevenue, 'issued-revenue')}</td>
          <td data-grid-value={row.projectedRevenue ?? undefined}>{money(row.projectedRevenue, 'projected-revenue')}</td>
          <td data-grid-value={row.actualCost ?? undefined}>{money(row.actualCost, 'actual-cost')}
            {row.actualLegCount < row.legs.length && <small className="commercial-cell-secondary">
              {l('Legs costed', 'المراحل المحتسبة')} · <bdi>{costCount(row.actualLegCount, row.legs.length)}</bdi>
            </small>}</td>
          <td data-grid-value={row.issuedProfit ?? row.projectedProfit ?? undefined}>
            {row.issuedRevenue != null && <div>{money(row.issuedProfit, 'issued-profit', true)} <small>{issued}</small></div>}
            {row.projectedRevenue != null && <div>{money(row.projectedProfit, 'projected-profit', true)} <small>{projected}</small></div>}
            {row.issuedRevenue == null && row.projectedRevenue == null && '—'}</td>
          <td data-grid-value={row.issuedMarginPercent ?? row.projectedMarginPercent ?? undefined}>
            {row.issuedRevenue != null && <div>{percent(row.issuedMarginPercent, 'issued-margin')} <small>{issued}</small></div>}
            {row.projectedRevenue != null && <div>{percent(row.projectedMarginPercent, 'projected-margin')} <small>{projected}</small></div>}
            {row.issuedRevenue == null && row.projectedRevenue == null && '—'}</td>
        </tr>)}</tbody>
      </GridTable></div> : <Empty locale={locale}>{query
        ? l('No shipments match this search.', 'لا توجد شحنات تطابق البحث.')
        : l('No rail or water shipments in this period.', 'لا توجد شحنات بالسكك الحديدية أو النقل المائي في هذه الفترة.')}</Empty>}
    </WorkspaceRegister>
    {selected && <EntryDrawer title={l('Shipment profitability', 'ربحية الشحنة')} description={selected.shipmentReference}
      wide onClose={() => setSelectedId(undefined)}>
      <div className="tr-stack" data-shipment-profit-breakdown={selected.shipmentReference}>
        <div className="tr-actions">
          {selected.invoiceId && <button type="button" className="secondary" onClick={() => onBilling(selected.invoiceId ?? undefined, selected.orderId)}>
            {l('Open customer invoice', 'فتح فاتورة العميل')}
          </button>}
          {onTracking && <button type="button" className="secondary" onClick={() => onTracking(selected.orderId)}>
            {l('Open tracking & POD', 'فتح التتبع وإثبات التسليم')}
          </button>}
        </div>
        <Facts entries={[
          { label: l('Customer', 'العميل'), value: <bdi>{selected.customer}</bdi> },
          { label: l('Service date', 'تاريخ الخدمة'), value: commercialDate(selected.serviceOn, locale) },
          { label: l('Issued net revenue', 'صافي الإيراد الصادر'), value: money(selected.issuedRevenue, 'issued-revenue') },
          { label: l('Projected net revenue', 'صافي الإيراد المتوقع'), value: money(selected.projectedRevenue, 'projected-revenue') },
          ...(selected.issuedRevenue == null ? [] : [
            { label: l('Issued contribution', 'المساهمة من الإيراد الصادر'), value: money(selected.issuedProfit, 'issued-profit', true) },
            { label: l('Issued margin', 'الهامش من الإيراد الصادر'), value: percent(selected.issuedMarginPercent, 'issued-margin') },
          ]),
          ...(selected.projectedRevenue == null ? [] : [
            { label: l('Projected contribution', 'المساهمة المتوقعة'), value: money(selected.projectedProfit, 'projected-profit', true) },
            { label: l('Projected margin', 'الهامش المتوقع'), value: percent(selected.projectedMarginPercent, 'projected-margin') },
          ]),
        ]} />
        {selected.actualLegCount < selected.legs.length && <p className="tr-note">{l('Contribution and margin become available once all three leg costs are recorded.',
          'تظهر المساهمة والهامش بعد تسجيل تكاليف المراحل الثلاث.')}</p>}
        <p className="tr-note">{l('Road costs come from the trip ledgers. The rail or water leg contributes its recorded cost once, regardless of settlement status.',
          'تأتي تكاليف النقل البري من سجلات الرحلات. تُحتسب التكلفة المسجلة لمرحلة النقل بالسكك الحديدية أو النقل المائي مرة واحدة بصرف النظر عن حالة التسوية.')}</p>
        <div className="table-scroll"><table aria-label={l('Costs by leg', 'التكاليف حسب المرحلة')}>
          <thead><tr>
            <th scope="col">{l('Leg / reference', 'مرحلة النقل / المرجع')}</th>
            <th scope="col">{l('Estimated cost', 'التكلفة المقدرة')}</th>
            <th scope="col">{l('Actual cost', 'التكلفة الفعلية')}</th>
          </tr></thead>
          <tbody>{selected.legs.map(leg => {
            const name = leg.leg === 'MAIN' ? transportMode(selected.mode) : leg.leg === 'INBOUND_ROAD'
              ? l('Pickup by truck', 'الاستلام بالشاحنة') : l('Delivery by truck', 'التسليم بالشاحنة')
            const details = leg.tripId && leg.reference
              ? <button type="button" className="text-button" onClick={() => onCosting({ tripId: leg.tripId ?? undefined })}><bdi>{leg.reference}</bdi></button>
              : <bdi>{leg.reference}</bdi>
            return <tr key={leg.leg} data-shipment-profit-leg={leg.leg}>
              <td>{name}{leg.reference && <small className="commercial-cell-secondary">{details}</small>}</td>
              <td>{money(leg.estimatedCost, 'leg-estimated-cost')}</td>
              <td>{money(leg.actualCost, 'leg-actual-cost')}</td>
            </tr>
          })}</tbody>
          <tfoot><tr>
            <th scope="row">{l('Shipment total', 'إجمالي الشحنة')}</th>
            <td>{money(selected.estimatedCost, 'estimated-cost')}
              <small className="commercial-cell-secondary">{l('Legs costed', 'المراحل المحتسبة')} · <bdi>{costCount(selected.estimatedLegCount, selected.legs.length)}</bdi></small></td>
            <td>{money(selected.actualCost, 'actual-cost')}
              <small className="commercial-cell-secondary">{l('Legs costed', 'المراحل المحتسبة')} · <bdi>{costCount(selected.actualLegCount, selected.legs.length)}</bdi></small></td>
          </tr></tfoot>
        </table></div>
      </div>
    </EntryDrawer>}
  </div>
}
