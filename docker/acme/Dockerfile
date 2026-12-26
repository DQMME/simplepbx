FROM neilpang/acme.sh:3.1.8

# Match asterisk group GID (101) from docker/asterisk so simplepbx (gid 101)
# shares /var/lib/simplepbx-acme cleanly and Asterisk reads /etc/asterisk/keys.
RUN (getent group 101 >/dev/null || addgroup -g 101 -S asterisk) \
    && mkdir -p /var/lib/simplepbx-acme /var/lib/simplepbx-acme/acme-home /etc/asterisk/keys \
    && chown root:asterisk /var/lib/simplepbx-acme \
    && chmod 2770 /var/lib/simplepbx-acme \
    && chmod 700 /var/lib/simplepbx-acme/acme-home \
    && chmod 2750 /etc/asterisk/keys

COPY acme-worker.sh /usr/local/bin/acme-worker.sh
RUN chmod 755 /usr/local/bin/acme-worker.sh

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD test -f /tmp/acme-disabled || (test -f /var/lib/simplepbx-acme/heartbeat.json && test -n "$(find /var/lib/simplepbx-acme/heartbeat.json -mmin -2 2>/dev/null)") || exit 1

ENTRYPOINT ["/usr/local/bin/acme-worker.sh"]
