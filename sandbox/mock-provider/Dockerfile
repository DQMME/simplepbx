FROM alpine:3.25

RUN apk add --no-cache \
    asterisk \
    asterisk-srtp \
    tzdata \
    ca-certificates

RUN mkdir -p \
        /etc/asterisk \
        /var/lib/asterisk/keys \
        /var/log/asterisk \
        /var/run/asterisk \
        /var/cache/asterisk \
    && chown -R asterisk:asterisk \
        /etc/asterisk \
        /var/lib/asterisk \
        /var/log/asterisk \
        /var/run/asterisk \
        /var/cache/asterisk

COPY --chown=asterisk:asterisk base-config/*.conf /etc/asterisk/
RUN chmod 640 /etc/asterisk/*.conf

COPY entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod 755 /usr/local/bin/entrypoint.sh

EXPOSE 5060/udp 5060/tcp 5038/tcp

HEALTHCHECK --interval=10s --timeout=5s --start-period=15s --retries=5 \
    CMD asterisk -rx "core show uptime" || exit 1

ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
