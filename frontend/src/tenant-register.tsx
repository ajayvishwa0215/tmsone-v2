import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import { api } from './api'
import { appText } from './app-locale'
import { RecordHistoryButton } from './record-history'
import { TenantEditor, tenantPath, type TenantRow } from './tenant-editor'
import { formatLocale } from './transport-model'
import type { Locale } from './transport-model'

export function TenantRegister({ locale, available, activeId, switching, onOpen, canManage, canViewHistory, onTenantSaved, revision }: {
  locale: Locale; available: TenantRow[]; activeId: string; switching: boolean; canManage: boolean; canViewHistory: boolean
  onOpen: (id: string) => void; onTenantSaved: (updated: TenantRow) => void; revision: number
}) {
  const [register, setRegister] = useState<TenantRow[]>()
  const [unavailable, setUnavailable] = useState(false)
  const [editing, setEditing] = useState<TenantRow>()
  const [savedNotice, setSavedNotice] = useState(false)
  const count = available.length
  const l = (en: string, ar: string, fr: string) => appText(locale, en, ar, fr)

  useEffect(() => {
    const controller = new AbortController()
    api<TenantRow[]>(tenantPath, { signal: controller.signal }).then(rows => {
      if (!controller.signal.aborted) { setRegister(rows); setUnavailable(false) }
    }).catch(() => {
      if (!controller.signal.aborted) setUnavailable(true)
    })
    return () => controller.abort()
  }, [count, revision])

  const rows = register ?? available
  const translated = new Map(available.map(item => [item.id, item.nameAr]))
  const number = Intl.NumberFormat(formatLocale(locale), { maximumFractionDigits: 4 })
  const saved = (updated: TenantRow) => {
    setRegister(previous => previous?.map(row => row.id === updated.id ? { ...row, ...updated } : row))
    setEditing(undefined)
    setSavedNotice(true)
    onTenantSaved(updated)
  }

  return <section className="panel tenant-register" aria-label={l('Tenant register', 'سجل المستأجرين', 'Registre des organisations')}>
    {unavailable && <p className="tenant-register__notice" role="status">{l('Showing available workspaces. Some settings could not be loaded.',
      'تُعرض مساحات العمل المتاحة. تعذر تحميل بعض الإعدادات.', 'Les espaces disponibles sont affichés. Certains paramètres n’ont pas pu être chargés.')}</p>}
    {savedNotice && <p className="tenant-register__notice" role="status">{l('Tenant settings saved.', 'تم حفظ إعدادات المؤسسة.', 'Les paramètres de l’organisation ont été enregistrés.')}</p>}
    <div className="table-wrap tenant-register__table" tabIndex={0} role="region"
      aria-label={l('Tenant details', 'تفاصيل المستأجرين', 'Détails des organisations')}>
      <GridTable gridId="tenant-register">
        <thead><tr>
          <th scope="col">{l('Tenant', 'المستأجر', 'Organisation')}</th>
          <th scope="col">{l('Code', 'الرمز', 'Code')}</th>
          <th scope="col">{l('Group', 'المجموعة', 'Groupe')}</th>
          <th scope="col">{l('Status', 'الحالة', 'Statut')}</th>
          <th scope="col">{l('Time zone', 'المنطقة الزمنية', 'Fuseau horaire')}</th>
          <th scope="col">{l('Currency', 'العملة', 'Devise')}</th>
          <th scope="col">{l('Tax %', 'الضريبة ٪', 'Taxe %')}</th>
          <th scope="col">{l('Concurrent user limit', 'الحد الأقصى للمستخدمين المتزامنين', 'Limite d’utilisateurs simultanés')}</th>
          <th scope="col">{l('Action', 'الإجراء', 'Action')}</th>
        </tr></thead>
        <tbody>
          {rows.map(row => {
            const active = row.status === 'ACTIVE'
            const name = locale === 'ar' ? translated.get(row.id) || row.nameAr || row.name : row.name
            return <tr key={row.id}>
              <th scope="row"><span className="tenant-register__identity"><bdi aria-hidden="true" className="tenant-register__mark">{row.code.slice(0, 2)}</bdi>{name}</span></th>
              <td><bdi>{row.code}</bdi></td>
              <td>{row.group || '—'}</td>
              <td><span className="tenant-register__status" data-active={active}>{active ? l('Active', 'نشط', 'Active') : row.status === 'SUSPENDED' ? l('Suspended', 'موقوف', 'Suspendue') : row.status}</span></td>
              <td><bdi>{row.timezone || '—'}</bdi></td>
              <td><bdi>{row.currency || '—'}</bdi></td>
              <td>{row.taxRate == null ? '—' : number.format(row.taxRate)}</td>
              <td>{row.concurrentUserLimit === null ? l('Unlimited', 'غير محدود', 'Illimitée')
                : row.concurrentUserLimit === undefined ? '—' : number.format(row.concurrentUserLimit)}</td>
              <td><div className="tenant-register__actions">
                {active && <button className="small-button" type="button" disabled={switching}
                  onClick={() => onOpen(row.id)}>{row.id === activeId ? l('Open workspace', 'افتح مساحة العمل', 'Ouvrir l’espace de travail')
                    : l('Switch workspace', 'بدّل مساحة العمل', 'Changer d’espace de travail')}</button>}
                {canManage && register && row.concurrentUserLimit !== undefined && <button className="small-button" type="button"
                  aria-label={l(`Edit ${name}`, `تعديل ${name}`, `Modifier ${name}`)}
                  onClick={() => { setSavedNotice(false); setEditing(row) }}>{l('Edit', 'تعديل', 'Modifier')}</button>}
                <RecordHistoryButton base={tenantPath + '/' + row.id} kind="TENANT" id={row.id} locale={locale}
                  timeZone={row.timezone} title={name} enabled={canViewHistory} className="small-button"
                  label={l('History', 'السجل', 'Historique')} />
              </div></td>
            </tr>
          })}
          {!rows.length && <tr><td colSpan={9} className="tenant-register__empty">
            {register || unavailable ? l('No tenants to display.', 'لا يوجد مستأجرون لعرضهم.', 'Aucune organisation à afficher.')
              : l('Loading tenants…', 'جارٍ تحميل المستأجرين…', 'Chargement des organisations…')}
          </td></tr>}
        </tbody>
      </GridTable>
    </div>
    <div className="tenant-register__footer"><strong>{number.format(rows.length)}</strong> {l('rows', 'صفوف', 'lignes')}</div>
    {editing && <TenantEditor locale={locale} row={editing} onClose={() => setEditing(undefined)} onSaved={saved} />}
  </section>
}

