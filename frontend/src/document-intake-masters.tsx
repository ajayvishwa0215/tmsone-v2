import { useState, type FormEvent } from 'react'
import { api, ApiError } from './api'
import { CustomerTaxRegistrationField, taxRegistrationPattern } from './customer-billing-fields'
import { CarrierProfileForm } from './digital-carrier-forms'
import type { Carrier } from './digital-carrier-model'
import { EntryDrawer } from './entry-drawer'
import { catalog } from './master-data-catalog'
import { body, errorText, label, type Locale } from './transport-model'
import { SelectField, TextArea, TextField } from './transport-ui'

export type IntakeMasterLink = { id: string; key: string; description: string; status?: Carrier['status'] }
export type IntakeMasterTarget = 'CUSTOMER' | 'pickupLocationId' | 'deliveryLocationId'
export type SavedMaster = IntakeMasterLink & { reused: boolean }
const prefill = (value: string | undefined, limit: number) => {
  const cleaned = value?.trim()
  return cleaned && cleaned.length <= limit ? cleaned : ''
}

type IntakeDrawerProps = {
  path: string; version: number; locale: Locale; values: Record<string,string>
  onClose: () => void; onSaved: (result: SavedMaster) => void
}

export function IntakeCarrierMasterDrawer({path,version,locale,values,onClose,onSaved}: IntakeDrawerProps) {
  const code = prefill(values.carrierCode,40)
  const defaults = {
    code: /^[A-Za-z0-9][A-Za-z0-9_-]*$/.test(code) ? code : '',
    name: prefill(values.carrier,180),
    contactName: prefill(values.carrierContactName,180),
    email: prefill(values.carrierEmail,254),
    phone: prefill(values.carrierPhone,50),
  }
  return <CarrierProfileForm locale={locale} intake={{path,version,defaults}} onClose={onClose}
    saved={(profile: Carrier & { reused?: boolean }) => onSaved({
      id:profile.id,key:profile.code,description:profile.name,status:profile.status,reused:profile.reused ?? false,
    })} />
}

export function IntakeMasterDrawer({ target,path,version,locale,countryCode,values,onClose,onSaved }: IntakeDrawerProps & {
  target: IntakeMasterTarget; countryCode?: string
}) {
  const l = (en: string, ar: string) => label(locale,en,ar)
  const customer = target === 'CUSTOMER'
  const pickup = target === 'pickupLocationId'
  const siteTypeOptions = catalog.LOCATION.fields.find(field => field.key === 'type')?.options ?? []
  const [saving,setSaving] = useState(false)
  const [error,setError] = useState('')
  const code = customer && /^[A-Za-z0-9][A-Za-z0-9_.-]{0,39}$/.test(values.customerCode?.trim() ?? '')
    ? values.customerCode.trim() : ''
  const name = customer ? values.customerName : pickup ? values.pickup : values.delivery
  const address = customer ? values.customerAddress : pickup ? values.pickupAddress : values.deliveryAddress
  const trn = values.customerTaxRegistration?.trim() ?? ''
  const taxPattern = new RegExp('^' + taxRegistrationPattern(countryCode) + '$')
  const title = customer ? l('Add customer','إضافة عميل')
    : pickup ? l('Add pickup location','إضافة موقع الاستلام') : l('Add delivery location','إضافة موقع التسليم')

  async function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const form = new FormData(event.currentTarget)
    const field = (key: string) => String(form.get(key) ?? '').trim() || null
    if (!field('name')) {
      setError(l('Enter the name shown on the document.','أدخل الاسم الوارد في المستند.'))
      return
    }
    const common = { code: field('code'), name: field('name') }
    const creditTerms = field('creditTermsDays')
    const input = customer ? { version, customer: {
      ...common, billingAddress: field('address'), contact: field('contact'), email: field('email'), phone: field('phone'),
      trn: field('trn'), creditTermsDays: creditTerms === null ? null : Number(creditTerms),
    } } : { version, location: {
      ...common, address: field('address'), type: field('type'), contactName: field('contact'), contactPhone: field('phone'),
    } }
    setSaving(true)
    setError('')
    try {
      onSaved(await api<SavedMaster>(path + '/masters/' + (customer ? 'customer' : 'location'),body('POST',input)))
    } catch (failure) {
      const status = failure instanceof ApiError ? failure.status : 0
      if (status === 403) setError(l('Your role does not allow you to create this master.',
        'لا يسمح دورك بإنشاء هذا السجل الرئيسي.'))
      else if (status === 409 && locale === 'ar') setError('تعذر الحفظ بسبب تعارض مع سجل موجود أو بسبب تغيّر هذه المراجعة. تحقق من السجلات الموجودة وأعد فتح المراجعة عند الحاجة.')
      else setError(errorText(failure,locale))
    } finally {
      setSaving(false)
    }
  }

  return <EntryDrawer title={title} description={l('Check the details against the document before saving to this branch.',
    'تحقق من البيانات بالرجوع إلى المستند قبل الحفظ في هذا الفرع.')} onClose={onClose} busy={saving}>
    <form className="tr-stack" onSubmit={event => void save(event)}>
      <div className="tr-grid">
        <TextField title={l('Name','الاسم')} name="name" defaultValue={prefill(name,180)} maxLength={180}
          required disabled={saving} />
        <TextField title={l('Code (optional)','الرمز (اختياري)')} name="code" defaultValue={code} maxLength={40}
          pattern="[A-Za-z0-9][A-Za-z0-9_.\-]{0,39}" dir="ltr" disabled={saving} />
        {customer
          ? <CustomerTaxRegistrationField locale={locale} countryCode={countryCode}
              defaultValue={taxPattern.test(trn) ? trn : ''} disabled={saving} />
          : <SelectField name="type" title={l('Site type','نوع الموقع')} disabled={saving}>
              <option value="">{l('Select site type','اختر نوع الموقع')}</option>
              {siteTypeOptions.map(([code,en,ar]) => <option key={code} value={code}>{l(en,ar)}</option>)}
            </SelectField>}
        <TextField title={l('Contact name','اسم جهة الاتصال')} name="contact" maxLength={180} disabled={saving} />
        <TextField title={l('Telephone','الهاتف')} name="phone" type="tel" maxLength={40}
          defaultValue={customer ? prefill(values.customerPhone,40) : undefined} dir="ltr" disabled={saving} />
        {customer && <TextField title={l('Email','البريد الإلكتروني')} name="email" type="email" maxLength={254}
          defaultValue={prefill(values.customerEmail,254)} dir="ltr" disabled={saving} />}
        {customer && <TextField title={l('Credit terms (days)','مدة الائتمان (أيام)')} name="creditTermsDays" type="number"
          min={0} max={365} step={1} disabled={saving} />}
        <TextArea title={customer ? l('Billing address','عنوان الفوترة') : l('Address','العنوان')} name="address"
          defaultValue={prefill(address,500)} maxLength={500} disabled={saving} wide />
      </div>
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions entry-actions">
        <button type="button" className="secondary" onClick={onClose} disabled={saving}>{l('Cancel','إلغاء')}</button>
        <button type="submit" className="primary" disabled={saving}>{saving
          ? l('Saving…','جارٍ الحفظ…') : l('Save and select','حفظ وتحديد')}</button>
      </div>
    </form>
  </EntryDrawer>
}
