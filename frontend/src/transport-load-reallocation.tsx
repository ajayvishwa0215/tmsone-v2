import { GridTable } from './grid-table'
import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { body, choiceLabel, displayTime, equipmentOptions, errorText, formattedNumber, label, optionalNumber, optionalText } from './transport-model'
import type { Load, Locale, Order, Resource } from './transport-model'
import { Empty, Facts, SelectField, Status, TextField, choices, resources } from './transport-ui'
import './transport-load-reallocation.css'

type Destination = 'QUEUE' | 'NEW_LOAD' | 'EXISTING_LOAD'
type LoadCard = {
  id: string | null; reference: string | null; status: string; equipment: string | null; orders: number
  weightTonnes: number; pallets: number; capacityTonnes: number | null; capacityPallets: number | null
  firstPickup: string | null; lastPickup: string | null; firstDeliveryDeadline: string | null; ordersWithoutDeadline: number
}
type Evidence = {
  destination: Destination; orders: { id: string; reference: string; customerReference: string | null }[]
  sourceBefore: LoadCard; sourceAfter: LoadCard; targetBefore: LoadCard | null; targetAfter: LoadCard | null
}
type Preview = Evidence & { previewToken: string }
type Receipt = { id: string; sourceLoadId: string; targetLoadId: string | null; appliedAt: string; evidence: Evidence }
type Plan = {
  orderIds: string[]; destination: Destination; targetLoadId: string | null; vehicleId: string | null
  equipment: string | null; name: string | null; capacityTonnes: number | null
}

function destinationLabel(destination: Destination, locale: Locale) {
  return {
    QUEUE: label(locale, 'Return to planning queue', 'إعادة إلى قائمة التخطيط'),
    NEW_LOAD: label(locale, 'Move to a new load', 'نقل إلى حمولة جديدة'),
    EXISTING_LOAD: label(locale, 'Move to an existing load', 'نقل إلى حمولة موجودة'),
  }[destination]
}

function failureText(error: unknown, locale: Locale) {
  if (locale !== 'ar' || !(error instanceof ApiError)) return errorText(error, locale)
  const local: Record<string,string> = {
    'This reallocation request has already been used': 'تم استخدام طلب إعادة التخصيص من قبل.',
    'The load or its resources changed. Preview the move again.': 'تغيّرت الحمولة أو مواردها. عاين عملية النقل مرة أخرى.',
    'One or more selected orders are no longer on this load': 'أحد الطلبات المحددة أو أكثر لم يعد ضمن هذه الحمولة.',
    'Choose a different destination load': 'اختر حمولة وجهة مختلفة.',
    'Only an unassigned planned load can be reallocated': 'يمكن إعادة تخصيص حمولة مخططة غير مرتبطة برحلة فقط.',
    'Load membership changed. Refresh before reallocating these orders.': 'تغيّرت الطلبات المرتبطة بالحمولة. حدّث البيانات قبل إعادة تخصيصها.',
    'Combined order weight exceeds destination load capacity': 'يتجاوز الوزن الإجمالي للطلبات سعة حمولة الوجهة.',
    'Selected orders exceed pallet capacity': 'تتجاوز الطلبات المحددة سعة المنصات.',
    'Destination vehicle is unavailable': 'مركبة الوجهة غير متاحة.',
    'Selected orders require different equipment types': 'تتطلب الطلبات المحددة أنواعاً مختلفة من المعدات.',
    'Selected equipment does not match the orders': 'المعدات المحددة لا تطابق متطلبات الطلبات.',
    'The selected vehicle is incompatible with this equipment requirement': 'المركبة المحددة لا تتوافق مع المعدات المطلوبة.',
    'A destination load can contain up to 100 orders': 'يمكن أن تضم حمولة الوجهة حتى ١٠٠ طلب.',
    'Load was not found in this branch': 'لم يتم العثور على الحمولة في هذا الفرع.',
  }
  return local[error.message] ?? 'تعذرت إعادة التخصيص. تحقق من التفاصيل والصلاحيات وحاول مرة أخرى.'
}

