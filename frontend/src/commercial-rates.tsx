import { regionalDate } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useState, type FormEvent } from 'react'
import { api } from './api'
import { CarrierContractTermsDrawer } from './carrier-contract-terms'
import { useCsvImportVisibility } from './csv-import-visibility'
import { EntryDrawer } from './entry-drawer'
import { RecordHistoryButton } from './record-history'
import { CommercialLoad, commercialDate, commercialUrl, hasCommercialPermission, updateCommercial } from './commercial-shared'
import { WorkspaceRegister } from './commercial-register'
import type { CommercialProps } from './commercial-shared'
import { RateEditor, RateExcelImport, RateImport, RateQuoteEditor } from './commercial-rates-forms'
import { chargeOptions, effectiveStatus, optionalText, rateActions, rateBases, rateStatuses } from './commercial-rates-model'
import type { Rate, RateAction, RateDetail, RateWorkspace } from './commercial-rates-model'
import { formatLocale, choiceLabel, equipmentOptions, errorText, formattedNumber, label, money, serviceOptions } from './transport-model'
import { Empty, Facts, Metrics, SelectField, TextArea, TextField } from './transport-ui'
import './commercial-rates.css'

type Pane =
  | { kind: 'detail'; rate: Rate }
  | { kind: 'edit' | 'revise'; detail: RateDetail }
  | { kind: 'new' | 'import' | 'import-excel' | 'quote' | 'carrier-contracts' }

export function CommercialRatesWorkspace(props: CommercialProps) {
  return <RatesWorkArea key={`${props.tenantId}/${props.branchId}`} {...props} />
}

