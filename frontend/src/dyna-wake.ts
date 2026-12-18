import { useEffect, useLayoutEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import { assistantMicrophoneSupported, assistantWave, openAssistantMicrophone } from './assistant-speech-capture'
import type { AssistantMicrophone } from './assistant-speech-capture'
import type { Locale } from './transport-model'

export type DynaWakeState = 'off' | 'checking' | 'starting' | 'listening' | 'unsupported' | 'permission' | 'unavailable'

type Utterance = { chunks: Int16Array[]; length: number; lastSpeech: number; speech: number }
type WakeSession = {
  controller: AbortController; mic?: AssistantMicrophone
  lead: Int16Array[]; utterance?: Utterance; quiet: number; discarding: boolean; checking: boolean
}

const maxClipSeconds = 2.85
const quietEndSeconds = .55
const minSpeechSeconds = .25
const amplitudeThreshold = 290
const loopbackHosts = new Set(['127.0.0.1', 'localhost', '[::1]'])

function voiceActivity(samples: Int16Array) {
  let energy = 0
  for (const sample of samples) energy += sample * sample
  return energy > samples.length * amplitudeThreshold ** 2
}

function release(capture: WakeSession) {
  capture.controller.abort()
  capture.mic?.close()
  capture.lead = []
  capture.utterance = undefined
}

export function useDynaWake({ base, locale, enabled, suspended, onWake }: {
  base: string; locale: Locale; enabled: boolean; suspended: boolean; onWake: () => void
}) {
  const endpoint = base + '/assistant/voice'
  const loopback = loopbackHosts.has(window.location.hostname)
  const supported = loopback && assistantMicrophoneSupported()
  const [availability, setAvailability] = useState<{ endpoint: string; enabled: boolean }>()
  const [activity, setActivity] = useState<DynaWakeState>('off')
  const session = useRef<WakeSession | null>(null)
  const latest = useRef({ enabled, suspended, locale, endpoint, onWake })
  const ready = availability?.endpoint === endpoint && availability.enabled
  const state = !enabled ? 'off' : !supported ? 'unsupported' : availability?.endpoint !== endpoint ? 'checking'
    : !ready ? 'unavailable' : activity
  const canEnable = enabled && supported && !!ready && !suspended

  useLayoutEffect(() => {
    latest.current = { enabled, suspended, locale, endpoint, onWake }
  }, [enabled, suspended, locale, endpoint, onWake])

  useEffect(() => {
    if (!enabled || !supported) return
    const controller = new AbortController()
    api<{ enabled: boolean; wakeEnabled?: boolean }>(endpoint, { signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setAvailability({ endpoint, enabled: result.enabled && result.wakeEnabled === true })
    }).catch(() => {
      if (!controller.signal.aborted) setAvailability({ endpoint, enabled: false })
    })
    return () => controller.abort()
  }, [enabled, endpoint, supported])

  useEffect(() => {
    setActivity('off')
    return () => {
      const running = session.current
      session.current = null
      if (running) release(running)
    }
  }, [enabled, endpoint, locale])

  useEffect(() => {
    function disable() {
      const running = session.current
      session.current = null
      if (running) {
        release(running)
        setActivity('off')
      }
    }
    if (suspended) disable()
    function hide() { if (document.hidden) disable() }
    document.addEventListener('visibilitychange', hide)
    window.addEventListener('pagehide', disable)
    return () => {
      document.removeEventListener('visibilitychange', hide)
      window.removeEventListener('pagehide', disable)
    }
  }, [suspended])

  function finish(capture: WakeSession, next: DynaWakeState) {
    if (session.current !== capture) return
    session.current = null
    release(capture)
    setActivity(next)
  }

  async function checkPhrase(capture: WakeSession, utterance: Utterance, rate: number) {
    capture.checking = true
    try {
      const length = Math.min(utterance.length, utterance.lastSpeech + Math.round(rate * .18))
      const body = new FormData()
      body.append('file', assistantWave(utterance.chunks, length, rate), 'wake.wav')
      body.append('language', locale)
      body.append('wake', 'true')
      const result = await api<{ detected: boolean }>(endpoint, {
        method: 'POST', body, signal: AbortSignal.any([capture.controller.signal, AbortSignal.timeout(8500)]),
      })
      if (session.current !== capture || !result.detected) return
      const current = latest.current
      finish(capture, 'off')
      if (!document.hidden && current.enabled && !current.suspended && current.locale === locale && current.endpoint === endpoint) current.onWake()
    } catch (error) {
      if (session.current !== capture || capture.controller.signal.aborted) return
      if (!(error instanceof ApiError && error.status === 429)) finish(capture, 'unavailable')
    } finally {
      capture.checking = false
    }
  }

  function captureSamples(capture: WakeSession, samples: Int16Array) {
    if (session.current !== capture || latest.current.suspended || document.hidden || !capture.mic) return
    const rate = capture.mic.sampleRate
    const voiced = voiceActivity(samples)
    capture.quiet = voiced ? 0 : capture.quiet + samples.length
    if (capture.discarding) {
      if (capture.quiet >= rate * quietEndSeconds) capture.discarding = false
      return
    }

    let utterance = capture.utterance
    if (!utterance) {
      if (!voiced) {
        capture.lead.push(samples)
        if (capture.lead.length > 2) capture.lead.shift()
        return
      }
      utterance = { chunks: capture.lead, length: capture.lead.reduce((count, part) => count + part.length, 0), lastSpeech: 0, speech: 0 }
      capture.lead = []
      capture.utterance = utterance
    }
    utterance.chunks.push(samples)
    utterance.length += samples.length
    if (voiced) {
      utterance.speech += samples.length
      utterance.lastSpeech = utterance.length
      if (utterance.lastSpeech > rate * (maxClipSeconds - .2)) {
        capture.utterance = undefined
        capture.discarding = true
      }
      return
    }
    if (capture.quiet < rate * quietEndSeconds) return
    capture.utterance = undefined
    if (utterance.speech >= rate * minSpeechSeconds && !capture.checking) void checkPhrase(capture, utterance, rate)
  }

  async function enable() {
    if (!canEnable || document.hidden || session.current) return
    const capture: WakeSession = { controller: new AbortController(), lead: [], quiet: 0, discarding: false, checking: false }
    session.current = capture
    setActivity('starting')
    try {
      capture.mic = await openAssistantMicrophone(samples => captureSamples(capture, samples), capture.controller.signal)
      if (session.current !== capture) {
        release(capture)
        return
      }
      capture.mic.onEnded(() => finish(capture, 'unavailable'))
      if (session.current === capture) setActivity('listening')
    } catch (error) {
      finish(capture, error instanceof DOMException && ['NotAllowedError', 'SecurityError'].includes(error.name) ? 'permission' : 'unavailable')
    }
  }

  function disable() {
    if (session.current) finish(session.current, 'off')
  }

  return { state, enable, disable, canEnable, loopback }
}