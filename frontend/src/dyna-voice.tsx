import { useCallback, useEffect, useRef, useState } from 'react'
import { api, csrfToken } from './api'
import { speechParts } from './dyna-speech-parts'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import './dyna-voice.css'

export type DynaReplyMode = 'MUTE' | 'ON_DEMAND' | 'VOICE_QUESTIONS'
type VoiceStyle = 'SYSTEM' | 'MALE' | 'FEMALE'
type VoiceTone = 'WARM' | 'STANDARD'
type EnglishAccent = 'AUTO' | 'INDIA'
type VoiceSelection = { style: VoiceStyle; uri?: string }
type VoicePreferences = {
  mode?: DynaReplyMode
  tone: VoiceTone
  englishAccent: EnglishAccent
  selection: Record<Locale, VoiceSelection>
  bundled: Partial<Record<Locale, BundledVoiceId>>
}
type Playback = { preview: boolean; stop: () => void }

const bundledVoices = {
  'en-IN-female': ['en', 'FEMALE'],
  'en-IN-male': ['en', 'MALE'],
  'ar-female': ['ar', 'FEMALE'],
  'ar-male': ['ar', 'MALE'],
  'fr-FR-female': ['fr', 'FEMALE'],
} as const
type BundledVoiceId = keyof typeof bundledVoices
type VoiceCatalogue = { endpoint: string; scope: string; voices: BundledVoiceId[] }
const maxAudioBytes = 4 * 1024 * 1024

const locales = ['en', 'ar', 'fr'] as const
const modes: readonly DynaReplyMode[] = ['MUTE', 'ON_DEMAND', 'VOICE_QUESTIONS']
const styles: readonly VoiceStyle[] = ['SYSTEM', 'MALE', 'FEMALE']
const defaults: VoicePreferences = { tone: 'WARM', englishAccent: 'AUTO',
  selection: { en: { style: 'SYSTEM' }, ar: { style: 'SYSTEM' }, fr: { style: 'SYSTEM' } }, bundled: {} }
// Browsers expose names and locale but no gender metadata. Match explicit labels and known installed voice names.
const knownVoices = {
  en: { MALE: /\b(male|david|mark|george|james|richard|ravi|prabhat|sean|guy|daniel|alex)\b/i,
    FEMALE: /\b(female|zira|hazel|susan|catherine|linda|heera|neerja|jenny|aria|samantha|karen|moira|tessa)\b/i },
  ar: { MALE: /\b(male|naayf|nayef|maged)\b/i, FEMALE: /\b(female|hoda|layla)\b/i },
  fr: { MALE: /\b(male|homme|paul|thomas)\b/i, FEMALE: /\b(female|femme|hortense|julie|amelie|amélie)\b/i },
}
let playback: Playback | undefined

function isBundledVoice(id: unknown): id is BundledVoiceId {
  return typeof id === 'string' && Object.hasOwn(bundledVoices, id)
}

function savedBundledVoice(id: unknown, locale: Locale) {
  return isBundledVoice(id) && bundledVoices[id][0] === locale ? id : undefined
}

function readPreferences(key: string): VoicePreferences {
  try {
    const saved = JSON.parse(localStorage.getItem(key) ?? 'null')
    if (!saved) return defaults
    const selection = (locale: Locale): VoiceSelection => {
      const voice = saved.selection?.[locale]
      return { style: styles.includes(voice?.style) ? voice.style : 'SYSTEM',
        uri: typeof voice?.uri === 'string' && voice.uri.length <= 300 ? voice.uri : undefined }
    }
    return { mode: modes.includes(saved.mode) ? saved.mode : undefined,
      tone: saved.tone === 'STANDARD' ? 'STANDARD' : defaults.tone,
      englishAccent: saved.englishAccent === 'INDIA' ? 'INDIA' : defaults.englishAccent,
      selection: { en: selection('en'), ar: selection('ar'), fr: selection('fr') },
      bundled: { en: savedBundledVoice(saved.bundled?.en, 'en'), ar: savedBundledVoice(saved.bundled?.ar, 'ar'),
        fr: savedBundledVoice(saved.bundled?.fr, 'fr') } }
  } catch {
    return defaults
  }
}

function matchingVoices(voices: SpeechSynthesisVoice[], locale: Locale) {
  return voices.filter(voice => voice.lang.toLowerCase().split(/[-_]/)[0] === locale)
}

