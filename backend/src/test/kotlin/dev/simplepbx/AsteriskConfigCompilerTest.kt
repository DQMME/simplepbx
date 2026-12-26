package dev.simplepbx

import dev.simplepbx.asterisk.AsteriskConfigCompiler
import dev.simplepbx.asterisk.PbxSnapshot
import dev.simplepbx.domain.AudioFileDto
import dev.simplepbx.domain.ConferenceDto
import dev.simplepbx.domain.Destination
import dev.simplepbx.domain.DestinationType
import dev.simplepbx.domain.ExtensionDto
import dev.simplepbx.domain.HolidayDto
import dev.simplepbx.domain.InboundRouteDto
import dev.simplepbx.domain.IvrMenuDto
import dev.simplepbx.domain.IvrOptionDto
import dev.simplepbx.domain.MohClassDto
import dev.simplepbx.domain.OutboundRouteDto
import dev.simplepbx.domain.ProviderPresets
import dev.simplepbx.domain.QueueDto
import dev.simplepbx.domain.QueueMemberDto
import dev.simplepbx.domain.RingGroupDto
import dev.simplepbx.domain.SipTrunkDto
import dev.simplepbx.domain.SystemSettingsDto
import dev.simplepbx.domain.TimeConditionDto
import dev.simplepbx.domain.TimeGroupDto
import dev.simplepbx.domain.TimeRuleDto
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AsteriskConfigCompilerTest {
    @Test
    fun `compiles complete Asterisk config set with all features`() {
        val snapshot = PbxSnapshot(
            settings = SystemSettingsDto(
                sipUdpPort = 5060,
                sipTcpPort = 5060,
                rtpStart = 10000,
                rtpEnd = 10199,
                localNets = "10.0.0.0/8,192.168.0.0/16",
                externalIp = "203.0.113.10",
                stunServer = "stun.l.google.com:19302",
                timezone = "Europe/Berlin",
            ),
            trunks = listOf(
                SipTrunkDto(
                    id = 1, name = "Telekom", providerPreset = "telekom", authMode = "REGISTRATION",
                    host = "sip-trunk.telekom.de", port = 5060, transport = "tcp",
                    username = "+4930123456", authUsername = "tuser", password = "secret", hasPassword = true,
                    fromUser = "+4930123456", fromDomain = "sip-trunk.telekom.de", contactUser = "+4930123456",
                    outboundProxy = "sip-trunk.telekom.de", matchHosts = "", codecs = "g722,alaw,ulaw",
                    dtmfMode = "rfc4733", sendPai = true, trustIdInbound = true, qualifyFrequency = 60,
                    enabled = true, notes = "",
                ),
                SipTrunkDto(
                    id = 2, name = "LabSIPp", providerPreset = "ip_auth", authMode = "IP_AUTH",
                    host = "172.28.0.20", port = 5060, transport = "udp",
                    username = "", authUsername = "", password = "", hasPassword = false,
                    fromUser = "", fromDomain = "", contactUser = "", outboundProxy = "",
                    matchHosts = "172.28.0.20", codecs = "alaw,ulaw", dtmfMode = "rfc4733",
                    sendPai = false, trustIdInbound = true, qualifyFrequency = 0, enabled = true, notes = "",
                ),
                SipTrunkDto(
                    id = 3, name = "sipgateTLS", providerPreset = "sipgate", authMode = "REGISTRATION",
                    host = "sipgate.de", port = 5061, transport = "tls",
                    username = "3990793t0", authUsername = "3990793t0", password = "secret", hasPassword = true,
                    fromUser = "", fromDomain = "sipgate.de", contactUser = "",
                    outboundProxy = "sip.sipgate.de", matchHosts = "", codecs = "g722,alaw,ulaw",
                    dtmfMode = "rfc4733", mediaEncryption = "sdes", sendPai = true, trustIdInbound = true,
                    qualifyFrequency = 60, enabled = true, notes = "",
                ),
            ),
            extensions = listOf(
                ExtensionDto(
                    id = 1, number = "100", name = "Anna", callerIdName = "Anna", callerIdNumber = "100",
                    password = "extpw", endpointType = "BOTH", codecs = "opus,g722,alaw,ulaw",
                    ringTimeout = 25, voicemailEnabled = true, voicemailPin = "1234",
                    voicemailEmail = "anna@example.de", voicemailAttach = true, dndEnabled = false,
                    pickupGroup = "1", callGroup = "1", enabled = true, notes = "",
                ),
                ExtensionDto(
                    id = 2, number = "101", name = "Ben", callerIdName = "Ben", callerIdNumber = "101",
                    password = "extpw2", endpointType = "SIP", codecs = "g722,alaw",
                    mediaEncryption = "sdes",
                    ringTimeout = 20, voicemailEnabled = false, voicemailPin = "",
                    voicemailEmail = "", voicemailAttach = false, dndEnabled = false,
                    pickupGroup = "1", callGroup = "1", enabled = true, notes = "",
                ),
                ExtensionDto(
                    id = 3, number = "102", name = "Clara", callerIdName = "Clara", callerIdNumber = "102",
                    password = "extpw3", endpointType = "WEBRTC", codecs = "opus,alaw",
                    ringTimeout = 20, voicemailEnabled = false, voicemailPin = "",
                    voicemailEmail = "", voicemailAttach = false, dndEnabled = false,
                    pickupGroup = "1", callGroup = "1", enabled = true, notes = "",
                ),
            ),
            inboundRoutes = listOf(
                InboundRouteDto(
                    id = 1, name = "Main", trunkId = 1, didPattern = "_+4930.", cidFilter = "",
                    cidPrefix = "EXT ", priority = 1, destination = Destination(DestinationType.TIME_CONDITION, id = 1),
                    enabled = true,
                ),
            ),
            outboundRoutes = listOf(
                OutboundRouteDto(
                    id = 1, name = "National", dialPattern = "_0.", stripDigits = 1, prependDigits = "49",
                    callerIdOverride = "+4930123456", trunkIds = listOf(1, 2), priority = 1, enabled = true,
                ),
            ),
            ringGroups = listOf(
                RingGroupDto(
                    id = 1, number = "600", name = "Sales", strategy = "MEMORY_HUNT",
                    memberExtensionIds = listOf(1, 2), ringTimeout = 30, cidPrefix = "SALES:",
                    mohClass = "jazz", failoverDest = Destination(DestinationType.VOICEMAIL, id = 1), enabled = true,
                ),
            ),
            ivrs = listOf(
                IvrMenuDto(
                    id = 1, number = "7000", name = "Welcome", greetingAudioId = 1, invalidAudioId = null,
                    timeoutAudioId = null, timeoutSeconds = 8, maxRetries = 2, directDialExtensions = true,
                    invalidDest = Destination(DestinationType.HANGUP),
                    timeoutDest = Destination(DestinationType.RING_GROUP, id = 1),
                    options = listOf(IvrOptionDto("1", Destination(DestinationType.QUEUE, id = 1))),
                    enabled = true,
                ),
            ),
            timeGroups = listOf(
                TimeGroupDto(id = 1, name = "Office", rules = listOf(TimeRuleDto("08:00", "17:00", "mon,wed,fri"))),
            ),
            holidays = listOf(
                HolidayDto(id = 1, name = "Neujahr", date = "2026-01-01", recurring = true),
                HolidayDto(id = 2, name = "Karfreitag", date = "2026-04-03", recurring = false),
            ),
            timeConditions = listOf(
                TimeConditionDto(
                    id = 1, name = "OpenHours", timeGroupId = 1, useHolidays = true, manualOverride = "AUTO",
                    matchDest = Destination(DestinationType.IVR, id = 1),
                    noMatchDest = Destination(DestinationType.VOICEMAIL, id = 1),
                ),
            ),
            queues = listOf(
                QueueDto(
                    id = 1, number = "800", name = "Support", strategy = "rrmemory", mohClass = "jazz",
                    memberTimeout = 15, wrapupTime = 5, maxWaitSeconds = 0, announceFrequency = 30,
                    announcePosition = true, joinEmpty = true, leaveWhenEmpty = false,
                    failoverDest = Destination(DestinationType.HANGUP),
                    members = listOf(QueueMemberDto(extensionId = 1, penalty = 0)),
                    enabled = true,
                ),
            ),
            conferences = listOf(
                ConferenceDto(
                    id = 1, number = "900", name = "Standup", userPin = "1111", adminPin = "9999",
                    waitForAdmin = true, startMuted = true, maxMembers = 15, enabled = true,
                ),
            ),
            audioFiles = listOf(
                AudioFileDto(
                    id = 1, name = "Greeting", category = "ANNOUNCEMENT", mohClass = "default",
                    storageKey = "abc123", originalFilename = "greeting.wav", durationSeconds = 5,
                    sizeBytes = 1024, createdAt = "2026-01-01T00:00:00Z",
                ),
            ),
            mohClasses = listOf(
                MohClassDto(id = 1, name = "default", mode = "files"),
                MohClassDto(id = 2, name = "jazz", mode = "sort=alpha"),
            ),
        )

        val files = AsteriskConfigCompiler.compile(snapshot).associateBy { it.name }
        assertEquals(10, files.size)
        val codecsConf = files.getValue("codecs_simplepbx.conf").content
        assertTrue(codecsConf.contains("max_bandwidth=full"))
        assertTrue(codecsConf.contains("max_playback_rate=48000"))
        assertTrue(codecsConf.contains("fec=yes"))
        assertTrue(codecsConf.contains("dtx=no"))
        assertTrue(codecsConf.contains("complexity=10"))

        val pjsip = files.getValue("pjsip_simplepbx.conf").content
        assertTrue(pjsip.contains("[transport-tls]"))
        assertTrue(pjsip.contains("verify_server=yes"))
        assertTrue(pjsip.contains("ca_list_file=/etc/ssl/certs/ca-certificates.crt"))
        assertTrue(pjsip.contains("line=yes"))
        assertTrue(pjsip.contains("endpoint=trunk-1"))
        assertTrue(pjsip.contains("dtmf_mode=rfc4733"))
        assertTrue(pjsip.contains("outbound_proxy=sip:sip-trunk.telekom.de\\;lr\\;transport=tcp"))
        assertTrue(pjsip.contains("method=tlsv1_2"))
        assertTrue(pjsip.contains("allow_reload=yes"))
        assertTrue(pjsip.contains("max_random_initial_delay=0"))
        assertTrue(pjsip.contains("media_encryption=sdes"))
        assertTrue(pjsip.contains("outbound_proxy=sip:sip.sipgate.de:5061\\;lr\\;transport=tls"))
        assertTrue(pjsip.contains("[trunk-3-aor]\ntype=aor\ncontact=sip:sipgate.de:5061\noutbound_proxy=sip:sip.sipgate.de:5061\\;lr\\;transport=tls"))
        assertTrue(pjsip.contains("[trunk-2-identify]"))
        assertTrue(pjsip.contains("match=172.28.0.20"))
        assertTrue(pjsip.contains("external_media_address=203.0.113.10"))
        // P0: Extension AOR names MUST NOT have -aor suffix!
        assertTrue(pjsip.contains("aors=100\n"))
        assertFalse(pjsip.contains("[100-aor]"))
        assertTrue(pjsip.contains("aors=100-webrtc\n"))
        assertFalse(pjsip.contains("[100-webrtc-aor]"))
        assertTrue(pjsip.contains("set_var=SIMPLEPBX_EXT=100"))
        assertTrue(pjsip.contains("[101]"))
        assertTrue(pjsip.contains("media_encryption=sdes"))
        assertFalse(pjsip.contains("[101-webrtc]"))
        assertTrue(pjsip.contains("[102]"))
        assertTrue(pjsip.contains("webrtc=yes"))
        assertFalse(pjsip.contains("[102-webrtc]"))

        val dp = files.getValue("extensions_simplepbx.conf").content
        assertTrue(dp.contains("exten => 100,hint,PJSIP/100&PJSIP/100-webrtc"))
        assertTrue(dp.contains("PJSIP/100&PJSIP/100-webrtc"))
        assertTrue(dp.contains("exten => *43,1,NoOp(Echo test)"))
        assertTrue(dp.contains("Set(_PICKUPMARK=\${ARG1})"))
        assertTrue(dp.contains("@PICKUPMARK"))
        assertTrue(dp.contains("SIMPLEPBX_EXT"))
        assertTrue(dp.contains("Set(__XFER_FLAGS=t)"))
        assertTrue(dp.contains("FILTER(0-9+*#,\${EXTEN})"))
        assertTrue(dp.contains("GotoIfTime(*,*,1,jan,Europe/Berlin?closed)"))
        assertTrue(dp.contains("2026-04-03"))
        // BUG-04: Comma-separated weekdays converted to `&`
        assertTrue(dp.contains("GotoIfTime(08:00-17:00,mon&wed&fri,*,*,Europe/Berlin?open)"))
        assertTrue(dp.contains("Background(custom/abc123)"))
        assertTrue(dp.contains("include => from-internal-extensions"))
        assertTrue(dp.contains("WaitExten(8)"))
        assertFalse(dp.contains("IVR_PROMPT"))
        // BUG-03: Pipe delimiter in RG_LIST / CUT
        assertTrue(dp.contains("Set(RG_LIST=100|101)"))
        assertTrue(dp.contains("Set(JITTERBUFFER(adaptive)=default)"))
        assertTrue(dp.contains("CUT(RG_LIST,|,\${RG_POS})"))
        assertTrue(dp.contains("DB(RGMEM/1)"))
        assertTrue(dp.contains("include => outbound-route-1"))
        assertTrue(dp.contains("Dial(PJSIP/\${OUTNUM}@trunk-2,60,T)"))
        assertTrue(dp.contains("ConfBridge(conf-1,conf-1-bridge,conf-1-admin)"))
        assertTrue(dp.contains("Queue(queue-1,t,,,)"))

        val vm = files.getValue("voicemail_simplepbx.conf").content
        assertTrue(vm.contains("format=wav16|wav"))
        assertTrue(vm.contains("attach=yes"))
        assertTrue(vm.contains("100 => 1234,Anna,anna@example.de,,attach=yes|delete=no"))
        assertFalse(vm.contains("101 =>"))

        val queues = files.getValue("queues_simplepbx.conf").content
        assertTrue(queues.contains("member => Local/100@from-internal-extensions/n,0,Anna,hint:100@simplepbx-hints"))

        val moh = files.getValue("musiconhold_simplepbx.conf").content
        assertTrue(moh.contains("[jazz]\nmode=files\nsort=alpha\ndirectory=/var/lib/asterisk/moh/jazz"))

        val conf = files.getValue("confbridge_simplepbx.conf").content
        assertTrue(conf.contains("internal_sample_rate=auto"))
        assertTrue(conf.contains("jitterbuffer=yes"))
        assertTrue(conf.contains("denoise=yes"))
        assertTrue(conf.contains("wait_marked=yes"))
        assertTrue(conf.contains("start_muted=yes"))

        assertTrue(ProviderPresets.byId("telekom") != null)
        val sipgatePreset = ProviderPresets.byId("sipgate")!!
        assertEquals("sipgate.de", sipgatePreset.host)
        assertEquals("sip.sipgate.de", sipgatePreset.outboundProxy)
        assertEquals(5061, sipgatePreset.port)
        assertEquals("tls", sipgatePreset.transport)
        assertEquals("sdes", sipgatePreset.mediaEncryption)
        assertTrue(ProviderPresets.byId("easybell") != null)
        assertTrue(ProviderPresets.byId("1und1") != null)
        assertTrue(ProviderPresets.byId("fritzbox") != null)
        assertTrue(ProviderPresets.byId("ip_auth") != null)
        assertFalse(ProviderPresets.byId("ip_auth")!!.trustIdInbound)
    }

    @Test
    fun `respects custom sipTlsPort and per-transport toggles`() {
        val snapshot = PbxSnapshot(
            settings = SystemSettingsDto(
                sipUdpPort = 5060,
                sipTcpPort = 5060,
                sipTlsPort = 5065,
                sipUdpEnabled = false,
                sipTcpEnabled = false,
                sipTlsEnabled = true,
            ),
            trunks = emptyList(),
            extensions = emptyList(),
            inboundRoutes = emptyList(),
            outboundRoutes = emptyList(),
            ringGroups = emptyList(),
            ivrs = emptyList(),
            timeGroups = emptyList(),
            holidays = emptyList(),
            timeConditions = emptyList(),
            queues = emptyList(),
            conferences = emptyList(),
            audioFiles = emptyList(),
            mohClasses = listOf(MohClassDto(1, "default", "files")),
        )
        val pjsip = AsteriskConfigCompiler.compile(snapshot).first { it.name == "pjsip_simplepbx.conf" }.content
        assertFalse(pjsip.contains("[transport-udp]"))
        assertFalse(pjsip.contains("[transport-tcp]"))
        assertTrue(pjsip.contains("[transport-tls]"))
        assertTrue(pjsip.contains("bind=0.0.0.0:5065"))
        assertTrue(pjsip.contains("[transport-ws]"))
        assertTrue(pjsip.contains("[transport-wss]"))
    }

    @Test
    fun `is deterministic across runs`() {
        val snapshot = PbxSnapshot(
            settings = SystemSettingsDto(),
            trunks = emptyList(), extensions = emptyList(), inboundRoutes = emptyList(),
            outboundRoutes = emptyList(), ringGroups = emptyList(), ivrs = emptyList(),
            timeGroups = emptyList(), holidays = emptyList(), timeConditions = emptyList(),
            queues = emptyList(), conferences = emptyList(), audioFiles = emptyList(),
            mohClasses = listOf(MohClassDto(1, "default", "files")),
        )
        assertEquals(AsteriskConfigCompiler.compile(snapshot), AsteriskConfigCompiler.compile(snapshot))
    }
}
