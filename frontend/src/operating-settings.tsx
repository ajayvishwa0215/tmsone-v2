import { regionalDate, workspaceZone } from './regional'
import { useEffect, useId, useRef, useState, type FormEvent } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import type { ApplicationBranding } from './application-branding'
import { ApplicationLogoSettings } from './application-logo-settings'
import { fleetOwnership, fleetPay } from './fleet-management-model'
import { rateBases } from './commercial-rates-model'
import { CostAllocationRules } from './commercial-costing'
import { DispatchPolicySettings } from './dispatch-policy-settings'
import { OrganisationBranding } from './organisation-branding'
import { ApplicationCopyrightSettings } from './application-copyright-settings'
import { RecordHistoryButton } from './record-history'
import { SignInDesignSettings } from './sign-in-design-settings'
import { SsoSettings } from './sso-sign-in'
import { SmtpSettings } from './smtp-settings'
import { NumberSeriesSettings, TenantFeatureFlags, type FeatureFlag, type FeatureSettingsState } from './tenant-controls'
import { settingsAnchor, settingsLinks, settingsSection } from './workspace-search'
import { OperationalEmailWorkspace } from './operational-email'
import { body, errorText, formatLocale, label, optionalText, purposes, serviceOptions, textOf } from './transport-model'
import type { Choice, Locale } from './transport-model'
import { Block, choices, Empty, SelectField, TextArea, TextField } from './transport-ui'
import './operating-settings.css'

type Props = {
  tenantId: string; branchId: string; locale: Locale; permissions: string[]; onNavigate: (screen: string) => void
  platformAdmin: boolean
  operatingBranches: string[]
  organisationLogo: string | null | undefined
  onOrganisationLogoChange: (version: string | null) => void
}
type Organization = {
  dateFormat: string
  name: string; nameAr?: string; countryCode: string; currency: string; taxRate: number; timezone: string; defaultLocale: string
  taxRegistration?: string; registeredAddress?: string | null; fiscalStartMonth: number; leaseCostBasis: string
}
type Defaults = {
  dateFormat: string; taxRateOverride?: number | null
  defaultService: string; defaultPurpose: string; defaultOwnership: string; defaultDriverPay: string; defaultRateBasis: string
  fuelSurcharge: number; paymentTermsDays: number; independentApprover: boolean; approvalThreshold: number; settlementCycle: string
}
type Workspace = { organization: Organization; defaults: Defaults; canManageIam: boolean }
const locations = [
  { code:'AE',en:'United Arab Emirates',ar:'الإمارات العربية المتحدة',zone:'Asia/Dubai',currency:'AED' },
  { code:'SA',en:'Saudi Arabia',ar:'المملكة العربية السعودية',zone:'Asia/Riyadh',currency:'SAR' },
  { code:'OM',en:'Oman',ar:'عُمان',zone:'Asia/Muscat',currency:'OMR' },
  { code:'BH',en:'Bahrain',ar:'البحرين',zone:'Asia/Bahrain',currency:'BHD' },
  { code:'QA',en:'Qatar',ar:'قطر',zone:'Asia/Qatar',currency:'QAR' },
  { code:'MA',en:'Morocco',ar:'المغرب',zone:'Africa/Casablanca',currency:'MAD' },
  { code:'KW',en:'Kuwait',ar:'الكويت',zone:'Asia/Kuwait',currency:'KWD' },
  { code:'IN',en:'India',ar:'الهند',zone:'Asia/Kolkata',currency:'INR' },
  { code:'KE',en:'Kenya',ar:'كينيا',zone:'Africa/Nairobi',currency:'KES' },
]
const dateLocale = (locale: Locale) => formatLocale(locale)
const endpoint = ({tenantId,branchId}:Pick<Props,'tenantId'|'branchId'>) =>
  `/api/v1/tenants/${tenantId}/branches/${branchId}/settings/operating`

