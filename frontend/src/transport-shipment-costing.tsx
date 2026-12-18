import { useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError, api } from './api'
import { EntryDrawer } from './entry-drawer'
import { body, formattedNumber, label, money, numberOf, optionalText, textOf } from './transport-model'
import type { Locale } from './transport-model'
import { useTransportRead } from './transport-server-register'
import { Block, TextArea, TextField } from './transport-ui'
import './transport-shipment-costing.css'

type CostKind = 'ESTIMATE' | 'ACTUAL'
type Leg = {
  leg: 'INBOUND_ROAD' | 'MAIN' | 'OUTBOUND_ROAD'
  mode: 'ROAD' | 'RAIL' | 'WATER'
  reference: string | null
  tripId: string | null
  estimatedCost: number | null
  actualCost: number | null
}
type MainCost = { amount: number; reference: string; notes: string | null }
type Summary = {
  shipmentReference: string
  currency: string
  legs: Leg[]
  totalEstimatedCost: number | null
  totalActualCost: number | null
  estimatedLegCount: number
  actualLegCount: number
  mainEstimate: MainCost | null
  mainActual: MainCost | null
}

function setCostTitle(kind: CostKind, locale: Locale) {
  return kind === 'ESTIMATE'
    ? label(locale, 'Set main leg estimate', 'ضبط التكلفة المقدرة للمرحلة الرئيسية')
    : label(locale, 'Record main leg actual cost', 'تسجيل التكلفة الفعلية للمرحلة الرئيسية')
}

function legName(leg: Leg, locale: Locale) {
  if (leg.leg === 'INBOUND_ROAD') return label(locale, 'Pickup by truck', 'الاستلام بالشاحنة')
  if (leg.leg === 'OUTBOUND_ROAD') return label(locale, 'Delivery by truck', 'التسليم بالشاحنة')
  return leg.mode === 'RAIL' ? label(locale, 'Rail leg', 'مرحلة النقل بالسكك الحديدية') : label(locale, 'Water leg', 'مرحلة النقل المائي')
}