function chooseVoice(voices: SpeechSynthesisVoice[], locale: Locale, { englishAccent, selection }: VoicePreferences) {
  const matching = matchingVoices(voices, locale)
  const preferIndian = locale === 'en' && englishAccent === 'INDIA'
  const regional = preferIndian ? matching.filter(voice => /^en[-_]in$/i.test(voice.lang)) : matching
  const choices = regional.length ? regional : matching
  const { style, uri } = selection[locale]
  const named = choices.find(voice => voice.voiceURI === uri)
  const byStyle = style === 'SYSTEM' ? undefined : choices.find(voice => knownVoices[locale][style].test(voice.name))
  return { choices, accentUnavailable: preferIndian && !regional.length,
    selected: named ?? byStyle ?? choices.find(voice => voice.lang.toLowerCase() === (locale === 'fr' ? 'fr-fr' : `${locale}-ae`))
      ?? choices.find(voice => voice.default) ?? choices[0],
    fallback: !!choices.length && !named && (!!uri && !matching.some(voice => voice.voiceURI === uri)
      || style !== 'SYSTEM' && !byStyle) }
}

async function requestAudio(endpoint: string, voice: BundledVoiceId, tone: VoiceTone, text: string, signal: AbortSignal) {
  const response = await fetch(endpoint, {
    method: 'POST', credentials: 'same-origin', signal, cache: 'no-store', redirect: 'error',
    headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': await csrfToken(signal) },
    body: JSON.stringify({ voice, tone, text }),
  })
  if (!response.ok || response.headers.get('Content-Type')?.split(';')[0] !== 'audio/wav'
      || Number(response.headers.get('Content-Length')) > maxAudioBytes) throw new Error('Invalid speech response')
  const audio = await response.arrayBuffer()
  if (!audio.byteLength || audio.byteLength > maxAudioBytes) throw new Error('Invalid speech response length')
  return audio
}

