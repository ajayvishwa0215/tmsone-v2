import { useState } from 'react'
import type { DragEvent } from 'react'
import { TextField } from './transport-ui'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import type {
  DocumentBodyField, DocumentBodyFieldLayout, DocumentBodySection, DocumentBodySectionLayout, Translate,
} from './document-designer-model'
import type { PrintSample, PrintSampleSection, PrintSampleSupplement } from './document-print-sample'
import './document-body-editor.css'

const bodyFieldDrag = 'application/x-tmsone-body-field'

type BodyFieldKey = { section: string; field: string }
type Target = { slot: number } | { row: number; column: 1 | 2 }
type PlacedField = DocumentBodyFieldLayout & { row: number; column: 1 | 2 }

function visibleFields(section: DocumentBodySection, layout?: DocumentBodySectionLayout) {
  if (!layout) return section.fields.filter(field => field.required || field.defaultVisible !== false)
    .map<DocumentBodyFieldLayout>(field => ({ key: field.key }))
  return layout.fields
}

function gridFields(fields: DocumentBodyFieldLayout[]): PlacedField[] {
  return fields.map((field, index) => ({ ...field, row: field.row ?? Math.floor(index / 2) + 1,
    column: field.column ?? (index % 2 === 0 ? 1 : 2) }))
}

function gridPosition(row: number, column: number) { return (row - 1) * 2 + column - 1 }

function placeField(fields: DocumentBodyFieldLayout[], key: string, target: Target): DocumentBodyFieldLayout[] {
  if ('slot' in target) {
    const index = fields.findIndex(field => field.key === key)
    const next = fields.filter(field => field.key !== key)
    const slot = Math.max(0, Math.min(next.length, target.slot - (index >= 0 && index < target.slot ? 1 : 0)))
    if (index === slot) return fields
    next.splice(slot, 0, fields[index] ?? { key })
    return next
  }
  const next = gridFields(fields)
  const current = next.find(field => field.key === key)
  if (current?.row === target.row && current.column === target.column) return fields
  const other = next.find(field => field.row === target.row && field.column === target.column)
  if (other && current) {
    const { row, column } = current
    Object.assign(other, { row, column })
  } else if (other) {
    // Adding a field to an occupied cell keeps the old field in the first free cell.
    const occupied = new Set(next.map(field => gridPosition(field.row, field.column)))
    let free = 0
    while (occupied.has(free)) free++
    other.row = Math.floor(free / 2) + 1
    other.column = free % 2 === 0 ? 1 : 2
  }
  if (current) Object.assign(current, target)
  else next.push({ key, ...target })
  return next.sort((a, b) => gridPosition(a.row, a.column) - gridPosition(b.row, b.column))
}

export function useDocumentBody(sections: DocumentBodySection[], values: DocumentBodySectionLayout[] | null | undefined,
    onChange: (section: string, fields?: DocumentBodyFieldLayout[]) => void) {
  const [sectionKey, setSectionKey] = useState('')
  const [selected, setSelected] = useState<BodyFieldKey>()
  const [moving, setMoving] = useState<BodyFieldKey>()
  const [over, setOver] = useState('')
  const active = sections.find(section => section.key === sectionKey) ?? sections[0]
  const layoutFor = (key: string) => values?.find(item => item.key === key)
  const fieldsFor = (section: DocumentBodySection) => visibleFields(section, layoutFor(section.key))

  function cancelMove() {
    setMoving(undefined)
    setOver('')
  }

  function open(section: string, field?: string) {
    setSectionKey(section)
    setSelected(field ? { section, field } : undefined)
    cancelMove()
  }

  function stage(section: string, field: string) {
    open(section, field)
    setMoving({ section, field })
  }

  function begin(event: DragEvent, section: string, field: string, alreadyPlaced: boolean) {
    event.dataTransfer.setData(bodyFieldDrag, field)
    event.dataTransfer.effectAllowed = alreadyPlaced ? 'move' : 'copy'
    stage(section, field)
  }

  function place(section: DocumentBodySection, field: string, target: Target) {
    if (!section.fields.some(item => item.key === field)) return
    const fields = fieldsFor(section)
    const next = placeField(fields, field, target)
    if (fields !== next) onChange(section.key, next)
    open(section.key, field)
  }

  function dropTarget(section: DocumentBodySection, id: string, findTarget: (event: DragEvent) => Target) {
    return {
      onDragOver(event: DragEvent) {
        if (moving?.section !== section.key || !event.dataTransfer.types.includes(bodyFieldDrag)) return
        event.preventDefault()
        event.dataTransfer.dropEffect = fieldsFor(section).some(field => field.key === moving.field) ? 'move' : 'copy'
        setOver(id)
      },
      onDragLeave(event: DragEvent) {
        if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) {
          setOver(current => current === id ? '' : current)
        }
      },
      onDrop(event: DragEvent) {
        if (moving?.section !== section.key || !event.dataTransfer.types.includes(bodyFieldDrag)) return
        event.preventDefault()
        if (event.dataTransfer.getData(bodyFieldDrag) === moving.field) place(section, moving.field, findTarget(event))
        cancelMove()
      },
    }
  }

  function reset(section: DocumentBodySection) {
    onChange(section.key, undefined)
    open(section.key)
  }

  function hide(section: DocumentBodySection, field: DocumentBodyField) {
    if (field.required) return
    onChange(section.key, fieldsFor(section).filter(item => item.key !== field.key))
    open(section.key)
  }

  function label(section: DocumentBodySection, field: DocumentBodyField, language: 'textEn' | 'textAr', text: string) {
    if (field.required) return
    onChange(section.key, fieldsFor(section).map(item => item.key === field.key ? { ...item, [language]: text || undefined } : item))
  }

  return { active, fieldsFor, layoutFor, selected, moving, over, open, cancelMove, stage, begin, place, dropTarget, reset, hide, label }
}

