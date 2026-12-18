import { ManualAnswer, isManualQuestion } from './manual-answer'
import { useEffect, useId, useRef, useState } from 'react'
import type { KeyboardEvent, ReactNode } from 'react'
import { ApiError } from './api'
import { appText } from './app-locale'
import { AssistantReadAloud, AssistantVoiceButton, AssistantVoiceStatus } from './assistant-voice'
import { useVoiceAutoSearch } from './assistant-voice-preferences'
import { AssistantActionPanel } from './ask-tmsone-actions'
import { understandAction, understandQuestion, type Kind, type Selection } from './dyna-question'
export { understandQuestion } from './dyna-question'
import { useControlRead } from './control-tower-detail'
import { localControlTime, shortDate } from './control-tower-model'
import { GridTable } from './grid-table'
import { choiceLabel, formattedNumber, label, statuses, type Locale } from './transport-model'
import { Status } from './transport-ui'
import { useAssistantDictation } from './use-assistant-dictation'
import './ask-tmsone.css'

type AssistantRequest = { text: string; spoken: boolean; automaticSelection?: Selection }
export type DynaChatActivity = 'idle' | 'starting' | 'listening' | 'transcribing' | 'checking'
type AssistantRow = {
  orderId?: string; orderRef?: string; tripId?: string; tripRef?: string; customer?: string
  origin?: string; destination?: string; status?: string; eta?: string; scheduledAt?: string
  delayMinutes?: number; delayBasis?: string; podAt?: string; podRef?: string; invoiceState?: string; invoiceRef?: string; orders?: number
  lastLocation?: string; lastUpdateAt?: string; positionAt?: string; latitude?: number; longitude?: number; positionStale?: boolean
}
type Result = { kind: Kind; asOf: string; timezone: string; from?: string; to?: string; total: number; rows: AssistantRow[] }
type QueryOutcome = { data?: Result; error?: unknown }
type Turn = { id: number; request: AssistantRequest; outcome?: QueryOutcome }
type Topic = { title: string; answer: string }
type Translator = (en: string, ar: string) => string
type AnswerLinks = {
  openOrder?: (id: string) => void; openTrip: (id: string) => void; openBilling?: () => void; openOrders?: () => void
  renderReadAloud?: (text: string) => ReactNode
}

const titleFor = (kind: Kind, l: Translator) => ({
  TRACKING: l('Order tracking', 'تتبع طلب النقل'),
  LATE: l('Shipments more than 30 minutes late', 'الشحنات المتأخرة أكثر من ٣٠ دقيقة'),
  UNBILLED: l('Signed deliveries awaiting invoice issue', 'عمليات التسليم الموقّعة بانتظار إصدار الفاتورة'),
  LANES: l('Top lanes by order count', 'أكثر المسارات نشاطًا حسب عدد الطلبات'),
})[kind]

function emptyResult(kind: Kind, l: Translator) {
  return ({
    TRACKING: l('No matching order or trip was found in this branch. Check the reference.', 'لم يُعثر على طلب أو رحلة مطابقة في هذا الفرع. تحقق من المرجع.'),
    LATE: l('No active shipments in this branch have a reportable delay over 30 minutes.', 'لا توجد شحنات نشطة في هذا الفرع بتأخير مسجل يتجاوز ٣٠ دقيقة.'),
    UNBILLED: l('No deliveries with a recorded receiver signature are waiting for invoice issue in this period.', 'لا توجد عمليات تسليم بتوقيع مستلم مسجل تنتظر إصدار فاتورة في هذه الفترة.'),
    LANES: l('No orders match the scheduled pickup period.', 'لا توجد طلبات تطابق فترة الاستلام المجدولة.'),
  })[kind]
}

