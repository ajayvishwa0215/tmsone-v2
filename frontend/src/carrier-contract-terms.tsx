import { useEffect, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { commercialDate, updateCommercial } from './commercial-shared'
import { EntryDrawer } from './entry-drawer'
import { GridTable } from './grid-table'
import { formattedNumber, label, money, type Locale } from './transport-model'
import { Empty, SelectField, TextField } from './transport-ui'

type CarrierChoice = { id: string; code: string; name: string }
type ChargeChoice = { code: string; labelEn: string; labelAr: string }
type Charge = { code: string; amount: number }
type ContractTerm = {
  id: string; version: number; carrierId: string; carrierCode: string; carrierName: string
  reference: string; effectiveFrom: string; effectiveTo?: string | null; currency: string
  baseAmount: number; fuelPercent: number; accessorials: Charge[]
}
type TermWorkspace = { currency: string; carriers: CarrierChoice[]; chargeCodes: ChargeChoice[]; terms: ContractTerm[] }

export function CarrierContractTermsDrawer({ path, locale, businessDate, canCreate, canEdit, onClose }: {
  path: string; locale: Locale; businessDate: string; canCreate: boolean; canEdit: boolean; onClose: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [data, setData] = useState<TermWorkspace>()
  const [loadError, setLoadError] = useState(false)
  const [attempt, setAttempt] = useState(0)
  const [editor, setEditor] = useState<ContractTerm | 'new'>()
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState(false)
  useEffect(() => {
    const request = new AbortController()
    setLoadError(false)
    api<TermWorkspace>(path, { signal: request.signal }).then(workspace => {
      if (!request.signal.aborted) setData(workspace)
    }).catch(() => {
      if (!request.signal.aborted) setLoadError(true)
    })
    return () => request.abort()
  }, [path, attempt])

  function saved(term: ContractTerm) {
    setData(previous => previous && { ...previous, terms: [
      ...previous.terms.filter(row => row.id !== term.id), term,
    ].sort((a, b) => a.carrierName.localeCompare(b.carrierName, locale) || b.effectiveFrom.localeCompare(a.effectiveFrom)) })
    setEditor(undefined)
    setNotice(true)
  }

  return <EntryDrawer className="carrier-contract-drawer" wide title={l('Carrier contracts', 'عقود الناقلين')}
    description={l('Set the agreed per-trip charges used to audit carrier invoices.', 'حدد الرسوم المتفق عليها لكل رحلة لتدقيق فواتير الناقلين.')}
    busy={busy} onClose={onClose}>
    {loadError && <>
      <p role="alert" className="tr-error">{l('Could not load carrier contracts.', 'تعذّر تحميل عقود الناقلين.')}</p>
      <button type="button" className="secondary" onClick={() => setAttempt(value => value + 1)}>{l('Retry', 'أعد المحاولة')}</button>
    </>}
    {!data && !loadError && <Empty locale={locale}>{l('Loading carrier contracts…', 'جارٍ تحميل عقود الناقلين…')}</Empty>}
    {data && (editor ? <TermForm path={path} data={data} locale={locale} businessDate={businessDate}
      term={editor === 'new' ? undefined : editor} busy={busy} setBusy={setBusy} saved={saved}
      onCancel={() => setEditor(undefined)} /> : <>
      <div className="tr-actions">
        {canCreate && <button type="button" className="primary" data-carrier-contract-add disabled={!data.carriers.length}
          onClick={() => { setNotice(false); setEditor('new') }}>{l('Add carrier contract', 'إضافة عقد ناقل')}</button>}
      </div>
      {canCreate && !data.carriers.length && <p className="tr-note">{l('Register an active carrier in Carrier Network first.',
        'سجّل ناقلاً نشطاً في شبكة الناقلين أولاً.')}</p>}
      {notice && <p className="tr-success" role="status">{l('Carrier contract saved.', 'تم حفظ عقد الناقل.')}</p>}
      {data.terms.length ? <div className="table-scroll"><GridTable gridId="carrier-contract-terms">
        <thead><tr><th scope="col">{l('Contract', 'العقد')}</th><th scope="col">{l('Carrier', 'الناقل')}</th>
          <th scope="col">{l('Effective from', 'ساري من')}</th><th scope="col">{l('Effective to', 'ساري حتى')}</th>
          <th scope="col">{l('Base per trip', 'الأساس لكل رحلة')}</th><th scope="col">{l('Fuel %', 'نسبة الوقود')}</th>
          <th scope="col">{l('Accessorials', 'الرسوم الإضافية')}</th>
          {canEdit && <th scope="col">{l('Action', 'الإجراء')}</th>}</tr></thead>
        <tbody>{data.terms.map(row => <tr key={row.id}>
          <td><bdi>{row.reference}</bdi></td><td><bdi>{row.carrierCode} · {row.carrierName}</bdi></td>
          <td>{commercialDate(row.effectiveFrom, locale)}</td>
          <td>{row.effectiveTo ? commercialDate(row.effectiveTo, locale) : l('Open-ended', 'مفتوح المدة')}</td>
          <td><bdi>{money(row.baseAmount, locale, row.currency)}</bdi></td>
          <td><bdi>{formattedNumber(row.fuelPercent, locale)}%</bdi></td>
          <td>{row.accessorials.map(charge => <div key={charge.code}><bdi>{chargeName(data, charge.code, locale)}</bdi>
            {' · '}<bdi>{money(charge.amount, locale, row.currency)}</bdi></div>)}</td>
          {canEdit && <td><button type="button" className="small-button" data-carrier-contract-edit
            onClick={() => { setNotice(false); setEditor(row) }}>{l('Edit', 'تعديل')}</button></td>}
        </tr>)}</tbody>
      </GridTable></div> : <Empty locale={locale}>{l('No carrier contracts in this branch.', 'لا توجد عقود ناقلين في هذا الفرع.')}</Empty>}
    </>)}
  </EntryDrawer>
}

function chargeName(data: TermWorkspace, code: string, locale: Locale) {
  const charge = data.chargeCodes.find(item => item.code === code)
  return charge ? label(locale, charge.labelEn, charge.labelAr) || code : code
}

function TermForm({ path, data, locale, businessDate, term, busy, setBusy, saved, onCancel }: {
  path: string; data: TermWorkspace; locale: Locale; businessDate: string; term?: ContractTerm; busy: boolean
  setBusy: (value: boolean) => void; saved: (term: ContractTerm) => void; onCancel: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [charges, setCharges] = useState(() => new Map(term?.accessorials.map(item => [item.code, String(item.amount)])))
  const [error, setError] = useState('')
  const currency = term?.currency ?? data.currency
  const chargeCodes = [...new Set([...data.chargeCodes.map(item => item.code), ...charges.keys()])]

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy) return
    const form = new FormData(event.currentTarget)
    const field = (name: string) => (form.get(name)?.toString() ?? '').trim()
    const from = field('effectiveFrom')
    const to = field('effectiveTo') || null
    if (to && to < from) {
      setError(l('The end date must be on or after the start date.', 'يجب أن يكون تاريخ الانتهاء في تاريخ البدء أو بعده.'))
      return
    }
    const enabledCharges = [...charges].map(([code, amount]) => ({ code, amount: Number(amount) }))
    setBusy(true)
    setError('')
    try {
      const result = await updateCommercial<ContractTerm>(term ? path + '/' + term.id : path, term ? 'PUT' : 'POST', {
        carrierId: term?.carrierId ?? field('carrierId'), reference: field('reference'), version: term?.version,
        effectiveFrom: from, effectiveTo: to, baseAmount: Number(field('baseAmount')), fuelPercent: Number(field('fuelPercent')),
        accessorials: enabledCharges,
      })
      saved(result)
    } catch (failure) {
      if (failure instanceof ApiError && failure.status === 409) {
        setError(l('A contract overlaps these dates or this record changed. Reopen the contract or choose a different period.',
          'يوجد عقد يتداخل مع هذه التواريخ أو تغير السجل. أعد فتح العقد أو اختر فترة أخرى.'))
      } else if (failure instanceof ApiError && failure.status === 400) {
        setError(l('Check the dates, amounts, and selected carrier and charges.',
          'تحقق من التواريخ والمبالغ والناقل والرسوم المحددة.'))
      } else setError(l('Could not save the carrier contract.', 'تعذّر حفظ عقد الناقل.'))
    } finally { setBusy(false) }
  }

  return <form className="tr-stack" data-carrier-contract-form onSubmit={save}>
    <div className="tr-grid">
      {term ? <TextField title={l('Carrier', 'الناقل')} value={term.carrierCode + ' · ' + term.carrierName} readOnly />
        : <SelectField searchable={locale} name="carrierId" title={l('Carrier', 'الناقل')} required disabled={busy}>
          <option value="">{l('Choose a carrier', 'اختر ناقلاً')}</option>
          {data.carriers.map(carrier => <option key={carrier.id} value={carrier.id}>{carrier.code} · {carrier.name}</option>)}
        </SelectField>}
      <TextField name="reference" title={l('Contract reference', 'مرجع العقد')} maxLength={120}
        defaultValue={term?.reference ?? ''} disabled={busy} />
      <TextField name="effectiveFrom" title={l('Effective from', 'ساري من')} type="date" required
        defaultValue={term?.effectiveFrom ?? businessDate} disabled={busy} />
      <TextField name="effectiveTo" title={l('Effective to', 'ساري حتى')} type="date" defaultValue={term?.effectiveTo ?? ''}
        disabled={busy} />
      <TextField name="baseAmount" title={l('Base per trip', 'الأساس لكل رحلة') + ' (' + currency + ')'}
        type="number" min={0} step="any" required defaultValue={term?.baseAmount} disabled={busy} />
      <TextField name="fuelPercent" title={l('Fuel surcharge % of base', 'نسبة الوقود من السعر الأساسي')}
        type="number" min={0} max={100} step="any" required defaultValue={term?.fuelPercent ?? 0} disabled={busy} />
    </div>
    <fieldset>
      <legend>{l('Agreed accessorial charges', 'الرسوم الإضافية المتفق عليها')}</legend>
      {chargeCodes.length ? <div className="tr-grid">{chargeCodes.map(code => <div key={code} className="tr-stack">
        <label className="tr-check"><input type="checkbox" data-carrier-contract-charge={code} checked={charges.has(code)} disabled={busy}
          onChange={event => {
            const checked = event.target.checked
            setCharges(previous => {
              const next = new Map(previous)
              if (checked) next.set(code, '')
              else next.delete(code)
              return next
            })
          }} />{chargeName(data, code, locale)}</label>
        {charges.has(code) && <TextField title={chargeName(data, code, locale) + ' (' + currency + ')'} name={'charge-' + code}
          type="number" required min={0.01} step="any" value={charges.get(code) ?? ''} disabled={busy}
          onChange={event => { const value = event.target.value; setCharges(previous => new Map(previous).set(code, value)) }} />}
      </div>)}</div> : <p className="tr-note">{l('Add vendor billing charge codes in Master Data → Charge codes.',
        'أضف رموز رسوم فواتير الموردين في البيانات الرئيسية ← رموز الرسوم.')}</p>}
    </fieldset>
    {error && <p className="tr-error" role="alert">{error}</p>}
    <div className="tr-actions entry-actions">
      <button type="button" className="secondary" onClick={onCancel} disabled={busy}>{l('Cancel', 'إلغاء')}</button>
      <button type="submit" className="primary" disabled={busy}>
        {busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save carrier contract', 'حفظ عقد الناقل')}</button>
    </div>
  </form>
}
