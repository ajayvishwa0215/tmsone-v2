import { useEffect, useState } from 'react'
import { api } from './api'
import { applicationBrandingPath, applicationIconPath, applicationLogoPath, type ApplicationBranding } from './application-branding'
import { BrandLogoEditor } from './organisation-branding'
import { label, type Locale } from './transport-model'
import { Block } from './transport-ui'

export function ApplicationLogoSettings({ locale, kind = 'logo', onBrandingChange }: {
  locale: Locale
  kind?: 'logo' | 'icon'
  onBrandingChange?: (branding: ApplicationBranding, field: keyof ApplicationBranding) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const isIcon = kind === 'icon'
  const field = isIcon ? 'iconVersion' : 'logoVersion'
  const imagePath = isIcon ? applicationIconPath : applicationLogoPath
  const [version, setVersion] = useState<string | null>()
  const [attempt, setAttempt] = useState(0)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    const request = new AbortController()
    setFailed(false)
    void api<ApplicationBranding>(applicationBrandingPath, { signal: request.signal }).then(branding => {
      if (!request.signal.aborted) setVersion(branding[field] ?? null)
    }).catch(() => {
      if (!request.signal.aborted) setFailed(true)
    })
    return () => request.abort()
  }, [attempt, field])

  const messages = isIcon ? {
    saved: l('App icon saved.', 'تم حفظ أيقونة التطبيق.'),
    removed: l('App icon removed.', 'تمت إزالة أيقونة التطبيق.'),
    permission: l('You do not have permission to change the app icon.', 'ليست لديك صلاحية تغيير أيقونة التطبيق.'),
  } : {
    saved: l('Product logo saved.', 'تم حفظ شعار التطبيق.'),
    removed: l('Product logo removed.', 'تمت إزالة شعار التطبيق.'),
    permission: l('You do not have permission to change the product logo.', 'ليست لديك صلاحية تغيير شعار التطبيق.'),
  }

  return <Block title={isIcon ? l('App icon', 'أيقونة التطبيق') : l('Product logo', 'شعار التطبيق')}
    className={isIcon ? 'settings-app-icon' : 'settings-product-logo'}
    text={isIcon ? l('Shown in the collapsed sidebar and browser tab for all organisations.',
      'تظهر في الشريط الجانبي المطوي وعلامة تبويب المتصفح لجميع المؤسسات.')
      : l('Shown in the sidebar and on the sign-in page for all organisations.',
        'يظهر في الشريط الجانبي وصفحة تسجيل الدخول لجميع المؤسسات.')}>
    {failed ? <div className="tr-actions">
      <p className="tr-error" role="alert">{isIcon ? l('Could not load the app icon setting.', 'تعذّر تحميل إعداد أيقونة التطبيق.')
        : l('Could not load the product logo setting.', 'تعذّر تحميل إعداد شعار التطبيق.')}</p>
      <button className="secondary" type="button" onClick={() => setAttempt(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button>
    </div> : version === undefined ? <p role="status">{isIcon ? l('Loading app icon…', 'جارٍ تحميل أيقونة التطبيق…')
      : l('Loading product logo…', 'جارٍ تحميل شعار التطبيق…')}</p>
      : <BrandLogoEditor locale={locale} canEdit kind={kind} preview={version ? imagePath(version) : null}
        alt={isIcon ? l('tmsOne.ai app icon', 'أيقونة تطبيق tmsOne.ai') : l('tmsOne.ai product logo', 'شعار تطبيق tmsOne.ai')}
        fallback={isIcon ? l('Default app icon', 'أيقونة التطبيق الافتراضية') : l('Default product branding', 'الهوية الافتراضية للتطبيق')}
        recommendation={isIcon ? l('Use a square image. A transparent 128 × 128 px PNG works well.',
          'استخدم صورة مربعة. يُفضّل ملف PNG شفاف بحجم ١٢٨ × ١٢٨ بكسل.')
          : l('A wide image with a transparent background works best.', 'يُفضّل استخدام شعار عريض بخلفية شفافة.')}
        messages={messages}
        save={async (file, signal) => {
          const branding = await api<ApplicationBranding>(applicationBrandingPath + '/' + kind, {
            method: file ? 'PUT' : 'DELETE', body: file, signal,
          })
          if (signal.aborted) return
          setVersion(branding[field])
          onBrandingChange?.(branding, field)
        }} />}
  </Block>
}
