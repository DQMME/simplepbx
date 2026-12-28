#!/bin/sh
set -eu

# Fail fast if required AMI credentials are missing (never echo secret values).
if [ -z "${ASTERISK_AMI_USER:-}" ]; then
    echo "ERROR: ASTERISK_AMI_USER must be set and non-empty" >&2
    exit 1
fi

if [ -z "${ASTERISK_AMI_SECRET:-}" ]; then
    echo "ERROR: ASTERISK_AMI_SECRET must be set and non-empty" >&2
    exit 1
fi

# Validate AMI credentials to prevent manager.conf injection and placeholder secrets.
case "${ASTERISK_AMI_USER}" in
    *[!A-Za-z0-9._-]*)
        echo "ERROR: ASTERISK_AMI_USER contains invalid characters (allowed: A-Z a-z 0-9 . _ -)" >&2
        exit 1
        ;;
esac

if [ "${#ASTERISK_AMI_USER}" -gt 64 ]; then
    echo "ERROR: ASTERISK_AMI_USER must be at most 64 characters" >&2
    exit 1
fi

if [ "${#ASTERISK_AMI_SECRET}" -lt 16 ]; then
    echo "ERROR: ASTERISK_AMI_SECRET must be at least 16 characters" >&2
    exit 1
fi

secret_lower="$(printf '%s' "${ASTERISK_AMI_SECRET}" | tr 'A-Z' 'a-z')"
case "${secret_lower}" in
    change-me*)
        echo "ERROR: ASTERISK_AMI_SECRET must not use a placeholder 'change-me*' value" >&2
        exit 1
        ;;
esac

case "${ASTERISK_AMI_SECRET}" in
    *[!A-Za-z0-9._~:/@+=!,%^-]*)
        echo "ERROR: ASTERISK_AMI_SECRET contains invalid characters (allowed: A-Z a-z 0-9 . _ ~ : / @ + = ! , % ^ -)" >&2
        exit 1
        ;;
esac

CERT_CN="${ASTERISK_CERT_CN:-simplepbx.local}"
case "${CERT_CN}" in
    ""|.*|*.|*[!A-Za-z0-9.-]*)
        echo "ERROR: ASTERISK_CERT_CN must be a valid DNS hostname (allowed: A-Z a-z 0-9 . -)" >&2
        exit 1
        ;;
esac

AMI_BIND_ADDR="${AMI_BIND_ADDR:-0.0.0.0}"
case "${AMI_BIND_ADDR}" in
    ""|*[!0-9A-Fa-f.:]*)
        echo "ERROR: AMI_BIND_ADDR must be a valid IPv4 or IPv6 address" >&2
        exit 1
        ;;
esac

AMI_PERMIT="${ASTERISK_AMI_PERMIT:-127.0.0.1/255.255.255.255,10.0.0.0/255.0.0.0,172.16.0.0/255.240.0.0,192.168.0.0/255.255.0.0}"
case "${AMI_PERMIT}" in
    ""|*[!0-9.,/]*)
        echo "ERROR: ASTERISK_AMI_PERMIT must be a comma-separated list of IP/netmask entries" >&2
        exit 1
        ;;
esac

SIMPLEPBX_CONF_DIR="/etc/asterisk/simplepbx"
KEYS_DIR="/etc/asterisk/keys"
SOUNDS_CUSTOM_DIR="/var/lib/asterisk/sounds/custom"
MOH_DIR="/var/lib/asterisk/moh"
VOICEMAIL_DIR="/var/spool/asterisk/voicemail"
CERT_FILE="${KEYS_DIR}/asterisk.pem"
KEY_FILE="${KEYS_DIR}/asterisk.key"

# Refuse symlinks on shared/sensitive directories before creating or chmod'ing anything.
for check_path in \
    "${SIMPLEPBX_CONF_DIR}" \
    "${KEYS_DIR}" \
    "${SOUNDS_CUSTOM_DIR}" \
    "${MOH_DIR}" \
    "${VOICEMAIL_DIR}" \
    "${VOICEMAIL_DIR}/default" \
    /etc/asterisk/manager.conf \
    "${CERT_FILE}" \
    "${KEY_FILE}"
do
    if [ -L "${check_path}" ]; then
        echo "ERROR: Refusing symlink at ${check_path}" >&2
        exit 1
    fi
