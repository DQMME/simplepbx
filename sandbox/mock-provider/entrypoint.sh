#!/bin/sh
set -eu

require_var() {
    name="$1"
    val="$2"
    if [ -z "${val}" ]; then
        echo "ERROR: ${name} must be set and non-empty" >&2
        exit 1
    fi
}

validate_user() {
    name="$1"
    val="$2"
    require_var "${name}" "${val}"
    case "${val}" in
        *[!A-Za-z0-9._-]*)
            echo "ERROR: ${name} contains invalid characters" >&2
            exit 1
            ;;
    esac
}

validate_secret() {
    name="$1"
    val="$2"
    require_var "${name}" "${val}"
    case "${val}" in
        *[!A-Za-z0-9._~:/@+=!,%^-]*)
            echo "ERROR: ${name} contains invalid characters" >&2
            exit 1
            ;;
    esac
}

validate_user "MOCK_TRUNK_USER" "${MOCK_TRUNK_USER:-}"
validate_secret "MOCK_TRUNK_SECRET" "${MOCK_TRUNK_SECRET:-}"
validate_user "ASTERISK_AMI_USER" "${ASTERISK_AMI_USER:-}"
validate_secret "ASTERISK_AMI_SECRET" "${ASTERISK_AMI_SECRET:-}"

PEER_HOST="${SIMPLEPBX_ASTERISK_HOST:-asterisk}"
PEER_PORT="${SIMPLEPBX_ASTERISK_PORT:-5060}"
case "${PEER_HOST}" in
    ""|.*|*.|*[!A-Za-z0-9.-]*)
        echo "ERROR: SIMPLEPBX_ASTERISK_HOST contains invalid characters" >&2
        exit 1
        ;;
esac
case "${PEER_PORT}" in
    ""|*[!0-9]*)
        echo "ERROR: SIMPLEPBX_ASTERISK_PORT must be numeric" >&2
        exit 1
        ;;
esac

write_secure_conf() {
    dest="$1"
    tmp="${dest}.tmp.$$"
    trap 'rm -f "${tmp}"' EXIT INT TERM
    (
        umask 077
        cat > "${tmp}"
    )
    chown asterisk:asterisk "${tmp}"
    chmod 600 "${tmp}"
    mv "${tmp}" "${dest}"
    trap - EXIT INT TERM
}

{
    printf '[transport-udp]\n'
    printf 'type = transport\n'
    printf 'protocol = udp\n'
    printf 'bind = 0.0.0.0:5060\n'
    printf 'local_net = 10.0.0.0/8\n'
    printf 'local_net = 172.16.0.0/12\n'
    printf 'local_net = 192.168.0.0/16\n'
    printf '\n'
    printf '[transport-tcp]\n'
    printf 'type = transport\n'
    printf 'protocol = tcp\n'
    printf 'bind = 0.0.0.0:5060\n'
    printf 'local_net = 10.0.0.0/8\n'
    printf 'local_net = 172.16.0.0/12\n'
    printf 'local_net = 192.168.0.0/16\n'
    printf '\n'
    printf '[%s]\n' "${MOCK_TRUNK_USER}"
    printf 'type = aor\n'
    printf 'max_contacts = 2\n'
    printf 'remove_existing = yes\n'
    printf '\n'
    printf '[%s-auth]\n' "${MOCK_TRUNK_USER}"
    printf 'type = auth\n'
    printf 'auth_type = userpass\n'
    printf 'username = %s\n' "${MOCK_TRUNK_USER}"
    printf 'password = %s\n' "${MOCK_TRUNK_SECRET}"
    printf '\n'
    printf '[%s]\n' "${MOCK_TRUNK_USER}"
    printf 'type = endpoint\n'
    printf 'transport = transport-udp\n'
    printf 'context = from-pbx\n'
    printf 'aors = %s\n' "${MOCK_TRUNK_USER}"
    printf 'auth = %s-auth\n' "${MOCK_TRUNK_USER}"
    printf 'disallow = all\n'
    printf 'allow = g722\n'
    printf 'allow = alaw\n'
    printf 'allow = ulaw\n'
    printf 'dtmf_mode = auto\n'
    printf 'direct_media = no\n'
    printf 'rtp_symmetric = yes\n'
    printf 'force_rport = yes\n'
    printf 'rewrite_contact = yes\n'
    printf '\n'
    printf '[simplepbx-peer-aor]\n'
    printf 'type = aor\n'
    printf 'contact = sip:%s:%s\n' "${PEER_HOST}" "${PEER_PORT}"
    printf '\n'
    printf '[simplepbx-peer]\n'
    printf 'type = endpoint\n'
    printf 'transport = transport-udp\n'
    printf 'context = from-pbx\n'
    printf 'aors = simplepbx-peer-aor\n'
    printf 'from_user = 0305551234\n'
    printf 'from_domain = mock-sip-provider\n'
    printf 'disallow = all\n'
    printf 'allow = g722\n'
    printf 'allow = alaw\n'
    printf 'allow = ulaw\n'
    printf 'dtmf_mode = auto\n'
    printf 'direct_media = no\n'
    printf 'rtp_symmetric = yes\n'
    printf 'force_rport = yes\n'
    printf 'rewrite_contact = yes\n'
} | write_secure_conf /etc/asterisk/pjsip.conf

{
    printf '[general]\n'
    printf 'enabled = yes\n'
    printf 'port = 5038\n'
    printf 'bindaddr = 0.0.0.0\n'
    printf 'displayconnects = no\n'
    printf 'webenabled = no\n'
    printf '\n'
    printf '[%s]\n' "${ASTERISK_AMI_USER}"
    printf 'secret = %s\n' "${ASTERISK_AMI_SECRET}"
    printf 'deny = 0.0.0.0/0.0.0.0\n'
    printf 'permit = 127.0.0.1/255.255.255.255\n'
    printf 'permit = 10.0.0.0/255.0.0.0\n'
    printf 'permit = 172.16.0.0/255.240.0.0\n'
    printf 'permit = 192.168.0.0/255.255.0.0\n'
    printf 'read = system,call,log,verbose,command,reporting,originate\n'
    printf 'write = system,call,log,verbose,command,reporting,originate\n'
} | write_secure_conf /etc/asterisk/manager.conf

chown -R asterisk:asterisk /var/log/asterisk /var/run/asterisk /var/cache/asterisk

exec /usr/sbin/asterisk -f -U asterisk -G asterisk
