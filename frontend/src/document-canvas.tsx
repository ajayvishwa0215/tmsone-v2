import { useRef, useState } from 'react'
import type { DragEvent, KeyboardEvent, PointerEvent, ReactNode } from 'react'
import { blockNames, displayField, documentElementKinds } from './document-designer-model'
import type { DocumentBodyFieldLayout, DocumentBodySection, DocumentField, DocumentLayout, PrintBlock, Translate } from './document-designer-model'
import { canvasRows, isFullWidth, pageSize, placeOnCanvas, printableSize } from './document-canvas-model'
import type { CanvasPosition } from './document-canvas-model'
import { DocumentBodyOnPage, DocumentBodyPalette, DocumentBodyProperties, useDocumentBody } from './document-body-editor'
import { formatPrintField, printBlockHasValue } from './document-print-sample'
import type { PrintSample } from './document-print-sample'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import './document-canvas.css'

const insertKinds = ['TEXT', 'LOGO', ...documentElementKinds, 'PAGE_BREAK'] as const
const mime = 'application/x-tmsone-document-block'
const zoomChoices = ['75', '100', '125', '150'] as const
type Frame = { xMm: number; yMm: number; widthMm: number; heightMm: number }
type Gesture = { index: number; frame: Frame; startX: number; startY: number; scale: number; resize: boolean; moved: boolean }
const frameFor = (block: PrintBlock): Frame =>
  ({ xMm: block.xMm ?? 0, yMm: block.yMm ?? 0, widthMm: block.widthMm ?? 52, heightMm: block.heightMm ?? 18 })
const round = (value: number) => Math.round(value * 100) / 100
const clamp = (value: number, min: number, max: number) => round(Math.min(Math.max(min, max), Math.max(min, value)))

