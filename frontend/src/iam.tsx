import { GridTable } from './grid-table'
import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { AccountEmailDrawer } from './account-email'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory, RecordHistoryButton } from './record-history'
import { RecoveryCodeButton } from './recovery'
import { appText } from './app-locale'
import type { Locale } from './transport-model'
import './iam.css'

interface WorkspaceProps {
  tenantId: string
  locale: Locale
  canManage: boolean
  canViewHistory?: boolean
  initialId?: string
  onAccessChanged: () => void
  onBackToAudit?: () => void
}

interface RolesWorkspaceProps extends WorkspaceProps {
  platformAdmin: boolean
}

interface Role {
  id: string
  code: string
  name: string
  nameAr: string | null
  description: string | null
  lockedTemplate: boolean
  systemTemplate: boolean
  permissionKeys: string[]
}

interface Permission {
  key: string
  module: string
  action: string
  description: string
  sensitive: boolean
}

interface Member {
  id: string
  username: string
  displayName: string
  email: string | null
  canEditEmail?: boolean
  status: string
  roleIds: string[]
}

interface MemberWorkspaceProps extends WorkspaceProps {
  platformAdmin: boolean
  currentUsername: string
}

type MemberStatus = 'ACTIVE' | 'SUSPENDED'
type AuthenticationPolicy = {
  minimumLength: number
  uppercase: boolean
  lowercase: boolean
  number: boolean
  special: boolean
  expiryDays: number | null
  attempts: number
  lockoutMinutes: number
  sessionMinutes: number
}
type RoleDraft = { code: string; name: string; nameAr: string; description: string; permissionKeys: string[] }
type MemberDraft = { username: string; displayName: string; email: string; password: string; roleIds: string[]; status: MemberStatus }
type RoleCreation = 'custom' | 'superadmin'

const en = {
  roles: 'Tenant roles', newRole: 'New role', searchRoles: 'Find a role', editRole: 'Edit role',
  enableSuperAdmin: 'Enable SuperAdmin', customerAdmin: 'Customer administrator',
  superAdminScope: 'SuperAdmin can manage operations, users and roles in this organisation. Tenant creation and Global Settings require a platform administrator.',
  reservedRoleCode: 'The SUPERADMIN code is reserved for the customer administrator role.',
  roleCode: 'Role code', roleName: 'Role name', arabicName: 'Name in Arabic', description: 'Description',
  template: 'System template', locked: 'This role is managed by tmsOne.ai. Create a custom role to set your own permissions.',
  readOnly: 'Read only', noRoles: 'No roles in this tenant.', noRoleResults: 'No roles match your search.',
  permissions: 'Permissions', modules: 'Modules with access', sensitive: 'Sensitive actions',
  permissionHint: 'Granting an action also grants View. Removing View clears the other actions in that module.',
  restrictedHint: 'IAM administration is reserved for platform and tenant administrators.',
  granted: 'granted', roleSaved: 'Role saved.', createRole: 'Create role', save: 'Save changes',
  saving: 'Saving…', cancel: 'Cancel', loading: 'Loading workspace…', retry: 'Try again',
  forbidden: 'You do not have access to this action.', sessionExpired: 'Your session has ended. Sign in again to continue.',
  requestFailed: 'tmsOne.ai could not complete the request. Try again.',
  users: 'Tenant users', addUser: 'Add user', searchUsers: 'Find a user by name or username',
  username: 'Username', displayName: 'Display name', email: 'Email', password: 'Initial password',
  passwordHelp: 'Use a password that meets the tenant password policy. The user will use it to sign in.',
  assignedRoles: 'Assigned roles', noMembers: 'No users have been added to this tenant.', noUserResults: 'No users match your search.',
  noAssignments: 'No roles assigned', noAssignableRoles: 'Create or choose a tenant role before adding users.',
  requireRole: 'Select at least one role.', membershipStatus: 'Access', manage: 'Manage', editUser: 'Manage user access',
  active: 'Active', suspended: 'Suspended', invited: 'Invited', removed: 'Removed',
  membershipHelp: 'Suspending access blocks this user in the current tenant.',
  userSaved: 'User access saved.', userCreated: 'User created.',
  authPolicy: 'Authentication policy', authPolicySaved: 'Authentication policy saved.',
  authPolicyHelp: 'For accounts in multiple workspaces, tmsOne.ai applies the strictest active tenant settings.',
  minimumLength: 'Minimum password length', uppercase: 'Uppercase letter', lowercase: 'Lowercase letter',
  number: 'Number', special: 'Special character', passwordRules: 'Required characters',
  expiryDays: 'Password expiry (days)', noExpiry: 'Leave blank for no expiry.',
  attempts: 'Failed attempts before lockout', lockoutMinutes: 'Lockout duration (minutes)',
  sessionMinutes: 'Session idle timeout (minutes)',
}