export function OperatingSettingsWorkspace(props: Props & {
  location: { hash: string }
  onFeatureSaved: (flag: FeatureFlag) => void
  featureSettings: FeatureSettingsState
  onBrandingChange?: (branding: ApplicationBranding, field: keyof ApplicationBranding) => void
  operationalEmailEnabled?: boolean
  canManageIam: boolean
}) {
  const { location, tenantId, branchId, locale, onFeatureSaved, featureSettings, operationalEmailEnabled, canManageIam, permissions } = props
  const section = settingsSection(location.hash)
  const l = (en: string, ar: string) => label(locale, en, ar)
  const sections = [
    { key: 'operating', name: l('Operating setup', 'إعدادات التشغيل') },
    { key: 'numbers', name: l('Number Series', 'تسلسل الأرقام') },
    { key: 'features', name: l('Feature Flags', 'مفاتيح الميزات') },
    { key: 'notifications', name: l('Notifications & Email', 'الإشعارات والبريد الإلكتروني') },
    ...(props.platformAdmin ? [{ key: 'global', name: l('Global Settings', 'الإعدادات العامة') }] as const : []),
  ] as const

  return <div className="tr-workspace">
    <nav className="panel settings-sections" aria-label={l('Setup sections', 'أقسام الإعدادات')}>
      {sections.map(item => <a key={item.key} href={settingsLinks[item.key]}
        aria-current={section === item.key ? 'page' : undefined}>{item.name}</a>)}
    </nav>
    {section === 'global' ? props.platformAdmin
      ? <GlobalSettings locale={locale} anchor={settingsAnchor(location.hash)} onBrandingChange={props.onBrandingChange} />
      : <Block title={l('Global Settings', 'الإعدادات العامة')}>
        <Empty locale={locale}>{l('Platform administrator access is required.', 'يتطلب هذا القسم صلاحية مسؤول المنصة.')}</Empty>
      </Block>
      : section === 'numbers' ? <NumberSeriesSettings tenantId={tenantId} locale={locale} />
      : !branchId ? <Block title={l('Branch access required', 'يتطلب الوصول إلى فرع')}>
        <Empty locale={locale}>{l('Select an assigned branch from the header.', 'اختر فرعاً مخصصاً لك من شريط العنوان.')}</Empty>
      </Block>
      : section === 'features' ? <TenantFeatureFlags tenantId={tenantId} branchId={branchId} locale={locale}
        settings={featureSettings} onSaved={onFeatureSaved} />
      : section === 'notifications' ? <OperationalEmailWorkspace tenantId={tenantId} branchId={branchId} locale={locale}
        platformAdmin={props.platformAdmin}
        enabled={operationalEmailEnabled} canConfigure={canManageIam && permissions.includes('settings.configure')} />
      : <OperatingSetup {...props} />}
  </div>
}

function GlobalSettings({ locale, anchor, onBrandingChange }: {
  locale: Locale
  anchor?: string
  onBrandingChange?: (branding: ApplicationBranding, field: keyof ApplicationBranding) => void
}) {
  useEffect(() => {
    if (!anchor) return
    const panel = document.getElementById(anchor)
    panel?.focus({ preventScroll: true })
    panel?.scrollIntoView({ block: 'start' })
  }, [anchor])

  return <div className="tr-workspace">
    <div id="smtp" tabIndex={-1} className="settings-search-target">
      <SmtpSettings locale={locale} />
    </div>
    <div id="product-logo" tabIndex={-1} className="settings-search-target">
      <ApplicationLogoSettings locale={locale} onBrandingChange={onBrandingChange} />
    </div>
    <div id="app-icon" tabIndex={-1} className="settings-search-target">
      <ApplicationLogoSettings locale={locale} kind="icon" onBrandingChange={onBrandingChange} />
    </div>
    <div id="copyright" tabIndex={-1} className="settings-search-target">
      <ApplicationCopyrightSettings locale={locale} onBrandingChange={onBrandingChange} />
    </div>
  </div>
}

