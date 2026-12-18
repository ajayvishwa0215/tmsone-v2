import type { Locale } from './transport-model'
import { label } from './transport-model'
import { printableSize } from './document-canvas-model'
export { printableSize as printableArea } from './document-canvas-model'

export type DocumentKind = 'TRIP_SHEET' | 'INVOICE' | 'CREDIT_NOTE' | 'SETTLEMENT' | 'JOB_CARD' | 'GOODS_RECEIPT' | 'PURCHASE_REQUEST' | 'PURCHASE_ORDER' | 'CARRIER_AWARD'
export const documentElementKinds = ['LINE', 'BOX', 'LINK', 'SIGNATURE', 'TABLE'] as const
export type DocumentElementKind = typeof documentElementKinds[number]
export type BlockKind = 'TEXT' | 'FIELD' | 'LOGO' | 'CONTENT' | 'PAGE_BREAK' | DocumentElementKind
export const isDocumentElement = (kind: BlockKind): kind is DocumentElementKind =>
  documentElementKinds.some(element => element === kind)
export type BlockFormat = 'DEFAULT' | 'DATE_SHORT' | 'DATE_LONG' | 'DATE_ISO' | 'NUMBER_0' | 'NUMBER_2' | 'CURRENCY'
export type BlockPositionMode = 'FLOW' | 'ABSOLUTE' | 'RELATIVE' | 'ANCHORED'
export type Condition = { field: string; operator: 'PRESENT' | 'EMPTY' | 'EQUALS'; value?: string }

export type PrintBlock = {
  kind: BlockKind
  id?: string | null
  positionMode?: BlockPositionMode | null
  xMm?: number | null
  yMm?: number | null
  widthMm?: number | null
  heightMm?: number | null
  anchorId?: string | null
  whenEmpty?: 'KEEP_SPACE' | 'HIDE' | null
  span?: 1 | 2
  align?: 'START' | 'CENTER' | 'END'
  style?: 'NORMAL' | 'BOLD' | 'ITALIC'
  fontSizePt?: number
  textEn?: string
  textAr?: string
  field?: string
  format?: BlockFormat
  visibleWhen?: Condition
  imageData?: string | null
  columnStart?: 1 | 2 | null
  startsRow?: boolean | null
  fontFamily?: 'SANS' | 'SERIF' | 'MONO' | null
  linkUrl?: string | null
  tableSection?: string | null
  tableFields?: string[] | null
}

export type DocumentBodyField = {
  key: string
  en: string
  ar: string
  required?: boolean
  defaultVisible?: boolean
}

export type DocumentBodySection = {
  key: string
  en: string
  ar: string
  kind?: 'DETAILS' | 'TABLE'
  fields: DocumentBodyField[]
}

export type DocumentBodyFieldLayout = {
  key: string; textEn?: string | null; textAr?: string | null; row?: number | null; column?: 1 | 2 | null
}
export type DocumentBodySectionLayout = { key: string; fields: DocumentBodyFieldLayout[] }

export type DocumentLayout = {
  paperSize: 'A4' | 'LETTER' | 'LEGAL'
  orientation: 'PORTRAIT' | 'LANDSCAPE'
  marginTop: number
  marginRight: number
  marginBottom: number
  marginLeft: number
  fontSizePt: number
  columns: 1 | 2
  logoData?: string | null
  blocks: PrintBlock[]
  bodySections?: DocumentBodySectionLayout[] | null
}

export type DocumentField = { key: string; en: string; ar: string; type: string }
export type DocumentType = {
  type: DocumentKind; en: string; ar: string; customerScoped: boolean; fields: DocumentField[]
  bodySections?: DocumentBodySection[]
}
export type Template = {
  id: string; type: DocumentKind; name: string; customerId?: string | null; customerName?: string | null
  version: number; publishedVersion?: number | null; updatedAt: string | null
  variant?: boolean; master?: boolean; nameAr?: string | null; layout: DocumentLayout
}
export type PrintDefaults = Partial<Record<DocumentKind, string>>
export type DesignerContext = {
  types: DocumentType[]; templates: Template[]; canPublish: boolean
  canSetPrintDefaults?: boolean; printDefaults?: PrintDefaults; printDefaultNames?: Partial<Record<DocumentKind, string>>
}
export type Lookup = { id: string; reference: string; description?: string | null }
export type Draft = { type: DocumentKind; name: string; customerId: string; layout: DocumentLayout }
export type Translate = (en: string, ar: string) => string

