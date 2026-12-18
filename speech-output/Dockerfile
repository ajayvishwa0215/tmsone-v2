FROM python:3.12-slim-bookworm AS model-assets
ENV HF_HUB_DISABLE_XET=1 \
    HF_HUB_DISABLE_IMPLICIT_TOKEN=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1
RUN pip install --no-cache-dir huggingface_hub==0.36.0
COPY fetch_models.py /tmp/fetch_models.py
RUN python /tmp/fetch_models.py
COPY fetch_french.py /tmp/fetch_french.py
RUN python /tmp/fetch_french.py

FROM python:3.12-slim-bookworm AS worker
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1 \
    CATT_THREADS=2
RUN pip install --no-cache-dir numpy==2.3.5 onnxruntime==1.23.2 tqdm==4.67.1
RUN apt-get update && apt-get install -y --no-install-recommends espeak-ng && rm -rf /var/lib/apt/lists/*
COPY --from=model-assets /opt/models/ /opt/models/
WORKDIR /opt/dyna
COPY models.py server.py VOICE-NOTICES.md ./
USER 10001:10001
RUN --network=none python server.py --smoke
EXPOSE 8091
CMD ["python", "/opt/dyna/server.py"]
