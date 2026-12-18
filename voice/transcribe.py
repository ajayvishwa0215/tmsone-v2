"""Private HTTP worker for the tmsOne.ai speech input feature."""

import io
import json
import os
import unicodedata
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from threading import BoundedSemaphore
from urllib.parse import parse_qs, urlsplit

import av
import numpy as np
from faster_whisper import WhisperModel
from faster_whisper.tokenizer import Tokenizer


MAX_BYTES = 4 * 1024 * 1024
SAMPLE_RATE = 16_000
MAX_SAMPLES = 17 * SAMPLE_RATE
MAX_WAKE_BYTES = 768 * 1024
MAX_WAKE_SAMPLES = 3 * SAMPLE_RATE
WAKE_PHRASES = {
    "en": {"hey dyna", "hey dina", "hey dinah", "hey daina"},
    "ar": {"يا داينا", "يا دينا"},
    "fr": {"bonjour dyna", "bonjour dina", "bonjour daina"},
}
WAKE_VOCABULARY = {
    "en": "Hey Dyna.",
    "ar": "يا داينا.",
    "fr": "Bonjour Dyna.",
}
LANGUAGES = WAKE_PHRASES.keys()
FORMATS = {
    "audio/webm": "matroska",
    "audio/ogg": "ogg",
    "audio/mp4": "mov",
    "audio/wav": "wav",
    "audio/x-wav": "wav",
}
TRANSCRIPTION_SLOT = BoundedSemaphore(1)


class InvalidAudio(ValueError):
    pass


def decode_audio(payload, audio_format, max_samples=MAX_SAMPLES):
    resampler = av.AudioResampler(format="s16", layout="mono", rate=SAMPLE_RATE)
    chunks = []
    sample_count = 0

    def add_frame(frame):
        nonlocal sample_count
        sample_count += frame.samples
        if sample_count > max_samples:
            raise InvalidAudio()
        if frame.samples:
            chunks.append(frame.to_ndarray().reshape(-1))

    with av.open(io.BytesIO(payload), format=audio_format, mode="r") as container:
        if len(container.streams.audio) != 1 or container.streams.video:
            raise InvalidAudio()
        stream = container.streams.audio[0]
        if stream.duration is not None and stream.time_base is not None:
            if stream.duration * stream.time_base > max_samples / SAMPLE_RATE + 1:
                raise InvalidAudio()
        for frame in container.decode(stream):
            for output in resampler.resample(frame):
                add_frame(output)
        for output in resampler.resample(None):
            add_frame(output)

    if sample_count < SAMPLE_RATE // 4:
        raise InvalidAudio()
    return np.concatenate(chunks).astype(np.float32) / 32768