export const defaultLayout = (): DocumentLayout => ({
  paperSize: 'A4', orientation: 'PORTRAIT', marginTop: 14, marginRight: 13, marginBottom: 17, marginLeft: 13,
  fontSizePt: 9, columns: 2, blocks: [{ kind: 'CONTENT' }],
})
export function toDraft(template: Template): Draft {
  const { bodySections, ...layout } = template.layout
  return {
    type: template.type,
    name: template.name,
    customerId: template.customerId ?? '',
    layout: { ...layout, ...(bodySections?.length ? { bodySections } : {}) },
  }
}
export const lookupLabel = (row: Lookup) => row.description ? row.reference + ' · ' + row.description : row.reference

export const blockNames: Record<BlockKind, [string, string]> = {
  CONTENT: ['Transaction body', 'محتوى المعاملة'],
  TEXT: ['Custom text', 'نص مخصص'],
  FIELD: ['Transaction field', 'حقل المعاملة'],
  LOGO: ['Logo or image', 'شعار أو صورة'],
  PAGE_BREAK: ['Page break', 'فاصل صفحة'],
  LINE: ['Divider line', 'خط فاصل'],
  BOX: ['Text box', 'مربع نص'],
  LINK: ['Web link', 'رابط ويب'],
  SIGNATURE: ['Signature line', 'سطر التوقيع'],
  TABLE: ['Related records table', 'جدول السجلات المرتبطة'],
}

export const formatNames: Record<BlockFormat, [string, string]> = {
  DEFAULT: ['Default', 'افتراضي'],
  DATE_SHORT: ['Short date', 'تاريخ مختصر'],
  DATE_LONG: ['Long date', 'تاريخ طويل'],
  DATE_ISO: ['ISO date (YYYY-MM-DD)', 'تاريخ بنظام ISO'],
  NUMBER_0: ['Whole number', 'رقم صحيح'],
  NUMBER_2: ['Two decimal places', 'منزلتان عشريتان'],
  CURRENCY: ['Amount with currency', 'مبلغ مع العملة'],
}

export function formatChoices(field?: DocumentField): BlockFormat[] {
  switch (field?.type) {
    case 'DATE':
    case 'DATETIME':
    case 'DATE_TIME':
    case 'TIME':
      return ['DEFAULT', 'DATE_SHORT', 'DATE_LONG', 'DATE_ISO']
    case 'MONEY':
    case 'CURRENCY':
      return ['DEFAULT', 'CURRENCY', 'NUMBER_0', 'NUMBER_2']
    case 'NUMBER':
      return ['DEFAULT', 'NUMBER_0', 'NUMBER_2']
    default:
      return ['DEFAULT']
  }
}

export function templateStatus(template: Template, l: Translate) {
  if (template.master) return l('Shared master', 'قالب رئيسي مشترك')
  if (!template.publishedVersion) return template.variant ? l('Draft copy', 'نسخة مسودة') : l('Draft', 'مسودة')
  if (template.variant) return template.publishedVersion === template.version
    ? l('Published copy', 'نسخة منشورة') : l('Published copy with draft changes', 'نسخة منشورة مع تغييرات مسودة')
  return template.publishedVersion === template.version ? l('Published', 'منشور') : l('Published with draft changes', 'منشور مع تغييرات مسودة')
}