type Editor = ReturnType<typeof useDocumentBody>

export function DocumentBodyPalette({ sections, editor, l }: {
  sections: DocumentBodySection[]; editor: Editor; l: Translate
}) {
  const section = editor.active
  if (!section) return null
  const placed = editor.fieldsFor(section)
  const available = section.fields.filter(field => !placed.some(item => item.key === field.key))
  return <div className="db-palette">
    <label className="db-section-select">
      <span>{l('Body section', 'قسم المحتوى')}</span>
      <select className="field" value={section.key} onChange={event => editor.open(event.target.value)}>
        {sections.map(item => <option key={item.key} value={item.key}>{l(item.en, item.ar)}</option>)}
      </select>
    </label>
    <div className="dc-palette-list" aria-label={l('Available body fields', 'حقول المحتوى المتاحة')}>
      {available.map(field => <button key={field.key} type="button" className="dc-palette-item" draggable
        data-body-available={field.key} aria-label={l('Add ' + field.en, 'إضافة ' + field.ar)}
        aria-pressed={editor.moving?.field === field.key}
        onDragStart={event => editor.begin(event, section.key, field.key, false)} onDragEnd={editor.cancelMove}
        onClick={() => editor.stage(section.key, field.key)}>
        <span aria-hidden="true">⠿</span>{l(field.en, field.ar)}<span aria-hidden="true" className="db-add">＋</span>
      </button>)}
      {!available.length && <p className="dd-help">{l('All fields are on the page.', 'جميع الحقول على الصفحة.')}</p>}
    </div>
    <button type="button" className="small-button" disabled={!editor.layoutFor(section.key)} onClick={() => editor.reset(section)}>
      {l('Restore section defaults', 'استعادة إعدادات القسم الافتراضية')}
    </button>
  </div>
}