function CostEditor({ endpoint, summary, kind, locale, onClose, onSaved }: {
  endpoint: string; summary: Summary; kind: CostKind; locale: Locale; onClose: () => void; onSaved: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const saved = kind === 'ESTIMATE' ? summary.mainEstimate : summary.mainActual
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const data = new FormData(event.currentTarget)
    const reference = textOf(data, 'reference')
    if (!reference) {
      setError(l('Enter a cost reference.', 'أدخل مرجع التكلفة.'))
      return
    }
    setBusy(true)
    setError('')
    try {
      await api<Summary>(`${endpoint}/main/${kind}`, body('PUT', { amount: numberOf(data, 'amount'), reference, notes: optionalText(data, 'notes') }))
      onSaved()
    } catch (failure) {
      setError(failure instanceof ApiError && failure.code === 'MAIN_LEG_COST_LOCKED'
        ? l('The actual main leg cost is locked by a linked settlement. Review the settlement with Finance.',
          'ترتبط التكلفة الفعلية للمرحلة الرئيسية بتسوية مقفلة. راجع التسوية مع الإدارة المالية.')
        : failure instanceof ApiError && failure.status === 403
        ? l('Your role cannot change this cost.', 'لا يسمح دورك بتغيير هذه التكلفة.')
        : l('Could not save the main leg cost. Check the amount and reference, then try again.', 'تعذّر حفظ تكلفة المرحلة الرئيسية. تحقق من المبلغ والمرجع ثم أعد المحاولة.'))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={setCostTitle(kind, locale)} description={summary.shipmentReference} className="shipment-cost-editor" busy={busy} onClose={onClose}>
    <form onSubmit={submit}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Main leg cost details', 'تفاصيل تكلفة المرحلة الرئيسية')}</legend>
        <TextField title={`${l('Amount', 'المبلغ')} (${summary.currency})`} name="amount" type="number" min="0" max="99999999999999.99"
          step="0.01" required defaultValue={saved?.amount} />
        <TextField title={l('Cost reference', 'مرجع التكلفة')} name="reference" required maxLength={240} defaultValue={saved?.reference} />
        <TextArea title={l('Notes', 'الملاحظات')} name="notes" maxLength={2000} defaultValue={saved?.notes ?? undefined} />
      </fieldset>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{l('Save cost', 'حفظ التكلفة')}</button>
      </div>
    </form>
  </EntryDrawer>
}

export function ShipmentCosting({ endpoint, locale, revision, canEditEstimate, canEditActual, onOpenTripCosting }: {
  endpoint: string; locale: Locale; revision: number; canEditEstimate: boolean; canEditActual: boolean
  onOpenTripCosting?: (tripId: string) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [attempt, setAttempt] = useState(0)
  const [editing, setEditing] = useState<CostKind>()
  const [saved, setSaved] = useState(false)
  const refresh = () => setAttempt(value => value + 1)
  const { data, failure, loading } = useTransportRead<Summary>(endpoint, revision + attempt)
  if (failure instanceof ApiError && failure.status === 403) return null

  const amount = (value: number | null, marker: string) => <bdi data-cost-amount={marker} data-value={value ?? undefined}>
    {money(value, locale, data?.currency ?? '')}
  </bdi>
  const counting = (count: number) => `${formattedNumber(count, locale)} / ${formattedNumber(data?.legs.length, locale)}`

  return <Block title={l('Shipment costing', 'تكاليف الشحنة')} className="tr-shipment-costing" actions={data && <>
    {canEditEstimate && <button className="secondary" type="button" data-shipment-cost-action="ESTIMATE" disabled={loading}
      onClick={() => { setSaved(false); setEditing('ESTIMATE') }}>{setCostTitle('ESTIMATE', locale)}</button>}
    {canEditActual && <button className="secondary" type="button" data-shipment-cost-action="ACTUAL" disabled={loading}
      onClick={() => { setSaved(false); setEditing('ACTUAL') }}>{setCostTitle('ACTUAL', locale)}</button>}
  </>}>
    {loading && <p className="tr-note" role="status">{l('Loading shipment costs…', 'جارٍ تحميل تكاليف الشحنة…')}</p>}
    {!!failure && <div className="tr-feedback">
      <p className="tr-error" role="alert">{l('Could not load the shipment costs.', 'تعذّر تحميل تكاليف الشحنة.')}</p>
      <button type="button" className="small-button" onClick={refresh}>{l('Retry', 'إعادة المحاولة')}</button>
    </div>}
    {saved && !loading && data && <p className="tr-success" role="status">{l('Main leg cost saved.', 'تم حفظ تكلفة المرحلة الرئيسية.')}</p>}
    {data && <div className="tr-shipment-cost-table" data-shipment-costs={data.shipmentReference}>
      <table>
        <thead><tr>
          <th scope="col">{l('Leg / reference', 'مرحلة النقل / المرجع')}</th>
          <th scope="col">{l('Estimated cost', 'التكلفة المقدرة')}</th>
          <th scope="col">{l('Actual cost', 'التكلفة الفعلية')}</th>
        </tr></thead>
        <tbody>{data.legs.map(leg => <tr key={leg.leg} data-shipment-cost-leg={leg.leg}>
          <th scope="row">
            {legName(leg, locale)}
            {leg.reference && <small className="tr-secondary"><bdi>{leg.reference}</bdi></small>}
            {leg.tripId && onOpenTripCosting && <button className="small-button" type="button"
              onClick={() => { if (leg.tripId) onOpenTripCosting(leg.tripId) }}>{l('Open cost ledger', 'فتح سجل التكاليف')}</button>}
          </th>
          <td>{amount(leg.estimatedCost, 'estimate')}
            {leg.leg === 'MAIN' && data.mainEstimate && <small className="tr-secondary"><bdi>{data.mainEstimate.reference}</bdi></small>}
          </td>
          <td>{amount(leg.actualCost, 'actual')}
            {leg.leg === 'MAIN' && data.mainActual && <small className="tr-secondary"><bdi>{data.mainActual.reference}</bdi></small>}
          </td>
        </tr>)}</tbody>
        <tfoot><tr>
          <th scope="row">{l('Shipment total', 'إجمالي الشحنة')}</th>
          <td>{amount(data.totalEstimatedCost, 'total-estimate')}
            <small className="tr-secondary">{l('Legs costed', 'المراحل المحتسبة')} · <bdi>{counting(data.estimatedLegCount)}</bdi></small>
          </td>
          <td>{amount(data.totalActualCost, 'total-actual')}
            <small className="tr-secondary">{l('Legs costed', 'المراحل المحتسبة')} · <bdi>{counting(data.actualLegCount)}</bdi></small>
          </td>
        </tr></tfoot>
      </table>
      <p className="tr-secondary">{l('Road costs come from the trip ledger. Totals include costs currently recorded for each leg.',
        'تأتي تكاليف النقل البري من سجل الرحلة. تشمل الإجماليات التكاليف المسجلة حالياً لكل مرحلة.')}</p>
    </div>}
    {data && editing && <CostEditor endpoint={endpoint} summary={data} kind={editing} locale={locale} onClose={() => setEditing(undefined)}
      onSaved={() => { setEditing(undefined); setSaved(true); refresh() }} />}
  </Block>
}
