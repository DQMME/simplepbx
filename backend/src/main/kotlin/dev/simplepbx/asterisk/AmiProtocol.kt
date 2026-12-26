package dev.simplepbx.asterisk

import java.util.concurrent.atomic.AtomicLong

data class AmiMessage(
    val headers: List<Pair<String, String>>,
) {
    fun get(key: String): String? =
        headers.firstOrNull { it.first.equals(key, ignoreCase = true) }?.second

    fun getAll(key: String): List<String> =
        headers.filter { it.first.equals(key, ignoreCase = true) }.map { it.second }

    val response: String? get() = get("Response")
    val event: String? get() = get("Event")
    val actionId: String? get() = get("ActionID")
    val message: String? get() = get("Message")
    val isSuccess: Boolean get() = response.equals("Success", ignoreCase = true)
    val isEventListEnd: Boolean
        get() {
            val eventList = get("EventList")
            return eventList.equals("Complete", ignoreCase = true) ||
                event.equals("PeerlistComplete", ignoreCase = true) ||
                event.equals("EndpointListComplete", ignoreCase = true) ||
                event.equals("OutboundRegistrationDetailComplete", ignoreCase = true) ||
                event.equals("CoreShowChannelsComplete", ignoreCase = true) ||
                event.equals("QueueStatusComplete", ignoreCase = true) ||
                event.equals("ConfbridgeListComplete", ignoreCase = true)
        }

    fun commandOutput(): String {
        val outputs = getAll("Output")
        return if (outputs.isNotEmpty()) outputs.joinToString("\n") else (message ?: "")
    }
}

data class ParsedCdrDirection(
    val direction: String,
    val trunkName: String,
)

object AmiProtocol {
    private val actionSeq = AtomicLong(1L)

    fun nextActionId(prefix: String = "spbx"): String = "$prefix-${actionSeq.getAndIncrement()}"

    fun serializeAction(action: String, fields: Map<String, String> = emptyMap(), actionId: String? = null): String {
        require(!action.contains('\r') && !action.contains('\n')) { "Invalid AMI action" }
        val sb = StringBuilder()
        sb.append("Action: ").append(action).append("\r\n")
        if (actionId != null) {
            require(!actionId.contains('\r') && !actionId.contains('\n')) { "Invalid ActionID" }
            sb.append("ActionID: ").append(actionId).append("\r\n")
        }
        for ((k, v) in fields) {
            require(!k.contains('\r') && !k.contains('\n') && !k.contains(':')) { "Invalid AMI header key" }
            require(!v.contains('\r') && !v.contains('\n') && !v.contains('\u0000')) { "Invalid AMI header value" }
            sb.append(k).append(": ").append(v).append("\r\n")
        }
        sb.append("\r\n")
        return sb.toString()
    }

    /**
     * Parses a single AMI frame (lines between blank line delimiters).
     * Ignores the initial Asterisk greeting banner line (e.g. "Asterisk Call Manager/9.0.0").
     */
    fun parseFrame(lines: List<String>): AmiMessage? {
        val headers = ArrayList<Pair<String, String>>(lines.size)
        for (rawLine in lines) {
            val line = rawLine.removeSuffix("\r")
            if (line.isBlank()) continue
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) {
                continue
            }
            val key = line.substring(0, colonIdx).trim()
            val value = line.substring(colonIdx + 1).trimStart()
            headers.add(key to value)
        }
        return if (headers.isEmpty()) null else AmiMessage(headers)
    }

    /**
     * Splits a raw chunk of lines/frames into parsed AmiMessages. Useful for tests and batch parsing.
     */
    fun parseStream(raw: String): List<AmiMessage> {
        val result = mutableListOf<AmiMessage>()
        val current = mutableListOf<String>()
        for (line in raw.split("\n")) {
            val clean = line.removeSuffix("\r")
            if (clean.isEmpty()) {
                if (current.isNotEmpty()) {
                    parseFrame(current)?.let { result.add(it) }
                    current.clear()
                }
            } else {
                current.add(clean)
            }
        }
        if (current.isNotEmpty()) {
            parseFrame(current)?.let { result.add(it) }
        }
        return result
    }

    fun parseCdrDirection(userfield: String): ParsedCdrDirection {
        val trimmed = userfield.trim()
        return when {
            trimmed.startsWith("INBOUND:", ignoreCase = true) ->
                ParsedCdrDirection("INBOUND", trimmed.substringAfter(":").trim())
            trimmed.startsWith("OUTBOUND:", ignoreCase = true) ->
                ParsedCdrDirection("OUTBOUND", trimmed.substringAfter(":").trim())
            trimmed.equals("INBOUND", ignoreCase = true) ->
                ParsedCdrDirection("INBOUND", "")
            trimmed.equals("OUTBOUND", ignoreCase = true) ->
                ParsedCdrDirection("OUTBOUND", "")
            else -> ParsedCdrDirection("INTERNAL", "")
        }
    }
}
