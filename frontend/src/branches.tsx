import { workspaceCountry } from './regional'
import { GridTable } from './grid-table'
import { useEffect, useId, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory, RecordHistoryButton } from './record-history'
import { appText } from './app-locale'
import { SearchableLov } from './searchable-lov'
import type { Locale } from './transport-model'
import './iam.css'
import './branches.css'

export interface Branch {
  id: string
  code: string
  name: string
  nameAr: string | null
  emirate: string | null
  timezone: string
}

interface BranchAssignment {
  membershipId: string
  username: string
  displayName: string
  status: string
  allBranches: boolean
  branchIds: string[]
  defaultBranchId: string | null
}

interface BranchesWorkspaceProps {
  tenantId: string
  locale: Locale
  countryCode?: string
  canManage: boolean
  canViewHistory?: boolean
  currentUsername: string
  onAccessChanged: () => void
}

type BranchDraft = { code: string; name: string; nameAr: string; emirate: string; timezone: string }
type Editor =
  | { kind: 'branch'; branchId?: string; draft: BranchDraft }
  | { kind: 'assignment'; user: BranchAssignment; branchIds: string[]; defaultBranchId: string }

interface BranchData {
  branches: Branch[]
  assignments: BranchAssignment[]
  defaultBranchId: string | null
}

const en = {
  branches: 'Branch directory', newBranch: 'Add branch', code: 'Branch code', name: 'Branch name',
  editBranch: 'Edit branch', edit: 'Edit', branchUpdated: 'Branch details saved.', saveBranch: 'Save changes', action: 'Action',
  arabicName: 'Name in Arabic', emirate: 'Emirate', selectEmirate: 'Select an emirate', timezone: 'Time zone',
  timezoneHint: 'Leave blank to use the tenant time zone.',
  branchesEmpty: 'There are no active branches in your branch view.',
  signInBranch: 'Sign-in branch', setDefault: 'Set as default', clearOrganisationDefault: 'Clear default',
  organisationDefaultHint: 'At sign-in, a user’s own default branch takes priority. Otherwise, users open the organisation default if they have access to it.',
  organisationDefaultSaved: 'Organisation default branch updated.',
  assignments: 'User branch access', findUser: 'Find a user by name or username', user: 'User',
  membership: 'Membership', access: 'Allowed branches', defaultBranch: 'Default branch', automatic: 'Automatic',
  allBranches: 'All active branches', noAccess: 'No branch access', outsideView: 'Other assigned branches',
  manage: 'Manage access', readOnly: 'Read only', noUsers: 'Add an account in Tenant Users to assign branch access.',
  noSearchResults: 'No users match your search.', active: 'Active', invited: 'Invited', suspended: 'Suspended',
  grantHint: 'Choose the branches this user can operate in. Without an assignment, the user cannot open branch operations.',
  clearDefault: 'No preferred branch', saved: 'Branch access updated.', created: 'Branch added.',
  save: 'Save access', create: 'Create branch', cancel: 'Cancel', saving: 'Saving…', loading: 'Loading branches…',
  failed: 'Unable to complete the request. Try again.', signedOut: 'Your session ended. Sign in again.',
  denied: 'You do not have permission to perform this action.', retry: 'Try again',
}

