import { SelectField, TextArea, TextField } from './transport-ui'
import type { DocumentBodySection, DocumentField, PrintBlock, Translate } from './document-designer-model'
import './document-advanced-elements.css'

export function AdvancedElementProperties({ block, fields, bodySections, l, onChange }: {
  block: PrintBlock
  fields: DocumentField[]
  bodySections: DocumentBodySection[]
  l: Translate
  onChange: (changes: Partial<PrintBlock>) => void
}) {
  if (block.kind === 'LINE') return null
  if (block.kind === 'TABLE') return <RelatedTableProperties block={block}
    sections={bodySections.filter(section => section.kind === 'TABLE')} l={l} onChange={onChange} />

  return <div className="dd-fields">
    {block.kind === 'LINK' && <TextField title={l('Web address', 'عنوان الويب')} type="url" dir="ltr" wide
      placeholder="https://" value={block.linkUrl ?? ''} maxLength={1000}
      onChange={event => onChange({ linkUrl: event.target.value })} />}
    {block.kind === 'SIGNATURE' && <SelectField title={l('Signer name field', 'حقل اسم الموقّع')} wide
      value={block.field ?? ''} onChange={event => onChange({ field: event.target.value || undefined })}>
      <option value="">{l('Blank signature line', 'سطر توقيع فارغ')}</option>
      {fields.filter(field => field.type === 'TEXT')
        .map(field => <option key={field.key} value={field.key}>{l(field.en, field.ar)}</option>)}
    </SelectField>}
    {block.kind === 'BOX' ? <>
      <TextArea title={l('English text', 'النص الإنجليزي')} value={block.textEn ?? ''} maxLength={1200}
        onChange={event => onChange({ textEn: event.target.value })} dir="ltr" rows={3} />
      <TextArea title={l('Arabic text', 'النص العربي')} value={block.textAr ?? ''} maxLength={1200}
        onChange={event => onChange({ textAr: event.target.value })} dir="rtl" rows={3} />
    </> : <>
      <TextField title={l('English label', 'التسمية الإنجليزية')} value={block.textEn ?? ''} maxLength={180}
        onChange={event => onChange({ textEn: event.target.value })} dir="ltr" />
      <TextField title={l('Arabic label', 'التسمية العربية')} value={block.textAr ?? ''} maxLength={180}
        onChange={event => onChange({ textAr: event.target.value })} dir="rtl" />
    </>}
  </div>
}

function RelatedTableProperties({ block, sections, l, onChange }: {
  block: PrintBlock
  sections: DocumentBodySection[]
  l: Translate
  onChange: (changes: Partial<PrintBlock>) => void
}) {
  const section = sections.find(item => item.key === block.tableSection)
  const defaults = section?.fields.filter(item => item.defaultVisible !== false).map(item => item.key) ?? []
  const shown = (block.tableFields ?? defaults).filter(key => section?.fields.some(item => item.key === key))
  const available = section?.fields.filter(item => !shown.includes(item.key)) ?? []

  function move(index: number, step: number) {
    const target = index + step
    if (target < 0 || target >= shown.length) return
    const reordered = [...shown]
    const [item] = reordered.splice(index, 1)
    reordered.splice(target, 0, item)
    onChange({ tableFields: reordered })
  }

  return <div className="da-table-options">
    <SelectField title={l('Records to include', 'السجلات المطلوب تضمينها')} value={section?.key ?? ''}
      onChange={event => onChange({ tableSection: event.target.value || undefined, tableFields: undefined })}>
      <option value="">{l('Choose related records', 'اختر السجلات المرتبطة')}</option>
      {sections.map(item => <option key={item.key} value={item.key}>{l(item.en, item.ar)}</option>)}
    </SelectField>
    {!sections.length && <p className="dd-help">{l('This document type has no related tables.', 'لا توجد جداول مرتبطة لهذا المستند.')}</p>}
    {section && <div className="dd-fields">
      <TextField title={l('English table title', 'عنوان الجدول بالإنجليزية')} value={block.textEn ?? ''} placeholder={section.en}
        dir="ltr" maxLength={180} onChange={event => onChange({ textEn: event.target.value })} />
      <TextField title={l('Arabic table title', 'عنوان الجدول بالعربية')} value={block.textAr ?? ''} placeholder={section.ar}
        dir="rtl" maxLength={180} onChange={event => onChange({ textAr: event.target.value })} />
    </div>}
    {section && <details className="da-columns" key={section.key}>
      <summary>{l('Print columns', 'أعمدة الطباعة')}</summary>
      <ol>
        {shown.map((key, index) => {
          const field = section.fields.find(item => item.key === key)
          const title = field ? l(field.en, field.ar) : key
          return <li key={key}>
            <span>{title}</span>
            <div className="tr-actions">
              <button type="button" className="small-button" disabled={index === 0}
                aria-label={l(`Move ${title} up`, `انقل ${title} لأعلى`)} onClick={() => move(index, -1)}>↑</button>
              <button type="button" className="small-button" disabled={index === shown.length - 1}
                aria-label={l(`Move ${title} down`, `انقل ${title} لأسفل`)} onClick={() => move(index, 1)}>↓</button>
              <button type="button" className="small-button" disabled={shown.length < 2}
                aria-label={l(`Hide ${title}`, `أخفِ ${title}`)} onClick={() => onChange({ tableFields: shown.filter(item => item !== key) })}>×</button>
            </div>
          </li>
        })}
      </ol>
      {available.length > 0 && <SelectField title={l('Add a column', 'أضف عموداً')} value=""
        onChange={event => {
          if (event.target.value) onChange({ tableFields: [...shown, event.target.value] })
        }}>
        <option value="">{l('Select a column', 'اختر عموداً')}</option>
        {available.map(item => <option key={item.key} value={item.key}>{l(item.en, item.ar)}</option>)}
      </SelectField>}
      <button type="button" className="small-button" disabled={block.tableFields == null}
        onClick={() => onChange({ tableFields: undefined })}>{l('Restore default columns', 'استعادة الأعمدة الافتراضية')}</button>
    </details>}
  </div>
}
