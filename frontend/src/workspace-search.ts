export const settingsLinks = {
  operating: '#setup',
  numbers: '#number-series',
  features: '#feature-flags',
  notifications: '#notification-settings',
  global: '#global-settings',
} as const

export type SettingsSection = keyof typeof settingsLinks
export const smtpSettingsLink = settingsLinks.global + '/smtp'

type Localized = readonly [english: string, arabic: string, french: string]
type Setting = {
  name: Localized; terms: string; hash: string; anchor?: string;
  access: 'organisation' | 'branch' | 'platform' | 'iam' | 'finance'
}

const inSetup = (anchor: string) => `${settingsLinks.operating}/${anchor}`

export const searchableSettings = [
  { name: ['Branding', 'الهوية البصرية', 'Identité visuelle'], terms: 'brand branding organisation organization company logo image upload marque identité شعار هوية صورة رفع',
    hash: inSetup('branding'), anchor: 'branding', access: 'branch' },
  { name: ['Global Settings', 'الإعدادات العامة', 'Paramètres généraux'], terms: 'platform application global settings admin branding plateforme إعدادات المنصة إعدادات عامة',
    hash: settingsLinks.global, access: 'platform' },
  { name: ['SMTP setup', 'إعداد SMTP', 'Configuration SMTP'], terms: 'smtp email mail relay outgoing email alerts server host sender messagerie serveur البريد الإلكتروني تنبيهات خادم الإرسال إعداد',
    hash: smtpSettingsLink, anchor: 'smtp', access: 'platform' },
  { name: ['Product logo', 'شعار التطبيق', 'Logo du produit'], terms: 'product application brand branding logo image upload wordmark tmsone sidebar login global شعار تطبيق هوية تسجيل دخول',
    hash: settingsLinks.global + '/product-logo', anchor: 'product-logo', access: 'platform' },
  { name: ['App icon', 'أيقونة التطبيق', 'Icône de l’application'], terms: 'application icon favicon browser tab collapsed sidebar square logo image upload ترويسة متصفح علامة تبويب ايقونة تطبيق مربعة الشريط الجانبي',
    hash: settingsLinks.global + '/app-icon', anchor: 'app-icon', access: 'platform' },
  { name: ['Sign-in copyright', 'حقوق النشر في صفحة تسجيل الدخول', 'Droits d’auteur à la connexion'], terms: 'copyright license footer login sign in information dynamics حقوق النشر ملكية',
    hash: settingsLinks.global + '/copyright', anchor: 'copyright', access: 'platform' },
  { name: ['Sign-in design', 'تصميم تسجيل الدخول', 'Présentation de la page de connexion'], terms: 'login sign in theme background appearance layout wallpaper design connexion thème تصميم دخول خلفية مظهر',
    hash: inSetup('sign-in-design'), anchor: 'sign-in-design', access: 'branch' },
  { name: ['Single sign-on (SSO)', 'تسجيل الدخول الموحد', 'Authentification unique (SSO)'], terms: 'login sign on sso identity oidc microsoft entra oauth تسجيل الدخول الموحد مصادقة',
    hash: inSetup('single-sign-on'), anchor: 'single-sign-on', access: 'iam' },
  { name: ['Company, region & tax', 'الشركة والمنطقة والضريبة', 'Entreprise, région et fiscalité'], terms: 'organisation organization company name timezone currency tax vat default region language langue devise TVA شركة عملة ضريبة منطقة زمنية',
    hash: inSetup('company-settings'), anchor: 'company-settings', access: 'branch' },
  { name: ['Dispatch policy', 'سياسة الإرسال', 'Règles d’affectation'], terms: 'dispatch policy conflict double booking scheduling restrictions assignment تعارض جدولة إرسال ترحيل',
    hash: inSetup('dispatch-policy'), anchor: 'dispatch-policy', access: 'branch' },
  { name: ['Cost allocation rules', 'قواعد توزيع التكلفة', 'Règles de répartition des coûts'], terms: 'cost allocation rule costs finance profitability توزيع التكاليف تكاليف ربحية',
    hash: inSetup('tmsone-allocation-settings'), anchor: 'tmsone-allocation-settings', access: 'finance' },
  { name: ['Number Series', 'تسلسل الأرقام', 'Séries de numérotation'], terms: 'number series sequence document numbering prefix next number مسلسل ترقيم بادئة تسلسل',
    hash: settingsLinks.numbers, access: 'organisation' },
  { name: ['Feature Flags', 'مفاتيح الميزات', 'Activation des fonctionnalités'], terms: 'feature flags toggle enable disable team chat pop ups assistant tenant ميزات تفعيل تعطيل دردشة مساعد',
    hash: settingsLinks.features, access: 'branch' },
  { name: ['Notifications & Email', 'الإشعارات والبريد الإلكتروني', 'Notifications et e-mails'], terms: 'notify notifications email mail smtp operational alert alerts email preferences courriel messagerie إشعار تنبيه تنبيهات البريد الإلكتروني',
    hash: settingsLinks.notifications, access: 'branch' },
] as const satisfies readonly Setting[]