function OperatingSetup(props: Props & { location: { hash: string } }) {
  const { tenantId, branchId, locale, permissions, onNavigate, operatingBranches } = props
  const tenantBase=`/api/v1/tenants/${tenantId}`
  const branchBase=`${tenantBase}/branches/${branchId}`
  const path=endpoint(props)
  const l=(en:string,ar:string) => label(locale,en,ar)
  const [workspace,setWorkspace]=useState<Workspace>()
  const [error,setError]=useState('')
  const [retry,setRetry]=useState(0)
  const canSeeAllocation=permissions.includes('finance.view')
  const canViewHistory=permissions.includes('settings.view') && permissions.includes('audit.history')

  useEffect(() => {
    let active=true
    api<Workspace>(path).then(result => {
      if(active){setWorkspace(result);setError('')}
    }).catch(reason => {if(active)setError(errorText(reason,locale))})
    return () => {active=false}
  },[path,retry,locale])

  const settingsLoaded = !!workspace
  useEffect(() => {
    const anchor = settingsAnchor(props.location.hash)
    if (!settingsLoaded || !anchor) return
    const panel = document.getElementById(anchor)
    panel?.focus({ preventScroll: true })
    panel?.scrollIntoView({ block: 'start' })
  }, [props.location, settingsLoaded])

  if (!workspace) return <Block title={l('Operating setup','إعدادات التشغيل')}>
    <Empty locale={locale}>{error || l('Loading settings…','جارٍ تحميل الإعدادات…')}</Empty>
    {error && <button type="button" className="secondary" onClick={() => setRetry(n => n+1)}>{l('Retry','إعادة المحاولة')}</button>}
  </Block>

  const links = [
    { permission:'iam.view', target:'Branches & Access', title:l('Branches and access','الفروع والوصول') },
    { permission:'fleet.view', target:'Compliance & Safety', title:l('Fleet compliance rules','قواعد امتثال الأسطول') },
    { permission:'finance.view', target:'Rates & Contracts', title:l('Rate and accessorial rules','قواعد الأسعار والخدمات الإضافية') },
    { permission:'finance.view', target:'Job Costing & Allocation', title:l('Job costing ledger','سجل تكاليف المهام') },
    { permission:'finance.view', target:'Driver & Carrier Settlements', title:l('Settlement policies and records','سياسات وسجلات التسويات') },
  ].filter(item => permissions.includes(item.permission))

  const process=<WorkflowRules locale={locale} permissions={permissions} onNavigate={onNavigate}/>
  return <div className="tr-workspace operating-settings settings-reference">
    {canViewHistory && <div className="tr-actions">
      <RecordHistoryButton base={tenantBase} kind="TENANT" id={tenantId} locale={locale}
        label={l('Organization history','سجل المؤسسة')} title={workspace.organization.name}
        timeZone={workspace.organization.timezone}/>
      <RecordHistoryButton base={branchBase} kind="SETTINGS" id={branchId} locale={locale}
        label={l('Branch settings history','سجل إعدادات الفرع')}
        timeZone={workspaceZone()}/>
    </div>}
    <div id="branding" tabIndex={-1} className="settings-search-target">
      <OrganisationBranding tenantId={tenantId} locale={locale} logo={props.organisationLogo}
        onChange={props.onOrganisationLogoChange}
        canEdit={permissions.includes('settings.configure') && workspace.canManageIam} />
    </div>
    <div id="sign-in-design" tabIndex={-1} className="settings-search-target">
      <SignInDesignSettings locale={locale} />
    </div>
    {workspace.canManageIam && permissions.includes('settings.configure') &&
      <div id="single-sign-on" tabIndex={-1} className="settings-search-target"><SsoSettings locale={locale} /></div>}
    {canSeeAllocation && <aside className="settings-rule-note">
      <p><strong>{l('Profitability rule','قاعدة الربحية')}</strong>{' · '}
        {l('Allocate each cost once across trip and truck. The truck profitability report rolls up both shares.',
          'وزّع كل تكلفة مرة واحدة بين الرحلة والشاحنة. يجمع تقرير ربحية الشاحنة الحصتين.')}</p>
      <a href="#setup/tmsone-allocation-settings">{l('Cost allocation rules','قواعد توزيع التكلفة')}</a>
    </aside>}
    <div id="company-settings" tabIndex={-1} className="settings-search-target">
      <SettingsRuleCards path={path} locale={locale} workspace={workspace} operatingBranches={operatingBranches}
        canConfigure={permissions.includes('settings.configure')} onSaved={patch=>setWorkspace(current=>current && {...current,...patch})}/>
    </div>
    <div id="dispatch-policy" tabIndex={-1} className="settings-search-target">
      <DispatchPolicySettings base={branchBase+'/transport'} locale={locale}
        canConfigure={permissions.includes('settings.configure')} canViewHistory={canViewHistory}
        timeZone={workspaceZone()}/>
    </div>
    {canSeeAllocation && <div id="tmsone-allocation-settings" tabIndex={-1} className="settings-allocation settings-search-target">
      <CostAllocationRules tenantId={tenantId} branchId={branchId} locale={locale} permissions={permissions}
        currency={workspace.organization.currency} afterRules={process}
        onViewProfitability={()=>onNavigate('Profitability')} />
    </div>}
    {!canSeeAllocation && process}
    {links.length > 0 && <Block title={l('Related settings','الإعدادات المرتبطة')}>
      <div className="tr-actions">{links.map(item => <button type="button" key={item.target} className="secondary"
        onClick={() => onNavigate(item.target)}>{item.title}</button>)}</div>
    </Block>}
  </div>
}