function spokenResult({ kind, total, rows, timezone }: Result, locale: Locale) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const count = formattedNumber(total, locale)
  const first = rows[0]
  if (!first) return emptyResult(kind, l)
  if (kind === 'TRACKING' && locale === 'fr') {
    const subject = first.orderRef ? `La commande ${first.orderRef}` : `Le trajet ${first.tripRef}`
    return [
      first.status ? `${subject} a le statut « ${choiceLabel(statuses, first.status, locale)} »` : subject,
      first.orderRef && first.tripRef && `Trajet associé, ${first.tripRef}`,
      first.lastLocation && `Dernier arrêt enregistré, ${first.lastLocation}`,
      first.eta && `Arrivée prévue le ${localControlTime(first.eta, locale, timezone)}`,
    ].filter(Boolean).join('. ') + '.'
  }
  if (kind === 'TRACKING') return [first.orderRef, first.tripRef, first.status && choiceLabel(statuses, first.status, locale), first.lastLocation,
    first.eta && l('Estimated arrival', 'الوصول المتوقع') + ' ' + localControlTime(first.eta, locale, timezone)].filter(Boolean).join('. ')
  if (kind === 'LATE') return appText(locale,
    total === 1 ? 'One shipment is more than 30 minutes late.' : `${count} shipments are more than 30 minutes late.`,
    `عدد الشحنات المتأخرة لأكثر من ٣٠ دقيقة هو ${count}.`,
    total === 1 ? 'Une expédition a plus de trente minutes de retard.' : `${count} expéditions ont plus de trente minutes de retard.`)
  if (kind === 'UNBILLED') return appText(locale,
    total === 1 ? 'One signed delivery is awaiting an invoice.' : `${count} signed deliveries are awaiting an invoice.`,
    `عدد عمليات التسليم الموقّعة بانتظار الفاتورة هو ${count}.`,
    total === 1 ? 'Une livraison signée reste à facturer.' : `${count} livraisons signées restent à facturer.`)
  if (locale === 'fr') {
    const ranking = rows.slice(0, 5).map(row =>
      `De ${row.origin} à ${row.destination}, ${row.orders === 1 ? 'une commande' : formattedNumber(row.orders, locale) + ' commandes'}.`)
    return [rows.length > 5 ? 'Voici les cinq premières liaisons.' : 'Voici les liaisons les plus demandées.', ...ranking].join(' ')
  }
  return `${titleFor(kind, l)}. ${l('First lane', 'المسار الأول')} ${first.origin} ${l('to', 'إلى')} ${first.destination}.`
}

function queryError(error: unknown, l: Translator) {
  const status = error instanceof ApiError ? error.status : 0
  return status === 403 ? l('Your role does not allow this query.', 'دورك لا يتيح هذا الاستعلام.')
    : status === 400 ? l('Use 1–90 days and, for lanes, a top count of 1–20.', 'اختر من يوم إلى ٩٠ يومًا، ومن مسار واحد إلى ٢٠ مسارًا للترتيب.')
      : l('The query could not be completed. Try again.', 'تعذّر إكمال الاستعلام. حاول مرة أخرى.')
}