export function useDynaVoice(base: string, scope: string, locale: Locale) {
  const key = `tmsone.dyna.voice:${scope}`
  const endpoint = base + '/assistant/voice/synthesis'
  const synth = typeof SpeechSynthesisUtterance === 'function' ? window.speechSynthesis : undefined
  const supportedAudio = typeof AudioContext === 'function'
  const [stored, setStored] = useState(() => ({ key, preferences: readPreferences(key) }))
  const [voices, setVoices] = useState<SpeechSynthesisVoice[]>([])
  const [catalogue, setCatalogue] = useState<VoiceCatalogue>()
  const [speaking, setSpeaking] = useState(false)
  const [preparing, setPreparing] = useState(false)
  const [previewing, setPreviewing] = useState<Locale>()
  const [playbackError, setPlaybackError] = useState(false)
  const owned = useRef<Playback | null>(null)
  const audioContext = useRef<AudioContext | undefined>(undefined)
  const preferences = stored.key === key ? stored.preferences : readPreferences(key)
  const { tone, englishAccent, selection } = preferences
  // Keep explicit choices, especially mute, across language changes.
  const mode = preferences.mode ?? (locale === 'fr' ? 'VOICE_QUESTIONS' : 'ON_DEMAND')
  const currentCatalogue = catalogue?.endpoint === endpoint && catalogue.scope === scope ? catalogue.voices : undefined
  const stop = useCallback(() => owned.current?.stop(), [])

  useEffect(() => {
    const pending = new AbortController()
    const save = (discoveries: BundledVoiceId[]) => {
      if (!pending.signal.aborted) setCatalogue({ endpoint, scope, voices: discoveries })
    }
    if (!supportedAudio) {
      save([])
      return
    }
    void api<{ voices: { id: unknown }[] }>(endpoint, { signal: pending.signal, cache: 'no-store', redirect: 'error' })
      .then(result => save(result.voices.map(entry => entry.id).filter(isBundledVoice)))
      .catch(() => save([]))
    return () => pending.abort()
  }, [endpoint, scope, supportedAudio])

  useEffect(() => {
    if (!synth) return
    const sync = () => setVoices(synth.getVoices().filter(voice => voice.localService))
    sync()
    synth.addEventListener('voiceschanged', sync)
    return () => synth.removeEventListener('voiceschanged', sync)
  }, [synth])

  useEffect(() => {
    const sync = () => setStored({ key, preferences: readPreferences(key) })
    function storageChanged(event: StorageEvent) {
      if (event.key === key || event.key === null) sync()
    }
    window.addEventListener(key, sync)
    window.addEventListener('storage', storageChanged)
    return () => {
      window.removeEventListener(key, sync)
      window.removeEventListener('storage', storageChanged)
    }
  }, [key])

  useEffect(() => {
    setPlaybackError(false)
    return stop
  }, [key, locale, endpoint, stop])

  useEffect(() => {
    function onVisibilityChange() {
      if (document.hidden) stop()
    }
    document.addEventListener('visibilitychange', onVisibilityChange)
    return () => {
      document.removeEventListener('visibilitychange', onVisibilityChange)
      stop()
      const context = audioContext.current
      audioContext.current = undefined
      if (context && context.state !== 'closed') void context.close().catch(() => {})
    }
  }, [stop])

  useEffect(() => {
    if (mode === 'MUTE' && !owned.current?.preview) stop()
  }, [mode, stop])

  function store(next: VoicePreferences) {
    setStored({ key, preferences: next })
    try {
      localStorage.setItem(key, JSON.stringify(next))
      window.dispatchEvent(new Event(key))
    } catch {
      // Keep settings usable for the current visit when browser storage is blocked.
    }
  }

  function setMode(next: DynaReplyMode) {
    if (next === 'MUTE') stop()
    store({ ...preferences, mode: next })
  }

  function setSelection(language: Locale, next: VoiceSelection) {
    stop()
    setPlaybackError(false)
    store({ ...preferences, selection: { ...selection, [language]: next } })
  }

  function setDelivery(next: { tone: VoiceTone } | { englishAccent: EnglishAccent }) {
    stop()
    setPlaybackError(false)
    store({ ...preferences, ...next })
  }

  function setBundledVoice(language: Locale, id: BundledVoiceId) {
    stop()
    setPlaybackError(false)
    store({ ...preferences, bundled: { ...preferences.bundled, [language]: id } })
  }

  const available = (language: Locale) => chooseVoice(voices, language, preferences)
  function availableBundled(language: Locale) {
    // Keep the female preset first regardless of the service's catalogue order.
    const choices = (Object.keys(bundledVoices) as BundledVoiceId[])
      .filter(id => bundledVoices[id][0] === language && currentCatalogue?.includes(id))
    return { choices, selected: choices.find(id => id === preferences.bundled[language]) ?? choices[0] }
  }

  function preparePlayback() {
    if (!supportedAudio) return undefined
    try {
      if (!audioContext.current || audioContext.current.state === 'closed') audioContext.current = new AudioContext()
      const context = audioContext.current
      if (context.state !== 'running') void context.resume().catch(() => {})
      return context
    } catch {
      return undefined
    }
  }

  function beginPlayback(preview: boolean, language: Locale, cancel: () => void) {
    playback?.stop()
    setPlaybackError(false)
    const entry = { preview, stop: () => { finish(); cancel() } }
    const active = () => owned.current === entry
    function finish(error = false) {
      if (!active()) return
      owned.current = null
      if (playback === entry) playback = undefined
      setSpeaking(false)
      setPreparing(false)
      setPreviewing(undefined)
      if (error) setPlaybackError(true)
    }
    owned.current = playback = entry
    setPreparing(true)
    setPreviewing(preview ? language : undefined)
    return { active, finish, started: () => {
      if (active()) {
        setPreparing(false)
        setSpeaking(true)
      }
    } }
  }

  function playBundled(voice: BundledVoiceId, text: string, language: Locale, preview: boolean) {
    const context = preparePlayback()
    if (!context) {
      setPlaybackError(true)
      return false
    }
    const pending = new AbortController()
    let source: AudioBufferSourceNode | undefined
    const attempt = beginPlayback(preview, language, () => {
      pending.abort()
      source?.stop()
      source?.disconnect()
    })
    // The speech endpoint accepts 500 UTF-16 units per request. Keep the first
    // part of a long guide short and prepare just one more while it plays.
    const parts = speechParts(text)
    const prepare = (part: string) => requestAudio(endpoint, voice, tone, part, pending.signal)
      .then(bytes => attempt.active() ? context.decodeAudioData(bytes) : undefined)
      .catch(() => undefined)
    const play = async (prepared: ReturnType<typeof prepare>) => {
      const buffer = await prepared
      if (!attempt.active()) return
      if (!buffer || context.state !== 'running') return attempt.finish(true)
      try {
        const current = source = context.createBufferSource()
        current.buffer = buffer
        current.connect(context.destination)
        current.start()
        attempt.started()
        const part = parts.shift()
        const next = part && prepare(part)
        current.onended = () => {
          current.disconnect()
          if (!attempt.active()) return
          if (next) void play(next)
          else attempt.finish()
        }
      } catch {
        source?.disconnect()
        attempt.finish(true)
      }
    }
    void play(prepare(parts.shift()!))
    return true
  }

  function startPlayback(text: string, language: Locale, preview = false) {
    const reply = text.trim()
    if (!reply || document.hidden || (!preview && mode === 'MUTE')) return false
    const bundled = availableBundled(language).selected
    if (bundled) return playBundled(bundled, reply, language, preview)
    const voice = available(language).selected
    if (!synth || !voice || !currentCatalogue) return false
    const utterance = new SpeechSynthesisUtterance(reply)
    utterance.voice = voice
    utterance.lang = voice.lang
    // Chrome on Windows rounds rate and pitch to whole steps in the speech engine.
    utterance.rate = tone === 'WARM' ? .79 : 1
    utterance.pitch = tone === 'WARM' ? 1.12 : 1
    utterance.volume = tone === 'WARM' ? .92 : 1
    const attempt = beginPlayback(preview, language, () => synth.cancel())
    utterance.onstart = attempt.started
    utterance.onend = () => attempt.finish()
    utterance.onerror = event => attempt.finish(!['canceled', 'interrupted'].includes(event.error))
    try {
      synth.speak(utterance)
      return true
    } catch {
      attempt.finish(true)
      return false
    }
  }

  return { mode, tone, englishAccent, selection, setMode, setSelection, setDelivery, setBundledVoice,
    speaking, preparing, previewing, playbackError, loading: !currentCatalogue, available, availableBundled,
    canSpeak: mode !== 'MUTE' && (!!availableBundled(locale).selected || !!(currentCatalogue && synth && available(locale).selected)),
    stop, preparePlayback,
    speak: (text: string) => startPlayback(text, locale),
    preview: (language: Locale) => startPlayback(language === 'ar'
      ? 'مرحبًا، أنا داينا. كيف أساعدك في عمليات النقل اليوم؟'
      : language === 'fr' ? 'Bonjour, je suis Dyna. Comment puis-je vous aider à organiser vos transports aujourd’hui ?'
      : 'Hello, I’m Dyna. How can I help with your transport operations today?', language, true),
  }
}

