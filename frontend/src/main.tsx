import { useWorkspaceRegion } from './regional'
import React, { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react'
import { createRoot } from 'react-dom/client'
import { api, ApiError, sessionUnavailableEvent } from './api'
import { appText, isLocale, readAppLocale, saveAppLocale } from './app-locale'
import { applicationBrandingPath, applicationIconPath, applicationLogoPath, defaultApplicationCopyright,
  defaultApplicationIcon, type ApplicationBranding } from './application-branding'
import { BranchesWorkspace } from './branches'
import { ChangePasswordDrawer } from './change-password'
import { InstallAppAction } from './install-app'
import { AnalyticsReportsWorkspace } from './analytics-reports'
import { ControlTowerWorkspace } from './control-tower'
import { IntegrationCenterWorkspace, SystemHealthWorkspace } from './integration-center'
import { MasterDataWorkspace } from './master-data'
import { MasterAccounting } from './master-accounting'
import { OperatingSettingsWorkspace } from './operating-settings'
import { AccountEmailSettingsDrawer } from './operational-email'
import { brandingPath, organisationLogoUrl } from './organisation-branding'
import { featureSettingsNotification, featureSettingsPath, type EnabledFeatures, type FeatureSettings } from './tenant-controls'
import { findWorkspaceMatches, isSettingsHash, normalizeSearch, screenSynonyms, searchableSettings, settingsLinks, settingsSection } from './workspace-search'
import { AuditTrailWorkspace } from './audit-trail'
import type { AuditRecordLink, AuditTrailFilters } from './audit-trail'
import { DigitalCustomerWorkspace } from './digital-customer'
import { DigitalCarrierWorkspace } from './digital-carrier'
import { DigitalDriverWorkspace } from './digital-driver'
import { DigitalDocumentWorkspace } from './digital-documents'
import { DigitalPartnerWorkspace } from './digital-partners'
import { DocumentDesignerWorkspace } from './document-designer'
import { DocumentIntakeWorkspace } from './document-intake'
import { DynaAssistant } from './dyna-assistant'
import type { DynaSurface } from './dyna-assistant'
import { digitalUrl } from './digital-shared'
import type { DigitalActor } from './digital-shared'
import { CommercialRatesWorkspace } from './commercial-rates'
import { CommercialBillingWorkspace } from './commercial-billing'
import { CommercialCostingWorkspace } from './commercial-costing'
import { CommercialPerformanceWorkspace } from './commercial-performance'
import type { CostFocus } from './commercial-shared'
import { FuelWorkspace } from './fleet-fuel'
import { LifecycleWorkspace } from './fleet-lifecycle'
import { FleetManagementWorkspace } from './fleet-management'
import { TyresWorkspace } from './fleet-tyres'
import { WorkshopPartsWorkspace } from './fleet-workshop'
import { MembersWorkspace, RolesWorkspace } from './iam'
import { PasswordRecovery } from './recovery'
import { SignIn, type Credentials } from './sign-in'
import { offerPasswordSave } from './sign-in-credentials'
import { readRememberedUsername, writeRememberedUsername } from './stored-preferences'
import { PrototypeHero } from './prototype-workspace'
import { TransportWorkspace } from './transport'
import { TenantEditor, type TenantRow } from './tenant-editor'
import { TenantGroupsDrawer } from './tenant-groups'
import { TenantRegister } from './tenant-register'
import { WorkspaceNavigation, useWorkspaceRail, workspaceGroupLabel } from './workspace-navigation'
import { WorkspaceWorkflow, workflowScreens } from './workspace-workflow'
import { WorkspaceNotifications } from './workspace-notifications'
import { TeamChat } from './team-chat'
import { WorkspaceThemeButton } from './workspace-theme'
import { FullscreenAction, LanguagePicker, ScopePicker, ShellGlyph, WorkspaceAccount, WorkspaceHelp } from './workspace-shell'
import { WorkspaceSearch, type WorkspaceSearchResult } from './workspace-search-palette'
import { documentSearchResult, useWorkspaceDocuments, type SearchDocument } from './workspace-document-search'
import { label as translatedLabel, type Locale } from './transport-model'
import { GridLayoutEnabled, GridLayoutScope } from './grid-column-layout'
import { GridFeatureAccess } from './grid-advanced-controls'
import './styles.css'
import './auth.css'
import './workspace-polish.css'
import './workspace-shell.css'

type TransportPage = 'projects' | 'orders' | 'loads' | 'routes' | 'trips' | 'tracking'
const transportScreen = {
  projects: 'Projects & Jobs', orders: 'Orders', loads: 'Loads & Planning', routes: 'Route Optimization', trips: 'Dispatch & Trips', tracking: 'Tracking & POD',
} as const satisfies Record<TransportPage, string>
type TransportScreen = typeof transportScreen[TransportPage]
type FleetPage = 'vehicles' | 'drivers' | 'compliance' | 'lifecycle' | 'workshop' | 'parts' | 'tyres' | 'fuel'
const fleetScreen = {
  vehicles: 'Vehicles & Availability', drivers: 'Drivers', compliance: 'Compliance & Safety', lifecycle: 'Lifecycle Costs',
  workshop: 'Workshop & Maintenance', parts: 'Spare Parts', tyres: 'Tyres', fuel: 'Fuel',
} as const satisfies Record<FleetPage, string>
type FleetScreen = typeof fleetScreen[FleetPage]
const commercialScreen = {
  rates: 'Rates & Contracts', billing: 'Customer Billing', settlements: 'Driver & Carrier Settlements',
  costing: 'Job Costing & Allocation', profitability: 'Profitability', leakage: 'Revenue Leakage',
} as const
type CommercialPage = keyof typeof commercialScreen
type CommercialScreen = typeof commercialScreen[CommercialPage]
const digitalPages = {
  'Customer Portal': 'CUSTOMER', 'Carrier Network': 'CARRIER', 'Driver Workspace': 'DRIVER',
  'Document Center': 'DOCUMENTS', 'Partner Access': 'ACCOUNTS',
} as const
type DigitalScreen = keyof typeof digitalPages
type ControlPage = 'overview' | 'role' | 'live' | 'forecast'
const controlPages = {
  'Command Center': 'overview', 'Role Dashboard': 'role', 'Live Operations': 'live', 'AI & Forecasting': 'forecast',
} as const satisfies Record<string, ControlPage>
type Screen = TransportScreen | FleetScreen | CommercialScreen | DigitalScreen | keyof typeof controlPages | 'Tenants' | 'Roles & Permissions' | 'Tenant Users' | 'Branches & Access' | 'System Health' | 'Reports & Analytics' | 'Document Designer' | 'Document Intake' | 'Integration Center' | 'Setup & Configuration' | 'Audit Trail' | 'Master Data' | 'Accounting Mappings'
type Tenant = TenantRow & { dateFormat?: string }
type Branch = { id: string; code: string; name: string; nameAr: string | null; timezone: string; dateFormat?: string }
type TenantScope = { activeTenantId: string; activeBranchId: string; branches: Branch[]; permissions: string[]; canManageIam: boolean }
type Session = TenantScope & { id: string; username: string; displayName: string; platformAdmin: boolean; tenants: Tenant[]; signedInAt?: number }
type LoginChallenge = { kind: 'password' | 'sso'; id: string }
type LoginIssue = 'capacity' | 'ended' | 'confirmationExpired'

const transportPages: Partial<Record<Screen, TransportPage>> = {
  'Projects & Jobs': 'projects', Orders: 'orders', 'Loads & Planning': 'loads', 'Route Optimization': 'routes', 'Dispatch & Trips': 'trips', 'Tracking & POD': 'tracking',
}
const fleetPages: Partial<Record<Screen, FleetPage>> = {
  'Vehicles & Availability': 'vehicles', Drivers: 'drivers', 'Compliance & Safety': 'compliance', 'Lifecycle Costs': 'lifecycle',
  'Workshop & Maintenance': 'workshop', 'Spare Parts': 'parts', Tyres: 'tyres', Fuel: 'fuel',
}
const commercialPages: Partial<Record<Screen, CommercialPage>> = {
  'Rates & Contracts': 'rates', 'Customer Billing': 'billing', 'Driver & Carrier Settlements': 'settlements',
  'Job Costing & Allocation': 'costing', Profitability: 'profitability', 'Revenue Leakage': 'leakage',
}
const startScreen = (): Screen => {
  if (window.location.hash === '#role-dashboard') return 'Role Dashboard'
  if (window.location.hash === '#live-operations') return 'Live Operations'
  if (window.location.hash === '#projects') return 'Projects & Jobs'
  if (window.location.hash === '#driver-workspace') return 'Driver Workspace'
  if (window.location.hash.startsWith('#transport-tracking/')) return 'Tracking & POD'
  if (window.location.hash === '#ask-tmsone') return 'AI & Forecasting'
  if (isSettingsHash(window.location.hash)) return 'Setup & Configuration'
  if (window.location.hash === '#document-designer') return 'Document Designer'
  if (window.location.hash === '#document-intake') return 'Document Intake'
  if (window.location.hash === '#master-data') return 'Master Data'
  if (window.location.hash === '#accounting-mappings') return 'Accounting Mappings'
  if (window.location.hash === '#audit-trail') return 'Audit Trail'
  return window.location.hash === '#reports' ? 'Reports & Analytics' : 'Command Center'
}

const screenPermission: Record<Screen, string | 'platform'> = {
  'Command Center': 'control_tower.view',
  'Role Dashboard': 'control_tower.view',
  'AI & Forecasting': 'control_tower.view',
  'Live Operations': 'control_tower.view',
  'Tenants': 'platform',
  'Roles & Permissions': 'iam.view',
  'Tenant Users': 'iam.view',
  'Branches & Access': 'iam.view',
  'System Health': 'platform',
  Orders: 'transport.view',
  'Projects & Jobs': 'transport.view',
  'Loads & Planning': 'transport.view',
  'Route Optimization': 'transport.view',
  'Dispatch & Trips': 'transport.view',
  'Tracking & POD': 'transport.view',
  'Vehicles & Availability': 'fleet.view', Drivers: 'fleet.view', 'Compliance & Safety': 'fleet.view', 'Lifecycle Costs': 'fleet.view',
  'Workshop & Maintenance': 'fleet_care.view', 'Spare Parts': 'fleet_care.view', Tyres: 'fleet_care.view', Fuel: 'fleet_care.view',
  'Rates & Contracts': 'finance.view', 'Customer Billing': 'finance.view', 'Driver & Carrier Settlements': 'finance.view',
  'Job Costing & Allocation': 'finance.view', Profitability: 'finance.view', 'Revenue Leakage': 'finance.view',
  'Customer Portal': 'digital.view', 'Carrier Network': 'digital.view', 'Driver Workspace': 'digital.view',
  'Document Center': 'digital.view', 'Partner Access': 'digital.configure',
  'Document Designer': 'digital.configure',
  'Document Intake': 'digital.view',
  'Reports & Analytics': 'analytics.view',
  'Integration Center': 'integrations.view',
  'Master Data': 'settings.view',
  'Accounting Mappings': 'finance.view',
  'Setup & Configuration': 'settings.view',
  'Audit Trail': 'audit.trail.view',
}

const helpChapter: Record<Screen, string> = {
  'Command Center': 'executive-dashboard',
  'Role Dashboard': 'role-dashboard',
  'AI & Forecasting': 'ai-forecasting',
  'Live Operations': 'live-operations',
  'Tenants': 'tenants',
  'Roles & Permissions': 'roles',
  'Tenant Users': 'tenant-users',
  'Branches & Access': 'branches',
  'System Health': 'system-health',
  'Orders': 'orders',
  'Projects & Jobs': 'projects',
  'Loads & Planning': 'loads',
  'Route Optimization': 'routes',
  'Dispatch & Trips': 'trips',
  'Tracking & POD': 'tracking',
  'Vehicles & Availability': 'vehicles-availability',
  'Drivers': 'drivers',
  'Compliance & Safety': 'compliance-safety',
  'Lifecycle Costs': 'lifecycle-costs',
  'Workshop & Maintenance': 'workshop-maintenance',
  'Spare Parts': 'spare-parts',
  'Tyres': 'tyres',
  'Fuel': 'fuel',
  'Rates & Contracts': 'rates-contracts',
  'Customer Billing': 'customer-billing',
  'Driver & Carrier Settlements': 'settlements',
  'Job Costing & Allocation': 'costing',
  'Profitability': 'profitability',
  'Revenue Leakage': 'revenue-leakage',
  'Customer Portal': 'customer-portal',
  'Carrier Network': 'carrier-network',
  'Driver Workspace': 'driver-workspace',
  'Document Center': 'document-center',
  'Partner Access': 'partner-access',
  'Document Designer': 'document-designer',
  'Document Intake': 'document-intake',
  'Reports & Analytics': 'reports',
  'Integration Center': 'integration-center',
  'Master Data': 'master-data',
  'Accounting Mappings': 'accounting-mappings',
  'Setup & Configuration': 'setup',
  'Audit Trail': 'audit-trail',
}

const arabicScreen: Record<Screen, string> = {
  'Command Center': 'مركز القيادة',
  'Role Dashboard': 'لوحة الدور',
  'AI & Forecasting': 'التوصيات والتنبؤ',
  'Live Operations': 'العمليات المباشرة',
  'Tenants': 'المستأجرون',
  'Roles & Permissions': 'الأدوار والصلاحيات',
  'Tenant Users': 'مستخدمو المستأجر',
  'Branches & Access': 'الفروع وصلاحيات الوصول',
  'System Health': 'حالة النظام',
  Orders: 'الطلبات',
  'Projects & Jobs': 'المشاريع والمهام',
  'Loads & Planning': 'الحمولات والتخطيط',
  'Route Optimization': 'تحسين المسارات',
  'Dispatch & Trips': 'الإرسال والرحلات',
  'Tracking & POD': 'التتبع وإثبات التسليم',
  'Vehicles & Availability': 'المركبات والتوفر', Drivers: 'السائقون', 'Compliance & Safety': 'الامتثال والسلامة',
  'Lifecycle Costs': 'تكاليف دورة الحياة', 'Workshop & Maintenance': 'الورشة والصيانة',
  'Spare Parts': 'قطع الغيار', Tyres: 'الإطارات', Fuel: 'الوقود',
  'Rates & Contracts': 'الأسعار والعقود', 'Customer Billing': 'فوترة العملاء', 'Driver & Carrier Settlements': 'تسويات السائقين والناقلين',
  'Job Costing & Allocation': 'تكاليف المهام وتوزيعها', Profitability: 'الربحية', 'Revenue Leakage': 'فاقد الإيرادات',
  'Customer Portal': 'بوابة العملاء', 'Carrier Network': 'شبكة الناقلين', 'Driver Workspace': 'مساحة عمل السائق',
  'Document Center': 'مركز المستندات', 'Partner Access': 'وصول الشركاء',
  'Document Designer': 'مصمم المستندات',
  'Document Intake': 'استقبال المستندات',
  'Reports & Analytics': 'التقارير والتحليلات',
  'Integration Center': 'مركز التكامل',
  'Master Data': 'البيانات الرئيسية',
  'Accounting Mappings': 'الربط المحاسبي',
  'Setup & Configuration': 'الإعدادات والتهيئة',
  'Audit Trail': 'سجل التدقيق',
}
const frenchScreen: Record<Screen, string> = {
  'Command Center': 'Tableau de bord de direction',
  'Role Dashboard': 'Tableau de bord par rôle',
  'AI & Forecasting': 'IA et prévisions',
  'Live Operations': 'Opérations en direct',
  'Tenants': 'Organisations',
  'Roles & Permissions': 'Rôles et autorisations',
  'Tenant Users': 'Utilisateurs de l’organisation',
  'Branches & Access': 'Agences et accès',
  'System Health': 'État du système',
  Orders: 'Commandes',
  'Projects & Jobs': 'Projets et missions',
  'Loads & Planning': 'Chargements et planification',
  'Route Optimization': 'Optimisation des itinéraires',
  'Dispatch & Trips': 'Affectation et trajets',
  'Tracking & POD': 'Suivi et preuves de livraison',
  'Vehicles & Availability': 'Véhicules et disponibilité',
  Drivers: 'Chauffeurs',
  'Compliance & Safety': 'Conformité et sécurité',
  'Lifecycle Costs': 'Coûts du cycle de vie',
  'Workshop & Maintenance': 'Atelier et maintenance',
  'Spare Parts': 'Pièces de rechange',
  Tyres: 'Pneus',
  Fuel: 'Carburant',
  'Rates & Contracts': 'Tarifs et contrats',
  'Customer Billing': 'Facturation client',
  'Driver & Carrier Settlements': 'Règlements des chauffeurs et transporteurs',
  'Job Costing & Allocation': 'Coûts et imputation des missions',
  Profitability: 'Rentabilité',
  'Revenue Leakage': 'Pertes de revenus',
  'Customer Portal': 'Portail client',
  'Carrier Network': 'Réseau de transporteurs',
  'Driver Workspace': 'Espace chauffeur',
  'Document Center': 'Centre documentaire',
  'Partner Access': 'Accès partenaires',
  'Document Designer': 'Conception de documents',
  'Document Intake': 'Réception de documents',
  'Reports & Analytics': 'Rapports et analyses',
  'Integration Center': 'Centre d’intégration',
  'Master Data': 'Référentiels',
  'Accounting Mappings': 'Correspondances comptables',
  'Setup & Configuration': 'Configuration',
  'Audit Trail': 'Journal d’audit',
}
const navGroups: { id: string; label: string; items: Screen[] }[] = [
  { id: 'CONTROL TOWER', label: 'Control Tower', items: ['Command Center', 'Role Dashboard', 'Live Operations'] },
  { id: 'ORDER INTAKE', label: 'Order Intake', items: [...workflowScreens('intake'), 'Projects & Jobs', 'Document Intake', 'Customer Portal'] },
  { id: 'TRANSPORT MANAGEMENT', label: 'Transport Operations', items: workflowScreens('transport') },
  { id: 'TRANSPORT COMMERCIALS & PROFITABILITY', label: 'Billing & Closeout',
    items: [...workflowScreens('billing'), 'Revenue Leakage', 'Profitability'] },
  { id: 'BUSINESS INTELLIGENCE', label: 'Reports & Insights', items: [...workflowScreens('reporting'), 'AI & Forecasting'] },
  { id: 'FLEET MANAGEMENT', label: 'Fleet Management', items: [fleetScreen.vehicles, fleetScreen.drivers, fleetScreen.compliance, fleetScreen.lifecycle] },
  { id: 'FLEET CARE', label: 'Fleet Care', items: [fleetScreen.workshop, fleetScreen.parts, fleetScreen.tyres, fleetScreen.fuel] },
  { id: 'DIGITAL ECOSYSTEM', label: 'Partners & Documents', items: ['Carrier Network', 'Driver Workspace', 'Document Center', 'Document Designer', 'Partner Access'] },
  { id: 'MASTER DATA', label: 'Master Data & Rates', items: ['Master Data', 'Rates & Contracts'] },
  { id: 'SHARED DATA & INTEGRATION', label: 'Settings & Integrations', items: ['Setup & Configuration', 'Accounting Mappings', 'Integration Center'] },
  { id: 'IAM & ADMINISTRATION', label: 'IAM & Administration', items: ['Tenants', 'Branches & Access', 'Roles & Permissions', 'Tenant Users', 'Audit Trail', 'System Health'] },
]
const icon: Record<Screen, string> = { 'Command Center': '▦', 'Live Operations': '◉', 'Projects & Jobs': '▤', Orders: '≡', 'Loads & Planning': '▤', 'Route Optimization': '⌁', 'Dispatch & Trips': '⇄', 'Tracking & POD': '◎', 'Vehicles & Availability': '▣', Drivers: '♙', 'Compliance & Safety': '✓', 'Lifecycle Costs': '＄', 'Workshop & Maintenance': '⚙', 'Spare Parts': '▤', Tyres: '◉', Fuel: '◈', 'Rates & Contracts': '＄', 'Customer Billing': '≡', 'Driver & Carrier Settlements': '⇄', 'Job Costing & Allocation': '▤', Profitability: '▥', 'Revenue Leakage': '⚠', 'Customer Portal': '♧', 'Carrier Network': '↔', 'Driver Workspace': '▣', 'Document Center': '▤', 'Document Designer': '▧', 'Document Intake': '⇥', 'Partner Access': '♙', 'Reports & Analytics': '▥', 'Integration Center': '⌘', 'Role Dashboard': '◫', 'AI & Forecasting': '↗', 'Setup & Configuration': '⚙', 'Audit Trail': '≡', Tenants: '◫', 'Roles & Permissions': '♙', 'Tenant Users': '♟', 'Branches & Access': '▣', 'System Health': '♥', 'Master Data': '▦', 'Accounting Mappings': '⇆' }
const workspaceHashes: Partial<Record<Screen, string>> = {
  'Command Center': '#dashboard', 'Role Dashboard': '#role-dashboard', 'Live Operations': '#live-operations',
  'Projects & Jobs': '#projects',
  'Driver Workspace': '#driver-workspace',
  'AI & Forecasting': '#ask-tmsone',
  'Reports & Analytics': '#reports', 'Document Designer': '#document-designer', 'Document Intake': '#document-intake',
  'Master Data': '#master-data', 'Accounting Mappings': '#accounting-mappings', 'Audit Trail': '#audit-trail',
  'Setup & Configuration': settingsLinks.operating,
}
const isWorkspaceHash = (hash: string) =>
  Object.values(workspaceHashes).includes(hash) || isSettingsHash(hash)
const auditRecordWorkspaces: Readonly<Record<string, Screen>> = {
  ORDER: 'Orders', LOAD: 'Loads & Planning', TRIP: 'Dispatch & Trips',
  INVOICE: 'Customer Billing', SETTLEMENT: 'Driver & Carrier Settlements',
  VEHICLE: 'Vehicles & Availability', TRAILER: 'Vehicles & Availability', DRIVER: 'Drivers', COMPLIANCE: 'Compliance & Safety',
  USER: 'Tenant Users', ROLE: 'Roles & Permissions', DOCUMENT: 'Document Center',
}
const searchRecordWorkspaces: Record<SearchDocument['type'], Screen> = {
  ORDER: 'Orders', LOAD: 'Loads & Planning', TRIP: 'Dispatch & Trips', INVOICE: 'Customer Billing',
  PROFORMA: 'Customer Billing', DOCUMENT: 'Document Center', INTAKE: 'Document Intake',
}

function App() {
  const content = useRef<HTMLDivElement>(null)
  const previousScreen = useRef<Screen | undefined>(undefined)
  const [requestedScreen, setScreen] = useState<Screen>(startScreen)
  const [workflowNavigation, setWorkflowNavigation] = useState(0)
  const [settingsLocation, setSettingsLocation] = useState(() => ({ hash: window.location.hash }))
  const [pageRevision, setPageRevision] = useState(0)
  const [digitalContext, setDigitalContext] = useState<{ scope: string; actor?: DigitalActor; error?: string }>()
  const [featureContext, setFeatureContext] = useState<{ scope: string; data?: FeatureSettings; failure?: unknown }>()
  const [featureRevision, setFeatureRevision] = useState(0)
  const featureRequest = useRef<{ scope: string; controller: AbortController }>(undefined)
  const [emailDrawerScope, setEmailDrawerScope] = useState<string>()
  const [passwordDrawerAccount, setPasswordDrawerAccount] = useState<string>()
  const [lifecycleAsset, setLifecycleAsset] = useState<string>()
  const [costingFocus, setCostingFocus] = useState<{ scope: string; value: CostFocus }>()
  const [billingFocus, setBillingFocus] = useState<{ scope: string; recordId?: string; orderId?: string }>()
  const [auditFocus, setAuditFocus] = useState<{ scope: string; screen: Screen; id: string }>()
  const [searchFocus, setSearchFocus] = useState<{ scope: string; document: SearchDocument; request: number }>()
  const searchRequest = useRef(0)
  const [auditFilters, setAuditFilters] = useState<{ scope: string; value: AuditTrailFilters }>()
  const [languagePreference, setLanguagePreference] = useState(readAppLocale)
  const [session, setSession] = useState<Session | null>(null)
  const [applicationBranding, setApplicationBranding] = useState<ApplicationBranding>()
  const productLogo = applicationBranding?.logoVersion ? applicationLogoPath(applicationBranding.logoVersion) : undefined
  const appIcon = applicationBranding?.iconVersion ? applicationIconPath(applicationBranding.iconVersion) : undefined
  const [booting, setBooting] = useState(true)
  const [rememberedUsername, setRememberedUsername] = useState(readRememberedUsername)
  const [loginName, setLoginName] = useState<string>()
  const [loginBusy, setLoginBusy] = useState(false)
  const [loginError, setLoginError] = useState('')
  const [passwordChanged, setPasswordChanged] = useState(false)
  const [ssoReturn] = useState(() => {
    const query = new URLSearchParams(window.location.search)
    return { status: query.get('sso'), confirmationId: query.get('confirmationId') }
  })
  const [loginChallenge, setLoginChallenge] = useState<LoginChallenge | undefined>(() =>
    ssoReturn.status === 'confirm-session' && ssoReturn.confirmationId
      ? { kind: 'sso', id: ssoReturn.confirmationId } : undefined)
  const [loginIssue, setLoginIssue] = useState<LoginIssue | undefined>(() => ssoReturn.status === 'tenant-limit' ? 'capacity'
    : ssoReturn.status === 'confirm-session' && !ssoReturn.confirmationId ? 'confirmationExpired' : undefined)
  const [recovering, setRecovering] = useState(false)
  const [switchingTenant, setSwitchingTenant] = useState(false)
  const [switchingBranch, setSwitchingBranch] = useState(false)
  const [query, setQuery] = useState('')
  const [workspaceQuery, setWorkspaceQuery] = useState('')
  const [navigationOpen, setNavigationOpen] = useState(false)
  const [dynaContext, setDynaContext] = useState<{ scope: string; surface: DynaSurface }>()
  const [dynaWakeScope, setDynaWakeScope] = useState<string>()
  const [sidebarCollapsed, toggleSidebar] = useWorkspaceRail()
  const [creatingTenant, setCreatingTenant] = useState(false)
  const [tenantGroupsOpen, setTenantGroupsOpen] = useState(false)
  const [tenantDirectoryRevision, setTenantDirectoryRevision] = useState(0)
  useEffect(() => {
    void api<Session>('/api/v1/auth/me').then(setSession).catch(() => {}).finally(() => setBooting(false))
  }, [])
  useEffect(() => {
    if (ssoReturn.status !== 'confirm-session' && ssoReturn.status !== 'tenant-limit') return
    const url = new URL(window.location.href)
    url.searchParams.delete('sso')
    url.searchParams.delete('confirmationId')
    window.history.replaceState(window.history.state, '', url)
  }, [ssoReturn.status])
  useEffect(() => {
    if (!session?.id) return
    const controller = new AbortController()
    let checking = false
    const checkSession = () => {
      if (checking) return
      checking = true
      void api<Session>('/api/v1/auth/me', { signal: controller.signal }).catch(error => {
        if (!controller.signal.aborted && error instanceof ApiError && error.status === 401) {
          setLoginName(undefined)
          setLoginError('')
          setPasswordChanged(false)
          setLoginIssue('ended')
          setLoginChallenge(undefined)
          setWorkspaceQuery('')
          setEmailDrawerScope(undefined)
          setPasswordDrawerAccount(undefined)
          setSession(null)
        }
      }).finally(() => { checking = false })
    }
    window.addEventListener(sessionUnavailableEvent, checkSession)
    window.addEventListener('focus', checkSession)
    return () => {
      window.removeEventListener(sessionUnavailableEvent, checkSession)
      window.removeEventListener('focus', checkSession)
      controller.abort()
    }
  }, [session?.id])
  useEffect(() => {
    const request = new AbortController()
    void api<ApplicationBranding>(applicationBrandingPath, { signal: request.signal }).then(branding => {
      if (!request.signal.aborted) setApplicationBranding(branding)
    }).catch(() => {
      if (!request.signal.aborted) setApplicationBranding({
        copyrightText: defaultApplicationCopyright, logoVersion: null, iconVersion: null,
      })
    })
    return () => request.abort()
  }, [])
  useEffect(() => {
    const favicon = document.head.querySelector<HTMLLinkElement>('link[rel="icon"]')
    if (!favicon) return
    if (appIcon) {
      favicon.removeAttribute('type')
      favicon.removeAttribute('sizes')
    } else {
      favicon.type = 'image/png'
      favicon.sizes.value = '192x192'
    }
    favicon.href = appIcon ?? defaultApplicationIcon
  }, [appIcon])
  useEffect(() => {
    const openLinkedWorkspace = () => {
      const hash = window.location.hash
      if (isWorkspaceHash(hash) || hash.startsWith('#transport-tracking/')) {
        setScreen(startScreen())
        setSettingsLocation({ hash })
      }
    }
    window.addEventListener('hashchange', openLinkedWorkspace)
    return () => window.removeEventListener('hashchange', openLinkedWorkspace)
  }, [])
  useEffect(() => {
    if (!session) return
    function focusSearch(event: KeyboardEvent) {
      if (!(event.ctrlKey || event.metaKey) || event.key.toLowerCase() !== 'k' || document.querySelector('dialog[open]')) return
      event.preventDefault()
      const search = document.getElementById('tmsone-workspace-search')
      search?.click()
    }
    window.addEventListener('keydown', focusSearch)
    return () => window.removeEventListener('keydown', focusSearch)
  }, [session])

  const refreshAccess = useCallback(() => {
    void api<Session>('/api/v1/auth/me').then(updated => {
      setSession(previous => previous?.id === updated.id && previous.activeTenantId === updated.activeTenantId ? updated : previous)
    }).catch(() => {})
  }, [])

  useEffect(() => {
    window.addEventListener('regional-settings-saved',refreshAccess)
    return () => window.removeEventListener('regional-settings-saved',refreshAccess)
  }, [refreshAccess])
  const tenant = session?.activeTenantId ?? ''
  const userId = session?.id
  const [branding, setBranding] = useState<{ tenant: string; userId: string; version: string | null }>()
  const logoVersion = branding?.tenant === tenant && branding.userId === userId ? branding.version : undefined
  useEffect(() => {
    if (!tenant || !userId) return
    const abort = new AbortController()
    api<{logoVersion: string | null}>(brandingPath(tenant), { signal: abort.signal })
      .then(result => {
        if (!abort.signal.aborted) setBranding({ tenant, userId, version: result.logoVersion })
      }).catch(() => {
        if (!abort.signal.aborted) setBranding({ tenant, userId, version: null })
      })
    return () => abort.abort()
  }, [tenant, userId])
  const tenants = session?.tenants ?? []
  const branch = session?.activeBranchId ?? ''
  const branches = session?.branches ?? []
  const helpScope = useRef('')
  useEffect(() => {
    const next = userId ? [userId,tenant,branch,session?.permissions.join(',')].join(':') : ''
    if (helpScope.current && helpScope.current !== next && 'BroadcastChannel' in window) {
      const channel = new BroadcastChannel('tmsone-workspace')
      channel.postMessage(next ? 'refresh' : 'logout')
      channel.close()
    }
    helpScope.current = next
  }, [userId, tenant, branch, session?.permissions])
  useWorkspaceRegion(tenants.find(item => item.id === tenant), branches.find(item => item.id === branch))
  const organisationLocale = tenants.find(organisation => organisation.id === tenant)?.locale
  const locale = languagePreference ?? (isLocale(organisationLocale) ? organisationLocale : 'en')
  const l = (english: string, arabic: string, french: string) => appText(locale, english, arabic, french)
  const capacityMessage = l(
    'User limit exceeded. This organisation has reached its concurrent user limit. Try again after another user signs out.',
    'تم تجاوز حد المستخدمين. بلغت هذه المؤسسة الحد الأقصى للمستخدمين المتزامنين. حاول مجددًا بعد أن يسجّل مستخدم آخر خروجه.',
    'Limite d’utilisateurs atteinte. Cette organisation a atteint son nombre maximal d’utilisateurs connectés. Réessayez après la déconnexion d’un autre utilisateur.',
  )
  const signInMessage = loginIssue === 'capacity' ? capacityMessage : loginIssue === 'ended'
    ? l('Your session ended. Sign in again to continue.', 'انتهت جلستك. سجّل الدخول مجددًا للمتابعة.', 'Votre session a pris fin. Reconnectez-vous pour continuer.')
    : loginIssue === 'confirmationExpired'
      ? l('This sign-in confirmation has expired. Sign in again to continue.', 'انتهت صلاحية تأكيد تسجيل الدخول. سجّل الدخول مجددًا للمتابعة.',
        'Cette confirmation de connexion a expiré. Reconnectez-vous pour continuer.')
      : loginError
  const t = {
    select: l('Select a workspace', 'اختر مساحة عمل', 'Sélectionner un espace de travail'),
    platform: l('Platform administrator', 'مسؤول المنصة', 'Administrateur de la plateforme'),
  }
  const branchRequired = l('Branch access required', 'يتطلب الوصول إلى فرع', 'Accès à une agence requis')
  const branchRequiredHelp = l('Ask a tenant administrator to assign your account to a branch.', 'اطلب من المسؤول تعيين فرع لحسابك.',
    'Demandez à l’administrateur de votre organisation d’affecter une agence à votre compte.')
  const switchLanguage = (next: Locale) => {
    saveAppLocale(next)
    setLanguagePreference(next)
    setLoginError('')
  }
  useEffect(() => {
    document.documentElement.lang = locale
  }, [locale])
  const digitalScope = `${session?.id ?? ''}:${tenant}:${branch}`
  const workspaceDocuments = useWorkspaceDocuments(tenant, branch, digitalScope, workspaceQuery)
  useEffect(() => { setWorkspaceQuery('') }, [digitalScope])
  const onDynaWakeArmedChange = useCallback((armed: boolean) => setDynaWakeScope(armed ? digitalScope : undefined), [digitalScope])
  const digitalAllowed = session?.permissions.includes('digital.view') === true
  const digitalActor = digitalContext?.scope === digitalScope ? digitalContext.actor : undefined
  const digitalError = digitalContext?.scope === digitalScope ? digitalContext.error : undefined
  const currentFeatures = featureContext?.scope === digitalScope ? featureContext : undefined
  const enabledFeatures: EnabledFeatures | undefined = currentFeatures?.data
    ? Object.fromEntries(currentFeatures.data.flags.map(flag => [flag.key, flag.enabled])) : undefined
  const reloadFeatures = useCallback(() => setFeatureRevision(value => value + 1), [])
  const operationalEmailEnabled = enabledFeatures?.['notifications.operationalEmail']
  const maySetEmailPreference = !!tenant && !!branch && operationalEmailEnabled === true &&
    (digitalActor?.kind === 'INTERNAL' || (!digitalAllowed && !session?.platformAdmin))
  const mayOpenEmailSettings = session?.platformAdmin === true || maySetEmailPreference
  useEffect(() => {
    if (!tenant || !branch) return
    const abort = new AbortController()
    featureRequest.current = { scope: digitalScope, controller: abort }
    api<FeatureSettings>(featureSettingsPath(tenant, branch), { signal: abort.signal, cache: 'no-store' })
      .then(data => {
        if (!abort.signal.aborted) setFeatureContext({ scope: digitalScope, data })
      })
      .catch(failure => {
        if (!abort.signal.aborted) setFeatureContext({ scope: digitalScope, failure })
      })
    return () => abort.abort()
  }, [tenant, branch, digitalScope, pageRevision, featureRevision])
  useEffect(() => {
    if (!tenant || !branch) return
    const refreshVisible = () => { if (!document.hidden) reloadFeatures() }
    const onStorage = (event: StorageEvent) => {
      if (event.key === featureSettingsNotification(tenant)) reloadFeatures()
    }
    window.addEventListener('storage', onStorage)
    window.addEventListener('focus', refreshVisible)
    document.addEventListener('visibilitychange', refreshVisible)
    return () => {
      window.removeEventListener('storage', onStorage)
      window.removeEventListener('focus', refreshVisible)
      document.removeEventListener('visibilitychange', refreshVisible)
    }
  }, [tenant, branch, reloadFeatures])
  useEffect(() => {
    if (!digitalAllowed || !tenant || !branch) return
    let active = true
    api<DigitalActor>(digitalUrl({ tenantId:tenant, branchId:branch }) + '/context')
      .then(actor => { if (active) setDigitalContext({ scope:digitalScope,actor }) })
      .catch(error => {
        if (active) setDigitalContext({ scope:digitalScope,error:error instanceof Error ? error.message : 'Could not load partner access.' })
      })
    return () => { active=false }
  },[digitalAllowed,tenant,branch,digitalScope,pageRevision])
  const screenLabel = (item: Screen) => item === 'Command Center'
    ? l('Executive Dashboard', 'لوحة القيادة التنفيذية', frenchScreen[item])
    : l(item, arabicScreen[item], frenchScreen[item])
  const canOpen = (item: Screen) => {
    if (screenPermission[item] === 'platform') return session?.platformAdmin === true
    if (item === 'Setup & Configuration' && session?.platformAdmin) return true
    if ((item === 'Live Operations' || item === 'AI & Forecasting') && !session?.permissions?.includes('transport.view')) return false
    if (item === 'Partner Access' && (!session?.canManageIam || digitalActor?.kind !== 'INTERNAL')) return false
    if (item === 'Document Intake' && (enabledFeatures?.['documents.intake'] === false || digitalActor?.kind !== 'INTERNAL'
      || !session?.permissions.some(permission => permission === 'transport.view' || permission === 'finance.view'))) return false
    const digitalPage = digitalPages[item as DigitalScreen]
    if (digitalPage && digitalPage !== 'DOCUMENTS' && digitalActor && digitalActor.kind !== 'INTERNAL' && digitalActor.kind !== digitalPage) return false
    return session?.permissions?.includes(screenPermission[item]) === true
  }
  const preferredScreen = digitalActor?.kind === 'DRIVER' && requestedScreen === 'Command Center' && !window.location.hash
    ? 'Driver Workspace' : requestedScreen
  const screen = canOpen(preferredScreen) ? preferredScreen : navGroups.flatMap(group => group.items).find(canOpen)
  const settingsHash = settingsLinks[settingsSection(settingsLocation.hash)]
  const tab = screen === 'Setup & Configuration' ? searchableSettings.find(item => item.hash === settingsHash) : undefined
  const title = session && screen
    ? (tab ? translatedLabel(locale, tab.name[0], tab.name[1]) : screenLabel(screen))
    : 'Transport & Fleet OS'
  useLayoutEffect(() => {
    document.title = `tmsOne.ai · ${title}`
  }, [title])
  useLayoutEffect(() => {
    const lastScreen = previousScreen.current
    previousScreen.current = screen
    if (!lastScreen || !screen || lastScreen === screen || document.querySelector('dialog[open]')) return
    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)')
    if (reduced.matches) return
    const animation = content.current?.animate?.([
      { opacity: 0.84, translate: '0 5px' },
      { opacity: 1, translate: 'none' },
    ], { duration: 180, easing: 'cubic-bezier(.22,.72,.25,1)' })
    if (!animation) return
    animation.id = 'workspace-navigation'
    const respectMotionPreference = () => { if (reduced.matches) animation.cancel() }
    reduced.addEventListener('change', respectMotionPreference)
    return () => {
      reduced.removeEventListener('change', respectMotionPreference)
      animation.cancel()
    }
  }, [screen])
  const transportPage = screen ? transportPages[screen] : undefined
  const fleetPage = screen ? fleetPages[screen] : undefined
  const commercialPage = screen ? commercialPages[screen] : undefined
  const digitalPage = screen ? digitalPages[screen as DigitalScreen] : undefined
  const controlPage = screen ? controlPages[screen as keyof typeof controlPages] : undefined
  const commercialScope = `${tenant}:${branch}`
  const auditRecordId = auditFocus?.scope === digitalScope && auditFocus.screen === screen ? auditFocus.id : undefined
  const activeSearch = searchFocus?.scope === digitalScope && searchRecordWorkspaces[searchFocus.document.type] === screen
    ? searchFocus : undefined
  const searchRecord = activeSearch?.document
  const searchKey = activeSearch?.request ?? 0
  const commercialProps = { tenantId: tenant, branchId: branch, locale, permissions: session?.permissions ?? [] }
  const countryCode = tenants.find(item => item.id === tenant)?.countryCode
  const selectedBranch = branches.find(item => item.id === branch)
  const searchTerm = normalizeSearch(query)
  const groups = navGroups.map(group => {
    const { id } = group
    const name = workspaceGroupLabel(id, group.label, locale)
    return {
      id, label: group.label,
      items: group.items.filter(item => canOpen(item) && [group.label, name, item, screenLabel(item), id]
        .some(value => normalizeSearch(value).includes(searchTerm)))
        .map(item => ({ id: item, label: screenLabel(item), icon: icon[item] })),
    }
  }).filter(group => group.items.length)
  const settingsResults = canOpen('Setup & Configuration') ? searchableSettings.filter(item => {
    if (item.access === 'platform') return session?.platformAdmin === true
    if (!tenant) return false
    if (item.access === 'organisation') return true
    if (!branch) return false
    if (item.access === 'iam') return session?.canManageIam === true && session.permissions.includes('settings.configure')
    if (item.access === 'finance') return session?.permissions.includes('finance.view') === true
    return true
  }) : []
  const searchScreens = navGroups.flatMap(group => group.items.filter(canOpen).map(item => ({
      id: item, name: screenLabel(item), group: workspaceGroupLabel(group.id, group.label, locale),
      alternateNames: item === 'Command Center' ? [item, arabicScreen[item], frenchScreen[item], 'Executive Dashboard', 'لوحة القيادة التنفيذية']
        : [item, arabicScreen[item], frenchScreen[item]],
      terms: `${group.label} ${workspaceGroupLabel(group.id, group.label, 'ar')} ${screenSynonyms[item] ?? ''}`,
  })))
  const searchResults = workspaceQuery.trim() ? findWorkspaceMatches([
    ...searchScreens,
    ...settingsResults.map(item => ({
      id: item.hash, name: l(item.name[0], item.name[1], item.name[2]), group: screenLabel('Setup & Configuration'),
      alternateNames: item.name, terms: item.terms,
    })),
  ], workspaceQuery).slice(0, 12) : searchScreens
  const searchDocuments = workspaceDocuments.items.filter(item => {
    const target = searchRecordWorkspaces[item.type]
    return target && canOpen(target)
  }).map(item => ({ document: item, result: documentSearchResult(item, locale) }))
  const currentGroup = navGroups.find(group => screen && group.items.includes(screen))
  const jump = (target: Screen, settingsHash?: string) => {
    if (!canOpen(target)) return
    setNavigationOpen(false)
    setQuery('')
    setWorkspaceQuery('')
    const hash = settingsHash ?? workspaceHashes[target]
    if (hash) {
      history.replaceState(null, '', window.location.pathname + window.location.search + hash)
    } else if (isWorkspaceHash(window.location.hash) || target !== 'Tracking & POD' && window.location.hash.startsWith('#transport-tracking/')) {
      history.replaceState(null, '', window.location.pathname + window.location.search)
    }
    setCostingFocus(undefined)
    setBillingFocus(undefined)
    setAuditFocus(undefined)
    setSearchFocus(undefined)
    if (target === 'Setup & Configuration') setSettingsLocation({ hash: hash ?? settingsLinks.operating })
    setScreen(target)
  }
  const mayOpen = (target: string): target is Screen => Object.hasOwn(screenPermission, target) && canOpen(target as Screen)
  const openWorkspace = (target: string) => {
    if (!mayOpen(target)) return
    jump(target)
    if (target !== screen || navigationOpen) focusWorkspace()
  }
  const openSearchResult = ({ id: target, kind }: WorkspaceSearchResult) => {
    if (kind === 'document') {
      const record = searchDocuments.find(item => item.result.id === target)?.document
      if (!record) return
      const destination = searchRecordWorkspaces[record.type]
      if (!canOpen(destination)) return
      jump(destination)
      searchRequest.current += 1
      setSearchFocus({ scope: digitalScope, document: record, request: searchRequest.current })
      focusWorkspace()
      return
    }
    const setting = settingsResults.find(item => item.hash === target)
    if (setting) {
      jump('Setup & Configuration', setting.hash)
      if (!('anchor' in setting)) focusWorkspace()
    } else if (mayOpen(target)) {
      jump(target)
      focusWorkspace()
    }
  }
  const showDyna = !!tenant && !!branch && canOpen('AI & Forecasting') && enabledFeatures?.['ai.assistant'] === true
  const dynaSurface = showDyna && dynaContext?.scope === digitalScope ? dynaContext.surface : undefined
  const setDynaSurface = (surface?: DynaSurface) => setDynaContext(surface ? { scope: digitalScope, surface } : undefined)
  useEffect(() => {
    if (!showDyna) {
      setDynaContext(undefined)
      setDynaWakeScope(undefined)
    }
  }, [showDyna])
  const openTracking = (orderId: string) => {
    if (!canOpen('Tracking & POD')) return
    history.replaceState(null, '', `#transport-tracking/${orderId}`)
    jump('Tracking & POD')
  }
  const focusWorkspace = () => window.requestAnimationFrame(() => {
    content.current?.focus({ preventScroll: true })
    window.scrollTo({ top: 0, left: 0, behavior: 'instant' })
  })
  const openWorkflowScreen = (target: string) => {
    if (!mayOpen(target)) return
    if (transportPages[target]) setWorkflowNavigation(value => value + 1)
    jump(target)
    focusWorkspace()
  }
  const openBilling = (recordId?: string, orderId?: string) => {
    if (!canOpen('Customer Billing')) return
    jump('Customer Billing')
    setBillingFocus({ scope: commercialScope, recordId, orderId })
    focusWorkspace()
  }
  const openSettlement = (recordId: string) => {
    if (!canOpen('Driver & Carrier Settlements')) return
    jump('Driver & Carrier Settlements')
    setBillingFocus({ scope: commercialScope, recordId })
    focusWorkspace()
  }
  const openCarrierInvoice = (id: string) => {
    if (!canOpen('Document Intake')) return
    jump('Document Intake')
    searchRequest.current += 1
    setSearchFocus({ scope: digitalScope, document: { id, type: 'INTAKE', kind: 'CARRIER_INVOICE', title: '' }, request: searchRequest.current })
    focusWorkspace()
  }
  const openCosting = (value: CostFocus) => {
    if (!canOpen('Job Costing & Allocation')) return
    jump('Job Costing & Allocation')
    setCostingFocus({ scope: commercialScope, value })
    focusWorkspace()
  }
  const workflow = screen && branch && <WorkspaceWorkflow locale={locale} active={screen} canOpen={mayOpen} onNavigate={openWorkflowScreen} />
  const openAuditedRecord = (link: AuditRecordLink, filters: AuditTrailFilters) => {
    const target = Object.hasOwn(auditRecordWorkspaces, link.kind) ? auditRecordWorkspaces[link.kind] : undefined
    if (!target || target !== link.workspace || !canOpen(target)) return false
    jump(target)
    setAuditFocus({ scope: digitalScope, screen: target, id: link.id })
    setAuditFilters({ scope: digitalScope, value: filters })
    return true
  }

  const switchTenant = async (id: string): Promise<boolean> => {
    if (!id || switchingTenant || switchingBranch) return false
    if (id === tenant) return true
    setSwitchingTenant(true)
    try {
      const scope = await api<TenantScope>(`/api/v1/tenants/${id}/select`, { method: 'POST', body: '{}' })
      setSession(previous => previous && { ...previous, ...scope })
      return true
    } catch (error) {
      window.alert(error instanceof ApiError && error.code === 'TENANT_USER_LIMIT_EXCEEDED' ? capacityMessage
        : error instanceof Error ? error.message : l('Could not switch tenant', 'تعذّر تبديل المؤسسة', 'Impossible de changer d’organisation'))
      return false
    } finally {
      setSwitchingTenant(false)
    }
  }

  const switchBranch = async (id: string) => {
    if (!id || id === branch || switchingBranch || switchingTenant) return
    setSwitchingBranch(true)
    try {
      const result = await api<{ activeBranchId: string }>(`/api/v1/tenants/${tenant}/branches/${id}/select`, { method: 'POST' })
      setSession(previous => previous?.activeTenantId === tenant ? { ...previous, ...result } : previous)
    } catch (error) {
      window.alert(error instanceof Error ? error.message : l('Could not switch branch', 'تعذّر تبديل الفرع', 'Impossible de changer d’agence'))
      refreshAccess()
    } finally {
      setSwitchingBranch(false)
    }
  }

  const tenantCreated = async (added: TenantRow) => {
    setSession(previous => previous && { ...previous, tenants: [...previous.tenants, added] })
    setCreatingTenant(false)
    await switchTenant(added.id)
    refreshAccess()
  }
  const rememberUsername = (username: string) => {
    writeRememberedUsername(username)
    setRememberedUsername(username)
  }
  const signIn = (credentials?: Credentials, challenge?: LoginChallenge) => {
    if (loginBusy || (!credentials && !challenge)) return
    setLoginError('')
    setLoginIssue(undefined)
    setLoginBusy(true)
    const path = challenge ? '/api/v1/auth/login/confirm' : '/api/v1/auth/login'
    const input = challenge ? { confirmationId: challenge.id } : credentials
    void api<Session>(path, { method: 'POST', body: JSON.stringify(input) })
      .then(value => {
        if (credentials && credentials.username.trim().toLowerCase() === value.username.toLowerCase()) {
          if (credentials.rememberMe) offerPasswordSave(value.username, credentials.password)
          rememberUsername(credentials.rememberMe ? value.username : '')
        }
        setLoginChallenge(undefined)
        setPasswordChanged(false)
        setSession(value)
        setScreen(startScreen())
        setSettingsLocation({ hash: window.location.hash })
      })
      .catch((error: unknown) => {
        if (error instanceof ApiError && error.code === 'SESSION_ALREADY_ACTIVE' && typeof error.problem?.confirmationId === 'string') {
          setLoginChallenge({ id: error.problem.confirmationId, kind: challenge?.kind ?? 'password' })
        } else if (error instanceof ApiError && error.code === 'TENANT_USER_LIMIT_EXCEEDED') {
          setLoginChallenge(undefined)
          setLoginIssue('capacity')
        } else if (error instanceof ApiError && (error.code === 'SESSION_CONFIRMATION_EXPIRED' || (challenge && error.status === 401))) {
          setLoginChallenge(undefined)
          setLoginIssue('confirmationExpired')
        } else if (error instanceof ApiError && error.status === 401) {
          setLoginError(l('Sign-in failed. Check your username and password.', 'تعذّر تسجيل الدخول. تحقّق من اسم المستخدم وكلمة المرور.',
            'La connexion a échoué. Vérifiez votre identifiant et votre mot de passe.'))
        } else if (error instanceof ApiError && error.status === 429) {
          setLoginError(l('Too many sign-in attempts. Try again in a few minutes.', 'محاولات تسجيل دخول كثيرة. حاول مرة أخرى بعد بضع دقائق.',
            'Trop de tentatives de connexion. Réessayez dans quelques minutes.'))
        } else if (error instanceof ApiError && error.status === 403 && error.message !== 'Request failed (403)') {
          setLoginError(error.message)
        } else {
          setLoginError(l('tmsOne.ai could not complete sign-in. Try again in a moment.', 'تعذّر إكمال تسجيل الدخول. حاول مرة أخرى بعد قليل.',
            'tmsOne.ai n’a pas pu vous connecter. Réessayez dans un instant.'))
        }
      })
      .finally(() => setLoginBusy(false))
  }
  const cancelSignIn = () => {
    if (!loginChallenge || loginBusy) return
    setLoginBusy(true)
    setLoginError('')
    void api('/api/v1/auth/login/cancel', { method: 'POST', body: JSON.stringify({ confirmationId: loginChallenge.id }) })
      .then(() => setLoginChallenge(undefined))
      .catch(error => {
        if (error instanceof ApiError && error.code === 'SESSION_CONFIRMATION_EXPIRED') setLoginChallenge(undefined)
        else setLoginError(l('Could not cancel the sign-in attempt. Try again.', 'تعذّر إلغاء محاولة تسجيل الدخول. حاول مرة أخرى.',
          'Impossible d’annuler la tentative de connexion. Réessayez.'))
      })
      .finally(() => setLoginBusy(false))
  }
  const finishSignOut = () => {
    setLoginName(undefined)
    setLoginError('')
    setPasswordChanged(false)
    setLoginIssue(undefined)
    setLoginChallenge(undefined)
    setWorkspaceQuery('')
    setEmailDrawerScope(undefined)
    setPasswordDrawerAccount(undefined)
    setSession(null)
  }
  const finishPasswordChange = () => {
    const username = session?.username
    finishSignOut()
    setLoginName(username)
    setPasswordChanged(true)
  }
  const signOut = () => void api('/api/v1/auth/logout', { method: 'POST', body: '{}' })
    .then(finishSignOut)
    .catch(error => {
      if (error instanceof ApiError && error.status === 401) finishSignOut()
      else window.alert(l('Could not sign out. Try again.', 'تعذّر تسجيل الخروج. حاول مرة أخرى.', 'Impossible de vous déconnecter. Réessayez.'))
    })
  if (!session && recovering) return <PasswordRecovery locale={locale} initialUsername={loginName ?? rememberedUsername}
    productLogo={productLogo} copyrightText={applicationBranding?.copyrightText} onLanguageChange={switchLanguage} onBack={name => {
    setLoginName(name)
    setLoginError('')
    setLoginIssue(undefined)
    setRecovering(false)
  }} />
  if (!session) return <SignIn locale={locale} username={loginName ?? rememberedUsername} remembered={Boolean(rememberedUsername)}
    productLogo={productLogo} copyrightText={applicationBranding?.copyrightText}
    error={signInMessage} notice={passwordChanged ? l('Password changed. Sign in with your new password.',
      'تم تغيير كلمة المرور. سجّل الدخول بكلمة المرور الجديدة.', 'Mot de passe modifié. Connectez-vous avec votre nouveau mot de passe.') : undefined}
    busy={loginBusy} loading={booting} onLanguageChange={switchLanguage}
    activeSession={loginChallenge?.kind} onConfirmSession={credentials => signIn(credentials, loginChallenge)}
    onCancelSession={cancelSignIn}
    onForget={() => { rememberUsername(''); setLoginName(undefined) }}
    onRecover={name => { setLoginName(name); setRecovering(true) }} onSignIn={signIn} />
  return <GridFeatureAccess.Provider value={{
    advancedFilters: enabledFeatures?.['workspace.gridFilters'] === true,
    excelExport: enabledFeatures?.['workspace.gridExcelExport'] === true,
    exportPath: tenant && branch ? `/api/v1/tenants/${tenant}/branches/${branch}/settings/grid-export.xlsx` : undefined,
  }}><GridLayoutEnabled.Provider value={enabledFeatures?.['workspace.gridLayouts'] === true}>
  <GridLayoutScope.Provider value={`${session.id}:${tenant}:${screen ?? ''}`}><div className={`app${navigationOpen ? ' mobile-navigation-open' : ''}${sidebarCollapsed ? ' sidebar-collapsed' : ''}`} lang={locale} dir={locale === 'ar' ? 'rtl' : 'ltr'}>
    {navigationOpen && <button type="button" className="mobile-navigation-backdrop"
      aria-label={l('Close menu', 'إغلاق القائمة', 'Fermer le menu')} onClick={() => setNavigationOpen(false)} />}
    <WorkspaceNavigation groups={groups} active={screen} locale={locale} query={query} onQuery={setQuery}
      productLogo={productLogo} appIcon={appIcon}
      onNavigate={openWorkspace} collapsed={sidebarCollapsed} onToggleRail={toggleSidebar}
      mobileOpen={navigationOpen} onCloseMobile={() => setNavigationOpen(false)} />
    <main className="main">
      <header className="topbar">
        <button type="button" className="mobile-navigation-toggle" aria-controls="tmsone-menu"
          aria-expanded={navigationOpen} aria-label={l('Main menu', 'القائمة الرئيسية', 'Menu principal')}
          onClick={() => setNavigationOpen(previous => !previous)}><ShellGlyph name="menu" /></button>
        <ScopePicker title={l('ORGANISATION', 'المؤسسة', 'ORGANISATION')} locale={locale} name="workspace" value={tenant} disabled={switchingTenant || switchingBranch || !tenants.length}
          logo={logoVersion ? organisationLogoUrl(tenant, logoVersion) : undefined} onChange={id => void switchTenant(id)}>
          {!tenant && <option value="">{t.select}</option>}
          {tenants.map(item => <option key={item.id} value={item.id}
            data-search={[item.code, item.name, item.nameAr].filter(Boolean).join(' ')}>{locale === 'ar' && item.nameAr ? item.nameAr : item.name}</option>)}
        </ScopePicker>
        <ScopePicker title={l('BRANCH', 'الفرع', 'AGENCE')} locale={locale} name="branch" value={branch}
          disabled={switchingTenant || switchingBranch || !branches.length} onChange={id => void switchBranch(id)}>
          {!branch && <option value="">{l('No branch assigned', 'لا يوجد فرع معيّن', 'Aucune agence affectée')}</option>}
          {branches.map(item => <option key={item.id} value={item.id}
            data-search={[item.code, item.name, item.nameAr].filter(Boolean).join(' ')}>{locale === 'ar' && item.nameAr ? item.nameAr : item.name}</option>)}
        </ScopePicker>
        <WorkspaceSearch key={digitalScope} locale={locale} query={workspaceQuery} onQuery={setWorkspaceQuery}
          scopeLabel={(locale === 'ar' ? selectedBranch?.nameAr : null) || selectedBranch?.name}
          screens={searchResults} documents={searchDocuments.map(({ result }) => result)}
          documentsFirst={/^[\p{L}]{2,12}[-/](?:\p{N}|$)|\.[a-z0-9]{2,5}$/iu.test(workspaceQuery.trim())}
          documentState={workspaceDocuments.state} onNavigate={openSearchResult} />
        <div className="shell-tools">
          {!!tenant && !!branch && <TeamChat key={`${session.id}:${tenant}`} locale={locale} userId={session.id}
            tenantId={tenant} branchId={branch} enabled={enabledFeatures?.['collaboration.chat']}
            onOpenTenantUsers={canOpen('Tenant Users') ? () => openWorkspace('Tenant Users') : undefined} />}
          {showDyna && <DynaAssistant key={`dyna:${digitalScope}`} locale={locale} base={`/api/v1/tenants/${tenant}/branches/${branch}/control-tower`}
            signInKey={session.signedInAt == null ? undefined : `${session.id}:${session.signedInAt}`}
            permissionScope={`${session.id}:${tenant}`} branchName={locale === 'ar' && selectedBranch?.nameAr ? selectedBranch.nameAr : selectedBranch?.name ?? ''}
            permissions={session.permissions} canDraft={session.permissions.includes('transport.create') && enabledFeatures?.['ai.agents'] !== false}
            canNavigate={mayOpen} onNavigate={openWorkspace} openOrder={canOpen('Tracking & POD') ? openTracking : undefined}
            surface={dynaSurface} onSurfaceChange={setDynaSurface} onWakeArmedChange={onDynaWakeArmedChange} />}
          {digitalActor?.kind !== 'DRIVER' && <WorkspaceNotifications key={`notifications:${digitalScope}`} locale={locale} userId={session.id} tenantId={tenant} branchId={branch}
            enabled={!!tenant && !!branch && session.permissions.includes('control_tower.view')} canNavigate={mayOpen} onNavigate={openWorkspace} />}
          <WorkspaceThemeButton locale={locale} />
          <FullscreenAction locale={locale} />
          <WorkspaceHelp locale={locale} chapter={screen === 'Setup & Configuration'
            ? settingsHash.slice(1)
            : screen ? helpChapter[screen] : 'workspace-basics'} />
          <LanguagePicker className="shell-tool shell-language" locale={locale} onChange={switchLanguage} />
          <InstallAppAction locale={locale} />
          <WorkspaceAccount locale={locale} name={session.displayName}
            role={session.platformAdmin ? t.platform : l('Tenant user', 'مستخدم المستأجر', 'Utilisateur de l’organisation')}
            openDynaSettings={showDyna ? () => setDynaSurface('settings') : undefined}
            openChangePassword={() => setPasswordDrawerAccount(session.id)}
            openEmailSettings={mayOpenEmailSettings ? () => setEmailDrawerScope(digitalScope) : undefined} signOut={signOut} />
        </div>
      </header>
      {mayOpenEmailSettings && emailDrawerScope === digitalScope && <AccountEmailSettingsDrawer key={digitalScope}
        tenantId={tenant} branchId={branch} locale={locale} name={session.displayName}
        canEditEmail={session.platformAdmin === true} canSetPreferences={maySetEmailPreference}
        onEmailSaved={() => setPageRevision(value => value + 1)} onClose={() => setEmailDrawerScope(undefined)} />}
      {passwordDrawerAccount === session.id && <ChangePasswordDrawer key={session.id} locale={locale}
        onClose={() => setPasswordDrawerAccount(undefined)} onChanged={finishPasswordChange} />}
      <div className="content prototype-content prototype-reference-content" key={pageRevision} ref={content} tabIndex={-1}>
        {!screen ? (
          <section className="panel page-panel">
            <h1>{l('No modules assigned', 'لا توجد وحدات متاحة', 'Aucun module affecté')}</h1>
            <p>{l('Ask your tenant administrator to grant a role with access.', 'اطلب من مسؤول المستأجر منح دور يتيح الوصول.',
              'Demandez à l’administrateur de votre organisation de vous attribuer un rôle qui donne accès aux modules.')}</p>
          </section>
        ) : <>
        <div className="crumb">
          <ShellGlyph name="workspace" />
          {currentGroup && <><span aria-hidden="true">›</span><span>{workspaceGroupLabel(currentGroup.id, currentGroup.label, locale)}</span></>}
          <span aria-hidden="true">›</span><span aria-current="page">{screenLabel(screen)}</span>
        </div>
        {((!controlPage && screen !== 'Audit Trail') || !branch) && <PrototypeHero key={screen+':'+branch}
          screen={screen} title={screenLabel(screen)} locale={locale}
          pageClockZone={selectedBranch?.timezone}>
          {screen === 'Tenants' && session.platformAdmin ? <div className="tr-actions">
            <button className="refresh" type="button" onClick={() => setTenantGroupsOpen(true)}>
              {l('Tenant groups', 'مجموعات المؤسسات', 'Groupes d’organisations')}
            </button>
            <button className="refresh" type="button" onClick={() => setCreatingTenant(true)}>
              {l('+ New tenant', '+ مستأجر جديد', '+ Nouvelle organisation')}
            </button>
          </div> : <button className="refresh" type="button" onClick={() => { refreshAccess(); setPageRevision(value => value+1) }}>
            {l('⟳ Refresh', '⟳ تحديث', '⟳ Actualiser')}
          </button>}
        </PrototypeHero>}
        {!controlPage && workflow}
        {auditRecordId && canOpen('Audit Trail') && <button type="button" className="secondary audit-return" onClick={() => jump('Audit Trail')}>
          {l('Back to Audit Trail', 'العودة إلى سجل التدقيق', 'Retour au journal d’audit')}
        </button>}
        {transportPage ? (
          branch ? <TransportWorkspace key={`${tenant}:${branch}:${searchKey}`} tenantId={tenant} branchId={branch} locale={locale} page={transportPage} countryCode={countryCode}
            permissions={session.permissions} initialId={searchRecord?.id ?? auditRecordId} allowScheduling={enabledFeatures?.['transport.scheduling'] !== false}
            navigationRevision={workflowNavigation}
            branchName={(locale==='ar' ? selectedBranch?.nameAr : null) || selectedBranch?.name}
            timeZone={selectedBranch?.timezone}
            onOpenBilling={canOpen('Customer Billing') ? orderId => openBilling(undefined, orderId) : undefined}
            onOpenTripCosting={canOpen('Job Costing & Allocation') ? tripId => openCosting({ tripId }) : undefined}
            projectFinance={canOpen('Profitability') ? {
              canExport: session.permissions.includes('finance.export'),
              openInvoice: canOpen('Customer Billing') ? id => openBilling(id) : undefined,
              openSettlement: canOpen('Driver & Carrier Settlements') ? openSettlement : undefined,
              openCosts: canOpen('Job Costing & Allocation') ? tripId => openCosting({ tripId }) : undefined,
            } : undefined}
            onNavigate={page => jump(transportScreen[page])} />
          : <section className="panel page-panel">
            <h2>{branchRequired}</h2>
            <p>{branchRequiredHelp}</p>
          </section>
        ) : fleetPage ? (
          !branch ? <section className="panel page-panel">
            <h2>{branchRequired}</h2>
            <p>{branchRequiredHelp}</p>
          </section> : fleetPage === 'fuel' ? (
            <FuelWorkspace key={`${tenant}:${branch}`} tenantId={tenant} branchId={branch} locale={locale} permissions={session.permissions} />
          ) : fleetPage === 'lifecycle' ? (
            <LifecycleWorkspace key={`${tenant}:${branch}`} tenantId={tenant} branchId={branch} locale={locale} permissions={session.permissions} vehicleId={lifecycleAsset} />
          ) : fleetPage === 'tyres' ? (
            <TyresWorkspace key={`${tenant}:${branch}`} tenantId={tenant} branchId={branch} locale={locale} permissions={session.permissions} />
          ) : fleetPage === 'workshop' || fleetPage === 'parts' ? (
            <WorkshopPartsWorkspace key={`${tenant}:${branch}:${fleetPage}`} tenantId={tenant} branchId={branch} locale={locale} permissions={session.permissions} page={fleetPage} />
          ) : <FleetManagementWorkspace key={`${tenant}:${branch}:${fleetPage}`} tenantId={tenant} branchId={branch} locale={locale} permissions={session.permissions} page={fleetPage}
            initialId={auditRecordId} onLifecycle={id => { setLifecycleAsset(id); jump(fleetScreen.lifecycle) }} />
        ) : commercialPage ? (
          !branch ? <section className="panel page-panel">
            <h2>{branchRequired}</h2>
            <p>{branchRequiredHelp}</p>
          </section> : commercialPage === 'rates' ? (
            <CommercialRatesWorkspace key={commercialScope} {...commercialProps} />
          ) : commercialPage === 'billing' || commercialPage === 'settlements' ? (
            <CommercialBillingWorkspace key={`${commercialScope}:${commercialPage}:${searchKey}`} {...commercialProps} page={commercialPage}
              proformaId={searchRecord?.type === 'PROFORMA' ? searchRecord.id : undefined}
              recordId={searchRecord?.type === 'INVOICE' ? searchRecord.id
                : auditRecordId ?? (billingFocus?.scope === commercialScope ? billingFocus.recordId : undefined)}
              orderId={billingFocus?.scope === commercialScope ? billingFocus.orderId : undefined}
              onOpenCarrierInvoice={canOpen('Document Intake') ? openCarrierInvoice : undefined} />
          ) : commercialPage === 'costing' ? (
            <CommercialCostingWorkspace key={commercialScope} {...commercialProps}
              focus={costingFocus?.scope === commercialScope ? costingFocus.value : undefined} />
          ) : <CommercialPerformanceWorkspace key={`${commercialScope}:${commercialPage}`} {...commercialProps} page={commercialPage}
            onCosting={openCosting}
            onBilling={openBilling}
            onTracking={canOpen('Tracking & POD') ? orderId => {
              history.replaceState(null, '', `#transport-tracking/${orderId}`)
              jump('Tracking & POD')
            } : undefined} />
        ) : digitalPage ? (
          !digitalActor ? <section className="panel page-panel">
            <p role={digitalError ? 'alert' : 'status'}>{digitalError ?? (branch
              ? l('Loading access to the Digital Ecosystem…', 'جارٍ تحميل صلاحيات المنظومة الرقمية…', 'Chargement des accès aux services numériques…')
              : branchRequired)}</p>
          </section> : (() => {
            const Workspace = digitalPage === 'CUSTOMER' ? DigitalCustomerWorkspace
              : digitalPage === 'CARRIER' ? DigitalCarrierWorkspace : digitalPage === 'DRIVER' ? DigitalDriverWorkspace
              : digitalPage === 'DOCUMENTS' ? DigitalDocumentWorkspace : DigitalPartnerWorkspace
            return <Workspace key={`${digitalScope}:${digitalPage}:${searchKey}`} {...commercialProps} actor={digitalActor}
              initialId={digitalPage === 'DOCUMENTS' ? searchRecord?.id ?? auditRecordId : undefined}
              initialSource={searchRecord?.type === 'DOCUMENT' ? searchRecord.source : undefined}
              onDesigner={digitalPage === 'DOCUMENTS' && canOpen('Document Designer') ? () => jump('Document Designer') : undefined}
              onPartnerAccess={digitalPage === 'CUSTOMER' && canOpen('Partner Access') ? () => jump('Partner Access') : undefined} />
          })()
        ) : controlPage ? (
          branch ? <ControlTowerWorkspace key={`${session.id}:${commercialScope}:${controlPage}`} {...commercialProps} userId={session.id} enabledFeatures={enabledFeatures}
            assistantSuspended={!!dynaSurface || (showDyna && dynaWakeScope === digitalScope)}
            page={controlPage} screen={screen} title={screenLabel(screen)} canNavigate={mayOpen} onNavigate={openWorkspace}
            workflow={controlPage === 'overview' ? workflow : undefined}
            onOrder={canOpen('Tracking & POD') ? openTracking : undefined} />
            : <section className="panel page-panel">{branchRequired}</section>
        ) : screen === 'Tenants' ? (
          <TenantRegister locale={locale} available={tenants} activeId={tenant} switching={switchingTenant} canViewHistory={session.platformAdmin}
            revision={tenantDirectoryRevision} canManage={session.platformAdmin} onTenantSaved={updated => {
              setSession(previous => previous && {
                ...previous, tenants: previous.tenants.map(item => item.id === updated.id ? { ...item, ...updated } : item),
              })
              refreshAccess()
            }}
            onOpen={async id => { if (await switchTenant(id)) setScreen('Command Center') }} />
        ) : screen === 'Roles & Permissions' ? (
          <RolesWorkspace key={tenant} tenantId={tenant} locale={locale} initialId={auditRecordId} canManage={session.canManageIam}
            platformAdmin={session.platformAdmin} canViewHistory={session.permissions.includes('audit.history')} onAccessChanged={refreshAccess}
            onBackToAudit={auditRecordId && canOpen('Audit Trail') ? () => jump('Audit Trail') : undefined} />
        ) : screen === 'Tenant Users' ? (
          <MembersWorkspace key={tenant} tenantId={tenant} locale={locale} initialId={auditRecordId} canManage={session.canManageIam} canViewHistory={session.permissions.includes('audit.history')}
            platformAdmin={session.platformAdmin} currentUsername={session.username} onAccessChanged={refreshAccess}
            onBackToAudit={auditRecordId && canOpen('Audit Trail') ? () => jump('Audit Trail') : undefined} />
        ) : screen === 'Branches & Access' ? (
          <BranchesWorkspace key={tenant} tenantId={tenant} locale={locale} countryCode={countryCode}
            canManage={session.canManageIam} canViewHistory={session.permissions.includes('audit.history')}
            currentUsername={session.username} onAccessChanged={refreshAccess} />
        ) : screen === 'System Health' ? (
          <SystemHealthWorkspace key={commercialScope} {...commercialProps} />
        ) : screen === 'Setup & Configuration' ? (
          <OperatingSettingsWorkspace key={commercialScope} {...commercialProps} onNavigate={openWorkspace} location={settingsLocation}
            platformAdmin={session.platformAdmin} onBrandingChange={(branding, field) => {
              setApplicationBranding(current => current && field ? { ...current, [field]: branding[field] } : branding)
            }}
            canManageIam={session.canManageIam} operationalEmailEnabled={operationalEmailEnabled}
            featureSettings={{ data: currentFeatures?.data, failure: currentFeatures?.failure, reload: reloadFeatures }}
            organisationLogo={logoVersion} onOrganisationLogoChange={version => setBranding({ tenant, userId: session.id, version })}
            onFeatureSaved={flag => {
              if (featureRequest.current?.scope === digitalScope) featureRequest.current.controller.abort()
              setFeatureContext(current => current?.scope === digitalScope && current.data ? {
                scope: digitalScope,
                data: { ...current.data, flags: current.data.flags.map(currentFlag => currentFlag.key === flag.key ? flag : currentFlag) },
              } : current)
              reloadFeatures()
              try {
                window.localStorage.setItem(featureSettingsNotification(tenant), `${flag.key}:${flag.revision}`)
              } catch { /* A browser can restrict access to shared storage. */ }
            }}
            operatingBranches={branches.map(item=>locale==='ar' && item.nameAr ? item.nameAr : item.name)} />
        ) : !branch ? (
          <section className="panel page-panel">{branchRequired}</section>
        ) : screen === 'Reports & Analytics' ? (
          <AnalyticsReportsWorkspace key={commercialScope} {...commercialProps}
            onProfitability={canOpen(commercialScreen.profitability) ? () => jump(commercialScreen.profitability) : undefined} />
        ) : screen === 'Document Designer' ? (
          <DocumentDesignerWorkspace key={commercialScope} {...commercialProps} revision={pageRevision} />
        ) : screen === 'Document Intake' ? (
          <DocumentIntakeWorkspace key={`${commercialScope}:${searchKey}`} {...commercialProps} countryCode={countryCode}
            initialDocument={searchRecord?.type === 'INTAKE' ? searchRecord : undefined} onNavigate={openWorkspace}
            onOpenSettlement={canOpen('Driver & Carrier Settlements') ? openSettlement : undefined} />
        ) : screen === 'Integration Center' ? (
          <IntegrationCenterWorkspace key={commercialScope} {...commercialProps}
            onAccountingMappings={canOpen('Accounting Mappings') ? () => jump('Accounting Mappings') : undefined} />
        ) : screen === 'Master Data' ? (
          <MasterDataWorkspace key={commercialScope} {...commercialProps} countryCode={countryCode} timeZone={selectedBranch?.timezone} canOpen={mayOpen} onNavigate={openWorkspace} />
        ) : screen === 'Accounting Mappings' ? (
          <MasterAccounting key={commercialScope} locale={locale} canConfigure={session.permissions.includes('finance.configure')}
            canViewHistory={session.permissions.includes('audit.history')}
            url={'/api/v1/tenants/'+tenant+'/branches/'+branch+'/commercial/accounting-mappings'} />
        ) : screen === 'Audit Trail' ? (
          <AuditTrailWorkspace key={digitalScope} {...commercialProps} onOpenRecord={openAuditedRecord}
            canExport={session.permissions.includes('audit.trail.export')}
            initialFilters={auditFilters?.scope === digitalScope ? auditFilters.value : undefined} />
        ) : null}
        </>}
      </div>
    </main>
    {creatingTenant && session.platformAdmin && <TenantEditor locale={locale}
      onClose={() => setCreatingTenant(false)} onSaved={tenantCreated} />}
    {tenantGroupsOpen && session.platformAdmin && <TenantGroupsDrawer locale={locale}
      onClose={() => setTenantGroupsOpen(false)} onGroupsChanged={() => {
        setTenantDirectoryRevision(value => value + 1)
        refreshAccess()
      }} />}
  </div></GridLayoutScope.Provider></GridLayoutEnabled.Provider></GridFeatureAccess.Provider>
}


createRoot(document.getElementById('root')!).render(<React.StrictMode><App /></React.StrictMode>)
