import { useEffect, useState, type FormEvent } from 'react'
import { AccountEmailForm, currentAccountEmailPath } from './account-email'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { settingsLinks, smtpSettingsLink } from './workspace-search'
import { body, label, type Locale } from './transport-model'
import { Block, Empty } from './transport-ui'
import './operational-email.css'

type Context = { tenantId: string; branchId: string; locale: Locale }
type Preference = { enabled: boolean; locale: Locale; canReceive: boolean }
type Settings = { relayConfigured: boolean; revision: number; events: string[] }

const events = [
  ['DELAYED_TRIP', 'Trip delayed or at risk', 'رحلة متأخرة أو معرّضة للتأخير'],
  ['MISSING_POD', 'Proof of delivery missing', 'إثبات التسليم مفقود'],
  ['COMPLIANCE_DUE', 'Fleet compliance or service due', 'اقتراب موعد الامتثال أو صيانة الأسطول'],
] as const

const endpoint = ({ tenantId, branchId }: Context) => `/api/v1/tenants/${tenantId}/branches/${branchId}/operational-email`

function describeFailure(issue: unknown, locale: Locale, testing = false) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (issue instanceof ApiError) {
    if (issue.status === 403) return l('This option is unavailable for your account or organisation.', 'هذا الخيار غير متاح لحسابك أو مؤسستك.')
    if (issue.status === 409) return testing
      ? l('A configured relay and an email on your active account are required.', 'يلزم إعداد خادم البريد ووجود عنوان بريد إلكتروني في حسابك النشط.')
      : l('The settings have changed. Reload and try again.', 'تغيّرت الإعدادات. أعد تحميلها وحاول مجدداً.')
    if (issue.status === 503 && testing) return l('The email relay could not send the test message.', 'تعذّر على خادم البريد إرسال رسالة الاختبار.')
  }
  return l('Could not complete the request. Try again.', 'تعذّر إتمام الطلب. حاول مرة أخرى.')
}

function useEmailData<T>(path: string, accountEmailRevision?: number) {
  const [value, setValue] = useState<T>()
  const [failure, setFailure] = useState<unknown>()
  const [attempt, setAttempt] = useState(0)
  useEffect(() => {
    const abort = new AbortController()
    setValue(undefined)
    setFailure(undefined)
    api<T>(path, { signal: abort.signal }).then(result => {
      if (!abort.signal.aborted) setValue(result)
    }).catch((issue: unknown) => {
      if (!abort.signal.aborted) setFailure(issue)
    })
    return () => abort.abort()
  }, [path, attempt, accountEmailRevision])
  return { value, setValue, failure, reload: () => setAttempt(number => number + 1) }
}

function LoadEmail({ locale, failure, reload }: { locale: Locale; failure?: unknown; reload: () => void }) {
  return failure ? <>
    <p role="alert" className="tr-error">{describeFailure(failure, locale)}</p>
    <button type="button" className="secondary" onClick={reload}>{label(locale, 'Reload', 'إعادة التحميل')}</button>
  </> : <p role="status">{label(locale, 'Loading email settings…', 'جارٍ تحميل إعدادات البريد الإلكتروني…')}</p>
}

export function OperationalEmailWorkspace({ enabled, canConfigure, platformAdmin, ...scope }: Context & {
  enabled?: boolean; canConfigure: boolean; platformAdmin?: boolean
}) {
  const { locale } = scope
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (!enabled) return <Block title={l('Operational email alerts', 'تنبيهات العمليات بالبريد الإلكتروني')}>
    <Empty locale={locale}>{enabled === undefined ? l('Loading email settings…', 'جارٍ تحميل إعدادات البريد الإلكتروني…')
      : l('Operational email alerts are disabled for this organisation.', 'تنبيهات العمليات بالبريد الإلكتروني معطّلة لهذه المؤسسة.')}</Empty>
    {enabled === false && canConfigure && <a href={settingsLinks.features}>{l('Open Feature Flags', 'فتح مفاتيح الميزات')}</a>}
  </Block>
  return <div className="tr-workspace">
    {canConfigure && <AdministratorEmailSettings {...scope} platformAdmin={platformAdmin} />}
    <Block title={l('My email preferences', 'تفضيلات بريدي الإلكتروني')}>
      <OperationalEmailPreference {...scope} />
    </Block>
  </div>
}