export function DynaVoiceSettings({ voice, locale }: { voice: ReturnType<typeof useDynaVoice>; locale: Locale }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const modeLabels = { MUTE: l('Mute', 'كتم الصوت'), ON_DEMAND: l('Read aloud on demand', 'القراءة بصوت عالٍ عند الطلب'),
    VOICE_QUESTIONS: l('Speak replies to voice questions', 'قراءة الإجابات على الأسئلة الصوتية') }
  const styleLabels = { SYSTEM: l('Device default', 'الصوت الافتراضي للجهاز'), MALE: l('Male', 'صوت رجل'), FEMALE: l('Female', 'صوت امرأة') }
  const bundledLabels: Record<BundledVoiceId, string> = {
    'en-IN-female': l('Indian English · Female', 'الإنجليزية الهندية · صوت امرأة'),
    'en-IN-male': l('Indian English · Male', 'الإنجليزية الهندية · صوت رجل'),
    'ar-female': l('Arabic · Female', 'العربية · صوت امرأة'),
    'ar-male': l('Arabic · Male', 'العربية · صوت رجل'),
    'fr-FR-female': l('French · Female', 'الفرنسية · صوت امرأة'),
  }
  return <div className="dyna-voice-settings" aria-label={l('Dyna voice settings', 'إعدادات صوت داينا')}>
    <div className="dyna-voice-options">
      <label className="dyna-voice-field">
        <span>{l('Spoken replies', 'الردود الصوتية')}</span>
        <select className="field" data-dyna-voice-mode value={voice.mode} onChange={event => voice.setMode(event.target.value as DynaReplyMode)}>
          {modes.map(mode => <option key={mode} value={mode}>{modeLabels[mode]}</option>)}
        </select>
      </label>
      <label className="dyna-voice-field">
        <span>{l('Voice tone', 'نبرة الصوت')}</span>
        <select className="field" data-dyna-voice-tone value={voice.tone}
          onChange={event => voice.setDelivery({ tone: event.target.value as VoiceTone })}>
          <option value="WARM">{l('Warm', 'دافئة')}</option>
          <option value="STANDARD">{l('Standard', 'قياسية')}</option>
        </select>
      </label>
    </div>
    {voice.loading ? <p className="tr-note" role="status">
      {l('Loading Dyna voices…', 'جارٍ تحميل أصوات داينا…')}
    </p> : locales.map(language => {
      const bundled = voice.availableBundled(language)
      const selected = voice.selection[language]
      const current = voice.available(language)
      const { choices } = current
      const previewing = voice.previewing === language
      return <fieldset className="dyna-voice-language" key={language}>
        <legend>{language === 'en' ? l('English voice', 'الصوت بالإنجليزية') : language === 'fr'
          ? l('French voice', 'الصوت بالفرنسية') : l('Arabic voice', 'الصوت بالعربية')}</legend>
        {bundled.selected ? <label className="dyna-voice-field">
          <span>{l('App voice', 'صوت التطبيق')}</span>
          <select className="field" data-dyna-voice-bundled={language} value={bundled.selected}
            onChange={event => {
              const id = event.target.value
              if (isBundledVoice(id) && bundled.choices.includes(id)) voice.setBundledVoice(language, id)
            }}>
            {bundled.choices.map(id => <option key={id} value={id}>{bundledLabels[id]}</option>)}
          </select>
        </label> : <>
          <div className="dyna-voice-options">
            {language === 'en' && <label className="dyna-voice-field">
              <span>{l('English accent', 'لهجة الإنجليزية')}</span>
              <select className="field" data-dyna-voice-accent="en" value={voice.englishAccent}
                onChange={event => voice.setDelivery({ englishAccent: event.target.value as EnglishAccent })}>
                <option value="AUTO">{l('Automatic', 'تلقائية')}</option>
                <option value="INDIA">{l('English (India)', 'الإنجليزية (الهند)')}</option>
              </select>
            </label>}
            <label className="dyna-voice-field">
              <span>{l('Preferred voice', 'الصوت المفضّل')}</span>
              <select className="field" data-dyna-voice-style={language} value={selected.style}
                onChange={event => voice.setSelection(language, { style: event.target.value as VoiceStyle })}>
                {styles.map(style => <option key={style} value={style}>{styleLabels[style]}</option>)}
              </select>
            </label>
            <label className="dyna-voice-field">
              <span>{l('Installed voice', 'صوت مثبّت')}</span>
              <select className="field" data-dyna-voice-name={language} disabled={!choices.length}
                value={choices.some(item => item.voiceURI === selected.uri) ? selected.uri : ''}
                onChange={event => voice.setSelection(language, { ...selected, uri: event.target.value || undefined })}>
                <option value="">{l('Choose automatically', 'اختيار تلقائي')}</option>
                {choices.map(item => <option key={item.voiceURI} value={item.voiceURI}>{item.name}</option>)}
              </select>
            </label>
          </div>
          {!current.selected ? <p className="tr-note" data-dyna-voice-unavailable={language}>
            {l('Voice playback is currently unavailable for this language.', 'تشغيل الصوت غير متاح حاليًا لهذه اللغة.')}
          </p> : <p className="tr-note">
            {current.accentUnavailable || current.fallback ? l('Preferred voice unavailable. Using local device voice ',
              'الصوت المفضّل غير متاح. سيتم استخدام صوت الجهاز المحلي ')
              : l('Using local device voice ', 'صوت الجهاز المحلي المستخدم: ')}
            <bdi>{current.selected.name}</bdi>
          </p>}
        </>}
        <button className="small-button" type="button" data-dyna-voice-preview={language}
          disabled={!bundled.selected && !current.selected} onClick={() => previewing ? voice.stop() : voice.preview(language)}>
          {previewing ? voice.preparing ? l('Cancel preview', 'إلغاء المعاينة') : l('Stop preview', 'إيقاف المعاينة')
            : l('Preview voice', 'معاينة الصوت')}
        </button>
      </fieldset>
    })}
    {voice.playbackError && <p className="tr-error" role="alert">
      {l('The voice could not play. Try the preview again.', 'تعذّر تشغيل الصوت. جرّب معاينة الصوت مرة أخرى.')}
    </p>}
  </div>
}
