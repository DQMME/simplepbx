package dev.simplepbx

import dev.simplepbx.asterisk.AmiProtocol
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AmiProtocolTest {
    @Test
    fun `serializes AMI action with ActionID and CRLF framing`() {
        val raw = AmiProtocol.serializeAction("Login", mapOf("Username" to "simplepbx", "Secret" to "s3cr3t"), "spbx-1")
        assertEquals("Action: Login\r\nActionID: spbx-1\r\nUsername: simplepbx\r\nSecret: s3cr3t\r\n\r\n", raw)
    }

    @Test
    fun `parses stream with greeting, repeated Output headers, and EventList completion`() {
        val raw = buildString {
            append("Asterisk Call Manager/9.0.0\r\n")
            append("Response: Success\r\nActionID: cmd-1\r\nOutput: Asterisk 22.0.0\r\nOutput: built today\r\n\r\n")
            append("Event: EndpointList\r\nActionID: list-1\r\nObjectName: 100\r\nDeviceState: Not in use\r\n\r\n")
            append("Event: EndpointListComplete\r\nActionID: list-1\r\nEventList: Complete\r\n\r\n")
        }
        val messages = AmiProtocol.parseStream(raw)
        assertEquals(3, messages.size)
        assertTrue(messages[0].isSuccess)
        assertEquals("Asterisk 22.0.0\nbuilt today", messages[0].commandOutput())
        assertEquals("100", messages[1].get("ObjectName"))
        assertTrue(messages[2].isEventListEnd)
    }

    @Test
    fun `parses CDR direction from userfield`() {
        val inbound = AmiProtocol.parseCdrDirection("INBOUND:Telekom")
        assertEquals("INBOUND", inbound.direction)
        assertEquals("Telekom", inbound.trunkName)

        val outbound = AmiProtocol.parseCdrDirection("OUTBOUND:sipgate")
        assertEquals("OUTBOUND", outbound.direction)
        assertEquals("sipgate", outbound.trunkName)

        val internal = AmiProtocol.parseCdrDirection("")
        assertEquals("INTERNAL", internal.direction)
        assertEquals("", internal.trunkName)
    }
}
