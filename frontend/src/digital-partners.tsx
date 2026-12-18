import { GridTable } from './grid-table'
import { useEffect, useState } from 'react'
import { api } from './api'
import { WorkspaceRegister } from './commercial-register'
import { DigitalFormPage } from './digital-form-page'
import { digitalUrl, digitalWrite } from './digital-shared'
import type { DigitalWorkspaceProps } from './digital-shared'
import { RecordHistoryButton } from './record-history'
import { errorText, label, textOf } from './transport-model'
import { Empty, SelectField, TextField } from './transport-ui'

type PartnerKind = 'CUSTOMER'|'CARRIER'|'DRIVER'
type Account = { id: string; username: string; displayName: string; kind: PartnerKind; subjectName: string; status: string; membershipStatus: string }
type Subject = { id: string; kind: PartnerKind; code:string; name:string }
type Register = { accounts: Account[]; subjects: Subject[] }

export function DigitalPartnerWorkspace(props: DigitalWorkspaceProps) {
  const { locale } = props
  const path = digitalUrl(props) + '/partner-accounts'
  const l=(en:string,ar:string) => label(locale,en,ar)
  const kinds: Record<PartnerKind,string> = { CUSTOMER:l('Customer','عميل'), CARRIER:l('Carrier','ناقل'), DRIVER:l('Driver','سائق') }
  const [data,setData] = useState<Register>()
  const [reload,setReload] = useState(0)
  const [kind,setKind] = useState<PartnerKind>('CUSTOMER')
  const [editor,setEditor] = useState(false)
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  const [editorError,setEditorError] = useState('')
  const [message,setMessage] = useState('')
  const [search,setSearch] = useState('')

  useEffect(() => {
    let active=true
    api<Register>(path)
      .then(result => { if (active) { setData(result); setError('') } })
      .catch(reason => { if (active) setError(errorText(reason,locale)) })
    return () => { active=false }
  },[path,reload,locale])

  const rows = data?.accounts.filter(item =>
    [item.displayName,item.username,item.subjectName,kinds[item.kind]].filter(Boolean).join(' ').toLowerCase().includes(search.toLowerCase()))
  function closeEditor() {
    setEditor(false)
    setEditorError('')
  }
  if (editor && data) return <DigitalFormPage title={l('Create partner account','إنشاء حساب شريك')} size="account" locale={locale}
    description={l('Create a portal sign-in linked to a customer, carrier or driver in this branch.',
      'أنشئ حساباً للبوابة مرتبطاً بعميل أو ناقل أو سائق في هذا الفرع.')}>
      <form aria-busy={busy || undefined} onSubmit={async event => {
        event.preventDefault()
        if (busy) return
        const form=new FormData(event.currentTarget)
        setBusy(true); setEditorError('')
        try {
          await digitalWrite<Account>(path,'POST',{
            kind,subjectId:textOf(form,'subjectId'),displayName:textOf(form,'displayName'),username:textOf(form,'username'),
            email:textOf(form,'email') || null,password:String(form.get('password') ?? ''),
          })
          setMessage(l('Partner account created.','تم إنشاء حساب الشريك.'))
          closeEditor(); setReload(n => n+1)
        } catch (reason) { setEditorError(errorText(reason,locale)) }
        finally { setBusy(false) }
      }}>
        <fieldset className="tr-grid" disabled={busy}>
          {editorError && <p role="alert" className="tr-error tr-wide">{editorError}</p>}
          <SelectField title={l('Partner type','نوع الشريك')} value={kind} required onChange={event => setKind(event.target.value as PartnerKind)}>
            {(Object.keys(kinds) as PartnerKind[]).map(key => <option key={key} value={key}>{kinds[key]}</option>)}
          </SelectField>
          <SelectField searchable={locale} key={kind} title={l('Linked record','السجل المرتبط')} name="subjectId" required>
            <option value="">{l('Select a record','اختر سجلاً')}</option>
            {data.subjects.filter(item => item.kind === kind).map(item => <option key={item.id} value={item.id}>{item.code} · {item.name}</option>)}
          </SelectField>
          <TextField title={l('Account display name','اسم العرض للحساب')} name="displayName" maxLength={180} required />
          <TextField title={l('Business email','البريد المهني')} name="email" type="email" maxLength={254} />
          <TextField title={l('Username','اسم المستخدم')} name="username" maxLength={120} pattern="[A-Za-z0-9][A-Za-z0-9._\-]*" autoComplete="off" required />
          <TextField title={l('Initial password','كلمة المرور الأولية')} name="password" type="password" autoComplete="new-password" maxLength={72} required />
        </fieldset>
        <div className="entry-actions">
          <button type="button" className="secondary" disabled={busy} onClick={closeEditor}>{l('Cancel','إلغاء')}</button>
          <button type="submit" className="primary" disabled={busy}>{l('Create account','إنشاء الحساب')}</button>
        </div>
      </form>
    </DigitalFormPage>

  return <div className="tr-workspace">
    <WorkspaceRegister title={l('Branch partner accounts','حسابات شركاء الفرع')}
      actions={<button type="button" className="primary" disabled={!data} onClick={() => { setEditor(true); setMessage('') }}>{l('Create partner account','إنشاء حساب شريك')}</button>}>
      <div className="tr-filters"><TextField type="search" title={l('Find an account','البحث عن حساب')} value={search}
        onChange={event => setSearch(event.target.value)} /></div>
      {message && <p role="status" className="tr-success">{message}</p>}
      {error && <p role="alert" className="tr-error">{error}</p>}
      {rows?.length ? <div className="table-scroll"><GridTable gridId="partner-access"><thead><tr>
        <th>{l('Account','الحساب')}</th><th>{l('Access to','صلاحية الوصول')}</th><th>{l('Status','الحالة')}</th><th>{l('Actions','الإجراءات')}</th>
      </tr></thead><tbody>{rows.map(item => <tr key={item.id}>
        <td><strong>{item.displayName}</strong><small className="tr-secondary">{item.username}</small></td>
        <td>{kinds[item.kind]} · {item.subjectName}</td>
        <td>{item.membershipStatus !== 'ACTIVE' ? l('Membership inactive','العضوية غير نشطة') : item.status === 'ACTIVE' ? l('Active','نشط') : l('Suspended','موقوف')}</td>
        <td><div className="tr-actions"><button type="button" className="small-button" disabled={busy || item.membershipStatus !== 'ACTIVE'} onClick={async () => {
          setBusy(true); setError('')
          try {
            await digitalWrite(path + '/' + item.id + '/status','PUT',{ status:item.status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE' })
            setReload(n => n+1)
          } catch (reason) { setError(errorText(reason,locale)) }
          finally { setBusy(false) }
        }}>{item.status === 'ACTIVE' ? l('Suspend','إيقاف') : l('Restore','استعادة')}</button>
          <RecordHistoryButton base={path} kind="PARTNER" id={item.id} locale={locale}
            enabled={props.actor.kind === 'INTERNAL' && props.permissions.includes('digital.configure') && props.permissions.includes('audit.history')}
            title={item.displayName} />
        </div></td>
      </tr>)}</tbody></GridTable></div> : <Empty locale={locale}>{data ? l('No matching partner accounts.','لا توجد حسابات شركاء مطابقة.') : error ? undefined : l('Loading…','جارٍ التحميل…')}</Empty>}
    </WorkspaceRegister>
  </div>
}
