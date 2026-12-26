#!/bin/sh
set -eu

STATE_DIR="${ACME_STATE_DIR:-/var/lib/simplepbx-acme}"
ACME_HOME="${STATE_DIR}/acme-home"
KEYS_DIR="${ASTERISK_KEYS_DIR:-/etc/asterisk/keys}"
DNSAPI_DIR="/acmebin/dnsapi"
ACME_BIN="/acmebin/acme.sh"
ASTERISK_UID=100
ASTERISK_GID=101
CERT_FILE="${KEYS_DIR}/asterisk.pem"
KEY_FILE="${KEYS_DIR}/asterisk.key"
CONFIG_FILE="${STATE_DIR}/config.json"
REQUEST_FILE="${STATE_DIR}/request.json"
STATUS_FILE="${STATE_DIR}/status.json"
HEARTBEAT_FILE="${STATE_DIR}/heartbeat.json"
LOG_FILE="${STATE_DIR}/acme.log"
DISABLED_MARKER="/tmp/acme-disabled"
POLL_INTERVAL=3
HEARTBEAT_INTERVAL=15
AUTO_RENEW_INTERVAL=43200
MAX_LOG_LINES=200

RUNNING=1
SLEEP_PID=""
STOP_REQUESTED() {
    RUNNING=0
    if [ -n "${SLEEP_PID}" ]; then
        kill "${SLEEP_PID}" 2>/dev/null || true
    fi
}
trap STOP_REQUESTED INT TERM

is_truthy() {
    val="$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | tr -d '[:space:]')"
    case "${val}" in
        true|1|yes|on) return 0 ;;
        *) return 1 ;;
    esac
}

# Refuse symlinks on shared state/key paths.
check_not_symlink() {
    if [ -L "$1" ]; then
        echo "ERROR: Refusing symlink at $1" >&2
        return 1
    fi
    return 0
}

now_iso() {
    date -u '+%Y-%m-%dT%H:%M:%SZ'
}

now_epoch() {
    date -u '+%s'
}

mkdir -p "${STATE_DIR}" "${ACME_HOME}" "${KEYS_DIR}"
chown root:"${ASTERISK_GID}" "${STATE_DIR}" 2>/dev/null || true
chmod 2770 "${STATE_DIR}"
chown root:root "${ACME_HOME}" 2>/dev/null || true
chmod 700 "${ACME_HOME}"

rm -f "${DISABLED_MARKER}"
if ! is_truthy "${SIMPLEPBX_ACME_ENABLED:-false}"; then
    if [ -f "${HEARTBEAT_FILE}" ] && [ ! -L "${HEARTBEAT_FILE}" ]; then
        rm -f "${HEARTBEAT_FILE}"
    fi
    : > "${DISABLED_MARKER}"
    echo "[$(now_iso)] ACME worker disabled (set SIMPLEPBX_ACME_ENABLED=true to enable DNS-01 certificate management)."
    while [ "${RUNNING}" -eq 1 ]; do
        sleep 30 &
        SLEEP_PID=$!
        wait "${SLEEP_PID}" 2>/dev/null || true
        SLEEP_PID=""
    done
    echo "[$(now_iso)] ACME worker stopping cleanly"
    exit 0
fi

ACME_VERSION="$("${ACME_BIN}" --version 2>/dev/null | awk 'NR==2{print; exit}' | tr -d '\r' || echo "unknown")"
HOOKS_JSON="$(
    find "${DNSAPI_DIR}" -maxdepth 1 -type f -name 'dns_*.sh' -exec basename {} .sh \; 2>/dev/null \
        | LC_ALL=C sort -u \
        | jq -R -s 'split("\n") | map(select(length > 0))'
)"
[ -n "${HOOKS_JSON}" ] || HOOKS_JSON="[]"

write_json_atomic() {
    dest="$1"
    payload="$2"
    check_not_symlink "${dest}" || return 1
    tmp="$(mktemp "${STATE_DIR}/.json.XXXXXX")"
    printf '%s\n' "${payload}" > "${tmp}"
    chown root:"${ASTERISK_GID}" "${tmp}" 2>/dev/null || true
    chmod 644 "${tmp}"
    mv "${tmp}" "${dest}"
}