export function AccountEmailSettingsDrawer({ name, canEditEmail, canSetPreferences, onEmailSaved, onClose, ...scope }: Context & {
  name: string
  canEditEmail: boolean
  canSetPreferences: boolean
  onEmailSaved: () => void
  onClose: () => void
}) {
  const l = (en: string, ar: string) => label(scope.locale, en, ar)
  const [accountEmailRevision, setAccountEmailRevision] = useState(0)
  const [savingEmail, setSavingEmail] = useState(false)
  const [savingPreferences, setSavingPreferences] = useState(false)
  const busy = savingEmail || savingPreferences

  return <EntryDrawer className="account-email-settings-drawer" title={l('Email settings', 'إعدادات البريد الإلكتروني')}
    description={name} busy={busy} onClose={onClose}>
    {canEditEmail && <div className="account-email-settings-section">
      <AccountEmailForm locale={scope.locale} path={currentAccountEmailPath} busy={busy} setBusy={setSavingEmail}
        onSaved={() => {
          setAccountEmailRevision(revision => revision + 1)
          onEmailSaved()
        }} />
    </div>}
    {canSetPreferences && <section className="account-email-settings-section">
      <h3>{l('Operational email alerts', 'تنبيهات العمليات بالبريد الإلكتروني')}</h3>
      <OperationalEmailPreference {...scope} accountEmailRevision={accountEmailRevision}
        blocked={savingEmail} onSavingChange={setSavingPreferences} />
    </section>}
  </EntryDrawer>
}

function OperationalEmailPreference(scope: Context & {
  accountEmailRevision?: number; blocked?: boolean; onSavingChange?: (saving: boolean) => void
}) {
  const { locale } = scope
  const path = `${endpoint(scope)}/preferences`
  const { value, setValue, failure, reload } = useEmailData<Preference>(path, scope.accountEmailRevision)
  const [draft, setDraft] = useState<Pick<Preference, 'enabled' | 'locale'>>()
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState(false)
  const [saveFailure, setSaveFailure] = useState<unknown>()
  const l = (en: string, ar: string) => label(locale, en, ar)
  if (!value) {
    if (failure instanceof ApiError && failure.status === 403) return <Empty locale={locale}>
      {l('Email subscriptions are available to staff accounts in this organisation.', 'الاشتراك بالبريد الإلكتروني متاح لحسابات موظفي هذه المؤسسة.')}
    </Empty>
    return <LoadEmail locale={locale} failure={failure} reload={reload} />
  }
  const selection = draft ?? value
  const dirty = selection.enabled !== value.enabled || selection.locale !== value.locale
  const disabled = busy || scope.blocked
  const canSave = !disabled && dirty && (value.canReceive || !selection.enabled)
  const save = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!canSave) return
    setBusy(true)
    scope.onSavingChange?.(true)
    setNotice(false)
    setSaveFailure(undefined)
    try {
      setValue(await api<Preference>(path, body('PUT', { enabled: selection.enabled, locale: selection.locale })))
      setDraft(undefined)
      setNotice(true)
    } catch (issue) { setSaveFailure(issue) }
    finally {
      setBusy(false)
      scope.onSavingChange?.(false)
    }
  }

  return <form className="operational-email" onSubmit={save} aria-busy={busy}>
    <p>{l('Receive operational alerts for branches you can access at the email address on your account.',
      'تلقَّ تنبيهات العمليات للفروع المصرّح لك بالوصول إليها على عنوان البريد الإلكتروني في حسابك.')}</p>
    {!value.canReceive && <p className="operational-email__muted">{l('An account email address and access to operational alerts are required.', 'يلزم وجود عنوان بريد إلكتروني في الحساب وصلاحية الوصول إلى تنبيهات العمليات.')}</p>}
    <label className="operational-email__check"><input type="checkbox" data-operational-email-preference checked={selection.enabled}
      disabled={disabled || (!value.canReceive && !selection.enabled)}
      onChange={event => { setNotice(false); setDraft({ ...selection, enabled: event.target.checked }) }} />
      {l('Receive operational emails', 'تلقي رسائل تنبيهات العمليات')}</label>
    <label className="operational-email__language">
      {l('Email language', 'لغة البريد الإلكتروني')}
      <select className="field" data-operational-email-language value={selection.locale} disabled={disabled}
        onChange={event => { setNotice(false); setDraft({ ...selection, locale: event.target.value === 'ar' ? 'ar' : 'en' }) }}>
        <option value="en">English</option><option value="ar">العربية</option>
      </select>
    </label>
    {saveFailure != null && <p className="tr-error" role="alert">{describeFailure(saveFailure, locale)}</p>}
    {notice && <p className="tr-success" role="status">{l('Email preferences saved.', 'تم حفظ تفضيلات البريد الإلكتروني.')}</p>}
    <div className="tr-actions"><button className="primary" disabled={!canSave} type="submit">
      {l('Save preferences', 'حفظ التفضيلات')}</button></div>
  </form>
}