const ar: typeof en = {
  roles: 'أدوار المستأجر', newRole: 'دور جديد', searchRoles: 'البحث عن دور', editRole: 'تعديل الدور',
  enableSuperAdmin: 'تفعيل SuperAdmin', customerAdmin: 'مسؤول المؤسسة',
  superAdminScope: 'يمكن لمسؤول المؤسسة إدارة العمليات والمستخدمين والأدوار في هذه المؤسسة. يتطلب إنشاء المستأجرين وإدارة الإعدادات العامة صلاحيات مسؤول المنصة.',
  reservedRoleCode: 'رمز SUPERADMIN محجوز لدور مسؤول المؤسسة.',
  roleCode: 'رمز الدور', roleName: 'اسم الدور', arabicName: 'الاسم بالعربية', description: 'الوصف',
  template: 'قالب النظام', locked: 'يدير tmsOne.ai هذا الدور. أنشئ دوراً مخصصاً لتحديد صلاحياتك.',
  readOnly: 'للقراءة فقط', noRoles: 'لا توجد أدوار في هذا المستأجر.', noRoleResults: 'لا توجد أدوار مطابقة للبحث.',
  permissions: 'الصلاحيات', modules: 'الوحدات المتاحة', sensitive: 'الإجراءات الحساسة',
  permissionHint: 'منح إجراء يمنح صلاحية العرض أيضاً. إلغاء العرض يلغي الإجراءات الأخرى في الوحدة.',
  restrictedHint: 'تقتصر إدارة الهوية والصلاحيات على مسؤولي المنصة والمستأجر.',
  granted: 'ممنوحة', roleSaved: 'تم حفظ الدور.', createRole: 'إنشاء الدور', save: 'حفظ التغييرات',
  saving: 'جارٍ الحفظ…', cancel: 'إلغاء', loading: 'جارٍ تحميل مساحة العمل…', retry: 'إعادة المحاولة',
  forbidden: 'ليست لديك صلاحية لهذا الإجراء.', sessionExpired: 'انتهت الجلسة. سجّل الدخول مجدداً للمتابعة.',
  requestFailed: 'تعذر إكمال الطلب. حاول مرة أخرى.',
  users: 'مستخدمو المستأجر', addUser: 'إضافة مستخدم', searchUsers: 'البحث بالاسم أو اسم المستخدم',
  username: 'اسم المستخدم', displayName: 'اسم العرض', email: 'البريد الإلكتروني', password: 'كلمة المرور الأولية',
  passwordHelp: 'اختر كلمة مرور تتوافق مع سياسة المستأجر. سيستخدمها المستخدم لتسجيل الدخول.',
  assignedRoles: 'الأدوار المسندة', noMembers: 'لم تتم إضافة مستخدمين إلى هذا المستأجر.', noUserResults: 'لا يوجد مستخدمون مطابقون للبحث.',
  noAssignments: 'لا توجد أدوار مسندة', noAssignableRoles: 'أنشئ أو اختر دوراً في المستأجر قبل إضافة المستخدمين.',
  requireRole: 'اختر دوراً واحداً على الأقل.', membershipStatus: 'الوصول', manage: 'إدارة', editUser: 'إدارة وصول المستخدم',
  active: 'نشط', suspended: 'موقوف', invited: 'مدعو', removed: 'تمت إزالته',
  membershipHelp: 'يمنع إيقاف الوصول هذا المستخدم من دخول المستأجر الحالي.',
  userSaved: 'تم حفظ وصول المستخدم.', userCreated: 'تم إنشاء المستخدم.',
  authPolicy: 'سياسة المصادقة', authPolicySaved: 'تم حفظ سياسة المصادقة.',
  authPolicyHelp: 'للحسابات في مساحات عمل متعددة، يطبق tmsOne.ai إعدادات المستأجر النشط الأكثر صرامة.',
  minimumLength: 'الحد الأدنى لطول كلمة المرور', uppercase: 'حرف كبير', lowercase: 'حرف صغير',
  number: 'رقم', special: 'رمز خاص', passwordRules: 'الأحرف المطلوبة',
  expiryDays: 'انتهاء صلاحية كلمة المرور (بالأيام)', noExpiry: 'اترك الحقل فارغًا لعدم انتهاء الصلاحية.',
  attempts: 'المحاولات الفاشلة قبل القفل', lockoutMinutes: 'مدة القفل (بالدقائق)',
  sessionMinutes: 'مهلة خمول الجلسة (بالدقائق)',
}

const fr: typeof en = {
  roles: 'Rôles de l’organisation', newRole: 'Nouveau rôle', searchRoles: 'Rechercher un rôle', editRole: 'Modifier le rôle',
  enableSuperAdmin: 'Activer SuperAdmin', customerAdmin: 'Administration de l’organisation',
  superAdminScope: 'SuperAdmin peut gérer les opérations, les utilisateurs et les rôles de cette organisation. La création d’organisations et les paramètres globaux relèvent de l’administration de la plateforme.',
  reservedRoleCode: 'Le code SUPERADMIN est réservé au rôle d’administration de l’organisation.',
  roleCode: 'Code du rôle', roleName: 'Nom du rôle', arabicName: 'Nom en arabe', description: 'Description',
  template: 'Modèle système', locked: 'Ce rôle est géré par tmsOne.ai. Créez un rôle personnalisé pour définir vos propres autorisations.',
  readOnly: 'Lecture seule', noRoles: 'Aucun rôle dans cette organisation.', noRoleResults: 'Aucun rôle ne correspond à votre recherche.',
  permissions: 'Autorisations', modules: 'Modules accessibles', sensitive: 'Actions sensibles',
  permissionHint: 'Accorder une action donne aussi accès à la consultation. Retirer la consultation révoque les autres actions du module.',
  restrictedHint: 'La gestion des identités et des accès est réservée aux administrateurs de la plateforme et de l’organisation.',
  granted: 'accordées', roleSaved: 'Rôle enregistré.', createRole: 'Créer le rôle', save: 'Enregistrer les modifications',
  saving: 'Enregistrement…', cancel: 'Annuler', loading: 'Chargement de l’espace de travail…', retry: 'Réessayer',
  forbidden: 'Vous ne disposez pas des autorisations pour cette action.', sessionExpired: 'Votre session a expiré. Reconnectez-vous pour continuer.',
  requestFailed: 'tmsOne.ai n’a pas pu traiter la demande. Réessayez.',
  users: 'Utilisateurs de l’organisation', addUser: 'Ajouter un utilisateur', searchUsers: 'Rechercher par nom ou identifiant',
  username: 'Identifiant', displayName: 'Nom affiché', email: 'Adresse e-mail', password: 'Mot de passe initial',
  passwordHelp: 'Choisissez un mot de passe conforme à la politique de l’organisation. L’utilisateur s’en servira pour se connecter.',
  assignedRoles: 'Rôles attribués', noMembers: 'Aucun utilisateur dans cette organisation.', noUserResults: 'Aucun utilisateur ne correspond à votre recherche.',
  noAssignments: 'Aucun rôle attribué', noAssignableRoles: 'Créez ou choisissez un rôle dans l’organisation avant d’ajouter des utilisateurs.',
  requireRole: 'Sélectionnez au moins un rôle.', membershipStatus: 'Accès', manage: 'Gérer', editUser: 'Gérer l’accès de l’utilisateur',
  active: 'Actif', suspended: 'Suspendu', invited: 'Invité', removed: 'Retiré',
  membershipHelp: 'La suspension bloque l’accès de cet utilisateur à l’organisation sélectionnée.',
  userSaved: 'Accès de l’utilisateur enregistré.', userCreated: 'Utilisateur créé.',
  authPolicy: 'Politique d’authentification', authPolicySaved: 'Politique d’authentification enregistrée.',
  authPolicyHelp: 'Pour les comptes rattachés à plusieurs espaces de travail, tmsOne.ai applique la politique active la plus stricte.',
  minimumLength: 'Longueur minimale du mot de passe', uppercase: 'Lettre majuscule', lowercase: 'Lettre minuscule',
  number: 'Chiffre', special: 'Caractère spécial', passwordRules: 'Caractères obligatoires',
  expiryDays: 'Expiration du mot de passe (jours)', noExpiry: 'Laissez vide pour une durée illimitée.',
  attempts: 'Échecs avant verrouillage', lockoutMinutes: 'Durée du verrouillage (minutes)',
  sessionMinutes: 'Délai d’inactivité de la session (minutes)',
}

