"""Add the pinned French SIWIS voice at build time, never during playback."""

from hashlib import file_digest
from pathlib import Path
from shutil import copyfileobj
from urllib.request import urlopen

REVISION = "614fc090ceb399b07c52e6c9e4c8cc6523a44b9f"
SOURCE = f"https://huggingface.co/rhasspy/piper-voices/resolve/{REVISION}/fr/fr_FR/siwis/medium"
FILES = {
    "fr_FR-siwis-medium.onnx": "b1d946fd68d0347155fa59bce0a018924abbef3c1561181db45ca463d83963ef",
    "fr_FR-siwis-medium.onnx.json": "3b3efdbcdcae930c40d8255527170ec5c87bf05e510b67f53d75fd028df40f43",
    "MODEL_CARD": "f75d76ec577b5e7a49a7462883d31ef65383022387818a9a0b75bdaf90b9010c",
}
directory = Path("/opt/models/french")
directory.mkdir(exist_ok=True)
for name, digest in FILES.items():
    file = directory / name
    with urlopen(f"{SOURCE}/{name}", timeout=120) as response, file.open("wb") as target:
        copyfileobj(response, target)
    with file.open("rb") as data:
        if file_digest(data, "sha256").hexdigest() != digest:
            raise RuntimeError(f"French voice checksum mismatch for {name}")