export function validateDraft(draft: Draft, l: Translate, forPreview = false): string | undefined {
  if (!forPreview && !draft.name.trim()) return l('Enter a template name.', 'أدخل اسم القالب.')
  const { blocks, fontSizePt, marginTop, marginRight, marginBottom, marginLeft } = draft.layout
  const validInteger = (value: number, min: number, max: number) => Number.isInteger(value) && value >= min && value <= max
  if (!validInteger(fontSizePt, 8, 16)) return l('Set the base font size to 8–16 pt in Page setup.', 'اضبط حجم الخط الأساسي بين 8 و16 نقطة في إعداد الصفحة.')
  if ([marginTop, marginRight, marginBottom, marginLeft].some(margin => !validInteger(margin, 6, 40))) {
    return l('Set each margin to 6–40 mm in Page setup.', 'اضبط كل هامش بين 6 و40 مم في إعداد الصفحة.')
  }
  if (blocks.filter(block => block.imageData).length > 4) {
    return l('Use up to four block images per template.', 'استخدم ما يصل إلى أربع صور في عناصر القالب.')
  }
  for (const [index, block] of blocks.entries()) {
    const number = index + 1
    const mode = block.positionMode ?? 'FLOW'
    if (mode === 'ABSOLUTE' && (block.widthMm == null || block.heightMm == null)) {
      return l(`Set the width and height of block ${number}.`, `حدد عرض العنصر ${number} وارتفاعه.`)
    }
    if (mode === 'ANCHORED' && !block.anchorId) {
      return l(`Choose an anchor for block ${number}.`, `اختر مرساة للعنصر ${number}.`)
    }
    if (mode !== 'FLOW' || block.widthMm != null || block.heightMm != null) {
      const { width, height } = printableSize(draft.layout)
      const span = mode !== 'FLOW' || block.kind === 'TABLE' ? draft.layout.columns : block.span ?? 1
      const widthLimit = span < draft.layout.columns ? width / 2 - 2 : width
      const x = mode === 'FLOW' ? 0 : block.xMm ?? 0
      const y = mode === 'FLOW' ? 0 : block.yMm ?? (mode === 'ANCHORED' ? 4 : 0)
      const w = block.widthMm ?? 1
      const h = block.heightMm ?? 1
      if (![x, y, w, h].every(Number.isFinite) || x < 0 || (mode !== 'RELATIVE' && y < 0) ||
          w < 1 || h < 1 || x + w > widthLimit + .00001 || Math.abs(y) + h > height + .00001) {
        return l(`Keep block ${number} within the printable area.`, `أبقِ العنصر ${number} ضمن مساحة الطباعة.`)
      }
      if ([x, y, w, h].some(value => Math.abs(value * 100 - Math.round(value * 100)) > .00001)) {
        return l(`Use up to two decimal places for block ${number} measurements.`, `استخدم منزلتين عشريتين على الأكثر في قياسات العنصر ${number}.`)
      }
    }
    if (block.fontSizePt != null && !validInteger(block.fontSizePt, 8, 24)) {
      return l(`Set the font size in block ${number} to 8–24 pt.`, `اضبط حجم الخط في العنصر ${number} بين 8 و24 نقطة.`)
    }
    if (block.kind === 'PAGE_BREAK' && (index === 0 || index === blocks.length - 1 || blocks[index - 1].kind === 'PAGE_BREAK')) {
      return l('Place each page break between two other blocks.', 'ضع كل فاصل صفحة بين عنصرين آخرين.')
    }
    if (block.kind === 'TEXT' && !block.textEn?.trim() && !block.textAr?.trim()) {
      return l(`Enter English or Arabic text in block ${number}.`, `أدخل نصاً إنجليزياً أو عربياً في العنصر ${number}.`)
    }
    if (block.kind === 'FIELD' && !block.field) return l(`Select a data field in block ${number}.`, `اختر حقل بيانات في العنصر ${number}.`)
    if (block.kind === 'LINK' && !isWebLink(block.linkUrl)) {
      return l(`Enter a valid web address in block ${number}.`, `أدخل عنوان ويب صالحاً في العنصر ${number}.`)
    }
    if (block.kind === 'TABLE' && !block.tableSection) {
      return l(`Choose related records in block ${number}.`, `اختر السجلات المرتبطة في العنصر ${number}.`)
    }
    if (block.kind === 'LOGO' && !block.imageData && !draft.layout.logoData) {
      return l(`Upload an image for block ${number} or use the logo from Page setup.`, `ارفع صورة للعنصر ${number} أو استخدم الشعار من إعداد الصفحة.`)
    }
    if (block.visibleWhen?.operator === 'EQUALS' && !block.visibleWhen.value?.trim()) {
      return l(`Enter a comparison value in block ${number}.`, `أدخل قيمة المقارنة في العنصر ${number}.`)
    }
  }
}

function isWebLink(value?: string | null) {
  if (!value || !/^https?:\/\//i.test(value.trim()) || /\s|\\/.test(value.trim())) return false
  try {
    const address = new URL(value.trim())
    return !!address.hostname && !address.username && !address.password
  } catch {
    return false
  }
}

export async function prepareLogo(file: File, l: Translate) {
  if (!['image/png', 'image/jpeg'].includes(file.type) || file.size > 512 * 1024 || !file.size) {
    throw new Error(l('Choose a PNG or JPEG image up to 512 KB.', 'اختر صورة PNG أو JPEG لا يزيد حجمها على 512 كيلوبايت.'))
  }
  const image = await createImageBitmap(file).catch(() => {
    throw new Error(l('This image could not be opened.', 'تعذر فتح هذه الصورة.'))
  })
  try {
    const scale = Math.min(1, 720 / Math.max(image.width, image.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(image.width * scale))
    canvas.height = Math.max(1, Math.round(image.height * scale))
    const context = canvas.getContext('2d')
    if (!context) throw new Error(l('Image processing is unavailable.', 'معالجة الصور غير متوفرة.'))
    context.drawImage(image, 0, 0, canvas.width, canvas.height)
    const logo = canvas.toDataURL(file.type, 0.9)
    if (logo.length > 699052) throw new Error(l('Choose a smaller logo image.', 'اختر صورة شعار أصغر.'))
    return logo
  } finally {
    image.close()
  }
}

export const displayField = (metadata: { en: string; ar: string } | undefined, locale: Locale) =>
  metadata ? label(locale, metadata.en, metadata.ar) : undefined