export function DocumentBodyProperties({ editor, locale, l }: { editor: Editor; locale: Locale; l: Translate }) {
  const section = editor.active
  if (!section) return null
  const fields = editor.fieldsFor(section)
  const index = fields.findIndex(item => item.key === editor.selected?.field)
  const item = fields[index]
  const field = section.fields.find(entry => entry.key === item?.key)
  if (!field || !item) return null
  const table = section.kind === 'TABLE'
  const title = fieldTitle(field, item, locale)
  const position = gridFields(fields)[index]
  const selectedPosition = table ? index : gridPosition(position.row, position.column)
  const max = table ? fields.length - 1 : (section.fields.length + 2) * 2 - 1
  function move(delta: number) {
    const next = selectedPosition + delta
    if (table) editor.place(section!, field!.key, { slot: next + (delta > 0 ? 1 : 0) })
    else editor.place(section!, field!.key, { row: Math.floor(next / 2) + 1, column: next % 2 === 0 ? 1 : 2 })
  }
  return <aside className="dd-properties dc-inspector" aria-label={l('Field properties', 'خصائص الحقل')}>
    <div className="dc-inspector-heading">
      <div><h3>{title}</h3><p>{l(section.en, section.ar)}{field.required && ' · ' + l('Required', 'مطلوب')}</p></div>
      <button type="button" className="small-button" aria-label={l('Close properties', 'إغلاق الخصائص')}
        onClick={() => editor.open(section.key)}>×</button>
    </div>
    <div className="dc-inspector-actions">
      <button type="button" className="small-button" onClick={() => editor.stage(section.key, field.key)}>
        {l('Move field', 'نقل الحقل')}
      </button>
      <button type="button" className="small-button" disabled={selectedPosition === 0} onClick={() => move(-1)}
        aria-label={l('Move ' + field.en + ' earlier', 'نقل ' + field.ar + ' إلى موضع سابق')}>{locale === 'ar' ? '→' : '←'}</button>
      <button type="button" className="small-button" disabled={selectedPosition >= max} onClick={() => move(1)}
        aria-label={l('Move ' + field.en + ' later', 'نقل ' + field.ar + ' إلى موضع لاحق')}>{locale === 'ar' ? '←' : '→'}</button>
      {!field.required && <button type="button" className="small-button" onClick={() => editor.hide(section, field)}>
        {l('Hide field', 'إخفاء الحقل')}
      </button>}
    </div>
    {!field.required && <div className="dc-inspector-body db-field-labels">
      <TextField title={l('English label', 'التسمية الإنجليزية')} value={item.textEn ?? ''} placeholder={field.en}
        dir="ltr" maxLength={180} onChange={event => editor.label(section, field, 'textEn', event.target.value)} />
      <TextField title={l('Arabic label', 'التسمية العربية')} value={item.textAr ?? ''} placeholder={field.ar}
        dir="rtl" maxLength={180} onChange={event => editor.label(section, field, 'textAr', event.target.value)} />
    </div>}
  </aside>
}

function fieldTitle(field: DocumentBodyField, item: DocumentBodyFieldLayout, locale: Locale) {
  return (locale === 'ar' ? item.textAr : item.textEn)?.trim() || label(locale, field.en, field.ar)
}

export function DocumentBodyOnPage({ sections, sample, editor, editing, activate, locale, l }: {
  sections: DocumentBodySection[]; sample?: PrintSample; editor: Editor; editing: boolean; activate: () => void; locale: Locale; l: Translate
}) {
  const supplements = sample?.supplements ?? []
  return <div className="db-printed-body">
    <PrintSupplements parts={supplements.filter(part => !part.afterSection)} />
    {sections.map(section => {
      const sectionSample = sample?.bodySections.find(item => item.key === section.key)
      const show = !sample?.reference || sectionSample || editing && editor.active?.key === section.key
      return <div key={section.key} hidden={!show}>
        {!sectionSample && sample?.reference && show && <p className="db-pdf-muted">
          {l('This section is empty in the selected sample.', 'هذا القسم فارغ في العينة المحددة.')}
        </p>}
        {show && <BodySection section={section} sample={sectionSample} editor={editor} activate={activate} locale={locale} l={l} />}
        <PrintSupplements parts={supplements.filter(part => part.afterSection === section.key)} />
      </div>
    })}
  </div>
}

function PrintSupplements({ parts }: { parts: PrintSampleSupplement[] }) {
  return parts.map((part, index) => <section key={index} className="db-print-section">
    {part.heading && <h4>{part.heading}</h4>}
    {part.text && <p className="db-printed-note"><bdi>{part.text}</bdi></p>}
    {part.facts?.length ? <table className="db-printed-facts db-static-facts"><tbody>
      {Array.from({ length: Math.ceil(part.facts.length / 2) }, (_, row) => <tr key={row}>
        {[part.facts?.[row * 2], part.facts?.[row * 2 + 1]].map((fact, column) => <td key={column}>
          {fact && <><strong>{fact.label}</strong><span><bdi>{fact.value}</bdi></span></>}
        </td>)}
      </tr>)}
    </tbody></table> : null}
  </section>)
}