done

mkdir -p \
    "${SIMPLEPBX_CONF_DIR}" \
    "${KEYS_DIR}" \
    "${SOUNDS_CUSTOM_DIR}" \
    "${MOH_DIR}" \
    "${VOICEMAIL_DIR}/default" \
    /var/log/asterisk \
    /var/run/asterisk \
    /var/cache/asterisk

if [ -n "$(find "${SIMPLEPBX_CONF_DIR}" "${KEYS_DIR}" -type l 2>/dev/null)" ]; then
    echo "ERROR: Refusing symlink(s) inside ${SIMPLEPBX_CONF_DIR} or ${KEYS_DIR}" >&2
    exit 1
fi

TMP_DIR=""
cleanup_tmp() {
    if [ -n "${TMP_DIR}" ] && [ -d "${TMP_DIR}" ]; then
        rm -rf "${TMP_DIR}"
    fi
}
trap cleanup_tmp EXIT INT TERM

# Generate self-signed TLS/DTLS certificate and key in a root-only temp directory if missing.
if [ ! -s "${CERT_FILE}" ] || [ ! -s "${KEY_FILE}" ]; then
    TMP_DIR="$(mktemp -d)"
    chmod 700 "${TMP_DIR}"
    TMP_CERT="${TMP_DIR}/asterisk.pem"
    TMP_KEY="${TMP_DIR}/asterisk.key"
    if ! openssl_err="$(
        umask 077
        openssl req -x509 -newkey rsa:2048 -nodes -days 3650 \
            -subj "/CN=${CERT_CN}" \
            -addext "subjectAltName=DNS:${CERT_CN}" \
            -keyout "${TMP_KEY}" \
            -out "${TMP_CERT}" 2>&1
    )"; then
        echo "ERROR: Failed to generate TLS certificate: ${openssl_err}" >&2
        exit 1
    fi
    chown asterisk:asterisk "${TMP_CERT}" "${TMP_KEY}"
    chmod 640 "${TMP_CERT}"
    chmod 600 "${TMP_KEY}"
    mv "${TMP_KEY}" "${KEY_FILE}"
    mv "${TMP_CERT}" "${CERT_FILE}"
    rm -rf "${TMP_DIR}"
    TMP_DIR=""
    echo "Generated self-signed TLS/DTLS certificate for CN=${CERT_CN}"
fi

# Write manager.conf atomically from a root-only temp directory with least-privilege write perms.
TMP_DIR="$(mktemp -d)"
chmod 700 "${TMP_DIR}"
MANAGER_TMP="${TMP_DIR}/manager.conf"
(
    umask 077
    {
        printf '[general]\n'
        printf 'enabled = yes\n'
        printf 'port = 5038\n'
        printf 'bindaddr = %s\n' "${AMI_BIND_ADDR}"
        printf 'displayconnects = no\n'
        printf 'webenabled = no\n'
        printf '\n'
        printf '[%s]\n' "${ASTERISK_AMI_USER}"
        printf 'secret = %s\n' "${ASTERISK_AMI_SECRET}"
        printf 'deny = 0.0.0.0/0.0.0.0\n'
        OLD_IFS="${IFS}"
        IFS=','
        for permit_entry in ${AMI_PERMIT}; do
            if [ -n "${permit_entry}" ]; then
                printf 'permit = %s\n' "${permit_entry}"
            fi
        done
        IFS="${OLD_IFS}"
        printf 'read = system,call,log,verbose,command,agent,user,config,dtmf,reporting,cdr,dialplan\n'
        printf 'write = system,call,agent,command,reporting\n'
    } > "${MANAGER_TMP}"
)
chown asterisk:asterisk "${MANAGER_TMP}"
chmod 600 "${MANAGER_TMP}"
mv "${MANAGER_TMP}" /etc/asterisk/manager.conf
rm -rf "${TMP_DIR}"
TMP_DIR=""
trap - EXIT INT TERM

# Ensure default config files exist for first boot before SimplePBX applies config.
if [ ! -e "${SIMPLEPBX_CONF_DIR}/http_simplepbx.conf" ]; then
    cat > "${SIMPLEPBX_CONF_DIR}/http_simplepbx.conf" <<EOF