const modules = {
  en: { control_tower: 'Control Tower', transport: 'Transport Management', fleet: 'Fleet Management',
    fleet_care: 'Fleet Care', finance: 'Transport Commercials & Profitability', digital: 'Digital Ecosystem',
    analytics: 'Business Intelligence', integrations: 'Shared Data & Integration', iam: 'IAM & Administration',
    audit: 'Record history', 'audit.trail': 'Audit Trail', settings: 'Settings' },
  ar: { control_tower: 'برج المراقبة', transport: 'إدارة النقل', fleet: 'إدارة الأسطول',
    fleet_care: 'العناية بالأسطول', finance: 'العمليات التجارية للنقل والربحية', digital: 'الخدمات الرقمية',
    analytics: 'ذكاء الأعمال', integrations: 'البيانات المشتركة والتكامل', iam: 'إدارة الهوية والصلاحيات',
    audit: 'سجل التغييرات', 'audit.trail': 'سجل التدقيق', settings: 'الإعدادات' },
  fr: { control_tower: 'Tour de contrôle', transport: 'Gestion du transport', fleet: 'Gestion de la flotte',
    fleet_care: 'Entretien de la flotte', finance: 'Gestion commerciale et rentabilité du transport', digital: 'Services numériques',
    analytics: 'Analyse décisionnelle', integrations: 'Données partagées et intégration', iam: 'Identités et administration',
    audit: 'Historique des modifications', 'audit.trail': 'Journal d’audit', settings: 'Paramètres' },
} satisfies Record<Locale, Record<string, string>>

const actions = {
  en: { view: 'View', create: 'Create', update: 'Update', delete: 'Delete', approve: 'Approve',
    dispatch: 'Dispatch', post: 'Post', reverse: 'Reverse', export: 'Export', configure: 'Configure' },
  ar: { view: 'عرض', create: 'إنشاء', update: 'تحديث', delete: 'حذف', approve: 'اعتماد',
    dispatch: 'إرسال', post: 'ترحيل', reverse: 'عكس', export: 'تصدير', configure: 'تهيئة' },
  fr: { view: 'Consulter', create: 'Créer', update: 'Modifier', delete: 'Supprimer', approve: 'Approuver',
    dispatch: 'Expédier', post: 'Comptabiliser', reverse: 'Contrepasser', export: 'Exporter', configure: 'Configurer' },
} satisfies Record<Locale, Record<string, string>>

const auditPermissionLabels: Record<Locale, Record<string, string>> = {
  en: { 'audit.history': 'View record history', 'audit.trail.view': 'View Audit Trail', 'audit.trail.export': 'Export Audit Trail to Excel' },
  ar: { 'audit.history': 'عرض سجل تغييرات السجلات', 'audit.trail.view': 'عرض سجل التدقيق', 'audit.trail.export': 'تصدير سجل التدقيق إلى Excel' },
  fr: { 'audit.history': 'Consulter l’historique des modifications', 'audit.trail.view': 'Consulter le journal d’audit',
    'audit.trail.export': 'Exporter le journal d’audit vers Excel' },
}

const emptyRole: RoleDraft = { code: '', name: '', nameAr: '', description: '', permissionKeys: [] }
const emptyMember: MemberDraft = { username: '', displayName: '', email: '', password: '', roleIds: [], status: 'ACTIVE' }
const superAdminCode = 'SUPERADMIN'

function isCustomerAdminRole(role: Role) {
  return role.code === superAdminCode && role.lockedTemplate && role.systemTemplate
}

function roleName(role: Role, locale: Locale) {
  return locale === 'ar' ? role.nameAr || role.name : role.name
}

function translatedLabel(names: Record<string, string>, key: string) {
  return names[key] || key
}

