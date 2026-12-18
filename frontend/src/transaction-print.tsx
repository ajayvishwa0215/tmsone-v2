import { useEffect, useState } from 'react'
import { api } from './api'
import type { DocumentKind } from './document-designer-model'
import { EntryDrawer } from './entry-drawer'
import { documentLocale, errorText, label } from './transport-model'
import type { Locale } from './transport-model'
import { SelectField } from './transport-ui'

type PrintTemplateChoice = {
  id: string
  name: string
  nameAr?: string | null
  master: boolean
  tenantDefault?: boolean
}

type PrintTemplates = { templates: PrintTemplateChoice[]; defaultTemplateId: string | null }

export function TransactionPrintButton({ base, type, id, locale, caption, reference, className = 'secondary' }: {
  base: string
  type: DocumentKind
  id: string
  locale: Locale
  caption: string
  reference?: string
  className?: string
}) {
  const [open, setOpen] = useState(false)
  const scope = base.match(/^\/api\/v1\/tenants\/[0-9a-f-]+\/branches\/[0-9a-f-]+(?=\/|$)/i)?.[0]
  if (!scope) return null
  const path = scope + '/digital/transaction-print/' + type + '/' + encodeURIComponent(id)
  return <>
    <button className={className} type="button" aria-haspopup="dialog" onClick={() => setOpen(true)}>{caption}</button>
    {open && <PrintTemplateDialog key={path} path={path} locale={locale} title={caption} reference={reference}
      onClose={() => setOpen(false)} />}
  </>
}

function PrintTemplateDialog({ path, locale, title, reference, onClose }: {
  path: string; locale: Locale; title: string; reference?: string; onClose: () => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [result, setResult] = useState<{ options: PrintTemplates } | { error: string }>()
  const [revision, setRevision] = useState(0)
  const [templateId, setTemplateId] = useState('')
  const [language, setLanguage] = useState(() => documentLocale(locale))
  const [opening, setOpening] = useState(false)
  const [printError, setPrintError] = useState('')

  useEffect(() => {
    const abort = new AbortController()
    api<PrintTemplates>(path + '/templates', { signal: abort.signal }).then(options => {
      if (!abort.signal.aborted) setResult({ options })
    }).catch(reason => {
      if (!abort.signal.aborted) setResult({ error: errorText(reason, locale) })
    })
    return () => abort.abort()
  }, [path, locale, revision])

  const options = result && 'options' in result ? result.options : undefined
  const error = result && 'error' in result ? result.error : undefined
  const templateName = (item: PrintTemplateChoice) => locale === 'ar' ? item.nameAr || item.name : item.name
  const defaultTemplate = options?.templates.find(item => item.id === options.defaultTemplateId)
  const defaultLabel = defaultTemplate
    ? l('Default', 'الافتراضي') + ' · ' + templateName(defaultTemplate)
    : l('Use default layout', 'استخدام التخطيط الافتراضي')
  const masters = options?.templates.filter(item => item.master) ?? []
  const custom = options?.templates.filter(item => !item.master && !item.tenantDefault) ?? []
  const params = new URLSearchParams({ locale: language })
  if (templateId) params.set('templateId', templateId)
  const download = path + '/pdf?' + params
  params.set('inline', 'true')
  const preview = path + '/pdf?' + params
  const previewError = l('The PDF could not be opened. Try again or download it.',
    'تعذّر فتح ملف PDF. حاول مرة أخرى أو نزّل الملف.')

  async function openPreview() {
    if (opening) return
    setPrintError('')
    const windowForPdf = window.open('about:blank', '_blank')
    if (!windowForPdf) {
      setPrintError(l('The browser blocked the preview tab. You can download the PDF instead.',
        'حظر المتصفح علامة تبويب المعاينة. يمكنك تنزيل ملف PDF.'))
      return
    }
    windowForPdf.opener = null
    setOpening(true)
    try {
      const response = await fetch(preview, { credentials: 'same-origin', cache: 'no-store' })
      if (!response.ok || response.headers.get('content-type')?.split(';')[0] !== 'application/pdf') {
        throw new Error(previewError)
      }
      const pdf = await response.blob()
      if (windowForPdf.closed) return
      const url = URL.createObjectURL(pdf)
      windowForPdf.location.replace(url)
      // Allow the browser's PDF viewer to read the complete document before releasing it.
      window.setTimeout(() => URL.revokeObjectURL(url), 60_000)
    } catch {
      windowForPdf.close()
      setPrintError(previewError)
    } finally {
      setOpening(false)
    }
  }

  return <EntryDrawer title={title} description={reference} onClose={onClose}>
    {!result && <p role="status" className="tr-note">{l('Loading print templates…', 'جارٍ تحميل قوالب الطباعة…')}</p>}
    {error && <>
      <p role="alert" className="tr-error">{error}</p>
      <button className="secondary" type="button" onClick={() => { setResult(undefined); setRevision(value => value + 1) }}>
        {l('Retry', 'إعادة المحاولة')}
      </button>
    </>}
    {options && <div className="tr-grid">
      <SelectField title={l('Print template', 'قالب الطباعة')} value={templateId} wide
        onChange={event => setTemplateId(event.target.value)}>
        <option value="">{defaultLabel}</option>
        {masters.length > 0 && <optgroup label={l('Shared master', 'القالب الرئيسي المشترك')}>
          {masters.map(item => <option key={item.id} value={item.id}>{templateName(item)}</option>)}
        </optgroup>}
        {custom.length > 0 && <optgroup label={l('Organisation templates', 'قوالب المؤسسة')}>
          {custom.map(item => <option key={item.id} value={item.id}>{templateName(item)}</option>)}
        </optgroup>}
      </SelectField>
      <SelectField title={l('PDF language', 'لغة ملف PDF')} value={language}
        onChange={event => setLanguage(event.target.value === 'ar' ? 'ar' : 'en')}>
        <option value="en">English</option>
        <option value="ar">العربية</option>
      </SelectField>
    </div>}
    {printError && <p role="alert" className="tr-error">{printError}</p>}
    <div className="entry-actions">
      <button type="button" className="secondary" onClick={onClose}>{l('Close', 'إغلاق')}</button>
      {options && <>
        <a className="secondary" href={download}>{l('Download PDF', 'تنزيل ملف PDF')}</a>
        <button className="primary" type="button" disabled={opening} onClick={() => void openPreview()}>{opening
          ? l('Opening PDF…', 'جارٍ فتح ملف PDF…') : l('Open PDF to print', 'افتح ملف PDF للطباعة')}</button>
      </>}
    </div>
  </EntryDrawer>
}
