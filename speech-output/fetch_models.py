"""Fetch the reviewed model revisions while building the image."""

from hashlib import file_digest
from pathlib import Path
from shutil import copyfileobj
from urllib.request import urlopen
from zipfile import ZipFile

from huggingface_hub import snapshot_download

ROOT = Path("/opt/models")

snapshot_download(
    "sulabhkatiyar/indic-tiny-tts-english",
    revision="c2b1dd7607a2198483a7373a4d861e6663cc1c7c",
    allow_patterns=["LICENSE.md", "README.md", "config.json", "onnx/*", "indic_tiny_tts/**"],
    local_dir=ROOT / "english",
)
snapshot_download(
    "oddadmix/tiny-voca-arabic-v2.1",
    revision="8562a4eabc31f6d01f3c65ac96df4ad9f6af254b",
    allow_patterns=["LICENSE", "README.md", "onnx/*", "code/*.py"],
    local_dir=ROOT / "arabic",
)
(ROOT / "arabic" / "code").rename(ROOT / "arabic" / "tiny_voca_ar")
snapshot_download(
    "oddadmix/tiny-voca-arabic-v2",
    repo_type="space",
    revision="e342d3b297215bb3d56c01e2f0f63a13406dea72",
    allow_patterns=["catt_tashkeel/*"],
    local_dir=ROOT / "catt",
)

# The upstream release lists this archive's SHA-256. Extract only the exact model files.
archive = Path("/tmp/catt-ed.zip")
with urlopen("https://github.com/abjadai/catt/releases/download/v2/ed_model_onnx.zip", timeout=45) as response:
    with archive.open("wb") as target:
        copyfileobj(response, target)
with archive.open("rb") as source:
    if file_digest(source, "sha256").hexdigest() != "75d2a6360725c7e0bbb238b5a950f621fb8e30b21ad7c65e91e0f36759bcb3ce":
        raise RuntimeError("CATT encoder-decoder archive checksum mismatch")
with ZipFile(archive) as models:
    for filename in ("encoder.onnx", "decoder.onnx"):
        entry, = [name for name in models.namelist() if Path(name).name == filename]
        with models.open(entry) as source, (ROOT / "catt" / filename).open("wb") as target:
            copyfileobj(source, target)