[general]
enabled=yes
bindaddr=0.0.0.0
bindport=8088
tlsenable=yes
tlsbindaddr=0.0.0.0:8089
tlscertfile=/etc/asterisk/keys/asterisk.pem
tlsprivatekey=/etc/asterisk/keys/asterisk.key
EOF
fi

if [ ! -e "${SIMPLEPBX_CONF_DIR}/rtp_simplepbx.conf" ]; then
    cat > "${SIMPLEPBX_CONF_DIR}/rtp_simplepbx.conf" <<EOF
[general]
rtpstart=10000
rtpend=10199
icesupport=yes
EOF
fi

if [ ! -e "${SIMPLEPBX_CONF_DIR}/voicemail_simplepbx.conf" ]; then
    cat > "${SIMPLEPBX_CONF_DIR}/voicemail_simplepbx.conf" <<EOF
[general]
format=wav16|wav
serveremail=simplepbx
attach=yes
maxsecs=180
minsecs=3
maxsilence=2
maxlogins=3
EOF
fi

if [ ! -s "${SIMPLEPBX_CONF_DIR}/codecs_simplepbx.conf" ]; then
    cat > "${SIMPLEPBX_CONF_DIR}/codecs_simplepbx.conf" <<EOF
[opus]
type=opus
max_bandwidth=full
max_playback_rate=48000
bitrate=auto
fec=yes
cbr=no
dtx=no
packet_loss=5
complexity=10
EOF
fi

if [ ! -s "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf" ]; then
    cat > "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf" <<EOF
; Default transports seeded before first SimplePBX config apply
[global]
type=global
keep_alive_interval=30

[transport-udp]
type=transport
protocol=udp
bind=0.0.0.0:5060

[transport-tcp]
type=transport
protocol=tcp
bind=0.0.0.0:5060
tcp_keepalive_enable=yes
tcp_keepalive_idle_time=30
tcp_keepalive_interval_time=10
tcp_keepalive_probe_count=3

[transport-tls]
type=transport
protocol=tls
bind=0.0.0.0:5061
cert_file=/etc/asterisk/keys/asterisk.pem
priv_key_file=/etc/asterisk/keys/asterisk.key
ca_list_file=/etc/ssl/certs/ca-certificates.crt
verify_server=yes
method=tlsv1_2
allow_reload=yes
tcp_keepalive_enable=yes
tcp_keepalive_idle_time=30
tcp_keepalive_interval_time=10
tcp_keepalive_probe_count=3

[transport-ws]
type=transport
protocol=ws
bind=0.0.0.0

[transport-wss]
type=transport
protocol=wss
bind=0.0.0.0
EOF
fi

# Ensure placeholder empty files exist for every #include referenced by base-config/.
for inc in \
    pjsip_simplepbx.conf \
    extensions_simplepbx.conf \
    queues_simplepbx.conf \
    voicemail_simplepbx.conf \
    musiconhold_simplepbx.conf \
    confbridge_simplepbx.conf \
    rtp_simplepbx.conf \
    http_simplepbx.conf \
    res_parking_simplepbx.conf \
    codecs_simplepbx.conf
do
    if [ ! -e "${SIMPLEPBX_CONF_DIR}/${inc}" ]; then
        : > "${SIMPLEPBX_CONF_DIR}/${inc}"
    fi
done

