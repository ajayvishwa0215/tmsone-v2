import { useEffect, useRef, useState } from 'react'
import type { ChangeEvent } from 'react'
import type { Locale } from './transport-model'
import { errorText } from './transport-model'
import { Block, SelectField, TextArea, TextField } from './transport-ui'
import { AdvancedElementProperties } from './document-advanced-elements'
import { DocumentCanvas } from './document-canvas'
import { usePrintSample } from './document-print-sample'
import { canAnchorTo, flowPosition, placeAnchors, positionId, printableSize } from './document-canvas-model'
import { blockNames, displayField, formatChoices, formatNames, isDocumentElement, prepareLogo } from './document-designer-model'
import type { BlockFormat, BlockPositionMode, DocumentBodyFieldLayout, DocumentBodySection, DocumentField, DocumentLayout, DocumentType, PrintBlock, Translate } from './document-designer-model'

type ChangeLayout = (update: (layout: DocumentLayout) => DocumentLayout) => void

function ImagePicker({ image, l, locale, kind, limitReached, onImage }: {
  image?: string | null; l: Translate; locale: Locale; kind: 'page' | 'block'; limitReached?: boolean
  onImage: (data: string | null) => void
}) {
  const mounted = useRef(false)
  const [loadingLogo,setLoadingLogo] = useState(false)
  const [imageError,setImageError] = useState('')
  useEffect(() => { mounted.current = true; return () => { mounted.current = false } }, [])

  async function upload(event: ChangeEvent<HTMLInputElement>) {
    const file = event.currentTarget.files?.[0]
    event.currentTarget.value = ''
    if (!file) return
    setLoadingLogo(true)
    setImageError('')
    try {
      const data = await prepareLogo(file, l)
      if (mounted.current) onImage(data)
    } catch (reason) {
      if (mounted.current) setImageError(errorText(reason, locale))
    } finally {
      if (mounted.current) setLoadingLogo(false)
    }
  }

  const isPageLogo = kind === 'page'
  return <>
    <div className="dd-branding">
      {image && <img src={image} alt={isPageLogo ? l('Selected company logo', 'شعار الشركة المحدد') : l('Selected block image', 'صورة العنصر المحددة')} />}
      <div>
        <TextField title={isPageLogo ? (image ? l('Replace logo', 'استبدال الشعار') : l('Upload logo', 'رفع الشعار'))
          : (image ? l('Replace block image', 'استبدال صورة العنصر') : l('Upload block image', 'رفع صورة العنصر'))}
          type="file" accept="image/png,image/jpeg" disabled={loadingLogo || limitReached} onChange={event => void upload(event)} />
        <p className="dd-help">{isPageLogo
          ? l('PNG or JPEG, up to 512 KB. Use a logo or image block to position it on the document.', 'PNG أو JPEG حتى 512 كيلوبايت. استخدم عنصر شعار أو صورة لوضعه في المستند.')
          : limitReached
            ? l('Four blocks already have custom images.', 'تحتوي أربعة عناصر بالفعل على صور مخصصة.')
            : l('PNG or JPEG, up to 512 KB. This image overrides the page logo for this block.', 'PNG أو JPEG حتى 512 كيلوبايت. تحل هذه الصورة محل شعار الصفحة في هذا العنصر.')}</p>
        {image && <button type="button" className="small-button" disabled={loadingLogo} onClick={() => { setImageError(''); onImage(null) }}>
          {isPageLogo ? l('Remove logo', 'إزالة الشعار') : l('Remove block image', 'إزالة صورة العنصر')}
        </button>}
      </div>
    </div>
    {imageError && <p role="alert" className="tr-error">{imageError}</p>}
  </>
}

