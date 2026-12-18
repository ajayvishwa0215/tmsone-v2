FROM python:3.12-slim-bookworm AS dependencies

ENV PIP_DISABLE_PIP_VERSION_CHECK=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1
RUN pip install --no-cache-dir faster-whisper==1.2.1

FROM dependencies AS model

ENV HF_HUB_DISABLE_XET=1
RUN python -c "from huggingface_hub import snapshot_download; snapshot_download('Systran/faster-whisper-small', revision='536b0662742c02347bc0e980a01041f333bce120', allow_patterns=['config.json','model.bin','tokenizer.json','vocabulary.txt'], local_dir='/opt/whisper')"

FROM dependencies AS voice

ENV HF_HUB_OFFLINE=1 \
    TMSONE_VOICE_THREADS=3
COPY --from=model /opt/whisper/ /opt/whisper/
COPY transcribe.py /opt/voice/transcribe.py
USER 10001:10001
EXPOSE 8090
CMD ["python", "/opt/voice/transcribe.py"]