const ar: typeof en = {
  branches: 'دليل الفروع', newBranch: 'إضافة فرع', code: 'رمز الفرع', name: 'اسم الفرع',
  editBranch: 'تعديل الفرع', edit: 'تعديل', branchUpdated: 'تم حفظ بيانات الفرع.', saveBranch: 'حفظ التغييرات', action: 'الإجراء',
  arabicName: 'الاسم بالعربية', emirate: 'الإمارة', selectEmirate: 'اختر الإمارة', timezone: 'المنطقة الزمنية',
  timezoneHint: 'اترك الحقل فارغاً لاستخدام المنطقة الزمنية للمستأجر.',
  branchesEmpty: 'لا توجد فروع نشطة ضمن نطاق العرض الخاص بك.',
  signInBranch: 'فرع تسجيل الدخول', setDefault: 'تعيين كافتراضي', clearOrganisationDefault: 'إلغاء التعيين الافتراضي',
  organisationDefaultHint: 'عند تسجيل الدخول، يُفتح الفرع الافتراضي للمستخدم أولاً. وإذا لم يكن محدداً، يُفتح الفرع الافتراضي للمؤسسة إذا كان لدى المستخدم صلاحية الوصول إليه.',
  organisationDefaultSaved: 'تم تحديث الفرع الافتراضي للمؤسسة.',
  assignments: 'وصول المستخدمين إلى الفروع', findUser: 'البحث بالاسم أو اسم المستخدم', user: 'المستخدم',
  membership: 'العضوية', access: 'الفروع المسموح بها', defaultBranch: 'الفرع الافتراضي', automatic: 'تلقائي',
  allBranches: 'جميع الفروع النشطة', noAccess: 'لا يوجد وصول إلى الفروع', outsideView: 'فروع أخرى معينة',
  manage: 'إدارة الوصول', readOnly: 'للقراءة فقط', noUsers: 'أضف حساباً من شاشة مستخدمي المستأجر لتعيين الوصول إلى الفروع.',
  noSearchResults: 'لا يوجد مستخدمون مطابقون للبحث.', active: 'نشط', invited: 'مدعو', suspended: 'موقوف',
  grantHint: 'اختر الفروع التي يمكن لهذا المستخدم العمل فيها. يلزم تعيين فرع للوصول إلى عملياته.',
  clearDefault: 'دون فرع مفضل', saved: 'تم تحديث وصول الفروع.', created: 'تمت إضافة الفرع.',
  save: 'حفظ الوصول', create: 'إنشاء فرع', cancel: 'إلغاء', saving: 'جارٍ الحفظ…', loading: 'جارٍ تحميل الفروع…',
  failed: 'تعذر إكمال الطلب. حاول مرة أخرى.', signedOut: 'انتهت الجلسة. سجّل الدخول مجدداً.',
  denied: 'ليست لديك الصلاحية لتنفيذ هذا الإجراء.', retry: 'حاول مرة أخرى',
}

const fr: typeof en = {
  branches: 'Annuaire des agences', newBranch: 'Ajouter une agence', code: 'Code de l’agence', name: 'Nom de l’agence',
  editBranch: 'Modifier l’agence', edit: 'Modifier', branchUpdated: 'Les informations de l’agence ont été enregistrées.',
  saveBranch: 'Enregistrer les modifications', action: 'Action',
  arabicName: 'Nom en arabe', emirate: 'Émirat', selectEmirate: 'Sélectionner un émirat', timezone: 'Fuseau horaire',
  timezoneHint: 'Laissez le champ vide pour utiliser le fuseau horaire de l’organisation.',
  branchesEmpty: 'Aucune agence active dans votre périmètre.',
  signInBranch: 'Agence à la connexion', setDefault: 'Définir par défaut', clearOrganisationDefault: 'Effacer le choix par défaut',
  organisationDefaultHint: 'À la connexion, l’agence par défaut de l’utilisateur est prioritaire. Sinon, l’agence par défaut de l’organisation s’ouvre si l’utilisateur y a accès.',
  organisationDefaultSaved: 'Agence par défaut de l’organisation mise à jour.',
  assignments: 'Accès des utilisateurs aux agences', findUser: 'Rechercher par nom ou identifiant', user: 'Utilisateur',
  membership: 'Adhésion', access: 'Agences autorisées', defaultBranch: 'Agence par défaut', automatic: 'Automatique',
  allBranches: 'Toutes les agences actives', noAccess: 'Aucun accès aux agences', outsideView: 'Autres agences attribuées',
  manage: 'Gérer l’accès', readOnly: 'Lecture seule', noUsers: 'Ajoutez un compte depuis Utilisateurs de l’organisation pour attribuer un accès aux agences.',
  noSearchResults: 'Aucun utilisateur ne correspond à votre recherche.', active: 'Actif', invited: 'Invité', suspended: 'Suspendu',
  grantHint: 'Sélectionnez les agences accessibles à cet utilisateur. Pour travailler dans une agence, l’utilisateur doit y être affecté.',
  clearDefault: 'Aucune agence préférée', saved: 'Accès aux agences mis à jour.', created: 'Agence ajoutée.',
  save: 'Enregistrer l’accès', create: 'Créer l’agence', cancel: 'Annuler', saving: 'Enregistrement…', loading: 'Chargement des agences…',
  failed: 'Impossible de traiter la demande. Réessayez.', signedOut: 'Votre session a expiré. Reconnectez-vous.',
  denied: 'Vous ne disposez pas des autorisations pour cette action.', retry: 'Réessayer',
}

