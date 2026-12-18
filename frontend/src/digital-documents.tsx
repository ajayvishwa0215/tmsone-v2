import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import { api } from './api'
import { WorkspaceRegister } from './commercial-register'
import { EntryDrawer } from './entry-drawer'
import { RecordDrawerHistory, RecordHistoryButton } from './record-history'
import { digitalPermission, digitalUrl, digitalWrite } from './digital-shared'
import type { DigitalWorkspaceProps } from './digital-shared'
import { displayTime, documentLocale, errorText, formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import { Block, Empty, Facts, Metrics, SelectField, TextArea, TextField } from './transport-ui'

type DocumentEntry = {
  id: string; source: string; title: string; kind: string; linkType: string; linkId?: string; audience: string
  status: string; expiresOn?: string; revision: number; filename: string; changedAt: string
}
type Revision = { revision: number; filename: string; note?: string; createdAt: string }
type Link = { id: string; label: string }
type Editor = 'upload' | 'revision'

const labels: Record<string, [string,string]> = {
  REGISTER: ['Document register','سجل المستندات'], TRIP_FILE: ['Trip attachment','مرفق رحلة'], POD: ['Proof of delivery','إثبات التسليم'],
  COMPLIANCE: ['Compliance evidence','أدلة الامتثال'], INVOICE: ['Invoice','فاتورة'], CREDIT: ['Credit note','إشعار دائن'],
  CONTRACT: ['Contract','عقد'], PERMIT: ['Permit','تصريح'], INSURANCE: ['Insurance','تأمين'], TRIP_SHEET: ['Trip sheet','ورقة الرحلة'],
  DRIVER_INSTRUCTIONS: ['Driver instructions','تعليمات السائق'], LOAD_DOCUMENT: ['Load document','مستند الحمولة'], GATE_PASS: ['Gate pass','تصريح الدخول'],
  INSTRUCTIONS: ['Instructions','تعليمات'], DELIVERY_PROOF: ['Delivery proof','إثبات التسليم'], BILLING: ['Billing','فوترة'], OTHER: ['Other','أخرى'],
  GENERAL: ['General','عام'], TRIP: ['Trip','الرحلة'], ORDER: ['Order','الطلب'], CUSTOMER: ['Customer','العميل'],
  CARRIER: ['Carrier','الناقل'], DRIVER: ['Driver','السائق'], VEHICLE: ['Vehicle or trailer','مركبة أو مقطورة'], INTERNAL: ['Internal team','الفريق الداخلي'],
  ACTIVE: ['Active','نشط'], ARCHIVED: ['Archived','مؤرشف'],
}
const text = (key: string, locale: Locale) => {
  const translation = labels[key]
  return translation ? label(locale, ...translation) : key.replaceAll('_',' ')
}
const kinds = ['CONTRACT','PERMIT','INSURANCE','TRIP_SHEET','INSTRUCTIONS','DELIVERY_PROOF','BILLING','OTHER']
const linkTypes = ['GENERAL','TRIP','ORDER','CUSTOMER','CARRIER','VEHICLE','DRIVER','INVOICE']
const fileTypes = '.pdf,.jpeg,.jpg,.png'
const audiences: Record<string,string[]> = { TRIP: ['DRIVER','CARRIER'], ORDER: ['CUSTOMER'], CUSTOMER: ['CUSTOMER'], CARRIER: ['CARRIER'], DRIVER: ['DRIVER'] }

export function DigitalDocumentWorkspace(props: DigitalWorkspaceProps & { onDesigner?: () => void; initialId?: string; initialSource?: string }) {
  const { locale, actor, permissions, onDesigner, initialId, initialSource = 'REGISTER' } = props
  const path = digitalUrl(props) + '/documents'
  const l = (en: string, ar: string) => label(locale,en,ar)
  const staff = actor.kind === 'INTERNAL'
  const canHistory = staff && permissions.includes('digital.view') && permissions.includes('audit.history')
  const canCreate = staff && digitalPermission(permissions,'create')
  const canUpdate = staff && digitalPermission(permissions,'update')
  const [items,setItems] = useState<DocumentEntry[]>([])
  const [filter,setFilter] = useState('')
  const [archived,setArchived] = useState(false)
  const [source,setSource] = useState('')
  const [selected,setSelected] = useState<DocumentEntry>()
  const [versions,setVersions] = useState<Revision[]>()
  const [editor,setEditor] = useState<Editor>()
  const [reload,setReload] = useState(0)
  const [loading,setLoading] = useState(true)
  const [error,setError] = useState('')
  const [linkError,setLinkError] = useState<unknown>()
  const [notice,setNotice] = useState('')
  const [changing,setChanging] = useState(false)

  useEffect(() => {
    let active = true
    setLoading(true)
    api<DocumentEntry[]>(path + '?' + new URLSearchParams({ q:filter, archived:String(archived) }))
      .then(rows => {
        if (!active) return
        setItems(rows)
        setSelected(item => rows.find(row => row.source === item?.source && row.id === item.id)
          ?? (item?.id === initialId && item?.source === initialSource ? item : undefined))
        setError('')
      })
      .catch(reason => { if (active) setError(errorText(reason,locale)) })
      .finally(() => { if (active) setLoading(false) })
    return () => { active = false }
  },[path,filter,archived,locale,reload,initialId,initialSource])

  useEffect(() => {
    if (!initialId) return
    const controller = new AbortController()
    void api<DocumentEntry>(path + '/' + initialSource + '/' + initialId, { signal:controller.signal })
      .then(item => { if (!controller.signal.aborted) setSelected(item) })
      .catch(reason => { if (!controller.signal.aborted) setLinkError(reason) })
    return () => controller.abort()
  },[path,initialId,initialSource])

  useEffect(() => {
    setVersions(undefined)
    if (!selected || selected.source !== 'REGISTER') return
    let active = true
    api<Revision[]>(path + '/' + selected.id + '/revisions')
      .then(result => { if (active) setVersions(result) })
      .catch(reason => { if (active) setError(errorText(reason,locale)) })
    return () => { active = false }
  },[path,selected,locale,reload])

  function fileLink(item: DocumentEntry, revision?: number) {
    const query = new URLSearchParams({ locale: documentLocale(locale) })
    if (revision) query.set('revision',String(revision))
    return `${path}/${item.source}/${item.id}/file?${query}`
  }

  async function changeStatus(item: DocumentEntry) {
    setChanging(true)
    setError('')
    try {
      await digitalWrite(`${path}/${item.id}/status`,'PUT',{ status:item.status === 'ACTIVE' ? 'ARCHIVED' : 'ACTIVE' })
      setNotice(item.status === 'ACTIVE' ? l('Document archived.','تمت أرشفة المستند.') : l('Document restored.','تمت استعادة المستند.'))
      setReload(n => n+1)
    } catch (reason) { setError(errorText(reason,locale)) }
    finally { setChanging(false) }
  }

  const rows = items.filter(item => !source || item.source === source)
  const count=(value:number)=>loading || error ? '—' : formattedNumber(value,locale)
  return <div className="tr-workspace document-register">
    <Metrics entries={[
      {label:l('Matching documents','المستندات المطابقة'), value:count(rows.length)},
      {label:l('Delivery proofs','إثباتات التسليم'), value:count(rows.filter(item=>item.source==='POD'||item.kind==='DELIVERY_PROOF').length)},
      {label:l('Billing documents','مستندات الفوترة'), value:count(rows.filter(item=>item.source==='INVOICE'||item.kind==='BILLING').length)},
      {label:l('Documents with revisions','المستندات ذات المراجعات'), value:count(rows.filter(item=>item.revision>1).length)},
    ]} />
    <WorkspaceRegister title={l('Document register','سجل المستندات')} className="document-register-panel"
      actions={<>
        {staff && onDesigner && <button type="button" className="secondary" onClick={onDesigner}>{l('Document Designer','مصمم المستندات')}</button>}
        {canCreate && <button type="button" className="primary" onClick={() => { setEditor('upload'); setNotice('') }}>{l('Upload document','رفع مستند')}</button>}
      </>}>
      <form className="tr-filters" onSubmit={event => {
        event.preventDefault()
        const values = new FormData(event.currentTarget)
        setFilter(String(values.get('search') ?? '').trim())
        setReload(n => n+1)
      }}>
        <TextField title={l('Search documents','البحث في المستندات')} name="search" type="search" maxLength={240} />
        <SelectField title={l('Source','المصدر')} value={source} onChange={event => setSource(event.target.value)}>
          <option value="">{l('All sources','كل المصادر')}</option>
          {['REGISTER','TRIP_FILE','POD','COMPLIANCE','INVOICE'].map(key => <option key={key} value={key}>{text(key,locale)}</option>)}
        </SelectField>
        {staff && <label><input type="checkbox" checked={archived} onChange={event => setArchived(event.target.checked)} /> {l('Include archived','تضمين المؤرشف')}</label>}
        <button type="submit" className="secondary">{l('Search','بحث')}</button>
      </form>
      {notice && <p role="status" className="tr-success">{notice}</p>}
      {error && <p role="alert" className="tr-error">{error}</p>}
      {linkError != null && <p role="alert" className="tr-error">{errorText(linkError,locale)}</p>}
      {loading ? <Empty locale={locale}>{l('Loading documents…','جارٍ تحميل المستندات…')}</Empty> : rows.length ? <div className="table-scroll"><GridTable gridId="document-register">
        <thead><tr><th>{l('Document','المستند')}</th><th>{l('Link type','نوع السجل المرتبط')}</th><th>{l('Type','النوع')}</th>
          <th>{l('Visibility','نطاق العرض')}</th><th>{l('Updated','آخر تحديث')}</th><th>{l('Status','الحالة')}</th><th>{l('Actions','الإجراءات')}</th></tr></thead>
        <tbody>{rows.map(item => <tr key={item.source+item.id}>
          <td><strong>{item.title}</strong><small className="tr-secondary">{item.filename}</small></td>
          <td>{item.linkId ? text(item.linkType,locale) : '—'}</td>
          <td>{text(item.kind,locale)}{item.kind !== item.source && <small className="tr-secondary">{text(item.source,locale)}</small>}</td>
          <td>{text(item.audience,locale)}</td><td>{displayTime(item.changedAt,locale)}</td>
          <td><span className="tr-status" data-status={item.status}>{text(item.status,locale)}</span></td>
          <td><div className="tr-actions">
            <button type="button" className="small-button" onClick={() => {
              setSelected(item); setEditor(undefined); setLinkError(undefined)
            }} aria-haspopup="dialog">{l('Details','التفاصيل')}</button>
            <a className="small-button" href={fileLink(item)} target={item.source === 'INVOICE' ? '_blank' : undefined}
              rel={item.source === 'INVOICE' ? 'noopener' : undefined}>
              {item.source === 'INVOICE' ? l('Open invoice','فتح الفاتورة') : l('Download','تنزيل')}
            </a>
          </div></td>
        </tr>)}</tbody>
      </GridTable></div> : <Empty locale={locale} />}
    </WorkspaceRegister>
    {editor && (editor === 'upload' || selected) && <DocumentEditor key={editor + selected?.id} base={path} locale={locale} edit={editor === 'revision' ? selected : undefined}
      canHistory={canHistory && (selected?.linkType !== 'INVOICE' || permissions.includes('finance.view'))}
      canLinkInvoice={permissions.includes('finance.view')} onCancel={() => setEditor(undefined)} onSaved={() => {
        setEditor(undefined); setReload(n => n+1); setNotice(l('Document saved.','تم حفظ المستند.'))
      }} />}
    {selected && <EntryDrawer title={selected.title} description={selected.filename} busy={changing} onClose={() => {
      setSelected(undefined); setEditor(undefined)
    }}><Block title={l('Document details','تفاصيل المستند')} actions={<>
      {selected.source === 'REGISTER' && <RecordHistoryButton base={path} kind="DOCUMENT" id={selected.id} locale={locale}
        enabled={canHistory && (selected.linkType !== 'INVOICE' || permissions.includes('finance.view'))} title={selected.title} />}
      {selected.source === 'REGISTER' && canUpdate && <>
        {selected.status === 'ACTIVE' && <button type="button" className="primary" onClick={() => setEditor('revision')}>{l('Upload revision','رفع مراجعة')}</button>}
        <button type="button" className="secondary" disabled={changing} onClick={() => void changeStatus(selected)}>
          {selected.status === 'ACTIVE' ? l('Archive','أرشفة') : l('Restore','استعادة')}
        </button>
      </>}
    </>}>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <Facts entries={[
        { label:l('Document type','نوع المستند'), value:text(selected.kind,locale) },
        { label:l('Link type','نوع السجل المرتبط'), value:text(selected.linkType,locale) },
        { label:l('Revision','المراجعة'), value:selected.revision },
        { label:l('Expiry date','تاريخ الانتهاء'), value:selected.expiresOn },
      ]} />
      {versions && <ul className="tr-linked">{versions.map(version => <li key={version.revision}>
        <div><b>{version.revision} · {version.filename}</b><small className="tr-secondary">{displayTime(version.createdAt,locale)} {version.note}</small></div>
        <a className="small-button" href={fileLink(selected,version.revision)}>{l('Download','تنزيل')}</a>
      </li>)}</ul>}
    </Block></EntryDrawer>}
  </div>
}

function DocumentEditor({ base, locale, edit, canLinkInvoice, canHistory, onSaved, onCancel }: {
  base: string; locale: Locale; edit?: DocumentEntry; canLinkInvoice: boolean; canHistory: boolean; onSaved: () => void; onCancel: () => void
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const [linkType,setLinkType] = useState('GENERAL')
  const [search,setSearch] = useState('')
  const [links,setLinks] = useState<Link[]>([])
  const [linkLoading,setLinkLoading] = useState(false)
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')

  useEffect(() => {
    setLinks([])
    if (linkType === 'GENERAL') { setLinkLoading(false); return }
    let active = true
    setLinkLoading(true)
    api<Link[]>(base + '/links?' + new URLSearchParams({ type:linkType,q:search }))
      .then(rows => { if (active) setLinks(rows) })
      .catch(reason => { if (active) setError(errorText(reason,locale)) })
      .finally(() => { if (active) setLinkLoading(false) })
    return () => { active = false }
  },[base,linkType,search,locale])

  return <EntryDrawer title={edit ? l('Upload revision','رفع مراجعة') : l('Upload document','رفع مستند')}
    description={edit?.title} busy={busy} onClose={onCancel}>
    <RecordDrawerHistory base={base} kind="DOCUMENT" id={edit?.source === 'REGISTER' ? edit.id : undefined}
      locale={locale} enabled={canHistory} busy={busy}>
    <form onSubmit={async event => {
      event.preventDefault()
      if (busy || linkLoading) return
      const payload = new FormData(event.currentTarget)
      setBusy(true); setError('')
      try {
        await api(edit ? `${base}/${edit.id}/revisions` : base,{ method:'POST',body:payload })
        onSaved()
      } catch (reason) { setError(errorText(reason,locale)) }
      finally { setBusy(false) }
    }}>
      <fieldset className="tr-grid" disabled={busy}>
        {error && <p className="tr-error tr-wide" role="alert">{error}</p>}
        {!edit && <>
          <TextField title={l('Title','العنوان')} name="title" required maxLength={180} />
          <SelectField title={l('Document type','نوع المستند')} name="kind">{kinds.map(key => <option key={key} value={key}>{text(key,locale)}</option>)}</SelectField>
          <SelectField title={l('Link to','ربط مع')} name="linkType" value={linkType} onChange={event => { setLinkType(event.target.value); setSearch('') }}>
            {linkTypes.filter(key => key !== 'INVOICE' || canLinkInvoice).map(key => <option key={key} value={key}>{text(key,locale)}</option>)}
          </SelectField>
          <SelectField key={linkType} title={l('Visibility','نطاق العرض')} name="audience">
            {['INTERNAL',...(audiences[linkType] ?? [])].map(key => <option key={key} value={key}>{text(key,locale)}</option>)}
          </SelectField>
          {linkType !== 'GENERAL' && <>
            <TextField title={l('Find related record','البحث في السجلات المرتبطة')} maxLength={240} value={search} onChange={event => setSearch(event.target.value)} />
            <SelectField key={linkType+search} title={l('Related record','السجل المرتبط')} name="linkId" required>
              <option value="">{linkLoading ? l('Loading…','جارٍ التحميل…') : l('Select a record','اختر سجلاً')}</option>
              {links.map(link => <option key={link.id} value={link.id}>{link.label}</option>)}
            </SelectField>
          </>}
          <TextField title={l('Expiry date','تاريخ الانتهاء')} name="expiresOn" type="date" />
        </>}
        <TextField title={l('PDF, JPEG or PNG, up to 8 MB','ملف PDF أو JPEG أو PNG حتى 8 ميغابايت')} type="file" name="file" accept={fileTypes} required wide />
        <TextArea title={edit ? l('Change note','ملاحظة التغيير') : l('Notes','ملاحظات')} name={edit ? 'note' : 'notes'} maxLength={edit ? 1000 : 2000} />
      </fieldset>
      <div className="entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={onCancel}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={busy || linkLoading}>{l('Save document','حفظ المستند')}</button>
      </div>
    </form>
    </RecordDrawerHistory>
  </EntryDrawer>
}
