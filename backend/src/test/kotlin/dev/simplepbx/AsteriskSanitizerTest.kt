package dev.simplepbx

import dev.simplepbx.domain.ApiException
import dev.simplepbx.security.AsteriskSanitizer
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AsteriskSanitizerTest {
    @Test
    fun `validates extension numbers and rejects injection`() {
        assertEquals("100", AsteriskSanitizer.validateExtensionNumber("100"))
        assertEquals("4930123456", AsteriskSanitizer.validateExtensionNumber("4930123456"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateExtensionNumber("1") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateExtensionNumber("100\n[evil]") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateExtensionNumber("100;System(id)") }
    }

    @Test
    fun `validates German Unicode names and rejects Asterisk metacharacters`() {
        assertEquals("Geschäftsführung Müller & Söhne", AsteriskSanitizer.validateName("Geschäftsführung Müller & Söhne"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateName("Bad[section]") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateName("Bad;comment") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateName("Bad\nline") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateName("Bad$(whoami)") }
    }

    @Test
    fun `validates dial patterns and DID patterns`() {
        assertEquals("_0.", AsteriskSanitizer.validateDialPattern("_0."))
        assertEquals("_+49[1-9]X.", AsteriskSanitizer.validateDidPattern("_+49[1-9]X."))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateDialPattern("_0.),System(id)") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateDidPattern("1234;drop") }
    }

    @Test
    fun `validates codecs, hosts, CIDRs, and passwords`() {
        assertEquals("opus,g722,alaw", AsteriskSanitizer.validateCodecList("OPUS, g722, alaw, g722"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateCodecList("alaw,evilcodec") }
        assertEquals("sip-trunk.telekom.de", AsteriskSanitizer.validateHost("sip-trunk.telekom.de"))
        assertEquals("192.168.178.1", AsteriskSanitizer.validateHost("192.168.178.1"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateHost("bad host;rm") }
        assertEquals("10.0.0.0/8,192.168.0.0/16", AsteriskSanitizer.validateCidrList("10.0.0.0/8, 192.168.0.0/16"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateCidrList("10.0.0.0/99") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validatePassword("pw\ninjection") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validatePassword("pw;comment") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validatePassword("pw[sec]") }
    }

    @Test
    fun `validates voicemail refs and rejects traversal`() {
        AsteriskSanitizer.validateVoicemailRef("100", "INBOX", "msg0000")
        AsteriskSanitizer.validateVoicemailRef("200", "Old", "msg0042")
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateVoicemailRef("../etc", "INBOX", "msg0000") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateVoicemailRef("100", "Sent", "msg0000") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateVoicemailRef("100", "INBOX", "../../passwd") }

        val base = Files.createTempDirectory("spbx-contain-")
        try {
            assertThrows<ApiException.BadRequest> {
                AsteriskSanitizer.assertContainedPath(base, base.resolve("../escape"))
            }
            val inside = AsteriskSanitizer.assertContainedPath(base, base.resolve("sub/file.wav"))
            assertTrue(inside.startsWith(base.toRealPath()))
        } finally {
            Files.deleteIfExists(base)
        }
    }

    @Test
    fun `neutralizes CSV formula injection`() {
        assertEquals("'=CMD|' /C calc'!A0", AsteriskSanitizer.sanitizeCsvField("=CMD|' /C calc'!A0"))
        assertEquals("'+4930123456", AsteriskSanitizer.sanitizeCsvField("+4930123456"))
        assertEquals("\"'-1+1,test\"", AsteriskSanitizer.sanitizeCsvField("-1+1,test"))
        assertEquals("'@SUM(A1)", AsteriskSanitizer.sanitizeCsvField("@SUM(A1)"))
        assertEquals("'  =SUM(A1)", AsteriskSanitizer.sanitizeCsvField("  =SUM(A1)"))
        assertEquals("'|calc", AsteriskSanitizer.sanitizeCsvField("|calc"))
        assertEquals("normal", AsteriskSanitizer.sanitizeCsvField("normal"))
    }

    @Test
    fun `validates timezone, group lists, trailing space in cidPrefix, IPv6, and dial pattern normalization`() {
        assertEquals("Europe/Berlin", AsteriskSanitizer.validateTimezone("Europe/Berlin"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateTimezone("Mars/Olympus_Mons") }

        assertEquals("1,2", AsteriskSanitizer.validateGroupList("1,2", "callGroup"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateGroupList(",1", "callGroup") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateGroupList("1,", "callGroup") }

        assertEquals("Sales: ", AsteriskSanitizer.validateCidPrefix("Sales: "))
        assertEquals("Sales:", AsteriskSanitizer.validateCidPrefix("Sales:"))

        assertEquals("[2001:db8::1]:5060", AsteriskSanitizer.validateHostPort("[2001:db8::1]:5060", "outboundProxy"))
        assertEquals("[2001:db8::1]", AsteriskSanitizer.formatSipUriHost("2001:db8::1"))

        assertEquals("_0X.", AsteriskSanitizer.normalizeDialPattern("0X."))
        assertEquals("_0X.", AsteriskSanitizer.validateDialPattern("0X."))
        assertEquals("^0.+9$", AsteriskSanitizer.patternToAnchoredRegex("_0...9"))
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validatePassword("good\u0007pw") }
        assertThrows<ApiException.BadRequest> { AsteriskSanitizer.validateEmail("bad@domain") }
    }

    @Test
    fun `converts Asterisk patterns to anchored regex safely`() {
        assertTrue(Regex(AsteriskSanitizer.patternToAnchoredRegex("_+49.")).matches("+4930123456"))
        assertTrue(Regex(AsteriskSanitizer.patternToAnchoredRegex("_030XXXX")).matches("0301234"))
        assertTrue(!Regex(AsteriskSanitizer.patternToAnchoredRegex("_030XXXX")).matches("03012345"))
    }
}