function BodySection({ section, sample, editor, activate, locale, l }: {
  section: DocumentBodySection; sample?: PrintSampleSection; editor: Editor; activate: () => void; locale: Locale; l: Translate
}) {
  const fields = editor.fieldsFor(section)
  const byKey = new Map(section.fields.map(field => [field.key, field]))
  const moving = editor.moving?.section === section.key ? editor.moving.field : undefined
  const table = section.kind === 'TABLE'
  const rows = sample?.records ?? []
  const positioned = gridFields(fields)
  const count = Math.max(0, ...positioned.map(field => field.row))
  const displayed = Math.min(section.fields.length + 2, count + (moving ? 1 : 0))

  function mark(item: DocumentBodyFieldLayout, target: Target) {
    if (moving) editor.place(section, moving, target)
    else {
      activate()
      editor.open(section.key, item.key)
    }
  }

  function fieldButton(item: DocumentBodyFieldLayout, target: Target, value?: string) {
    const field = byKey.get(item.key)
    if (!field) return null
    const selected = editor.selected?.section === section.key && editor.selected.field === item.key
    return <button type="button" draggable className="db-print-field" aria-pressed={selected} data-body-visible={item.key}
      aria-label={fieldTitle(field, item, locale)} onClick={() => mark(item, target)}
      onDragStart={event => {
        activate()
        editor.begin(event, section.key, item.key, true)
      }} onDragEnd={editor.cancelMove}>
      <strong>{fieldTitle(field, item, locale)}</strong>
      {value !== undefined && <span><bdi>{value}</bdi></span>}
    </button>
  }

  function emptyButton(target: Target, label: string) {
    return <button type="button" className="db-drop-slot" aria-label={label} title={label} onClick={() => {
      if (moving) editor.place(section, moving, target)
    }}>＋</button>
  }

  if (table) {
    // Mirror the PDF renderer's printed column groups.
    const grouped = fields.length > 9
    const groupSize = grouped ? 8 : Math.max(1, fields.length)
    const groups = Array.from({ length: Math.max(1, Math.ceil(fields.length / groupSize)) }, (_, index) =>
      fields.slice(index * groupSize, (index + 1) * groupSize))
    return <section aria-label={l(section.en, section.ar)} className="db-print-section">
      <h4>{l(section.en, section.ar)}</h4>
      {groups.map((group, groupIndex) => <div key={groupIndex} className="db-print-table">
        {grouped && <h4>{l('Columns ', 'الأعمدة ')}{groupIndex * groupSize + 1}–{groupIndex * groupSize + group.length}</h4>}
        <table className="db-printed-table">
          <thead><tr>
            {grouped && <th className="db-row-number" scope="col">#</th>}
            {group.map((item, offset) => {
              const slot = groupIndex * groupSize + offset
              const id = section.key + '-' + slot
              return <th key={item.key} scope="col" data-body-over={editor.over === id}
                {...editor.dropTarget(section, id, event => {
                  const bounds = event.currentTarget.getBoundingClientRect()
                  const before = (event.clientX < bounds.left + bounds.width / 2) !== (locale === 'ar')
                  return { slot: slot + (before ? 0 : 1) }
                })}>
                {fieldButton(item, { slot })}
              </th>
            })}
            {moving && groupIndex === groups.length - 1 && <th scope="col" className="db-drop-end" data-body-over={editor.over === section.key + '-end'}
              {...editor.dropTarget(section, section.key + '-end', () => ({ slot: fields.length }))}>
              {emptyButton({ slot: fields.length }, l('Place as last column', 'ضعه في العمود الأخير'))}
            </th>}
          </tr></thead>
          <tbody>{rows.map((row, number) => <tr key={number}>
            {grouped && <td>{number + 1}</td>}
            {group.map(item => <td key={item.key}><bdi>{row[item.key] ?? '–'}</bdi></td>)}
          </tr>)}</tbody>
        </table>
      </div>)}
      {!rows.length && <p className="db-pdf-muted">{l('No records.', 'لا توجد سجلات.')}</p>}
      {(sample?.totalRows ?? 0) > rows.length && <p className="db-pdf-muted">{l('More rows in the PDF.', 'تظهر الصفوف الإضافية في ملف PDF.')}</p>}
    </section>
  }

  return <section aria-label={l(section.en, section.ar)} className="db-print-section">
    {displayed > 0 && <table className="db-printed-facts"><tbody>
      {Array.from({ length: displayed }, (_, index) => {
        const row = index + 1
        return <tr key={row}>{([1, 2] as const).map(column => {
          const item = positioned.find(field => field.row === row && field.column === column)
          const target = { row, column }
          const id = [section.key, row, column].join('-')
          return <td key={column} data-body-row={row} data-body-column={column} data-body-over={editor.over === id}
            {...editor.dropTarget(section, id, () => target)}>
            {item ? fieldButton(item, target, sample?.details?.[item.key] ?? '–')
              : moving ? emptyButton(target, l('Place in row ' + row + ', column ' + column, 'ضع في الصف ' + row + '، العمود ' + column)) : null}
          </td>
        })}</tr>
      })}
    </tbody></table>}
    {!displayed && <p className="db-pdf-muted">{l('Add a field to show this section.', 'أضف حقلاً لإظهار هذا القسم.')}</p>}
  </section>
}

