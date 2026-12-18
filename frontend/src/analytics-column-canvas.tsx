import { useContext, useId, useState } from 'react'
import type { DragEvent } from 'react'
import { GridLayoutEnabled } from './grid-column-layout'
import { TextField } from './transport-ui'
import { formattedNumber } from './transport-model'
import type { Locale } from './transport-model'

export type ReportColumn = { key: string; title: string; titleAr: string; kind: 'DATE' | 'TIME' | 'NUMBER' | 'MONEY' | 'TEXT' }

type Preview = { columns: ReportColumn[]; rows: (string | null)[][] }
type Translate = (en: string, ar: string) => string
const columnDragType = 'application/x-tmsone-report-column'
const nameOf = (column: ReportColumn, locale: Locale) => locale === 'ar' ? column.titleAr : column.title
const kindNames: Record<ReportColumn['kind'], [string, string]> = {
  DATE: ['Date','تاريخ'], TIME: ['Date and time','تاريخ ووقت'], NUMBER: ['Number','رقم'], MONEY: ['Amount','مبلغ'], TEXT: ['Text','نص'],
}

export function AnalyticsColumnCanvas({ fields, columns, groupBy, preview, locale, l, disabled: busy, formatCell, onChange }: {
  fields: ReportColumn[]; columns: string[]; groupBy?: string; preview?: Preview; locale: Locale; l: Translate; disabled: boolean
  formatCell: (value: string | null, column: ReportColumn) => string; onChange: (columns: string[]) => void
}) {
  const editable = useContext(GridLayoutEnabled)
  const disabled = busy || !editable
  const titleId = useId()
  const descriptionId = useId()
  const [query, setQuery] = useState('')
  const [dragged, setDragged] = useState<string>()
  const [target, setTarget] = useState<number>()
  const [notice, setNotice] = useState('')
  const indexed = new Map(fields.map(column => [column.key, column]))
  const permitted = columns.filter(key => indexed.has(key))
  const selectedKeys = groupBy ? [groupBy, ...permitted.filter(key => key !== groupBy)] : permitted
  const available = fields.filter(column => !selectedKeys.includes(column.key))
  const matching = available.filter(column =>
    [column.title, column.titleAr].some(name => name.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase())))
  const previewIndex = new Map(preview?.columns.map((column, index) => [column.key, index]))
  const previewRows = preview?.rows.slice(0, 3) ?? []
  const firstMovable = groupBy ? 1 : 0

  function clearDrag() {
    setDragged(undefined)
    setTarget(undefined)
  }

  function place(key: string, slot: number) {
    if (disabled || !indexed.has(key) || key === groupBy) return
    const previous = selectedKeys.indexOf(key)
    const moved = [...selectedKeys.filter(value => value !== key)]
    const position = Math.max(firstMovable, Math.min(moved.length, slot - (previous !== -1 && previous < slot ? 1 : 0)))
    if (previous === position) return
    moved.splice(position, 0, key)
    onChange(moved)
    const name = nameOf(indexed.get(key)!, locale)
    setNotice(l(`${name} is column ${formattedNumber(position + 1, locale)}.`, `الحقل ${name} في العمود ${formattedNumber(position + 1, locale)}.`))
  }

  function remove(column: ReportColumn) {
    if (disabled) return
    onChange(selectedKeys.filter(key => key !== column.key))
    setNotice(l(`${nameOf(column,locale)} removed from the layout.`, `أزيل الحقل ${nameOf(column,locale)} من التخطيط.`))
  }

  function startDrag(event: DragEvent<HTMLElement>, key: string) {
    if (disabled || key === groupBy) {
      event.preventDefault()
      return
    }
    event.dataTransfer.setData(columnDragType, key)
    event.dataTransfer.effectAllowed = 'copyMove'
    setDragged(key)
  }

  function acceptsDrag(event: DragEvent<HTMLElement>) {
    return !disabled && (dragged || event.dataTransfer.types.includes(columnDragType))
  }

  function showDrop(event: DragEvent<HTMLElement>, slot: number) {
    if (!acceptsDrag(event)) return
    event.preventDefault()
    event.dataTransfer.dropEffect = dragged && selectedKeys.includes(dragged) ? 'move' : 'copy'
    setTarget(Math.max(slot, firstMovable))
  }

  function drop(event: DragEvent<HTMLElement>, slot: number) {
    if (!acceptsDrag(event)) return
    event.preventDefault()
    const key = event.dataTransfer.getData(columnDragType) || dragged
    if (key) place(key, slot)
    clearDrag()
  }

  function headerSlot(event: DragEvent<HTMLElement>, index: number) {
    const bounds = event.currentTarget.getBoundingClientRect()
    const before = event.clientX < bounds.left + bounds.width / 2
    return index + (before !== (locale === 'ar') ? 0 : 1)
  }

  return <section className="analytics-column-designer tr-wide" aria-labelledby={titleId} aria-describedby={descriptionId}>
    <div className="analytics-column-designer-heading">
      <h3 id={titleId}>{l('Report layout', 'تخطيط التقرير')}</h3>
      <p id={descriptionId}>{editable
        ? l('Drag a field onto the table, or use the add and move buttons. The column order is used in print and exports.',
          'اسحب حقلاً إلى الجدول أو استخدم أزرار الإضافة والتحريك. يُستخدم ترتيب الأعمدة في الطباعة والتصدير.')
        : l('Enable column customization in Feature Flags to edit this layout.',
          'فعّل تخصيص الأعمدة في مفاتيح الميزات لتعديل هذا التخطيط.')}</p>
    </div>
    <div className={editable ? 'analytics-column-layout' : undefined}>
      {editable && <div className="analytics-column-palette">
        <h4>{l('Available fields', 'الحقول المتاحة')}</h4>
        {(available.length > 4 || query !== '') && <TextField title={l('Find a field', 'ابحث عن حقل')} type="search" value={query} disabled={disabled}
          onChange={event => setQuery(event.target.value)} />}
        {matching.length > 0 ? <ul>
          {matching.map(column => <li key={column.key}>
            <button type="button" data-field-key={column.key} draggable={!disabled} disabled={disabled}
              onDragStart={event => startDrag(event,column.key)} onDragEnd={clearDrag}
              onClick={() => place(column.key, selectedKeys.length)}
              aria-label={l(`Add ${nameOf(column,locale)}`, `أضف ${nameOf(column,locale)}`)}>
              <span>{nameOf(column,locale)}<small>{l(...kindNames[column.kind])}</small></span><span aria-hidden="true">＋</span>
            </button>
          </li>)}
        </ul> : <p>{available.length ? l('No matching fields.', 'لا توجد حقول مطابقة.')
          : l('All available fields are on the layout. Removed fields appear here.', 'كل الحقول المتاحة في التخطيط. تظهر الحقول المحذوفة هنا.')}</p>}
      </div>}
      <div className="analytics-column-preview">
        <div className="analytics-column-preview-heading">
          <h4>{l('Table preview', 'معاينة الجدول')}</h4>
          {groupBy && <span>{l('Grouping column stays first', 'يبقى عمود التجميع أولاً')}</span>}
        </div>
        <div className="analytics-column-canvas" tabIndex={0} role="region" aria-label={l('Report table canvas', 'مساحة تخطيط جدول التقرير')}
          onDragLeave={event => {
            if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) setTarget(undefined)
          }}>
          <table>
            <thead><tr>
              {selectedKeys.map((key,index) => {
                const column = indexed.get(key)!
                const name = nameOf(preview?.columns[previewIndex.get(key) ?? -1] ?? column,locale)
                const pinned = key === groupBy
                return <th key={key} scope="col" data-field-key={key} data-insertion={!editable ? undefined : target === index ? 'before' : target === index + 1 ? 'after' : undefined}
                  onDragOver={event => showDrop(event, headerSlot(event,index))} onDrop={event => drop(event, headerSlot(event,index))}>
                  <span className="analytics-column-title" draggable={!pinned && !disabled} data-pinned={pinned}
                    onDragStart={event => startDrag(event,key)} onDragEnd={clearDrag}>
                    {(pinned || editable) && <span aria-hidden="true">{pinned ? '◆' : '⠿'}</span>}{name}
                  </span>
                  {editable && !pinned && <div className="analytics-column-actions">
                    <button type="button" disabled={disabled || index <= firstMovable} onClick={() => place(key,index - 1)}
                      aria-label={l(`Move ${name} earlier`, `حرّك ${name} إلى موضع سابق`)} title={l('Move earlier', 'تحريك إلى موضع سابق')}>{locale === 'ar' ? '→' : '←'}</button>
                    <button type="button" disabled={disabled || index === selectedKeys.length - 1} onClick={() => place(key,index + 2)}
                      aria-label={l(`Move ${name} later`, `حرّك ${name} إلى موضع لاحق`)} title={l('Move later', 'تحريك إلى موضع لاحق')}>{locale === 'ar' ? '←' : '→'}</button>
                    <button type="button" disabled={disabled || selectedKeys.length <= 1} onClick={() => remove(column)}
                      aria-label={l(`Remove ${name}`, `أزل ${name}`)} title={l('Remove field', 'إزالة الحقل')}>×</button>
                  </div>}
                </th>
              })}
              {editable && dragged && <th className="analytics-column-tail" scope="col" data-active={target === selectedKeys.length}
                onDragOver={event => showDrop(event, selectedKeys.length)} onDrop={event => drop(event, selectedKeys.length)}>
                {l('Drop at end', 'أفلت في النهاية')}
              </th>}
            </tr></thead>
            <tbody>{(previewRows.length ? previewRows : [[],[]]).map((row,index) => <tr key={index}>
              {selectedKeys.map(key => {
                const valueIndex = previewIndex.get(key)
                return <td key={key}>{previewRows.length && valueIndex != null
                  ? formatCell(row[valueIndex], indexed.get(key)!)
                  : <span className="analytics-preview-placeholder" aria-hidden="true" />}</td>
              })}
              {editable && dragged && <td />}
            </tr>)}</tbody>
          </table>
        </div>
        <p className="analytics-column-footnote">{previewRows.length
          ? l('Rows from the last run for these filters. Rerun to populate newly added fields.', 'صفوف من آخر تشغيل بهذه المرشحات. شغّل التقرير مجددًا لتعبئة الحقول المضافة.')
          : l('Run the report to display records.', 'شغّل التقرير لعرض السجلات.')}</p>
      </div>
    </div>
    <span className="analytics-column-announcement" role="status">{notice}</span>
  </section>
}
