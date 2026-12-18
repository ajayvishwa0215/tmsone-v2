import { useEffect, useState } from 'react'
import { ApiError, api, csrfToken } from './api'
import { PageLayoutEditor, DocumentBlocksEditor } from './document-designer-editor'
import { DocumentPrintDefaults } from './document-print-defaults'
import { RecordHistoryButton } from './record-history'
import { defaultLayout, displayField, lookupLabel, templateStatus, toDraft, validateDraft } from './document-designer-model'
import type { DesignerContext, DocumentType, Draft, Lookup, Template, Translate } from './document-designer-model'
import { Block, Empty, SelectField, TextField } from './transport-ui'
import { body, documentLocale, errorText, label } from './transport-model'
import type { DocumentLocale, Locale } from './transport-model'
import './document-designer.css'

type Tab = 'setup' | 'blocks' | 'preview'
const tabNames: Record<Tab, [string, string]> = {
  setup: ['Page setup', 'إعداد الصفحة'], blocks: ['Layout canvas', 'لوحة التخطيط'], preview: ['Print preview', 'معاينة الطباعة'],
}
const initialDraft = (type: Draft['type']): Draft => ({ type, name: '', customerId: '', layout: defaultLayout() })

export function DocumentDesignerWorkspace({ tenantId, branchId, locale, revision, permissions }: {
  tenantId: string; branchId: string; locale: Locale; revision: number; permissions: string[]
}) {
  const base = `/api/v1/tenants/${tenantId}/branches/${branchId}/digital/document-designer`
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [context,setContext] = useState<DesignerContext>()
  const [selected,setSelected] = useState<Template>()
  const [draft,setDraft] = useState<Draft>()
  const [tab,setTab] = useState<Tab>('setup')
  const [filter,setFilter] = useState('')
  const [reload,setReload] = useState(0)
  const [editorRevision,setEditorRevision] = useState(0)
  const [busy,setBusy] = useState(false)
  const [loadError,setLoadError] = useState('')
  const [error,setError] = useState('')
  const [notice,setNotice] = useState('')
  const [copyName,setCopyName] = useState<string>()
  const [livePreview,setLivePreview] = useState(false)
  const [showTemplateList,setShowTemplateList] = useState(true)
  const [showPrintDefaults,setShowPrintDefaults] = useState(false)

  useEffect(() => {
    const abort = new AbortController()
    api<DesignerContext>(base, { signal: abort.signal }).then(result => {
      if (!abort.signal.aborted) { setContext(result); setLoadError('') }
    }).catch(reason => {
      if (!abort.signal.aborted) setLoadError(errorText(reason, locale))
    })
    return () => abort.abort()
  }, [base,locale,reload,revision])

  const type = context?.types.find(row => row.type === draft?.type)
  const dirty = !!draft && JSON.stringify(draft) !== JSON.stringify(selected ? toDraft(selected) : initialDraft(draft.type))
  const protectedStandard = !!selected?.master || !!selected?.publishedVersion && !selected.variant
  const templateName = (template: Template) => template.master && locale === 'ar' ? template.nameAr ?? template.name : template.name
  const allowDiscard = () => !dirty || window.confirm(l('Discard unsaved template changes?', 'هل تريد تجاهل تغييرات القالب غير المحفوظة؟'))

  function open(template?: Template) {
    if (!context?.types[0] || !allowDiscard()) return
    setSelected(template)
    setShowPrintDefaults(false)
    setDraft(template ? toDraft(template) : initialDraft(context.types[0].type))
    setEditorRevision(value => value + 1)
    setTab('setup')
    setLivePreview(false)
    setCopyName(undefined)
    setError('')
    setNotice('')
  }

  function accept(saved: Template) {
    setSelected(saved)
    setDraft(toDraft(saved))
    setCopyName(undefined)
    setContext(current => current && {
      ...current, templates: [...current.templates.filter(item => item.id !== saved.id), saved],
    })
  }

  async function saveDraft(asCopy = false) {
    if (!draft || busy) return
    if (asCopy ? !selected || copyName === undefined : protectedStandard) return
    const name = asCopy ? copyName!.trim() : draft.name.trim()
    const invalid = validateDraft({ ...draft, name }, l)
    if (invalid) { setError(invalid); return }
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const { layout } = draft
      const saved = selected
        ? await api<Template>(base + '/' + selected.id + (asCopy ? '/copy' : ''),
          body(asCopy ? 'POST' : 'PUT', { name, version: selected.version, layout }))
        : await api<Template>(base, body('POST', { type: draft.type, name, customerId: draft.customerId || null, layout }))
      accept(saved)
      setNotice(asCopy ? l('Saved as a separate template. The copy belongs to this organisation and branch.',
        'تم الحفظ كقالب مستقل ضمن هذه المؤسسة وهذا الفرع.') : l('Draft saved.', 'تم حفظ المسودة.'))
    } catch (reason) {
      setError(failureText(reason, locale, l))
    } finally {
      setBusy(false)
    }
  }

  async function publication(action: 'publish' | 'unpublish') {
    if (!selected || selected.master || busy || dirty) return
    const active = context?.templates.find(item => !item.master && !item.variant && item.id !== selected.id && item.type === selected.type &&
      (item.customerId ?? null) === (selected.customerId ?? null) && !!item.publishedVersion)
    const confirmation = selected.variant
      ? action === 'publish'
        ? l('Publish this copy for separate PDF printing?', 'هل تريد نشر هذه النسخة للطباعة المستقلة؟')
        : l('Remove the published copy from printing?', 'هل تريد إزالة النسخة المنشورة من الطباعة؟')
      : action === 'publish'
      ? active
        ? l(`Publish this version and replace “${active.name}” in this print scope?`, `هل تريد نشر هذا الإصدار واستبدال «${active.name}» في نطاق الطباعة هذا؟`)
        : l('Publish this version for the selected branch and customer scope?', 'هل تريد نشر هذا الإصدار للفرع ونطاق العميل المحددين؟')
      : l('Remove this template from active printing?', 'هل تريد إزالة هذا القالب من الطباعة النشطة؟')
    if (!window.confirm(confirmation)) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const result = await api<Template>(`${base}/${selected.id}/${action}`, body('POST', { version: selected.version }))
      accept(result)
      setReload(value => value + 1)
      setNotice(action === 'publish' ? l('Template published.', 'تم نشر القالب.') : l('Template unpublished.', 'تم إلغاء نشر القالب.'))
    } catch (reason) {
      setError(failureText(reason, locale, l))
    } finally {
      setBusy(false)
    }
  }

  async function reloadSelected() {
    if (!allowDiscard()) return
    setBusy(true)
    setError('')
    setNotice('')
    try {
      const latest = await api<DesignerContext>(base)
      const saved = latest.templates.find(item => item.id === selected?.id)
      setContext(latest)
      setSelected(saved)
      setDraft(saved ? toDraft(saved) : !selected && draft ? initialDraft(draft.type) : undefined)
      setCopyName(undefined)
      setEditorRevision(value => value + 1)
      setLoadError('')
    } catch (reason) {
      setError(errorText(reason, locale))
    } finally {
      setBusy(false)
    }
  }

  const templates = context?.templates.filter(item => !filter || item.type === filter) ?? []
  const templateGroups = [
    { key: 'branch', title: l('This branch', 'هذا الفرع'), items: templates.filter(item => !item.master)
      .sort((a,b) => (b.updatedAt ?? '').localeCompare(a.updatedAt ?? '')) },
    { key: 'shared', title: l('Master templates', 'القوالب الرئيسية'), items: templates.filter(item => item.master) },
  ]
  const defaultsVisible = showPrintDefaults && !!context?.canSetPrintDefaults
  const listVisible = tab !== 'blocks' || showTemplateList
  return <div className="tr-workspace dd-workspace" data-register-visible={listVisible}>
    {listVisible && <Block title={l('Templates', 'القوالب')} className="dd-register" actions={<button type="button" className="primary"
      disabled={!context?.types.length || busy} onClick={() => open()}>{l('New template', 'قالب جديد')}</button>}>
      {loadError && <><p className="tr-error" role="alert">{loadError}</p>
        <button type="button" className="small-button" onClick={() => setReload(value => value + 1)}>{l('Retry', 'إعادة المحاولة')}</button></>}
      {!context && !loadError && <Empty locale={locale}>{l('Loading templates…', 'جارٍ تحميل القوالب…')}</Empty>}
      {context && <>
        {context.canSetPrintDefaults && <button type="button" className="secondary dd-defaults-toggle"
          aria-haspopup="dialog" aria-expanded={defaultsVisible} disabled={busy}
          onClick={() => setShowPrintDefaults(true)}>{l('Print defaults', 'إعدادات الطباعة الافتراضية')}</button>}
        <SelectField title={l('Filter by document type', 'تصفية حسب نوع المستند')} value={filter} onChange={event => setFilter(event.target.value)}>
          <option value="">{l('All document types', 'كل أنواع المستندات')}</option>
          {context.types.map(item => <option value={item.type} key={item.type}>{l(item.en, item.ar)}</option>)}
        </SelectField>
        {templates.length ? templateGroups.filter(group => group.items.length).map(group => <section className="dd-template-group" key={group.key}>
          <h3>{group.title}</h3>
          <ul className="dd-template-list">{group.items.map(item => <li key={item.id}>
            <button type="button" aria-pressed={selected?.id === item.id} disabled={busy || selected?.id === item.id} onClick={() => open(item)}>
              <strong>{templateName(item)}</strong>
              <small>{item.master ? l('All organisations', 'جميع المؤسسات') :
                <>{displayField(context.types.find(row => row.type === item.type), locale)} · {item.customerName || l('Branch scope', 'نطاق الفرع')}</>}</small>
              <span className="dd-template-status" data-published={!!item.publishedVersion}>{templateStatus(item,l)}</span>
              {context.printDefaults?.[item.type] === item.id && <span className="dd-template-default">
                {l('Organisation default', 'افتراضي المؤسسة')}
              </span>}
            </button>
          </li>)}</ul>
        </section>) : <Empty locale={locale}>{filter ? l('No templates for this document type.', 'لا توجد قوالب لهذا النوع من المستندات.')
          : l('Create your first print template for this branch.', 'أنشئ أول قالب طباعة لهذا الفرع.')}</Empty>}
      </>}
    </Block>}
    <div className="dd-editor prototype-form">
      {draft && type ? <>
        <Block title={selected ? templateName(selected) : l('New template', 'قالب جديد')} actions={selected && !selected.master && <RecordHistoryButton
          base={base} kind="TEMPLATE" id={selected.id} locale={locale} title={selected.name}
          enabled={permissions.includes('digital.configure') && permissions.includes('audit.history')} />}
          text={selected && !selected.master ? l(`Saved version ${selected.version}${selected.publishedVersion ? ` · Published version ${selected.publishedVersion}` : ''}`,
            `الإصدار المحفوظ ${selected.version}${selected.publishedVersion ? ` · الإصدار المنشور ${selected.publishedVersion}` : ''}`) : undefined}>
          <div className="dd-toolbar">
            <nav className="dd-tabs" aria-label={l('Designer sections', 'أقسام المصمم')}>
              {(Object.keys(tabNames) as Tab[]).map(value => <button key={value} type="button" aria-pressed={tab === value} disabled={busy}
                onClick={() => { setTab(value); setError('') }}>{l(...tabNames[value])}</button>)}
            </nav>
            {tab === 'blocks' && <div className="tr-actions dd-view-controls">
              <button type="button" className="secondary dd-live-toggle" aria-pressed={livePreview} onClick={() => setLivePreview(open => !open)}>
                {l('Live preview', 'المعاينة المباشرة')}
              </button>
              <button type="button" className="secondary" aria-pressed={!showTemplateList} onClick={() => setShowTemplateList(open => !open)}>
                {l('Focus canvas', 'التركيز على لوحة التخطيط')}
              </button>
            </div>}
            {dirty && <small className="dd-help">{l('Unsaved changes', 'تغييرات غير محفوظة')}</small>}
          </div>
          {selected?.master ? <p className="dd-help">{l(
            'This master is shared across organisations. Save a new template to keep your changes in this organisation and branch.',
            'هذا القالب الرئيسي مشترك بين المؤسسات. احفظ قالباً جديداً للاحتفاظ بتغييراتك ضمن هذه المؤسسة وهذا الفرع.')}</p> : protectedStandard && <p className="dd-help">{l(
            'Published standard. Save layout changes as a new template.',
            'القالب القياسي منشور. احفظ تغييرات التخطيط كقالب جديد.')}</p>}
        </Block>
        <fieldset className="dd-editing" key={editorRevision} disabled={busy}>
          {tab === 'setup' && <>
            <Block title={l('Template details', 'تفاصيل القالب')}>
              <div className="dd-fields">
                <TextField title={l('Template name', 'اسم القالب')} value={selected?.master ? templateName(selected) : draft.name} maxLength={120} required readOnly={protectedStandard}
                  onChange={event => setDraft(current => current && ({ ...current, name: event.target.value }))} />
                <SelectField title={l('Document type', 'نوع المستند')} value={draft.type} disabled={!!selected}
                  onChange={event => {
                    const next = event.target.value as Draft['type']
                    if (next === draft.type) return
                    setDraft({ ...draft, type: next, customerId: '', layout: {
                      ...draft.layout, bodySections: undefined,
                      blocks: draft.layout.blocks.map(block => ({
                        ...block, field: undefined, format: undefined, visibleWhen: undefined,
                        tableSection: undefined, tableFields: undefined,
                      })),
                    } })
                  }}>
                  {context?.types.map(item => <option value={item.type} key={item.type}>{l(item.en, item.ar)}</option>)}
                </SelectField>
              </div>
              {type.customerScoped && <CustomerScope key={type.type + (selected?.id ?? '')} base={base} locale={locale} l={l}
                currentId={draft.customerId} template={selected} onChange={id => setDraft(current => current && ({ ...current, customerId: id }))} />}
            </Block>
            <PageLayoutEditor layout={draft.layout} l={l} locale={locale} onChange={update =>
              setDraft(current => current && ({ ...current, layout: update(current.layout) }))} />
          </>}
          {tab === 'blocks' && <div className="dd-design" data-live={livePreview}>
            {livePreview && <LiveDocumentPreview key={draft.type} base={base} draft={draft} l={l} locale={locale} />}
            <div className="dd-design-editor"><DocumentBlocksEditor base={base} layout={draft.layout} type={type} l={l} locale={locale} onChange={update =>
              setDraft(current => current && ({ ...current, layout: update(current.layout) }))} /></div>
          </div>}
          {tab === 'preview' && <DocumentPreview base={base} draft={draft} type={type} locale={locale} l={l}
            publishedId={selected?.publishedVersion ? selected.id : undefined} />}
        </fieldset>
        <div className="panel dd-actions">
          {notice && <p className="tr-success" role="status">{notice}</p>}
          {error && <p className="tr-error" role="alert">{error}</p>}
          <div className="dd-action-row">
            <button type="button" className="secondary" disabled={busy} onClick={() => void reloadSelected()}>{l('Reload template', 'إعادة تحميل القالب')}</button>
            <div className="tr-actions">
              {context?.canPublish && !selected?.master && !!selected?.publishedVersion && <button type="button" className="secondary" disabled={busy || dirty}
                onClick={() => void publication('unpublish')}>{l('Unpublish', 'إلغاء النشر')}</button>}
              {context?.canPublish && selected && !selected.master && selected.publishedVersion !== selected.version && <button type="button" className="secondary" disabled={busy || dirty}
                onClick={() => void publication('publish')}>{l('Publish version', 'نشر الإصدار')}</button>}
              {selected && copyName === undefined && <button type="button" className={protectedStandard ? 'primary' : 'secondary'}
                disabled={busy} onClick={() => {
                  setCopyName(templateName(selected).slice(0, 108) + l(' (copy)', ' (نسخة)'))
                  setError('')
                  setNotice('')
                }}>{l('Save as new template', 'حفظ كقالب جديد')}</button>}
              {!protectedStandard && <button type="button" className="primary" disabled={busy || !!selected && !dirty}
                onClick={() => void saveDraft()}>{l('Save draft', 'حفظ المسودة')}</button>}
            </div>
          </div>
          {copyName !== undefined && <form className="dd-copy-form" onSubmit={event => {
            event.preventDefault()
            void saveDraft(true)
          }}>
            <TextField title={l('New template name', 'اسم القالب الجديد')} value={copyName} maxLength={120}
              onChange={event => setCopyName(event.target.value)} autoFocus required disabled={busy} />
            <div className="tr-actions">
              <button type="button" className="secondary" disabled={busy}
                onClick={() => { setCopyName(undefined); setError('') }}>{l('Cancel', 'إلغاء')}</button>
              <button type="submit" className="primary" disabled={busy || !copyName.trim()}>{l('Save copy', 'حفظ النسخة')}</button>
            </div>
          </form>}
        </div>
      </> : <Block title={l('Print templates', 'قوالب الطباعة')}>
        <Empty locale={locale}>{l('Open a saved template or create one to set up its layout.', 'افتح قالباً محفوظاً أو أنشئ قالباً لإعداد تخطيطه.')}</Empty>
      </Block>}
    </div>
    {defaultsVisible && context && <DocumentPrintDefaults base={base} context={context} locale={locale} initialType={selected?.type}
      templateName={templateName} onClose={() => setShowPrintDefaults(false)}
      onSave={printDefaults => setContext(current => current && ({ ...current, printDefaults }))} />}
  </div>
}

