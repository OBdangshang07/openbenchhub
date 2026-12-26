FROM python:3.13-slim@sha256:7c61056e61ac89e852de05f3dc6fa51a6dd2181797bceed46aa725dd7cb2cd3b
RUN pip install --no-cache-dir Pillow==12.3.0
WORKDIR /app
COPY infra/media-worker/worker.py /app/worker.py
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 MEDIA_ROOT=/data
USER 10001:10001
CMD ["python", "/app/worker.py"]
