import { useEffect, useRef, useState } from 'react'
import type { DragEvent, ReactNode } from 'react'
import { ApiError, csrfToken } from './api'
import { EntryDrawer } from './entry-drawer'
import { GridTable } from './grid-table'
import { documentLocale, errorText, formattedNumber, label } from './transport-model'
import type { Locale } from './transport-model'
import { Empty, TextField } from './transport-ui'
import './bulk-excel-import.css'

type Issue = { cell: string | null; field: string | null; code: string; severity: 'ERROR' | 'WARNING'; message: string | null }
type ReviewRow = { sheet: string; row: number; reference: string | null; summary: string | null; issues: Issue[] }
type Receipt = { id: string; reference: string }
type Report = { fileIssue: string | null; rows: ReviewRow[]; created: Receipt[] }
type Copy = [string, string]
type Progress = { phase: 'connecting' | 'uploading' | 'processing'; percent?: number }

async function uploadWorkbook(url: string, file: File, signal: AbortSignal, onProgress: (progress: Progress) => void) {
  const token = await csrfToken(signal)
  signal.throwIfAborted()
  return new Promise<Report>((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    const abort = () => xhr.abort()
    xhr.open('POST', url)
    xhr.responseType = 'json'
    xhr.setRequestHeader('X-XSRF-TOKEN', token)
    xhr.upload.onprogress = event => onProgress({
      phase: 'uploading',
      percent: event.lengthComputable ? Math.min(100, Math.floor(event.loaded / event.total * 100)) : undefined,
    })
    xhr.upload.onload = () => onProgress({ phase: 'processing' })
    xhr.onload = () => {
      if (xhr.status >= 200 && xhr.status < 300 && xhr.response) resolve(xhr.response as Report)
      else reject(new ApiError(xhr.status, typeof xhr.response?.detail === 'string' ? xhr.response.detail : undefined))
    }
    xhr.onerror = () => reject(new ApiError(0))
    xhr.onabort = () => reject(new DOMException('Workbook upload aborted', 'AbortError'))
    xhr.onloadend = () => signal.removeEventListener('abort', abort)
    const payload = new FormData()
    payload.set('file', file)
    signal.addEventListener('abort', abort, { once: true })
    onProgress({ phase: 'uploading', percent: 0 })
    xhr.send(payload)
  })
}

