import { useEffect, useRef, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { appText } from './app-locale'
import { EntryDrawer } from './entry-drawer'
import { GridTable } from './grid-table'
import type { Locale } from './transport-model'
import { TextField } from './transport-ui'
import './tenant-groups.css'

export type TenantGroup = { id: string; code: string; name: string }

export const tenantGroupsPath = '/api/v1/tenant-groups'
const maximumNameLength = 180

export function TenantGroupsDrawer({ locale, onClose, onGroupsChanged }: {
  locale: Locale; onClose: () => void; onGroupsChanged: () => void
}) {
  const [groups, setGroups] = useState<TenantGroup[]>()
  const [loadError, setLoadError] = useState(false)
  const [loadAttempt, setLoadAttempt] = useState(0)
  const [editor, setEditor] = useState<TenantGroup | null>()
  const [name, setName] = useState('')
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState('')
  const [saved, setSaved] = useState(false)
  const newGroupButton = useRef<HTMLButtonElement>(null)
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)

  useEffect(() => {
    const controller = new AbortController()
    api<TenantGroup[]>(tenantGroupsPath, { signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setGroups(result)
    }).catch(() => {
      if (!controller.signal.aborted) setLoadError(true)
    })
    return () => controller.abort()
  }, [loadAttempt])

  function openEditor(group: TenantGroup | null) {
    setEditor(group)
    setName(group?.name ?? '')
    setSaveError('')
    setSaved(false)
  }

  function closeEditor() {
    setEditor(undefined)
    requestAnimationFrame(() => newGroupButton.current?.focus({ preventScroll: true }))
  }

  const enteredName = name.trim()
  const canSave = !!enteredName && enteredName.length <= maximumNameLength && enteredName !== editor?.name
  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (editor === undefined || saving || !canSave) return
    setSaveError('')
    setSaving(true)
    try {
      const group = await api<TenantGroup>(editor ? `${tenantGroupsPath}/${editor.id}` : tenantGroupsPath, {
        method: editor ? 'PUT' : 'POST', body: JSON.stringify({ name: enteredName }),
      })
      setGroups(previous => editor
        ? previous?.map(row => row.id === group.id ? group : row)
        : [...(previous ?? []), group])
      closeEditor()
      setSaved(true)
      onGroupsChanged()
    } catch (failure) {
      setSaveError(groupSaveError(locale, failure))
    } finally {
      setSaving(false)
    }
  }

  const title = editor === undefined ? l('Tenant groups', 'مجموعات المؤسسات', 'Groupes d’organisations')
    : editor ? l('Rename tenant group', 'إعادة تسمية مجموعة المؤسسات', 'Renommer le groupe d’organisations')
      : l('New tenant group', 'مجموعة مؤسسات جديدة', 'Nouveau groupe d’organisations')

  return <EntryDrawer title={title} className="tenant-groups" busy={saving} onClose={onClose}
    closeLabel={l('Close form', 'إغلاق النموذج', 'Fermer le formulaire')}>
    {editor !== undefined ? <form onSubmit={save}>
      <TextField title={l('Group name', 'اسم المجموعة', 'Nom du groupe')} name="name" value={name}
        onChange={event => setName(event.target.value)} disabled={saving} required autoFocus maxLength={maximumNameLength} dir="auto" />
      {saveError && <p className="tr-error" role="alert">{saveError}</p>}
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={saving} onClick={closeEditor}>
          {l('Cancel', 'إلغاء', 'Annuler')}
        </button>
        <button type="submit" className="primary" disabled={saving || !canSave}>
          {l('Save group', 'حفظ المجموعة', 'Enregistrer le groupe')}
        </button>
      </div>
    </form> : <>
      {groups && <div className="tenant-groups__toolbar">
        <button ref={newGroupButton} type="button" className="primary" onClick={() => openEditor(null)}>
          {l('New group', 'مجموعة جديدة', 'Nouveau groupe')}
        </button>
      </div>}
      {saved && <p className="tenant-register__notice" role="status">
        {l('Tenant group saved.', 'تم حفظ مجموعة المؤسسات.', 'Le groupe d’organisations a été enregistré.')}
      </p>}
      {loadError && <div className="tenant-groups__load-error">
        <p className="tr-error" role="alert">
          {l('Could not load tenant groups.', 'تعذّر تحميل مجموعات المؤسسات.', 'Impossible de charger les groupes d’organisations.')}
        </p>
        <button type="button" className="secondary" onClick={() => { setLoadError(false); setLoadAttempt(previous => previous + 1) }}>
          {l('Try again', 'حاول مرة أخرى', 'Réessayer')}
        </button>
      </div>}
      {!groups && !loadError && <p role="status">
        {l('Loading tenant groups…', 'جارٍ تحميل مجموعات المؤسسات…', 'Chargement des groupes d’organisations…')}
      </p>}
      {groups?.length === 0 && <p role="status">
        {l('No tenant groups yet.', 'لا توجد مجموعات مؤسسات بعد.', 'Aucun groupe d’organisations pour le moment.')}
      </p>}
      {!!groups?.length && <div className="table-wrap">
        <GridTable gridId="tenant-groups" lang={locale} aria-label={title} pagination>
          <thead><tr>
            <th scope="col">{l('Group name', 'اسم المجموعة', 'Nom du groupe')}</th>
            <th scope="col">{l('Code', 'الرمز', 'Code')}</th>
            <th scope="col">{l('Action', 'الإجراء', 'Action')}</th>
          </tr></thead>
          <tbody>{groups.map(group => <tr key={group.id}>
            <th scope="row"><bdi>{group.name}</bdi></th>
            <td><bdi>{group.code}</bdi></td>
            <td><button type="button" className="small-button" onClick={() => openEditor(group)}
              aria-label={l(`Rename ${group.name}`, `إعادة تسمية ${group.name}`, `Renommer ${group.name}`)}>
              {l('Rename', 'إعادة تسمية', 'Renommer')}
            </button></td>
          </tr>)}</tbody>
        </GridTable>
      </div>}
    </>}
  </EntryDrawer>
}

function groupSaveError(locale: Locale, error: unknown) {
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  if (error instanceof ApiError) {
    switch (error.status) {
      case 409: return l('A group with this name already exists.', 'توجد مجموعة بهذا الاسم بالفعل.', 'Un groupe porte déjà ce nom.')
      case 404: return l('This tenant group is no longer available.', 'لم تعد مجموعة المؤسسات هذه متاحة.', 'Ce groupe d’organisations n’est plus disponible.')
      case 403: return l('Only platform administrators can manage tenant groups.', 'يمكن لمسؤولي المنصة فقط إدارة مجموعات المؤسسات.',
        'Seuls les administrateurs de la plateforme peuvent gérer les groupes d’organisations.')
    }
  }
  return l('Could not save the tenant group. Try again.', 'تعذّر حفظ مجموعة المؤسسات. حاول مرة أخرى.',
    'Impossible d’enregistrer le groupe d’organisations. Réessayez.')
}