function failureText(reason: unknown, locale: Locale, l: Translate) {
  const message = errorText(reason, locale)
  return reason instanceof ApiError && reason.status === 409
    ? message + ' ' + l('Reload the template to review the latest saved version.', 'أعد تحميل القالب لمراجعة أحدث إصدار محفوظ.')
    : message
}

function useLookup(path: string | undefined, locale: Locale) {
  const [rows,setRows] = useState<Lookup[]>([])
  const [loading,setLoading] = useState(false)
  const [error,setError] = useState('')
  useEffect(() => {
    if (!path) return
    const abort = new AbortController()
    setLoading(true)
    setError('')
    const timer = setTimeout(() => {
      api<Lookup[]>(path, { signal: abort.signal }).then(result => {
        if (!abort.signal.aborted) setRows(result)
      }).catch(reason => {
        if (!abort.signal.aborted) { setRows([]); setError(errorText(reason, locale)) }
      }).finally(() => {
        if (!abort.signal.aborted) setLoading(false)
      })
    }, 200)
    return () => { clearTimeout(timer); abort.abort() }
  }, [path,locale])
  return { rows, loading, error }
}

async function previewRequest(base: string, draft: Draft, recordId: string, locale: DocumentLocale, signal: AbortSignal, page?: number,
    templateId?: string) {
  const options = { credentials: 'same-origin' as const, signal }
  const response = templateId
    ? await fetch(base + '/' + templateId + '/pdf?' + new URLSearchParams({ recordId, locale }), options)
    : await fetch(base + (page === undefined ? '/preview' : '/preview-page?' + new URLSearchParams({ page: String(page) })), {
      ...options, method: 'POST',
      headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': await csrfToken(signal),
        Accept: (page === undefined ? 'application/pdf' : 'image/png') + ', application/problem+json' },
      body: JSON.stringify({ type: draft.type, recordId, locale, layout: draft.layout }),
    })
  if (!response.ok) {
    const problem = await response.json().catch(() => null) as { detail?: unknown } | null
    throw new ApiError(response.status, typeof problem?.detail === 'string' ? problem.detail : undefined)
  }
  return response
}

