class AssistantSpeechProcessor extends AudioWorkletProcessor {
  constructor() {
    super()
    this.chunkLength = Math.round(sampleRate / 10)
    this.chunk = new Int16Array(this.chunkLength)
    this.offset = 0
  }

  process(inputs) {
    const channel = inputs[0]?.[0]
    if (!channel) return true

    for (const sample of channel) {
      const bounded = Math.max(-1, Math.min(1, sample))
      this.chunk[this.offset++] = bounded * (bounded < 0 ? 32768 : 32767)
      if (this.offset === this.chunkLength) {
        this.port.postMessage(this.chunk, [this.chunk.buffer])
        this.chunk = new Int16Array(this.chunkLength)
        this.offset = 0
      }
    }
    // Keep the capture graph running without sending microphone input to its output.
    return true
  }
}

registerProcessor('assistant-speech-capture', AssistantSpeechProcessor)