export function PageLayoutEditor({ layout, onChange, l, locale }: {
  layout: DocumentLayout; onChange: ChangeLayout; l: Translate; locale: Locale
}) {
  function update(changes: Partial<DocumentLayout>) {
    onChange(current => ({ ...current, ...changes }))
  }
  return <>
    <Block title={l('Page layout', 'تخطيط الصفحة')}>
      <div className="dd-fields">
        <SelectField title={l('Paper size', 'حجم الورق')} value={layout.paperSize}
          onChange={event => update({ paperSize: event.target.value as DocumentLayout['paperSize'] })}>
          <option value="A4">A4</option><option value="LETTER">{l('Letter', 'ليتر')}</option><option value="LEGAL">{l('Legal', 'ليغال')}</option>
        </SelectField>
        <SelectField title={l('Orientation', 'الاتجاه')} value={layout.orientation}
          onChange={event => update({ orientation: event.target.value as DocumentLayout['orientation'] })}>
          <option value="PORTRAIT">{l('Portrait', 'عمودي')}</option><option value="LANDSCAPE">{l('Landscape', 'أفقي')}</option>
        </SelectField>
        <TextField title={l('Base font size (pt)', 'حجم الخط الأساسي (نقطة)')} type="number" min={8} max={16} step={1}
          value={layout.fontSizePt || ''} onChange={event => update({ fontSizePt: Number(event.target.value) })} required />
        <SelectField title={l('Custom block columns', 'أعمدة العناصر المخصصة')} value={layout.columns}
          onChange={event => {
            const columns = Number(event.target.value) as 1 | 2
            onChange(current => ({
              ...current,
              columns,
              blocks: columns === 1 ? current.blocks.map(block => ({ ...block, span: 1, columnStart: undefined, startsRow: undefined })) : current.blocks,
            }))
          }}>
          <option value={1}>{l('One column', 'عمود واحد')}</option><option value={2}>{l('Two columns', 'عمودان')}</option>
        </SelectField>
      </div>
      <h3 className="dd-subheading">{l('Margins (mm)', 'الهوامش (مم)')}</h3>
      <div className="dd-fields dd-margins">
        <TextField title={l('Top', 'أعلى')} type="number" min={6} max={40} step={1} value={layout.marginTop || ''}
          onChange={event => update({ marginTop: Number(event.target.value) })} required />
        <TextField title={l('Right', 'يمين')} type="number" min={6} max={40} step={1} value={layout.marginRight || ''}
          onChange={event => update({ marginRight: Number(event.target.value) })} required />
        <TextField title={l('Bottom', 'أسفل')} type="number" min={6} max={40} step={1} value={layout.marginBottom || ''}
          onChange={event => update({ marginBottom: Number(event.target.value) })} required />
        <TextField title={l('Left', 'يسار')} type="number" min={6} max={40} step={1} value={layout.marginLeft || ''}
          onChange={event => update({ marginLeft: Number(event.target.value) })} required />
      </div>
    </Block>
    <Block title={l('Logo', 'الشعار')}>
      <ImagePicker kind="page" image={layout.logoData} l={l} locale={locale} onImage={logoData =>
        onChange(current => ({
          ...current, logoData,
          blocks: logoData ? current.blocks.length < 48 && !current.blocks.some(block => block.kind === 'LOGO')
            ? [{ kind: 'LOGO', span: current.columns, align: 'START' }, ...current.blocks]
            : current.blocks
            : current.blocks.filter(block => block.kind !== 'LOGO' || block.imageData),
        }))} />
    </Block>
  </>
}