function LiveDocumentPreview({ base, draft, l, locale }: { base: string; draft: Draft; l: Translate; locale: Locale }) {
  const [query,setQuery] = useState('')
  const [selection,setSelection] = useState<Lookup>()
  const [language,setLanguage] = useState(() => documentLocale(locale))
  const [page,setPage] = useState(1)
  const [zoom,setZoom] = useState(100)
  const [image,setImage] = useState<{ url: string; page: number; pages: number }>()
  const [loadingPage,setLoadingPage] = useState(false)
  const [error,setError] = useState('')
  const [outputAction,setOutputAction] = useState<'PDF' | 'PRINT'>()
  const { rows, loading, error: lookupError } = useLookup(base + '/records?' + new URLSearchParams({ type: draft.type, q: query }), locale)
  const record = selection ?? (!query.trim() && !loading ? rows[0] : undefined)
  const visible = record && !rows.some(row => row.id === record.id) ? [record, ...rows] : rows
  const recordId = record?.id
  const validationError = validateDraft(draft,l,true)

  useEffect(() => {
    if (!recordId || validationError) return
    const abort = new AbortController()
    const timer = setTimeout(async () => {
      setLoadingPage(true)
      setError('')
      try {
        const response = await previewRequest(base,draft,recordId,language,abort.signal,page)
        const blob = await response.blob()
        if (abort.signal.aborted) return
        if (blob.type !== 'image/png') throw new Error(l('The preview page could not be displayed.', 'تعذر عرض صفحة المعاينة.'))
        const current = Number(response.headers.get('X-TmsOne-Preview-Page')) || 1
        const total = Number(response.headers.get('X-TmsOne-Preview-Pages')) || 1
        setImage({ url: URL.createObjectURL(blob), page: current, pages: total })
      } catch (reason) {
        if (!abort.signal.aborted) setError(errorText(reason,locale))
      } finally {
        if (!abort.signal.aborted) setLoadingPage(false)
      }
    },350)
    return () => { clearTimeout(timer); abort.abort() }
  },[base,draft.layout,draft.type,language,locale,page,recordId,validationError])

  useEffect(() => () => { if (image) URL.revokeObjectURL(image.url) },[image])

  async function output(action: 'PDF' | 'PRINT') {
    if (!record || validationError || outputAction) return
    const printTab = action === 'PRINT' ? window.open('', '_blank') : null
    if (action === 'PRINT' && !printTab) {
      setError(l('Allow the print tab to open or download the PDF.', 'اسمح بفتح علامة تبويب الطباعة أو نزّل ملف PDF.'))
      return
    }
    if (printTab) printTab.opener = null
    setOutputAction(action)
    setError('')
    try {
      const response = await previewRequest(base,draft,record.id,language,AbortSignal.timeout(30_000))
      const blob = await response.blob()
      if (blob.type !== 'application/pdf') throw new Error(l('The preview did not return a PDF.', 'لم تُرجع المعاينة ملف PDF.'))
      const url = URL.createObjectURL(blob)
      window.setTimeout(() => URL.revokeObjectURL(url),60_000)
      if (printTab) {
        if (!printTab.closed) printTab.location.replace(url)
      } else {
        const link = document.createElement('a')
        link.href = url
        link.download = record.reference.replaceAll(/[^a-zA-Z0-9_-]/g,'-') + '-preview-' + language + '.pdf'
        link.click()
      }
    } catch (reason) {
      printTab?.close()
      setError(errorText(reason,locale))
    } finally {
      setOutputAction(undefined)
    }
  }
  const displayPage = image?.page ?? 1
  const formatter = new Intl.NumberFormat(locale)
  const previewWidth = (draft.layout.orientation === 'LANDSCAPE' ? 720 : 390) * zoom / 100
  return <Block className="dd-live" title={l('Live print preview', 'معاينة الطباعة المباشرة')}
    text={l('Uses a sample transaction. The preview updates after you edit the layout.', 'تستخدم المعاينة معاملة نموذجية وتتحدث عند تعديل التخطيط.')}>
    <div className="dd-fields dd-live-fields">
      <TextField title={l('Find a preview transaction', 'ابحث عن معاملة للمعاينة')} type="search" value={query} maxLength={120}
        onChange={event => setQuery(event.target.value)} />
      <SelectField title={l('Preview transaction', 'معاملة المعاينة')} value={recordId ?? ''} onChange={event => {
        setSelection(visible.find(row => row.id === event.target.value))
        setPage(1)
        setImage(undefined)
      }}>
        <option value="" disabled>{l('Select a transaction', 'اختر معاملة')}</option>
        {visible.map(row => <option key={row.id} value={row.id}>{lookupLabel(row)}</option>)}
      </SelectField>
      <SelectField title={l('Preview language', 'لغة المعاينة')} value={language} onChange={event => {
        setLanguage(event.target.value === 'ar' ? 'ar' : 'en')
        setPage(1)
      }}>
        <option value="en">English</option><option value="ar">العربية</option>
      </SelectField>
    </div>
    <div className="dd-live-tools tr-actions">
      <button className="small-button" type="button" disabled={loadingPage || displayPage <= 1}
        onClick={() => setPage(displayPage - 1)}>{l('Previous page', 'الصفحة السابقة')}</button>
      <span>{l('Page', 'الصفحة')} {formatter.format(displayPage)} / {formatter.format(image?.pages ?? 1)}</span>
      <button className="small-button" type="button" disabled={loadingPage || displayPage >= (image?.pages ?? 1)}
        onClick={() => setPage(displayPage + 1)}>{l('Next page', 'الصفحة التالية')}</button>
      <button className="small-button" type="button" disabled={zoom <= 60} onClick={() => setZoom(zoom - 20)}
        aria-label={l('Zoom out preview', 'تصغير المعاينة')}>−</button>
      <button className="small-button" type="button" onClick={() => setZoom(100)}>{l('Fit preview', 'ملاءمة المعاينة')} · {formatter.format(zoom)}%</button>
      <button className="small-button" type="button" disabled={zoom >= 200} onClick={() => setZoom(zoom + 20)}
        aria-label={l('Zoom in preview', 'تكبير المعاينة')}>+</button>
      <button className="small-button" type="button" disabled={!record || !!validationError || !!outputAction}
        onClick={() => void output('PDF')}>{l('Download PDF', 'تنزيل ملف PDF')}</button>
      <button className="small-button" type="button" disabled={!record || !!validationError || !!outputAction}
        onClick={() => void output('PRINT')}>{l('Open PDF to print', 'افتح ملف PDF للطباعة')}</button>
    </div>
    {(lookupError || error || validationError) && <p role="alert" className="tr-error">{lookupError || validationError || error}</p>}
    {(outputAction || !validationError && (loadingPage || loading)) && <p role="status" className="dd-help">
      {outputAction ? l('Preparing PDF…', 'جارٍ تجهيز ملف PDF…') : l('Updating preview…', 'جارٍ تحديث المعاينة…')}</p>}
    {image && recordId && !validationError && <div className="dd-live-page" aria-busy={loadingPage}>
      <img src={image.url} style={{ width: zoom + '%', maxWidth: previewWidth }} alt={l('Rendered print page', 'صفحة الطباعة المعروضة')} />
    </div>}
    {!recordId && !loading && !lookupError && <Empty locale={locale}>{l('Choose a transaction to preview this template.', 'اختر معاملة لمعاينة هذا القالب.')}</Empty>}
  </Block>
}

