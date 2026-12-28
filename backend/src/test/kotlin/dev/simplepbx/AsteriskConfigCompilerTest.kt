package dev.simplepbx

import dev.simplepbx.asterisk.AsteriskConfigCompiler
import dev.simplepbx.asterisk.PbxSnapshot
import dev.simplepbx.domain.AudioFileDto
import dev.simplepbx.domain.CallFlowDefinition
import dev.simplepbx.domain.CallFlowEdge
import dev.simplepbx.domain.CallFlowIvrBranch
import dev.simplepbx.domain.CallFlowNode
import dev.simplepbx.domain.CallFlowNodeConfig
import dev.simplepbx.domain.CallFlowNodeType
import dev.simplepbx.domain.CallFlowPosition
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
        assertTrue(dp.contains("[sub-resolve-contacts]"))
        assertTrue(dp.contains("Gosub(sub-resolve-contacts,s,1(100|100-webrtc))"))
        assertTrue(dp.contains("Dial(\${RESOLVED_CONTACTS},25,\${DIALFLAGS})"))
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

    @Test
    fun `compiles enhanced ring groups with availability check, audio prompts, MOH default, dynamic ringback, and voicemail s flag`() {
        val snapshot = PbxSnapshot(
            settings = SystemSettingsDto(),
            trunks = emptyList(),
            extensions = listOf(
                ExtensionDto(
                    id = 1, number = "100", name = "Anna", callerIdName = "Anna", callerIdNumber = "100",
                    password = "pw1", endpointType = "BOTH", codecs = "opus,alaw",
                    ringTimeout = 20, voicemailEnabled = true, voicemailPin = "1234",
                    voicemailEmail = "", voicemailAttach = false, dndEnabled = false,
                    pickupGroup = "1", callGroup = "1", enabled = true, notes = "",
                ),
                ExtensionDto(
                    id = 2, number = "101", name = "Ben", callerIdName = "Ben", callerIdNumber = "101",
                    password = "pw2", endpointType = "SIP", codecs = "alaw",
                    ringTimeout = 20, voicemailEnabled = false, voicemailPin = "",
                    voicemailEmail = "", voicemailAttach = false, dndEnabled = true,
                    pickupGroup = "1", callGroup = "1", enabled = true, notes = "",
                ),
            ),
            inboundRoutes = emptyList(),
            outboundRoutes = emptyList(),
            ringGroups = listOf(
                RingGroupDto(
                    id = 1, number = "600", name = "MohDefault", strategy = "RING_ALL",
                    memberExtensionIds = listOf(1, 2), ringTimeout = 30, cidPrefix = "M:",
                    mohClass = "default", ringMusicMode = "MOH",
                    connectingAudioId = 1, unavailableAudioId = 2, voicemailSkipGreeting = true,
                    failoverDest = Destination(DestinationType.VOICEMAIL, id = 1), enabled = true,
                ),
                RingGroupDto(
                    id = 2, number = "601", name = "RingbackGroup", strategy = "HUNT",
                    memberExtensionIds = listOf(1), ringTimeout = 25, cidPrefix = "",
                    mohClass = "default", ringMusicMode = "RINGBACK",
                    connectingAudioId = null, unavailableAudioId = 2, voicemailSkipGreeting = false,
                    failoverDest = Destination(DestinationType.VOICEMAIL, id = 1), enabled = true,
                ),
            ),
            ivrs = emptyList(),
            timeGroups = emptyList(),
            holidays = emptyList(),
            timeConditions = emptyList(),
            queues = emptyList(),
            conferences = emptyList(),
            audioFiles = listOf(
                AudioFileDto(1, "Conn", "ANNOUNCEMENT", "default", "connkey", "conn.wav", 2, 100, "2026-01-01T00:00:00Z"),
                AudioFileDto(2, "Unavail", "ANNOUNCEMENT", "default", "unavailkey", "unavail.wav", 3, 100, "2026-01-01T00:00:00Z"),
            ),
            mohClasses = listOf(MohClassDto(1, "default", "files")),
        )

        val dp = AsteriskConfigCompiler.compile(snapshot).first { it.name == "extensions_simplepbx.conf" }.content
        val rg1 = dp.substringAfter("[ringgroup-1]").substringBefore("[ringgroup-2]")
        assertTrue(rg1.contains("DB_EXISTS(DND/100)"))
        assertTrue(rg1.contains("DEVICE_STATE(PJSIP/100)"))
        assertTrue(rg1.contains("DEVICE_STATE(PJSIP/100-webrtc)"))
        assertFalse(rg1.contains("DND/101")) // dndEnabled member filtered out
        assertTrue(rg1.contains("GotoIf($[\"\${RG_AVAIL}\"=\"0\"]?unavailable)"))
        assertTrue(rg1.contains("GotoIf($[\"\${CHANNEL(state)}\"=\"Up\"]?rg_conn_answered)"))
        assertTrue(rg1.contains("Answer(300)"))
        assertTrue(rg1.contains("Playback(custom/connkey)"))
        assertTrue(rg1.contains("Set(RG_DIAL_OPTS=tm(default))"))
        assertTrue(rg1.contains("Gosub(sub-resolve-contacts,s,1(100|100-webrtc))"))
        assertTrue(rg1.contains("Dial(\${RESOLVED_CONTACTS},30,\${RG_DIAL_OPTS})"))
        assertTrue(rg1.contains("Playback(custom/unavailkey)"))
        assertTrue(rg1.contains("VoiceMail(100@default,s)"))

        val rg2 = dp.substringAfter("[ringgroup-2]").substringBefore("\n[")
        assertTrue(rg2.contains("ExecIf($[\"\${CHANNEL(state)}\"=\"Up\"]?Set(RG_DIAL_OPTS=tr):Set(RG_DIAL_OPTS=t))"))
        assertFalse(rg2.contains("Playback(custom/connkey)"))
        assertTrue(rg2.contains("Playback(custom/unavailkey)"))
        assertTrue(rg2.contains("VoiceMail(100@default,u)"))
    }

    @Test
    fun `compiles complex multi-branch call flow with all node types, isolated IVR, step guard, and determinism`() {
        val pos = CallFlowPosition(0.0, 0.0)
        val flow = CallFlowDefinition(
            version = 1,
            nodes = listOf(
                CallFlowNode("start", CallFlowNodeType.START, "Start", pos),
                CallFlowNode("tc1", CallFlowNodeType.TIME_CONDITION, "Hours", pos, CallFlowNodeConfig(timeGroupId = 1, useHolidays = true)),
                CallFlowNode("avail1", CallFlowNodeType.AVAILABILITY_CHECK, "Check", pos, CallFlowNodeConfig(memberExtensionIds = listOf(1))),
                CallFlowNode(
                    "ivr1", CallFlowNodeType.IVR_MENU, "MainMenu", pos,
                    CallFlowNodeConfig(
                        greetingAudioId = 1,
                        invalidAudioId = 2,
                        timeoutAudioId = 2,
                        timeoutSeconds = 9,
                        maxRetries = 2,
                        directDialExtensions = true,
                        ivrBranches = listOf(CallFlowIvrBranch("1", "Sales"), CallFlowIvrBranch("*", "Star"), CallFlowIvrBranch("#", "Hash")),
                    ),
                ),
                CallFlowNode("rg_ref", CallFlowNodeType.RING_GROUP, "RefRG", pos, CallFlowNodeConfig(ringGroupId = 1, splitOfflineBranch = false)),
                CallFlowNode(
                    "rg_inline", CallFlowNodeType.RING_GROUP, "InlineRG", pos,
                    CallFlowNodeConfig(
                        memberExtensionIds = listOf(1, 2),
                        strategy = "MEMORY_HUNT",
                        ringTimeout = 20,
                        cidPrefix = "FLOW:",
                        ringMusicMode = "MOH",
                        mohClass = "jazz",
                        connectingAudioId = 1,
                        unavailableAudioId = 2,
                        splitOfflineBranch = true,
                    ),
                ),
                CallFlowNode("ext1", CallFlowNodeType.EXTENSION, "Alice", pos, CallFlowNodeConfig(extensionId = 1, ringTimeout = 15, ringMusicMode = "MOH", mohClass = "default")),
                CallFlowNode("q1", CallFlowNodeType.QUEUE, "Support", pos, CallFlowNodeConfig(queueId = 1)),
                CallFlowNode("ann1", CallFlowNodeType.ANNOUNCEMENT, "Notice", pos, CallFlowNodeConfig(audioId = 1)),
                CallFlowNode("vm1", CallFlowNodeType.VOICEMAIL, "VM", pos, CallFlowNodeConfig(extensionId = 1, voicemailGreeting = "SKIP")),
                CallFlowNode("conf1", CallFlowNodeType.CONFERENCE, "Room", pos, CallFlowNodeConfig(conferenceId = 1)),
                CallFlowNode("extnum1", CallFlowNodeType.EXTERNAL, "Mobile", pos, CallFlowNodeConfig(externalNumber = "+491701234567")),
                CallFlowNode("end_busy", CallFlowNodeType.END, "BusyEnd", pos, CallFlowNodeConfig(endAction = "BUSY")),
                CallFlowNode("end_hang", CallFlowNodeType.END, "HangEnd", pos, CallFlowNodeConfig(endAction = "HANGUP")),
            ),
            edges = listOf(
                CallFlowEdge("e1", "start", "next", "tc1"),
                CallFlowEdge("e2", "tc1", "open", "avail1"),
                CallFlowEdge("e3", "tc1", "closed", "ann1"),
                CallFlowEdge("e4", "ann1", "next", "vm1"),
                CallFlowEdge("e5", "avail1", "available", "ivr1"),
                CallFlowEdge("e6", "avail1", "offline", "rg_ref"),
                CallFlowEdge("e7", "ivr1", "digit_1", "rg_inline"),
                CallFlowEdge("e8", "ivr1", "digit_star", "conf1"),
                CallFlowEdge("e9", "ivr1", "digit_hash", "extnum1"),
                CallFlowEdge("e10", "ivr1", "invalid", "ext1"),
                CallFlowEdge("e11", "ivr1", "timeout", "q1"),
                CallFlowEdge("e12", "rg_ref", "unavailable", "end_hang"),
                CallFlowEdge("e13", "rg_inline", "offline", "vm1"),
                CallFlowEdge("e14", "rg_inline", "noanswer", "end_busy"),
                CallFlowEdge("e15", "ext1", "unavailable", "vm1"),
                CallFlowEdge("e16", "q1", "failover", "end_hang"),
            ),
        )

        val snapshot = PbxSnapshot(
            settings = SystemSettingsDto(timezone = "Europe/Berlin"),
            trunks = emptyList(),
            extensions = listOf(
                ExtensionDto(1, "100", "Anna", "Anna", "100", "pw1", endpointType = "BOTH", codecs = "opus,alaw", ringTimeout = 20, voicemailEnabled = true, voicemailPin = "1234", voicemailEmail = "", voicemailAttach = false, dndEnabled = false, pickupGroup = "1", callGroup = "1", enabled = true, notes = ""),
                ExtensionDto(2, "101", "Ben", "Ben", "101", "pw2", endpointType = "SIP", codecs = "alaw", ringTimeout = 20, voicemailEnabled = false, voicemailPin = "", voicemailEmail = "", voicemailAttach = false, dndEnabled = false, pickupGroup = "1", callGroup = "1", enabled = true, notes = ""),
            ),
            inboundRoutes = listOf(
                InboundRouteDto(10, "VisualRoute", null, "", "", "VR ", 1, Destination(DestinationType.HANGUP), true, flow = flow),
            ),
            outboundRoutes = emptyList(),
            ringGroups = listOf(
                RingGroupDto(1, "600", "Sales", "RING_ALL", listOf(1), 30, "RG:", "jazz", "MOH", 1, 2, true, Destination(DestinationType.HANGUP), true),
            ),
            ivrs = emptyList(),
            timeGroups = listOf(TimeGroupDto(1, "Office", listOf(TimeRuleDto("08:00", "17:00", "mon-fri")))),
            holidays = listOf(HolidayDto(1, "Neujahr", "2026-01-01", true)),
            timeConditions = emptyList(),
            queues = listOf(QueueDto(1, "800", "Support", "ringall", "default", 15, 5, 120, 30, false, true, false, Destination(DestinationType.HANGUP), emptyList(), true)),
            conferences = listOf(ConferenceDto(1, "900", "Standup", "", "", false, false, 10, true)),
            audioFiles = listOf(
                AudioFileDto(1, "Greeting", "ANNOUNCEMENT", "default", "greet1", "g.wav", 4, 100, "2026-01-01T00:00:00Z"),
                AudioFileDto(2, "Fallback", "ANNOUNCEMENT", "default", "fall2", "f.wav", 3, 100, "2026-01-01T00:00:00Z"),
            ),
            mohClasses = listOf(MohClassDto(1, "default", "files"), MohClassDto(2, "jazz", "files")),
        )

        val compiled1 = AsteriskConfigCompiler.compile(snapshot)
        val compiled2 = AsteriskConfigCompiler.compile(snapshot)
        assertEquals(compiled1, compiled2)

        val dp = compiled1.first { it.name == "extensions_simplepbx.conf" }.content
        assertTrue(dp.contains("[inroute-10]"))
        assertTrue(dp.contains("Set(__FLOW_STEPS=0)"))
        assertTrue(dp.contains("Goto(flow-inroute-10,s,1)"))

        val flowSection = dp.substringAfter("[flow-inroute-10]").substringBefore("[flow-inroute-10-ivr-")
        assertTrue(flowSection.contains("Set(__XFER_FLAGS=t)"))
        assertTrue(flowSection.contains("Set(__TRANSFER_CONTEXT=from-internal-extensions)"))
        assertTrue(flowSection.contains("GotoIf($[\${FLOW_STEPS} > 40]?flow-abort)"))
        assertTrue(flowSection.contains("same => n(flow-abort),NoOp(Call flow step limit exceeded)"))
        assertTrue(flowSection.contains("Congestion(3)"))
        assertTrue(flowSection.contains("GotoIfTime(08:00-17:00,mon-fri,*,*,Europe/Berlin?"))
        assertTrue(flowSection.contains("GotoIfTime(*,*,1,jan,Europe/Berlin?"))
        assertTrue(flowSection.contains("Playback(custom/greet1)"))
        assertTrue(flowSection.contains("Playback(custom/fall2)"))
        assertTrue(flowSection.contains("Set(CF_DIAL_OPTS=tm(jazz))"))
        assertTrue(flowSection.contains("Set(CF_DIAL_OPTS=tm(default))"))
        assertTrue(flowSection.contains("VoiceMail(100@default,s)"))
        assertTrue(flowSection.contains("Goto(conf-1,s,1)"))
        assertTrue(flowSection.contains("Goto(outbound-routes,+491701234567,1)"))
        assertTrue(flowSection.contains("Queue(queue-1,t,,,120)"))
        assertTrue(flowSection.contains("Busy(5)"))
        assertTrue(flowSection.contains("RGMEM/flow-10-"))

        // Verify no duplicate labels inside [flow-inroute-10]
        val labels = Regex("""same => n\(([^)]+)\),""").findAll(flowSection).map { it.groupValues[1] }.toList()
        assertEquals(labels.size, labels.distinct().size, "Duplicate labels found in flow context: $labels")

        // Verify isolated IVR context jumps back into flow-inroute-10
        val ivrSection = dp.substringAfter("[flow-inroute-10-ivr-").substringBefore("\n[")
        assertTrue(ivrSection.contains("include => from-internal-extensions"))
        assertTrue(ivrSection.contains("Background(custom/greet1)"))
        assertTrue(ivrSection.contains("WaitExten(9)"))
        assertTrue(ivrSection.contains("exten => 1,1,NoOp(Flow IVR Option 1)"))
        assertTrue(ivrSection.contains("exten => *,1,NoOp(Flow IVR Option *)"))
        assertTrue(ivrSection.contains("exten => #,1,NoOp(Flow IVR Option #)"))
        assertTrue(ivrSection.contains("Goto(flow-inroute-10,s,n"))
    }

    @Test
    fun `compiles mobile and push optimizations with keepalives, AOR tuning, and multi-contact dialing`() {
        val pos = CallFlowPosition(0.0, 0.0)
        val snapshot = PbxSnapshot(
            settings = SystemSettingsDto(sipUdpEnabled = true, sipTcpEnabled = true, sipTlsEnabled = true),
            trunks = emptyList(),
            extensions = listOf(
                ExtensionDto(
                    id = 1, number = "100", name = "Desk", callerIdName = "Desk", callerIdNumber = "100",
                    password = "pw1", endpointType = "BOTH", codecs = "opus,g722,alaw,ulaw",
                    ringTimeout = 25, voicemailEnabled = false, voicemailPin = "",
                    voicemailEmail = "", voicemailAttach = false, dndEnabled = false,
                    pickupGroup = "1", callGroup = "1", enabled = true, notes = "",
                ),
                ExtensionDto(
                    id = 2, number = "101", name = "MobilePush", callerIdName = "MobilePush", callerIdNumber = "101",
                    password = "pw2", endpointType = "BOTH", codecs = "opus,g722,alaw,ulaw",
                    maxContacts = 7, mobilePushMode = true,
                    ringTimeout = 30, voicemailEnabled = false, voicemailPin = "",
                    voicemailEmail = "", voicemailAttach = false, dndEnabled = false,
                    pickupGroup = "1", callGroup = "1", enabled = true, notes = "",
                ),
            ),
            inboundRoutes = listOf(
                InboundRouteDto(
                    id = 1, name = "ExtFlow", trunkId = null, didPattern = "", cidFilter = "", cidPrefix = "",
                    priority = 1, destination = Destination(DestinationType.HANGUP), enabled = true,
                    flow = CallFlowDefinition(
                        version = 1,
                        nodes = listOf(
                            CallFlowNode("start", CallFlowNodeType.START, "Start", pos),
                            CallFlowNode("e1", CallFlowNodeType.EXTENSION, "Mob", pos, CallFlowNodeConfig(extensionId = 2, ringTimeout = 20)),
                        ),
                        edges = listOf(CallFlowEdge("edge1", "start", "next", "e1")),
                    ),
                ),
            ),
            outboundRoutes = emptyList(),
            ringGroups = listOf(
                RingGroupDto(
                    id = 1, number = "600", name = "All", strategy = "RING_ALL",
                    memberExtensionIds = listOf(1, 2), ringTimeout = 30, cidPrefix = "",
                    mohClass = "default", failoverDest = Destination(DestinationType.HANGUP), enabled = true,
                ),
                RingGroupDto(
                    id = 2, number = "601", name = "Hunt", strategy = "HUNT",
                    memberExtensionIds = listOf(1, 2), ringTimeout = 20, cidPrefix = "",
                    mohClass = "default", failoverDest = Destination(DestinationType.HANGUP), enabled = true,
                ),
            ),
            ivrs = emptyList(),
            timeGroups = emptyList(),
            holidays = emptyList(),
            timeConditions = emptyList(),
            queues = emptyList(),
            conferences = emptyList(),
            audioFiles = emptyList(),
            mohClasses = listOf(MohClassDto(1, "default", "files")),
        )

        val files = AsteriskConfigCompiler.compile(snapshot).associateBy { it.name }
        val pjsip = files.getValue("pjsip_simplepbx.conf").content

        val globalBlock = pjsip.substringAfter("[global]").substringBefore("\n[")
        assertTrue(globalBlock.contains("type=global"))
        assertTrue(globalBlock.contains("keep_alive_interval=30"))

        val tcpBlock = pjsip.substringAfter("[transport-tcp]").substringBefore("\n[")
        val tlsBlock = pjsip.substringAfter("[transport-tls]").substringBefore("\n[")
        listOf(tcpBlock, tlsBlock).forEach { block ->
            assertTrue(block.contains("tcp_keepalive_enable=yes"))
            assertTrue(block.contains("tcp_keepalive_idle_time=30"))
            assertTrue(block.contains("tcp_keepalive_interval_time=10"))
            assertTrue(block.contains("tcp_keepalive_probe_count=3"))
        }

        // Default extension AOR
        val aor100 = pjsip.substringAfter("[100]\ntype=aor").substringBefore("\n[")
        assertTrue(aor100.contains("max_contacts=5"))
        assertTrue(aor100.contains("remove_existing=yes"))
        assertTrue(aor100.contains("remove_unavailable=yes"))
        assertTrue(aor100.contains("minimum_expiration=60"))
        assertTrue(aor100.contains("default_expiration=600"))
        assertTrue(aor100.contains("maximum_expiration=3600"))
        assertTrue(aor100.contains("qualify_frequency=30"))
        assertTrue(aor100.contains("qualify_timeout=5.0"))

        // Mobile push extension SIP AOR
        val aor101 = pjsip.substringAfter("[101]\ntype=aor").substringBefore("\n[")
        assertTrue(aor101.contains("max_contacts=7"))
        assertTrue(aor101.contains("remove_existing=yes"))
        assertTrue(aor101.contains("remove_unavailable=yes"))
        assertTrue(aor101.contains("minimum_expiration=60"))
        assertTrue(aor101.contains("default_expiration=1800"))
        assertTrue(aor101.contains("maximum_expiration=7200"))
        assertTrue(aor101.contains("qualify_frequency=0"))
        assertFalse(aor101.contains("qualify_timeout"))

        // WebRTC AOR keeps active qualify polling
        val aor101Web = pjsip.substringAfter("[101-webrtc]\ntype=aor").substringBefore("\n[")
        assertTrue(aor101Web.contains("max_contacts=7"))
        assertTrue(aor101Web.contains("remove_unavailable=yes"))
        assertTrue(aor101Web.contains("qualify_frequency=30"))
        assertTrue(aor101Web.contains("qualify_timeout=5.0"))

        val dp = files.getValue("extensions_simplepbx.conf").content
        val resolver = dp.substringAfter("[sub-resolve-contacts]").substringBefore("\n[")
        assertTrue(resolver.contains("PJSIP_DIAL_CONTACTS(\${RC_EP})"))
        assertFalse(resolver.contains("\${IF("))

        val subDial = dp.substringAfter("[sub-dial-extension]").substringBefore("\n[")
        assertTrue(subDial.contains("Gosub(sub-resolve-contacts,s,1(100|100-webrtc))"))
        assertTrue(subDial.contains("Gosub(sub-resolve-contacts,s,1(101|101-webrtc))"))
        assertTrue(subDial.contains("Dial(\${RESOLVED_CONTACTS},30,\${DIALFLAGS})"))

        val rgAll = dp.substringAfter("[ringgroup-1]").substringBefore("[ringgroup-2]")
        assertTrue(rgAll.contains("Gosub(sub-resolve-contacts,s,1(100|100-webrtc|101|101-webrtc))"))
        assertTrue(rgAll.contains("Dial(\${RESOLVED_CONTACTS},30,\${RG_DIAL_OPTS})"))
        val rgAllLabels = Regex("""same => n\(([^)]+)\),""").findAll(rgAll).map { it.groupValues[1] }.toList()
        assertEquals(rgAllLabels.size, rgAllLabels.distinct().size, "Duplicate labels in ringgroup-1: $rgAllLabels")

        val rgHunt = dp.substringAfter("[ringgroup-2]").substringBefore("\n[")
        assertTrue(rgHunt.contains("Gosub(sub-resolve-contacts,s,1(100|100-webrtc))"))
        assertTrue(rgHunt.contains("Gosub(sub-resolve-contacts,s,1(101|101-webrtc))"))
        assertTrue(rgHunt.contains("Dial(\${RESOLVED_CONTACTS},10,\${RG_DIAL_OPTS})"))
        val rgHuntLabels = Regex("""same => n\(([^)]+)\),""").findAll(rgHunt).map { it.groupValues[1] }.toList()
        assertEquals(rgHuntLabels.size, rgHuntLabels.distinct().size, "Duplicate labels in ringgroup-2: $rgHuntLabels")

        val flowSection = dp.substringAfter("[flow-inroute-1]").substringBefore("\n[")
        assertTrue(flowSection.contains("Gosub(sub-resolve-contacts,s,1(101|101-webrtc))"))
        assertTrue(flowSection.contains("Dial(\${RESOLVED_CONTACTS},20,\${CF_DIAL_OPTS})"))
        val flowLabels = Regex("""same => n\(([^)]+)\),""").findAll(flowSection).map { it.groupValues[1] }.toList()
        assertEquals(flowLabels.size, flowLabels.distinct().size, "Duplicate labels in flow-inroute-1: $flowLabels")
    }
}
