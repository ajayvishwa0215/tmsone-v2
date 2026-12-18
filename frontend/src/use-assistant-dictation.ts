import { useEffect, useRef, useState } from 'react'
import { api, ApiError } from './api'
import { assistantMicrophoneSupported, assistantWave, openAssistantMicrophone } from './assistant-speech-capture'
import type { AssistantMicrophone } from './assistant-speech-capture'
import type { Locale } from './transport-model'

type Activity = 'idle' | 'requesting' | 'listening' | 'finishing'
type ReviewOutcome = 'searched' | 'action-review'
type Outcome = ReviewOutcome | 'review' | 'partial' | 'cancelled' | 'silence' | 'permission' | 'microphone' | 'busy' | 'unavailable'
type Failure = 'silence' | 'busy' | 'unavailable'
type Capture = {
  controller: AbortController; mic?: AssistantMicrophone; timer?: number; finishing: boolean
  chunks: Int16Array[]; samples: number; speech: number; lastSpeech: number
  requestedAt: number; requestedSpeech: number; pending?: Promise<Failure | undefined>; transcript: string
}

const maxListenMs = 15_000
const noSpeechSeconds = 7
const endSilenceSeconds = 1.9
const speechThreshold = 300

function isSpeech(samples: Int16Array) {
  let energy = 0
  for (const sample of samples) energy += sample * sample
  return energy > samples.length * speechThreshold ** 2
}

function release(capture: Capture) {
  window.clearTimeout(capture.timer)
  capture.mic?.close()
}

