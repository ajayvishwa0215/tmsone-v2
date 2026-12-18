import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import { ImagePicker } from './image-picker'
import { label, type Locale } from './transport-model'
import { Block } from './transport-ui'
import './organisation-branding.css'

type Branding = { logoVersion: string | null }
const maxBytes = 512 * 1024

export function brandingPath(tenantId: string) {
  return `/api/v1/tenants/${tenantId}/branding`
}

export function organisationLogoUrl(tenantId: string, version: string) {
  return `${brandingPath(tenantId)}/logo?v=${encodeURIComponent(version)}`
}

export function OrganisationBranding({ tenantId, locale, canEdit, logo, onChange }: {
  tenantId: string; locale: Locale; canEdit: boolean; logo: string | null | undefined; onChange: (logo: string | null) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  return <Block title={l('Branding', 'الهوية البصرية')} className="organisation-branding">
    <h3>{l('Organisation logo', 'شعار المؤسسة')}</h3>
    <p className="organisation-branding__description">{l('The uploaded logo appears beside the organisation name in the header.',
      'يظهر الشعار المرفوع بجانب اسم المؤسسة في شريط العنوان.')}</p>
    <BrandLogoEditor locale={locale} canEdit={canEdit} alt={l('Organisation logo', 'شعار المؤسسة')}
      preview={logo ? organisationLogoUrl(tenantId, logo) : logo}
      fallback={l('No logo', 'لا يوجد شعار')}
      recommendation={l('A square image of at least 128 × 128 px works best.', 'يُفضّل شعار مربع بأبعاد ١٢٨ × ١٢٨ بكسل على الأقل.')}
      messages={{
        saved: l('Organisation logo saved.', 'تم حفظ شعار المؤسسة.'),
        removed: l('Organisation logo removed.', 'تمت إزالة شعار المؤسسة.'),
        permission: l('You do not have permission to change the organisation logo.', 'ليست لديك صلاحية تغيير شعار المؤسسة.'),
      }}
      save={async (file, signal) => {
        const result = await api<Branding>(brandingPath(tenantId) + '/logo', {
          method: file ? 'PUT' : 'DELETE', body: file, signal,
        })
        if (!signal.aborted) onChange(result.logoVersion)
      }} />
  </Block>
}

export function BrandLogoEditor({ locale, canEdit, preview, alt, fallback, recommendation, messages, save, kind = 'logo' }: {
  locale: Locale
  kind?: 'logo' | 'icon'
  canEdit: boolean
  preview: string | null | undefined
  alt: string
  fallback: string
  recommendation: string
  messages: { saved: string; removed: string; permission: string }
  save: (file: FormData | undefined, signal: AbortSignal) => Promise<void>
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const isIcon = kind === 'icon'
  const [busy, setBusy] = useState(false)
  const [confirm, setConfirm] = useState(false)
  const [error, setError] = useState<'size' | 'invalid' | 'permission' | 'save'>()
  const [notice, setNotice] = useState<'saved' | 'removed'>()
  const [failedPreview, setFailedPreview] = useState<string>()
  const operation = useRef<AbortController | null>(null)
  useEffect(() => () => operation.current?.abort(), [])

  async function change(file?: File) {
    if (!canEdit || operation.current) return
    setNotice(undefined)
    setError(undefined)
    if (file && (!file.size || file.size > maxBytes)) {
      setError('size')
      return
    }
    const abort = new AbortController()
    operation.current = abort
    setBusy(true)
    let body: FormData | undefined
    if (file) {
      body = new FormData()
      body.set('file', file)
    }
    try {
      await save(body, abort.signal)
      if (abort.signal.aborted) return
      setConfirm(false)
      setNotice(file ? 'saved' : 'removed')
    } catch (failure) {
      if (abort.signal.aborted) return
      const status = failure instanceof ApiError ? failure.status : 0
      setError(status === 403 ? 'permission' : [400, 413, 415, 422].includes(status) ? 'invalid' : 'save')
    } finally {
      operation.current = null
      if (!abort.signal.aborted) setBusy(false)
    }
  }

  const errors = {
    size: l('Choose a nonempty image up to 512 KB.', 'اختر صورة غير فارغة بحجم لا يتجاوز ٥١٢ كيلوبايت.'),
    permission: messages.permission,
    invalid: isIcon ? l('Choose a square PNG, JPEG or WebP image up to 512 KB.',
      'اختر صورة مربعة بصيغة PNG أو JPEG أو WebP لا يتجاوز حجمها ٥١٢ كيلوبايت.')
      : l('Choose a valid PNG, JPEG or WebP image up to 512 KB.', 'اختر صورة PNG أو JPEG أو WebP صالحة بحجم لا يتجاوز ٥١٢ كيلوبايت.'),
    save: isIcon ? l('Could not save the app icon change. Try again.', 'تعذّر حفظ تغيير أيقونة التطبيق. حاول مرة أخرى.')
      : l('Could not save the logo change. Try again.', 'تعذّر حفظ تغيير الشعار. حاول مرة أخرى.'),
  }
  const uploadLabel = isIcon ? (preview ? l('Replace icon', 'استبدال الأيقونة') : l('Upload icon', 'رفع الأيقونة'))
    : preview ? l('Replace logo', 'استبدال الشعار') : l('Upload logo', 'رفع الشعار')

  return <>
    <div className="organisation-branding__layout" aria-busy={busy}>
      <div className="organisation-branding__preview">
        {preview && preview !== failedPreview ? <img key={preview} src={preview} alt={alt}
          onError={() => setFailedPreview(preview)} /> : <span>{preview ? l('Preview unavailable', 'المعاينة غير متاحة')
          : preview === undefined ? '—' : fallback}</span>}
      </div>
      {canEdit && <div className="organisation-branding__controls">
        <ImagePicker locale={locale} label={uploadLabel}
          hint={l('PNG, JPEG or WebP, up to 512 KB.', 'PNG أو JPEG أو WebP، حتى ٥١٢ كيلوبايت.') + ' ' + recommendation}
          disabled={busy} onChoose={file => void change(file)} />
        {preview && <div className="organisation-branding__actions">
          {confirm ? <>
            <button className="small-button" type="button" disabled={busy} onClick={() => void change()}>{l('Confirm removal', 'تأكيد الإزالة')}</button>
            <button className="small-button" type="button" disabled={busy} onClick={() => setConfirm(false)}>{l('Cancel', 'إلغاء')}</button>
          </> : <button className="small-button" type="button" disabled={busy} onClick={() => setConfirm(true)}>
            {isIcon ? l('Remove icon', 'إزالة الأيقونة') : l('Remove logo', 'إزالة الشعار')}</button>}
        </div>}
      </div>}
    </div>
    {error && <p className="tr-error" role="alert">{errors[error]}</p>}
    {notice && <p className="tr-success" role="status">{messages[notice]}</p>}
    {busy && <p className="tr-note" role="status">{isIcon ? l('Saving icon…', 'جارٍ حفظ الأيقونة…') : l('Saving logo…', 'جارٍ حفظ الشعار…')}</p>}
  </>
}
