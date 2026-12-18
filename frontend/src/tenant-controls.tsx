import { GridTable, type GridRowAttributes } from './grid-table'
import { cloneElement, useEffect, useId, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { body, label, type Locale } from './transport-model'
import { Block, Empty } from './transport-ui'
import './tenant-controls.css'

export type FeatureFlag = {
  key: string
  labelEn: string
  labelAr: string
  descriptionEn: string
  descriptionAr: string
  enabled: boolean
  revision: number
}

export type FeatureSettings = { flags: FeatureFlag[]; canConfigure: boolean }
export type EnabledFeatures = Readonly<Partial<Record<string, boolean>>>
export type FeatureSettingsState = { data?: FeatureSettings; failure?: unknown; reload: () => void }

export function featureSettingsPath(tenantId: string, branchId: string) {
  return `/api/v1/tenants/${tenantId}/branches/${branchId}/settings/features`
}

export function featureSettingsNotification(tenantId: string) {
  return `tmsone.feature-flags-changed:${tenantId}`
}

type NumberSeries = {
  code: string
  name: string
  nameAr: string
  prefix: string
  padding: number
  nextValue: number
  preview: string | null
  revision: number
}

type SeriesSettings = { canManage: boolean; series: NumberSeries[] }
const prefixPattern = /^[A-Z][A-Z0-9-]{0,14}$/
const lastNumber = 999_999_999_999

function useSettingsData<T>(path: string) {
  const [data, setData] = useState<T>()
  const [failure, setFailure] = useState<unknown>()
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const abort = new AbortController()
    setData(undefined)
    setFailure(undefined)
    api<T>(path, { signal: abort.signal })
      .then(result => { if (!abort.signal.aborted) setData(result) })
      .catch(error => { if (!abort.signal.aborted) setFailure(error) })
    return () => abort.abort()
  }, [path, revision])

  return { data, failure, reload: () => setRevision(value => value + 1) }
}

function settingsError(error: unknown, locale: Locale, series = false) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const status = error instanceof ApiError ? error.status : 0
  if (status === 403) return l('Your account does not have access to this action.', 'لا يملك حسابك صلاحية تنفيذ هذا الإجراء.')
  if (status === 409) return series
    ? l('The current series changed. Reload it and use the latest next value or a higher one.', 'تغيّر التسلسل الحالي. أعد تحميله واستخدم أحدث قيمة تالية أو قيمة أعلى.')
    : l('This feature changed since you opened it. Reload the settings and try again.', 'تغيّرت هذه الميزة منذ فتحها. أعد تحميل الإعدادات وحاول مرة أخرى.')
  if (status === 400 && series) return l('Check the prefix, next value and padding, then save again.', 'تحقق من البادئة والقيمة التالية وعدد الخانات ثم احفظ مجدداً.')
  return l('Could not complete the request. Please try again.', 'تعذر إتمام الطلب. يرجى المحاولة مرة أخرى.')
}

function LoadingSettings({ locale, failure, reload }: { locale: Locale; failure: unknown; reload: () => void }) {
  if (!failure) return <div role="status"><Empty locale={locale}>{label(locale, 'Loading settings…', 'جارٍ تحميل الإعدادات…')}</Empty></div>
  return <div>
    <p className="tr-error" role="alert">{settingsError(failure, locale)}</p>
    <button className="secondary" type="button" onClick={reload}>{label(locale, 'Retry', 'إعادة المحاولة')}</button>
  </div>
}

