FROM alpine:3.25

RUN apk add --no-cache \
    sipp \
    python3 \
    py3-httpx \
    py3-websockets \
    ffmpeg \
    ca-certificates

WORKDIR /app
COPY scenarios/ /app/scenarios/
COPY run_e2e.py /app/run_e2e.py
RUN chmod 755 /app/run_e2e.py && mkdir -p /app/media

ENTRYPOINT ["python3", "-u", "/app/run_e2e.py"]