write_heartbeat() {
    busy_flag="$1"
    ts="$(now_iso)"
    payload="$(jq -n \
        --arg ts "${ts}" \
        --arg version "${ACME_VERSION}" \
        --argjson busy "${busy_flag}" \
        --argjson hooks "${HOOKS_JSON}" \
        '{ts: $ts, version: $version, busy: $busy, availableHooks: $hooks}')"
    write_json_atomic "${HEARTBEAT_FILE}" "${payload}" || true
}

write_status() {
    st_state="$1"
    st_action="$2"
    st_run_at="$3"
    st_ok_at="$4"
    st_domain="$5"
    st_hook="$6"
    st_staging="$7"
    st_installed="$8"
    st_error="$9"
    payload="$(jq -n \
        --arg state "${st_state}" \
        --arg lastAction "${st_action}" \
        --arg lastRunAt "${st_run_at}" \
        --arg lastSuccessAt "${st_ok_at}" \
        --arg domain "${st_domain}" \
        --arg dnsHook "${st_hook}" \
        --argjson staging "${st_staging}" \
        --argjson certInstalled "${st_installed}" \
        --arg lastError "${st_error}" \
        '{
            state: $state,
            lastAction: (if $lastAction == "" then null else $lastAction end),
            lastRunAt: (if $lastRunAt == "" then null else $lastRunAt end),
            lastSuccessAt: (if $lastSuccessAt == "" then null else $lastSuccessAt end),
            domain: (if $domain == "" then null else $domain end),
            dnsHook: (if $dnsHook == "" then null else $dnsHook end),
            staging: $staging,
            certInstalled: $certInstalled,
            lastError: (if $lastError == "" then null else $lastError end)
        }')"
    write_json_atomic "${STATUS_FILE}" "${payload}" || true
}

validate_domain() {
    d="$1"
    [ -n "${d}" ] || return 1
    [ "${#d}" -le 253 ] || return 1
    case "${d}" in
        -*|*[!A-Za-z0-9.*-]*|*..*) return 1 ;;
        *.*) return 0 ;;
        *) return 1 ;;
    esac
}

validate_hook() {
    h="$1"
    case "${h}" in
        dns_*) ;;
        *) return 1 ;;
    esac
    case "${h}" in
        *[!A-Za-z0-9_]*) return 1 ;;
    esac
    [ "${#h}" -le 44 ] || return 1
    [ -f "${DNSAPI_DIR}/${h}.sh" ] || return 1
    return 0
}

is_blocked_env_key() {
    case "$1" in
        PATH|HOME|LD_PRELOAD|LD_LIBRARY_PATH|IFS|ENV|BASH_ENV|SHELL|LE_WORKING_DIR|LE_CONFIG_HOME|ACME_HOME|HTTP_PROXY|HTTPS_PROXY|NO_PROXY|ALL_PROXY|http_proxy|https_proxy|no_proxy|all_proxy)
            return 0
            ;;
        *)
            return 1
            ;;
    esac
}

validate_env_key() {
    k="$1"
    [ -n "${k}" ] || return 1
    [ "${#k}" -le 64 ] || return 1
    case "${k}" in
        [A-Za-z_]*) ;;
        *) return 1 ;;
    esac
    case "${k}" in
        *[!A-Za-z0-9_]*) return 1 ;;
    esac
    if is_blocked_env_key "${k}"; then
        return 1
    fi
    return 0
}

init_run_log() {
    check_not_symlink "${LOG_FILE}" || return 1
    tmp_log="$(mktemp "${STATE_DIR}/.log.XXXXXX")"
    : > "${tmp_log}"
    chown root:"${ASTERISK_GID}" "${tmp_log}" 2>/dev/null || true
    chmod 644 "${tmp_log}"
    mv "${tmp_log}" "${LOG_FILE}"
}