export function DocumentBlocksEditor({ base, layout, type, onChange, l, locale }: {
  base: string; layout: DocumentLayout; type: DocumentType; onChange: ChangeLayout; l: Translate; locale: Locale
}) {
  const [selected, setSelected] = useState<number>()
  const { fields } = type
  const bodySections = type.bodySections ?? []
  const printSample = usePrintSample(base, type.type, locale)
  const block = layout.blocks[selected ?? -1]
  const imageOverrides = layout.blocks.filter(item => item.imageData).length
  const properties = useRef<HTMLDivElement>(null)

  function updateBlocks(blocks: PrintBlock[], next?: number) {
    onChange(current => ({ ...current, blocks }))
    setSelected(next)
  }

  function updateBody(section: string, bodyFields?: DocumentBodyFieldLayout[]) {
    onChange(current => {
      const next = (current.bodySections ?? []).filter(item => item.key !== section)
      if (bodyFields !== undefined) next.push({ key: section, fields: bodyFields })
      return { ...current, bodySections: next.length ? next : undefined }
    })
  }

  function changeBlock(changes: Partial<PrintBlock>) {
    if (selected === undefined || !block) return
    let edited = { ...block, ...changes }
    if (changes.span === layout.columns || changes.positionMode && changes.positionMode !== 'FLOW') {
      edited = { ...edited, span: layout.columns, columnStart: undefined, startsRow: undefined }
    }
    const next = layout.blocks.map((item, index) => index === selected ? edited : item)
    const ordered = placeAnchors(next, layout.columns)
    updateBlocks(ordered, ordered.indexOf(edited))
  }

  function duplicateBlock() {
    if (selected === undefined || !block) return
    const clone = { ...block, id: undefined }
    if (clone.positionMode === 'ABSOLUTE') {
      const area = printableSize(layout)
      const width = clone.widthMm ?? 52
      clone.xMm = Math.min(area.width - width, (clone.xMm ?? 0) + 4)
      clone.yMm = Math.min(area.height - (clone.heightMm ?? 18), (clone.yMm ?? 0) + 4)
    }
    const blocks = [...layout.blocks]
    blocks.splice(selected + 1, 0, clone)
    const ordered = placeAnchors(blocks, layout.columns)
    updateBlocks(ordered, ordered.indexOf(clone))
  }

  function anchorChoices() {
    if (selected === undefined) return []
    const end = layout.blocks.findIndex((item, index) => index > selected && item.kind === 'PAGE_BREAK')
    const start = layout.blocks.slice(0, selected).reduce((first, item, index) =>
      item.kind === 'PAGE_BREAK' ? index + 1 : first, 0)
    return layout.blocks.slice(start, end < 0 ? undefined : end).flatMap((item, index) => {
      if (item === block || !canAnchorTo(item, layout.columns)) return []
      const absoluteIndex = index + start
      const field = fields.find(field => field.key === item.field)
      const kind = l(...blockNames[item.kind])
      return [{ index: absoluteIndex, key: positionId(item) ?? 'anchor-' + (absoluteIndex + 1),
        title: item.kind === 'CONTENT' ? kind : (locale === 'ar' ? item.textAr || item.textEn : item.textEn || item.textAr)
          || displayField(field, locale) || `${kind} · ${absoluteIndex + 1}` }]
    })
  }

  function setAnchor(key: string) {
    if (selected === undefined || !block) return
    const target = anchorChoices().find(choice => choice.key === key)
    if (!target) return
    const edited: PrintBlock = { ...block, positionMode: 'ANCHORED', xMm: block.positionMode === 'ANCHORED' ? block.xMm : 0,
      yMm: block.positionMode === 'ANCHORED' ? block.yMm : 4, anchorId: key, span: layout.columns,
      columnStart: undefined, startsRow: undefined, widthMm: undefined, heightMm: undefined }
    const next = layout.blocks.map((item, index) => {
      if (index === selected) return edited
      if (index === target.index && !positionId(item)) return { ...item, id: key === 'content' ? undefined : crypto.randomUUID() }
      return item
    })
    edited.anchorId = positionId(next[target.index])
    const ordered = placeAnchors(next, layout.columns)
    updateBlocks(ordered, ordered.indexOf(edited))
  }

  const inspector = block && block.kind !== 'CONTENT' && selected !== undefined
    ? <aside ref={properties} tabIndex={-1} className="dd-properties dc-inspector" aria-label={l('Block properties', 'خصائص العنصر')}>
      <div className="dc-inspector-heading">
        <div><h3>{l('Block properties', 'خصائص العنصر')}</h3><p>{l(...blockNames[block.kind])}</p></div>
        <button type="button" className="small-button" aria-label={l('Close properties', 'إغلاق الخصائص')} onClick={() => setSelected(undefined)}>×</button>
      </div>
      <div className="dc-inspector-body">
        <BlockProperties key={selected + block.kind} block={block} layout={layout} fields={fields} bodySections={bodySections}
          anchors={anchorChoices()} onAnchor={setAnchor}
          hasLogo={!!layout.logoData} imageLimitReached={imageOverrides >= 4 && !block.imageData} l={l} locale={locale} onChange={changeBlock} />
      </div>
      <div className="dc-inspector-actions">
        {block.kind !== 'PAGE_BREAK' && <button type="button" className="small-button" onClick={duplicateBlock}
          disabled={layout.blocks.length >= 48 || !!block.imageData && imageOverrides >= 4}>
          {l('Duplicate block', 'تكرار العنصر')}
        </button>}
        <button type="button" className="small-button" onClick={() =>
          updateBlocks(placeAnchors(layout.blocks.filter((_item, index) => index !== selected), layout.columns))}>
          {l('Remove block', 'إزالة العنصر')}
        </button>
      </div>
    </aside> : undefined

  return <Block title={l('Layout canvas', 'لوحة التخطيط')}
    text={l('Drag fields onto the page or select a field and choose its position. Select a field on the page to edit it.',
      'اسحب الحقول إلى الصفحة أو حدد حقلاً واختر موضعه. حدد حقلاً في الصفحة لتحريره.')}>
    <DocumentCanvas layout={layout} fields={fields} bodySections={bodySections} locale={locale} l={l} selected={selected}
      printTitle={l(type.en, type.ar)} sample={printSample?.sample} loadingSample={!printSample} sampleError={printSample?.error}
      onSelect={setSelected} onMove={updateBlocks} onEdit={() => properties.current?.focus()} onBodyChange={updateBody} inspector={inspector} />
  </Block>
}