function SettingsRuleCards({ path,locale,workspace,operatingBranches,canConfigure,onSaved }: {
  path:string; locale:Locale; workspace:Workspace; operatingBranches:string[]; canConfigure:boolean;
  onSaved:(value:Partial<Workspace>)=>void
}) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const {organization,defaults}=workspace
  const canEditOrganization=canConfigure && workspace.canManageIam
  const organizationId=useId()
  const branchId=useId()
  const organizationForm=useRef<HTMLFormElement>(null)
  const branchForm=useRef<HTMLFormElement>(null)
  const [busy,setBusy]=useState(false)
  const [error,setError]=useState('')
  const [message,setMessage]=useState('')
  const formats = <>
    <option value="AUTO">{locale==='fr'?'Format régional':l('Regional format','التنسيق الإقليمي')}</option>
    <option value="DMY">DD/MM/YYYY</option>
    <option value="MDY">MM/DD/YYYY</option>
    <option value="ISO">YYYY-MM-DD</option>
  </>
  const zones=[...new Set([...locations.map(item=>item.zone),organization.timezone,'UTC',...Intl.supportedValuesOf('timeZone')])]
  const currencies=[...new Set([...locations.map(item=>item.currency),'USD','EUR',organization.currency])]
  const organizationControl={form:organizationId,disabled:!canEditOrganization || busy}
  const branchControl={form:branchId,disabled:!canConfigure || busy}

  async function save(event:FormEvent<HTMLFormElement>, section:'organization'|'branch') {
    event.preventDefault()
    if (busy || (section==='organization' ? !canEditOrganization : !canConfigure)) return
    const form=new FormData(event.currentTarget)
    setBusy(true)
    setError('')
    setMessage('')
    try {
      if (section==='organization') {
        const saved=await api<Organization>(path+'/organization',body('PUT',{
          name:textOf(form,'name'),nameAr:optionalText(form,'nameAr'),countryCode:textOf(form,'countryCode'),
          dateFormat:textOf(form,"dateFormat"),currency:textOf(form,'currency'),taxRate:Number(form.get('taxRate')),timezone:textOf(form,'timezone'),
          defaultLocale:textOf(form,'defaultLocale'),taxRegistration:optionalText(form,'taxRegistration'),
          registeredAddress:textOf(form,'registeredAddress'),
          fiscalStartMonth:Number(form.get('fiscalStartMonth')),leaseCostBasis:textOf(form,'leaseCostBasis'),
        }))
        onSaved({organization:saved})
        window.dispatchEvent(new Event("regional-settings-saved"))
        setMessage(l('Organization settings saved.','تم حفظ إعدادات المؤسسة.'))
      } else {
        const saved=await api<Defaults>(path+'/branch',body('PUT',{
          dateFormat:textOf(form,"branchDateFormat"),taxRateOverride:textOf(form,"taxRateOverride") || null,
          defaultService:textOf(form,'defaultService'),defaultPurpose:textOf(form,'defaultPurpose'),defaultOwnership:textOf(form,'defaultOwnership'),
          defaultDriverPay:textOf(form,'defaultDriverPay'),defaultRateBasis:textOf(form,'defaultRateBasis'),fuelSurcharge:Number(form.get('fuelSurcharge')),
          paymentTermsDays:Number(form.get('paymentTermsDays')),independentApprover:form.has('independentApprover'),
          approvalThreshold:Number(form.get('approvalThreshold')),settlementCycle:textOf(form,'settlementCycle'),
        }))
        onSaved({defaults:saved})
        window.dispatchEvent(new Event("regional-settings-saved"))
        setMessage(l('Branch defaults saved.','تم حفظ إعدادات الفرع.'))
      }
    } catch(reason) {
      setError(errorText(reason,locale))
    } finally {
      setBusy(false)
    }
  }

  return <div id="tmsone-operating-settings" className="settings-reference-rules prototype-form">
    <form ref={organizationForm} id={organizationId} onSubmit={event=>void save(event,'organization')}/>
    <form ref={branchForm} id={branchId} onSubmit={event=>void save(event,'branch')}/>
    <div className="settings-reference-grid" aria-busy={busy}>
      <Block title={l('1 · Company, region & tax','١ · الشركة والمنطقة والضريبة')} className="settings-reference-card">
        <div className="settings-field-grid">
          <SelectField title={l('Operating country / tax jurisdiction','دولة التشغيل / الاختصاص الضريبي')} name="countryCode"
            defaultValue={organization.countryCode} {...organizationControl}>
            {locations.map(item=><option value={item.code} key={item.code}>{label(locale, item.en, item.ar)}</option>)}
          </SelectField>
          <TextField title={l('Operating branches','فروع التشغيل')} value={operatingBranches.join(l(', ','، ')) || '—'} readOnly/>
          <SelectField title={l('Base currency','العملة الأساسية')} name="currency" defaultValue={organization.currency} {...organizationControl}>
            {currencies.map(value=><option key={value}>{value}</option>)}
          </SelectField>
          <TextField title={l('Tax registration number','رقم التسجيل الضريبي')} name="taxRegistration" maxLength={40}
            defaultValue={organization.taxRegistration} {...organizationControl}/>
          <TextField title={l('Default tax rate %','نسبة الضريبة الافتراضية')} type="number" name="taxRate" min={0} max={100} step={0.0001}
            defaultValue={organization.taxRate} required {...organizationControl}/>
          <SelectField title={locale==='fr'?'Format de date de l’organisation':l('Organisation date format','تنسيق تاريخ المؤسسة')}
            name="dateFormat" defaultValue={organization.dateFormat} {...organizationControl}>{formats}</SelectField>
          <SelectField title={locale==='fr'?'Format de date de l’agence':l('Branch date format','تنسيق تاريخ الفرع')}
            name="branchDateFormat" defaultValue={defaults.dateFormat} {...branchControl}>
            <option value="INHERIT">{locale==='fr'?'Selon l’organisation':l('Use organisation format','استخدام تنسيق المؤسسة')}</option>
            {formats}
          </SelectField>
          <TextField title={locale==='fr'?'Taxe de l’agence (%) · vide pour hériter':l('Branch tax % · blank to inherit','ضريبة الفرع ٪ · اتركها فارغة لوراثة النسبة')}
            name="taxRateOverride" type="number" min={0} max={100} step={0.0001} placeholder={String(organization.taxRate)}
            defaultValue={defaults.taxRateOverride ?? ''} {...branchControl} disabled={!canEditOrganization || busy}/>
          <SelectField title={l('Fiscal year starts in','بداية السنة المالية')} name="fiscalStartMonth" defaultValue={organization.fiscalStartMonth} {...organizationControl}>
            {Array.from({length:12},(_,index)=><option key={index} value={index+1}>
              {regionalDate(dateLocale(locale),{month:'long',timeZone:'UTC'}).format(new Date(Date.UTC(2026,index,1)))}
            </option>)}
          </SelectField>
          <TextArea title={appText(locale,'Seller registered address','العنوان المسجل للبائع','Adresse enregistrée du vendeur')}
            name="registeredAddress" maxLength={500} rows={2}
            defaultValue={organization.registeredAddress ?? ''} {...organizationControl}/>
        </div>
        <details className="settings-secondary-fields">
          <summary>{l('Organization identity and locale','هوية المؤسسة واللغة')}</summary>
          <div className="settings-field-grid">
            <TextField title={l('Organization name','اسم المؤسسة')} name="name" defaultValue={organization.name} maxLength={180} required {...organizationControl}
              onInvalid={event=>{const details=event.currentTarget.closest('details'); if(details) details.open=true}}/>
            <TextField title={l('Organization name in Arabic','اسم المؤسسة بالعربية')} name="nameAr" defaultValue={organization.nameAr} maxLength={180} {...organizationControl}/>
            <SelectField title={l('Organization time zone','المنطقة الزمنية للمؤسسة')} name="timezone" defaultValue={organization.timezone} {...organizationControl}>
              {zones.map(value=><option key={value}>{value}</option>)}
            </SelectField>
            <SelectField title={l('Default language','اللغة الافتراضية')} name="defaultLocale" defaultValue={organization.defaultLocale} {...organizationControl}>
              <option value="en">English</option><option value="ar">العربية</option><option value="fr">Français</option>
            </SelectField>
          </div>
        </details>
      </Block>
      <Block title={l('2 · Fleet model & job types','٢ · نموذج الأسطول وأنواع المهام')} className="settings-reference-card">
        <SettingsChoices title={l('Default vehicle ownership','ملكية المركبة الافتراضية')} name="defaultOwnership"
          options={fleetOwnership} current={defaults.defaultOwnership} locale={locale} {...branchControl}/>
        <SelectField title={l('Lease cost policy','سياسة تكلفة الإيجار')} name="leaseCostBasis" defaultValue={organization.leaseCostBasis} {...organizationControl}>
          <option value="MONTHLY">{l('Monthly','شهري')}</option>
          <option value="PER_KM">{l('Per kilometre','لكل كيلومتر')}</option>
          <option value="FIXED">{l('Fixed','ثابت')}</option>
        </SelectField>
        <SettingsChoices title={l('Default order service','خدمة الطلب الافتراضية')} name="defaultService"
          options={serviceOptions} current={defaults.defaultService} locale={locale} {...branchControl}/>
        <SelectField title={l('Default trip purpose','غرض الرحلة الافتراضي')} name="defaultPurpose" defaultValue={defaults.defaultPurpose} {...branchControl}>
          {choices(purposes,locale,defaults.defaultPurpose)}
        </SelectField>
      </Block>
      <Block title={l('3 · Commercial, driver pay & settlement','٣ · الشؤون التجارية وأجور السائقين والتسويات')} className="settings-reference-card">
        <div className="settings-field-grid">
          <SelectField title={l('Customer rate basis','أساس سعر العميل')} name="defaultRateBasis" defaultValue={defaults.defaultRateBasis} {...branchControl}>
            {choices(rateBases,locale,defaults.defaultRateBasis)}
          </SelectField>
          <TextField title={l('Default fuel surcharge %','نسبة رسوم الوقود الافتراضية')} name="fuelSurcharge" type="number"
            min={0} max={100} step={0.0001} defaultValue={defaults.fuelSurcharge} required {...branchControl}/>
          <SelectField title={l('Driver pay basis','أساس أجر السائق')} name="defaultDriverPay" defaultValue={defaults.defaultDriverPay} {...branchControl}>
            {choices(fleetPay,locale,defaults.defaultDriverPay)}
          </SelectField>
          <SelectField title={l('Settlement cycle','دورة التسوية')} name="settlementCycle" defaultValue={defaults.settlementCycle} {...branchControl}>
            <option value="PER_TRIP_CLOSE">{l('Per trip close','عند إغلاق الرحلة')}</option>
            <option value="DAILY">{l('Daily','يومي')}</option>
            <option value="WEEKLY">{l('Weekly, ending Sunday','أسبوعي حتى الأحد')}</option>
            <option value="BIWEEKLY">{l('Every two weeks','كل أسبوعين')}</option>
            <option value="MONTHLY">{l('Month end','نهاية الشهر')}</option>
          </SelectField>
          <TextField title={l('Invoice payment terms in days','شروط دفع الفاتورة بالأيام')} name="paymentTermsDays" type="number"
            min={0} max={365} defaultValue={defaults.paymentTermsDays} required {...branchControl}/>
        </div>
      </Block>
      <Block title={l('4 · Approval controls','٤ · ضوابط الاعتماد')} className="settings-reference-card">
        <TextField title={l('Independent approval threshold','حد الاعتماد المستقل')+' · '+organization.currency} name="approvalThreshold" type="number"
          min={0} step={0.01} defaultValue={defaults.approvalThreshold} required {...branchControl}/>
        <label className="settings-check">
          <input type="checkbox" name="independentApprover" defaultChecked={defaults.independentApprover} {...branchControl}/>
          {l('Require a different reviewer at the threshold','اشتراط مراجع مختلف عند الحد')}
        </label>
        <p className="settings-rule-note">{l('Applies to invoices and settlements at or above this amount.','ينطبق على الفواتير والتسويات عند هذا المبلغ أو أعلى.')}</p>
      </Block>
    </div>
    {error && <p role="alert" className="tr-error">{error}</p>}
    {message && <p role="status" className="tr-success">{message}</p>}
    {canConfigure && <div className="settings-save-bar">
      <button type="button" className="secondary" disabled={busy} onClick={()=>{
        organizationForm.current?.reset()
        branchForm.current?.reset()
        setError('')
        setMessage('')
      }}>{l('Discard unsaved defaults','تجاهل الإعدادات غير المحفوظة')}</button>
      {canEditOrganization && <button type="submit" className="secondary" form={organizationId} disabled={busy}>{l('Save organization','حفظ إعدادات المؤسسة')}</button>}
      <button type="submit" className="primary" form={branchId} disabled={busy}>{l('Save branch defaults','حفظ إعدادات الفرع')}</button>
    </div>}
  </div>
}