trim_run_log() {
    check_not_symlink "${LOG_FILE}" || return 0
    [ -f "${LOG_FILE}" ] || return 0
    tmp_log="$(mktemp "${STATE_DIR}/.log.XXXXXX")"
    tail -n "${MAX_LOG_LINES}" "${LOG_FILE}" > "${tmp_log}" 2>/dev/null || true
    chown root:"${ASTERISK_GID}" "${tmp_log}" 2>/dev/null || true
    chmod 644 "${tmp_log}"
    mv "${tmp_log}" "${LOG_FILE}"
}

log_both() {
    msg="$1"
    printf '%s\n' "${msg}"
    if [ -f "${LOG_FILE}" ] && [ ! -L "${LOG_FILE}" ]; then
        printf '%s\n' "${msg}" >> "${LOG_FILE}" 2>/dev/null || true
    fi
    if [ -n "${raw_log:-}" ] && [ -f "${raw_log}" ]; then
        printf '%s\n' "${msg}" >> "${raw_log}" 2>/dev/null || true
    fi
}

stream_env_cmd() {
    s_raw_log="$1"
    s_secrets_file="$2"
    shift 2

    s_fifo="${work_tmp}/stream.fifo"
    rm -f "${s_fifo}"
    mkfifo -m 600 "${s_fifo}"

    awk -v sfile="${s_secrets_file}" -v logfile="${LOG_FILE}" -v rawfile="${s_raw_log}" '
        BEGIN {
            n = 0
            if (sfile != "") {
                while ((getline line < sfile) > 0) {
                    sub(/\r$/, "", line)
                    if (length(line) >= 4) {
                        secrets[++n] = line
                    }
                }
                close(sfile)
            }
        }
        {
            out = $0
            for (i = 1; i <= n; i++) {
                s = secrets[i]
                slen = length(s)
                while ((pos = index(out, s)) > 0) {
                    out = substr(out, 1, pos - 1) "***REDACTED***" substr(out, pos + slen)
                }
            }
            print out
            fflush()
            if (logfile != "") {
                print out >> logfile
                fflush(logfile)
            }
            if (rawfile != "") {
                print out >> rawfile
                fflush(rawfile)
            }
        }
        END {
            if (logfile != "") close(logfile)
            if (rawfile != "") close(rawfile)
        }
    ' < "${s_fifo}" &
    s_awk_pid=$!

    set +e
    env -i "$@" > "${s_fifo}" 2>&1
    s_rc=$?
    set -e

    wait "${s_awk_pid}" 2>/dev/null || true
    rm -f "${s_fifo}"
    return "${s_rc}"
}

verify_and_install_cert() {
    cert_domain="$1"
    tmp_dir="$2"
    raw_log="$3"
    secrets_file="$4"

    check_not_symlink "${CERT_FILE}" || return 1
    check_not_symlink "${KEY_FILE}" || return 1

    stage_cert="${tmp_dir}/asterisk.pem"
    stage_key="${tmp_dir}/asterisk.key"

    if ! stream_env_cmd "${raw_log}" "${secrets_file}" \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "HOME=${ACME_HOME}" \
        "LE_WORKING_DIR=/acmebin" \
        "LE_CONFIG_HOME=${ACME_HOME}" \
        "TZ=${TZ:-Europe/Berlin}" \
        "${ACME_BIN}" --install-cert --home "${ACME_HOME}" \
            -d "${cert_domain}" \
            --fullchain-file "${stage_cert}" \
            --key-file "${stage_key}"; then
        return 1
    fi

    [ -s "${stage_cert}" ] && [ -s "${stage_key}" ] || {
        log_both "ERROR: Installed certificate or key file is empty"
        return 1
    }

    pub_cert="$(openssl x509 -in "${stage_cert}" -pubkey -noout 2>/dev/null || true)"
    pub_key="$(openssl pkey -in "${stage_key}" -pubout 2>/dev/null || true)"
    if [ -z "${pub_cert}" ] || [ "${pub_cert}" != "${pub_key}" ]; then
        log_both "ERROR: Certificate public key does not match private key"
        return 1
    fi

    chown "${ASTERISK_UID}:${ASTERISK_GID}" "${stage_cert}" "${stage_key}"
    chmod 640 "${stage_cert}"
    chmod 600 "${stage_key}"
    mv "${stage_key}" "${KEY_FILE}"
    mv "${stage_cert}" "${CERT_FILE}"
    return 0
}