function permissionLabel(permission: Permission, locale: Locale) {
  return auditPermissionLabels[locale][permission.key] ?? translatedLabel(actions[locale], permission.action)
}

function errorText(error: unknown, t: typeof en) {
  if (error instanceof ApiError) {
    if (error.status === 401) return t.sessionExpired
    if (error.status === 403) return t.forbidden
    if (error.status >= 400 && error.status < 500) return error.message
  }
  return t.requestFailed
}

function useWorkspaceData<T>(fetchData: () => Promise<T>) {
  const [data, setData] = useState<T>()
  const [error, setError] = useState<unknown>(null)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    let mounted = true
    void fetchData().then(result => {
      if (mounted) setData(result)
    }).catch((failure: unknown) => {
      if (mounted) setError(failure)
    })
    return () => { mounted = false }
  }, [fetchData, attempt])

  const retry = () => {
    setError(null)
    setAttempt(previous => previous + 1)
  }

  return { data, setData, error, retry }
}

function LoadStatus({ error, retry, t }: { error: unknown; retry: () => void; t: typeof en }) {
  return <section className="panel iam-load" aria-live="polite">
    {error ? <>
      <p role="alert">{errorText(error, t)}</p>
      <button type="button" className="secondary" onClick={retry}>{t.retry}</button>
    </> : <p role="status">{t.loading}</p>}
  </section>
}

