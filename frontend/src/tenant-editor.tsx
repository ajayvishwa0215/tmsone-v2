import { useEffect, useId, useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { appText } from './app-locale'
import { EntryDrawer } from './entry-drawer'
import { tenantGroupsPath, type TenantGroup } from './tenant-groups'
import type { Locale } from './transport-model'
import { SelectField, TextField } from './transport-ui'

type InitialBranch = { id: string; code: string; name: string; region: string | null }
export type TenantRow = {
  id: string; code: string; name: string; nameAr?: string | null; group: string; groupId?: string | null
  status: string; emirate: string; countryCode?: string; currency?: string; timezone?: string
  taxRate?: number; locale?: Locale; concurrentUserLimit?: number | null; initialBranch?: InitialBranch | null
}

export const tenantPath = '/api/v1/tenants'
const maximumConcurrentUserLimit = 2_147_483_647
const countryDefaults = {
  AE: { currency: 'AED', timezone: 'Asia/Dubai', taxRate: 5 },
  MA: { currency: 'MAD', timezone: 'Africa/Casablanca', taxRate: 0 },
  IN: { currency: 'INR', timezone: 'Asia/Kolkata', taxRate: 0 },
  KE: { currency: 'KES', timezone: 'Africa/Nairobi', taxRate: 0 },
} as const
const creationCountries = Object.keys(countryDefaults)
const operatingCountries = ['AE', 'SA', 'OM', 'BH', 'QA', 'KW', 'MA', 'IN', 'KE']
const emirates = ['Dubai', 'Abu Dhabi', 'Sharjah', 'Ajman', 'Ras Al Khaimah', 'Fujairah', 'Umm Al Quwain']
const codePattern = '[A-Za-z0-9][A-Za-z0-9_\\-]*'

function parseLimit(value: string): number | null | undefined {
  if (!value.trim()) return null
  const limit = Number(value)
  return Number.isInteger(limit) && limit > 0 && limit <= maximumConcurrentUserLimit ? limit : undefined
}

function initialForm(row?: TenantRow) {
  return {
    code: row?.code ?? '', name: row?.name ?? '', nameAr: row?.nameAr ?? '', groupId: row?.groupId ?? '',
    countryCode: row?.countryCode ?? '', region: row?.initialBranch?.region ?? '',
    branchCode: row?.initialBranch?.code ?? '', branchName: row?.initialBranch?.name ?? '',
    concurrentUserLimit: String(row?.concurrentUserLimit ?? ''),
  }
}

export function TenantEditor({ locale, row, onClose, onSaved }: {
  locale: Locale; row?: TenantRow; onClose: () => void; onSaved: (updated: TenantRow) => void
}) {
  const [form, setForm] = useState(() => initialForm(row))
  const [groups, setGroups] = useState<TenantGroup[]>()
  const [groupError, setGroupError] = useState(false)
  const [groupRetry, setGroupRetry] = useState(0)
  const [saving, setSaving] = useState(false)
  const [error, setError] = useState('')
  const limitHintId = useId()
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)
  const countryNames = new Intl.DisplayNames(locale, { type: 'region' })
  const countryChoices = row ? operatingCountries : creationCountries
  const showBranch = !row || !!row.initialBranch
  const country = form.countryCode
  const regionChoices = country === 'AE'
    ? [...new Set([...emirates, ...(form.region ? [form.region] : [])])] : []
  const regionTitle = country === 'AE' ? l('Emirate', 'الإمارة', 'Émirat')
    : country === 'IN' ? l('State or union territory', 'الولاية أو الإقليم الاتحادي', 'État ou territoire de l’Union')
    : country === 'KE' ? l('County', 'المقاطعة', 'Comté')
    : l('Region', 'المنطقة', 'Région')
  const defaults = countryDefaults[country as keyof typeof countryDefaults]

  useEffect(() => {
    const controller = new AbortController()
    api<TenantGroup[]>(tenantGroupsPath, { signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setGroups(result)
    }).catch(() => {
      if (!controller.signal.aborted) setGroupError(true)
    })
    return () => controller.abort()
  }, [groupRetry])

  function change(field: keyof typeof form, value: string) {
    setForm(previous => ({ ...previous, [field]: value }))
  }

  function changeCountry(value: string) {
    setForm(previous => ({
      ...previous, countryCode: value,
      region: value === row?.countryCode ? row.initialBranch?.region ?? '' : '',
    }))
  }

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (saving || !groups || !form.name.trim() || (!row && (!form.code.trim() || !form.region.trim() || !defaults))) return
    const concurrentUserLimit = parseLimit(form.concurrentUserLimit)
    if (concurrentUserLimit === undefined) {
      setError(l('Enter a positive whole number, or leave the limit blank.', 'أدخل عددًا صحيحًا موجبًا أو اترك الحد فارغًا.',
        'Saisissez un entier positif ou laissez la limite vide.'))
      return
    }
    const name = form.name.trim()
    const nameAr = form.nameAr.trim() || null
    const groupId = form.groupId || null
    const region = form.region.trim() || null
    const branchName = form.branchName.trim()
    if (row?.initialBranch && !branchName) return
    setSaving(true)
    setError('')
    try {
      const body = row ? {
        name, concurrentUserLimit,
        details: { nameAr, groupId, countryCode: country,
          initialBranch: row.initialBranch ? { id: row.initialBranch.id, name: branchName, region } : null },
      } : {
        code: form.code.trim().toUpperCase(), name, nameAr, groupId, countryCode: country,
        emirate: region, initialBranchCode: form.branchCode.trim() || undefined,
        initialBranchName: branchName || undefined, defaultLocale: 'en', concurrentUserLimit, ...defaults,
      }
      const updated = await api<TenantRow>(row ? tenantPath + '/' + row.id : tenantPath, {
        method: row ? 'PUT' : 'POST', body: JSON.stringify(body),
      })
      onSaved(updated)
    } catch (failure) {
      setError(failure instanceof ApiError && failure.status === 409
        ? (row ? l('The tenant changed. Reopen the form and try again.', 'تغيّرت بيانات المؤسسة. أعد فتح النموذج وحاول مجددًا.',
          'L’organisation a changé. Rouvrez le formulaire et réessayez.')
          : l('This tenant code already exists.', 'رمز المؤسسة موجود بالفعل.', 'Ce code d’organisation existe déjà.'))
        : l('Could not save the tenant. Check the details and try again.', 'تعذّر حفظ المؤسسة. تحقق من البيانات وحاول مجددًا.',
          'Impossible d’enregistrer l’organisation. Vérifiez les informations et réessayez.'))
    } finally {
      setSaving(false)
    }
  }

  return <EntryDrawer title={row ? l('Edit tenant', 'تعديل المؤسسة', 'Modifier l’organisation')
    : l('New tenant', 'مستأجر جديد', 'Nouvelle organisation')}
    description={row ? row.code : l('Create a workspace and its first branch.', 'أنشئ مساحة عمل وفرعها الأول.',
      'Créez un espace de travail et sa première agence.')}
    closeLabel={l('Close form', 'إغلاق النموذج', 'Fermer le formulaire')} onClose={onClose} busy={saving}>
    <form onSubmit={save}>
      <fieldset className="tr-grid" disabled={saving}>
        <legend>{l('Tenant details', 'بيانات المؤسسة', 'Informations sur l’organisation')}</legend>
        <TextField title={l('Code', 'الرمز', 'Code')} name="code" value={form.code} required={!row} readOnly={!!row}
          maxLength={40} pattern={codePattern} placeholder="ACME" dir="ltr" onChange={event => change('code', event.target.value)} />
        <TextField title={l('Tenant name', 'اسم المؤسسة', 'Nom de l’organisation')} name="name" required maxLength={180}
          value={form.name} onChange={event => change('name', event.target.value)} />
        <TextField title={l('Tenant name in Arabic', 'اسم المؤسسة بالعربية', 'Nom de l’organisation en arabe')}
          name="nameAr" dir="rtl" maxLength={180} value={form.nameAr} onChange={event => change('nameAr', event.target.value)} />
        <SelectField title={l('Group', 'المجموعة', 'Groupe')} name="groupId" searchable={locale}
          value={form.groupId} disabled={!groups} onChange={event => change('groupId', event.target.value)}>
          <option value="">{l('No group', 'بدون مجموعة', 'Aucun groupe')}</option>
          {!groups && row?.groupId && <option value={row.groupId}>{row.group}</option>}
          {groups?.map(group => <option key={group.id} value={group.id} data-search={group.code}>{group.name}</option>)}
        </SelectField>
        <SelectField title={l('Country', 'الدولة', 'Pays')} name="countryCode" searchable={locale}
          required value={country} onChange={event => changeCountry(event.target.value)}>
          {!row && <option disabled value="">{l("Select country","اختر الدولة","Choisir un pays")}</option>}
          {countryChoices.map(code => <option key={code} value={code} data-search={code}>{countryNames.of(code)}</option>)}
        </SelectField>
        <div className="tr-field">
          <TextField title={l('Concurrent user limit', 'الحد الأقصى للمستخدمين المتزامنين', 'Limite d’utilisateurs simultanés')}
            name="concurrentUserLimit" type="number" min={1} max={maximumConcurrentUserLimit} step={1} inputMode="numeric"
            dir="ltr" value={form.concurrentUserLimit} onChange={event => change('concurrentUserLimit', event.target.value)}
            aria-describedby={limitHintId} />
          <small id={limitHintId} className="tr-secondary">{l('Leave blank to allow unlimited simultaneous sign-ins.',
            'اترك الحقل فارغًا للسماح بتسجيل دخول متزامن دون حد.',
            'Laissez le champ vide pour autoriser un nombre illimité de connexions simultanées.')}</small>
        </div>
      </fieldset>
      {showBranch && <fieldset className="tr-grid" disabled={saving}>
        <legend>{l('First branch', 'الفرع الأول', 'Première agence')}</legend>
        <TextField title={l('First branch code', 'رمز الفرع الأول', 'Code de la première agence')} name="initialBranchCode"
          readOnly={!!row} maxLength={40} pattern={codePattern} placeholder="MAIN" dir="ltr" value={form.branchCode}
          onChange={event => change('branchCode', event.target.value)} />
        <TextField title={l('First branch name', 'اسم الفرع الأول', 'Nom de la première agence')} name="initialBranchName"
          maxLength={180} required={!!row} value={form.branchName} onChange={event => change('branchName', event.target.value)} />
        {country === 'AE' ? <SelectField title={regionTitle} name="region" searchable={locale}
          value={form.region} onChange={event => change('region', event.target.value)}>
          {!form.region && <option value="">{l('Select an emirate', 'اختر إمارة', 'Sélectionner un émirat')}</option>}
          {regionChoices.map(region => <option key={region}>{region}</option>)}
        </SelectField> : <TextField title={regionTitle} name="region" maxLength={80} required={!row}
          value={form.region} onChange={event => change('region', event.target.value)} />}
      </fieldset>}
      {!row && defaults && <p className="tr-note">{countryNames.of(country)} · {defaults.currency} · {defaults.timezone}
        {country !== 'AE' && ` · ${l('Configure tax categories before invoicing.', 'اضبط فئات الضرائب قبل إصدار الفواتير.',
          'Configurez les catégories de taxe avant la facturation.')}`}</p>}
      {groupError && <p className="tr-error" role="alert">
        {l('Could not load tenant groups.', 'تعذّر تحميل مجموعات المؤسسات.', 'Impossible de charger les groupes.')}
        {' '}<button className="small-button" type="button" onClick={() => { setGroupError(false); setGroupRetry(value => value + 1) }}>
          {l('Retry', 'إعادة المحاولة', 'Réessayer')}
        </button>
      </p>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="entry-actions">
        <button className="secondary" type="button" onClick={onClose} disabled={saving}>{l('Cancel', 'إلغاء', 'Annuler')}</button>
        <button className="primary" type="submit" disabled={saving || !groups}>{row ? l('Save changes', 'حفظ التغييرات',
          'Enregistrer les modifications') : l('Create tenant', 'إنشاء المؤسسة', 'Créer l’organisation')}</button>
      </div>
    </form>
  </EntryDrawer>
}