cert_fingerprint() {
    if [ -f "${CERT_FILE}" ] && [ ! -L "${CERT_FILE}" ]; then
        sha256sum "${CERT_FILE}" 2>/dev/null | awk '{print $1}' || true
    fi
}

LAST_SUCCESS_AT=""
if [ -f "${STATUS_FILE}" ] && [ ! -L "${STATUS_FILE}" ]; then
    LAST_SUCCESS_AT="$(jq -r '.lastSuccessAt // ""' "${STATUS_FILE}" 2>/dev/null || true)"
fi

run_acme_action() {
    action="$1"
    force_staging="$2"
    run_at="$(now_iso)"
    raw_log=""

    if [ ! -f "${CONFIG_FILE}" ] || [ -L "${CONFIG_FILE}" ]; then
        init_run_log || true
        log_both "[${run_at}] ACME error (${action}): Missing or invalid config.json"
        write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "" "" "false" "false" "Missing or invalid config.json"
        return 1
    fi

    domain="$(jq -r '.domain // ""' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r')"
    dns_hook="$(jq -r '.dnsHook // ""' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r')"
    email="$(jq -r '.email // ""' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r')"
    ca_raw="$(jq -r '.caServer // "letsencrypt"' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r')"
    cfg_staging="$(jq -r 'if .staging == true then "true" else "false" end' "${CONFIG_FILE}" 2>/dev/null || echo "false")"
    dns_sleep="$(jq -r '.dnsSleepSeconds // 60' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r')"

    staging="${cfg_staging}"
    if [ "${force_staging}" = "true" ]; then
        staging="true"
    fi

    if ! validate_domain "${domain}"; then
        init_run_log || true
        log_both "[${run_at}] ACME error (${action}): Invalid domain name"
        write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" "Invalid domain name"
        return 1
    fi
    if ! validate_hook "${dns_hook}"; then
        init_run_log || true
        log_both "[${run_at}] ACME error (${action}): Invalid or unsupported DNS hook: ${dns_hook}"
        write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" "Invalid or unsupported DNS hook: ${dns_hook}"
        return 1
    fi
    case "${dns_sleep}" in
        ""|*[!0-9]*) dns_sleep=60 ;;
    esac
    if [ "${dns_sleep}" -gt 900 ]; then
        dns_sleep=900
    fi

    if [ "${staging}" = "true" ]; then
        server_arg="letsencrypt_test"
    else
        case "${ca_raw}" in
            letsencrypt) server_arg="letsencrypt" ;;
            zerossl) server_arg="zerossl" ;;
            buypass) server_arg="buypass" ;;
            *)
                init_run_log || true
                log_both "[${run_at}] ACME error (${action}): Unsupported CA server: ${ca_raw}"
                write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" "Unsupported CA server: ${ca_raw}"
                return 1
                ;;
        esac
    fi

    work_tmp="$(mktemp -d)"
    chmod 700 "${work_tmp}"
    raw_log="${work_tmp}/acme.raw.log"
    secrets_file="${work_tmp}/secrets.txt"
    keys_file="${work_tmp}/keys.txt"
    extra_file="${work_tmp}/extra.txt"
    : > "${raw_log}"
    : > "${secrets_file}"
    init_run_log || true

    cleanup_run() {
        rm -rf "${work_tmp}"
        raw_log=""
        if [ -n "${hb_pid:-}" ]; then
            kill "${hb_pid}" 2>/dev/null || true
            wait "${hb_pid}" 2>/dev/null || true
            hb_pid=""
        fi
    }

    write_heartbeat true
    (
        while [ -d "${work_tmp}" ]; do
            sleep "${HEARTBEAT_INTERVAL}"
            [ -d "${work_tmp}" ] && write_heartbeat true
        done
    ) &
    hb_pid=$!
    write_status "running" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" ""

    log_both "[${run_at}] Starting ACME action=${action} domain=${domain} hook=${dns_hook} server=${server_arg} dnsSleep=${dns_sleep}s"

    # Prepare clean env -i argument list without shell eval.
    set -- \
        "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin" \
        "HOME=${ACME_HOME}" \
        "LE_WORKING_DIR=/acmebin" \
        "LE_CONFIG_HOME=${ACME_HOME}" \
        "TZ=${TZ:-Europe/Berlin}"

    jq -r '.credentials // {} | keys[]' "${CONFIG_FILE}" 2>/dev/null > "${keys_file}" || true
    while IFS= read -r cred_key; do
        [ -n "${cred_key}" ] || continue
        if ! validate_env_key "${cred_key}"; then
            log_both "ERROR: Skipping invalid or disallowed credential key: ${cred_key}"
            continue
        fi
        cred_val="$(jq -r --arg k "${cred_key}" '.credentials[$k] // ""' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r\n')"
        if [ -n "${cred_val}" ]; then
            printf '%s\n' "${cred_val}" >> "${secrets_file}"
            set -- "$@" "${cred_key}=${cred_val}"
        fi
    done < "${keys_file}"

    # Build acme.sh command arguments after environment entries.
    if [ "${action}" = "cron" ]; then
        before_fp="$(cert_fingerprint)"
        set +e
        stream_env_cmd "${raw_log}" "${secrets_file}" "$@" "${ACME_BIN}" --cron --home "${ACME_HOME}"
        rc=$?
        set -e
        if [ "${rc}" -ne 0 ]; then
            err_msg="Renewal cron exited with code ${rc}"
            log_both "[$(now_iso)] ACME action=${action} failed (exit=${rc}): ${err_msg}"
            trim_run_log
            write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" "${err_msg}"
            cleanup_run
            write_heartbeat false
            return 1
        fi
        if verify_and_install_cert "${domain}" "${work_tmp}" "${raw_log}" "${secrets_file}"; then
            after_fp="$(cert_fingerprint)"
            if [ "${before_fp}" != "${after_fp}" ] || [ -z "${LAST_SUCCESS_AT}" ]; then
                LAST_SUCCESS_AT="$(now_iso)"
            fi
            log_both "[$(now_iso)] ACME renewal cron completed cleanly for ${domain}"
            trim_run_log
            write_status "success" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "true" ""
            cleanup_run
            write_heartbeat false
            return 0
        else
            log_both "[$(now_iso)] ACME action=${action} failed: Certificate install or key verification failed"
            trim_run_log
            write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" "Certificate install or key verification failed"
            cleanup_run
            write_heartbeat false
            return 1
        fi
    fi

    # Optional account registration for email
    if [ -n "${email}" ]; then
        case "${email}" in
            -*|*[[:space:]]*) ;;
            *@*.*)
                set +e
                stream_env_cmd "${raw_log}" "${secrets_file}" "$@" "${ACME_BIN}" --register-account --home "${ACME_HOME}" --server "${server_arg}" -m "${email}"
                set -e
                ;;
        esac
    fi

    # Collect extra SAN domains
    jq -r '.extraDomains // [] | .[]' "${CONFIG_FILE}" 2>/dev/null > "${extra_file}" || true

    set -- "$@" "${ACME_BIN}" --issue --home "${ACME_HOME}" \
        --server "${server_arg}" \
        --dns "${dns_hook}" \
        --keylength 2048 \
        -d "${domain}"

    while IFS= read -r extra_dom; do
        extra_dom="$(printf '%s' "${extra_dom}" | tr -d '\r' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')"
        [ -n "${extra_dom}" ] || continue
        if validate_domain "${extra_dom}"; then
            set -- "$@" -d "${extra_dom}"
        else
            log_both "ERROR: Skipping invalid extra domain: ${extra_dom}"
        fi
    done < "${extra_file}"

    if [ "${dns_sleep}" -gt 0 ]; then
        set -- "$@" --dnssleep "${dns_sleep}"
    fi
    if [ "${action}" = "force_renew" ] || [ "${action}" = "renew" ] || [ "${force_staging}" = "true" ]; then
        set -- "$@" --force
    elif [ "${staging}" = "false" ] && [ -f "${CERT_FILE}" ] && [ ! -L "${CERT_FILE}" ]; then
        if openssl x509 -in "${CERT_FILE}" -issuer -noout 2>/dev/null | grep -qiE 'STAGING|Fake LE|Pretend Pear|Bogus Broccoli'; then
            set -- "$@" --force
        fi
    fi

    set +e
    stream_env_cmd "${raw_log}" "${secrets_file}" "$@"
    rc=$?
    set -e

    # acme.sh exit code 2 means certificate is valid and skipped renewal (not an error).
    if [ "${rc}" -eq 2 ]; then
        log_both "[$(now_iso)] Certificate is still valid; acme.sh skipped renewal (exit=2)"
    elif [ "${rc}" -ne 0 ]; then
        err_msg="$(tail -n 30 "${raw_log}" \
            | grep -E 'Error|error|invalid|denied|fail|Unauthorized|No Credentials|cannot be managed|not found|timed out' \
            | grep -Ev "Error (adding|rm) TXT record to domain:|Please add '--debug'|How-to-debug-acme\.sh" \
            | tail -n 2 \
            | tr '\n' ' ' \
            | sed 's/  */ /g; s/^ //; s/ $//' \
            | cut -c 1-360 || true)"
        if [ -z "${err_msg}" ]; then
            err_msg="$(tail -n 30 "${raw_log}" | grep -E 'Error|error|invalid|denied|fail|Unauthorized' | tail -n 1 | cut -c 1-240 || true)"
        fi
        [ -n "${err_msg}" ] || err_msg="acme.sh exited with code ${rc}"
        # Belt-and-suspenders redaction before writing status.json and final summary line
        printf '%s\n' "${err_msg}" > "${work_tmp}/err.raw"
        safe_err="$(awk -v sfile="${secrets_file}" '
            BEGIN { n=0; if (sfile!="") { while ((getline line < sfile) > 0) { sub(/\r$/, "", line); if (length(line)>=4) secrets[++n]=line } close(sfile) } }
            { out=$0; for (i=1;i<=n;i++) { s=secrets[i]; sl=length(s); while ((p=index(out,s))>0) out=substr(out,1,p-1)"***REDACTED***"substr(out,p+sl) } print out }
        ' "${work_tmp}/err.raw" | head -n 1)"
        log_both "[$(now_iso)] ACME action=${action} failed (exit=${rc}): ${safe_err}"
        trim_run_log
        write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" "${safe_err}"
        cleanup_run
        write_heartbeat false
        return 1
    fi

    if verify_and_install_cert "${domain}" "${work_tmp}" "${raw_log}" "${secrets_file}"; then
        LAST_SUCCESS_AT="$(now_iso)"
        log_both "[$(now_iso)] Certificate installed cleanly to ${CERT_FILE}"
        trim_run_log
        write_status "success" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "true" ""
        cleanup_run
        write_heartbeat false
        return 0
    else
        log_both "[$(now_iso)] ACME action=${action} failed: Certificate install or key verification failed"
        trim_run_log
        write_status "error" "${action}" "${run_at}" "${LAST_SUCCESS_AT}" "${domain}" "${dns_hook}" "${staging}" "false" "Certificate install or key verification failed"
        cleanup_run
        write_heartbeat false
        return 1
    fi
}

