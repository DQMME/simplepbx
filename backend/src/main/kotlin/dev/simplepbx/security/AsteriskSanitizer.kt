package dev.simplepbx.security

import dev.simplepbx.domain.ApiException
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

object AsteriskSanitizer {
    private val EXTENSION_REGEX = Regex("^[0-9]{2,10}$")
    private val DIAL_PATTERN_REGEX = Regex("^[_0-9XZN*#+.!\\[\\]-]{1,40}$")
    private val DID_PATTERN_REGEX = Regex("^[_0-9+*#XZN.!s\\[\\]-]{1,40}$")
    private val MOH_CLASS_REGEX = Regex("^[a-zA-Z0-9_-]{1,32}$")
    private val STORAGE_KEY_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")
    private val CHANNEL_NAME_REGEX = Regex("^[A-Za-z0-9_./:@+-]{1,128}$")
    private val MAILBOX_REGEX = Regex("^\\d{1,12}$")
    private val MSG_ID_REGEX = Regex("^msg\\d{4}$")
    private val PIN_REGEX = Regex("^[0-9]{0,12}$")
    private val GROUP_ID_REGEX = Regex("^[0-9]{1,2}(,[0-9]{1,2})*$")
    private val TIME_HHMM_REGEX = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
    private val IPV4_REGEX = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")
    private val HOSTNAME_REGEX = Regex("^(?=.{1,253}$)(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)*[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$")
    private val IPV6_REGEX = Regex("^[0-9a-fA-F:]{2,45}$")
    private val TIMEZONE_REGEX = Regex("^[A-Za-z0-9_+/-]{1,64}$")
    private val EXTERNAL_NUMBER_REGEX = Regex("^\\+?[0-9*#]{1,30}$")
    private val IVR_DIGIT_REGEX = Regex("^[0-9*#]$")
    private val DIGITS_ONLY_REGEX = Regex("^[0-9*#]{0,20}$")
    private val CID_PREFIX_REGEX = Regex("^[\\p{L}0-9 _.:/+\\-]{0,32}$")
    private val NAME_REGEX = Regex("^[\\p{L}0-9 _.:/&+\\-]{1,100}$")
    private val USERNAME_REGEX = Regex("^[a-zA-Z0-9_.@+\\-]{1,80}$")
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,24}$")
    private val ALLOWED_CODECS = setOf("opus", "g722", "alaw", "ulaw", "gsm", "g726", "speex")
    private val ALLOWED_DAYS = setOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private val ALLOWED_AUDIO_EXTS = setOf("wav", "mp3", "ogg", "m4a", "flac")
    private val ALLOWED_VM_FOLDERS = setOf("INBOX", "Old")
    private val PASSWORD_FORBIDDEN = charArrayOf(';', '[', ']', '"', '\\')
    private val CSV_DANGEROUS_PREFIXES = charArrayOf('=', '+', '-', '@', '\t', '\r', '\n', '|')

    fun rejectControlChars(value: String, field: String): String {
        if (value.any { it.code < 0x20 || it.code == 0x7F }) {
            throw ApiException.BadRequest("$field contains forbidden control characters")
        }
        return value
    }

    fun validateExtensionNumber(value: String, field: String = "number"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!EXTENSION_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must be 2 to 10 digits")
        }
        return trimmed
    }

    fun validateDialPattern(value: String, field: String = "dialPattern"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!DIAL_PATTERN_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field contains invalid dialplan pattern characters")
        }
        return normalizeDialPattern(trimmed)
    }

    /**
     * BUG-51: Auto-prepend `_` if a dialplan pattern uses Asterisk pattern metacharacters without leading `_`.
     */
    fun normalizeDialPattern(pattern: String): String {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("_")) return trimmed
        val hasPatternChars = trimmed.any { it in charArrayOf('X', 'Z', 'N', '.', '!', '[', ']') }
        return if (hasPatternChars) "_$trimmed" else trimmed
    }

    fun validateDidPattern(value: String, field: String = "didPattern"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty()) return ""
        if (!DID_PATTERN_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field contains invalid DID pattern characters")
        }
        return normalizeDialPattern(trimmed)
    }

    fun validateCidFilter(value: String, field: String = "cidFilter"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty()) return ""
        if (!DID_PATTERN_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field contains invalid caller ID filter characters")
        }
        return normalizeDialPattern(trimmed)
    }

    fun validateHost(value: String, field: String = "host", allowEmpty: Boolean = false): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty() && allowEmpty) return ""
        val unwrapped = if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            trimmed.substring(1, trimmed.length - 1)
        } else {
            trimmed
        }
        val valid = IPV4_REGEX.matches(unwrapped) || HOSTNAME_REGEX.matches(unwrapped) ||
            (unwrapped.contains(":") && IPV6_REGEX.matches(unwrapped))
        if (!valid) {
            throw ApiException.BadRequest("$field must be a valid hostname or IP address")
        }
        return unwrapped
    }

    fun validateHostPort(value: String, field: String, allowEmpty: Boolean = false): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty() && allowEmpty) return ""
        // Handle bracketed IPv6 with optional port: [2001:db8::1]:5060 or [2001:db8::1]
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx <= 1) throw ApiException.BadRequest("$field must be a valid host:port")
            val ipv6 = trimmed.substring(1, closeIdx)
            if (!ipv6.contains(":") || !IPV6_REGEX.matches(ipv6)) {
                throw ApiException.BadRequest("$field must be a valid IPv6 address")
            }
            val rest = trimmed.substring(closeIdx + 1)
            return if (rest.isEmpty()) {
                "[$ipv6]"
            } else if (rest.startsWith(":")) {
                val port = rest.substring(1).toIntOrNull()
                    ?: throw ApiException.BadRequest("$field port is invalid")
                if (port !in 1..65535) throw ApiException.BadRequest("$field port must be between 1 and 65535")
                "[$ipv6]:$port"
            } else {
                throw ApiException.BadRequest("$field must be a valid host:port")
            }
        }
        val colonCount = trimmed.count { it == ':' }
        if (colonCount == 1) {
            val lastColon = trimmed.lastIndexOf(':')
            val host = trimmed.substring(0, lastColon)
            val portStr = trimmed.substring(lastColon + 1)
            val port = portStr.toIntOrNull()
            if (port != null && port in 1..65535 && (IPV4_REGEX.matches(host) || HOSTNAME_REGEX.matches(host))) {
                return "$host:$port"
            }
            throw ApiException.BadRequest("$field must be a valid host:port")
        }
        return validateHost(trimmed, field, allowEmpty)
    }

    /**
     * BUG-38: Wrap raw IPv6 addresses in brackets for valid SIP URIs.
     */
    fun formatSipUriHost(host: String): String {
        val clean = host.trim()
        return if (clean.contains(':') && !clean.startsWith("[")) "[$clean]" else clean
    }

    fun validateCidrList(value: String, field: String = "localNets"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .onEach { validateCidr(it, field) }
            .joinToString(",")
    }

    fun validateCidr(value: String, field: String = "cidr"): String {
        val trimmed = rejectControlChars(value, field).trim()
        val parts = trimmed.split("/")
        if (parts.size == 1) {
            if (!IPV4_REGEX.matches(parts[0]) && !(parts[0].contains(":") && IPV6_REGEX.matches(parts[0]))) {
                throw ApiException.BadRequest("$field entry '$trimmed' is not a valid IP or CIDR")
            }
            return trimmed
        }
        if (parts.size == 2) {
            val ip = parts[0]
            val prefix = parts[1].toIntOrNull()
                ?: throw ApiException.BadRequest("$field prefix in '$trimmed' is invalid")
            if (IPV4_REGEX.matches(ip) && prefix in 0..32) return trimmed
            if (ip.contains(":") && IPV6_REGEX.matches(ip) && prefix in 0..128) return trimmed
        }
        throw ApiException.BadRequest("$field entry '$trimmed' is not a valid CIDR")
    }

    fun validateMatchHosts(value: String, field: String = "matchHosts"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .onEach { entry ->
                val isCidr = runCatching { validateCidr(entry, field) }.isSuccess
                if (!isCidr) {
                    validateHost(entry, field)
                }
            }
            .joinToString(",")
    }

    fun validateName(value: String, field: String = "name"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!NAME_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field contains invalid characters or is empty")
        }
        return trimmed
    }

    fun validateCallerIdName(value: String, field: String = "callerIdName"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty()) return ""
        if (!NAME_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field contains invalid characters")
        }
        return trimmed
    }

    /**
     * BUG-36: Preserve an intentional single trailing space (e.g. "Sales: ").
     */
    fun validateCidPrefix(value: String, field: String = "cidPrefix"): String {
        val checked = rejectControlChars(value, field)
        val hasTrailingSpace = checked.endsWith(" ")
        val core = checked.trim()
        val result = if (core.isEmpty()) "" else if (hasTrailingSpace) "$core " else core
        if (result.length > 32 || !CID_PREFIX_REGEX.matches(result)) {
            throw ApiException.BadRequest("$field contains invalid characters")
        }
        return result
    }

    fun validateNotes(value: String, field: String = "notes"): String {
        val checked = rejectControlChars(value, field).trim()
        if (checked.length > 500) {
            throw ApiException.BadRequest("$field must be at most 500 characters")
        }
        return checked
    }

    fun validateUsername(value: String, field: String = "username", allowEmpty: Boolean = false): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty() && allowEmpty) return ""
        if (!USERNAME_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field contains invalid characters")
        }
        return trimmed
    }

    fun validateEmail(value: String, field: String = "email"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length > 160 || !EMAIL_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must be a valid email address")
        }
        return trimmed
    }

    fun validateCodecList(value: String, field: String = "codecs"): String {
        val trimmed = rejectControlChars(value, field).trim().lowercase()
        val codecs = trimmed.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (codecs.isEmpty()) {
            throw ApiException.BadRequest("$field must include at least one codec")
        }
        codecs.forEach { codec ->
            if (codec !in ALLOWED_CODECS) {
                throw ApiException.BadRequest("Unsupported codec '$codec'. Allowed: ${ALLOWED_CODECS.joinToString(",")}")
            }
        }
        return codecs.joinToString(",")
    }

    fun validateMohClass(value: String, field: String = "mohClass"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!MOH_CLASS_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must match ^[a-zA-Z0-9_-]{1,32}$")
        }
        return trimmed
    }

    fun validateStorageKey(value: String): String {
        val trimmed = rejectControlChars(value, "storageKey").trim()
        if (!STORAGE_KEY_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("Invalid storage key")
        }
        return trimmed
    }

    fun validateChannelName(value: String): String {
        val trimmed = rejectControlChars(value, "channel").trim()
        if (!CHANNEL_NAME_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("Invalid channel name")
        }
        return trimmed
    }

    fun validateVoicemailRef(mailbox: String, folder: String, msgId: String? = null) {
        if (!MAILBOX_REGEX.matches(mailbox)) {
            throw ApiException.BadRequest("Invalid mailbox identifier")
        }
        if (folder !in ALLOWED_VM_FOLDERS) {
            throw ApiException.BadRequest("Folder must be INBOX or Old")
        }
        if (msgId != null && !MSG_ID_REGEX.matches(msgId)) {
            throw ApiException.BadRequest("Invalid message identifier")
        }
    }

    fun validateMailbox(mailbox: String): String {
        if (!MAILBOX_REGEX.matches(mailbox)) {
            throw ApiException.BadRequest("Invalid mailbox identifier")
        }
        return mailbox
    }

    fun validateFolder(folder: String): String {
        if (folder !in ALLOWED_VM_FOLDERS) {
            throw ApiException.BadRequest("Folder must be INBOX or Old")
        }
        return folder
    }

    fun validatePassword(value: String, field: String = "password", allowEmpty: Boolean = false): String {
        if (value.isEmpty() && allowEmpty) return ""
        rejectControlChars(value, field)
        if (value.any { it in PASSWORD_FORBIDDEN }) {
            throw ApiException.BadRequest("$field contains forbidden characters")
        }
        if (value.length > 128) {
            throw ApiException.BadRequest("$field must be at most 128 characters")
        }
        return value
    }

    fun validatePin(value: String, field: String = "pin"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!PIN_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must contain only digits (max 12)")
        }
        return trimmed
    }

    fun validateGroupList(value: String, field: String): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (trimmed.isEmpty()) return ""
        if (!GROUP_ID_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must be a comma-separated list of group numbers (0-63)")
        }
        trimmed.split(",").forEach {
            val n = it.toIntOrNull() ?: throw ApiException.BadRequest("$field contains invalid group number")
            if (n !in 0..63) throw ApiException.BadRequest("$field numbers must be between 0 and 63")
        }
        return trimmed
    }

    fun validateDigits(value: String, field: String): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!DIGITS_ONLY_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must contain only digits, *, or #")
        }
        return trimmed
    }

    fun validateExternalNumber(value: String, field: String = "destination.value"): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!EXTERNAL_NUMBER_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must be a valid phone number")
        }
        return trimmed
    }

    fun validateIvrDigit(value: String): String {
        val trimmed = rejectControlChars(value, "digit").trim()
        if (!IVR_DIGIT_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("IVR digit must be 0-9, *, or #")
        }
        return trimmed
    }

    fun validateTimeHHMM(value: String, field: String): String {
        val trimmed = rejectControlChars(value, field).trim()
        if (!TIME_HHMM_REGEX.matches(trimmed)) {
            throw ApiException.BadRequest("$field must use HH:mm format")
        }
        return trimmed
    }

    fun validateDaysOfWeek(value: String): String {
        val trimmed = rejectControlChars(value, "daysOfWeek").trim().lowercase()
        if (trimmed == "*") return "*"
        val days = trimmed.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (days.isEmpty()) throw ApiException.BadRequest("daysOfWeek must not be empty")
        days.forEach { entry ->
            if (entry.contains("-")) {
                val range = entry.split("-")
                if (range.size != 2 || range[0] !in ALLOWED_DAYS || range[1] !in ALLOWED_DAYS) {
                    throw ApiException.BadRequest("Invalid day range '$entry'")
                }
            } else if (entry !in ALLOWED_DAYS) {
                throw ApiException.BadRequest("Invalid weekday '$entry'")
            }
        }
        return days.joinToString(",")
    }

    fun validateIsoDate(value: String, field: String = "date"): String {
        val trimmed = rejectControlChars(value, field).trim()
        try {
            LocalDate.parse(trimmed)
        } catch (_: DateTimeParseException) {
            throw ApiException.BadRequest("$field must be in YYYY-MM-DD format")
        }
        return trimmed
    }

    /**
     * BUG-44: Validate timezone against JVM ZoneId database.
     */
    fun validateTimezone(value: String): String {
        val trimmed = rejectControlChars(value, "timezone").trim()
        if (!TIMEZONE_REGEX.matches(trimmed) || trimmed.contains("..")) {
            throw ApiException.BadRequest("Invalid timezone")
        }
        try {
            ZoneId.of(trimmed)
        } catch (_: Exception) {
            throw ApiException.BadRequest("Unknown timezone '$trimmed'")
        }
        return trimmed
    }

    fun validateAudioExtension(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase()
        if (ext !in ALLOWED_AUDIO_EXTS) {
            throw ApiException.BadRequest("Unsupported audio format '.$ext'. Allowed: ${ALLOWED_AUDIO_EXTS.joinToString(",")}")
        }
        return ext
    }

    fun assertContainedPath(baseDir: Path, candidate: Path): Path {
        val canonicalBase = baseDir.toAbsolutePath().normalize().toFile().canonicalFile.toPath()
        val canonicalCandidate = candidate.toAbsolutePath().normalize().toFile().canonicalFile.toPath()
        if (!canonicalCandidate.startsWith(canonicalBase) || canonicalCandidate == canonicalBase) {
            throw ApiException.BadRequest("Path escapes allowed directory")
        }
        return canonicalCandidate
    }

    fun escapeDialplanString(value: String): String =
        value
            .replace("\r", "")
            .replace("\n", "")
            .replace("\u0000", "")
            .replace("\\", "")
            .replace("\"", "")
            .replace("`", "")
            .replace("$", "")
            .replace(";", "")
            .replace(",", "")
            .replace("[", "")
            .replace("]", "")
            .replace("(", "")
            .replace(")", "")
            .replace("{", "")
            .replace("}", "")

    /**
     * SEC-15: Neutralize spreadsheet CSV formula injection even with leading whitespace or pipe prefixes.
     */
    fun sanitizeCsvField(value: String): String {
        val cleaned = value.replace("\r", " ").replace("\n", " ")
        val firstNonWs = cleaned.trimStart().firstOrNull()
        val neutralized = if (firstNonWs != null && firstNonWs in CSV_DANGEROUS_PREFIXES) {
            "'$cleaned"
        } else {
            cleaned
        }
        return if (neutralized.contains(',') || neutralized.contains('"') || neutralized.contains(';')) {
            "\"${neutralized.replace("\"", "\"\"")}\""
        } else {
            neutralized
        }
    }

    /**
     * Converts a validated Asterisk dialplan pattern into an anchored POSIX regex.
     * SEC-20: Collapses adjacent `.` / `!` wildcards to prevent catastrophic regex backtracking.
     */
    fun patternToAnchoredRegex(pattern: String): String {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty() || trimmed == "s") return "^.*$"
        val rawBody = if (trimmed.startsWith("_")) trimmed.substring(1) else trimmed
        val body = rawBody.replace(Regex("\\.{2,}"), ".").replace(Regex("!{2,}"), "!")
        val sb = StringBuilder("^")
        var i = 0
        while (i < body.length) {
            when (val ch = body[i]) {
                'X' -> sb.append("[0-9]")
                'Z' -> sb.append("[1-9]")
                'N' -> sb.append("[2-9]")
                '.' -> sb.append(".+")
                '!' -> sb.append(".*")
                '[' -> {
                    val close = body.indexOf(']', i + 1)
                    if (close > i) {
                        sb.append(body.substring(i, close + 1))
                        i = close
                    }
                }
                '+', '*', '?', '^', '$', '(', ')', '{', '}', '|', '\\' -> sb.append('\\').append(ch)
                '-' -> { /* Asterisk visual separator in patterns */ }
                else -> sb.append(ch)
            }
            i++
        }
        sb.append('$')
        return sb.toString()
    }
}