export function DocumentCanvas({ layout, fields, bodySections, printTitle, sample, loadingSample, sampleError, locale, l, selected,
    onSelect, onMove, onEdit, onBodyChange, inspector }: {
  layout: DocumentLayout; fields: DocumentField[]; locale: Locale; l: Translate
  bodySections: DocumentBodySection[]; printTitle: string; sample?: PrintSample; loadingSample: boolean; sampleError?: string
  selected?: number; onSelect: (index?: number) => void
  onMove: (blocks: PrintBlock[], number: number) => void; onEdit: () => void; inspector?: ReactNode
  onBodyChange: (section: string, fields?: DocumentBodyFieldLayout[]) => void
}) {
  const [query, setQuery] = useState('')
  const [zoom, setZoom] = useState('FIT')
  const [moving, setMoving] = useState<PrintBlock>()
  const [over, setOver] = useState('')
  const [notice, setNotice] = useState('')
  const [gesturePreview, setGesturePreview] = useState<{ index: number; frame: Frame }>()
  const gesture = useRef<Gesture | undefined>(undefined)
  const editor = useRef<HTMLDivElement>(null)
  const body = useDocumentBody(bodySections, layout.bodySections, onBodyChange)
  const rows = canvasRows(layout)
  const pages: { indices: number[]; fixed: PrintBlock[]; pageBreak?: { index: number; block: PrintBlock } }[] = [{ indices: [], fixed: [] }]
  rows.forEach((row, index) => {
    if (row.full && row.block.kind === 'PAGE_BREAK') {
      pages[pages.length - 1].pageBreak = { index, block: row.block }
      pages.push({ indices: [], fixed: [] })
    } else if (row.full && row.block.positionMode === 'ABSOLUTE') {
      pages[pages.length - 1].fixed.push(row.block)
    } else {
      pages[pages.length - 1].indices.push(index)
    }
  })
  const activeBlock = layout.blocks[selected ?? -1]
  const bodyMode = activeBlock?.kind === 'CONTENT' && bodySections.length > 0
  const contentIndex = layout.blocks.findIndex(block => block.kind === 'CONTENT')
  const bodyInspector = bodyMode && body.selected ? <DocumentBodyProperties editor={body} locale={locale} l={l} /> : undefined
  const isActive = !!moving
  const { width, height } = pageSize(layout)
  const area = printableSize(layout)
  const mm = (value: number) => `${value / area.width * 100}cqw`
  const fullWidth = (block: PrintBlock) => isFullWidth(block, layout.columns)
  const visibleFields = fields.filter(field => `${field.en} ${field.ar}`.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()))
  const firstTable = bodySections.find(section => section.kind === 'TABLE')

  function clearMove() {
    setMoving(undefined)
    setOver('')
  }

  function stage(block: PrintBlock, focusTarget = false) {
    body.cancelMove()
    setMoving(block)
    setNotice('')
    if (focusTarget) requestAnimationFrame(() => editor.current?.querySelector<HTMLButtonElement>('.dc-slot:not(:disabled)')?.focus())
  }

  function activateBody() {
    clearMove()
    onSelect(contentIndex)
  }

  function start(event: DragEvent, block: PrintBlock) {
    event.dataTransfer.setData(mime, 'document-block')
    event.dataTransfer.effectAllowed = layout.blocks.includes(block) ? 'move' : 'copy'
    stage(block)
  }

  function place(position: CanvasPosition) {
    if (!moving) return
    const next = placeOnCanvas(rows, layout.columns, moving, position)
    if (!next) {
      clearMove()
      setNotice(l('Place page breaks between content rows.', 'ضع فواصل الصفحات بين صفوف المحتوى.'))
      return
    }
    onMove(next.blocks, next.selected)
    clearMove()
    setNotice(l('Layout updated.', 'تم تحديث التخطيط.'))
    requestAnimationFrame(() => editor.current?.querySelector<HTMLButtonElement>('[data-layout-index="' + next.selected + '"]')?.focus({ preventScroll: true }))
  }

  function positionFrame(frame: Frame, deltaX: number, deltaY: number, resize: boolean) {
    return resize ? {
      ...frame,
      widthMm: clamp(frame.widthMm + deltaX, 1, area.width - frame.xMm),
      heightMm: clamp(frame.heightMm + deltaY, 1, area.height - frame.yMm),
    } : {
      ...frame,
      xMm: clamp(frame.xMm + deltaX, 0, area.width - frame.widthMm),
      yMm: clamp(frame.yMm + deltaY, 0, area.height - frame.heightMm),
    }
  }

  function commitFrame(index: number, frame: Frame) {
    onMove(layout.blocks.map((block, number) => number === index ? { ...block, ...frame } : block), index)
  }

  function startPosition(event: PointerEvent<HTMLButtonElement>, index: number, block: PrintBlock, resize = false) {
    if (event.button !== 0) return
    const page = event.currentTarget.closest('.dc-sheet')
    if (!page) return
    const scale = page.getBoundingClientRect().width / width
    if (!scale) return
    clearMove()
    onSelect(index)
    event.currentTarget.setPointerCapture(event.pointerId)
    gesture.current = { index, frame: frameFor(block), startX: event.clientX, startY: event.clientY, scale, resize, moved: false }
  }

  function positionAt(event: PointerEvent<HTMLButtonElement>, active: Gesture) {
    const x = (event.clientX - active.startX) / active.scale * (locale === 'ar' ? -1 : 1)
    const y = (event.clientY - active.startY) / active.scale
    return positionFrame(active.frame, x, y, active.resize)
  }

  function dragPosition(event: PointerEvent<HTMLButtonElement>) {
    const active = gesture.current
    if (!active) return
    if (Math.abs(event.clientX - active.startX) + Math.abs(event.clientY - active.startY) < 3 && !active.moved) return
    active.moved = true
    setGesturePreview({ index: active.index, frame: positionAt(event, active) })
  }

  function endPosition(event: PointerEvent<HTMLButtonElement>, cancelled = false) {
    const active = gesture.current
    if (active?.moved && !cancelled) commitFrame(active.index, positionAt(event, active))
    gesture.current = undefined
    setGesturePreview(undefined)
  }

  function nudge(event: KeyboardEvent<HTMLButtonElement>, index: number, block: PrintBlock, resize = false) {
    const positive = (locale === 'ar' ? -1 : 1) * (event.shiftKey ? 10 : 1)
    const vertical = event.shiftKey ? 10 : 1
    const offsets: Record<string, [number, number]> = { ArrowLeft: [-positive, 0], ArrowRight: [positive, 0],
      ArrowUp: [0, -vertical], ArrowDown: [0, vertical] }
    const offset = offsets[event.key]
    if (!offset) return
    event.preventDefault()
    commitFrame(index, positionFrame(frameFor(block), ...offset, resize))
  }

  function dropZone(position: CanvasPosition, key: string, aria: string, empty = false) {
    const enabled = !!moving && (position.insert || !fullWidth(moving))
    return <button className={`dc-slot${empty ? ' dc-slot--empty' : ''}`} type="button"
      data-drop={key} data-over={over === key} disabled={!enabled} aria-label={aria}
      onDragOver={event => {
        if (!enabled || !event.dataTransfer.types.includes(mime)) return
        event.preventDefault()
        event.dataTransfer.dropEffect = layout.blocks.includes(moving) ? 'move' : 'copy'
        setOver(key)
      }} onDragLeave={() => setOver(current => current === key ? '' : current)}
      onDrop={event => {
        if (!enabled || !event.dataTransfer.types.includes(mime)) return
        event.preventDefault()
        place(position)
      }} onClick={() => place(position)} onKeyDown={event => {
        if (event.key === 'Enter' || event.key === ' ') {
          event.preventDefault()
          place(position)
        }
      }}>{empty && (enabled ? l('Place here', 'ضع هنا') : '＋')}</button>
  }

  function insertRow(row: number) {
    const together = layout.columns === 1 || !!moving && fullWidth(moving)
    const name = l(`Insert a row at position ${row + 1}`, `أدرج صفاً في الموضع ${row + 1}`)
    return <div className="dc-insert" data-together={together}>
      {dropZone({ row, column: 1, insert: true }, `row-${row}-1`, together ? name : name + l(', first column', '، العمود الأول'))}
      {!together && dropZone({ row, column: 2, insert: true }, `row-${row}-2`, name + l(', second column', '، العمود الثاني'))}
    </div>
  }

  function tile(block: PrintBlock, row: number, column: 1 | 2 = 1) {
    const index = layout.blocks.indexOf(block)
    const field = fields.find(item => item.key === block.field)
    const customText = locale === 'ar' ? block.textAr || block.textEn : block.textEn || block.textAr
    const title = block.kind === 'FIELD' ? customText || displayField(field, locale) || l(...blockNames.FIELD)
      : customText || (block.kind === 'TABLE' && displayField(bodySections.find(section => section.key === block.tableSection), locale))
        || (block.kind === 'LINK' && block.linkUrl) || l(...blockNames[block.kind])
    const graphic = block.kind === 'LOGO' ? block.imageData || layout.logoData : undefined
    const fixed = block.positionMode === 'ABSOLUTE'
    const anchored = block.positionMode === 'ANCHORED'
    const canSwap = !fixed && !anchored && !!moving && block !== moving && layout.blocks.includes(moving) && fullWidth(block) === fullWidth(moving)
    const font = block.fontFamily === 'SERIF' ? 'Georgia, serif' : block.fontFamily === 'MONO' ? 'monospace' : undefined
    const renderedValue = block.kind === 'FIELD' && sample ? formatPrintField(block, sample.values, locale) : '–'
    const conditional = block.kind === 'FIELD' && sample?.reference ? !printBlockHasValue(block, sample.values) : false
    const tableSection = block.kind === 'TABLE' ? bodySections.find(section => section.key === block.tableSection) : undefined
    const button = <button type="button" draggable={!fixed && !anchored} className="dc-tile" data-block={block.kind} data-align={block.align ?? 'START'}
      data-layout-index={index} data-over={over === 'tile-' + index} data-style={block.style}
      data-conditional={conditional} aria-pressed={selected === index} aria-label={title}
      onDragStart={event => {
        if (fixed || anchored) event.preventDefault()
        else start(event, block)
      }} onDragEnd={clearMove}
      onPointerDown={fixed ? event => startPosition(event, index, block) : undefined}
      onPointerMove={fixed ? dragPosition : undefined}
      onPointerUp={fixed ? endPosition : undefined}
      onPointerCancel={fixed ? event => endPosition(event, true) : undefined}
      onKeyDown={fixed ? event => nudge(event, index, block) : undefined}
      onDragOver={event => {
        if (!canSwap || !event.dataTransfer.types.includes(mime)) return
        event.preventDefault()
        event.dataTransfer.dropEffect = 'move'
        setOver('tile-' + index)
      }} onDragLeave={() => setOver(current => current === 'tile-' + index ? '' : current)}
      onDrop={event => {
        if (!canSwap || !event.dataTransfer.types.includes(mime)) return
        event.preventDefault()
        place({ row, column, insert: false })
      }} onClick={() => {
        if (canSwap) place({ row, column, insert: false })
        else {
          clearMove()
          body.cancelMove()
          onSelect(index)
        }
      }}>
      <span className="dc-handle" aria-hidden="true">⠿</span>
      <span className="dc-tile-content" style={{ fontFamily: font, fontSize: block.fontSizePt ? mm(block.fontSizePt * 25.4 / 72) : undefined }}>
        {graphic && <img src={graphic} alt="" style={{ maxHeight: mm(18), maxWidth: `min(100%, ${mm(43.4)})` }} />}
        {!graphic && <strong>{title}</strong>}
        {block.kind === 'FIELD' && <span><bdi>{conditional ? l('Hidden in this sample', 'مخفي في هذه العينة') : renderedValue}</bdi></span>}
        {(block.kind === 'LINE' || block.kind === 'SIGNATURE') && <span className="dc-rule" aria-hidden="true" />}
      </span>
    </button>
    if (block.kind === 'CONTENT') {
      return <div className="dc-printed-content" data-body-active={bodyMode}>
        {button}
        <div className="dc-print-hero">
          <span dir="ltr">tmsOne.ai</span>
          <h3 style={{ fontSize: mm(21 * 25.4 / 72) }}>{sample?.title ?? printTitle}</h3>
          {sample?.reference && <p><bdi>{sample.reference}</bdi></p>}
        </div>
        <DocumentBodyOnPage sections={bodySections} sample={sample} editor={body} editing={bodyMode}
          activate={activateBody} locale={locale} l={l} />
      </div>
    }
    const element = tableSection
      ? <div className="dc-related-table">{button}
        <RelatedRecordSample section={tableSection} block={block} sample={sample} locale={locale} />
      </div>
      : button
    if (fixed) {
      const frame = gesturePreview?.index === index ? gesturePreview.frame : frameFor(block)
      return <div className="dc-absolute" data-layout-position="ABSOLUTE" key={index} style={{ insetInlineStart: mm(frame.xMm),
        insetBlockStart: mm(frame.yMm), inlineSize: mm(frame.widthMm), blockSize: mm(frame.heightMm) }}>
        {element}
        {selected === index && <button type="button" className="dc-resize" data-resize-handle
          aria-label={l('Resize selected block with arrow keys', 'غيّر حجم العنصر المحدد باستخدام مفاتيح الأسهم')}
          onPointerDown={event => startPosition(event, index, block, true)} onPointerMove={dragPosition} onPointerUp={endPosition}
          onPointerCancel={event => endPosition(event, true)} onKeyDown={event => nudge(event, index, block, true)} />}
      </div>
    }
    if (anchored || block.positionMode === 'RELATIVE' || block.widthMm != null || block.heightMm != null) {
      const vertical = block.yMm ?? 0
      return <div className="dc-positioned" data-layout-position={block.positionMode ?? 'FLOW'}
        style={{ marginInlineStart: mm(block.xMm ?? 0), marginBlockStart: mm(Math.max(0, vertical)),
          marginBlockEnd: mm(Math.max(0, -vertical)), inlineSize: block.widthMm == null ? undefined : mm(block.widthMm),
          minBlockSize: block.heightMm == null ? undefined : mm(block.heightMm) }}>{element}</div>
    }
    return element
  }

  function paletteButton(block: PrintBlock, title: string, key: string) {
    const disabled = layout.blocks.length >= 48
    return <button key={key} type="button" className="dc-palette-item" disabled={disabled} data-palette={key}
      draggable={!disabled} onDragStart={event => start(event, block)} onDragEnd={clearMove} onClick={() => stage(block, true)}>
      <span aria-hidden="true">⠿</span>{title}
    </button>
  }

  function rowOnSheet(index: number) {
    const row = rows[index]
    const anchored = row.full && row.block.positionMode === 'ANCHORED'
    return <div key={index} data-anchored-row={anchored}>
      {insertRow(index)}
      {row.full ? tile(row.block, index) : <div className="dc-row">
        {([1,2] as const).map(column => {
          const block = row.cells[column - 1]
          return <div key={column}>{block ? tile(block, index, column)
            : dropZone({ row: index, column, insert: false }, `cell-${index}-${column}`,
              l(`Place in row ${index + 1}, column ${column}`, `ضع في الصف ${index + 1}، العمود ${column}`), true)}</div>
        })}
      </div>}
    </div>
  }

  return <div className="dc-boundary"><div ref={editor} className="dc-editor" data-inspector={!!inspector && !bodyMode} data-moving={isActive} onKeyDown={event => {
    if (event.key === 'Escape' && (moving || body.moving)) {
      event.stopPropagation()
      clearMove()
      body.cancelMove()
    }
  }}>
    <section className="dc-palette" aria-label={l('Field palette', 'لوحة الحقول')}>
      {bodySections.length > 0 && <div className="dc-edit-mode" role="group" aria-label={l('Edit part of the document', 'تحرير جزء من المستند')}>
        <button type="button" className="small-button" aria-pressed={!bodyMode} onClick={() => {
          body.cancelMove()
          if (bodyMode) onSelect(undefined)
        }}>{l('Header & elements', 'الترويسة والعناصر')}</button>
        <button type="button" className="small-button" aria-pressed={bodyMode} onClick={activateBody}>
          {l('Transaction body', 'محتوى المعاملة')}
        </button>
      </div>}
      {bodyMode ? <>
        <DocumentBodyPalette sections={bodySections} editor={body} l={l} />
        {bodyInspector}
      </> : <>
      <h3>{l('Fields and elements', 'الحقول والعناصر')}</h3>
      <label className="dc-search">
        <span className="dc-visually-hidden">{l('Find a field', 'ابحث عن حقل')}</span>
        <input className="field" type="search" placeholder={l('Find a field…', 'ابحث عن حقل…')} value={query}
          onChange={event => setQuery(event.target.value)} />
      </label>
      <div className="dc-palette-list">
        {visibleFields.map(field => paletteButton({ kind: 'FIELD', field: field.key }, l(field.en, field.ar), field.key))}
        {!visibleFields.length && <small>{l('No matching fields.', 'لا توجد حقول مطابقة.')}</small>}
      </div>
      <div className="dc-palette-extras">
        {insertKinds.filter(kind => kind !== 'TABLE' || firstTable).map(kind => paletteButton({
          kind, ...(['LOGO', 'TABLE'].includes(kind) ? { span: layout.columns } : {}),
          ...(kind === 'TABLE' ? { tableSection: firstTable?.key } : {}),
        }, l(...blockNames[kind]), kind))}
      </div>
      </>}
    </section>
    <section className="dc-workbench" aria-label={l('Document layout canvas', 'لوحة تخطيط المستند')}>
      <div className="dc-controls">
        <span>{layout.paperSize} · {layout.orientation === 'LANDSCAPE' ? l('Landscape', 'أفقي') : l('Portrait', 'عمودي')}</span>
        <label className="dc-zoom"><span>{l('Zoom', 'تكبير')}</span>
          <select className="field" value={zoom} onChange={event => setZoom(event.target.value)}>
            <option value="FIT">{l('Fit to width', 'ملاءمة العرض')}</option>
            {zoomChoices.map(value => <option key={value} value={value}>{value}%</option>)}
          </select>
        </label>
        {moving || body.moving ? <button type="button" className="small-button" onClick={() => {
          clearMove()
          body.cancelMove()
        }}>{l('Cancel placement', 'إلغاء الموضع')}</button>
          : activeBlock && !bodyMode && <div className="tr-actions">
            {activeBlock.positionMode !== 'ABSOLUTE' && activeBlock.positionMode !== 'ANCHORED' &&
              <button type="button" className="small-button" onClick={() => stage(activeBlock, true)}>{l('Move selected', 'انقل العنصر المحدد')}</button>}
            <button type="button" className="small-button" onClick={onEdit}>{l('Edit properties', 'تحرير الخصائص')}</button>
          </div>}
      </div>
      <div className="dc-sample-status" role="status">
        {sampleError ? l('Sample unavailable. You can still edit the layout.', 'العينة غير متاحة. لا يزال بإمكانك تحرير التخطيط.')
          : loadingSample ? l('Loading a sample transaction…', 'جارٍ تحميل معاملة نموذجية…')
            : sample?.reference ? <>{l('Sample transaction', 'معاملة نموذجية')} · <bdi>{sample.reference}</bdi></>
              : l('No transactions in this branch. Field labels are shown without values.', 'لا توجد معاملات في هذا الفرع. تُعرض تسميات الحقول دون قيم.')}
      </div>
      <div className="dc-sheet-wrap">
        {pages.map(({ indices, fixed, pageBreak }, pageIndex) => <div className="dc-page" key={pageIndex}
          style={zoom === 'FIT' ? undefined : { width: `${width * Number(zoom) / 100 * 96 / 25.4}px` }}>
          <div className="dc-sheet" role="group" aria-label={l(`Printable page ${pageIndex + 1}`, `الصفحة القابلة للطباعة ${pageIndex + 1}`)} style={{
            aspectRatio: `${width} / ${height}`,
            paddingBlockStart: `${layout.marginTop / width * 100}%`,
            paddingInlineEnd: `${(locale === 'ar' ? layout.marginLeft : layout.marginRight) / width * 100}%`,
            paddingBlockEnd: `${layout.marginBottom / width * 100}%`,
            paddingInlineStart: `${(locale === 'ar' ? layout.marginRight : layout.marginLeft) / width * 100}%`,
          }}><div className="dc-page-content" style={{ fontSize: mm(layout.fontSizePt * 25.4 / 72) }}>
            {fixed.length > 0 && <div className="dc-fixed-area"
              style={{ minHeight: mm(Math.max(...fixed.map(block => {
                const index = layout.blocks.indexOf(block)
                const frame = gesturePreview?.index === index ? gesturePreview.frame : frameFor(block)
                return frame.yMm + frame.heightMm
              }))) }}>
              {fixed.map(block => tile(block, -1))}
            </div>}
            {indices.map(rowOnSheet)}
            {insertRow(pageBreak?.index ?? rows.length)}
          </div></div>
          {pageBreak && <div className="dc-page-break">{tile(pageBreak.block, pageBreak.index)}</div>}
        </div>)}
      </div>
      <p className="dc-status" role="status">{moving || body.moving
        ? l('Choose a highlighted position on the page.', 'اختر موضعاً مميزاً على الصفحة.')
        : notice || (layout.blocks.length >= 48 ? l('48-block limit reached.', 'تم بلوغ حد العناصر البالغ 48.') : '')}</p>
    </section>
    {!bodyMode && inspector}
  </div></div>
}

function RelatedRecordSample({ section, block, sample, locale }: {
  section: DocumentBodySection; block: PrintBlock; sample?: PrintSample; locale: Locale
}) {
  const records = sample?.bodySections.find(item => item.key === section.key)?.records
  if (!records?.length) return null
  const columns = block.tableFields?.length
    ? block.tableFields.flatMap(key => section.fields.filter(field => field.key === key))
    : section.fields.filter(field => field.defaultVisible !== false)
  return <table className="db-printed-table"><thead><tr>
    {columns.map(field => <th key={field.key} scope="col">{label(locale, field.en, field.ar)}</th>)}
  </tr></thead><tbody>
    {records.map((row, index) => <tr key={index}>
      {columns.map(field => <td key={field.key}><bdi>{row[field.key] ?? '–'}</bdi></td>)}
    </tr>)}
  </tbody></table>
}