LAST_REQUEST_ID=""
if [ -f "${REQUEST_FILE}" ] && [ ! -L "${REQUEST_FILE}" ]; then
    # Remember already-completed request IDs across restarts so we do not re-run stale actions on boot.
    req_id_boot="$(jq -r '.requestId // ""' "${REQUEST_FILE}" 2>/dev/null || true)"
    st_state_boot="$(jq -r '.state // ""' "${STATUS_FILE}" 2>/dev/null || true)"
    if [ -n "${req_id_boot}" ] && [ "${st_state_boot}" != "running" ]; then
        LAST_REQUEST_ID="${req_id_boot}"
    fi
fi

LAST_HEARTBEAT=0
LAST_CRON="$(now_epoch)"

hook_count="$(printf '%s' "${HOOKS_JSON}" | jq 'length' 2>/dev/null || echo 0)"
echo "[$(now_iso)] ACME worker started (acme.sh ${ACME_VERSION}, ${hook_count} DNS hooks available, poll=${POLL_INTERVAL}s)"
if [ -f "${CONFIG_FILE}" ] && [ ! -L "${CONFIG_FILE}" ]; then
    cfg_sum_dom="$(jq -r '.domain // ""' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r\n' || true)"
    cfg_sum_hook="$(jq -r '.dnsHook // ""' "${CONFIG_FILE}" 2>/dev/null | tr -d '\r\n' || true)"
    cfg_sum_en="$(jq -r 'if .enabled == true then "true" else "false" end' "${CONFIG_FILE}" 2>/dev/null || echo "false")"
    cfg_sum_auto="$(jq -r 'if .autoRenew == true then "true" else "false" end' "${CONFIG_FILE}" 2>/dev/null || echo "false")"
    echo "[$(now_iso)] Loaded ACME config summary: domain=${cfg_sum_dom} dnsHook=${cfg_sum_hook} enabled=${cfg_sum_en} autoRenew=${cfg_sum_auto}"