def preview_text(model, audio, language):
    # Only encode the audio so far and a short tail to keep previews responsive.
    tokenizer = Tokenizer(model.hf_tokenizer, model.model.is_multilingual, task="transcribe", language=language)
    features = model.feature_extractor(np.pad(audio, (0, SAMPLE_RATE * 3 // 10)), padding=0)
    encoded = model.encode(features)
    result = model.model.generate(
        encoded, [[*tokenizer.sot_sequence, tokenizer.no_timestamps]], beam_size=1,
        max_length=min(120, 16 + len(audio) * 10 // SAMPLE_RATE),
        no_repeat_ngram_size=3, suppress_blank=True, suppress_tokens=[-1], return_no_speech_prob=True,
    )[0]
    if result.no_speech_prob >= 0.6:
        return ""
    return " ".join(tokenizer.decode(result.sequences_ids[0]).split())


def matches_wake_phrase(model, audio, language):
    if np.mean(np.square(audio)) < 0.004 ** 2:
        return False
    # Normalize the leading silence so frame boundaries don't change the
    # spelling of very short phrases across microphone devices.
    frame = SAMPLE_RATE // 100
    energy = np.mean(audio[:len(audio) // frame * frame].reshape(-1, frame) ** 2, axis=1)
    audible = np.flatnonzero(energy > 0.008 ** 2)
    if not audible.size:
        return False
    speech = audio[audible[0] * frame:]
    lead = SAMPLE_RATE // 5
    tokenizer = Tokenizer(model.hf_tokenizer, model.model.is_multilingual, task="transcribe", language=language)
    # Give the multilingual recognizer the uncommon name's spelling and enough
    # silence to finish a very short utterance without repeating the words.
    prompt = [tokenizer.sot_prev, *tokenizer.encode(" " + WAKE_VOCABULARY[language]),
              *tokenizer.sot_sequence, tokenizer.no_timestamps]
    features = model.feature_extractor(np.pad(speech, (lead, SAMPLE_RATE * 6 - lead - len(speech))), padding=0)
    result = model.model.generate(
        model.encode(features), [prompt], beam_size=3, max_length=len(prompt) + 22,
        suppress_blank=True, suppress_tokens=[-1], return_no_speech_prob=True, return_scores=True,
    )[0]
    if result.no_speech_prob >= 0.6 or result.scores[0] < -0.75:
        return False
    text = unicodedata.normalize("NFKD" if language == "fr" else "NFKC",
                                 tokenizer.decode(result.sequences_ids[0])).casefold()
    letters = (c for c in text if c != "ـ" and not unicodedata.category(c).startswith("M"))
    phrase = " ".join("".join(c if c.isalnum() else " " for c in letters).split())
    return phrase in WAKE_PHRASES[language]


class Handler(BaseHTTPRequestHandler):
    def setup(self):
        self.request.settimeout(8)
        super().setup()

    def log_message(self, *_args):
        # Request logs should not contain command contents or transcripts.
        return

    def reply(self, status, body):
        encoded = json.dumps(body, ensure_ascii=False).encode("utf-8")
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(encoded)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(encoded)
        except OSError:
            # A cancelled request may close the client connection during inference.
            return

    def do_GET(self):
        if self.path == "/health":
            self.reply(200, {"ready": True})
        else:
            self.reply(404, {"error": "not_found"})

    def do_POST(self):
        path = urlsplit(self.path)
        if path.path != "/transcribe":
            self.reply(404, {"error": "not_found"})
            return
        query = parse_qs(path.query)
        language, *remaining = query.get("language", [""])
        preview, *extra_modes = query.get("preview", ["false"])
        wake, *extra_wake_modes = query.get("wake", ["false"])
        audio_format = FORMATS.get(self.headers.get_content_type())
        if (remaining or extra_modes or extra_wake_modes or preview not in {"true", "false"} or wake not in {"true", "false"}
                or (preview == "true" and wake == "true") or language not in LANGUAGES or audio_format is None):
            self.reply(400, {"error": "unsupported_audio"})
            return
        try:
            size = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            size = 0
        wake = wake == "true"
        if not 0 < size <= (MAX_WAKE_BYTES if wake else MAX_BYTES):
            self.reply(413, {"error": "invalid_size"})
            return
        if not TRANSCRIPTION_SLOT.acquire(blocking=False):
            self.reply(429, {"error": "busy"})
            return
        try:
            try:
                payload = self.rfile.read(size)
                if len(payload) != size:
                    raise InvalidAudio()
                audio = decode_audio(payload, audio_format, MAX_WAKE_SAMPLES if wake else MAX_SAMPLES)
            except (ValueError, av.error.FFmpegError, OSError):
                self.reply(422, {"error": "invalid_audio"})
                return

            try:
                if wake:
                    self.reply(200, {"detected": matches_wake_phrase(self.server.model, audio, language)})
                    return
                if preview == "true":
                    text = preview_text(self.server.model, audio, language)
                else:
                    segments, _ = self.server.model.transcribe(
                        audio, language=language, task="transcribe", beam_size=3,
                        vad_filter=True, condition_on_previous_text=False, without_timestamps=True,
                    )
                    text = " ".join(" ".join(segment.text.split()) for segment in segments).strip()
            except (RuntimeError, ValueError):
                self.reply(503, {"error": "transcription_unavailable"})
                return
            if not text:
                self.reply(422, {"error": "no_speech"})
                return
            self.reply(200, {"text": text[:200]})
        finally:
            TRANSCRIPTION_SLOT.release()


def main():
    model = WhisperModel("/opt/whisper", device="cpu", compute_type="int8", local_files_only=True,
                         cpu_threads=int(os.environ.get("TMSONE_VOICE_THREADS", "3")), num_workers=1)
    with ThreadingHTTPServer(("0.0.0.0", 8090), Handler) as server:
        server.model = model
        server.serve_forever()


if __name__ == "__main__":
    main()
