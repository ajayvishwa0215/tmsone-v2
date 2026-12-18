import { regionalDate } from './regional'
import { formatLocale } from './transport-model'
import { useEffect, useEffectEvent, useLayoutEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { api, ApiError } from './api'
import { EntryDrawer } from './entry-drawer'
import type { Locale } from './transport-model'
import './team-chat.css'

type Person = { id: string; displayName: string; displayNameAr: string | null }
type Message = { id: string; senderId: string; content: string; createdAt: string }
type Conversation = {
  peerId: string; displayName: string; displayNameAr: string | null; unreadCount: number; muted: boolean
  latestMessage: Message; latestIncoming: Message | null
}
type Preferences = { chatPopups: boolean; showPreviews: boolean }
type Snapshot = {
  enabled: boolean; popupsEnabled: boolean; preferences: Preferences; unreadCount: number; conversations: Conversation[]
  membershipRequired?: boolean
}
type MessagePage = { messages: Message[]; hasMore: boolean }
type Thread = MessagePage & { peerId: string }
type ChatAlert = { person: Person; message: Message }

const en = {
  title: 'Team chat', close: 'Close team chat', unread: 'unread', conversations: 'Conversations', newChat: 'New chat',
  search: 'Find a colleague', people: 'Colleagues', noPeople: 'No matching colleagues.', choose: 'Choose a colleague to start chatting.',
  empty: 'No conversations yet.', noMessages: 'No messages yet.', loading: 'Loading…', history: 'Load earlier messages',
  back: 'Back to conversations', compose: 'Write a message', send: 'Send', sending: 'Sending…', settings: 'Notifications',
  popupLabel: 'Show chat pop-ups', previewLabel: 'Show message text in pop-ups',
  settingsHelp: 'Unread messages still appear in your chat badge when pop-ups are off.',
  tenantMuted: 'Chat pop-ups are turned off for this organisation.',
  mute: 'Mute chat', unmute: 'Unmute chat', muted: 'Muted', you: 'You', newMessage: 'New chat message',
  dismiss: 'Dismiss notification', retry: 'Try again', loadError: 'Could not load chat. Try again.',
  sendError: 'Could not send your message. Try again.', saveError: 'Could not save your notification choice. Try again.',
  membershipHelp: 'Team chat is enabled for this organisation. You need an active staff membership here to see colleagues and chat.',
  tenantUsers: 'Open Tenant Users',
}

const ar: typeof en = {
  title: 'دردشة الفريق', close: 'إغلاق دردشة الفريق', unread: 'غير مقروءة', conversations: 'المحادثات', newChat: 'محادثة جديدة',
  search: 'ابحث عن زميل', people: 'الزملاء', noPeople: 'لم يتم العثور على زملاء مطابقين.', choose: 'اختر زميلاً لبدء المحادثة.',
  empty: 'لا توجد محادثات بعد.', noMessages: 'لا توجد رسائل بعد.', loading: 'جارٍ التحميل…', history: 'تحميل الرسائل الأقدم',
  back: 'العودة إلى المحادثات', compose: 'اكتب رسالة', send: 'إرسال', sending: 'جارٍ الإرسال…', settings: 'الإشعارات',
  popupLabel: 'إظهار إشعارات الدردشة المنبثقة', previewLabel: 'عرض نص الرسالة في الإشعارات المنبثقة',
  settingsHelp: 'تظل الرسائل غير المقروءة ظاهرة في عداد الدردشة عند إيقاف الإشعارات المنبثقة.',
  tenantMuted: 'الإشعارات المنبثقة للدردشة متوقفة لهذه المؤسسة.',
  mute: 'كتم المحادثة', unmute: 'إلغاء كتم المحادثة', muted: 'مكتومة', you: 'أنت', newMessage: 'رسالة دردشة جديدة',
  dismiss: 'إغلاق الإشعار', retry: 'حاول مرة أخرى', loadError: 'تعذّر تحميل الدردشة. حاول مرة أخرى.',
  sendError: 'تعذّر إرسال رسالتك. حاول مرة أخرى.', saveError: 'تعذّر حفظ خيار الإشعارات. حاول مرة أخرى.',
  membershipHelp: 'دردشة الفريق مفعّلة لهذه المؤسسة. تحتاج إلى عضوية موظف نشطة فيها لعرض الزملاء والمحادثة معهم.',
  tenantUsers: 'فتح مستخدمي المؤسسة',
}

const fr: typeof en = {
  title: 'Chat d’équipe', close: 'Fermer le chat d’équipe', unread: 'non lus', conversations: 'Conversations', newChat: 'Nouvelle conversation',
  search: 'Rechercher un collègue', people: 'Collègues', noPeople: 'Aucun collègue correspondant.', choose: 'Choisissez un collègue pour démarrer une conversation.',
  empty: 'Aucune conversation pour le moment.', noMessages: 'Aucun message pour le moment.', loading: 'Chargement…', history: 'Charger les messages précédents',
  back: 'Retour aux conversations', compose: 'Écrire un message', send: 'Envoyer', sending: 'Envoi…', settings: 'Notifications',
  popupLabel: 'Afficher les notifications de chat', previewLabel: 'Afficher le texte du message dans les notifications',
  settingsHelp: 'Les messages non lus restent comptabilisés lorsque les notifications sont désactivées.',
  tenantMuted: 'Les notifications de chat sont désactivées pour cette organisation.',
  mute: 'Mettre en sourdine', unmute: 'Réactiver', muted: 'En sourdine', you: 'Vous', newMessage: 'Nouveau message',
  dismiss: 'Fermer la notification', retry: 'Réessayer', loadError: 'Impossible de charger le chat. Réessayez.',
  sendError: 'Impossible d’envoyer votre message. Réessayez.', saveError: 'Impossible d’enregistrer vos préférences. Réessayez.',
  membershipHelp: 'Le chat d’équipe est activé pour cette organisation. Vous devez être un membre actif du personnel pour consulter vos collègues et discuter.',
  tenantUsers: 'Ouvrir les utilisateurs de l’organisation',
}

const chatLabels = { en, ar, fr }
const emptyPreferences: Preferences = { chatPopups: true, showPreviews: true }
const maxMessageLength = 4000
const refreshInterval = 4000

function displayName(person: Pick<Person, 'displayName' | 'displayNameAr'>, locale: Locale) {
  return locale === 'ar' ? person.displayNameAr || person.displayName : person.displayName
}

function contact(conversation: Conversation): Person {
  return { id: conversation.peerId, displayName: conversation.displayName, displayNameAr: conversation.displayNameAr }
}

function mergeMessages(first: Message[], second: Message[]) {
  const distinct = new Map([...first, ...second].map(message => [message.id, message]))
  return [...distinct.values()].sort((left, right) => Date.parse(left.createdAt) - Date.parse(right.createdAt))
}

function ChatIcon({ size = 20 }: { size?: number }) {
  return <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"
    strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M21 11.6a7.7 7.7 0 0 1-7.7 7.7H9l-5.3 2.3 1.2-5a7.7 7.7 0 0 1 5.8-12.7h2.6a7.7 7.7 0 0 1 7.7 7.7Z" />
    <path d="M8 10h8m-8 4h5" />
  </svg>
}

function ChatNotification({ alert, locale, showPreview, onOpen, onDismiss }: {
  alert: ChatAlert; locale: Locale; showPreview: boolean; onOpen: () => void; onDismiss: () => void
}) {
  const labels = chatLabels[locale]
  return <aside className="team-chat-toast" aria-label={labels.newMessage}>
    <button className="team-chat-toast__message" type="button" onClick={onOpen}>
      <span className="team-chat-toast__icon"><ChatIcon size={18} /></span>
      <span className="team-chat-toast__copy" role="status">
        <small>{labels.newMessage}</small><strong><bdi>{displayName(alert.person, locale)}</bdi></strong>
        {showPreview && <span dir="auto">{alert.message.content.slice(0, 150)}</span>}
      </span>
    </button>
    <button className="team-chat-toast__close" type="button" aria-label={labels.dismiss} onClick={onDismiss}>×</button>
  </aside>
}

export function TeamChat({ tenantId, branchId, userId, locale, enabled, onOpenTenantUsers }: {
  tenantId: string; branchId: string; userId: string; locale: Locale; enabled?: boolean; onOpenTenantUsers?: () => void
}) {
  const labels = chatLabels[locale]
  const count = new Intl.NumberFormat(formatLocale(locale))
  const base = `/api/v1/tenants/${encodeURIComponent(tenantId)}/branches/${encodeURIComponent(branchId)}/team-chat`
  const [snapshot, setSnapshot] = useState<Snapshot>()
  const seen = useRef<Snapshot | undefined>(undefined)
  const launcher = useRef<HTMLButtonElement>(null)
  const [revision, setRevision] = useState(0)
  const latestRevision = useRef(0)
  const [open, setOpen] = useState(false)
  const [peer, setPeer] = useState<Person>()
  const [toast, setToast] = useState<ChatAlert>()
  const canPoll = enabled !== false

  const receive = useEffectEvent((next: Snapshot) => {
    const previous = seen.current
    seen.current = next
    setSnapshot(next)
    if (!next.enabled) {
      if (!next.membershipRequired) setOpen(false)
      setPeer(undefined)
    }
    if (!next.enabled || !next.popupsEnabled || !next.preferences.chatPopups) setToast(undefined)
    if (!previous?.enabled || !next.enabled || !next.popupsEnabled || !next.preferences.chatPopups) return
    const priorIncoming = new Map(previous.conversations.map(item => [item.peerId, item.latestIncoming?.id]))
    const incoming = next.conversations.find(item => !(open && peer?.id === item.peerId) && !item.muted && item.unreadCount > 0 && item.latestIncoming
      && priorIncoming.get(item.peerId) !== item.latestIncoming.id)
    if (incoming?.latestIncoming) setToast({ person: contact(incoming), message: incoming.latestIncoming })
  })

  useEffect(() => {
    const unavailable: Snapshot = { enabled: false, popupsEnabled: false, preferences: emptyPreferences, unreadCount: 0, conversations: [] }
    if (!canPoll) {
      receive(unavailable)
      return
    }
    const request = new AbortController()
    let timer: number | undefined
    let busy = false
    async function poll() {
      if (busy || request.signal.aborted || document.visibilityState === 'hidden') return
      busy = true
      try {
        const next = await api<Snapshot>(base, { signal: request.signal })
        if (!request.signal.aborted && latestRevision.current === revision) receive(next)
      } catch (error) {
        if (!request.signal.aborted && latestRevision.current === revision && error instanceof ApiError
          && (error.status === 401 || error.status === 403)) {
          receive(unavailable)
        }
      } finally {
        busy = false
        if (!request.signal.aborted) timer = window.setTimeout(poll, refreshInterval)
      }
    }
    function visibilityChanged() {
      window.clearTimeout(timer)
      void poll()
    }
    void poll()
    document.addEventListener('visibilitychange', visibilityChanged)
    return () => {
      request.abort()
      window.clearTimeout(timer)
      document.removeEventListener('visibilitychange', visibilityChanged)
    }
  }, [base, canPoll, revision])

  useEffect(() => {
    if (!toast) return
    const timer = window.setTimeout(() => setToast(undefined), 9000)
    return () => window.clearTimeout(timer)
  }, [toast])

  if (!canPoll || !snapshot || (!snapshot.enabled && !snapshot.membershipRequired)) return null
  function openChat(person?: Person) {
    if (person) {
      launcher.current?.focus()
      setPeer(person)
    }
    setToast(undefined)
    setOpen(true)
  }
  const alert = toast && snapshot.popupsEnabled && snapshot.preferences.chatPopups &&
    snapshot.conversations.some(item => item.peerId === toast.person.id && !item.muted && item.unreadCount > 0) ? toast : undefined
  const dismiss = () => setToast(undefined)
  const refresh = () => setRevision(++latestRevision.current)
  const readableUnread = count.format(snapshot.unreadCount)
  return <>
    <button className="shell-tool team-chat-launcher" ref={launcher} type="button" title={labels.title} aria-haspopup="dialog" aria-expanded={open}
      aria-label={snapshot.unreadCount ? `${labels.title} · ${readableUnread} ${labels.unread}` : labels.title}
      data-team-chat-availability={snapshot.enabled ? 'available' : 'membership-required'}
      data-team-chat-unread={snapshot.unreadCount} onClick={() => openChat()}>
      <ChatIcon />
      {snapshot.unreadCount > 0 && <span className="team-chat__badge" aria-hidden="true">
        {snapshot.unreadCount > 99 ? `${count.format(99)}+` : readableUnread}
      </span>}
    </button>
    {!open && alert && <ChatNotification alert={alert} locale={locale} showPreview={snapshot.preferences.showPreviews}
      onOpen={() => openChat(alert.person)} onDismiss={dismiss} />}
    {open && snapshot.membershipRequired && <EntryDrawer title={labels.title} closeLabel={labels.close}
      className="team-chat-access-drawer" onClose={() => setOpen(false)}>
      <div className="team-chat__access">
        <p>{labels.membershipHelp}</p>
        {onOpenTenantUsers && <button type="button" className="secondary" onClick={() => {
          setOpen(false)
          onOpenTenantUsers()
        }}>{labels.tenantUsers}</button>}
      </div>
    </EntryDrawer>}
    {open && snapshot.enabled && <ChatDrawer base={base} userId={userId} locale={locale} snapshot={snapshot} peer={peer} onPeer={setPeer}
      onClose={() => setOpen(false)} onChanged={refresh}
      onPreferences={preferences => setSnapshot(current => current && { ...current, preferences })}
      onMuted={(id, muted) => setSnapshot(current => current && {
        ...current, conversations: current.conversations.map(item => item.peerId === id ? { ...item, muted } : item),
      })} alert={alert} onDismiss={dismiss} />}
  </>
}

function ChatDrawer({ base, userId, locale, snapshot, peer, onPeer, onClose, onChanged, onPreferences, onMuted, alert, onDismiss }: {
  base: string; userId: string; locale: Locale; snapshot: Snapshot; peer?: Person
  onPeer: (person: Person | undefined) => void; onClose: () => void; onChanged: () => void; onPreferences: (value: Preferences) => void
  onMuted: (id: string, value: boolean) => void; alert?: ChatAlert; onDismiss: () => void
}) {
  const labels = chatLabels[locale]
  const languageTag = formatLocale(locale)
  const count = new Intl.NumberFormat(languageTag)
  const time = regionalDate(languageTag, { dateStyle: 'medium', timeStyle: 'short' })
  const [settings, setSettings] = useState(false)
  const [directory, setDirectory] = useState(false)
  const [query, setQuery] = useState('')
  const [people, setPeople] = useState<Person[]>()
  const [thread, setThread] = useState<Thread>()
  const [drafts, setDrafts] = useState<Record<string, string>>({})
  const [revision, setRevision] = useState(0)
  const [loadError, setLoadError] = useState(false)
  const [peopleError, setPeopleError] = useState(false)
  const [sendError, setSendError] = useState(false)
  const [settingsError, setSettingsError] = useState(false)
  const [sending, setSending] = useState(false)
  const [saving, setSaving] = useState(false)
  const [olderLoading, setOlderLoading] = useState(false)
  const list = useRef<HTMLOListElement>(null)
  const composer = useRef<HTMLTextAreaElement>(null)
  const focusComposer = useRef(false)
  const stickToBottom = useRef(true)
  const readMarkers = useRef(new Map<string, string>())
  const pendingSends = useRef(new Map<string, { content: string; id: string }>())

  const peerId = peer?.id
  const conversation = snapshot.conversations.find(item => item.peerId === peerId)
  const recentMessageId = conversation?.latestMessage.id
  const threadPath = peerId ? `${base}/conversations/${encodeURIComponent(peerId)}` : undefined
  const messages = thread?.peerId === peerId ? thread?.messages : undefined
  const draft = peerId ? drafts[peerId] ?? '' : ''
  const latestLoadedId = messages?.at(-1)?.id
  const latestIncomingId = conversation?.latestIncoming?.id
  const canMarkRead = !!conversation?.unreadCount && !!latestIncomingId && messages?.some(message => message.id === latestIncomingId)
  const updateSnapshot = useEffectEvent(() => onChanged())

  useEffect(() => {
    if (!directory) return
    const request = new AbortController()
    const timer = window.setTimeout(() => {
      void api<Person[]>(`${base}/people?query=${encodeURIComponent(query.trim())}`, { signal: request.signal }).then(value => {
        if (!request.signal.aborted) setPeople(value)
      }).catch(() => {
        if (!request.signal.aborted) setPeopleError(true)
      })
    }, query ? 220 : 0)
    return () => { request.abort(); window.clearTimeout(timer) }
  }, [base, directory, query, revision])

  useEffect(() => {
    if (!peerId || !threadPath || settings) return
    const request = new AbortController()
    void api<MessagePage>(`${threadPath}/messages`, { signal: request.signal }).then(page => {
      if (request.signal.aborted) return
      setLoadError(false)
      setThread(previous => {
        if (previous?.peerId !== peerId) return { peerId, ...page }
        if (page.messages.length === 0) return previous
        if (!page.messages.some(message => previous.messages.some(known => known.id === message.id))) return { peerId, ...page }
        return { peerId, messages: mergeMessages(previous.messages, page.messages), hasMore: previous.hasMore && page.hasMore }
      })
    }).catch(() => {
      if (!request.signal.aborted) setLoadError(true)
    })
    return () => request.abort()
  }, [peerId, threadPath, recentMessageId, revision, settings])

  useEffect(() => {
    if (!canMarkRead || !latestIncomingId || !threadPath || !peerId || settings) return
    const markVisible = () => {
      if (document.visibilityState === 'hidden' || readMarkers.current.get(peerId) === latestIncomingId) return
      readMarkers.current.set(peerId, latestIncomingId)
      void api(`${threadPath}/read`, { method: 'PUT', body: JSON.stringify({ messageId: latestIncomingId }) }).then(() => {
        updateSnapshot()
      }).catch(() => {
        if (readMarkers.current.get(peerId) === latestIncomingId) readMarkers.current.delete(peerId)
      })
    }
    markVisible()
    document.addEventListener('visibilitychange', markVisible)
    return () => document.removeEventListener('visibilitychange', markVisible)
  }, [canMarkRead, latestIncomingId, peerId, settings, snapshot, threadPath])

  useLayoutEffect(() => {
    if (list.current && stickToBottom.current) list.current.scrollTop = list.current.scrollHeight
  }, [peerId, latestLoadedId, settings])

  useLayoutEffect(() => {
    if (focusComposer.current && composer.current) {
      composer.current.focus()
      focusComposer.current = false
    }
  }, [peerId, directory, settings])

  function select(person: Person | undefined) {
    focusComposer.current = !!person
    if (person?.id !== peerId) {
      stickToBottom.current = true
      setSendError(false)
      setLoadError(false)
    }
    setDirectory(false)
    onPeer(person)
  }

  function showDirectory() {
    setQuery('')
    setPeople(undefined)
    setPeopleError(false)
    setDirectory(true)
  }

  async function send(event: FormEvent) {
    event.preventDefault()
    const content = draft.trim()
    if (!peerId || !threadPath || !content || sending || content.length > maxMessageLength) return
    setSending(true)
    setSendError(false)
    const previousAttempt = pendingSends.current.get(peerId)
    const clientMessageId = previousAttempt?.content === content ? previousAttempt.id : crypto.randomUUID()
    pendingSends.current.set(peerId, { content, id: clientMessageId })
    try {
      const message = await api<Message>(`${threadPath}/messages`, { method: 'POST', body: JSON.stringify({ content, clientMessageId }) })
      pendingSends.current.delete(peerId)
      setDrafts(current => current[peerId] === draft ? { ...current, [peerId]: '' } : current)
      stickToBottom.current = true
      setThread(current => current?.peerId === peerId ? { ...current, messages: mergeMessages(current.messages, [message]) } : current)
      onChanged()
    } catch {
      setSendError(true)
    } finally {
      setSending(false)
    }
  }

  async function loadOlder() {
    const beforeId = messages?.[0]?.id
    if (!peerId || !threadPath || !beforeId || olderLoading) return
    setOlderLoading(true)
    setLoadError(false)
    try {
      const page = await api<MessagePage>(`${threadPath}/messages?beforeId=${encodeURIComponent(beforeId)}`)
      setThread(current => current?.peerId === peerId ? {
        peerId, hasMore: page.hasMore, messages: mergeMessages(page.messages, current.messages),
      } : current)
    } catch {
      setLoadError(true)
    } finally {
      setOlderLoading(false)
    }
  }

  async function changePreferences(preferences: Preferences) {
    setSaving(true)
    setSettingsError(false)
    try {
      const stored = await api<Preferences>(`${base}/preferences`, { method: 'PUT', body: JSON.stringify(preferences) })
      onPreferences(stored)
      onChanged()
    } catch {
      setSettingsError(true)
    } finally {
      setSaving(false)
    }
  }

  async function toggleMute() {
    if (!threadPath || !conversation || saving) return
    setSaving(true)
    setSettingsError(false)
    try {
      await api(`${threadPath}/mute`, { method: 'PUT', body: JSON.stringify({ muted: !conversation.muted }) })
      onMuted(conversation.peerId, !conversation.muted)
      onChanged()
    } catch {
      setSettingsError(true)
    } finally {
      setSaving(false)
    }
  }

  return <EntryDrawer title={labels.title} onClose={onClose} closeLabel={labels.close} className="team-chat-drawer">
    {alert && <ChatNotification alert={alert} locale={locale} showPreview={snapshot.preferences.showPreviews}
      onOpen={() => { setSettings(false); select(alert.person); onDismiss() }} onDismiss={onDismiss} />}
    <div className="team-chat__toolbar">
      <button type="button" className="small-button team-chat__mobile-back" hidden={!peer || settings} onClick={() => select(undefined)}>
        {locale === 'ar' ? '→' : '←'} {labels.back}
      </button>
      <button type="button" className="small-button" data-chat-settings aria-pressed={settings}
        onClick={() => { setSettings(value => !value); setSettingsError(false) }}>{labels.settings}</button>
    </div>
    {settings ? <section className="team-chat__settings" aria-label={labels.settings}>
      <p>{labels.settingsHelp}</p>
      {!snapshot.popupsEnabled && <p>{labels.tenantMuted}</p>}
      <label><input type="checkbox" data-chat-preference="chatPopups" checked={snapshot.preferences.chatPopups}
        disabled={saving || !snapshot.popupsEnabled}
        onChange={event => void changePreferences({ ...snapshot.preferences, chatPopups: event.target.checked })} /> {labels.popupLabel}</label>
      <label><input type="checkbox" data-chat-preference="showPreviews" checked={snapshot.preferences.showPreviews}
        disabled={saving || !snapshot.popupsEnabled || !snapshot.preferences.chatPopups}
        onChange={event => void changePreferences({ ...snapshot.preferences, showPreviews: event.target.checked })} /> {labels.previewLabel}</label>
      {settingsError && <p className="team-chat__error" role="alert">{labels.saveError}</p>}
    </section> : <div className="team-chat__layout" data-chat-selected={!!peer}>
      <section className="team-chat__sidebar" aria-label={labels.conversations}>
        <div className="team-chat__sidebar-head">
          <h3>{directory ? labels.people : labels.conversations}</h3>
          <button type="button" className="small-button" data-chat-new onClick={() => directory ? setDirectory(false) : showDirectory()}>
            {directory ? labels.conversations : `+ ${labels.newChat}`}
          </button>
        </div>
        {directory ? <>
          <input className="field team-chat__search" type="search" maxLength={100} data-chat-people-search placeholder={labels.search}
            aria-label={labels.search} value={query} onChange={event => { setQuery(event.target.value); setPeople(undefined); setPeopleError(false) }} />
          <ul className="team-chat__people">
            {people?.map(person => <li key={person.id}>
              <button type="button" data-chat-peer={person.id} onClick={() => select(person)}><bdi>{displayName(person, locale)}</bdi></button>
            </li>)}
          </ul>
          {peopleError ? <p className="team-chat__error" role="alert">{labels.loadError} <button className="small-button" type="button"
            onClick={() => { setPeopleError(false); setRevision(value => value + 1) }}>{labels.retry}</button></p>
            : people === undefined ? <p role="status">{labels.loading}</p> : people.length === 0 && <p>{labels.noPeople}</p>}
        </> : snapshot.conversations.length > 0 ? <ul className="team-chat__people">
          {snapshot.conversations.map(item => <li key={item.peerId}>
            <button type="button" data-chat-peer={item.peerId} aria-current={peerId === item.peerId}
              onClick={() => select(contact(item))}>
              <span><bdi>{displayName(item, locale)}</bdi>{item.muted && <small>{labels.muted}</small>}</span>
              {item.unreadCount > 0 && <span className="team-chat__thread-unread" aria-label={`${count.format(item.unreadCount)} ${labels.unread}`}>
                {count.format(item.unreadCount)}
              </span>}
            </button>
          </li>)}
        </ul> : <p>{labels.empty}</p>}
      </section>
      {!peer ? <div className="team-chat__welcome"><ChatIcon size={32} /><p>{labels.choose}</p></div> :
        <section className="team-chat__thread" aria-label={displayName(peer, locale)}>
          <div className="team-chat__thread-head"><h3><bdi>{displayName(peer, locale)}</bdi></h3>
            {conversation && <button className="small-button" type="button" data-chat-mute aria-pressed={conversation.muted}
              disabled={saving} onClick={() => void toggleMute()}>{conversation.muted ? labels.unmute : labels.mute}</button>}
          </div>
          {settingsError && <p className="team-chat__error" role="alert">{labels.saveError}</p>}
          {loadError && <p className="team-chat__error" role="alert">{labels.loadError} <button className="small-button" type="button"
            onClick={() => { setLoadError(false); setRevision(value => value + 1) }}>{labels.retry}</button></p>}
          {!!messages?.length && thread?.hasMore && <button type="button" className="small-button team-chat__older" disabled={olderLoading}
            onClick={() => void loadOlder()}>{olderLoading ? labels.loading : labels.history}</button>}
          <ol className="team-chat__messages" ref={list} aria-live="polite" aria-relevant="additions" onScroll={event => {
            const surface = event.currentTarget
            stickToBottom.current = surface.scrollHeight - surface.scrollTop - surface.clientHeight < 100
          }}>
            {messages?.map(message => <li key={message.id} data-chat-message={message.id} data-own={message.senderId === userId}>
              <div className="team-chat__message" dir="auto">{message.content}</div>
              <small>{message.senderId === userId ? labels.you : <bdi>{displayName(peer, locale)}</bdi>}
                <time dateTime={message.createdAt}>{time.format(new Date(message.createdAt))}</time></small>
            </li>)}
          </ol>
          {!loadError && (messages === undefined ? <p className="team-chat__thread-state" role="status">{labels.loading}</p>
            : messages.length === 0 && <p className="team-chat__thread-state">{labels.noMessages}</p>)}
          <form className="team-chat__compose" onSubmit={event => void send(event)}>
            {sendError && <p className="team-chat__error" role="alert">{labels.sendError}</p>}
            <textarea className="field" ref={composer} data-chat-compose maxLength={maxMessageLength} rows={2} dir="auto" placeholder={labels.compose}
              aria-label={labels.compose} value={draft} disabled={sending}
              onChange={event => {
                const content = event.target.value
                setDrafts(current => ({ ...current, [peer.id]: content }))
              }} />
            <button type="submit" className="primary" data-chat-send disabled={!draft.trim() || sending}>{sending ? labels.sending : labels.send}</button>
          </form>
        </section>}
    </div>}
  </EntryDrawer>
}
