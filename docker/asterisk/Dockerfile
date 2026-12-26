FROM alpine:3.25

# Alpine 3.25 ships Asterisk 22 LTS (uid=100(asterisk), gid=101(asterisk)).
# SimplePBX runs in the same GID (101) to read/write shared volumes without root.
RUN apk add --no-cache \
    asterisk \
    asterisk-opus \
    asterisk-srtp \
    asterisk-sounds-en \
    asterisk-sounds-moh \
    openssl \
    sox \
    tzdata \
    ca-certificates

# Create shared directories with setgid so files created by asterisk or simplepbx
# inherit group asterisk (101).
RUN mkdir -p \
        /etc/asterisk/simplepbx \
        /etc/asterisk/keys \
        /var/lib/asterisk/sounds/custom \
        /var/lib/asterisk/moh \
        /var/lib/asterisk/keys \
        /var/spool/asterisk/voicemail/default \
        /var/log/asterisk \
        /var/run/asterisk \
        /var/cache/asterisk \
    && ln -sfn /var/lib/asterisk/sounds/custom /usr/share/asterisk/sounds/custom \
    && cp -n /usr/share/asterisk/moh/*.wav /var/lib/asterisk/moh/ 2>/dev/null || true \
    && chown -R asterisk:asterisk \
        /etc/asterisk \
        /var/lib/asterisk \
        /var/spool/asterisk \
        /var/log/asterisk \
        /var/run/asterisk \
        /var/cache/asterisk \
    && chmod 2770 \
        /etc/asterisk/simplepbx \
        /etc/asterisk/keys \
        /var/spool/asterisk/voicemail \
        /var/spool/asterisk/voicemail/default \
    && chmod 2775 \
        /var/lib/asterisk/sounds/custom \
        /var/lib/asterisk/moh \
    && chmod 664 /var/lib/asterisk/moh/*.wav 2>/dev/null || true

COPY --chown=asterisk:asterisk base-config/*.conf /etc/asterisk/
RUN chmod 640 /etc/asterisk/*.conf

COPY entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod 755 /usr/local/bin/entrypoint.sh

EXPOSE 5060/udp 5060/tcp 5061/tcp 8088/tcp 8089/tcp 5038/tcp

HEALTHCHECK --interval=15s --timeout=5s --start-period=15s --retries=3 \
    CMD asterisk -rx "core show uptime" || exit 1

ENTRYPOINT ["/usr/local/bin/entrypoint.sh"]