function RatesWorkArea({ tenantId, branchId, locale, permissions }: CommercialProps) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const base = commercialUrl({ tenantId, branchId }) + '/rates'
  const [data, setData] = useState<RateWorkspace | null>(null)
  const [readError, setReadError] = useState<unknown>(null)
  const [revision, reload] = useState(0)
  const [pane, setPane] = useState<Pane | null>(null)
  const [query, setQuery] = useState('')
  const [status, setStatus] = useState('')
  const [customer, setCustomer] = useState('')
  const [message, setMessage] = useState('')
  const [showCsv, setShowCsv] = useCsvImportVisibility()

  useEffect(() => {
    let active = true
    api<RateWorkspace>(base).then(next => {
      if (active) { setData(next); setReadError(null) }
    }).catch(error => { if (active) setReadError(error) })
    return () => { active = false }
  }, [base, revision])

  if (!data) return <CommercialLoad locale={locale} error={readError} retry={() => reload(value => value + 1)} />
  const canCreate = hasCommercialPermission(permissions, 'create')
  const activeRates = data.rates.filter(rate => effectiveStatus(rate, data.businessDate) === 'ACTIVE')
  const expiryThreshold = new Date(data.businessDate + 'T00:00:00Z')
  expiryThreshold.setUTCDate(expiryThreshold.getUTCDate() + 30)
  const expiring = activeRates.filter(rate => rate.effectiveTo && rate.effectiveTo <= expiryThreshold.toISOString().slice(0, 10)).length
  const term = query.trim().toLocaleLowerCase(locale)
  const rates = data.rates.filter(rate => (!customer || customer === rate.customerId)
    && (!status || effectiveStatus(rate, data.businessDate) === status)
    && [rate.contractCode, rate.contractName, rate.customerName, rate.origin, rate.destination]
      .some(value => value.toLocaleLowerCase(locale).includes(term)))

  function open(next: Pane) { setMessage(''); setPane(next) }
  function saved(detail: RateDetail) {
    setMessage(l('Draft rate saved.', 'تم حفظ مسودة السعر.'))
    setPane({ kind: 'detail', rate: detail.rate })
    reload(value => value + 1)
  }
  const paneProps = { base, data, locale, onClose: () => setPane(null) }

  return <div className="tr-workspace" lang={locale}>
    <Metrics entries={[
      { label: l('Customer contracts', 'عقود العملاء'), value: formattedNumber(data.contracts.length, locale) },
      { label: l('Active tariffs', 'التعرفات النشطة'), value: formattedNumber(activeRates.length, locale) },
      { label: l('Awaiting approval', 'بانتظار الموافقة'), value: formattedNumber(data.rates.filter(rate => rate.status === 'IN_REVIEW').length, locale) },
      { label: l('Expiring in 30 days', 'تنتهي خلال 30 يوماً'), value: formattedNumber(expiring, locale) },
    ]} />
    <WorkspaceRegister title={l('Contract rate register', 'سجل أسعار العقود')}
      actions={<>
        <button type="button" className="secondary" onClick={() => open({ kind: 'quote' })}>{l('Preview quote', 'معاينة عرض السعر')}</button>
        <button type="button" className="secondary" data-open-carrier-contracts onClick={() => open({ kind: 'carrier-contracts' })}>
          {l('Carrier contracts', 'عقود الناقلين')}</button>
        {canCreate && <>
          <button type="button" className="secondary" onClick={() => open({ kind: 'import-excel' })}>{l('Upload Excel', 'رفع Excel')}</button>
          {showCsv && <button type="button" className="secondary" onClick={() => open({ kind: 'import' })}>
            {l('Import rate sheet CSV', 'استيراد جدول أسعار CSV')}
          </button>}
          <button type="button" className="primary" onClick={() => open({ kind: 'new' })}>{l('+ New rate', '+ سعر جديد')}</button>
        </>}
      </>}>
      {message && <p className="tr-success" role="status">{message}</p>}
      {readError != null && <p className="tr-error" role="alert">{errorText(readError, locale)}</p>}
      <div className="tr-filters">
        <TextField title={l('Search contract or lane', 'البحث عن عقد أو مسار')} type="search" value={query} onChange={event => setQuery(event.target.value)} />
        <SelectField searchable={locale} title={l('Customer', 'العميل')} value={customer} onChange={event => setCustomer(event.target.value)}>
          <option value="">{l('All customers', 'جميع العملاء')}</option>
          {data.customers.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
        </SelectField>
        <SelectField title={l('Status', 'الحالة')} value={status} onChange={event => setStatus(event.target.value)}>
          <option value="">{l('All statuses', 'جميع الحالات')}</option>
          {rateStatuses.map(item => <option key={item.value} value={item.value}>{label(locale, item.en, item.ar)}</option>)}
        </SelectField>
        <button type="button" className="small-button" onClick={() => reload(value => value + 1)}>{l('↻ Refresh', '↻ تحديث')}</button>
      </div>
      {rates.length ? <div className="table-scroll rate-table"><GridTable gridId="contract-rates">
        <thead><tr>{[l('Contract', 'العقد'), l('Customer', 'العميل'), l('Lane', 'المسار'), l('Rate basis', 'أساس التسعير'),
          l('Rate', 'السعر'), l('Fuel surcharge', 'رسوم الوقود الإضافية'), l('Effective dates', 'تواريخ السريان'),
          l('Status', 'الحالة'), l('Action', 'الإجراء')].map(title => <th key={title} scope="col">{title}</th>)}</tr></thead>
        <tbody>{rates.map(rate => {
          const state = effectiveStatus(rate, data.businessDate)
          return <tr key={rate.id}>
            <td><strong>{rate.contractCode} · v{formattedNumber(rate.versionNo, locale)}</strong><span className="tr-secondary">{rate.contractName}</span></td>
            <td>{rate.customerName}</td>
            <td>{rate.origin} {locale === 'ar' ? '←' : '→'} {rate.destination}</td>
            <td>{choiceLabel(rateBases, rate.basis, locale)}</td>
            <td data-grid-value={rate.unitRate}><strong>{money(rate.unitRate, locale, rate.currency)}</strong></td>
            <td data-grid-value={rate.fuelSurchargePct}>{new Intl.NumberFormat(locale, { style: 'percent', maximumFractionDigits: 2 }).format(rate.fuelSurchargePct / 100)}</td>
            <td data-grid-value={rate.effectiveFrom}>{commercialDate(rate.effectiveFrom, locale)}<span className="tr-secondary">{rate.effectiveTo ? commercialDate(rate.effectiveTo, locale) : l('No end date', 'بدون تاريخ انتهاء')}</span></td>
            <td><span className="tr-status rate-status" data-status={state}>{choiceLabel(rateStatuses, state, locale)}</span></td>
            <td><button type="button" className="small-button" onClick={() => open({ kind: 'detail', rate })}>{l('Open', 'فتح')}</button></td>
          </tr>
        })}</tbody>
      </GridTable></div> : <Empty locale={locale} />}
    </WorkspaceRegister>
    {pane && <>
      {pane.kind === 'detail' && <RateRecord key={pane.rate.id} {...paneProps} summary={pane.rate} permissions={permissions}
        onEdit={detail => open({ kind: 'edit', detail })} onRevise={detail => open({ kind: 'revise', detail })}
        onAction={() => reload(value => value + 1)} />}
      {pane.kind === 'new' && <RateEditor key="new" {...paneProps} onSave={saved} />}
      {(pane.kind === 'edit' || pane.kind === 'revise') && <RateEditor key={pane.kind + pane.detail.rate.id} {...paneProps}
        detail={pane.detail} amend={pane.kind === 'revise'} canViewHistory={permissions.includes('audit.history')} onSave={saved} />}
      {pane.kind === 'import' && <RateImport {...paneProps} onSave={count => {
        setMessage(`${formattedNumber(count, locale)} ${l('draft rates imported.', 'أسعار مسودة تم استيرادها.')}`)
        setPane(null)
        reload(value => value + 1)
      }} />}
      {pane.kind === 'import-excel' && canCreate && <RateExcelImport {...paneProps}
        csvVisibility={{ visible: showCsv, onChange: setShowCsv }} onSave={count => {
          setMessage(formattedNumber(count, locale) + ' ' + l('draft rates imported.', 'أسعار مسودة تم استيرادها.'))
          reload(value => value + 1)
        }} />}
      {pane.kind === 'quote' && <RateQuoteEditor {...paneProps} />}
      {pane.kind === 'carrier-contracts' && <CarrierContractTermsDrawer path={commercialUrl({ tenantId, branchId }) + '/carrier-contract-terms'}
        locale={locale} businessDate={data.businessDate} canCreate={canCreate} canEdit={hasCommercialPermission(permissions,'update')}
        onClose={paneProps.onClose} />}
    </>}
  </div>
}