export function RolesWorkspace({ tenantId, locale, canManage, platformAdmin, canViewHistory = false, onAccessChanged, initialId, onBackToAudit }: RolesWorkspaceProps) {
  const t = { en, ar, fr }[locale]
  const base = `/api/v1/tenants/${tenantId}/iam`
  const fetchData = useCallback(async () => {
    const [roles, permissions] = await Promise.all([
      api<Role[]>(`${base}/roles`), api<Permission[]>(`${base}/permissions`),
    ])
    return { roles, permissions }
  }, [base])
  const { data, setData, error, retry } = useWorkspaceData(fetchData)
  const [search, setSearch] = useState('')
  const [selected, setSelected] = useState(initialId ?? '')
  const [creation, setCreation] = useState<RoleCreation>()
  const [changes, setChanges] = useState<RoleDraft | null>(null)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState<unknown>(null)
  const [saved, setSaved] = useState(false)

  if (!data) return <LoadStatus error={error} retry={retry} t={t} />

  const { roles, permissions } = data
  const role = creation ? undefined : roles.find(item => item.id === selected)
  const canEnableSuperAdmin = platformAdmin && canManage && !roles.some(item => item.code === superAdminCode)
  const enablingSuperAdmin = creation === 'superadmin'
  const draft = changes ?? (role ? {
    code: role.code,
    name: role.name,
    nameAr: role.nameAr ?? '',
    description: role.description ?? '',
    permissionKeys: role.permissionKeys,
  } : emptyRole)
  const editable = canManage && (creation === 'custom' || Boolean(role && !role.lockedTemplate))
  const reservedCode = creation === 'custom' && draft.code.toUpperCase() === superAdminCode
  const checked = new Set(draft.permissionKeys)
  const grouped = new Map<string, Permission[]>()
  for (const permission of permissions) {
    const entries = grouped.get(permission.module)
    if (entries) entries.push(permission)
    else grouped.set(permission.module, [permission])
  }
  const granted = permissions.filter(permission => checked.has(permission.key))
  const searchText = search.trim().toLowerCase()
  const visibleRoles = roles.filter(item => [item.code, item.name, item.nameAr].some(value => value?.toLowerCase().includes(searchText)))

  const open = (id: string, mode?: RoleCreation) => {
    setSelected(id)
    setCreation(mode)
    setChanges(null)
    setSaveError(null)
    setSaved(false)
  }

  const changePermission = (permission: Permission, enabled: boolean) => {
    const next = new Set(draft.permissionKeys)
    if (enabled) {
      next.add(permission.key)
      const view = grouped.get(permission.module)?.find(item => item.action === 'view')
      if (view) next.add(view.key)
    } else if (permission.action === 'view') {
      grouped.get(permission.module)?.forEach(item => next.delete(item.key))
    } else {
      next.delete(permission.key)
    }
    setChanges({ ...draft, permissionKeys: [...next] })
  }

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (saving || reservedCode || !(editable || enablingSuperAdmin && canEnableSuperAdmin)) return
    setSaving(true)
    setSaved(false)
    setSaveError(null)
    const fields = { name: draft.name, nameAr: draft.nameAr, description: draft.description, permissionKeys: draft.permissionKeys }
    const body = enablingSuperAdmin ? { code: superAdminCode, name: 'SuperAdmin', nameAr: 'المسؤول الأعلى للمؤسسة', permissionKeys: [] }
      : creation ? { ...fields, code: draft.code } : fields
    try {
      const result = await api<Role>(creation ? `${base}/roles` : `${base}/roles/${role?.id}`, {
        method: creation ? 'POST' : 'PUT',
        body: JSON.stringify(body),
      })
      setData(previous => previous && ({
        ...previous,
        roles: creation ? [...previous.roles, result] : previous.roles.map(item => item.id === result.id ? result : item),
      }))
      open(result.id)
      setSaved(true)
      onAccessChanged()
    } catch (failure) {
      setSaveError(failure)
    } finally {
      setSaving(false)
    }
  }

  const openDetails = appText(locale, 'Open role', 'فتح الدور', 'Ouvrir le rôle')
  return <div className="iam-workspace" lang={locale}>
    <section className="panel iam-role-list" aria-label={t.roles}>
      <header className="panel-head"><h2>{t.roles}</h2>
        {canManage && <div className="member-actions">
          {canEnableSuperAdmin && <button type="button" className="secondary" aria-haspopup="dialog" onClick={() => open('', 'superadmin')} disabled={saving}>{t.enableSuperAdmin}</button>}
          <button type="button" className="primary" aria-haspopup="dialog" onClick={() => open('', 'custom')} disabled={saving}>+ {t.newRole}</button>
        </div>}
      </header>
      <label className="iam-field">{t.searchRoles}<input className="field" type="search" value={search} onChange={event => setSearch(event.target.value)} /></label>
      {!!visibleRoles.length && <div className="table-wrap iam-role-register"><GridTable gridId="role-register" pagination pageResetKey={search}>
        <thead><tr>
          <th scope="col">{t.roleName}</th>
          <th scope="col">{t.roleCode}</th>
          <th scope="col">{t.permissions}</th>
          <th scope="col">{appText(locale, 'Type', 'النوع', 'Type')}</th>
          <th scope="col">{appText(locale, 'Action', 'الإجراء', 'Action')}</th>
        </tr></thead>
        <tbody>{visibleRoles.map(item => <tr key={item.id}>
          <th scope="row">{roleName(item, locale)}</th>
          <td><bdi>{item.code}</bdi></td>
          <td data-grid-value={item.permissionKeys.length}>{new Intl.NumberFormat(locale).format(item.permissionKeys.length)}</td>
          <td>{isCustomerAdminRole(item) ? t.customerAdmin : item.systemTemplate ? t.template : appText(locale, 'Custom role', 'دور مخصص', 'Rôle personnalisé')}</td>
          <td><button type="button" className="small-button iam-role-option" aria-haspopup="dialog"
            aria-label={openDetails + ' · ' + roleName(item, locale)} onClick={() => open(item.id)}>{openDetails}</button></td>
        </tr>)}</tbody>
      </GridTable></div>}
      {!visibleRoles.length && <p className="iam-muted">{roles.length ? t.noRoleResults : t.noRoles}</p>}
    </section>

    {enablingSuperAdmin && <EntryDrawer title={t.enableSuperAdmin} busy={saving} onClose={() => open('')}>
      <form className="iam-editor prototype-form" onSubmit={submit} aria-busy={saving}>
        <p className="iam-notice">{t.superAdminScope}</p>
        {saveError ? <p className="iam-feedback iam-error" role="alert">{errorText(saveError, t)}</p> : null}
        <div className="iam-form-actions entry-actions">
          <button type="button" className="secondary" disabled={saving} onClick={() => open('')}>{t.cancel}</button>
          <button type="submit" className="primary" disabled={saving || !canEnableSuperAdmin}>{saving ? t.saving : t.enableSuperAdmin}</button>
        </div>
      </form>
    </EntryDrawer>}

    {(creation === 'custom' || role) && <EntryDrawer title={role ? roleName(role, locale) : t.newRole}
      description={role ? role.code : undefined} busy={saving} wide onClose={() => open('')}>
    <form className="iam-editor prototype-form" onSubmit={submit} aria-busy={saving}>
      <header className="panel-head">
        {role?.systemTemplate && <p className="iam-muted">{isCustomerAdminRole(role) ? t.customerAdmin : t.template}</p>}
        <div className="member-actions">
          {!editable && <span className="iam-tag">{t.readOnly}</span>}
          {role && <RecordHistoryButton key={role.id} base={base} kind="ROLE" id={role.id}
            locale={locale} enabled={canViewHistory} title={roleName(role, locale)} />}
          {role && role.id === initialId && onBackToAudit && <BackToAudit locale={locale} disabled={saving} onClick={onBackToAudit} />}
        </div>
      </header>
      {role?.lockedTemplate && <p className="iam-notice">{isCustomerAdminRole(role) ? t.superAdminScope : t.locked}</p>}
      {!editable && role?.description && !isCustomerAdminRole(role) && <p className="iam-muted">{role.description}</p>}
      {editable && <fieldset className="iam-field-grid" disabled={saving}>
        <legend>{appText(locale, 'Role details', 'بيانات الدور', 'Détails du rôle')}</legend>
        <label className="iam-field"><span>{t.roleCode}</span><input className="field" dir="ltr" value={draft.code} required readOnly={!creation} maxLength={60} pattern="[A-Za-z0-9][A-Za-z0-9_\-]*" aria-invalid={reservedCode || undefined} onChange={event => setChanges({ ...draft, code: event.target.value })} /></label>
        <label className="iam-field"><span>{t.roleName}</span><input className="field" dir="auto" value={draft.name} required maxLength={120} onChange={event => setChanges({ ...draft, name: event.target.value })} /></label>
        <label className="iam-field"><span>{t.arabicName}</span><input className="field" dir="rtl" lang="ar" value={draft.nameAr} maxLength={120} onChange={event => setChanges({ ...draft, nameAr: event.target.value })} /></label>
        <label className="iam-field iam-full-field"><span>{t.description}</span><textarea className="field" dir="auto" value={draft.description} maxLength={1000} onChange={event => setChanges({ ...draft, description: event.target.value })} /></label>
      </fieldset>}
      {reservedCode && <p className="iam-feedback iam-error" role="alert">{t.reservedRoleCode}</p>}
      <div className="iam-summary">
        <div><span>{t.permissions}</span><strong>{granted.length} / {permissions.length}</strong></div>
        <div><span>{t.modules}</span><strong>{new Set(granted.map(item => item.module)).size} / {grouped.size}</strong></div>
        <div><span>{t.sensitive}</span><strong>{granted.filter(item => item.sensitive).length}</strong></div>
      </div>
      {editable && <p className="iam-muted">{t.permissionHint} {t.restrictedHint}</p>}
      <div className="iam-permissions" aria-label={t.permissions}>
        {[...grouped.entries()].map(([module, entries], index) => <details className="iam-module" key={module} open={index === 0}>
          <summary><strong>{translatedLabel(modules[locale], module)}</strong><span>{entries.filter(item => checked.has(item.key)).length} / {entries.length} {t.granted}</span></summary>
          <div className="iam-actions">
            {entries.map(permission => <label className={`iam-check${permission.sensitive ? ' iam-sensitive' : ''}`} key={permission.key} title={locale === 'en' ? permission.description : undefined}>
              <input type="checkbox" checked={checked.has(permission.key)} disabled={!editable || saving || (module === 'iam' && permission.action !== 'view')} onChange={event => changePermission(permission, event.target.checked)} />
              {permissionLabel(permission, locale)}
              {permission.sensitive && <span className="iam-sensitive-dot" role="img" aria-label={t.sensitive} title={t.sensitive} />}
            </label>)}
          </div>
        </details>)}
      </div>
      {saveError ? <p className="iam-feedback iam-error" role="alert">{errorText(saveError, t)}</p> : null}
      {saved && <p className="iam-feedback iam-success" role="status">{t.roleSaved}</p>}
      {editable && <div className="iam-form-actions entry-actions">
        {(creation || changes) && <button type="button" className="secondary" disabled={saving} onClick={() => open('')}>{t.cancel}</button>}
        <button type="submit" className="primary" disabled={saving || reservedCode || (!creation && !changes)}>{saving ? t.saving : creation ? t.createRole : t.save}</button>
      </div>}
    </form>
    </EntryDrawer>}
  </div>
}

