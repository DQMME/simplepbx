package dev.simplepbx

import dev.simplepbx.asterisk.AmiProtocol
import dev.simplepbx.asterisk.LiveStateService
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class LiveStateServiceTest {
    @Test
    fun `parseOutboundRegistrations ignores AuthDetail so Registered is not overwritten with Unknown`() {
        val raw = buildString {
            append("Event: OutboundRegistrationDetail\r\n")
            append("ObjectName: trunk-1-reg\r\n")
            append("ClientUri: sip:+4930123456@sip-trunk.telekom.de\r\n")
            append("Status: Registered\r\n\r\n")
            append("Event: AuthDetail\r\n")
            append("ObjectName: trunk-1-auth\r\n")
            append("Username: +4930123456\r\n\r\n")
        }
        val messages = AmiProtocol.parseStream(raw)
        val parsed = LiveStateService.parseOutboundRegistrations(
            messages = messages,
            trunkLookup = listOf(Triple(1, "+4930123456", "sip-trunk.telekom.de")),
        )
        assertEquals(mapOf(1 to "Registered"), parsed)
    }

    @Test
    fun `parseOutboundRegistrations falls back to ClientUri lookup when ObjectName has no trunk id prefix`() {
        val raw = buildString {
            append("Event: OutboundRegistrationDetail\r\n")
            append("ObjectName: custom-reg\r\n")
            append("ClientUri: sip:1234567@sipconnect.sipgate.de\r\n")
            append("Status: Rejected\r\n\r\n")
            append("Event: AuthDetail\r\n")
            append("ObjectName: custom-auth\r\n\r\n")
        }
        val parsed = LiveStateService.parseOutboundRegistrations(
            messages = AmiProtocol.parseStream(raw),
            trunkLookup = listOf(Triple(2, "1234567", "sipconnect.sipgate.de")),
        )
        assertEquals(mapOf(2 to "Rejected"), parsed)
    }

    @Test
    fun `extractSipUsername strips scheme domain and parameters`() {
        assertEquals("3990793t0", LiveStateService.extractSipUsername("sip:3990793t0@sipgate.de"))
        assertEquals("3990793t0", LiveStateService.extractSipUsername("sips:3990793t0@sipgate.de:5061;transport=tls"))
        assertEquals("3990793t0", LiveStateService.extractSipUsername("3990793t0"))
    }
}