function BlockProperties({ block, layout, fields, bodySections, anchors, onAnchor, hasLogo, imageLimitReached, l, locale, onChange }: {
  block: PrintBlock; layout: DocumentLayout; fields: DocumentField[]; bodySections: DocumentBodySection[];
  anchors: { key: string; title: string }[]; onAnchor: (key: string) => void;
  hasLogo: boolean; imageLimitReached: boolean; l: Translate; locale: Locale
  onChange: (changes: Partial<PrintBlock>) => void
}) {
  if (block.kind === 'PAGE_BREAK') return <p className="dd-block-detail dd-help">
    {l('Starts the next block on a new page.', 'يبدأ العنصر التالي في صفحة جديدة.')}
  </p>

  const mapped = fields.find(field => field.key === block.field)
  const { columns } = layout
  const mode = block.positionMode ?? 'FLOW'
  const fieldOptions = fields.map(field => <option key={field.key} value={field.key}>{l(field.en, field.ar)}</option>)
  const condition = block.visibleWhen
  return <div className="dd-block-detail">
    {block.kind === 'LOGO' && <div className="dd-block-image">
      {!block.imageData && <p className="dd-help">{hasLogo
        ? l('Uses the page logo.', 'يستخدم شعار الصفحة.')
        : l('Choose a block image or upload a logo in Page setup.', 'اختر صورة للعنصر أو ارفع شعاراً في إعداد الصفحة.')}</p>}
      <ImagePicker kind="block" image={block.imageData} l={l} locale={locale} limitReached={imageLimitReached}
        onImage={imageData => onChange({ imageData })} />
    </div>}
    <div className="dd-fields">
      {block.kind === 'FIELD' && <>
        <SelectField title={l('Transaction field', 'حقل المعاملة')} value={block.field ?? ''} onChange={event =>
          onChange({ field: event.target.value, format: 'DEFAULT' })} required>
          <option value="">{l('Select a field', 'اختر حقلاً')}</option>{fieldOptions}
        </SelectField>
        <SelectField title={l('Data format', 'تنسيق البيانات')} value={block.format ?? 'DEFAULT'} onChange={event =>
          onChange({ format: event.target.value as BlockFormat })}>
          {formatChoices(mapped).map(format => <option key={format} value={format}>{l(...formatNames[format])}</option>)}
        </SelectField>
        <TextField title={l('Label override (English)', 'عنوان بديل (إنجليزي)')} value={block.textEn ?? ''} maxLength={180}
          onChange={event => onChange({ textEn: event.target.value })} dir="ltr" />
        <TextField title={l('Label override (Arabic)', 'عنوان بديل (عربي)')} value={block.textAr ?? ''} maxLength={180}
          onChange={event => onChange({ textAr: event.target.value })} dir="rtl" />
      </>}
      {block.kind === 'TEXT' && <>
        <TextArea title={l('English text', 'النص الإنجليزي')} value={block.textEn ?? ''} maxLength={2000}
          onChange={event => onChange({ textEn: event.target.value })} dir="ltr" rows={3} />
        <TextArea title={l('Arabic text', 'النص العربي')} value={block.textAr ?? ''} maxLength={2000}
          onChange={event => onChange({ textAr: event.target.value })} dir="rtl" rows={3} />
      </>}
      {columns === 2 && mode === 'FLOW' && block.kind !== 'TABLE' && <SelectField title={l('Columns', 'الأعمدة')} value={block.span ?? 1}
        onChange={event => onChange({ span: Number(event.target.value) as 1 | 2 })}>
        <option value={1}>{l('One column', 'عمود واحد')}</option><option value={2}>{l('Full width', 'العرض الكامل')}</option>
      </SelectField>}
      <SelectField title={l('Alignment', 'المحاذاة')} value={block.align ?? 'START'}
        onChange={event => onChange({ align: event.target.value as PrintBlock['align'] })}>
        <option value="START">{l('Start', 'البداية')}</option><option value="CENTER">{l('Center', 'الوسط')}</option>
        <option value="END">{l('End', 'النهاية')}</option>
      </SelectField>
      {block.kind !== 'LOGO' && block.kind !== 'LINE' && <>
        <SelectField title={l('Font family', 'عائلة الخط')} value={block.fontFamily ?? 'SANS'}
          onChange={event => onChange({ fontFamily: event.target.value as PrintBlock['fontFamily'] })}>
          <option value="SANS">{l('Sans serif', 'خط بلا زوائد')}</option>
          <option value="SERIF">{l('Serif', 'خط بزوائد')}</option>
          <option value="MONO">{l('Monospace', 'خط بأحرف متساوية')}</option>
        </SelectField>
        <SelectField title={l('Font style', 'نمط الخط')} value={block.style ?? 'NORMAL'}
          onChange={event => onChange({ style: event.target.value as PrintBlock['style'] })}>
          <option value="NORMAL">{l('Normal', 'عادي')}</option><option value="BOLD">{l('Bold', 'عريض')}</option>
          <option value="ITALIC">{l('Italic', 'مائل')}</option>
        </SelectField>
        <TextField title={l('Font size (pt)', 'حجم الخط (نقطة)')} value={block.fontSizePt ?? ''} type="number" min={8} max={24} step={1}
          placeholder={l('Use page font size', 'استخدم حجم خط الصفحة')}
          onChange={event => onChange({ fontSizePt: event.target.value === '' ? undefined : Number(event.target.value) })} />
      </>}
    </div>
    {isDocumentElement(block.kind) && <AdvancedElementProperties block={block} fields={fields}
      bodySections={bodySections} l={l} onChange={onChange} />}
    <details className="dc-advanced" open={mode !== 'FLOW' || undefined}>
      <summary>{l('Position and size', 'الموضع والحجم')}</summary>
      <PositionProperties block={block} layout={layout} anchors={anchors} onAnchor={onAnchor} l={l} onChange={onChange} />
    </details>
    <h3 className="dd-subheading">{l('Visibility', 'الظهور')}</h3>
    <div className="dd-fields">
      {block.kind === 'FIELD' && <SelectField title={l('When empty', 'عندما يكون الحقل فارغاً')} value={block.whenEmpty ?? ''}
        onChange={event => onChange({ whenEmpty: (event.target.value || undefined) as PrintBlock['whenEmpty'] })}>
        <option value="">{l('Show dash', 'إظهار شرطة')}</option>
        <option value="KEEP_SPACE">{l('Keep space', 'احتفظ بالمساحة')}</option>
        <option value="HIDE">{l('Hide', 'إخفاء')}</option>
      </SelectField>}
      <SelectField title={l('Show block', 'إظهار العنصر')} value={condition?.operator ?? ''}
        onChange={event => {
          const operator = event.target.value as '' | NonNullable<PrintBlock['visibleWhen']>['operator']
          const field = condition?.field || mapped?.key || fields[0]?.key
          onChange({ visibleWhen: operator && field ? { operator, field, value: operator === 'EQUALS' ? condition?.value : undefined } : undefined })
        }}>
        <option value="">{l('Always', 'دائماً')}</option>
        {fields.length > 0 && <>
          <option value="PRESENT">{l('When a field has a value', 'عندما يكون للحقل قيمة')}</option>
          <option value="EMPTY">{l('When a field is empty', 'عندما يكون الحقل فارغاً')}</option>
          <option value="EQUALS">{l('When a field equals a value', 'عندما يساوي الحقل قيمة')}</option>
        </>}
      </SelectField>
      {condition && <>
        <SelectField title={l('Condition field', 'حقل الشرط')} value={condition.field}
          onChange={event => onChange({ visibleWhen: { ...condition, field: event.target.value } })}>{fieldOptions}</SelectField>
        {condition.operator === 'EQUALS' && <TextField title={l('Comparison value', 'قيمة المقارنة')}
          value={condition.value ?? ''} maxLength={180} onChange={event => onChange({ visibleWhen: { ...condition, value: event.target.value } })} required />}
      </>}
    </div>
  </div>
}