function CustomerScope({ base, currentId, template, locale, l, onChange }: {
  base: string; currentId: string; template?: Template; locale: Locale; l: Translate; onChange: (id: string) => void
}) {
  const [query,setQuery] = useState('')
  const [chosen,setChosen] = useState<Lookup>()
  const { rows, loading, error } = useLookup(template ? undefined : base + '/customers?' + new URLSearchParams({ q: query }), locale)
  const displayed = chosen && chosen.id === currentId && !rows.some(row => row.id === chosen.id) ? [chosen, ...rows] : rows
  if (template) return <p className="dd-help">{l('Print scope', 'نطاق الطباعة')} · {template.master
    ? l('Shared across organisations', 'مشترك بين المؤسسات')
    : template.customerName || l('Branch default', 'افتراضي الفرع')}</p>
  return <>
    <div className="dd-fields dd-customer">
      <TextField title={l('Find a customer', 'ابحث عن عميل')} value={query} type="search" maxLength={120}
        onChange={event => setQuery(event.target.value)} />
      <SelectField title={l('Print scope', 'نطاق الطباعة')} value={currentId} onChange={event => {
        const next = event.target.value
        setChosen(displayed.find(row => row.id === next))
        onChange(next)
      }}>
        <option value="">{l('Branch default', 'افتراضي الفرع')}</option>
        {displayed.map(row => <option key={row.id} value={row.id}>{lookupLabel(row)}</option>)}
      </SelectField>
    </div>
    {loading && <p role="status" className="dd-help">{l('Searching customers…', 'جارٍ البحث عن العملاء…')}</p>}
    {error && <p role="alert" className="tr-error">{error}</p>}
  </>
}