const emirates = [
  ['Abu Dhabi', 'أبوظبي'], ['Ajman', 'عجمان'], ['Dubai', 'دبي'], ['Fujairah', 'الفجيرة'],
  ['Ras Al Khaimah', 'رأس الخيمة'], ['Sharjah', 'الشارقة'], ['Umm Al Quwain', 'أم القيوين'],
]
const timezones = [...new Set([...Intl.supportedValuesOf('timeZone'), 'UTC', 'Asia/Kolkata'])]
const blankBranch: BranchDraft = { code: '', name: '', nameAr: '', emirate: '', timezone: '' }

function branchLabel(branch: Branch, locale: Locale) {
  return locale === 'ar' ? branch.nameAr || branch.name : branch.name
}

function emirateLabel(value: string | null, locale: Locale) {
  if (!value) return '—'
  return locale === 'ar' ? emirates.find(([name]) => name === value)?.[1] || value : value
}

function describeError(error: unknown, labels: typeof en) {
  if (error instanceof ApiError) {
    if (error.status === 401) return labels.signedOut
    if (error.status === 403) return labels.denied
    if (error.status >= 400 && error.status < 500) return error.message
  }
  return labels.failed
}

export function BranchesWorkspace(props: BranchesWorkspaceProps) {
  return <BranchDirectory key={props.tenantId} {...props} />
}