function QueryResult({ base, version, selection, locale, onSettled, ...links }: AnswerLinks & {
  base: string; version: number; selection: Selection; locale: Locale
  onSettled: (outcome: QueryOutcome) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const params = new URLSearchParams({ kind: selection.kind })
  if (selection.reference) params.set('reference', selection.reference)
  if (selection.days) params.set('days', String(selection.days))
  if (selection.limit) params.set('limit', String(selection.limit))
  if (selection.period) params.set('period', selection.period)
  const outcome = useControlRead<Result>(base + '/assistant?' + params, version)
  const reported = useRef<QueryOutcome | undefined>(undefined)
  useEffect(() => {
    if (!outcome || reported.current === outcome) return
    reported.current = outcome
    onSettled(outcome)
  }, [outcome, onSettled])
  if (outcome?.error) return <p role="alert" className="tr-error">{queryError(outcome.error, l)}</p>
  if (!outcome?.data) return <p role="status">{l('Checking branch records…', 'جارٍ التحقق من سجلات الفرع…')}</p>
  return <QueryAnswer {...links} result={outcome.data} locale={locale} />
}

function QueryAnswer({ result, locale, openOrder, openTrip, openBilling, openOrders, renderReadAloud }: AnswerLinks & {
  result: Result; locale: Locale
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const { kind, timezone, asOf, from, to, rows, total } = result
  const date = (value?: string) => localControlTime(value, locale, timezone)
  const num = (n?: number) => formattedNumber(n, locale)
  const title = titleFor(kind, l)
  const readout = spokenResult(result, locale)
  const steps = (row: AssistantRow) => <div className="ask-tmsone__actions">
    {row.orderId && openOrder && <button type="button" className="small-button" onClick={() => openOrder(row.orderId!)}>{l('Open tracking', 'فتح التتبع')}</button>}
    {row.tripId && <button type="button" className="small-button" onClick={() => openTrip(row.tripId!)}>{l('Open trip', 'فتح الرحلة')}</button>}
  </div>
  return <section className="ask-tmsone__answer" aria-label={title} data-assistant-kind={kind}>
    <div className="ask-tmsone__answer-head">
      <div><h3>{title}</h3>
        <p className="tr-note">{l('Selected branch', 'الفرع المحدد')} · {l('Checked', 'وقت التحقق')} <time dateTime={asOf}>{date(asOf)}</time>
          {from && to && <> · <bdi>{shortDate(from, locale)} – {shortDate(to, locale)}</bdi></>}</p></div>
      {renderReadAloud ? renderReadAloud(readout) : <AssistantReadAloud locale={locale} text={readout} />}
    </div>
    {!rows.length && <p>{emptyResult(kind, l)}</p>}
    {kind === 'TRACKING' && rows.length > 0 && <div className="ask-tmsone__tracking">
      {rows.map((row, index) => <article key={row.orderId ?? row.tripId ?? index} className="ask-tmsone__record">
        <div className="ask-tmsone__record-head"><strong><bdi>{[row.orderRef, row.tripRef].filter(Boolean).join(' · ')}</bdi></strong>
          {row.status && <Status value={row.status} locale={locale} />}</div>
        <dl>
          {row.customer && <div><dt>{l('Customer', 'العميل')}</dt><dd><bdi>{row.customer}</bdi></dd></div>}
          {(row.origin || row.destination) && <div><dt>{l('Lane', 'المسار')}</dt><dd><bdi>{[row.origin, row.destination].filter(Boolean).join(' → ')}</bdi></dd></div>}
          <div><dt>{l('Recorded trip ETA', 'الوصول المتوقع المسجّل للرحلة')}</dt><dd>{date(row.eta)}</dd></div>
          <div><dt>{l('Last recorded stop', 'آخر محطة مسجّلة')}</dt><dd><bdi>{row.lastLocation ?? '—'}</bdi></dd></div>
          <div><dt>{l('Last operational update', 'آخر تحديث تشغيلي')}</dt><dd>{date(row.lastUpdateAt)}</dd></div>
          {row.positionAt && <div><dt>{l('Last GPS position', 'آخر موقع عبر GPS')}</dt><dd><bdi>{row.latitude}, {row.longitude}</bdi> · {date(row.positionAt)}
            {row.positionStale && <> · {l('Older reading', 'قراءة قديمة')}</>}</dd></div>}
        </dl>
        {steps(row)}
      </article>)}
    </div>}
    {kind === 'LANES' && rows.length > 0 && <>
      <p className="tr-note">{l('Counts use scheduled pickup dates for orders beyond draft, excluding cancellations.', 'يعتمد العدد على تواريخ الاستلام المجدولة للطلبات التي تجاوزت مرحلة المسودة، باستثناء الطلبات الملغاة.')}</p>
      <div className="table-scroll"><GridTable gridId="assistant-lanes" className="ct-table">
        <thead><tr><th>{l('Pickup', 'الاستلام')}</th><th>{l('Delivery', 'التسليم')}</th><th>{l('Orders', 'الطلبات')}</th></tr></thead>
        <tbody>{rows.map(row => <tr key={JSON.stringify([row.origin, row.destination])}><td><bdi>{row.origin}</bdi></td>
          <td><bdi>{row.destination}</bdi></td><td data-grid-value={row.orders}>{num(row.orders)}</td></tr>)}</tbody>
      </GridTable></div>
      {openOrders && <button type="button" className="small-button" onClick={openOrders}>{l('Open Orders', 'فتح الطلبات')}</button>}
    </>}
    {(kind === 'LATE' || kind === 'UNBILLED') && rows.length > 0 && <>
      <p className="tr-note">{kind === 'LATE' ? l('Delay uses the recorded delivery promise and the latest applicable ETA or elapsed time.',
        'يستند التأخير إلى موعد التسليم المسجّل والوقت المتوقع المناسب أو الوقت المنقضي.')
        : l('Includes receiver-signed PODs without an issued invoice. Drafts are shown separately.',
          'يشمل إثباتات التسليم الموقّعة من المستلم دون فاتورة صادرة. تُعرض المسودات بشكل منفصل.')}</p>
      <div className="table-scroll"><GridTable gridId="assistant-deliveries" className="ct-table" pagination>
        <thead><tr><th>{l('Order / trip', 'الطلب / الرحلة')}</th><th>{l('Destination', 'الوجهة')}</th>
          <th>{kind === 'LATE' ? l('Delivery promise', 'موعد التسليم الموعود') : l('POD delivery time', 'وقت التسليم في الإثبات')}</th>
          <th>{kind === 'LATE' ? l('Delay', 'التأخير') : l('Invoice status', 'حالة الفاتورة')}</th><th>{l('Actions', 'الإجراءات')}</th></tr></thead>
        <tbody>{rows.map((row, index) => <tr key={row.orderId ?? index}><td><strong><bdi>{row.orderRef}</bdi></strong><small><bdi>{row.tripRef}</bdi></small></td>
          <td><bdi>{row.destination ?? '—'}</bdi></td><td>{date(kind === 'LATE' ? row.scheduledAt : row.podAt)}
            {row.podRef && <small><bdi>{row.podRef}</bdi></small>}</td>
          {kind === 'LATE' ? <td data-grid-value={row.delayMinutes}>{num(row.delayMinutes)} {l('min', 'دقيقة')}
            <small>{row.delayBasis === 'ETA' ? l('From ETA', 'حسب الوصول المتوقع') : l('Already overdue', 'تجاوز الموعد')}</small></td>
            : <td>{row.invoiceState && row.invoiceState !== 'NONE' ? <><Status value={row.invoiceState} locale={locale} />
              {row.invoiceRef && <small><bdi>{row.invoiceRef}</bdi></small>}</> : l('No invoice', 'لا توجد فاتورة')}</td>}
          <td>{steps(row)}</td></tr>)}</tbody>
      </GridTable></div>
      {kind === 'UNBILLED' && openBilling && <button type="button" className="small-button" onClick={openBilling}>{l('Open Customer Billing', 'فتح فوترة العملاء')}</button>}
    </>}
    {kind !== 'LANES' && total > rows.length && <p className="tr-note">{appText(locale, `Showing ${num(rows.length)} of ${num(total)} matches.`,
      `يُعرض ${num(rows.length)} من ${num(total)} نتيجة.`, `${num(rows.length)} résultats affichés sur ${num(total)}.`)}</p>}
  </section>
}

function requestIntent(request: AssistantRequest) {
  if (isManualQuestion(request.text)) return { guide: true }
  if (request.automaticSelection) return { selection: request.automaticSelection }
  const action = understandAction(request.text)
  return action ? { action } : { selection: understandQuestion(request.text) }
}

function answerMessage(request: AssistantRequest, selection: ReturnType<typeof understandQuestion>, topics: Topic[], l: Translator) {
  if (selection === 'REFERENCE_REQUIRED') return l('Enter an exact order, trip, or customer reference, for example TRP-8825.',
    'أدخل مرجع الطلب أو الرحلة أو العميل بدقة، مثل TRP-8825.')
  if (selection === 'DELAY_THRESHOLD') return l('This view lists shipments delayed by more than 30 minutes.',
    'يعرض هذا الخيار الشحنات المتأخرة أكثر من ٣٠ دقيقة.')
  const topic = topics.find(item => item.title.toLowerCase() === request.text.toLowerCase())
  return topic?.answer ?? l('Try an order or trip reference, delays over 30 minutes, signed PODs awaiting an invoice, or top lanes.',
    'جرّب مرجع طلب أو رحلة، أو التأخيرات فوق ٣٠ دقيقة، أو الإثباتات الموقّعة بانتظار الفوترة، أو أعلى المسارات.')
}

export function AskTmsOne({ base, version, locale, canBill, canDraft, openOrder, openTrip, openBilling, openOrders, navigateAction, topics,
  preferenceScope, variant = 'workspace', onSpokenAnswer, renderReadAloud, wakeSignal = 0, beforeVoiceInput, suspendVoice = false,
  drawerTools, drawerSettings, drawerNotice, onActivity }: AnswerLinks & {
  base: string; version: number; locale: Locale; canBill: boolean; topics: Topic[]; preferenceScope: string
  canDraft: boolean; navigateAction?: (screen: string,id?: string) => void
  variant?: 'workspace' | 'drawer'; onSpokenAnswer?: (text: string) => void; wakeSignal?: number
  beforeVoiceInput?: () => void; suspendVoice?: boolean; drawerTools?: ReactNode; drawerSettings?: ReactNode; drawerNotice?: ReactNode
  onActivity?: (activity: DynaChatActivity) => void
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const drawer = variant === 'drawer'
  const id = useId()
  const headingId = id + '-heading'
  const suggestionsId = id + '-suggestions'
  const [question, setQuestion] = useState('')
  const [turns, setTurns] = useState<Turn[]>([])
  const [resetVoiceStatus, setResetVoiceStatus] = useState(false)
  const [autoSearch, setAutoSearch] = useVoiceAutoSearch(preferenceScope)
  const input = useRef<HTMLInputElement>(null)
  const log = useRef<HTMLDivElement>(null)
  const nextTurn = useRef(0)
  const latestTurnId = useRef(0)
  const lastSpokenTurn = useRef(0)
  const handledWake = useRef(0)
  const voiceDraft = useRef<string | undefined>(undefined)

  function addTurn(request: AssistantRequest) {
    const turn = { id: ++nextTurn.current, request }
    latestTurnId.current = turn.id
    setTurns(previous => drawer ? [...previous.slice(-19), turn] : [turn])
    setQuestion(drawer ? '' : request.text)
    voiceDraft.current = undefined
  }

  const voice = useAssistantDictation({ base, locale, active: !suspendVoice, onTranscript: (text, readyToSearch) => {
    const automatic = autoSearch && readyToSearch
    if (automatic && isManualQuestion(text)) { addTurn({ text, spoken: true }); return 'searched' }
    const action = automatic ? understandAction(text) : undefined
    const query = automatic && !action ? understandQuestion(text) : undefined
    if (typeof query === 'object' && (query.kind !== 'UNBILLED' || canBill)) {
      addTurn({ text, spoken: true, automaticSelection: query })
      return 'searched'
    }
    setQuestion(text)
    voiceDraft.current = text
    if (!drawer) clearTurns()
    requestAnimationFrame(() => input.current?.focus())
    if (action && canDraft) return 'action-review'
  } })
  const dictating = voice.activity !== 'idle'
  const current = turns.at(-1)
  const intent = current ? requestIntent(current.request) : undefined
  const checking = !!(current && !current.outcome && typeof intent?.selection === 'object' &&
    (intent.selection.kind !== 'UNBILLED' || canBill))
  const wakeStarting = !suspendVoice && wakeSignal > 0 && handledWake.current !== wakeSignal && !voice.unavailable
  const activity: DynaChatActivity = voice.activity === 'listening' ? 'listening'
    : voice.activity === 'requesting' || wakeStarting ? 'starting'
    : voice.activity === 'finishing' ? 'transcribing' : checking ? 'checking' : 'idle'
  useEffect(() => { onActivity?.(activity) }, [onActivity, activity])
  const recent = l('Top 10 lanes by order count in the last 30 days', 'أعلى ١٠ مسارات حسب عدد الطلبات في آخر ٣٠ يومًا')
  const late = l('Show shipments more than 30 minutes late', 'اعرض الشحنات المتأخرة أكثر من ٣٠ دقيقة')
  const unbilled = l('Show signed PODs not yet invoiced from last week', 'اعرض إثباتات التسليم الموقّعة غير المفوترة من الأسبوع الماضي')
  const actions = [
    l('Prepare an order draft', 'إعداد مسودة طلب'),
    l('Consolidate loads', 'تجميع الحمولات'),
    l('Preview a route', 'معاينة المسار'),
    l('Draft a delay message', 'إعداد مسودة رسالة تأخير'),
  ]

  useEffect(() => {
    if (suspendVoice || !wakeSignal || handledWake.current === wakeSignal || !voice.enabled) return
    handledWake.current = wakeSignal
    if (!dictating) {
      setResetVoiceStatus(false)
      beforeVoiceInput?.()
      void voice.start()
    }
  }, [wakeSignal, voice.enabled, voice.start, dictating, beforeVoiceInput, suspendVoice])

  useEffect(() => {
    const conversation = log.current
    const newest = conversation?.querySelector('[data-dyna-turn]:last-of-type')
    if (conversation && newest) {
      conversation.scrollTop += newest.getBoundingClientRect().top - conversation.getBoundingClientRect().top
    }
  }, [current?.id])

  function clearTurns() {
    latestTurnId.current = 0
    setTurns([])
  }

  function submit(text: string, spoken = false) {
    if (!dictating && text.trim()) addTurn({ text: text.trim(), spoken })
  }

  function updateDraft(text: string) {
    voiceDraft.current = undefined
    setQuestion(text)
    if (!drawer) clearTurns()
  }

  const links = { openOrder, openTrip, openBilling, openOrders,
    renderReadAloud: dictating || suspendVoice ? () => null : renderReadAloud }
  function showAnswer(turn: Turn, active: boolean) {
    const { action, selection, guide } = requestIntent(turn.request)
    if (guide) return active ? <ManualAnswer key={[turn.id, base, locale, preferenceScope].join(':')}
      base={base} locale={locale} text={turn.request.text} renderReadAloud={links.renderReadAloud}
      onAnswer={answer => {
        if (turn.id === latestTurnId.current && turn.request.spoken && !dictating && !suspendVoice && lastSpokenTurn.current !== turn.id) {
          lastSpokenTurn.current = turn.id
          onSpokenAnswer?.(answer)
        }
      }} /> : <button type="button" className="small-button" disabled={dictating} onClick={() => submit(turn.request.text)}>
        {appText(locale, 'Show steps again', 'عرض الخطوات مجددًا', 'Revoir les étapes')}</button>
    if (action) return active ? null : <p>{l('Action request. Open Assistant approvals to view any submitted proposals.',
      'طلب إجراء. افتح موافقات المساعد لعرض أي مقترحات أُرسلت.')}</p>
    if (typeof selection !== 'object') return <p>{answerMessage(turn.request, selection, topics, l)}</p>
    if (selection.kind === 'UNBILLED' && !canBill) return <p role="alert" className="tr-error">
      {l('Billing view access is required for this query.', 'يتطلب هذا الاستعلام صلاحية عرض الفوترة.')}</p>
    if (active) return <QueryResult {...links} key={turn.id} base={base} version={version} selection={selection} locale={locale}
      onSettled={outcome => {
        if (turn.id !== latestTurnId.current) return
        if (drawer) setTurns(previous => previous.map(item => item.id === turn.id ? { ...item, outcome } : item))
        if (!dictating && !suspendVoice && turn.request.spoken && outcome.data && lastSpokenTurn.current !== turn.id && onSpokenAnswer) {
          lastSpokenTurn.current = turn.id
          onSpokenAnswer(spokenResult(outcome.data, locale))
        }
      }} />
    if (turn.outcome?.data) return <details className="dyna-chat__earlier-answer">
      <summary>{spokenResult(turn.outcome.data, locale)}</summary>
      <QueryAnswer {...links} result={turn.outcome.data} locale={locale} />
    </details>
    return <p>{turn.outcome?.error ? queryError(turn.outcome.error, l) : l('Search interrupted.', 'توقف البحث.')}</p>
  }

  const composer = <>
    <form className="ask-tmsone__query" onSubmit={event => {
      event.preventDefault()
      submit(question, voiceDraft.current === question)
    }}>
      <div className="ask-tmsone__question">
        <input className="field" ref={input} type="text" dir="auto" list={dictating ? undefined : suggestionsId}
          aria-label={l('Operations question', 'سؤال العمليات')} required maxLength={300} readOnly={dictating}
          placeholder={dictating ? '' : l(drawer ? 'Ask Dyna…' : 'Ask a transport operations question…', drawer ? 'اسأل داينا…' : 'اطرح سؤالاً عن عمليات النقل…')}
          value={dictating ? voice.preview : question} onChange={event => updateDraft(event.target.value)} />
        <AssistantVoiceButton voice={voice} locale={locale} beforeStart={() => {
          setResetVoiceStatus(false)
          beforeVoiceInput?.()
        }} />
      </div>
      <datalist id={suggestionsId}>{[late, recent, ...(canBill ? [unbilled] : []), ...(canDraft ? actions : []), ...topics.map(item => item.title)]
        .map(item => <option key={item} value={item} />)}</datalist>
      <button type="submit" className="primary" disabled={dictating}>{l('Ask', 'اسأل')}</button>
    </form>
    {!drawer && voice.enabled && <label className="ask-tmsone__voice-option">
      <input type="checkbox" data-voice-auto-search checked={autoSearch} disabled={dictating}
        onChange={event => setAutoSearch(event.target.checked)} />
      {l('Search automatically when I stop speaking', 'ابحث تلقائيًا عند توقفي عن الكلام')}
    </label>}
    <AssistantVoiceStatus voice={resetVoiceStatus ? { ...voice, outcome: undefined } : voice} locale={locale}
      showActivity={!drawerNotice} />
  </>

  const howTo = appText(locale, 'How do I track a shipment?', 'كيف أتتبع شحنة؟', 'Comment suivre une expédition ?')
  const suggestions = <>
    <div className="ask-tmsone__actions">
      <button type="button" className="small-button" disabled={dictating} onClick={() => submit(howTo)}>{howTo}</button>
      <button type="button" className="small-button" disabled={dictating} onClick={() => {
        updateDraft(l('Track order ', 'تتبع الطلب ')); input.current?.focus()
      }}>{l('Track an order or trip', 'تتبع طلبًا أو رحلة')}</button>
      <button type="button" className="small-button" disabled={dictating} onClick={() => submit(late)}>{l('Delays over 30 min', 'التأخير أكثر من ٣٠ دقيقة')}</button>
      {canBill && <button type="button" className="small-button" disabled={dictating} onClick={() => submit(unbilled)}>{l('Signed PODs awaiting invoice', 'إثباتات موقّعة بانتظار الفوترة')}</button>}
      <button type="button" className="small-button" disabled={dictating} onClick={() => submit(recent)}>{l('Top lanes', 'أعلى المسارات')}</button>
    </div>
    {canDraft && <div className="ask-tmsone__actions" role="group" aria-label={l('Prepare an action', 'إعداد إجراء')}>
      {actions.map(prompt => <button key={prompt} type="button" className="small-button" disabled={dictating} onClick={() => submit(prompt)}>{prompt}</button>)}
    </div>}
  </>

  const actionPanel = <AssistantActionPanel base={base} version={version} locale={locale} action={intent?.action}
    actionRun={current?.id} onNavigate={navigateAction} />

  function cancelVoiceOnEscape(event: KeyboardEvent<HTMLElement>) {
    if (event.key !== 'Escape' || !dictating) return
    event.preventDefault()
    event.stopPropagation()
    voice.cancel()
    input.current?.focus()
  }

  if (drawer) return <section className="dyna-chat" aria-label={l('Dyna chat', 'محادثة داينا')} data-dyna-chat
    onKeyDown={cancelVoiceOnEscape}>
    <div className="dyna-chat__top">
      <div className="dyna-chat__toolbar">
        {drawerTools}
        <div className="dyna-chat__toolbar-actions">
          <button className="small-button" data-dyna-new-chat type="button" onClick={() => {
            voice.cancel()
            setResetVoiceStatus(true)
            beforeVoiceInput?.()
            clearTurns()
            updateDraft('')
            input.current?.focus()
          }}>{appText(locale, 'New chat', 'محادثة جديدة', 'Nouvelle conversation')}</button>
          {drawerSettings}
        </div>
      </div>
      {drawerNotice}
    </div>
    <div className="dyna-chat__log" ref={log} role="log" aria-label={l('Conversation', 'المحادثة')} aria-relevant="additions">
      {turns.length === 0 && <div className="dyna-chat__greeting">
        <strong>{l('How can I help?', 'كيف يمكنني مساعدتك؟')}</strong>
        <p>{appText(locale, 'Ask about branch activity or try “How do I track a shipment?”', 'اسأل عن نشاط الفرع أو جرّب «كيف أتتبع شحنة؟»', 'Interrogez l’agence ou demandez « Comment suivre une expédition ? »')}</p>
      </div>}
      {turns.map(turn => <article className="dyna-chat__turn" key={turn.id} data-dyna-turn>
        <p className="dyna-chat__prompt" dir="auto">{turn.request.text}</p>
        <div className="dyna-chat__reply">{showAnswer(turn, turn.id === current?.id)}</div>
      </article>)}
      <div className="dyna-chat__review">{actionPanel}</div>
    </div>
    <div className="dyna-chat__composer">
      <details className="dyna-chat__suggestions">
        <summary>{l('Suggested questions and actions', 'أسئلة وإجراءات مقترحة')}</summary>
        {suggestions}
      </details>
      {composer}
    </div>
  </section>

  return <section id="ask-tmsone" className="ct-ask" aria-labelledby={headingId} onKeyDown={cancelVoiceOnEscape}>
    <h2 id={headingId}>{l('Ask Dyna', 'اسأل داينا')}</h2>
    <div className="panel tr-panel ct-ask-panel ask-tmsone__panel">
      <p>{l('Type or speak a question about the selected branch.', 'اكتب سؤالك عن الفرع المحدد أو اطرحه صوتيًا.')}</p>
      {composer}
      {suggestions}
      {actionPanel}
      <div aria-live="polite">{current && showAnswer(current, true)}</div>
    </div>
  </section>
}