export function useAssistantDictation({ base, locale, onTranscript, active = true }: {
  base: string; locale: Locale; active?: boolean; onTranscript: (text: string, readyToSearch: boolean) => ReviewOutcome | void
}) {
  const endpoint = `${base}/assistant/voice`
  const supported = assistantMicrophoneSupported()
  const [availability, setAvailability] = useState<{ endpoint: string; enabled: boolean }>()
  const [activity, setActivity] = useState<Activity>('idle')
  const [preview, setPreview] = useState('')
  const [outcome, setOutcome] = useState<Outcome>()
  const session = useRef<Capture | null>(null)
  const enabled = active && supported && availability?.endpoint === endpoint && availability.enabled
  const unavailable = !supported || (availability?.endpoint === endpoint && !availability.enabled)

  useEffect(() => {
    if (!supported) return
    const request = new AbortController()
    api<{ enabled: boolean }>(endpoint, { signal: request.signal }).then(response => {
      if (!request.signal.aborted) setAvailability({ endpoint, enabled: response.enabled })
    }).catch(() => {
      if (!request.signal.aborted) setAvailability({ endpoint, enabled: false })
    })
    return () => request.abort()
  }, [endpoint, supported])

  useEffect(() => {
    setActivity('idle')
    setPreview('')
    setOutcome(undefined)
    return () => {
      const capture = session.current
      session.current = null
      if (capture) {
        capture.controller.abort()
        release(capture)
      }
    }
  }, [endpoint, locale])

  useEffect(() => {
    const stopHiddenCapture = () => {
      const capture = session.current
      if (capture && (!active || document.hidden)) {
        session.current = null
        capture.controller.abort()
        release(capture)
        setActivity('idle')
        setPreview('')
        setOutcome('cancelled')
      }
    }
    stopHiddenCapture()
    document.addEventListener('visibilitychange', stopHiddenCapture)
    return () => document.removeEventListener('visibilitychange', stopHiddenCapture)
  }, [active])

  function complete(capture: Capture, next?: Outcome) {
    if (session.current !== capture) return
    session.current = null
    capture.controller.abort()
    release(capture)
    setActivity('idle')
    setPreview('')
    setOutcome(next)
  }

  async function requestTranscript(capture: Capture, samples: number, sampleRate: number, interim: boolean): Promise<Failure | undefined> {
    try {
      const body = new FormData()
      body.append('file', assistantWave(capture.chunks, samples, sampleRate), 'question.wav')
      body.append('language', locale)
      if (interim) body.append('preview', 'true')
      const response = await api<{ text: string }>(endpoint, { method: 'POST', body,
        signal: AbortSignal.any([capture.controller.signal, AbortSignal.timeout(20_000)]) })
      if (session.current !== capture) return
      const text = response.text.trim().slice(0, 300)
      if (!text) return 'silence'
      capture.transcript = text
      setPreview(text)
    } catch (error) {
      if (session.current !== capture) return
      const status = error instanceof ApiError ? error.status : undefined
      if (status === 422) return 'silence'
      return status === 429 ? 'busy' : 'unavailable'
    }
  }

  async function finish(capture: Capture, reason: 'complete' | 'interrupted') {
    if (session.current !== capture || capture.finishing) return
    capture.finishing = true
    release(capture)
    const rate = capture.mic?.sampleRate ?? 0
    if (!rate || capture.speech < rate * .2) {
      complete(capture, 'silence')
      return
    }
    setActivity('finishing')
    await capture.pending
    if (session.current !== capture) return
    const end = Math.min(capture.samples, capture.lastSpeech + Math.round(rate * .25))
    const failure = await requestTranscript(capture, end, rate, false)
    if (session.current !== capture) return
    const text = capture.transcript
    const readyToSearch = !failure && reason === 'complete'
    const result = text ? onTranscript(text, readyToSearch) : undefined
    complete(capture, text ? result ?? (readyToSearch ? 'review' : 'partial') : failure ?? 'silence')
  }

  function samplesArrived(capture: Capture, samples: Int16Array) {
    if (session.current !== capture || capture.finishing || !capture.mic) return
    const rate = capture.mic.sampleRate
    capture.chunks.push(samples)
    capture.samples += samples.length
    const voiced = isSpeech(samples)
    if (voiced) {
      capture.speech += samples.length
      capture.lastSpeech = capture.samples
    }
    const quiet = (capture.samples - capture.lastSpeech) / rate
    if (quiet >= (capture.speech >= rate * .2 ? endSilenceSeconds : noSpeechSeconds)) {
      void finish(capture, 'complete')
      return
    }
    const now = performance.now()
    if (voiced && !capture.pending && capture.speech >= rate * .45 && capture.samples >= rate * 1.8 &&
        capture.speech - capture.requestedSpeech >= rate * .45 && now - capture.requestedAt >= 1000) {
      capture.requestedSpeech = capture.speech
      capture.requestedAt = now
      capture.pending = requestTranscript(capture, capture.samples, rate, true).finally(() => { capture.pending = undefined })
    }
  }

  async function start() {
    if (!enabled || session.current || document.hidden) return
    const capture: Capture = { controller: new AbortController(), finishing: false, chunks: [], samples: 0, speech: 0,
      lastSpeech: 0, requestedAt: -Infinity, requestedSpeech: 0, transcript: '' }
    session.current = capture
    setPreview('')
    setOutcome(undefined)
    setActivity('requesting')
    try {
      capture.mic = await openAssistantMicrophone(samples => samplesArrived(capture, samples), capture.controller.signal)
      if (session.current !== capture) {
        release(capture)
        return
      }
      capture.mic.onEnded(() => {
        if (capture.speech) void finish(capture, 'interrupted')
        else complete(capture, 'microphone')
      })
      if (session.current !== capture) return
      capture.timer = window.setTimeout(() => void finish(capture, 'interrupted'), maxListenMs)
      setActivity('listening')
    } catch (error) {
      complete(capture, error instanceof DOMException && ['NotAllowedError', 'SecurityError'].includes(error.name) ? 'permission' : 'microphone')
    }
  }

  function stop() {
    if (session.current) void finish(session.current, 'complete')
  }

  function cancel() {
    if (session.current) complete(session.current, 'cancelled')
  }

  return { activity, cancel, enabled, outcome, preview, start, stop, unavailable }
}
