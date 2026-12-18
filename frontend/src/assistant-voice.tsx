import { useEffect, useRef, useState } from 'react'
import { label } from './transport-model'
import type { Locale } from './transport-model'
import type { useAssistantDictation } from './use-assistant-dictation'
import './assistant-voice.css'

type Dictation = ReturnType<typeof useAssistantDictation>

export function AssistantVoiceButton({ voice, locale, beforeStart }: { voice: Dictation; locale: Locale; beforeStart?: () => void }) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const listening = voice.activity === 'listening'
  const title = listening ? l('Stop listening', 'إيقاف الاستماع') : l('Speak your question', 'تحدث لطرح سؤالك')
  return <button className="assistant-voice-button" type="button" aria-label={title} title={title}
    aria-pressed={listening} disabled={!voice.enabled || (!listening && voice.activity !== 'idle')}
    data-assistant-voice-toggle onClick={listening ? voice.stop : () => {
      beforeStart?.()
      void voice.start()
    }}>
    <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.7"
      strokeLinecap="round" aria-hidden="true">
      {listening ? <rect x="7" y="7" width="10" height="10" rx="2" fill="currentColor" stroke="none" />
        : <><rect x="9" y="3" width="6" height="12" rx="3" /><path d="M5 11v1a7 7 0 0 0 14 0v-1M12 19v3m-3 0h6" /></>}
    </svg>
  </button>
}

export function AssistantVoiceStatus({ voice, locale, showActivity = true }: {
  voice: Dictation; locale: Locale; showActivity?: boolean
}) {
  const l = (en: string, ar: string) => label(locale, en, ar)
  const notices = {
    idle: '',
    requesting: l('Waiting for microphone access…', 'في انتظار إذن استخدام الميكروفون…'),
    listening: l('Listening… Speak now.', 'جارٍ الاستماع… تحدّث الآن.'),
    finishing: l('Finishing the transcript…', 'جارٍ إكمال النص…'),
  }
  const results = {
    searched: l('Searched using your voice question.', 'تم البحث باستخدام سؤالك الصوتي.'),
    'action-review': l('Review the question and select Ask to prepare the action for approval.', 'راجع السؤال واختر اسأل لإعداد الإجراء للموافقة.'),
    review: l('Review or edit the question, then select Ask.', 'راجع السؤال أو عدّله، ثم اختر اسأل.'),
    partial: l('Only part of the question was transcribed. Review the text before asking.', 'تم تحويل جزء فقط من السؤال إلى نص. راجع النص قبل الإرسال.'),
    cancelled: l('Voice input cancelled.', 'تم إلغاء الإدخال الصوتي.'),
    silence: l('No clear speech was detected. Try again or type your question.', 'لم يُرصد كلام واضح. حاول مجددًا أو اكتب سؤالك.'),
    permission: l('Microphone access was denied. Allow it in your browser or type your question.', 'تم رفض إذن الميكروفون. اسمح به في المتصفح أو اكتب سؤالك.'),
    microphone: l('The microphone is unavailable. Check your audio device or type your question.', 'الميكروفون غير متاح. افحص جهاز الصوت أو اكتب سؤالك.'),
    busy: l('Voice input is busy. Try again in a moment or type your question.', 'الإدخال الصوتي مشغول. حاول بعد قليل أو اكتب سؤالك.'),
    unavailable: l('Voice input is unavailable. You can still type your question.', 'الإدخال الصوتي غير متاح. لا يزال بإمكانك كتابة سؤالك.'),
  }
  const active = voice.activity !== 'idle'
  const outcome = voice.outcome ?? (voice.unavailable ? 'unavailable' : undefined)
  const isError = !active && outcome && !['review', 'action-review', 'searched', 'partial', 'cancelled'].includes(outcome)
  return <div className="assistant-voice-status" data-assistant-voice-state={voice.activity} hidden={!active && !outcome}>
    {showActivity && voice.activity === 'listening' && <span className="assistant-voice-indicator" aria-hidden="true" />}
    {(!active || showActivity) && <p className={isError ? 'tr-error' : 'tr-note'} role={isError ? 'alert' : 'status'}>
      {active ? notices[voice.activity] : outcome && results[outcome]}
    </p>}
    {active && <button className="small-button" type="button" data-assistant-voice-cancel onClick={voice.cancel}>
      {l('Cancel voice input', 'إلغاء الإدخال الصوتي')}
    </button>}
  </div>
}

export function AssistantReadAloud({ locale, text }: { locale: Locale; text: string }) {
  const synth = typeof window === 'object' && 'speechSynthesis' in window ? window.speechSynthesis : undefined
  const [voice, setVoice] = useState<SpeechSynthesisVoice>()
  const [speaking, setSpeaking] = useState(false)
  const utterance = useRef<SpeechSynthesisUtterance | null>(null)

  useEffect(() => {
    if (!synth) return
    function sync() {
      const voices = synth?.getVoices().filter(candidate => candidate.localService && candidate.lang.toLowerCase().split(/[-_]/)[0] === locale) ?? []
      setVoice(voices.find(candidate => candidate.lang.toLowerCase() === (locale === 'fr' ? 'fr-fr' : `${locale}-ae`)) ?? voices[0])
    }
    sync()
    synth.addEventListener('voiceschanged', sync)
    return () => synth.removeEventListener('voiceschanged', sync)
  }, [locale, synth])

  useEffect(() => {
    setSpeaking(false)
    return () => {
      if (utterance.current) synth?.cancel()
      utterance.current = null
    }
  }, [locale, synth, text])

  if (!synth || !voice || !text.trim()) return null
  return <button className="small-button" type="button" onClick={() => {
    if (utterance.current) {
      utterance.current = null
      synth.cancel()
      setSpeaking(false)
      return
    }
    const next = new SpeechSynthesisUtterance(text)
    next.lang = voice.lang
    next.voice = voice
    const done = () => {
      if (utterance.current !== next) return
      utterance.current = null
      setSpeaking(false)
    }
    next.onend = done
    next.onerror = done
    utterance.current = next
    setSpeaking(true)
    synth.speak(next)
  }}>{speaking ? label(locale, 'Stop reading', 'إيقاف القراءة') : label(locale, 'Read aloud', 'قراءة بصوت عالٍ')}</button>
}