# Migrate existing generated configs from method=default (TLS 1.0 in Asterisk 22) to method=tlsv1_2
# and enable allow_reload=yes on [transport-tls] so cert renewals rebind port 5061 cleanly.
if [ -f "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf" ] && [ ! -L "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf" ]; then
    needs_tls_migration=0
    if grep -qx 'method=default' "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf"; then
        needs_tls_migration=1
    elif grep -qx '\[transport-tls\]' "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf" && ! awk '/^\[transport-tls\]$/{in_tls=1; next} /^\[/{in_tls=0} in_tls && /^allow_reload=yes$/{found=1} END{exit (found ? 0 : 1)}' "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf"; then
        needs_tls_migration=1
    fi
    if [ "${needs_tls_migration}" -eq 1 ]; then
        trap cleanup_tmp EXIT INT TERM
        TMP_DIR="$(mktemp -d)"
        chmod 700 "${TMP_DIR}"
        PJSIP_TMP="${TMP_DIR}/pjsip_simplepbx.conf"
        awk '
            /^\[transport-tls\]$/ { in_tls=1; has_reload=0; print; next }
            /^\[/ {
                if (in_tls && !has_reload) { print "allow_reload=yes" }
                in_tls=0
                print
                next
            }
            {
                if ($0 == "method=default") { print "method=tlsv1_2"; next }
                if (in_tls && $0 ~ /^allow_reload=/) { has_reload=1; print "allow_reload=yes"; next }
                print
            }
            END { if (in_tls && !has_reload) { print "allow_reload=yes" } }
        ' "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf" > "${PJSIP_TMP}"
        chown asterisk:asterisk "${PJSIP_TMP}"
        chmod 660 "${PJSIP_TMP}"
        mv "${PJSIP_TMP}" "${SIMPLEPBX_CONF_DIR}/pjsip_simplepbx.conf"
        rm -rf "${TMP_DIR}"
        TMP_DIR=""
        trap - EXIT INT TERM
        echo "Migrated pjsip_simplepbx.conf TLS transport to method=tlsv1_2 and allow_reload=yes"
    fi
fi

# Ensure ownership and setgid group permissions so asterisk and simplepbx share volumes cleanly.
chown -R asterisk:asterisk \
    "${SIMPLEPBX_CONF_DIR}" \
    "${KEYS_DIR}" \
    "${SOUNDS_CUSTOM_DIR}" \
    "${MOH_DIR}" \
    "${VOICEMAIL_DIR}" \
    /var/log/asterisk \
    /var/run/asterisk \
    /var/cache/asterisk

chmod 2770 \
    "${SIMPLEPBX_CONF_DIR}" \
    "${VOICEMAIL_DIR}" \
    "${VOICEMAIL_DIR}/default"

chmod 2750 "${KEYS_DIR}"

chmod 2775 \
    "${SOUNDS_CUSTOM_DIR}" \
    "${MOH_DIR}"

find "${SIMPLEPBX_CONF_DIR}" -type d -exec chmod 2770 {} +
find "${SIMPLEPBX_CONF_DIR}" -type f -exec chmod 660 {} +
find "${VOICEMAIL_DIR}" -type d -exec chmod 2770 {} +
find "${VOICEMAIL_DIR}" -type f -exec chmod 660 {} +
find "${SOUNDS_CUSTOM_DIR}" "${MOH_DIR}" -type d -exec chmod 2775 {} +
find "${SOUNDS_CUSTOM_DIR}" "${MOH_DIR}" -type f -exec chmod 664 {} +
chmod 640 "${CERT_FILE}"
chmod 600 "${KEY_FILE}"

# Ensure voicemail/recordings created by Asterisk remain group-readable/writable by simplepbx.
umask 007

# Watch asterisk.pem/asterisk.key for external/ACME renewals and reload PJSIP live without downtime.
tls_cert_watcher() {
    last_fp=""
    if [ -f "${CERT_FILE}" ] && [ ! -L "${CERT_FILE}" ] && [ -f "${KEY_FILE}" ] && [ ! -L "${KEY_FILE}" ]; then
        last_fp="$(sha256sum "${CERT_FILE}" "${KEY_FILE}" 2>/dev/null || true)"
    fi
    while true; do
        sleep 15
        if [ ! -s "${CERT_FILE}" ] || [ -L "${CERT_FILE}" ] || [ ! -s "${KEY_FILE}" ] || [ -L "${KEY_FILE}" ]; then
            continue
        fi
        cur_fp="$(sha256sum "${CERT_FILE}" "${KEY_FILE}" 2>/dev/null || true)"
        if [ -n "${cur_fp}" ] && [ "${cur_fp}" != "${last_fp}" ]; then
            pub_cert="$(openssl x509 -in "${CERT_FILE}" -pubkey -noout 2>/dev/null || true)"
            pub_key="$(openssl pkey -in "${KEY_FILE}" -pubout 2>/dev/null || true)"
            if [ -n "${pub_cert}" ] && [ "${pub_cert}" = "${pub_key}" ]; then
                if asterisk -rx "module reload res_pjsip.so" >/dev/null 2>&1; then
                    echo "Reloaded res_pjsip.so after TLS certificate update"
                    last_fp="${cur_fp}"
                fi
            fi
        fi
    done
}
tls_cert_watcher &

exec /usr/sbin/asterisk -f -U asterisk -G asterisk