function DocumentPreview({ base, draft, type, locale, l, publishedId }: {
  base: string; draft: Draft; type: DocumentType; locale: Locale; l: Translate; publishedId?: string
}) {
  const [query,setQuery] = useState('')
  const [chosen,setChosen] = useState<Lookup>()
  const [previewLocale,setPreviewLocale] = useState(() => documentLocale(locale))
  const [pdf,setPdf] = useState<string>()
  const [requested,setRequested] = useState<{ record: Lookup; locale: DocumentLocale; templateId?: string }>()
  const [busy,setBusy] = useState(false)
  const [error,setError] = useState('')
  const { rows, loading, error: lookupError } = useLookup(base + '/records?' + new URLSearchParams({ type: type.type, q: query }), locale)
  const visible = chosen && !rows.some(row => row.id === chosen.id) ? [chosen, ...rows] : rows

  useEffect(() => {
    if (!requested) return
    const abort = new AbortController()
    let url: string | undefined
    async function generate({ record, locale: language, templateId }: NonNullable<typeof requested>) {
      setBusy(true)
      setPdf(undefined)
      setError('')
      try {
        const response = await previewRequest(base,draft,record.id,language,abort.signal,undefined,templateId)
        const blob = await response.blob()
        if (abort.signal.aborted) return
        if (blob.type.split(';')[0] !== 'application/pdf') throw new Error(l('The preview did not return a PDF.', 'لم تُرجع المعاينة ملف PDF.'))
        url = URL.createObjectURL(blob)
        setPdf(url)
      } catch (reason) {
        if (!abort.signal.aborted) setError(errorText(reason, locale))
      } finally {
        if (!abort.signal.aborted) setBusy(false)
      }
    }
    void generate(requested)
    return () => { abort.abort(); if (url) URL.revokeObjectURL(url) }
  }, [base,draft.layout,locale,requested,type.type])

  return <Block title={l('Print preview', 'معاينة الطباعة')} text={l('Choose a transaction to generate a PDF with your current layout.', 'اختر معاملة لإنشاء ملف PDF بالتخطيط الحالي.')}>
    <form onSubmit={event => {
      event.preventDefault()
      if (!chosen || busy || loading) return
      const invalid = validateDraft(draft, l, true)
      if (invalid) { setError(invalid); return }
      setRequested({ record: chosen, locale: previewLocale })
    }}>
      <div className="dd-fields">
        <TextField title={l('Find a transaction', 'ابحث عن معاملة')} type="search" value={query} disabled={busy} maxLength={120}
          onChange={event => setQuery(event.target.value)} />
        <SelectField title={l('Transaction', 'المعاملة')} value={chosen?.id ?? ''} disabled={busy}
          onChange={event => {
            setChosen(visible.find(row => row.id === event.target.value))
            setRequested(undefined)
            setPdf(undefined)
          }} required>
          <option value="">{l('Select a transaction', 'اختر معاملة')}</option>
          {visible.map(row => <option key={row.id} value={row.id}>{lookupLabel(row)}</option>)}
        </SelectField>
        <SelectField title={l('PDF language', 'لغة ملف PDF')} value={previewLocale} disabled={busy} onChange={event => {
          setPreviewLocale(event.target.value === 'ar' ? 'ar' : 'en')
          setRequested(undefined)
          setPdf(undefined)
        }}>
          <option value="en">English</option><option value="ar">العربية</option>
        </SelectField>
      </div>
      {lookupError && <p className="tr-error" role="alert">{lookupError}</p>}
      {loading && <p role="status" className="dd-help">{l('Searching transactions…', 'جارٍ البحث عن المعاملات…')}</p>}
      {!loading && !lookupError && !rows.length && <Empty locale={locale}>{l('No transactions match this search.', 'لا توجد معاملات تطابق هذا البحث.')}</Empty>}
      {error && <p className="tr-error" role="alert">{error}</p>}
      <div className="dd-preview-actions entry-actions">
        <button type="submit" className="primary" disabled={busy || loading || !chosen}>{busy ? l('Generating…', 'جارٍ الإنشاء…') : l('Generate preview', 'إنشاء المعاينة')}</button>
        {publishedId && <button type="button" className="secondary" disabled={busy || loading || !chosen}
          onClick={() => chosen && setRequested({ record: chosen, locale: previewLocale, templateId: publishedId })}>
          {l('Generate published PDF', 'إنشاء ملف PDF المنشور')}</button>}
        {pdf && requested && <>
          <a className="secondary" href={pdf} target="_blank" rel="noopener">{l('Open PDF to print', 'افتح ملف PDF للطباعة')}</a>
          <a className="small-button" href={pdf} download={
            `${requested.record.reference.replaceAll(/[^a-zA-Z0-9_-]/g, '-')}-${requested.templateId ? draft.name.replaceAll(/[^a-zA-Z0-9_-]/g, '-') : 'preview'}-${requested.locale}.pdf`}>
            {l('Download PDF', 'تنزيل ملف PDF')}
          </a>
        </>}
      </div>
    </form>
  </Block>
}
