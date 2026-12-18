import processorUrl from './assistant-speech-processor.js?url&no-inline'

export type AssistantMicrophone = {
  sampleRate: number
  close: () => void
  onEnded: (callback: () => void) => void
}

export function assistantMicrophoneSupported() {
  return globalThis.isSecureContext && typeof navigator.mediaDevices?.getUserMedia === 'function'
    && typeof AudioContext === 'function' && typeof AudioWorkletNode === 'function'
}

export async function openAssistantMicrophone(onSamples: (samples: Int16Array) => void, signal: AbortSignal): Promise<AssistantMicrophone> {
  signal.throwIfAborted()
  const context = new AudioContext()
  let stream: MediaStream | undefined
  let source: MediaStreamAudioSourceNode | undefined
  let processor: AudioWorkletNode | undefined
  let closed = false
  let ended = false
  let endedCallback: (() => void) | undefined

  function close() {
    if (closed) return
    closed = true
    signal.removeEventListener('abort', close)
    stream?.getTracks().forEach(track => track.stop())
    source?.disconnect()
    if (processor) {
      processor.port.onmessage = null
      processor.port.close()
      processor.disconnect()
    }
    if (context.state !== 'closed') void context.close().catch(() => {})
  }

  function captureEnded() {
    if (closed) return
    ended = true
    close()
    endedCallback?.()
  }

  signal.addEventListener('abort', close, { once: true })
  try {
    // Resume while the microphone button's browser activation is still available.
    const resumed = context.resume()
    const [microphone] = await Promise.all([
      navigator.mediaDevices.getUserMedia({ audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true } }).then(result => {
        if (signal.aborted || closed) {
          result.getTracks().forEach(track => track.stop())
          signal.throwIfAborted()
          throw new DOMException('Audio input closed.', 'AbortError')
        }
        stream = result
        return result
      }),
      resumed,
      context.audioWorklet.addModule(processorUrl),
    ])
    signal.throwIfAborted()
    source = context.createMediaStreamSource(microphone)
    processor = new AudioWorkletNode(context, 'assistant-speech-capture', { channelCount: 1, channelCountMode: 'explicit' })
    processor.port.onmessage = event => {
      if (!closed && event.data instanceof Int16Array) onSamples(event.data)
    }
    processor.addEventListener('processorerror', captureEnded, { once: true })
    microphone.getAudioTracks().forEach(track => track.addEventListener('ended', captureEnded, { once: true }))
    source.connect(processor)
    processor.connect(context.destination)
    return { sampleRate: context.sampleRate, close, onEnded(callback) {
      endedCallback = callback
      if (ended) callback()
    } }
  } catch (error) {
    close()
    throw error
  }
}

export function assistantWave(chunks: readonly Int16Array[], length: number, sampleRate: number): Blob {
  const dataSize = length * 2
  const wave = new DataView(new ArrayBuffer(44 + dataSize))
  wave.setUint32(0, 0x52494646) // RIFF
  wave.setUint32(4, 36 + dataSize, true)
  wave.setUint32(8, 0x57415645) // WAVE
  wave.setUint32(12, 0x666d7420) // fmt
  wave.setUint32(16, 16, true)
  wave.setUint16(20, 1, true) // PCM
  wave.setUint16(22, 1, true) // Mono
  wave.setUint32(24, sampleRate, true)
  wave.setUint32(28, sampleRate * 2, true)
  wave.setUint16(32, 2, true)
  wave.setUint16(34, 16, true)
  wave.setUint32(36, 0x64617461) // data
  wave.setUint32(40, dataSize, true)

  let offset = 44
  for (const chunk of chunks) {
    const available = Math.min(chunk.length, (wave.byteLength - offset) / 2)
    for (let index = 0; index < available; index++, offset += 2) wave.setInt16(offset, chunk[index], true)
    if (offset === wave.byteLength) break
  }
  return new Blob([wave.buffer], { type: 'audio/wav' })
}