function BackToAudit({ locale, disabled, onClick }: { locale: Locale; disabled?: boolean; onClick: () => void }) {
  return <button type="button" className="secondary" disabled={disabled} onClick={onClick}>
    {appText(locale, 'Back to Audit Trail', 'العودة إلى سجل التدقيق', 'Retour au journal d’audit')}
  </button>
}

export function MembersWorkspace({ tenantId, locale, canManage, canViewHistory = false, platformAdmin, currentUsername, onAccessChanged, initialId, onBackToAudit }: MemberWorkspaceProps) {
  const t = { en, ar, fr }[locale]
  const base = `/api/v1/tenants/${tenantId}/iam`
  const fetchData = useCallback(async () => {
    const [members, roles] = await Promise.all([api<Member[]>(`${base}/members`), api<Role[]>(`${base}/roles`)])
    return { members, roles }
  }, [base])
  const { data, setData, error, retry } = useWorkspaceData(fetchData)
  const [search, setSearch] = useState('')
  const [edit, setEdit] = useState<{ id?: string; draft: MemberDraft } | null>(null)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState<unknown>(null)
  const [chooseRole, setChooseRole] = useState(false)
  const [notice, setNotice] = useState('')
  const [policyOpen, setPolicyOpen] = useState(false)
  const [emailMember, setEmailMember] = useState<Member>()
  const [inspectId, setInspectId] = useState(initialId)

  if (!data) return <LoadStatus error={error} retry={retry} t={t} />

  const { members, roles } = data
  const protectedRoleIds = new Set(roles.filter(role => role.code === 'TENANT_ADMIN' || isCustomerAdminRole(role)).map(role => role.id))
  const assignable = roles.filter(role => platformAdmin || !protectedRoleIds.has(role.id))
  const searchText = search.trim().toLowerCase()
  const visibleMembers = members.filter(member => [member.username, member.displayName].some(value => value.toLowerCase().includes(searchText)))
  const inspected = members.find(member => member.id === inspectId)
  const statusNames: Record<string, string> = { ACTIVE: t.active, SUSPENDED: t.suspended, INVITED: t.invited, REMOVED: t.removed }

  const mayEdit = (member: Member) => canManage
    && member.username.toLowerCase() !== currentUsername.toLowerCase()
    && (member.status === 'ACTIVE' || member.status === 'SUSPENDED')
    && (platformAdmin || !member.roleIds.some(id => protectedRoleIds.has(id)))

  const open = (member?: Member) => {
    setSaveError(null)
    setChooseRole(false)
    setNotice('')
    if (!member) {
      setEdit({ draft: { ...emptyMember } })
      return
    }
    setEdit({ id: member.id, draft: {
      username: member.username,
      displayName: member.displayName,
      email: member.email ?? '',
      password: '',
      roleIds: member.roleIds,
      status: member.status === 'SUSPENDED' ? 'SUSPENDED' : 'ACTIVE',
    } })
  }

  const changeDraft = (fields: Partial<MemberDraft>) => {
    setEdit(previous => previous && { ...previous, draft: { ...previous.draft, ...fields } })
  }

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!edit || saving || !canManage) return
    setSaveError(null)
    if (!edit.draft.roleIds.length) {
      setChooseRole(true)
      return
    }
    setSaving(true)
    const { username, displayName, email, password, roleIds, status } = edit.draft
    const body = edit.id ? { roleIds, status } : { username, displayName, email: email || undefined, password, roleIds }
    try {
      const result = await api<Member>(edit.id ? `${base}/members/${edit.id}` : `${base}/members`, {
        method: edit.id ? 'PUT' : 'POST', body: JSON.stringify(body),
      })
      setData(previous => previous && ({
        ...previous,
        members: edit.id ? previous.members.map(item => item.id === result.id ? result : item) : [...previous.members, result],
      }))
      setNotice(edit.id ? 'saved' : 'created')
      setEdit(null)
      onAccessChanged()
    } catch (failure) {
      setSaveError(failure)
    } finally {
      setSaving(false)
    }
  }

  return <div className="iam-workspace" lang={locale}>
    <section className="panel iam-members">
      <header className="panel-head">
        <h2>{t.users}</h2>
        {canManage && <div className="member-actions">
          <button type="button" className="secondary" onClick={() => setPolicyOpen(true)}>{t.authPolicy}</button>
          <button type="button" className="primary" onClick={() => open()} disabled={saving || !assignable.length}>+ {t.addUser}</button>
        </div>}
      </header>
      {canManage && !assignable.length && <p className="iam-notice">{t.noAssignableRoles}</p>}
      {notice && <p className="iam-feedback iam-success" role="status">
        {notice === 'policy' ? t.authPolicySaved : notice === 'created' ? t.userCreated : t.userSaved}
      </p>}
      {members.length > 0 && <label className="iam-field iam-member-search">{t.searchUsers}<input className="field" type="search" value={search} onChange={event => setSearch(event.target.value)} /></label>}
      {!!visibleMembers.length && <div className="table-wrap iam-member-table"><GridTable gridId="tenant-member-register">
        <thead><tr>
          <th scope="col">{t.displayName}</th><th scope="col">{t.username}</th><th scope="col">{t.email}</th>
          <th scope="col">{t.assignedRoles}</th><th scope="col">{t.membershipStatus}</th>
          {(canManage || canViewHistory) && <th scope="col">{t.manage}</th>}
        </tr></thead>
        <tbody>{visibleMembers.map(member => <tr key={member.id}>
          <th scope="row">{member.displayName}</th>
          <td><bdi>{member.username}</bdi></td><td><bdi>{member.email || '—'}</bdi></td>
          <td>{member.roleIds.map(id => roles.find(role => role.id === id)).filter((role): role is Role => Boolean(role)).map(role => roleName(role, locale)).join(locale === 'ar' ? '، ' : ', ') || t.noAssignments}</td>
          <td><span className={`iam-tag${member.status === 'ACTIVE' ? ' iam-tag-active' : ''}`}>{statusNames[member.status] ?? member.status}</span></td>
          {(canManage || canViewHistory) && <td><div className="member-actions">
            {mayEdit(member) && <>
              <button type="button" className="small-button" disabled={saving} aria-label={`${t.manage} · ${member.displayName}`} onClick={() => open(member)}>{t.manage}</button>
              {member.status === 'ACTIVE' && <RecoveryCodeButton tenantId={tenantId} membershipId={member.id} locale={locale} />}
            </>}
            {member.canEditEmail && <button type="button" className="small-button" data-edit-member-email
              aria-label={`${appText(locale, 'Edit email', 'تعديل البريد الإلكتروني', 'Modifier l’adresse e-mail')} · ${member.displayName}`}
              onClick={() => setEmailMember(member)}>{appText(locale, 'Edit email', 'تعديل البريد الإلكتروني', 'Modifier l’adresse e-mail')}</button>}
            <RecordHistoryButton base={base} kind="USER" id={member.id} locale={locale} enabled={canViewHistory}
              title={member.displayName} className="small-button" />
            {!mayEdit(member) && !member.canEditEmail && !canViewHistory && <span className="iam-muted">{t.readOnly}</span>}
          </div></td>}
        </tr>)}</tbody>
      </GridTable></div>}
      {!visibleMembers.length && <p className="iam-muted">{members.length ? t.noUserResults : t.noMembers}</p>}
    </section>

    {emailMember && <AccountEmailDrawer locale={locale} path={`${base}/members/${emailMember.id}/email`}
      name={emailMember.displayName} current={emailMember} onClose={() => setEmailMember(undefined)}
      onSaved={account => setData(previous => previous && {
        ...previous,
        members: previous.members.map(member => member.id === emailMember.id ? { ...member, email: account.email } : member),
      })} />}
    {inspected && <EntryDrawer title={inspected.displayName} onClose={() => setInspectId(undefined)}>
      <RecordDrawerHistory base={base} kind="USER" id={inspected.id} locale={locale} enabled={canViewHistory}>
        <dl className="iam-field-grid">
          <div><dt>{t.username}</dt><dd><bdi>{inspected.username}</bdi></dd></div>
          <div><dt>{t.email}</dt><dd><bdi>{inspected.email || '—'}</bdi></dd></div>
          <div><dt>{t.membershipStatus}</dt><dd>{statusNames[inspected.status] ?? inspected.status}</dd></div>
          <div><dt>{t.assignedRoles}</dt><dd>{roles.filter(role => inspected.roleIds.includes(role.id))
            .map(role => roleName(role, locale)).join(locale === 'ar' ? '، ' : ', ') || t.noAssignments}</dd></div>
        </dl>
        {onBackToAudit && <div className="tr-actions entry-actions"><BackToAudit locale={locale} onClick={onBackToAudit} /></div>}
      </RecordDrawerHistory>
    </EntryDrawer>}
    {policyOpen && canManage && <AuthenticationPolicyDrawer base={base} tenantId={tenantId} locale={locale}
      canViewHistory={canViewHistory} t={t} onClose={() => setPolicyOpen(false)}
      onSaved={() => { setPolicyOpen(false); setNotice('policy'); onAccessChanged() }} />}
    {edit && canManage && <EntryDrawer title={edit.id ? `${t.editUser} · ${edit.draft.displayName}` : t.addUser}
      busy={saving} onClose={() => setEdit(null)}>
      <RecordDrawerHistory base={base} kind="USER" id={edit.id} locale={locale} enabled={canViewHistory} busy={saving}>
      <form onSubmit={submit}>
      {!edit.id && <fieldset className="iam-field-grid" disabled={saving}>
        <legend>{appText(locale, 'Account details', 'بيانات الحساب', 'Détails du compte')}</legend>
        <label className="iam-field"><span>{t.username}</span><input className="field" dir="ltr" autoComplete="off" autoFocus required maxLength={120} pattern="[A-Za-z0-9][A-Za-z0-9._\-]*" value={edit.draft.username} onChange={event => changeDraft({ username: event.target.value })} /></label>
        <label className="iam-field"><span>{t.displayName}</span><input className="field" dir="auto" required maxLength={180} value={edit.draft.displayName} onChange={event => changeDraft({ displayName: event.target.value })} /></label>
        <label className="iam-field"><span>{t.email}</span><input className="field" dir="ltr" type="email" maxLength={254} value={edit.draft.email} onChange={event => changeDraft({ email: event.target.value })} /></label>
        <label className="iam-field"><span>{t.password}</span><input className="field" dir="ltr" type="password" autoComplete="new-password" required value={edit.draft.password} onChange={event => changeDraft({ password: event.target.value })} /><span className="iam-muted">{t.passwordHelp}</span></label>
      </fieldset>}
      {edit.id && <label className="iam-field iam-member-status"><span>{t.membershipStatus}</span>
        <select className="field" autoFocus value={edit.draft.status} disabled={saving} onChange={event => changeDraft({ status: event.target.value === 'SUSPENDED' ? 'SUSPENDED' : 'ACTIVE' })}>
          <option value="ACTIVE">{t.active}</option><option value="SUSPENDED">{t.suspended}</option>
        </select>
        <span className="iam-muted">{t.membershipHelp}</span>
      </label>}
      <fieldset className="iam-role-grants" disabled={saving}>
        <legend>{t.assignedRoles}</legend>
        <div className="iam-actions">
          {assignable.map(role => <label className="iam-check" key={role.id}>
            <input type="checkbox" checked={edit.draft.roleIds.includes(role.id)} onChange={event => {
              const roleIds = event.target.checked ? [...edit.draft.roleIds, role.id] : edit.draft.roleIds.filter(id => id !== role.id)
              changeDraft({ roleIds })
              setChooseRole(false)
            }} />
            {roleName(role, locale)}
          </label>)}
        </div>
      </fieldset>
      {chooseRole && <p className="iam-feedback iam-error" role="alert">{t.requireRole}</p>}
      {saveError ? <p className="iam-feedback iam-error" role="alert">{errorText(saveError, t)}</p> : null}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={() => setEdit(null)}>{t.cancel}</button>
        <button type="submit" className="primary" disabled={saving}>{saving ? t.saving : edit.id ? t.save : t.addUser}</button>
      </div>
      </form>
      </RecordDrawerHistory>
    </EntryDrawer>}
  </div>
}