const messages: Record<string, Copy> = {
  FILE_SIZE: ['Choose a non-empty Excel workbook up to 4 MB.', 'اختر مصنف Excel غير فارغ بحجم لا يتجاوز ٤ ميغابايت.'],
  INVALID_FILE_TYPE: ['Save the file as an .xlsx workbook.', 'احفظ الملف كمصنف بصيغة ‎.xlsx.'],
  INVALID_WORKBOOK: ['Excel could not read this workbook. Download a fresh template and try again.', 'تعذرت قراءة المصنف. نزّل قالباً جديداً وحاول مرة أخرى.'],
  WORKBOOK_LIMIT: ['This workbook is too large to process in one batch. Split it into smaller files.', 'هذا المصنف كبير جداً. قسّمه إلى ملفات أصغر.'],
  ROW_LIMIT: ['This workbook exceeds the row limit. Split it into smaller files.', 'يتجاوز المصنف الحد الأقصى للصفوف. قسّمه إلى ملفات أصغر.'],
  MISSING_SHEET: ['A required worksheet is missing. Check the template sheet names.', 'إحدى أوراق العمل المطلوبة مفقودة. تحقّق من أسماء أوراق القالب.'],
  UNEXPECTED_SHEET: ['Remove any extra worksheets and keep the sheets supplied in the template.', 'أزل أوراق العمل الإضافية واحتفظ بأوراق القالب.'],
  INVALID_HEADER: ['Keep the template column headers. Check for renamed, duplicate or missing headings.', 'احتفظ برؤوس أعمدة القالب. تحقّق من العناوين المعاد تسميتها أو المكررة أو المفقودة.'],
  VALUE_WITHOUT_HEADER: ['Some data appears in a column without a template header.', 'توجد بيانات في عمود بلا عنوان من القالب.'],
  FORMULA_NOT_ALLOWED: ['Replace formulas with their values, then upload the workbook again.', 'استبدل الصيغ بقيمها ثم أعد رفع المصنف.'],
  CELL_ERROR: ['Fix any Excel errors in the cells before uploading.', 'صحّح أخطاء Excel في الخلايا قبل الرفع.'],
  REQUIRED: ['Enter a value.', 'أدخل قيمة.'],
  UNKNOWN_CUSTOMER: ['Use an active customer code in this branch.', 'استخدم رمز عميل نشط في هذا الفرع.'],
  UNKNOWN_MASTER: ['Use an active master record code in this branch.', 'استخدم رمز بيانات أساسية نشطاً في هذا الفرع.'],
  UNKNOWN_CONTRACT: ['Use a contract for this customer in this branch.', 'استخدم عقداً لهذا العميل في هذا الفرع.'],
  INCOMPATIBLE_MASTERS: ['Check that the master codes are compatible for this order.', 'تحقّق من توافق رموز البيانات الأساسية لهذا الطلب.'],
  INVALID_VALUE: ['Enter a value supported by the template.', 'أدخل قيمة يدعمها القالب.'],
  TOO_LONG: ['Shorten this value.', 'اختصر هذه القيمة.'],
  NUMBER_OUT_OF_RANGE: ['Check the numeric range and decimal precision.', 'تحقّق من نطاق الرقم وعدد المنازل العشرية.'],
  INVALID_NUMBER: ['Enter a number without separators or currency symbols.', 'أدخل رقماً دون فواصل أو رموز للعملة.'],
  INVALID_DATE: ['Use an Excel date or YYYY-MM-DD.', 'استخدم تاريخ Excel أو التنسيق YYYY-MM-DD.'],
  INVALID_DATE_TIME: ['Use an Excel date and time or YYYY-MM-DD HH:mm in the branch time zone.', 'استخدم تاريخ Excel ووقته أو التنسيق YYYY-MM-DD HH:mm بتوقيت الفرع.'],
  INVALID_BOOLEAN: ['Enter TRUE or FALSE.', 'أدخل TRUE أو FALSE.'],
  INVALID_STATEMENT: ['Enter the fuel card provider, statement reference, and a valid date range.',
    'أدخل مزود بطاقة الوقود ومرجع الكشف وفترة صالحة.'],
  DUPLICATE_STATEMENT: ['This provider and statement reference have already been imported.', 'سبق استيراد هذا الكشف لهذا المزود.'],
  DELIVERY_BEFORE_PICKUP: ['Enter a delivery time on or after pickup.', 'أدخل موعد تسليم يوافق موعد الاستلام أو يليه.'],
  PAST_PICKUP: ['Pickup is before today in the selected branch.', 'موعد الاستلام يسبق تاريخ اليوم في الفرع المحدد.'],
  DUPLICATE_IN_FILE: ['This key appears more than once in the workbook.', 'يظهر هذا الرمز أو المرجع أكثر من مرة في المصنف.'],
  ALREADY_EXISTS: ['This record already exists in the branch.', 'هذا السجل موجود بالفعل في الفرع.'],
  UNKNOWN_PROJECT_KEY: ['Use a project key from the Projects worksheet.', 'استخدم رمز مشروع من ورقة Projects.'],
}