function SettingsChoices({ title,name,options,current,locale,form,disabled }: {
  title:string; name:string; options:Choice[]; current:string; locale:Locale; form:string; disabled:boolean
}) {
  const values=options.some(option=>option.value===current) ? options : [
    ...options,{value:current,en:current.replaceAll('_',' '),ar:current.replaceAll('_',' ')},
  ]
  return <fieldset className="settings-choice-group">
    <legend>{title}</legend>
    <div className="settings-chips">
      {values.map(option=><label key={option.value} className="settings-check">
        <input name={name} type="radio" value={option.value} defaultChecked={option.value===current} required form={form} disabled={disabled}/>
        {label(locale, option.en, option.ar)}
      </label>)}
    </div>
  </fieldset>
}

function WorkflowRules({locale,permissions,onNavigate}:Pick<Props,'locale'|'permissions'|'onNavigate'>) {
  const l=(en:string,ar:string)=>label(locale,en,ar)
  const rules=[
    {name:l('Vehicle and driver dispatch checks','التحقق من جاهزية المركبة والسائق'),target:'Dispatch & Trips',permission:'transport.view'},
    {name:l('Delivery proof and trip closure','إثبات التسليم وإغلاق الرحلة'),target:'Tracking & POD',permission:'transport.view'},
    {name:l('Customer invoice approval','اعتماد فاتورة العميل'),target:'Customer Billing',permission:'finance.view'},
    {name:l('Driver and carrier settlement approval','اعتماد تسويات السائقين والناقلين'),target:'Driver & Carrier Settlements',permission:'finance.view'},
    {name:l('Trip and truck profitability','ربحية الرحلة والشاحنة'),target:'Profitability',permission:'finance.view'},
  ]
  const visible=rules.filter(rule=>permissions.includes(rule.permission))
  return <Block title={l('6 · Module process & close-out rules','٦ · إجراءات الوحدات وقواعد الإغلاق')} className="settings-reference-card"
    text={l('Review the active controls and open the workflow that applies them.','راجع الضوابط النشطة وافتح سير العمل الذي يطبقها.')}>
    <div className="settings-chips">
      {visible.map(rule=><button key={rule.target} type="button" className="settings-check settings-rule-link" onClick={()=>onNavigate(rule.target)}>
        <span aria-hidden="true">✓</span>{rule.name}
      </button>)}
    </div>
    {!visible.length && <p className="tr-note">{l('Workflow checkpoints are enforced when records are dispatched, closed or approved.','تُطبق ضوابط سير العمل عند إرسال السجلات أو إغلاقها أو اعتمادها.')}</p>}
  </Block>
}