fi

write_heartbeat false
if [ ! -f "${STATUS_FILE}" ]; then
    write_status "idle" "" "" "" "" "" "false" "false" ""
fi

while [ "${RUNNING}" -eq 1 ]; do
    now="$(now_epoch)"
    if [ $((now - LAST_HEARTBEAT)) -ge "${HEARTBEAT_INTERVAL}" ]; then
        write_heartbeat false
        LAST_HEARTBEAT="${now}"
    fi

    if [ -f "${REQUEST_FILE}" ] && [ ! -L "${REQUEST_FILE}" ]; then
        req_id="$(jq -r '.requestId // ""' "${REQUEST_FILE}" 2>/dev/null || true)"
        if [ -n "${req_id}" ] && [ "${req_id}" != "${LAST_REQUEST_ID}" ]; then
            LAST_REQUEST_ID="${req_id}"
            req_action="$(jq -r '.action // "issue"' "${REQUEST_FILE}" 2>/dev/null || echo "issue")"
            req_staging="$(jq -r 'if .forceStaging == true then "true" else "false" end' "${REQUEST_FILE}" 2>/dev/null || echo "false")"
            case "${req_action}" in
                issue|renew|force_renew)
                    run_acme_action "${req_action}" "${req_staging}" || true
                    LAST_HEARTBEAT="$(now_epoch)"
                    ;;
            esac
        fi
    fi

    if [ $((now - LAST_CRON)) -ge "${AUTO_RENEW_INTERVAL}" ]; then
        LAST_CRON="${now}"
        if [ -f "${CONFIG_FILE}" ] && [ ! -L "${CONFIG_FILE}" ]; then
            cfg_enabled="$(jq -r 'if .enabled == true then "true" else "false" end' "${CONFIG_FILE}" 2>/dev/null || echo "false")"
            cfg_auto="$(jq -r 'if .autoRenew == true then "true" else "false" end' "${CONFIG_FILE}" 2>/dev/null || echo "false")"
            cfg_domain="$(jq -r '.domain // ""' "${CONFIG_FILE}" 2>/dev/null || true)"
            if [ "${cfg_enabled}" = "true" ] && [ "${cfg_auto}" = "true" ] && [ -n "${cfg_domain}" ]; then
                if [ -d "${ACME_HOME}/${cfg_domain}" ] || [ -d "${ACME_HOME}/${cfg_domain}_ecc" ]; then
                    run_acme_action "cron" "false" || true
                    LAST_HEARTBEAT="$(now_epoch)"
                fi
            fi
        fi
    fi

    sleep "${POLL_INTERVAL}" &
    SLEEP_PID=$!
    wait "${SLEEP_PID}" 2>/dev/null || true
    SLEEP_PID=""
done

echo "[$(now_iso)] ACME worker stopping cleanly"