function AdministratorEmailSettings(scope: Context & { platformAdmin?: boolean }) {
  const { locale } = scope
  const base = endpoint(scope)
  const path = `${base}/settings`
  const { value, setValue, failure, reload } = useEmailData<Settings>(path)
  const [draft, setDraft] = useState<string[]>()
  const [pending, setPending] = useState<'save' | 'test'>()
  const [outcome, setOutcome] = useState<'saved' | 'sent'>()
  const [issue, setIssue] = useState<{ error: unknown; testing: boolean }>()
  const l = (en: string, ar: string) => label(locale, en, ar)
  const selection = draft ?? value?.events ?? []
  const dirty = !!value && (selection.length !== value.events.length || selection.some(key => !value.events.includes(key)))

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!value || !dirty || pending) return
    setPending('save')
    setIssue(undefined)
    setOutcome(undefined)
    try {
      setValue(await api<Settings>(path, body('PUT', { revision: value.revision, events: selection })))
      setDraft(undefined)
      setOutcome('saved')
    } catch (error) { setIssue({ error, testing: false }) }
    finally { setPending(undefined) }
  }

  async function sendTest() {
    if (pending || !value?.relayConfigured) return
    setPending('test')
    setIssue(undefined)
    setOutcome(undefined)
    try {
      await api(`${base}/test`, { method: 'POST' })
      setOutcome('sent')
    } catch (error) { setIssue({ error, testing: true }) }
    finally { setPending(undefined) }
  }

  return <Block title={l('Operational email alerts', 'تنبيهات العمليات بالبريد الإلكتروني')}
    text={l('Choose which events can email subscribed staff across the organisation.', 'اختر الأحداث التي يمكن أن ترسل بريداً إلكترونياً إلى الموظفين المشتركين في المؤسسة.')}>
    {!value ? <LoadEmail locale={locale} failure={failure} reload={reload} /> : <form className="operational-email" onSubmit={save} aria-busy={!!pending}>
      <p className="operational-email__relay" data-relay-configured={value.relayConfigured}>
        {value.relayConfigured ? l('Email relay configured', 'خادم البريد مُعَدّ')
          : scope.platformAdmin ? l('Configure SMTP before email delivery can start.', 'اضبط إعدادات SMTP قبل بدء إرسال البريد الإلكتروني.')
          : l('A platform administrator must configure the email relay before delivery can start.', 'يلزم أن يضبط مسؤول المنصة خادم البريد الإلكتروني قبل بدء الإرسال.')}
        {!value.relayConfigured && scope.platformAdmin && <> <a href={smtpSettingsLink}>
          {l('Open SMTP setup', 'فتح إعداد SMTP')}</a></>}
      </p>
      <fieldset className="operational-email__events" disabled={!!pending}>
        <legend>{l('Alert events', 'أحداث التنبيه')}</legend>
        {events.map(([key, en, ar]) => <label className="operational-email__check" key={key}>
          <input type="checkbox" data-operational-email-event={key} checked={selection.includes(key)} onChange={event => {
            setOutcome(undefined)
            setDraft(event.target.checked ? [...selection, key] : selection.filter(item => item !== key))
          }} />{l(en, ar)}
        </label>)}
      </fieldset>
      {issue && <p role="alert" className="tr-error">{describeFailure(issue.error, locale, issue.testing)}</p>}
      {outcome && <p role="status" className="tr-success">{outcome === 'saved' ? l('Alert events saved.', 'تم حفظ أحداث التنبيه.')
        : l('Test email sent to the address on your account.', 'أُرسلت رسالة الاختبار إلى عنوان البريد الإلكتروني في حسابك.')}</p>}
      <div className="tr-actions">
        <button type="submit" className="primary" disabled={!!pending || !dirty}>{l('Save alert events', 'حفظ أحداث التنبيه')}</button>
        <button type="button" className="secondary" data-operational-email-test disabled={!!pending || !value.relayConfigured}
          onClick={() => void sendTest()}>{l('Send test email to me', 'أرسل رسالة اختبار إلى بريدي')}</button>
        {issue?.error instanceof ApiError && issue.error.status === 409 && !issue.testing &&
          <button type="button" className="secondary" onClick={() => { setDraft(undefined); setIssue(undefined); reload() }}>{l('Reload', 'إعادة التحميل')}</button>}
      </div>
    </form>}
  </Block>
}
