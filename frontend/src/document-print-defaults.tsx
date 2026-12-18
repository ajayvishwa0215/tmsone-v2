import { useState } from 'react'
import { api } from './api'
import { EntryDrawer } from './entry-drawer'
import type { DesignerContext, DocumentKind, PrintDefaults, Template } from './document-designer-model'
import { body, errorText, label } from './transport-model'
import type { Locale } from './transport-model'
import { SelectField } from './transport-ui'

export function DocumentPrintDefaults({ base, context, locale, initialType, templateName, onClose, onSave }: {
  base: string; context: DesignerContext; locale: Locale; initialType?: DocumentKind
  templateName: (template: Template) => string; onClose: () => void; onSave: (defaults: PrintDefaults) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [type, setType] = useState(initialType ?? context.types[0]?.type)
  const [pendingId, setPendingId] = useState<string>()
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const [error, setError] = useState('')
  const savedId = type ? context.printDefaults?.[type] ?? '' : ''
  const choice = pendingId ?? savedId
  const eligible = context.templates.filter(item => item.type === type && !!item.publishedVersion && !item.customerId)
  const masters = eligible.filter(item => item.master)
  const local = eligible.filter(item => !item.master)
    .sort((a,b) => templateName(a).localeCompare(templateName(b), locale))

  async function save() {
    if (!type || busy || choice === savedId) return
    setBusy(true)
    setNotice('')
    setError('')
    try {
      const defaults = await api<PrintDefaults>(base + '/print-defaults/' + type, body('PUT', { templateId: choice || null }))
      onSave(defaults)
      setPendingId(undefined)
      setNotice(choice
        ? l('Organisation print default saved.', 'تم حفظ قالب الطباعة الافتراضي للمؤسسة.')
        : l('Organisation print default cleared.', 'تمت إزالة قالب الطباعة الافتراضي للمؤسسة.'))
    } catch (reason) {
      setError(errorText(reason, locale))
    } finally {
      setBusy(false)
    }
  }

  return <EntryDrawer title={l('Organisation print defaults', 'قوالب الطباعة الافتراضية للمؤسسة')}
    description={l('Choose a default template for each document type. The default applies to every branch in this organisation.',
      'اختر قالباً افتراضياً لكل نوع مستند. ينطبق القالب الافتراضي على جميع فروع هذه المؤسسة.')}
    busy={busy} onClose={onClose}>
    <form className="dd-print-defaults" onSubmit={event => { event.preventDefault(); void save() }}>
      <div className="dd-fields">
        <SelectField title={l('Document type', 'نوع المستند')} value={type ?? ''} disabled={busy}
          onChange={event => {
            setType(event.target.value as DocumentKind)
            setPendingId(undefined)
            setNotice('')
            setError('')
          }}>
          {context.types.map(item => <option key={item.type} value={item.type}>{l(item.en, item.ar)}</option>)}
        </SelectField>
        <SelectField title={l('Default print template', 'قالب الطباعة الافتراضي')} value={choice} disabled={busy || !type}
          onChange={event => {
            setPendingId(event.target.value)
            setNotice('')
            setError('')
          }}>
          <option value="">{l('Use existing branch and customer print rules', 'استخدام قواعد الطباعة الحالية للفرع والعميل')}</option>
          {savedId && !eligible.some(item => item.id === savedId) && <option value={savedId}>
            {type && context.printDefaultNames?.[type] || l('Organisation template', 'قالب المؤسسة')}
          </option>}
          {!!masters.length && <optgroup label={l('Shared master', 'القالب الرئيسي المشترك')}>
            {masters.map(item => <option key={item.id} value={item.id}>{templateName(item)}</option>)}
          </optgroup>}
          {!!local.length && <optgroup label={l('Published templates in this branch', 'القوالب المنشورة في هذا الفرع')}>
            {local.map(item => <option key={item.id} value={item.id}>{templateName(item)}</option>)}
          </optgroup>}
        </SelectField>
      </div>
      {local.some(item => item.id === choice) && <p className="dd-help">{l(
        'Selecting a branch template shares its published layout, including text and logos, with all branches.',
        'يؤدي اختيار قالب فرع إلى مشاركة تخطيطه المنشور، بما في ذلك النصوص والشعارات، مع جميع الفروع.')}</p>}
      {notice && <p className="tr-success" role="status">{notice}</p>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="tr-actions entry-actions">
        <button type="button" className="secondary" disabled={busy} onClick={onClose}>{l('Close', 'إغلاق')}</button>
        <button type="submit" className="primary" disabled={!type || busy || choice === savedId}>
          {busy ? l('Saving…', 'جارٍ الحفظ…') : l('Save default', 'حفظ القالب الافتراضي')}
        </button>
      </div>
    </form>
  </EntryDrawer>
}