function downloadIssues(rows: ReviewRow[], phrase: (issue: Issue) => string, headers: string[]) {
  const csvCell = (value: string) => {
    const safe = /^[\s]*[=+@\-\t\r]/.test(value) ? "'" + value : value
    return '"' + safe.replaceAll('"', '""') + '"'
  }
  const lines = [headers, ...rows.flatMap(row => row.issues.map(issue => [
    row.sheet, String(row.row), issue.cell ?? '', issue.field ?? '', issue.severity, issue.code, phrase(issue),
  ]))]
  const url = URL.createObjectURL(new Blob(['\uFEFF', lines.map(line => line.map(csvCell).join(',')).join('\r\n')],
    { type: 'text/csv;charset=utf-8' }))
  const download = document.createElement('a')
  download.href = url
  download.download = 'tmsOne.ai-import-validation.csv'
  download.click()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

export function BulkExcelImport({ base, locale, title, description, onClose, onImported, kind, fields, parameters,
  canValidate = true, csvVisibility, commitLabel }: {
  base: string; locale: Locale; title: string; description: string; onClose: () => void
  onImported: (records: Receipt[]) => void; kind?: string
  fields?: ReactNode; parameters?: Record<string, string>; canValidate?: boolean
  csvVisibility?: { visible: boolean; onChange: (visible: boolean) => void }
  commitLabel?: string
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const [file, setFile] = useState<File>()
  const [result, setResult] = useState<{ requestKey: string; report: Report }>()
  const [busy, setBusy] = useState<'review' | 'commit'>()
  const [progress, setProgress] = useState<Progress>()
  const [error, setError] = useState('')
  const [dragging, setDragging] = useState(false)
  const [filter, setFilter] = useState<'all' | 'issues'>('all')
  const [query, setQuery] = useState('')
  const [selected, setSelected] = useState<{ requestKey: string; row: ReviewRow; issue: Issue }>()
  const filePicker = useRef<HTMLInputElement>(null)
  const progressPanel = useRef<HTMLDivElement>(null)
  const reviewHeading = useRef<HTMLHeadingElement>(null)
  const pending = useRef<AbortController | null>(null)
  const language = documentLocale(locale)
  const templateQuery = new URLSearchParams({ locale: language, ...(kind ? { kind } : {}) }).toString()
  const queryParams = new URLSearchParams({ ...parameters, locale: language, ...(kind ? { kind } : {}) }).toString()
  const requestKey = base + '?' + queryParams
  const report = result?.requestKey === requestKey ? result.report : undefined
  const selectedIssue = selected?.requestKey === requestKey ? selected : undefined
  const receipt = report?.created ?? []
  const rows = report?.rows ?? []
  const emptyTemplate = report && !rows.length && !receipt.length && (!report.fileIssue || report.fileIssue === 'EMPTY_FILE')
  const errors = rows.filter(row => row.issues.some(issue => issue.severity === 'ERROR')).length
  const warnings = rows.filter(row => row.issues.some(issue => issue.severity === 'WARNING')).length
  const canCommit = canValidate && !busy && !!rows.length && !errors && !report?.fileIssue && !receipt.length
  const isValidating = busy === 'review' && progress?.phase === 'processing'
  const stage = receipt.length || busy === 'commit' ? 3 : isValidating || report ? 2 : 1
  const needle = query.trim().toLocaleLowerCase(locale)
  const visible = rows.filter(row => (filter === 'all' || row.issues.length) &&
    (!needle || [row.sheet, String(row.row), row.reference, row.summary, ...row.issues.map(issue => issue.cell)]
      .some(value => value?.toLocaleLowerCase(locale).includes(needle))))
  function phrase(code: string, detail?: string | null) {
    const message = messages[code]
    if (detail) return detail
    return message ? l(...message) : l('Check the workbook and try again.', 'تحقّق من المصنف وحاول مرة أخرى.')
  }

  useEffect(() => () => pending.current?.abort(), [])
  useEffect(() => { setResult(undefined); setSelected(undefined); setError('') }, [requestKey])
  useEffect(() => { if (busy) progressPanel.current?.scrollIntoView({ block: 'nearest' }) }, [busy])
  useEffect(() => { if (report && !busy) reviewHeading.current?.focus() }, [report, busy])

  function choose(next?: File) {
    if (!next || busy) return
    setFile(undefined)
    setResult(undefined)
    setError('')
    setSelected(undefined)
    setFilter('all')
    setQuery('')
    if (!next.name.toLowerCase().endsWith('.xlsx')) { setError(phrase('INVALID_FILE_TYPE')); return }
    if (!next.size || next.size > 4 * 1024 * 1024) { setError(phrase('FILE_SIZE')); return }
    setFile(next)
  }

  function drop(event: DragEvent<HTMLElement>) {
    event.preventDefault()
    setDragging(false)
    if (busy) return
    if (event.dataTransfer.files.length > 1) {
      setFile(undefined)
      setResult(undefined)
      setSelected(undefined)
      setError(l('Choose one workbook at a time.', 'اختر مصنفاً واحداً في كل مرة.'))
      return
    }
    choose(event.dataTransfer.files[0])
  }

  async function request(action: 'review' | 'commit') {
    if (!file || pending.current || !canValidate || action === 'commit' && !canCommit) return
    const abort = new AbortController()
    pending.current = abort
    setBusy(action)
    setProgress({ phase: 'connecting' })
    setError('')
    setSelected(undefined)
    if (action === 'review') setResult(undefined)
    try {
      const report = await uploadWorkbook(base + '/' + action + '?' + queryParams, file, abort.signal, setProgress)
      setResult({ requestKey, report })
      if (report.created.length) onImported(report.created)
    } catch (reason) {
      if (!abort.signal.aborted) setError(errorText(reason, locale))
    } finally {
      pending.current = null
      if (!abort.signal.aborted) {
        setBusy(undefined)
        setProgress(undefined)
      }
    }
  }

  return <EntryDrawer title={title} description={description} onClose={onClose} wide busy={!!busy}>
    <div className="bulk-excel" data-excel-import="">
      <ol className="bulk-excel__steps" aria-label={l('Import steps', 'خطوات الاستيراد')}>
        {[l('Upload', 'رفع'), l('Validate', 'تحقّق'), l('Import', 'استيراد')].map((step, index) =>
          <li aria-current={stage === index + 1 ? 'step' : undefined} data-complete={stage > index + 1 || undefined} key={step}>
            <span aria-hidden="true">{stage > index + 1 ? '✓' : formattedNumber(index + 1, locale)}</span>{step}
          </li>)}
      </ol>
      {busy && progress && <div className="bulk-excel__progress" data-phase={progress.phase} ref={progressPanel}>
        <div className="bulk-excel__progress-label">
          <strong role="status">{progress.phase === 'connecting' ? l('Preparing upload…', 'جارٍ تجهيز الرفع…')
            : progress.phase === 'uploading' ? l('Uploading workbook…', 'جارٍ رفع المصنف…')
              : busy === 'review' ? l('Validating workbook on the server…', 'جارٍ التحقّق من المصنف على الخادم…')
                : l('Importing validated records…', 'جارٍ استيراد السجلات التي تم التحقّق منها…')}</strong>
          {progress.percent !== undefined && <span>{new Intl.NumberFormat(locale, { style: 'percent' }).format(progress.percent / 100)}</span>}
        </div>
        <progress max={100} value={progress.percent} aria-label={progress.phase === 'uploading'
          ? l('File upload progress', 'تقدّم رفع الملف') : l('Workbook processing', 'معالجة المصنف')} />
      </div>}
      {!receipt.length && <>
        <section className="bulk-excel__source">
          <div className="bulk-excel__source-actions">
            <h3>{l('Excel workbook', 'مصنف Excel')}</h3>
            <a className="secondary" href={base + '/template.xlsx?' + templateQuery}>{l('Download template', 'تنزيل القالب')}</a>
          </div>
          {fields && <fieldset className="bulk-excel__fields" disabled={!!busy}>{fields}</fieldset>}
          <div className="bulk-excel__drop" data-dragging={dragging || undefined}
          onDragOver={event => { event.preventDefault(); if (!busy) setDragging(true) }}
          onDragLeave={() => setDragging(false)} onDrop={drop}>
          <span className="bulk-excel__upload-icon" aria-hidden="true">{file ? '✓' : '↑'}</span>
          <strong><bdi>{file?.name ?? l('Drop an Excel workbook here', 'أفلت مصنف Excel هنا')}</bdi></strong>
          <small>{file
            ? new Intl.NumberFormat(locale, { style: 'unit', unit: 'kilobyte', maximumFractionDigits: 1 }).format(file.size / 1024)
            : l('Use the .xlsx template for this screen · up to 4 MB', 'استخدم قالب ‎.xlsx لهذه الشاشة · حتى ٤ ميغابايت')}</small>
          <input aria-label={l('Excel workbook', 'مصنف Excel')} type="file" accept=".xlsx" ref={filePicker} hidden disabled={!!busy}
            onChange={event => { choose(event.currentTarget.files?.[0]); event.currentTarget.value = '' }} />
          <button className="secondary" type="button" disabled={!!busy} onClick={() => filePicker.current?.click()}>
            {file ? l('Replace workbook', 'استبدال المصنف') : l('Choose workbook', 'اختر مصنفاً')}
          </button>
          </div>
          {csvVisibility && <details className="bulk-excel__options">
            <summary>{l('Import options', 'خيارات الاستيراد')}</summary>
            <label>
              <input type="checkbox" checked={csvVisibility.visible} disabled={!!busy}
                onChange={event => csvVisibility.onChange(event.currentTarget.checked)} />
              {l('Show CSV imports', 'إظهار استيراد CSV')}
            </label>
            <small>{l('Applies to Orders, Rates & Contracts and Fuel in this browser.',
              'ينطبق على الطلبات والأسعار والعقود والوقود في هذا المتصفح.')}</small>
          </details>}
        </section>
      </>}
      {(error || report?.fileIssue && !emptyTemplate) && <p role="alert" className="tr-error">{error || phrase(report?.fileIssue ?? '')}</p>}
      {emptyTemplate && !error && <p role="status" className="tr-note">{l(
        'This template has no records. Add at least one row, save the workbook, then upload it again.',
        'هذا القالب لا يحتوي على سجلات. أضف صفاً واحداً على الأقل، واحفظ المصنف، ثم أعد رفعه.',
      )}</p>}
      {!!receipt.length && <>
        <p className="tr-success" role="status">{l(
          `${formattedNumber(receipt.length, locale)} records imported.`,
          `تم استيراد ${formattedNumber(receipt.length, locale)} من السجلات.`,
        )}</p>
        <ul className="bulk-excel__receipts">{receipt.map(row => <li key={row.id}><bdi>{row.reference}</bdi></li>)}</ul>
      </>}
      {!!rows.length && !receipt.length && <>
        <dl className="bulk-excel__metrics">{[
          { tone: 'neutral', label: l('Rows checked', 'الصفوف المفحوصة'), value: rows.length },
          { tone: 'valid', label: l('Valid rows', 'الصفوف الصالحة'), value: rows.length - errors },
          { tone: 'error', label: l('Rows with errors', 'الصفوف التي بها أخطاء'), value: errors },
          { tone: 'warning', label: l('Rows with warnings', 'الصفوف التي بها تحذيرات'), value: warnings },
        ].map(metric => <div key={metric.tone} data-tone={metric.tone}>
          <dt>{metric.label}</dt><dd>{formattedNumber(metric.value, locale)}</dd>
        </div>)}</dl>
        <section className="bulk-excel__review" aria-label={l('Validation preview', 'معاينة التحقّق')}>
          <h3 ref={reviewHeading} tabIndex={-1}>{l('Validation preview', 'معاينة التحقّق')}</h3>
          <div className="bulk-excel__filters tr-actions">
            <TextField title={l('Search validation results', 'البحث في نتائج التحقّق')} type="search" value={query}
              onChange={event => setQuery(event.currentTarget.value)} />
            <button type="button" className="secondary" aria-pressed={filter === 'issues'}
              onClick={() => setFilter(value => value === 'all' ? 'issues' : 'all')}>{l('Issues only', 'المشكلات فقط')}</button>
            {(errors > 0 || warnings > 0) && <button className="secondary" type="button" onClick={() =>
              downloadIssues(rows, issue => phrase(issue.code, issue.message), [
                l('Sheet', 'الورقة'), l('Row', 'الصف'), l('Cell', 'الخلية'), l('Field', 'الحقل'), l('Severity', 'الدرجة'),
                l('Code', 'الرمز'), l('Message', 'الرسالة'),
              ])}>{l('Download validation report', 'تنزيل تقرير التحقّق')}</button>}
          </div>
          {selectedIssue && <div className="bulk-excel__cell" role="region" aria-label={l('Excel location', 'الموقع في Excel')}>
            <strong><bdi>{selectedIssue.row.sheet}!{selectedIssue.issue.cell}</bdi></strong>
            <span>{phrase(selectedIssue.issue.code, selectedIssue.issue.message)}</span>
            <small>{l('Enter the cell address in Excel’s Name Box to jump to it.', 'أدخل عنوان الخلية في مربع الاسم في Excel للانتقال إليها.')}</small>
            <button className="small-button" type="button" onClick={() => setSelected(undefined)}>{l('Close', 'إغلاق')}</button>
          </div>}
          {visible.length ? <div className="table-scroll bulk-excel__table"><GridTable gridId="excel-import-review" pagination>
            <thead><tr>{[
              l('Sheet / row', 'الورقة / الصف'), l('Reference', 'المرجع'), l('Record', 'السجل'), l('Result', 'النتيجة'),
            ].map(heading => <th scope="col" key={heading}>{heading}</th>)}</tr></thead>
            <tbody>{visible.map(row => <tr key={row.sheet + '/' + row.row}>
              <td data-grid-value={row.row}><bdi>{row.sheet}</bdi> · {formattedNumber(row.row, locale)}</td>
              <td><bdi>{row.reference || '—'}</bdi></td><td>{row.summary || '—'}</td>
              <td>{row.issues.length ? <ul>{row.issues.map((issue, index) =>
                <li key={index} data-severity={issue.severity}>
                  {issue.cell && <><button type="button" className="text-button" onClick={() => setSelected({ requestKey, row, issue })}>
                    <bdi>{issue.cell}</bdi>
                  </button>{' · '}</>}{phrase(issue.code, issue.message)}
                </li>)}</ul> : l('Valid', 'صالح')}</td>
            </tr>)}</tbody>
          </GridTable></div> : <Empty locale={locale} />}
        </section>
        {errors > 0 && <p className="tr-note">{l('Correct the highlighted cells, then upload and validate the workbook again.',
          'صحّح الخلايا المحددة ثم أعد رفع المصنف والتحقّق منه.')}</p>}
      </>}
      <footer className="entry-actions bulk-excel__footer">
        <button type="button" className="secondary" onClick={onClose} disabled={!!busy}>
          {receipt.length ? l('Done', 'تم') : l('Cancel', 'إلغاء')}
        </button>
        {!receipt.length && <>
          <button type="button" className="secondary" disabled={!file || !canValidate || !!busy}
            onClick={() => void request('review')}>{l('Validate workbook', 'التحقّق من المصنف')}</button>
          <button type="button" className="primary" disabled={!canCommit}
            onClick={() => void request('commit')}>{commitLabel ?? l('Import records', 'استيراد السجلات')}</button>
        </>}
      </footer>
    </div>
  </EntryDrawer>
}
