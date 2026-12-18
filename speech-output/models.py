"""Generate voice audio from model files already present in the image."""

from io import BytesIO
import json
from pathlib import Path
import re
import subprocess
import sys
import unicodedata
from textwrap import wrap
import wave

import numpy as np
import onnxruntime as ort

ROOT = Path("/opt/models")
RATE = 24000
MAX_SAMPLES = (4 * 1024 * 1024 - 44) // 2
ARABIC_LETTER_NAMES = dict(zip(
    "ABCDEFGHIJKLMNOPQRSTUVWXYZ",
    "إيه بي سي دي إي إف جي إتش آي جاي كيه إل إم إن أو بي كيو آر إس تي يو في دبليو إكس واي زد".split(),
    strict=True,
))
VOICE_LABELS = {
    "en-IN-female": ("en", "FEMALE", "female"),
    "en-IN-male": ("en", "MALE", "male"),
    "ar-female": ("ar", "FEMALE", "a000"),
    "ar-male": ("ar", "MALE", "am6"),
    "fr-FR-female": ("fr", "FEMALE", "siwis"),
}


class Unpronounceable(ValueError):
    """The requested voice cannot pronounce the text."""


class Models:
    def __init__(self):
        english = ROOT / "english"
        arabic = ROOT / "arabic"
        diacritizer = ROOT / "catt"
        for location in (english, arabic, diacritizer):
            sys.path.insert(0, str(location))

        from indic_tiny_tts import TinyTTSOnnx
        from tiny_voca_ar import arabic_frontend, numbers, text
        from catt_tashkeel import CATTEncoderDecoder

        self.english = TinyTTSOnnx.from_pretrained(english, threads=2)
        self.expand_numbers = numbers.expand_numbers
        self.arabic_text = text
        # The upstream adapter defaults to downloading missing weights. Always pass the bundled paths.
        arabic_frontend._diacritizer = CATTEncoderDecoder(
            encoder_path=str(diacritizer / "encoder.onnx"),
            decoder_path=str(diacritizer / "decoder.onnx"),
        )
        metadata = json.loads((arabic / "onnx" / "model.json").read_text(encoding="utf-8"))
        self.arabic_voices = metadata["voices"]
        self.arabic_max_tokens = metadata["max_tokens"]
        if metadata["sample_rate"] != RATE:
            raise RuntimeError("Unexpected Arabic sample rate")
        settings = ort.SessionOptions()
        settings.intra_op_num_threads = 2
        settings.inter_op_num_threads = 1
        self.arabic = ort.InferenceSession(
            str(arabic / "onnx" / "model.onnx"), settings, providers=["CPUExecutionProvider"],
        )
        french = ROOT / "french"
        config = json.loads((french / "fr_FR-siwis-medium.onnx.json").read_text(encoding="utf-8"))
        self.fr_vocab = config["phoneme_id_map"]
        self.fr_rate = config["audio"]["sample_rate"]
        self.fr_scales = config["inference"]
        settings.enable_cpu_mem_arena = False
        self.french = ort.InferenceSession(
            str(french / "fr_FR-siwis-medium.onnx"), settings, providers=["CPUExecutionProvider"],
        )

    def synthesize(self, voice, tone, text):
        locale, _, speaker = VOICE_LABELS[voice]
        warm = tone == "WARM"
        if locale == "en":
            if not re.search(r"[a-zA-Z0-9]", text):
                raise Unpronounceable()
            audio = self.english.synthesize(text, voice=speaker, speed=0.93 if warm else 1.0)
        elif locale == "fr":
            return wave_bytes(self.french_audio(text, warm), warm, self.fr_rate)
        else:
            audio = self.arabic_audio(text, self.arabic_voices.index(speaker), warm)
        return wave_bytes(audio, warm)

    def french_audio(self, text, warm):
        text = re.sub(r"\bDyna\b", "Daïna", text, flags=re.IGNORECASE)
        text = text.replace("’", "'").replace("«", "").replace("»", "")
        if not re.search(r"[a-zA-ZÀ-ÿŒœ0-9]", text):
            raise Unpronounceable()
        # Preserve punctuation for SIWIS. eSpeak supplies only phonemes and never
        # receives user input as command-line arguments or writes a sound file.
        clips = []
        total = 0
        if len(re.findall(r"[,.;:!?…]+", text)) > 24:
            raise Unpronounceable()
        pieces = [part for sentence in re.split(r"(?<=[.!?…])\s+", text)
                  for part in wrap(sentence, 150, break_on_hyphens=False)]
        vocab = self.fr_vocab
        scales = self.fr_scales
        for piece in pieces:
            clauses = re.findall(r"((?:[^,.;:!?…]|(?<=\d)[,.:](?=\d))+)([,.;:!?…]*)", piece)
            phones = []
            for clause, punctuation in clauses:
                if not clause.strip():
                    continue
                ipa = subprocess.run(
                    ["espeak-ng", "-q", "--ipa", "-v", "fr-fr", "--stdin"],
                    input=clause, encoding="utf-8", stdout=subprocess.PIPE,
                    stderr=subprocess.DEVNULL, timeout=3, check=True,
                ).stdout
                ipa = re.sub(r"\([a-z-]+\)", "", ipa)
                phones.append(" ".join(ipa.split()) + punctuation.replace("…", "."))
            if not phones:
                continue
            ids = vocab["^"] + vocab["_"]
            for token in unicodedata.normalize("NFD", " ".join(phones)):
                if token in vocab:
                    ids.extend(vocab[token])
                    ids.extend(vocab["_"])
            ids.extend(vocab["$"])
            if len(ids) > 1000:
                raise Unpronounceable()
            audio, = self.french.run(None, {
                "input": np.array([ids], dtype=np.int64),
                "input_lengths": np.array([len(ids)], dtype=np.int64),
                "scales": np.array([scales["noise_scale"], 1.06 if warm else scales["length_scale"],
                                    scales["noise_w"]], dtype=np.float32),
            })
            total += audio.size
            if total > MAX_SAMPLES:
                raise Unpronounceable()
            if clips:
                clips.append(np.zeros(self.fr_rate // 6, dtype=np.float32))
            clips.append(audio.reshape(-1))
        if not clips:
            raise Unpronounceable()
        return np.concatenate(clips)

    def arabic_audio(self, text, speaker, warm):
        # Read trip and order identifiers using Arabic letter names instead of dropping their prefixes.
        text = re.sub(
            r"[a-zA-Z]+", lambda match: " ".join(ARABIC_LETTER_NAMES[ch] for ch in match[0].upper()), text,
        )
        prepared = self.expand_numbers(text)
        pieces = [
            part
            for sentence in re.split(r"(?<=[.!?؟…])\s+", prepared)
            for part in wrap(sentence, 120, break_long_words=False, break_on_hyphens=False)
        ]
        clips = []
        gap = np.zeros(RATE // 10, dtype=np.float32)
        try:
            for piece in pieces:
                try:
                    phones = self.arabic_text.phonemize(piece)
                except self.arabic_text.NothingToPronounce:
                    continue
                if len(phones) > self.arabic_max_tokens:
                    raise Unpronounceable()
                audio, _ = self.arabic.run(None, {
                    "tokens": np.array([phones.ids], dtype=np.int64),
                    "stress": np.array([phones.stress], dtype=np.int64),
                    "voice": np.array([speaker], dtype=np.int64),
                    "speed": np.array([0.93 if warm else 1.0], dtype=np.float32),
                    "pitch_shift": np.array([0.0], dtype=np.float32),
                    "pitch_range": np.array([0.92 if warm else 1.0], dtype=np.float32),
                })
                clips.extend((audio[0], gap))
        finally:
            # This pinned upstream tokenizer memoizes phrases globally. Clear it after each request.
            self.arabic_text._cache = None
        if not clips:
            raise Unpronounceable()
        return np.concatenate(clips[:-1])


def wave_bytes(audio, warm, rate=RATE):
    audio = np.asarray(audio, dtype=np.float32).reshape(-1)
    if not audio.size or audio.size > MAX_SAMPLES or not np.isfinite(audio).all():
        raise Unpronounceable()
    peak = float(np.max(np.abs(audio)))
    if peak < 1e-5:
        raise Unpronounceable()
    samples = np.rint(audio * (32767 * (0.84 if warm else 0.9) / peak)).astype("<i2")
    buffer = BytesIO()
    with wave.open(buffer, "wb") as track:
        track.setnchannels(1)
        track.setsampwidth(2)
        track.setframerate(rate)
        track.writeframes(samples.tobytes())
    return buffer.getvalue()