export function isSettingsHash(hash: string) {
  return hash === settingsLinks.operating || hash === inSetup('copyright') || searchableSettings.some(setting => setting.hash === hash)
}

export function settingsSection(hash: string): SettingsSection {
  if (hash === inSetup('copyright') || hash === settingsLinks.global || hash.startsWith(settingsLinks.global + '/')) return 'global'
  if (hash === settingsLinks.numbers) return 'numbers'
  if (hash === settingsLinks.features) return 'features'
  if (hash === settingsLinks.notifications) return 'notifications'
  return 'operating'
}

export function settingsAnchor(hash: string) {
  if (hash === inSetup('copyright')) return 'copyright'
  const setting = searchableSettings.find(item => item.hash === hash)
  return setting && 'anchor' in setting ? setting.anchor : undefined
}

export type WorkspaceSearchEntry = {
  id: string
  name: string
  group: string
  alternateNames: readonly string[]
  terms: string
}

export const screenSynonyms: Readonly<Partial<Record<string, string>>> = {
  'Tracking & POD': 'proof of delivery signature tracking delivery preuve livraison إثبات التسليم توقيع',
  'Dispatch & Trips': 'trip shipment dispatch journey trajet transport expédition رحلة رحلات ترحيل',
  'Vehicles & Availability': 'truck vehicle tractor fleet vehicle master camion tracteur flotte شاحنة شاحنات مركبة',
  Tyres: 'tires wheels axles pneumatiques roues essieux عجلات محاور',
  Fuel: 'diesel refuel tank pump gazole plein réservoir pompe ديزل خزان مضخة',
  'Customer Billing': 'invoice invoices proforma credit note facture avoir فاتورة فواتير',
  'Audit Trail': 'audit log activity history historique activité سجل نشاط تاريخ',
  'Tenant Users': 'staff users employees members personnel utilisateurs employés membres موظفين أعضاء مستخدمين',
  'Master Data': 'masters customers suppliers carriers equipment locations charge codes clients fournisseurs transporteurs équipements sites وحدات عملاء موردين مواقع',
  'Setup & Configuration': 'settings configuration setup preferences paramètres réglages préférences خيارات إعدادات تهيئة',
}

export function normalizeSearch(text: string) {
  return text.normalize('NFKD').replace(/\p{M}|ـ/gu, '').replace(/[أإآٱ]/g, 'ا').replace(/ى/g, 'ي')
    .toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').replace(/(^| )ال(?=\p{Script=Arabic}{3})/gu, '$1').trim()
}

export function findWorkspaceMatches(entries: readonly WorkspaceSearchEntry[], input: string) {
  const query = normalizeSearch(input)
  if (!query) return []
  const words = query.split(' ')
  return entries.flatMap(entry => {
    const names = [entry.name, ...entry.alternateNames].map(normalizeSearch)
    const nameText = names.join(' ')
    const nameWords = nameText.split(' ')
    const terms = normalizeSearch(entry.terms)
    const searchable = [nameText, normalizeSearch(entry.group), terms].join(' ')
    if (!words.every(word => searchable.includes(word))) return []
    const termWords = terms.split(' ')
    const score = names.includes(query) ? 5 : names.some(name => name.startsWith(query)) ? 4
      : words.every(word => nameWords.some(part => part.startsWith(word))) ? 3
      : words.every(word => termWords.includes(word)) ? 2 : 1
    return [{ entry, score }]
  }).sort((a, b) => b.score - a.score).map(({ entry }) => entry)
}