function AuthenticationPolicyDrawer({ base, tenantId, locale, canViewHistory, t, onClose, onSaved }: {
  base: string; tenantId: string; locale: Locale; canViewHistory: boolean; t: typeof en; onClose: () => void; onSaved: () => void
}) {
  const path = `${base}/authentication-policy`
  const fetchData = useCallback(() => api<AuthenticationPolicy>(path), [path])
  const { data, error, retry } = useWorkspaceData(fetchData)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState<unknown>(null)
  const requirements = ['uppercase', 'lowercase', 'number', 'special'] as const
  const numberFields = [
    { key: 'minimumLength', min: 8, max: 64 },
    { key: 'attempts', min: 3, max: 20 },
    { key: 'lockoutMinutes', min: 1, max: 1440 },
    { key: 'sessionMinutes', min: 5, max: 1440 },
  ] as const

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!data || saving) return
    const fields = new FormData(event.currentTarget)
    const expiry = fields.get('expiryDays')
    const body = {
      ...Object.fromEntries(numberFields.map(({ key }) => [key, Number(fields.get(key))])),
      ...Object.fromEntries(requirements.map(key => [key, fields.has(key)])),
      expiryDays: expiry ? Number(expiry) : null,
    }
    setSaveError(null)
    setSaving(true)
    try {
      await api<AuthenticationPolicy>(path, { method: 'PUT', body: JSON.stringify(body) })
      onSaved()
    } catch (failure) {
      setSaveError(failure)
    } finally {
      setSaving(false)
    }
  }

  return <EntryDrawer title={t.authPolicy} description={t.authPolicyHelp} busy={saving} onClose={onClose}>
    <RecordDrawerHistory base={base} kind="AUTH_POLICY" id={tenantId} locale={locale} enabled={canViewHistory} busy={saving}>
    {!data ? <LoadStatus error={error} retry={retry} t={t} /> : <form onSubmit={submit}>
      <fieldset className="iam-field-grid" disabled={saving}>
        {numberFields.map(({ key, min, max }) => <label className="iam-field" key={key}><span>{t[key]}</span>
          <input className="field" name={key} type="number" min={min} max={max} defaultValue={data[key]} required />
        </label>)}
        <label className="iam-field"><span>{t.expiryDays}</span>
          <input className="field" name="expiryDays" type="number" min={1} max={730} defaultValue={data.expiryDays ?? ''} />
          <span className="iam-muted">{t.noExpiry}</span>
        </label>
      </fieldset>
      <fieldset className="iam-role-grants" disabled={saving}>
        <legend>{t.passwordRules}</legend>
        <div className="iam-actions">
          {requirements.map(key => <label className="iam-check" key={key}>
            <input type="checkbox" name={key} defaultChecked={data[key]} /> {t[key]}
          </label>)}
        </div>
      </fieldset>
      {saveError ? <p className="iam-feedback iam-error" role="alert">{errorText(saveError, t)}</p> : null}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={onClose}>{t.cancel}</button>
        <button type="submit" className="primary" disabled={saving}>{saving ? t.saving : t.save}</button>
      </div>
    </form>}
    </RecordDrawerHistory>
  </EntryDrawer>
}