function RateRecord({ base, summary, data, locale, permissions, onClose, onEdit, onRevise, onAction }: {
  base: string; summary: Rate; data: RateWorkspace; locale: CommercialProps['locale']; permissions: string[]
  onClose: () => void; onEdit: (value: RateDetail) => void; onRevise: (value: RateDetail) => void; onAction: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [detail, setDetail] = useState<RateDetail | null>(null)
  const [error, setError] = useState<unknown>(null)
  const [action, setAction] = useState<RateAction | null>(null)
  const [busy, setBusy] = useState(false)
  const [retry, retryLoad] = useState(0)
  const canUpdate = hasCommercialPermission(permissions, 'update')
  const canApprove = hasCommercialPermission(permissions, 'approve')
  const canCreate = hasCommercialPermission(permissions, 'create')
  const url = `${base}/${summary.id}`
  const title = `${summary.contractCode} · v${formattedNumber(summary.versionNo, locale)}`
  const description = `${summary.contractName} · ${summary.customerName}`
  useEffect(() => {
    let active = true
    api<RateDetail>(url).then(value => {
      if (active) { setDetail(value); setError(null) }
    }).catch(failure => { if (active) setError(failure) })
    return () => { active = false }
  }, [url, retry])

  async function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (busy || !action) return
    const fields = new FormData(event.currentTarget)
    setError(null)
    setBusy(true)
    try {
      setDetail(await updateCommercial<RateDetail>(`${url}/actions`, 'POST', { action, reason: optionalText(fields, 'reason') }))
      onAction()
      setAction(null)
    } catch (failure) { setError(failure) }
    finally { setBusy(false) }
  }

  if (!detail) return <EntryDrawer title={title} description={description} wide onClose={onClose}>
    <CommercialLoad locale={locale} error={error} retry={() => retryLoad(value => value + 1)} />
  </EntryDrawer>
  const { rate, accessorials, events } = detail
  const state = effectiveStatus(rate, data.businessDate)
  const available: RateAction[] = []
  if (rate.status === 'DRAFT' && canUpdate) available.push('SUBMIT')
  if (rate.status === 'IN_REVIEW') {
    if (canUpdate) available.push('WITHDRAW')
    if (canApprove) available.push('APPROVE', 'RETURN_TO_DRAFT')
  }
  if (rate.status === 'ACTIVE' && canApprove) available.push('SUSPEND')
  return <EntryDrawer title={title} description={description} wide busy={busy} onClose={onClose}>
    <div className="tr-actions">
      <RecordHistoryButton base={base} kind="RATE" id={rate.id} title={rate.contractCode} locale={locale} enabled={permissions.includes('audit.history')} />
      <RecordHistoryButton base={base} kind="CONTRACT" id={rate.contractId} title={rate.contractCode} locale={locale}
        label={l('Contract history', 'سجل العقد')} enabled={permissions.includes('audit.history')} />
      {rate.status === 'DRAFT' && canUpdate && <button type="button" className="secondary" onClick={() => onEdit(detail)}>{l('Edit draft', 'تحرير المسودة')}</button>}
      {canCreate && <button type="button" className="secondary" onClick={() => onRevise(detail)}>{l('Create revision', 'إنشاء إصدار')}</button>}
    </div>
    <Facts entries={[
      { label: l('Status', 'الحالة'), value: choiceLabel(rateStatuses, state, locale) },
      { label: l('Lane', 'المسار'), value: `${rate.origin} → ${rate.destination}` },
      { label: l('Equipment', 'المعدات'), value: rate.equipment ? choiceLabel(equipmentOptions, rate.equipment, locale) : l('Any equipment', 'أي معدات') },
      { label: l('Service', 'الخدمة'), value: rate.serviceType ? choiceLabel(serviceOptions, rate.serviceType, locale) : l('Any service', 'أي خدمة') },
      { label: l('Rate basis', 'أساس السعر'), value: choiceLabel(rateBases, rate.basis, locale) },
      { label: l('Unit rate', 'سعر الوحدة'), value: money(rate.unitRate, locale, rate.currency) },
      ...(rate.basis === 'MIXED_TARIFF' ? [{ label: l('Per kilometre', 'لكل كيلومتر'), value: money(rate.variableKmRate, locale, rate.currency) }] : []),
      { label: l('Minimum charge', 'الحد الأدنى للرسوم'), value: money(rate.minimumCharge, locale, rate.currency) },
      { label: l('Fuel surcharge', 'رسوم الوقود'), value: `${formattedNumber(rate.fuelSurchargePct, locale)}%` },
      { label: l('Effective from', 'ساري من'), value: commercialDate(rate.effectiveFrom, locale) },
      { label: l('Effective to', 'ساري حتى'), value: rate.effectiveTo ? commercialDate(rate.effectiveTo, locale) : l('No end date', 'بدون تاريخ انتهاء') },
      ...accessorials.map(charge => ({ label: choiceLabel(chargeOptions, charge.code, locale), value: money(charge.amount, locale, rate.currency) })),
    ]} />
    {rate.notes && <p className="tr-note">{rate.notes}</p>}
    <div className="tr-actions">{available.map(item => <button key={item} type="button" className="small-button"
      aria-pressed={action === item} disabled={busy} onClick={() => { setAction(item); setError(null) }}>{choiceLabel(rateActions, item, locale)}</button>)}</div>
    {action && <form className="rate-action" onSubmit={apply}>
      <TextArea title={l('Decision notes', 'ملاحظات القرار')} name="reason" maxLength={2000} required={action === 'SUSPEND' || action === 'RETURN_TO_DRAFT'} />
      <div className="tr-actions tr-submit"><button type="button" className="secondary" disabled={busy} onClick={() => setAction(null)}>{l('Cancel', 'إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy}>{choiceLabel(rateActions, action, locale)}</button></div>
    </form>}
    {error != null && <p className="tr-error" role="alert">{errorText(error, locale)}</p>}
    {events.length > 0 && <section><h3>{l('Approval history', 'سجل الموافقات')}</h3>
      <ul className="rate-timeline">{events.map((entry, index) => <li key={entry.occurredAt + index}>
        <strong>{choiceLabel(rateActions, entry.action.split('.').at(-1)?.toUpperCase(), locale)}</strong>
        <span className="tr-secondary">{entry.actor} · {regionalDate(formatLocale(locale), {
          dateStyle: 'medium', timeStyle: 'short',
        }).format(new Date(entry.occurredAt))}{entry.reason ? ' · ' + entry.reason : ''}</span>
      </li>)}</ul>
    </section>}
  </EntryDrawer>
}