export function NumberSeriesSettings({ tenantId, locale }: { tenantId: string; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const path = `/api/v1/tenants/${tenantId}/number-series`
  const { data, failure, reload } = useSettingsData<SeriesSettings>(path)
  return <Block title={l('Number Series', 'تسلسل الأرقام')} className="tenant-controls"
    text={l('Set the document numbering used across all branches of this organisation.', 'اضبط ترقيم المستندات المستخدم في جميع فروع هذه المؤسسة.')}>
    {!data ? <LoadingSettings locale={locale} failure={failure} reload={reload} /> : <>
      <p className="tr-note">
        {l('Changes apply to new records. The next value can only move forward, and padding adds leading zeros. Numbers already issued are skipped.',
          'تُطبق التغييرات على السجلات الجديدة. يمكن زيادة القيمة التالية فقط، وتضاف أصفار على اليسار لاستكمال عدد الخانات. تُتجاوز الأرقام التي سبق إصدارها.')}
        {!data.canManage && <> {l('You have read-only access.', 'لديك صلاحية القراءة فقط.')}</>}
      </p>
      <div className="table-wrap tenant-number-scroll" role="region" aria-label={l('Document number series', 'تسلسلات أرقام المستندات')} tabIndex={0}>
        <GridTable gridId="number-series" className="tenant-number-table">
          <thead><tr>
            <th scope="col">{l('Document', 'المستند')}</th>
            <th scope="col">{l('Prefix', 'البادئة')}</th>
            <th scope="col">{l('Next value', 'القيمة التالية')}</th>
            <th scope="col">{l('Padding', 'عدد الخانات')}</th>
            <th scope="col">{l('Preview', 'المعاينة')}</th>
            {data.canManage && <th scope="col">{l('Action', 'الإجراء')}</th>}
          </tr></thead>
          <tbody>{data.series.map(item => <NumberSeriesRow key={item.code} gridRow item={item} path={path}
            canManage={data.canManage} locale={locale} reload={reload} />)}</tbody>
        </GridTable>
      </div>
    </>}
  </Block>
}

function NumberSeriesRow({ item, path, canManage, locale, reload, gridRowAttributes, gridColumnOrder, gridHiddenColumns }: {
  item: NumberSeries; path: string; canManage: boolean; locale: Locale; reload: () => void
  gridRow: boolean; gridRowAttributes?: GridRowAttributes; gridColumnOrder?: readonly number[]; gridHiddenColumns?: readonly number[]
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const formId = useId()
  const [saved, setSaved] = useState(item)
  const [prefix, setPrefix] = useState(item.prefix)
  const [nextValue, setNextValue] = useState(String(item.nextValue))
  const [padding, setPadding] = useState(String(item.padding))
  const [busy, setBusy] = useState(false)
  const [savedNotice, setSavedNotice] = useState(false)
  const [error, setError] = useState<unknown>()
  const title = l(item.name, item.nameAr)
  const normalizedPrefix = prefix.trim().toUpperCase()
  const next = Number(nextValue)
  const digits = Number(padding)
  const validNumber = Number.isInteger(next) && next >= saved.nextValue && next <= lastNumber
  const validPadding = Number.isInteger(digits) && digits >= 1 && digits <= 12
  const valid = prefixPattern.test(normalizedPrefix) && validNumber && validPadding
  const changed = normalizedPrefix !== saved.prefix || next !== saved.nextValue || digits !== saved.padding
  const preview = changed ? valid ? normalizedPrefix + String(next).padStart(digits, '0') : null : saved.preview
  const canEdit = canManage && saved.nextValue <= lastNumber
  const shouldReload = error instanceof ApiError && error.status === 409

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canEdit || busy || !changed || !valid || shouldReload) return
    setBusy(true)
    setError(undefined)
    setSavedNotice(false)
    try {
      const result = await api<NumberSeries>(`${path}/${encodeURIComponent(item.code)}`, body('PUT', {
        prefix: normalizedPrefix, nextValue: next, padding: digits, revision: saved.revision,
      }))
      setSaved(result)
      setPrefix(result.prefix)
      setNextValue(String(result.nextValue))
      setPadding(String(result.padding))
      setSavedNotice(true)
    } catch (reason) {
      setError(reason)
    } finally {
      setBusy(false)
    }
  }

  const inputProps = { className: 'field', form: formId, dir: 'ltr', disabled: busy || shouldReload, required: true }
  const cells = [
    <th key="document" scope="row">{title}</th>,
    <td key="prefix">{canEdit ? <input {...inputProps} aria-label={l(`${title} prefix`, `بادئة ${title}`)} maxLength={15}
      value={prefix} onChange={event => { setPrefix(event.target.value); setSavedNotice(false) }} /> : <bdi dir="ltr">{saved.prefix}</bdi>}</td>,
    <td key="next-value">{canEdit ? <input {...inputProps} aria-label={l(`${title} next value`, `القيمة التالية لـ${title}`)}
      type="number" min={saved.nextValue} max={lastNumber} step={1}
      value={nextValue} onChange={event => { setNextValue(event.target.value); setSavedNotice(false) }} />
      : saved.nextValue <= lastNumber ? <bdi dir="ltr">{saved.nextValue}</bdi> : l('Exhausted', 'نفد التسلسل')}</td>,
    <td key="padding">{canEdit ? <input {...inputProps} aria-label={l(`${title} padding`, `عدد خانات ${title}`)}
      type="number" min={1} max={12} step={1}
      value={padding} onChange={event => { setPadding(event.target.value); setSavedNotice(false) }} />
      : <bdi dir="ltr">{saved.padding}</bdi>}</td>,
    <td key="preview">{preview ? <>
      <code><bdi dir="ltr">{preview}</bdi></code>
      {changed && <small className="tr-secondary">{l('Format preview', 'معاينة التنسيق')}</small>}
    </> : '—'}</td>,
  ]
  if (canManage) cells.push(<td key="action">{canEdit && <form id={formId} onSubmit={save} aria-busy={busy}>
    <button type="submit" className="secondary" aria-label={l(`Save ${title}`, `حفظ ${title}`)}
      disabled={busy || !changed || !valid || shouldReload}>{busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save', 'حفظ')}</button>
  </form>}</td>)
  const order = gridColumnOrder ?? cells.map((_, index) => index)
  const visibleCellCount = order.filter(index => !gridHiddenColumns?.includes(index)).length
  return <>
    <tr {...gridRowAttributes}>{order.map(index => gridHiddenColumns?.includes(index)
      ? cloneElement(cells[index], { hidden: true }) : cells[index])}</tr>
    {(!!error || savedNotice || changed && !valid) && <tr className="tenant-number-feedback" hidden={gridRowAttributes?.hidden}><td colSpan={visibleCellCount}>
      {!!error && <p className="tr-error" role="alert">{settingsError(error, locale, true)}</p>}
      {shouldReload && <button type="button" className="secondary" onClick={reload}>{l('Reload series', 'إعادة تحميل التسلسلات')}</button>}
      {savedNotice && <p className="tr-success" role="status">
        {l(`${title} series saved.`, `تم حفظ تسلسل ${title}.`)}
      </p>}
      {!error && changed && !valid && <p className="tenant-control-hint">
        {l(`Use a prefix starting with a letter (A–Z, 0–9 or hyphen), a next value from ${saved.nextValue} to ${lastNumber}, and padding from 1 to 12.`,
          `استخدم بادئة تبدأ بحرف لاتيني وتحتوي على أحرف لاتينية أو أرقام أو شرطات، وقيمة تالية من ${saved.nextValue} إلى ${lastNumber}، وعدد خانات من 1 إلى 12.`)}
      </p>}
    </td></tr>}
  </>
}

export function TenantFeatureFlags({ tenantId, branchId, locale, settings, onSaved }: {
  tenantId: string; branchId: string; locale: Locale; settings: FeatureSettingsState; onSaved: (flag: FeatureFlag) => void
}) {
  const path = featureSettingsPath(tenantId, branchId)
  const l = (en: string, ar: string) => label(locale, en, ar)
  const { data, failure, reload } = settings
  return <Block title={l('Feature Flags', 'مفاتيح الميزات')} className="tenant-controls"
    text={l('Control which optional features are enabled across all branches of this organisation.', 'تحكم في الميزات الاختيارية المفعّلة في جميع فروع هذه المؤسسة.')}>
    {!data ? <LoadingSettings locale={locale} failure={failure} reload={reload} /> : <>
      <p className="tr-note">{l('Save each switch to apply the change. Changes are recorded in the Audit Trail.', 'احفظ كل مفتاح لتطبيق التغيير. تُسجّل التغييرات في سجل التدقيق.')}
        {!data.canConfigure && <> {l('You have read-only access.', 'لديك صلاحية القراءة فقط.')}</>}
      </p>
      <ul className="tenant-feature-list">
        {data.flags.map(flag => <FeatureFlagRow key={flag.key} flag={flag} path={path} locale={locale}
          canConfigure={data.canConfigure} reload={reload} onSaved={onSaved} />)}
      </ul>
    </>}
  </Block>
}

function FeatureFlagRow({ flag, path, locale, canConfigure, reload, onSaved }: {
  flag: FeatureFlag; path: string; locale: Locale; canConfigure: boolean
  reload: () => void; onSaved: (flag: FeatureFlag) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const titleId = useId()
  const descriptionId = useId()
  const [draft, setDraft] = useState<{ enabled: boolean; revision: number }>()
  const [busy, setBusy] = useState(false)
  const [savedNotice, setSavedNotice] = useState(false)
  const [error, setError] = useState<unknown>()
  const title = l(flag.labelEn, flag.labelAr)
  const enabled = draft?.revision === flag.revision ? draft.enabled : flag.enabled
  const changed = enabled !== flag.enabled
  const shouldReload = error instanceof ApiError && error.status === 409

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!canConfigure || busy || !changed || shouldReload) return
    setBusy(true)
    setSavedNotice(false)
    setError(undefined)
    try {
      const result = await api<FeatureFlag>(`${path}/${encodeURIComponent(flag.key)}`, body('PUT', { enabled, revision: flag.revision }))
      setDraft(undefined)
      setSavedNotice(true)
      onSaved(result)
    } catch (reason) {
      setError(reason)
    } finally {
      setBusy(false)
    }
  }

  return <li><form className="tenant-feature-row" onSubmit={save} aria-busy={busy}>
    {canConfigure && <input id={titleId + '-switch'} type="checkbox" role="switch" aria-labelledby={titleId} aria-describedby={descriptionId}
      className="tenant-feature-switch" checked={enabled} disabled={busy || shouldReload}
      onChange={event => { setDraft({ enabled: event.target.checked, revision: flag.revision }); setSavedNotice(false) }} />}
    <div className="tenant-feature-label">
      <strong id={titleId}>{canConfigure ? <label htmlFor={titleId + '-switch'}>{title}</label> : title}</strong>
      <p id={descriptionId}>{l(flag.descriptionEn, flag.descriptionAr)}</p>
    </div>
    <div className="tenant-feature-actions">
      <span className="tenant-feature-status" data-enabled={flag.enabled}>{flag.enabled ? l('Enabled', 'مفعّلة') : l('Disabled', 'معطّلة')}</span>
      {changed && <small className="tenant-feature-pending">{l('Unsaved', 'غير محفوظة')}</small>}
      {canConfigure && <button type="submit" className="secondary" disabled={busy || !changed || shouldReload}
        aria-label={l(`Save ${title}`, `حفظ ${title}`)}>{busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save', 'حفظ')}</button>}
    </div>
    {!!error && <div className="tenant-feature-feedback">
      <p className="tr-error" role="alert">{settingsError(error, locale)}</p>
      {shouldReload && <button type="button" className="secondary" onClick={() => {
        setDraft(undefined)
        setError(undefined)
        reload()
      }}>{l('Reload features', 'إعادة تحميل الميزات')}</button>}
    </div>}
    {savedNotice && <div className="tenant-feature-feedback"><p className="tr-success" role="status">
      {l(`${title} settings saved.`, `تم حفظ إعدادات ${title}.`)}
    </p></div>}
  </form></li>
}