function BranchDirectory({ tenantId, locale, countryCode = workspaceCountry(), canManage, canViewHistory = false, currentUsername,
  onAccessChanged }: BranchesWorkspaceProps) {
  const t = { en, ar, fr }[locale]
  const isUae = countryCode === 'AE'
  const regionLabel = isUae ? t.emirate
    : countryCode === 'IN' ? appText(locale, 'State or union territory', 'الولاية أو الإقليم الاتحادي', 'État ou territoire de l’Union')
    : countryCode === 'KE' ? appText(locale, 'County', 'المقاطعة', 'Comté')
    : appText(locale, 'Region', 'المنطقة', 'Région')
  const base = `/api/v1/tenants/${tenantId}`
  const timezoneList = useId()
  const [data, setData] = useState<BranchData>()
  const [attempt, setAttempt] = useState(0)
  const [loadError, setLoadError] = useState<unknown>(null)
  const [saveError, setSaveError] = useState<unknown>(null)
  const [notice, setNotice] = useState<'saved' | 'created' | 'branchUpdated' | 'organisationDefaultSaved' | null>(null)
  const [saving, setSaving] = useState(false)
  const [search, setSearch] = useState('')
  const [editor, setEditor] = useState<Editor | null>(null)
  const editingBranch = editor?.kind === 'branch' && !!editor.branchId

  useEffect(() => {
    let active = true
    void Promise.all([
      api<Branch[]>(`${base}/branches`),
      api<BranchAssignment[]>(`${base}/iam/branch-assignments`),
      api<Pick<BranchData, 'defaultBranchId'>>(`${base}/branches/default`),
    ]).then(([branches, assignments, preference]) => {
      if (active) setData({ branches, assignments, ...preference })
    }).catch((error: unknown) => {
      if (active) setLoadError(error)
    })
    return () => { active = false }
  }, [base, attempt])

  const openEditor = (next: Editor | null) => {
    setSaveError(null)
    setNotice(null)
    setEditor(next)
  }

  const saveOrganisationDefault = async (defaultBranchId: string | null) => {
    if (!canManage || editor || saving) return
    setSaving(true)
    setNotice(null)
    setSaveError(null)
    try {
      const preference = await api<Pick<BranchData, 'defaultBranchId'>>(`${base}/branches/default`, {
        method: 'PUT', body: JSON.stringify({ defaultBranchId }),
      })
      setData(previous => previous && { ...previous, ...preference })
      setNotice('organisationDefaultSaved')
    } catch (error: unknown) {
      setSaveError(error)
    } finally {
      setSaving(false)
    }
  }

  const saveChanges = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    if (!editor || !canManage || saving) return
    setSaving(true)
    setSaveError(null)
    try {
      if (editor.kind === 'branch') {
        const { code, name, nameAr, emirate, timezone } = editor.draft
        const details = { name: name.trim(), nameAr: nameAr.trim() || null, emirate: emirate.trim() || null, timezone: timezone.trim() }
        const branch = await api<Branch>(editor.branchId ? `${base}/branches/${editor.branchId}` : `${base}/branches`, {
          method: editor.branchId ? 'PUT' : 'POST', body: JSON.stringify(editor.branchId ? details : { code, ...details }),
        })
        setData(previous => previous && {
          ...previous,
          branches: editor.branchId ? previous.branches.map(row => row.id === branch.id ? branch : row)
            : [...previous.branches, branch].sort((a, b) => a.code.localeCompare(b.code)),
        })
        setNotice(editor.branchId ? 'branchUpdated' : 'created')
      } else {
        const assignment = await api<BranchAssignment>(`${base}/iam/branch-assignments/${editor.user.membershipId}`, {
          method: 'PUT',
          body: JSON.stringify({ branchIds: editor.branchIds, defaultBranchId: editor.defaultBranchId || null }),
        })
        setData(previous => previous && {
          ...previous,
          assignments: previous.assignments.map(row => row.membershipId === assignment.membershipId ? assignment : row),
        })
        setNotice('saved')
      }
      setEditor(null)
      onAccessChanged()
    } catch (error: unknown) {
      setSaveError(error)
    } finally {
      setSaving(false)
    }
  }

  if (!data) return <section className="panel iam-load" aria-live="polite">
    {loadError ? <>
      <p role="alert">{describeError(loadError, t)}</p>
      <button type="button" className="secondary" onClick={() => { setLoadError(null); setAttempt(value => value + 1) }}>
        {t.retry}
      </button>
    </> : <p role="status">{t.loading}</p>}
  </section>

  const { branches, assignments } = data
  const branchesById = new Map(branches.map(branch => [branch.id, branch]))
  const query = search.trim().toLowerCase()
  const visibleMembers = assignments.filter(member =>
    `${member.displayName} ${member.username}`.toLowerCase().includes(query))
  const statusLabel: Record<string, string> = { ACTIVE: t.active, INVITED: t.invited, SUSPENDED: t.suspended }

  function allowedBranchLabels(member: BranchAssignment) {
    if (member.allBranches) return t.allBranches
    if (member.branchIds.length === 0) return t.noAccess
    const visible = member.branchIds.flatMap(id => {
      const branch = branchesById.get(id)
      return branch ? [branchLabel(branch, locale)] : []
    })
    if (visible.length < member.branchIds.length) visible.push(t.outsideView)
    return visible.join(locale === 'ar' ? '، ' : ', ')
  }

  const defaultLabel = (member: BranchAssignment) => {
    if (!member.defaultBranchId) return member.allBranches || member.branchIds.length ? t.automatic : '—'
    const branch = branchesById.get(member.defaultBranchId)
    return branch ? branchLabel(branch, locale) : t.outsideView
  }

  return <div className="iam-workspace branches-workspace">
    {notice && <p className="iam-feedback iam-success" role="status">{t[notice]}</p>}

    <section className="panel iam-members" aria-labelledby="branch-directory-heading">
      <header className="panel-head">
        <h2 id="branch-directory-heading">{t.branches}</h2>
        {canManage && <button type="button" className="primary" disabled={saving}
          onClick={() => openEditor({ kind: 'branch', draft: { ...blankBranch } })}>+ {t.newBranch}</button>}
      </header>
      <p className="iam-muted branch-default-hint">{t.organisationDefaultHint}</p>
      {!editor && saveError != null && <p className="iam-feedback iam-error" role="alert">{describeError(saveError, t)}</p>}
      {branches.length > 0 ? <div className="table-wrap branch-table">
        <GridTable gridId="branch-directory">
          <thead><tr><th scope="col">{t.code}</th><th scope="col">{t.name}</th><th scope="col">{regionLabel}</th>
            <th scope="col">{t.timezone}</th><th scope="col">{t.signInBranch}</th>
            {(canManage || canViewHistory) && <th scope="col">{t.action}</th>}</tr></thead>
          <tbody>{branches.map(branch => {
            const isDefault = branch.id === data.defaultBranchId
            const action = isDefault ? t.clearOrganisationDefault : t.setDefault
            const name = branchLabel(branch, locale)
            return <tr key={branch.id} data-branch-id={branch.id}>
              <td><bdi>{branch.code}</bdi></td>
              <td>{name}</td>
              <td>{isUae ? emirateLabel(branch.emirate, locale) : branch.emirate || '—'}</td>
              <td><bdi>{branch.timezone}</bdi></td>
              <td><div className="member-actions">
                {isDefault && <span className="iam-tag iam-tag-active branch-default-badge">{t.defaultBranch}</span>}
                {canManage && <button type="button" className="small-button branch-default-action" disabled={saving}
                  data-default-branch-action={isDefault ? 'clear' : 'set'} aria-label={`${action} · ${name}`}
                  onClick={() => void saveOrganisationDefault(isDefault ? null : branch.id)}>{action}</button>}
                {!isDefault && !canManage && <span className="iam-muted">—</span>}
              </div></td>
              {(canManage || canViewHistory) && <td><div className="member-actions">
                {canManage && <button type="button" className="small-button" disabled={saving}
                  data-branch-edit aria-label={`${t.editBranch} · ${name}`}
                  onClick={() => openEditor({ kind: 'branch', branchId: branch.id,
                    draft: { code: branch.code, name: branch.name, nameAr: branch.nameAr ?? '',
                      emirate: branch.emirate ?? '', timezone: branch.timezone } })}>{t.edit}</button>}
                <RecordHistoryButton base={base} kind="BRANCH" id={branch.id} locale={locale}
                  enabled={canViewHistory} title={name} className="small-button" />
              </div></td>}
            </tr>
          })}</tbody>
        </GridTable>
      </div> : <p className="iam-muted">{t.branchesEmpty}</p>}
    </section>

    {editor?.kind === 'branch' && canManage && <EntryDrawer title={editingBranch ? t.editBranch : t.newBranch}
      description={editingBranch ? editor.draft.code : undefined} busy={saving} onClose={() => openEditor(null)}>
      <form onSubmit={saveChanges} autoComplete="off">
      <fieldset className="iam-field-grid" disabled={saving}>
        <legend>{appText(locale, 'Branch details', 'بيانات الفرع', 'Détails de l’agence')}</legend>
        <label className="iam-field"><span>{t.code}</span>
          <input className="field" name="code" dir="ltr" maxLength={40} value={editor.draft.code}
            required={!editingBranch} readOnly={editingBranch} autoFocus={!editingBranch}
            onChange={event => setEditor({ ...editor, draft: { ...editor.draft, code: event.target.value } })} />
        </label>
        <label className="iam-field"><span>{t.name}</span>
          <input className="field" name="name" maxLength={180} value={editor.draft.name} required autoFocus={editingBranch}
            onChange={event => setEditor({ ...editor, draft: { ...editor.draft, name: event.target.value } })} />
        </label>
        <label className="iam-field"><span>{t.arabicName}</span>
          <input className="field" name="nameAr" dir="rtl" maxLength={180} value={editor.draft.nameAr}
            onChange={event => setEditor({ ...editor, draft: { ...editor.draft, nameAr: event.target.value } })} />
        </label>
        <label className="iam-field"><span>{regionLabel}</span>
          {isUae ? <select className="field" name="emirate" value={editor.draft.emirate}
            onChange={event => setEditor({ ...editor, draft: { ...editor.draft, emirate: event.target.value } })}>
            <option value="">{t.selectEmirate}</option>
            {emirates.map(([name, nameAr]) => <option key={name} value={name}>{locale === 'ar' ? nameAr : name}</option>)}
            {editor.draft.emirate && !emirates.some(([name]) => name === editor.draft.emirate) &&
              <option value={editor.draft.emirate}>{editor.draft.emirate}</option>}
          </select> : <input className="field" name="emirate" maxLength={80} value={editor.draft.emirate}
            onChange={event => setEditor({ ...editor, draft: { ...editor.draft, emirate: event.target.value } })} />}
        </label>
        <label className="iam-field"><span>{t.timezone}</span>
          <input className="field" name="timezone" dir="ltr" list={timezoneList} maxLength={80} value={editor.draft.timezone}
            required={editingBranch}
            onChange={event => setEditor({ ...editor, draft: { ...editor.draft, timezone: event.target.value } })} />
          <datalist id={timezoneList}>{timezones.map(timezone => <option key={timezone} value={timezone} />)}</datalist>
          {!editingBranch && <span className="iam-muted">{t.timezoneHint}</span>}
        </label>
      </fieldset>
      {saveError != null && <p className="iam-feedback iam-error" role="alert">{describeError(saveError, t)}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={() => openEditor(null)}>{t.cancel}</button>
        <button type="submit" className="primary" disabled={saving}>{saving ? t.saving : editingBranch ? t.saveBranch : t.create}</button>
      </div>
      </form>
    </EntryDrawer>}

    <section className="panel iam-members" aria-labelledby="branch-members-heading">
      <header className="panel-head"><h2 id="branch-members-heading">{t.assignments}</h2></header>
      {assignments.length > 0 && <label className="iam-field branch-user-search">{t.findUser}
        <input className="field" type="search" value={search} onChange={event => setSearch(event.target.value)} />
      </label>}
      {visibleMembers.length ? <div className="table-wrap branch-table">
        <GridTable gridId="branch-access">
          <thead><tr><th scope="col">{t.user}</th><th scope="col">{t.membership}</th><th scope="col">{t.access}</th>
            <th scope="col">{t.defaultBranch}</th>{(canManage || canViewHistory) && <th scope="col">{t.manage}</th>}</tr></thead>
          <tbody>{visibleMembers.map(member => {
            const mayEdit = canManage && !member.allBranches && member.username.toLowerCase() !== currentUsername.toLowerCase()
            return <tr key={member.membershipId}>
              <td><strong>{member.displayName}</strong><span className="iam-muted branch-username"><bdi>{member.username}</bdi></span></td>
              <td><span className={`iam-tag${member.status === 'ACTIVE' ? ' iam-tag-active' : ''}`}>{statusLabel[member.status] || member.status}</span></td>
              <td>{allowedBranchLabels(member)}</td>
              <td>{defaultLabel(member)}</td>
              {(canManage || canViewHistory) && <td><div className="member-actions">
              {mayEdit && <button type="button" className="small-button" disabled={saving}
                aria-label={`${t.manage} · ${member.displayName}`}
                onClick={() => openEditor({
                  kind: 'assignment', user: member,
                  branchIds: member.branchIds.filter(id => branchesById.has(id)),
                  defaultBranchId: member.defaultBranchId && branchesById.has(member.defaultBranchId) ? member.defaultBranchId : '',
                })}>{t.manage}</button>}
              <RecordHistoryButton base={base} kind="USER" id={member.membershipId} locale={locale} enabled={canViewHistory}
                title={member.displayName} className="small-button" />
              {!mayEdit && !canViewHistory && <span className="iam-muted">{t.readOnly}</span>}
              </div></td>}
            </tr>
          })}</tbody>
        </GridTable>
      </div> : <p className="iam-muted">{assignments.length ? t.noSearchResults : t.noUsers}</p>}
    </section>

    {editor?.kind === 'assignment' && canManage && <EntryDrawer title={`${t.manage} · ${editor.user.displayName}`}
      description={t.grantHint} busy={saving} onClose={() => openEditor(null)}>
      <RecordDrawerHistory base={base} kind="USER" id={editor.user.membershipId} locale={locale} enabled={canViewHistory} busy={saving}>
      <form onSubmit={saveChanges}>
      {branches.length > 0 ? <fieldset className="branch-grants" disabled={saving}>
        <legend>{t.access}</legend>
        {branches.map(branch => <label className="branch-grant" key={branch.id}>
          <input type="checkbox" checked={editor.branchIds.includes(branch.id)} onChange={event => {
            const next = event.target.checked ? [...editor.branchIds, branch.id] : editor.branchIds.filter(id => id !== branch.id)
            setEditor({ ...editor, branchIds: next, defaultBranchId: next.includes(editor.defaultBranchId) ? editor.defaultBranchId : '' })
          }} />
          <span><bdi>{branch.code}</bdi> · {branchLabel(branch, locale)}</span>
        </label>)}
      </fieldset> : <p className="iam-muted">{t.branchesEmpty}</p>}
      <div className="iam-field branch-default-field">{t.defaultBranch}
        <SearchableLov className="field" locale={locale} label={t.defaultBranch} value={editor.defaultBranchId} disabled={saving || editor.branchIds.length === 0}
          onChange={event => setEditor({ ...editor, defaultBranchId: event.target.value })}>
          <option value="">{t.clearDefault}</option>
          {branches.filter(branch => editor.branchIds.includes(branch.id)).map(branch => <option key={branch.id} value={branch.id}
            data-search={[branch.code, branch.name, branch.nameAr].filter(Boolean).join(' ')}>
            {branchLabel(branch, locale)}
          </option>)}
        </SearchableLov>
      </div>
      {saveError != null && <p className="iam-feedback iam-error" role="alert">{describeError(saveError, t)}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={() => openEditor(null)}>{t.cancel}</button>
        <button className="primary" disabled={saving}>{saving ? t.saving : t.save}</button>
      </div>
      </form>
      </RecordDrawerHistory>
    </EntryDrawer>}
  </div>
}
