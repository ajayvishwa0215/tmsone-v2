"""Internal HTTP service for Dyna's bundled voices."""

from functools import partial
from hashlib import sha256
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import logging
import sys
from threading import BoundedSemaphore

from models import Models, Unpronounceable, VOICE_LABELS

MAX_JSON_BYTES = 8192
MAX_TEXT_UNITS = 500
SUPPORTED_TONES = ("WARM", "STANDARD")
VOICES = [
    {"id": key, "locale": locale, "gender": gender}
    for key, (locale, gender, _) in VOICE_LABELS.items()
]


class Handler(BaseHTTPRequestHandler):
    def __init__(self, *args, models, permit):
        self.models = models
        self.permit = permit
        super().__init__(*args)

    def setup(self):
        self.request.settimeout(8)
        super().setup()

    def log_message(self, *args):
        # Request data, including reply text, is never written to logs.
        pass

    def reply(self, status, body=None, content_type="application/json"):
        payload = body if content_type == "audio/wav" else json.dumps(body or {}).encode()
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(payload)
        except (BrokenPipeError, ConnectionResetError, TimeoutError):
            pass

    def do_GET(self):
        if self.path == "/health":
            self.reply(HTTPStatus.OK, {"status": "UP"})
        elif self.path == "/voices":
            self.reply(HTTPStatus.OK, {"voices": VOICES})
        else:
            self.reply(HTTPStatus.NOT_FOUND)

    def do_POST(self):
        if self.path != "/synthesize":
            self.reply(HTTPStatus.NOT_FOUND)
            return
        try:
            body = self.read_request()
        except (ValueError, TypeError, OSError):
            self.reply(HTTPStatus.BAD_REQUEST)
            return
        if not self.permit.acquire(blocking=False):
            self.reply(HTTPStatus.TOO_MANY_REQUESTS)
            return
        try:
            audio = self.models.synthesize(**body)
        except Unpronounceable:
            self.reply(HTTPStatus.BAD_REQUEST)
        except Exception as failure:
            logging.warning("Bundled speech synthesis failed (%s)", type(failure).__name__)
            self.reply(HTTPStatus.SERVICE_UNAVAILABLE)
        else:
            self.reply(HTTPStatus.OK, audio, "audio/wav")
        finally:
            self.permit.release()

    def read_request(self):
        size = int(self.headers.get("Content-Length", "0"))
        if self.headers.get_content_type() != "application/json" or not 0 < size <= MAX_JSON_BYTES:
            raise ValueError()
        body = json.loads(self.rfile.read(size))
        if not isinstance(body, dict) or set(body) != {"text", "tone", "voice"}:
            raise ValueError()
        voice, tone, text = body["voice"], body["tone"], body["text"]
        if voice not in VOICE_LABELS or tone not in SUPPORTED_TONES or not isinstance(text, str):
            raise ValueError()
        text = " ".join(text.split())
        if not text or len(text.encode("utf-16-le")) > MAX_TEXT_UNITS * 2:
            raise ValueError()
        return {"voice": voice, "tone": tone, "text": text}


def smoke_test(models):
    english = "Hello, I am Dyna. Two shipments are delayed by 30 minutes."
    arabic = "مرحبًا، أنا داينا. تأخرت شحنتان أكثر من 30 دقيقة."
    samples = {"en": english, "ar": arabic, "fr": "Bonjour, je suis Dyna. Deux livraisons ont trente minutes de retard."}
    signatures = set()
    for voice in VOICES:
        audio = models.synthesize(voice["id"], "WARM", samples[voice["locale"]])
        if audio[:4] != b"RIFF" or audio[8:12] != b"WAVE" or len(audio) < 10000:
            raise RuntimeError("Bundled voice produced invalid WAV: " + voice["id"])
        signatures.add(sha256(audio).digest())
        print("Bundled voice passed offline synthesis:", voice["id"])
    if len(signatures) != len(VOICES):
        raise RuntimeError("Bundled voices produced duplicate speech")


if __name__ == "__main__":
    models = Models()
    if sys.argv[1:] == ["--smoke"]:
        smoke_test(models)
    else:
        handler = partial(Handler, models=models, permit=BoundedSemaphore(1))
        ThreadingHTTPServer(("0.0.0.0", 8091), handler).serve_forever()