function PositionProperties({ block, layout, anchors, onAnchor, l, onChange }: {
  block: PrintBlock; layout: DocumentLayout; anchors: { key: string; title: string }[]
  onAnchor: (key: string) => void; l: Translate; onChange: (changes: Partial<PrintBlock>) => void
}) {
  const mode = block.positionMode ?? 'FLOW'
  const area = printableSize(layout)
  const align = mode === 'FLOW' && layout.columns === 2 && block.span !== 2 && block.kind !== 'TABLE'
  const width = align ? area.width / 2 - 2 : area.width
  const coordinate = (key: 'xMm' | 'yMm' | 'widthMm' | 'heightMm', en: string, ar: string, min: number, max: number) =>
    <TextField title={l(en, ar)} type="number" min={min} max={Math.max(min, max)} step={.01} value={block[key] ?? ''}
      onChange={event => onChange({ [key]: event.target.value === '' ? undefined : Number(event.target.value) })} />

  return <>
    <div className="dc-position-mode">
      <SelectField title={l('Position', 'الموضع')} value={mode} onChange={event => {
        const next = event.target.value as BlockPositionMode
        if (next === 'ANCHORED') {
          onAnchor(anchors.find(anchor => anchor.key === 'content')?.key ?? anchors[0]?.key ?? '')
        } else if (next === 'FLOW') {
          onChange({ ...flowPosition(block), positionMode: 'FLOW' })
        } else {
          onChange({ positionMode: next, xMm: 0, yMm: 0, anchorId: undefined,
            widthMm: next === 'ABSOLUTE' ? 52 : undefined, heightMm: next === 'ABSOLUTE' ? 18 : undefined })
        }
      }}>
        <option value="FLOW">{l('Flow with document', 'مع تدفق المستند')}</option>
        <option value="ABSOLUTE" disabled={block.kind === 'TABLE'}>{l('Absolute', 'مطلق')}</option>
        <option value="RELATIVE">{l('Relative', 'نسبي')}</option>
        <option value="ANCHORED" disabled={anchors.length === 0}>{l('Anchored', 'مرتبط')}</option>
      </SelectField>
    </div>
    {mode === 'ANCHORED' && <SelectField title={l('Anchor to', 'ارتباط بـ')} value={block.anchorId ?? ''}
      onChange={event => onAnchor(event.target.value)}>
      <option value="">{l('Choose a full-width block', 'اختر عنصراً بعرض كامل')}</option>
      {anchors.map(anchor => <option key={anchor.key} value={anchor.key}>{anchor.title}</option>)}
    </SelectField>}
    <p className="dd-help">{mode === 'ABSOLUTE'
      ? l('From the top and start of the printable area. Drag the block to move it or drag its corner to resize.',
        'من أعلى وبداية المساحة القابلة للطباعة. اسحب العنصر لنقله أو اسحب زاويته لتغيير حجمه.')
      : mode === 'RELATIVE'
        ? l('Offset the block from its row. Positive Y adds space above. Negative Y adds space below.',
          'أزح العنصر من صفه. تضيف قيمة Y الموجبة مساحة أعلاه، وتضيف القيمة السالبة مساحة أدناه.')
        : mode === 'ANCHORED'
          ? l('The block follows its anchor as the content grows. Y sets the gap below the anchor.',
            'يتبع العنصر مرساته مع تمدد المحتوى. تحدد Y الفجوة بعد المرساة.')
          : l('Blocks flow in row order. Width and height are optional.', 'تتدفق العناصر بترتيب الصفوف. العرض والارتفاع اختياريان.')}</p>
    <div className="dd-fields">
      {mode !== 'FLOW' && <>
        {coordinate('xMm', 'X (mm)', 'س (مم)', 0, area.width - (block.widthMm ?? 1))}
        {coordinate('yMm', 'Y (mm)', 'ص (مم)', mode === 'RELATIVE' ? -(area.height - (block.heightMm ?? 1)) : 0,
          area.height - (block.heightMm ?? 1))}
      </>}
      {coordinate('widthMm', 'Width (mm)', 'العرض (مم)', 1, width - (block.xMm ?? 0))}
      {coordinate('heightMm', 'Height (mm)', 'الارتفاع (مم)', 1, area.height - Math.abs(block.yMm ?? 0))}
    </div>
  </>
}