function Impact({ evidence, locale }: { evidence: Evidence; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const n = (value: number | null) => formattedNumber(value, locale)
  const sections = [
    { key: 'source-before', title: l('Source before', 'المصدر قبل النقل'), card: evidence.sourceBefore },
    { key: 'source-after', title: l('Source after', 'المصدر بعد النقل'), card: evidence.sourceAfter },
    ...(evidence.targetBefore ? [{ key: 'target-before', title: l('Destination before','الوجهة قبل النقل'), card: evidence.targetBefore }] : []),
    ...(evidence.targetAfter ? [{ key: 'target-after', title: l('Destination after','الوجهة بعد النقل'), card: evidence.targetAfter }] : []),
  ]
  return <div className="load-reallocation-preview">
    <h3>{l('Reallocation impact', 'أثر إعادة التخصيص')}</h3>
    <p className="tr-note">{destinationLabel(evidence.destination,locale)} · {evidence.orders.map(order=><bdi key={order.id} className="load-reallocation-reference">{order.reference}</bdi>)}</p>
    <div className="load-reallocation-summary">{sections.map(({ key, title, card }) => {
      const timingReview = card.lastPickup && card.firstDeliveryDeadline && card.lastPickup > card.firstDeliveryDeadline
      return <section className="tr-inset" data-reallocation-card={key} key={key}>
        <h4>{title} {card.reference && <bdi>· {card.reference}</bdi>}</h4>
        <Facts entries={[
          { label: l('Status','الحالة'), value: <Status value={card.status} locale={locale}/> },
          { label: l('Orders','الطلبات'), value: n(card.orders) },
          { label: l('Weight / capacity (t)','الوزن / السعة (طن)'), value: n(card.weightTonnes)+' / '+n(card.capacityTonnes) },
          { label: l('Pallets / capacity','المنصات / السعة'), value: n(card.pallets)+' / '+n(card.capacityPallets) },
          { label: l('Equipment','المعدات'), value: choiceLabel(equipmentOptions,card.equipment,locale) },
          { label: l('Earliest pickup','أول موعد استلام'), value: displayTime(card.firstPickup,locale) },
          { label: l('Latest pickup','آخر موعد استلام'), value: displayTime(card.lastPickup,locale) },
          { label: l('Earliest delivery deadline','أول موعد نهائي للتسليم'), value: displayTime(card.firstDeliveryDeadline,locale) },
        ]}/>
        {card.ordersWithoutDeadline > 0 && <p className="tr-note">
          {l(`${n(card.ordersWithoutDeadline)} orders have no recorded delivery deadline.`,`عدد الطلبات التي ليس لها موعد تسليم نهائي مسجل هو ${n(card.ordersWithoutDeadline)}.`)}
        </p>}
        {timingReview && <p className="tr-note" role="status">{l('Review stop sequencing. The latest pickup follows the earliest delivery deadline.',
          'راجع ترتيب المحطات. يقع آخر موعد للاستلام بعد أول موعد نهائي للتسليم.')}</p>}
      </section>
    })}</div>
    <p className="tr-note">{l('Recorded appointments stay with each order. Use route planning to confirm travel and stop timing for the resulting loads.',
      'تبقى المواعيد المسجلة مع كل طلب. استخدم تخطيط المسار للتحقق من وقت السفر والمحطات للحمولات الناتجة.')}</p>
  </div>
}

export function LoadReallocationDrawer({ base, source, orders, candidates, vehicles, canCreate, locale, onClose, onApplied }: {
  base: string; source: Load; orders: Order[]; candidates: Load[]; vehicles: Resource[]; canCreate: boolean; locale: Locale
  onClose: () => void; onApplied: (receipt: Receipt) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [selected, setSelected] = useState<string[]>([])
  const [destination, setDestination] = useState<Destination>('QUEUE')
  const [checked, setChecked] = useState<{ preview: Preview; plan: Plan; requestId: string }>()
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const impact = useRef<HTMLDivElement>(null)
  const available = orders.filter(order => source.orderIds.includes(order.id) && order.loadId===source.id && !order.tripId)
  const endpoint = `${base}/loads/${source.id}/reallocation`
  const equipmentNeeded = new Set(available.filter(order=>selected.includes(order.id)).map(order=>order.equipment).filter(value=>value!=='ANY'))
  const vehicleOptions = vehicles.filter(vehicle=>vehicle.availability==='AVAILABLE' &&
    (!vehicle.equipment || vehicle.equipment==='ANY' || !equipmentNeeded.size || equipmentNeeded.has(vehicle.equipment)))

  function invalidate() {
    setChecked(undefined)
    setError('')
  }

  async function review(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || !selected.length) return
    const data = new FormData(event.currentTarget)
    const plan:Plan = { orderIds:selected, destination, targetLoadId:optionalText(data,'targetLoadId'),
      vehicleId:optionalText(data,'vehicleId'), equipment:optionalText(data,'equipment'),
      name:optionalText(data,'name'), capacityTonnes:optionalNumber(data,'capacityTonnes') }
    invalidate()
    setBusy(true)
    try {
      const preview=await api<Preview>(endpoint+'/preview',body('POST',plan))
      setChecked({ preview, plan, requestId:crypto.randomUUID() })
    } catch (failure) {
      setError(failureText(failure,locale))
    } finally {
      setBusy(false)
    }
  }

  useEffect(() => {
    if (checked) impact.current?.focus()
  }, [checked])

  async function apply() {
    if (!checked || busy) return
    setBusy(true)
    setError('')
    try {
      const receipt=await api<Receipt>(endpoint+'/apply',body('POST',{
        plan:checked.plan, previewToken:checked.preview.previewToken, requestId:checked.requestId,
      }))
      onApplied(receipt)
    } catch (failure) {
      if (failure instanceof ApiError && [400,404,409].includes(failure.status)) setChecked(undefined)
      setError(failureText(failure,locale))
      setBusy(false)
    }
  }

  return <EntryDrawer wide busy={busy} onClose={onClose} title={l('Reallocate orders','إعادة تخصيص الطلبات')+' · '+source.reference}
    description={l('Select the orders to move, then review the updated loads before confirming.','حدد الطلبات المراد نقلها، ثم راجع الحمولات المحدّثة قبل التأكيد.')}>
    <form className="load-reallocation tr-stack" onSubmit={review} onChange={invalidate}>
      <fieldset className="tr-grid" disabled={busy}>
        <legend>{l('Destination','الوجهة')}</legend>
        <SelectField title={l('Move selected orders to','نقل الطلبات المحددة إلى')} name="destination" value={destination}
          onChange={event=>setDestination(event.target.value as Destination)} wide>
          <option value="QUEUE">{destinationLabel('QUEUE',locale)}</option>
          {canCreate && <option value="NEW_LOAD">{destinationLabel('NEW_LOAD',locale)}</option>}
          <option value="EXISTING_LOAD" disabled={!candidates.length}>{destinationLabel('EXISTING_LOAD',locale)}</option>
        </SelectField>
        {destination==='EXISTING_LOAD' && <SelectField searchable={locale} title={l('Destination load','حمولة الوجهة')} name="targetLoadId" required wide>
          <option value="">{l('Choose an unassigned load','اختر حمولة غير معينة')}</option>
          {candidates.map(load => <option key={load.id} value={load.id}>{load.reference} · {load.name ?? choiceLabel(equipmentOptions,load.equipment,locale)}</option>)}
        </SelectField>}
        {destination==='NEW_LOAD' && <>
          <TextField title={l('New load description','وصف الحمولة الجديدة')} name="name" maxLength={180}/>
          <SelectField title={l('Equipment type','نوع المعدات')} name="equipment" defaultValue={source.equipment ?? 'ANY'}>
            {choices(equipmentOptions,locale)}
          </SelectField>
          <SelectField searchable={locale} title={l('Planning vehicle','مركبة التخطيط')} name="vehicleId">
            <option value="">{l('Choose later','اختر لاحقاً')}</option>{resources(vehicleOptions,locale)}
          </SelectField>
          <TextField title={l('Planning capacity (t)','السعة التخطيطية (طن)')} name="capacityTonnes" type="number" min=".001" step=".001" max="999999999.999"/>
        </>}
      </fieldset>
      <fieldset className="load-reallocation-orders" disabled={busy}>
        <legend>{l('Orders on this load','الطلبات في هذه الحمولة')}</legend>
        {!available.length ? <Empty locale={locale}>{l('No orders are available to move.','لا توجد طلبات متاحة للنقل.')}</Empty> :
          <div className="table-scroll" tabIndex={0} role="region" aria-label={l('Select orders to move','حدد الطلبات المراد نقلها')}>
            <GridTable gridId="load-reallocation-orders"><thead><tr><th scope="col">{l('Order','الطلب')}</th><th scope="col">{l('Route and appointments','المسار والمواعيد')}</th>
              <th scope="col">{l('Weight (t)','الوزن (طن)')}</th></tr></thead>
            <tbody>{available.map(order=><tr key={order.id}>
              <td><label className="tr-check"><input type="checkbox" checked={selected.includes(order.id)}
                onChange={()=>setSelected(list=>list.includes(order.id)?list.filter(id=>id!==order.id):[...list,order.id])}/>
                <bdi>{order.reference}</bdi></label><small className="tr-secondary">{order.customerName}</small></td>
              <td><bdi>{order.pickupLocation}</bdi> {l('→','←')} <bdi>{order.deliveryLocation}</bdi>
                <small className="tr-secondary">{displayTime(order.pickupAt,locale)} · {displayTime(order.deliveryAt,locale)}</small></td>
              <td>{formattedNumber(order.weightTonnes,locale)}</td>
            </tr>)}</tbody></GridTable>
          </div>}
      </fieldset>
      {checked && <div tabIndex={-1} ref={impact}><Impact evidence={checked.preview} locale={locale}/></div>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button className="secondary" disabled={busy} type="button" onClick={onClose}>{l('Cancel','إلغاء')}</button>
        {checked && <button className="primary" disabled={busy} type="button" onClick={()=>void apply()}>{l('Confirm reallocation','تأكيد إعادة التخصيص')}</button>}
        {!checked && <button className="primary" disabled={busy || !selected.length} type="submit">{l('Preview changes','معاينة التغييرات')}</button>}
      </div>
    </form>
  </EntryDrawer>
}

export function LoadReallocationHistory({ base, load, locale, revision }: { base: string; load: Load; locale: Locale; revision: number }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [open, setOpen] = useState(false)
  const [rows, setRows] = useState<Receipt[]>()
  const [error, setError] = useState('')
  useEffect(() => {
    if (!open) return
    const request = new AbortController()
    api<Receipt[]>(`${base}/loads/${load.id}/reallocation/history`,{signal:request.signal})
      .then(data=>{ if (!request.signal.aborted) { setRows(data); setError('') } })
      .catch(reason=>{ if (!request.signal.aborted) setError(failureText(reason,locale)) })
    return ()=>request.abort()
  }, [base, load.id, locale, open, revision])
  return <details className="load-reallocation-history" onToggle={event=>setOpen(event.currentTarget.open)}>
    <summary>{l('Reallocation history','سجل إعادة التخصيص')}</summary>
    {error && <p className="tr-error" role="alert">{error}</p>}
    {!rows && !error && <p className="tr-note" role="status">{l('Loading history…','جارٍ تحميل السجل…')}</p>}
    {rows?.length===0 && <p className="tr-note">{l('No reallocations for this load.','لا توجد عمليات إعادة تخصيص لهذه الحمولة.')}</p>}
    {rows?.map(row=><details key={row.id} className="tr-inset">
      <summary><bdi>{row.evidence.sourceBefore.reference}</bdi> · {destinationLabel(row.evidence.destination,locale)}
        {row.evidence.targetAfter?.reference && <> · <bdi>{row.evidence.targetAfter.reference}</bdi></>}
        {' · '}{displayTime(row.appliedAt,locale)}</summary>
      <Impact evidence={row.evidence} locale={locale}/>
    </details>)}
  </details>
}
