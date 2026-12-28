package dev.simplepbx.asterisk

import dev.simplepbx.domain.AudioFileDto
import dev.simplepbx.domain.CallFlowNode
import dev.simplepbx.domain.CallFlowNodeConfig
import dev.simplepbx.domain.CallFlowNodeType
import dev.simplepbx.domain.CallFlowValidator
import dev.simplepbx.domain.ConferenceDto
import dev.simplepbx.domain.Destination
import dev.simplepbx.domain.DestinationType
import dev.simplepbx.domain.ExtensionDto
import dev.simplepbx.domain.GeneratedFileDto
import dev.simplepbx.domain.HolidayDto
import dev.simplepbx.domain.InboundRouteDto
import dev.simplepbx.domain.IvrMenuDto
import dev.simplepbx.domain.MohClassDto
import dev.simplepbx.domain.OutboundRouteDto
import dev.simplepbx.domain.QueueDto
import dev.simplepbx.domain.RingGroupDto
import dev.simplepbx.domain.SipTrunkDto
import dev.simplepbx.domain.SystemSettingsDto
import dev.simplepbx.domain.TimeConditionDto
import dev.simplepbx.domain.TimeGroupDto
import dev.simplepbx.security.AsteriskSanitizer
import java.time.LocalDate

data class PbxSnapshot(
    val settings: SystemSettingsDto,
    val trunks: List<SipTrunkDto>,
    val extensions: List<ExtensionDto>,
    val inboundRoutes: List<InboundRouteDto>,
    val outboundRoutes: List<OutboundRouteDto>,
    val ringGroups: List<RingGroupDto>,
    val ivrs: List<IvrMenuDto>,
    val timeGroups: List<TimeGroupDto>,
    val holidays: List<HolidayDto>,
    val timeConditions: List<TimeConditionDto>,
    val queues: List<QueueDto>,
    val conferences: List<ConferenceDto>,
    val audioFiles: List<AudioFileDto>,
    val mohClasses: List<MohClassDto>,
)

object AsteriskConfigCompiler {
    private const val MAX_FWD_DEPTH = 5
    private const val MAX_FLOW_STEPS = 40

    fun compile(snapshot: PbxSnapshot): List<GeneratedFileDto> {
        val lookup = SnapshotLookup(snapshot)
        return listOf(
            GeneratedFileDto("http_simplepbx.conf", compileHttp()),
            GeneratedFileDto("rtp_simplepbx.conf", compileRtp(snapshot.settings)),
            GeneratedFileDto("codecs_simplepbx.conf", compileCodecs()),
            GeneratedFileDto("res_parking_simplepbx.conf", compileParking()),
            GeneratedFileDto("musiconhold_simplepbx.conf", compileMoh(snapshot.mohClasses)),
            GeneratedFileDto("voicemail_simplepbx.conf", compileVoicemail(snapshot.extensions)),
            GeneratedFileDto("confbridge_simplepbx.conf", compileConfbridge(snapshot.conferences)),
            GeneratedFileDto("queues_simplepbx.conf", compileQueues(snapshot.queues, lookup)),
            GeneratedFileDto("pjsip_simplepbx.conf", compilePjsip(snapshot)),
            GeneratedFileDto("extensions_simplepbx.conf", compileDialplan(snapshot, lookup)),
        )
    }

    private class SnapshotLookup(snapshot: PbxSnapshot) {
        val extById = snapshot.extensions.associateBy { it.id }
        val extByNumber = snapshot.extensions.associateBy { it.number }
        val ringGroupById = snapshot.ringGroups.associateBy { it.id }
        val ivrById = snapshot.ivrs.associateBy { it.id }
        val queueById = snapshot.queues.associateBy { it.id }
        val confById = snapshot.conferences.associateBy { it.id }
        val timeGroupById = snapshot.timeGroups.associateBy { it.id }
        val timeCondById = snapshot.timeConditions.associateBy { it.id }
        val audioById = snapshot.audioFiles.associateBy { it.id }
        val trunkById = snapshot.trunks.associateBy { it.id }

        fun compileDestination(dest: Destination): String = when (dest.type) {
            DestinationType.EXTENSION -> {
                val ext = dest.id?.let { extById[it] } ?: dest.value?.let { extByNumber[it] }
                if (ext != null && ext.enabled) {
                    "Goto(from-internal-extensions,${ext.number},1)"
                } else {
                    "Hangup()"
                }
            }
            DestinationType.RING_GROUP -> {
                val rg = dest.id?.let { ringGroupById[it] }
                if (rg != null && rg.enabled) "Goto(ringgroup-${rg.id},s,1)" else "Hangup()"
            }
            DestinationType.IVR -> {
                val ivr = dest.id?.let { ivrById[it] }
                if (ivr != null && ivr.enabled) "Goto(ivr-${ivr.id},s,1)" else "Hangup()"
            }
            DestinationType.QUEUE -> {
                val q = dest.id?.let { queueById[it] }
                if (q != null && q.enabled) "Goto(queue-${q.id},s,1)" else "Hangup()"
            }
            DestinationType.VOICEMAIL -> {
                val ext = dest.id?.let { extById[it] }
                val mailbox = ext?.number ?: dest.value?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
                if (mailbox != null) "VoiceMail(${mailbox}@default,u)" else "Hangup()"
            }
            DestinationType.CONFERENCE -> {
                val conf = dest.id?.let { confById[it] }
                if (conf != null && conf.enabled) "Goto(conf-${conf.id},s,1)" else "Hangup()"
            }
            DestinationType.TIME_CONDITION -> {
                val tc = dest.id?.let { timeCondById[it] }
                if (tc != null) "Goto(timecond-${tc.id},s,1)" else "Hangup()"
            }
            DestinationType.ANNOUNCEMENT -> {
                val audio = dest.id?.let { audioById[it] }
                if (audio != null) "Goto(announcement-${audio.id},s,1)" else "Hangup()"
            }
            DestinationType.EXTERNAL -> {
                val number = dest.value?.let { runCatching { AsteriskSanitizer.validateExternalNumber(it) }.getOrNull() }
                if (number != null) "Goto(outbound-routes,${number},1)" else "Hangup()"
            }
            DestinationType.BUSY -> "Busy(5)"
            DestinationType.HANGUP -> "Hangup()"
        }
    }

    private fun compileHttp(): String = """
        ; Generated by SimplePBX - DO NOT EDIT MANUALLY
        [general]
        enabled=yes
        bindaddr=0.0.0.0
        bindport=8088
        tlsenable=yes
        tlsbindaddr=0.0.0.0:8089
        tlscertfile=/etc/asterisk/keys/asterisk.pem
        tlsprivatekey=/etc/asterisk/keys/asterisk.key
        
    """.trimIndent()

    private fun compileRtp(settings: SystemSettingsDto): String = buildString {
        appendLine("; Generated by SimplePBX - DO NOT EDIT MANUALLY")
        appendLine("[general]")
        appendLine("rtpstart=${settings.rtpStart}")
        appendLine("rtpend=${settings.rtpEnd}")
        appendLine("icesupport=yes")
        if (settings.stunServer.isNotBlank()) {
            appendLine("stunaddr=${settings.stunServer.trim()}")
        }
    }

    private fun compileCodecs(): String = """
        ; Generated by SimplePBX - DO NOT EDIT MANUALLY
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
        
    """.trimIndent()

    private fun compileParking(): String = """
        ; Generated by SimplePBX - DO NOT EDIT MANUALLY
        [default]
        parkext => 700
        parkpos => 701-709
        context => parkedcalls
        parkingtime => 90
        findslot => next
        
    """.trimIndent()

    /**
     * BUG-19: Emit mode=files and sort=alpha/random on separate lines for Asterisk musiconhold.conf.
     */
    private fun compileMoh(mohClasses: List<MohClassDto>): String = buildString {
        appendLine("; Generated by SimplePBX - DO NOT EDIT MANUALLY")
        appendLine("[default]")
        appendLine("mode=files")
        appendLine("directory=/var/lib/asterisk/moh")
        appendLine()
        mohClasses.sortedBy { it.name }.filter { it.name != "default" }.forEach { moh ->
            appendLine("[${moh.name}]")
            appendLine("mode=files")
            when (moh.mode) {
                "sort=alpha" -> appendLine("sort=alpha")
                "sort=random" -> appendLine("sort=random")
            }
            appendLine("directory=/var/lib/asterisk/moh/${moh.name}")
            appendLine()
        }
    }

    /**
     * BUG-20 & SEC-17: Aligned voicemail [general] settings and never fall back to extension number as PIN.
     */
    private fun compileVoicemail(extensions: List<ExtensionDto>): String = buildString {
        appendLine("; Generated by SimplePBX - DO NOT EDIT MANUALLY")
        appendLine("[general]")
        appendLine("format=wav16|wav")
        appendLine("attach=yes")
        appendLine("serveremail=simplepbx")
        appendLine("maxmsg=100")
        appendLine("maxsecs=180")
        appendLine("minsecs=3")
        appendLine("skipms=3000")
        appendLine("maxsilence=2")
        appendLine("silencethreshold=128")
        appendLine("maxlogins=3")
        appendLine()
        appendLine("[default]")
        extensions.sortedBy { it.number }.filter { it.enabled && it.voicemailEnabled && it.voicemailPin.isNotBlank() }.forEach { ext ->
            val safeName = AsteriskSanitizer.escapeDialplanString(ext.name)
            val attach = if (ext.voicemailAttach) "yes" else "no"
            appendLine("${ext.number} => ${ext.voicemailPin},$safeName,${ext.voicemailEmail},,attach=$attach|delete=no")
        }
    }

    private fun compileConfbridge(conferences: List<ConferenceDto>): String = buildString {
        appendLine("; Generated by SimplePBX - DO NOT EDIT MANUALLY")
        appendLine("[default_bridge]")
        appendLine("type=bridge")
        appendLine("internal_sample_rate=auto")
        appendLine("mixing_interval=20")
        appendLine("video_mode=follow_talker")
        appendLine()
        appendLine("[default_user]")
        appendLine("type=user")
        appendLine("jitterbuffer=yes")
        appendLine("denoise=yes")
        appendLine("music_on_hold_when_empty=yes")
        appendLine("announce_join_leave=no")
        appendLine("dsp_drop_silence=yes")
        appendLine("talk_detection_events=yes")
        appendLine()
        appendLine("[admin_user]")
        appendLine("type=user")
        appendLine("admin=yes")
        appendLine("marked=yes")
        appendLine("jitterbuffer=yes")
        appendLine("denoise=yes")
        appendLine("music_on_hold_when_empty=yes")
        appendLine("announce_join_leave=no")
        appendLine("dsp_drop_silence=yes")
        appendLine("talk_detection_events=yes")
        appendLine()
        conferences.sortedBy { it.number }.filter { it.enabled }.forEach { conf ->
            appendLine("[conf-${conf.id}-bridge]")
            appendLine("type=bridge")
            appendLine("internal_sample_rate=auto")
            appendLine("mixing_interval=20")
            appendLine("max_members=${conf.maxMembers}")
            appendLine()
            appendLine("[conf-${conf.id}-user]")
            appendLine("type=user")
            appendLine("jitterbuffer=yes")
            appendLine("denoise=yes")
            appendLine("music_on_hold_when_empty=yes")
            appendLine("announce_join_leave=no")
            appendLine("dsp_drop_silence=yes")
            appendLine("talk_detection_events=yes")
            if (conf.startMuted) appendLine("start_muted=yes")
            if (conf.waitForAdmin) appendLine("wait_marked=yes")
            appendLine()
            appendLine("[conf-${conf.id}-admin]")
            appendLine("type=user")
            appendLine("admin=yes")
            appendLine("marked=yes")
            appendLine("end_marked=no")
            appendLine("jitterbuffer=yes")
            appendLine("denoise=yes")
            appendLine("music_on_hold_when_empty=yes")
            appendLine("announce_join_leave=no")
            appendLine("dsp_drop_silence=yes")
            appendLine("talk_detection_events=yes")
            appendLine()
        }
    }

    private fun compileQueues(queues: List<QueueDto>, lookup: SnapshotLookup): String = buildString {
        appendLine("; Generated by SimplePBX - DO NOT EDIT MANUALLY")
        queues.sortedBy { it.number }.filter { it.enabled }.forEach { q ->
            appendLine("[queue-${q.id}]")
            appendLine("strategy=${q.strategy}")
            appendLine("musicclass=${q.mohClass}")
            appendLine("timeout=${q.memberTimeout}")
            appendLine("retry=5")
            appendLine("wrapuptime=${q.wrapupTime}")
            appendLine("maxlen=0")
            appendLine("autofill=yes")
            appendLine("announce-frequency=${q.announceFrequency}")
            appendLine("announce-position=${if (q.announcePosition) "yes" else "no"}")
            appendLine("joinempty=${if (q.joinEmpty) "yes" else "no"}")
            appendLine("leavewhenempty=${if (q.leaveWhenEmpty) "yes" else "no"}")
            appendLine("setinterfacevar=yes")
            q.members.sortedWith(compareBy({ it.penalty }, { it.extensionId })).forEach { member ->
                val ext = lookup.extById[member.extensionId] ?: return@forEach
                if (!ext.enabled) return@forEach
                val safeName = AsteriskSanitizer.escapeDialplanString(ext.name)
                appendLine("member => Local/${ext.number}@from-internal-extensions/n,${member.penalty},$safeName,hint:${ext.number}@simplepbx-hints")
            }
            appendLine()
        }
    }

    private fun compilePjsip(snapshot: PbxSnapshot): String = buildString {
        val settings = snapshot.settings
        val localNets = settings.localNets.split(",").map { it.trim() }.filter { it.isNotEmpty() }

        appendLine("; Generated by SimplePBX - DO NOT EDIT MANUALLY")
        appendLine()
        appendLine("[global]")
        appendLine("type=global")
        appendLine("keep_alive_interval=30")
        appendLine()
        if (settings.sipUdpEnabled) {
            appendLine("[transport-udp]")
            appendLine("type=transport")
            appendLine("protocol=udp")
            appendLine("bind=0.0.0.0:${settings.sipUdpPort}")
            localNets.forEach { appendLine("local_net=$it") }
            if (settings.externalIp.isNotBlank()) {
                appendLine("external_media_address=${settings.externalIp}")
                appendLine("external_signaling_address=${settings.externalIp}")
            }
            appendLine()
        }

        if (settings.sipTcpEnabled) {
            appendLine("[transport-tcp]")
            appendLine("type=transport")
            appendLine("protocol=tcp")
            appendLine("bind=0.0.0.0:${settings.sipTcpPort}")
            appendLine("tcp_keepalive_enable=yes")
            appendLine("tcp_keepalive_idle_time=30")
            appendLine("tcp_keepalive_interval_time=10")
            appendLine("tcp_keepalive_probe_count=3")
            localNets.forEach { appendLine("local_net=$it") }
            if (settings.externalIp.isNotBlank()) {
                appendLine("external_media_address=${settings.externalIp}")
                appendLine("external_signaling_address=${settings.externalIp}")
            }
            appendLine()
        }

        // SEC-04 & BUG-07 & REM-01: Dedicated TLS transport with server cert verification
        if (settings.sipTlsEnabled) {
            appendLine("[transport-tls]")
            appendLine("type=transport")
            appendLine("protocol=tls")
            appendLine("bind=0.0.0.0:${settings.sipTlsPort}")
            appendLine("cert_file=/etc/asterisk/keys/asterisk.pem")
            appendLine("priv_key_file=/etc/asterisk/keys/asterisk.key")
            appendLine("ca_list_file=/etc/ssl/certs/ca-certificates.crt")
            appendLine("verify_server=yes")
            appendLine("method=tlsv1_2")
            appendLine("allow_reload=yes")
            appendLine("tcp_keepalive_enable=yes")
            appendLine("tcp_keepalive_idle_time=30")
            appendLine("tcp_keepalive_interval_time=10")
            appendLine("tcp_keepalive_probe_count=3")
            localNets.forEach { appendLine("local_net=$it") }
            if (settings.externalIp.isNotBlank()) {
                appendLine("external_media_address=${settings.externalIp}")
                appendLine("external_signaling_address=${settings.externalIp}")
            }
            appendLine()
        }

        appendLine("[transport-ws]")
        appendLine("type=transport")
        appendLine("protocol=ws")
        appendLine("bind=0.0.0.0")
        appendLine()

        appendLine("[transport-wss]")
        appendLine("type=transport")
        appendLine("protocol=wss")
        appendLine("bind=0.0.0.0")
        appendLine()

        // SIP Trunks
        snapshot.trunks.sortedBy { it.id }.filter { it.enabled }.forEach { trunk ->
            val transportName = trunk.transport.lowercase()
            val transport = when (transportName) {
                "tcp" -> "transport-tcp"
                "tls" -> "transport-tls"
                else -> "transport-udp"
            }
            val uriHost = AsteriskSanitizer.formatSipUriHost(trunk.host)
            val effectiveDomain = trunk.fromDomain.ifBlank { trunk.host }
            val uriDomain = AsteriskSanitizer.formatSipUriHost(effectiveDomain)
            val authUser = trunk.authUsername.ifBlank { trunk.username }
            val proxyUri = trunk.outboundProxy.takeIf { it.isNotBlank() }?.let { raw ->
                val trimmed = raw.trim()
                val withoutScheme = trimmed.removePrefix("sip:").removePrefix("sips:")
                val uriPart = withoutScheme.substringBefore(';').substringBefore("\\;")
                val hasExplicitPort = if (uriPart.startsWith("[")) {
                    val closeIdx = uriPart.indexOf(']')
                    closeIdx > 0 && uriPart.substring(closeIdx + 1).startsWith(":")
                } else {
                    uriPart.count { it == ':' } == 1
                }
                val formatted = if (hasExplicitPort || trunk.port == 5060) {
                    AsteriskSanitizer.formatSipUriHost(uriPart)
                } else {
                    "${AsteriskSanitizer.formatSipUriHost(uriPart)}:${trunk.port}"
                }
                val base = "sip:$formatted"
                val withLr = if (trimmed.contains("\\;lr") || trimmed.contains(";lr")) "$base\\;lr" else "$base\\;lr"
                if (transportName != "udp") {
                    "$withLr\\;transport=$transportName"
                } else {
                    withLr
                }
            }
            val aorName = "trunk-${trunk.id}-aor"
            val authName = "trunk-${trunk.id}-auth"

            appendLine("; --- Trunk ${trunk.id}: ${AsteriskSanitizer.escapeDialplanString(trunk.name)} ---")
            if (trunk.authMode == "REGISTRATION") {
                appendLine("[trunk-${trunk.id}-reg]")
                appendLine("type=registration")
                appendLine("transport=$transport")
                appendLine("outbound_auth=$authName")
                appendLine("server_uri=sip:$uriHost:${trunk.port}")
                appendLine("client_uri=sip:${trunk.username}@$uriDomain")
                appendLine("contact_user=${trunk.contactUser.ifBlank { trunk.username }}")
                appendLine("line=yes")
                appendLine("endpoint=trunk-${trunk.id}")
                appendLine("expiration=300")
                appendLine("max_random_initial_delay=0")
                appendLine("retry_interval=60")
                appendLine("forbidden_retry_interval=600")
                if (proxyUri != null) appendLine("outbound_proxy=$proxyUri")
                appendLine()

                appendLine("[$authName]")
                appendLine("type=auth")
                appendLine("auth_type=userpass")
                appendLine("username=$authUser")
                appendLine("password=${trunk.password}")
                appendLine()
            }

            appendLine("[$aorName]")
            appendLine("type=aor")
            appendLine("contact=sip:$uriHost:${trunk.port}")
            if (proxyUri != null) appendLine("outbound_proxy=$proxyUri")
            appendLine("qualify_frequency=${trunk.qualifyFrequency}")
            appendLine()

            appendLine("[trunk-${trunk.id}]")
            appendLine("type=endpoint")
            appendLine("transport=$transport")
            appendLine("context=from-trunk-${trunk.id}")
            appendLine("aors=$aorName")
            if (trunk.authMode == "REGISTRATION") {
                appendLine("outbound_auth=$authName")
                if (trunk.fromUser.isNotBlank()) appendLine("from_user=${trunk.fromUser}")
                else if (trunk.username.isNotBlank()) appendLine("from_user=${trunk.username}")
            } else if (trunk.fromUser.isNotBlank()) {
                appendLine("from_user=${trunk.fromUser}")
            }
            if (effectiveDomain.isNotBlank()) appendLine("from_domain=$effectiveDomain")
            if (proxyUri != null) appendLine("outbound_proxy=$proxyUri")
            appendLine("disallow=all")
            trunk.codecs.split(",").map { it.trim() }.filter { it.isNotEmpty() }.forEach {
                appendLine("allow=$it")
            }
            appendLine("dtmf_mode=${trunk.dtmfMode}")
            if (trunk.mediaEncryption.equals("sdes", ignoreCase = true)) {
                appendLine("media_encryption=sdes")
            }
            appendLine("rtp_symmetric=yes")
            appendLine("force_rport=yes")
            appendLine("rewrite_contact=yes")
            appendLine("direct_media=no")
            appendLine("send_pai=${if (trunk.sendPai) "yes" else "no"}")
            appendLine("trust_id_inbound=${if (trunk.trustIdInbound) "yes" else "no"}")
            appendLine()

            val matchList = trunk.matchHosts.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                .ifEmpty { if (trunk.authMode == "IP_AUTH") listOf(trunk.host) else emptyList() }
            if (matchList.isNotEmpty()) {
                appendLine("[trunk-${trunk.id}-identify]")
                appendLine("type=identify")
                appendLine("endpoint=trunk-${trunk.id}")
                matchList.forEach { appendLine("match=$it") }
                appendLine()
            }
        }

        // Extensions — P0: AOR object ID matches REGISTER To: URI user directly (NO -aor suffix!)
        snapshot.extensions.sortedBy { it.number }.filter { it.enabled }.forEach { ext ->
            val cidName = AsteriskSanitizer.escapeDialplanString(ext.callerIdName.ifBlank { ext.name })
            val cidNum = ext.callerIdNumber.ifBlank { ext.number }
            val codecs = ext.codecs.split(",").map { it.trim() }.filter { it.isNotEmpty() }

            if (ext.endpointType == "SIP" || ext.endpointType == "BOTH") {
                val epName = ext.number
                appendLine("; --- Extension ${ext.number} (SIP) ---")
                appendLine("[$epName]")
                appendLine("type=aor")
                appendLine("max_contacts=${ext.maxContacts}")
                appendLine("remove_existing=yes")
                appendLine("remove_unavailable=yes")
                appendLine("minimum_expiration=60")
                if (ext.mobilePushMode) {
                    appendLine("default_expiration=1800")
                    appendLine("maximum_expiration=7200")
                    appendLine("qualify_frequency=0")
                } else {
                    appendLine("default_expiration=600")
                    appendLine("maximum_expiration=3600")
                    appendLine("qualify_frequency=30")
                    appendLine("qualify_timeout=5.0")
                }
                appendLine()

                appendLine("[$epName-auth]")
                appendLine("type=auth")
                appendLine("auth_type=userpass")
                appendLine("username=$epName")
                appendLine("password=${ext.password}")
                appendLine()

                appendLine("[$epName]")
                appendLine("type=endpoint")
                appendLine("context=from-internal")
                appendLine("aors=$epName")
                appendLine("auth=$epName-auth")
                appendLine("callerid=$cidName <$cidNum>")
                appendLine("set_var=SIMPLEPBX_EXT=${ext.number}")
                appendLine("disallow=all")
                codecs.forEach { appendLine("allow=$it") }
                appendLine("dtmf_mode=auto")
                if (ext.mediaEncryption.equals("sdes", ignoreCase = true)) {
                    appendLine("media_encryption=sdes")
                }
                appendLine("rtp_symmetric=yes")
                appendLine("force_rport=yes")
                appendLine("rewrite_contact=yes")
                appendLine("direct_media=no")
                appendLine("subscribe_context=simplepbx-hints")
                if (ext.callGroup.isNotBlank()) appendLine("call_group=${ext.callGroup}")
                if (ext.pickupGroup.isNotBlank()) appendLine("pickup_group=${ext.pickupGroup}")
                if (ext.voicemailEnabled && ext.voicemailPin.isNotBlank()) appendLine("mailboxes=${ext.number}@default")
                appendLine()
            }

            if (ext.endpointType == "WEBRTC" || ext.endpointType == "BOTH") {
                val epName = if (ext.endpointType == "BOTH") "${ext.number}-webrtc" else ext.number
                val authName = "$epName-auth"
                val webrtcCodecs = (listOf("opus") + codecs).distinct()

                appendLine("; --- Extension ${ext.number} (WebRTC: $epName) ---")
                appendLine("[$epName]")
                appendLine("type=aor")
                appendLine("max_contacts=${ext.maxContacts}")
                appendLine("remove_existing=yes")
                appendLine("remove_unavailable=yes")
                appendLine("minimum_expiration=60")
                appendLine("default_expiration=600")
                appendLine("maximum_expiration=3600")
                appendLine("qualify_frequency=30")
                appendLine("qualify_timeout=5.0")
                appendLine()

                appendLine("[$authName]")
                appendLine("type=auth")
                appendLine("auth_type=userpass")
                appendLine("username=$epName")
                appendLine("password=${ext.password}")
                appendLine()

                appendLine("[$epName]")
                appendLine("type=endpoint")
                appendLine("context=from-internal")
                appendLine("aors=$epName")
                appendLine("auth=$authName")
                appendLine("callerid=$cidName <$cidNum>")
                appendLine("set_var=SIMPLEPBX_EXT=${ext.number}")
                appendLine("webrtc=yes")
                appendLine("use_avpf=yes")
                appendLine("media_encryption=dtls")
                appendLine("dtls_verify=fingerprint")
                appendLine("dtls_setup=actpass")
                appendLine("dtls_auto_generate_cert=yes")
                appendLine("ice_support=yes")
                appendLine("rtcp_mux=yes")
                appendLine("disallow=all")
                webrtcCodecs.forEach { appendLine("allow=$it") }
                appendLine("dtmf_mode=auto")
                appendLine("rtp_symmetric=yes")
                appendLine("force_rport=yes")
                appendLine("rewrite_contact=yes")
                appendLine("direct_media=no")
                appendLine("subscribe_context=simplepbx-hints")
                if (ext.callGroup.isNotBlank()) appendLine("call_group=${ext.callGroup}")
                if (ext.pickupGroup.isNotBlank()) appendLine("pickup_group=${ext.pickupGroup}")
                if (ext.voicemailEnabled && ext.voicemailPin.isNotBlank()) appendLine("mailboxes=${ext.number}@default")
                appendLine()
            }
        }
    }

    private fun compileDialplan(snapshot: PbxSnapshot, lookup: SnapshotLookup): String = buildString {
        val extExpr = "\${IF($[\"\${SIMPLEPBX_EXT}\"!=\"\"]?\${SIMPLEPBX_EXT}:\${CALLERID(num)})}"
        appendLine("; Generated by SimplePBX - DO NOT EDIT MANUALLY")
        appendLine()

        // Hints for BLF / queues
        appendLine("[simplepbx-hints]")
        snapshot.extensions.sortedBy { it.number }.filter { it.enabled }.forEach { ext ->
            val hint = if (ext.endpointType == "BOTH") {
                "PJSIP/${ext.number}&PJSIP/${ext.number}-webrtc"
            } else {
                "PJSIP/${ext.number}"
            }
            appendLine("exten => ${ext.number},hint,$hint")
        }
        appendLine()

        // Internal extensions context (also included by IVR direct-dial; respects __XFER_FLAGS set by caller!)
        appendLine("[from-internal-extensions]")
        snapshot.extensions.sortedBy { it.number }.filter { it.enabled }.forEach { ext ->
            appendLine("exten => ${ext.number},1,NoOp(Call extension ${ext.number})")
            appendLine(" same => n,Gosub(sub-dial-extension,s,1(${ext.number},\${IF($[\"\${XFER_FLAGS}\"!=\"\"]?\${XFER_FLAGS}:tT)}))")
            appendLine(" same => n,Hangup()")
        }
        appendLine()

        // Main internal context
        appendLine("[from-internal]")
        appendLine("include => simplepbx-hints")
        appendLine("include => parkedcalls")
        appendLine("; Feature codes (use SIMPLEPBX_EXT set on PJSIP endpoint to prevent CallerID spoofing)")
        appendLine("exten => *43,1,NoOp(Echo test)")
        appendLine(" same => n,Answer()")
        appendLine(" same => n,Echo()")
        appendLine(" same => n,Hangup()")
        appendLine("exten => *97,1,NoOp(My Voicemail)")
        appendLine(" same => n,Answer()")
        appendLine(" same => n,VoiceMailMain($extExpr@default)")
        appendLine(" same => n,Hangup()")
        appendLine("exten => *98,1,NoOp(Voicemail Login)")
        appendLine(" same => n,Answer()")
        appendLine(" same => n,VoiceMailMain(@default)")
        appendLine(" same => n,Hangup()")
        appendLine("exten => *8,1,NoOp(Group Call Pickup)")
        appendLine(" same => n,Pickup()")
        appendLine(" same => n,Hangup()")
        appendLine("exten => _**.,1,NoOp(Directed Call Pickup \${FILTER(0-9,\${EXTEN:2})})")
        appendLine(" same => n,Pickup(\${FILTER(0-9,\${EXTEN:2})}@PICKUPMARK)")
        appendLine(" same => n,Hangup()")
        appendLine("exten => *78,1,NoOp(DND On)")
        appendLine(" same => n,Set(DB(DND/$extExpr)=1)")
        appendLine(" same => n,Answer()")
        appendLine(" same => n,Wait(0.5)")
        appendLine(" same => n,Hangup()")
        appendLine("exten => *79,1,NoOp(DND Off)")
        appendLine(" same => n,Set(DUMMY=\${DB_DELETE(DND/$extExpr)})")
        appendLine(" same => n,Answer()")
        appendLine(" same => n,Wait(0.5)")
        appendLine(" same => n,Hangup()")
        appendLine("exten => _*72[0-9+].,1,NoOp(Call Forward Unconditional On)")
        appendLine(" same => n,Set(CFU_TARGET=\${FILTER(0-9+,\${EXTEN:3})})")
        appendLine(" same => n,GotoIf($[\"\${CFU_TARGET}\"=\"\"]?hang)")
        appendLine(" same => n,Set(DB(CFU/$extExpr)=\${CFU_TARGET})")
        appendLine(" same => n,Answer()")
        appendLine(" same => n,Wait(0.5)")
        appendLine(" same => n(hang),Hangup()")
        appendLine("exten => *73,1,NoOp(Call Forward Unconditional Off)")
        appendLine(" same => n,Set(DUMMY=\${DB_DELETE(CFU/$extExpr)})")
        appendLine(" same => n,Answer()")
        appendLine(" same => n,Wait(0.5)")
        appendLine(" same => n,Hangup()")
        appendLine("include => from-internal-extensions")
        snapshot.ringGroups.sortedBy { it.number }.filter { it.enabled }.forEach { rg ->
            appendLine("exten => ${rg.number},1,Goto(ringgroup-${rg.id},s,1)")
        }
        snapshot.ivrs.sortedBy { it.id }.filter { it.enabled && !it.number.isNullOrBlank() }.forEach { ivr ->
            appendLine("exten => ${ivr.number},1,Goto(ivr-${ivr.id},s,1)")
        }
        snapshot.queues.sortedBy { it.number }.filter { it.enabled }.forEach { q ->
            appendLine("exten => ${q.number},1,Goto(queue-${q.id},s,1)")
        }
        snapshot.conferences.sortedBy { it.number }.filter { it.enabled }.forEach { conf ->
            appendLine("exten => ${conf.number},1,Goto(conf-${conf.id},s,1)")
        }
        appendLine("include => outbound-routes")
        appendLine()

        // Reusable multi-contact resolver for PJSIP AORs (mobile/push-safe: avoids ${IF(...?:...)} colon bug with SIP URIs)
        appendLine("[sub-resolve-contacts]")
        appendLine("exten => s,1,Set(RESOLVED_CONTACTS=)")
        appendLine(" same => n,Set(RC_IDX=1)")
        appendLine(" same => n(loop),Set(RC_EP=\${CUT(ARG1,|,\${RC_IDX})})")
        appendLine(" same => n,GotoIf($[\"\${RC_EP}\"=\"\"]?done)")
        appendLine(" same => n,Set(RC_C=\${PJSIP_DIAL_CONTACTS(\${RC_EP})})")
        appendLine(" same => n,GotoIf($[\"\${RC_C}\"=\"\"]?next)")
        appendLine(" same => n,GotoIf($[\"\${RESOLVED_CONTACTS}\"=\"\"]?first)")
        appendLine(" same => n,Set(RESOLVED_CONTACTS=\${RESOLVED_CONTACTS}&\${RC_C})")
        appendLine(" same => n,Goto(next)")
        appendLine(" same => n(first),Set(RESOLVED_CONTACTS=\${RC_C})")
        appendLine(" same => n(next),Set(RC_IDX=\$[\${RC_IDX} + 1])")
        appendLine(" same => n,Goto(loop)")
        appendLine(" same => n(done),Return()")
        appendLine()

        // Subroutine for dialing an extension (BUG-06 PICKUPMARK, BUG-22 FWD_DEPTH, SEC-07 XFER_FLAGS)
        appendLine("[sub-dial-extension]")
        appendLine("exten => s,1,NoOp(Dialing extension \${ARG1})")
        appendLine(" same => n,Set(JITTERBUFFER(adaptive)=default)")
        appendLine(" same => n,Set(__FWD_DEPTH=\$[\${IF($[\"\${FWD_DEPTH}\"=\"\"]?0:\${FWD_DEPTH})} + 1])")
        appendLine(" same => n,GotoIf($[\${FWD_DEPTH} > $MAX_FWD_DEPTH]?loop-abort,1)")
        appendLine(" same => n,Set(CDR(userfield)=\${IF($[\"\${CDR(userfield)}\"=\"\"]?INTERNAL:\${CDR(userfield)})})")
        appendLine(" same => n,Set(DIALFLAGS=\${IF($[\"\${ARG2}\"!=\"\"]?\${ARG2}:\${IF($[\"\${XFER_FLAGS}\"!=\"\"]?\${XFER_FLAGS}:t)})})")
        appendLine(" same => n,Set(_PICKUPMARK=\${ARG1})")
        appendLine(" same => n,GotoIf(\${DB_EXISTS(DND/\${ARG1})}?ext-\${ARG1}-dnd,1)")
        appendLine(" same => n,GotoIf(\${DB_EXISTS(CFU/\${ARG1})}?cfu-dynamic,1)")
        appendLine(" same => n,Goto(ext-\${ARG1},1)")
        appendLine("exten => loop-abort,1,NoOp(Forwarding loop detected, aborting)")
        appendLine(" same => n,Congestion(3)")
        appendLine(" same => n,Hangup()")
        appendLine("exten => cfu-dynamic,1,Set(CFU_DST=\${FILTER(0-9+,\${DB(CFU/\${ARG1})})})")
        appendLine(" same => n,GotoIf($[\"\${CFU_DST}\"=\"\"]?loop-abort,1)")
        appendLine(" same => n,Goto(from-internal,\${CFU_DST},1)")
        snapshot.extensions.sortedBy { it.number }.filter { it.enabled }.forEach { ext ->
            val endpointList = if (ext.endpointType == "BOTH") {
                "${ext.number}|${ext.number}-webrtc"
            } else {
                ext.number
            }
            val vmEnabled = ext.voicemailEnabled && ext.voicemailPin.isNotBlank()
            val busyAction = ext.cfBusy?.let { lookup.compileDestination(it) }
                ?: if (vmEnabled) "VoiceMail(${ext.number}@default,b)" else "Busy(5)"
            val noAnswerAction = ext.cfNoAnswer?.let { lookup.compileDestination(it) }
                ?: if (vmEnabled) "VoiceMail(${ext.number}@default,u)" else "Hangup()"
            val dndAction = ext.cfBusy?.let { lookup.compileDestination(it) }
                ?: if (vmEnabled) "VoiceMail(${ext.number}@default,b)" else "Busy(5)"

            appendLine("exten => ext-${ext.number}-dnd,1,GotoIf($[\"\${NO_VM}\"=\"1\"]?ext-${ext.number}-ret,1)")
            appendLine(" same => n,$dndAction")
            appendLine(" same => n,Return()")
            appendLine("exten => ext-${ext.number}-ret,1,Return()")
            appendLine("exten => ext-${ext.number},1,NoOp(Extension ${ext.number})")
            if (ext.dndEnabled) {
                appendLine(" same => n,Goto(ext-${ext.number}-dnd,1)")
            } else if (ext.cfUnconditional != null) {
                appendLine(" same => n,${lookup.compileDestination(ext.cfUnconditional)}")
                appendLine(" same => n,Return()")
            } else {
                appendLine(" same => n,Gosub(sub-resolve-contacts,s,1($endpointList))")
                appendLine(" same => n,GotoIf($[\"\${RESOLVED_CONTACTS}\"=\"\"]?ext-${ext.number}-nc)")
                appendLine(" same => n,Dial(\${RESOLVED_CONTACTS},${ext.ringTimeout},\${DIALFLAGS})")
                appendLine(" same => n,Goto(ext-${ext.number}-after)")
                appendLine(" same => n(ext-${ext.number}-nc),Set(DIALSTATUS=CHANUNAVAIL)")
                appendLine(" same => n(ext-${ext.number}-after),GotoIf($[\"\${NO_VM}\"=\"1\"]?ext-${ext.number}-ret,1)")
                appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"BUSY\"]?ext-${ext.number}-busy,1)")
                appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"NOANSWER\" | \"\${DIALSTATUS}\"=\"CHANUNAVAIL\" | \"\${DIALSTATUS}\"=\"CONGESTION\"]?ext-${ext.number}-noans,1)")
                appendLine(" same => n,Return()")
                appendLine("exten => ext-${ext.number}-busy,1,$busyAction")
                appendLine(" same => n,Return()")
                appendLine("exten => ext-${ext.number}-noans,1,$noAnswerAction")
                appendLine(" same => n,Return()")
            }
        }
        appendLine()

        // Inbound trunk contexts (SEC-07: restrict transfer to callee only, BUG-37: _[0-9+*#]!)
        snapshot.trunks.sortedBy { it.id }.filter { it.enabled }.forEach { trunk ->
            val safeTrunkName = AsteriskSanitizer.escapeDialplanString(trunk.name)
            appendLine("[from-trunk-${trunk.id}]")
            appendLine("exten => _[0-9+*#]!,1,NoOp(Inbound trunk $safeTrunkName DID \${EXTEN})")
            appendLine(" same => n,Set(JITTERBUFFER(adaptive)=default)")
            appendLine(" same => n,Set(__INBOUND_DID=\${FILTER(0-9+*#,\${EXTEN})})")
            appendLine(" same => n,Set(__XFER_FLAGS=t)")
            appendLine(" same => n,Set(__TRANSFER_CONTEXT=from-internal-extensions)")
            appendLine(" same => n,Set(CDR(userfield)=INBOUND:$safeTrunkName)")
            appendLine(" same => n,Goto(from-trunk-${trunk.id}-router,s,1)")
            appendLine("exten => s,1,NoOp(Inbound trunk $safeTrunkName DID s)")
            appendLine(" same => n,Set(JITTERBUFFER(adaptive)=default)")
            appendLine(" same => n,Set(__INBOUND_DID=s)")
            appendLine(" same => n,Set(__XFER_FLAGS=t)")
            appendLine(" same => n,Set(__TRANSFER_CONTEXT=from-internal-extensions)")
            appendLine(" same => n,Set(CDR(userfield)=INBOUND:$safeTrunkName)")
            appendLine(" same => n,Goto(from-trunk-${trunk.id}-router,s,1)")
            appendLine()

            val routes = snapshot.inboundRoutes
                .filter { it.enabled && (it.trunkId == null || it.trunkId == trunk.id) }
                .sortedWith(compareBy({ it.priority }, { it.id }))
            appendLine("[from-trunk-${trunk.id}-router]")
            appendLine("exten => s,1,NoOp(Evaluating inbound routes for trunk $safeTrunkName)")
            appendLine(" same => n,Set(SAFE_CID=\${FILTER(0-9+*#,\${CALLERID(num)})})")
            routes.forEach { route ->
                val didCond = when {
                    route.didPattern.isBlank() || route.didPattern == "s" -> "1=1"
                    !route.didPattern.startsWith("_") && route.didPattern.none { it in charArrayOf('X', 'Z', 'N', '.', '!', '[') } ->
                        "\"\${INBOUND_DID}\"=\"${route.didPattern}\""
                    else -> {
                        val regex = AsteriskSanitizer.patternToAnchoredRegex(route.didPattern)
                        "(\"\${INBOUND_DID}\"!=\"\" & \${REGEX(\"$regex\" \${INBOUND_DID})}=1)"
                    }
                }
                val cidCond = when {
                    route.cidFilter.isBlank() -> null
                    !route.cidFilter.startsWith("_") && route.cidFilter.none { it in charArrayOf('X', 'Z', 'N', '.', '!', '[') } ->
                        "\"\${SAFE_CID}\"=\"${route.cidFilter}\""
                    else -> {
                        val regex = AsteriskSanitizer.patternToAnchoredRegex(route.cidFilter)
                        "(\"\${SAFE_CID}\"!=\"\" & \${REGEX(\"$regex\" \${SAFE_CID})}=1)"
                    }
                }
                val cond = if (cidCond != null) "$didCond & $cidCond" else didCond
                appendLine(" same => n,GotoIf($[$cond]?inroute-${route.id},s,1)")
            }
            appendLine(" same => n,Hangup()")
            appendLine()
        }

        snapshot.inboundRoutes.sortedBy { it.id }.filter { it.enabled }.forEach { route ->
            val safeName = AsteriskSanitizer.escapeDialplanString(route.name)
            appendLine("[inroute-${route.id}]")
            appendLine("exten => s,1,NoOp(Inbound Route: $safeName)")
            if (route.cidPrefix.isNotBlank()) {
                val safePrefix = AsteriskSanitizer.escapeDialplanString(route.cidPrefix)
                appendLine(" same => n,Set(CALLERID(name)=$safePrefix\${CALLERID(name)})")
            }
            if (route.flow != null) {
                appendLine(" same => n,Set(__FLOW_STEPS=0)")
                appendLine(" same => n,Goto(flow-inroute-${route.id},s,1)")
            } else {
                appendLine(" same => n,${lookup.compileDestination(route.destination)}")
            }
            appendLine(" same => n,Hangup()")
            appendLine()
            if (route.flow != null) {
                appendCallFlow(route, snapshot, lookup)
            }
        }

        // Outbound routes using ordered include contexts for deterministic priority
        val enabledOutbound = snapshot.outboundRoutes
            .filter { it.enabled && it.trunkIds.isNotEmpty() }
            .sortedWith(compareBy({ it.priority }, { it.id }))
        appendLine("[outbound-routes]")
        enabledOutbound.forEach { route ->
            appendLine("include => outbound-route-${route.id}")
        }
        appendLine()

        enabledOutbound.forEach { route ->
            val safeName = AsteriskSanitizer.escapeDialplanString(route.name)
            val validTrunks = route.trunkIds.mapNotNull { lookup.trunkById[it] }.filter { it.enabled }
            val normalizedPattern = AsteriskSanitizer.normalizeDialPattern(route.dialPattern)
            appendLine("[outbound-route-${route.id}]")
            appendLine("exten => $normalizedPattern,1,NoOp(Outbound Route: $safeName)")
            if (validTrunks.isEmpty()) {
                appendLine(" same => n,Congestion(5)")
                appendLine(" same => n,Hangup()")
            } else {
                // SEC-07: Sanitize EXTEN strictly before constructing OUTNUM / Dial
                appendLine(" same => n,Set(JITTERBUFFER(adaptive)=default)")
                appendLine(" same => n,Set(SAFE_EXTEN=\${FILTER(0-9+*#,\${EXTEN})})")
                appendLine(" same => n,Set(OUTNUM=${route.prependDigits}\${SAFE_EXTEN:${route.stripDigits}})")
                appendLine(" same => n,GotoIf($[\"\${OUTNUM}\"=\"\"]?out-hangup)")
                if (route.callerIdOverride.isNotBlank()) {
                    val safeCid = AsteriskSanitizer.escapeDialplanString(route.callerIdOverride)
                    appendLine(" same => n,Set(CALLERID(num)=$safeCid)")
                }
                validTrunks.forEachIndexed { idx, trunk ->
                    val safeTrunkName = AsteriskSanitizer.escapeDialplanString(trunk.name)
                    if (idx == 0) {
                        appendLine(" same => n,Set(CDR(userfield)=OUTBOUND:$safeTrunkName)")
                        appendLine(" same => n,Dial(PJSIP/\${OUTNUM}@trunk-${trunk.id},60,T)")
                    } else {
                        appendLine(" same => n(try$idx),Set(CDR(userfield)=OUTBOUND:$safeTrunkName)")
                        appendLine(" same => n,Dial(PJSIP/\${OUTNUM}@trunk-${trunk.id},60,T)")
                    }
                    if (idx < validTrunks.lastIndex) {
                        appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"CHANUNAVAIL\" | \"\${DIALSTATUS}\"=\"CONGESTION\"]?try${idx + 1})")
                        appendLine(" same => n,Hangup()")
                    } else {
                        appendLine(" same => n(out-hangup),Hangup()")
                    }
                }
            }
            appendLine()
        }

        // Ring groups (BUG-03 `|` delimiter, BUG-06 PICKUPMARK, BUG-23 reset DIALSTATUS & empty members & NO_VM)
        snapshot.ringGroups.sortedBy { it.id }.filter { it.enabled }.forEach { rg ->
            val activeMembers = rg.memberExtensionIds
                .mapNotNull { lookup.extById[it] }
                .filter { it.enabled && !it.dndEnabled }
            val safeName = AsteriskSanitizer.escapeDialplanString(rg.name)
            val connectingAudio = rg.connectingAudioId
                ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }
            val unavailableAudio = rg.unavailableAudioId
                ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }
            appendLine("[ringgroup-${rg.id}]")
            appendLine("exten => s,1,NoOp(Ring Group ${rg.number}: $safeName)")
            appendLine(" same => n,Set(DIALSTATUS=)")
            appendLine(" same => n,Set(__NO_VM=1)")
            appendLine(" same => n,Set(__XFER_FLAGS=t)")
            if (rg.cidPrefix.isNotBlank()) {
                val safePrefix = AsteriskSanitizer.escapeDialplanString(rg.cidPrefix)
                appendLine(" same => n,Set(CALLERID(name)=$safePrefix\${CALLERID(name)})")
            }
            appendAvailabilityCheck(activeMembers, "RG_AVAIL", "rg")
            appendLine(" same => n,GotoIf($[\"\${RG_AVAIL}\"=\"0\"]?unavailable)")
            if (connectingAudio != null) {
                appendSafeAnswer("rg_conn")
                appendLine(" same => n,Playback(custom/$connectingAudio)")
            }
            appendDialOptsSet(rg.ringMusicMode, rg.mohClass, "RG_DIAL_OPTS")
            if (activeMembers.isNotEmpty()) {
                appendRingGroupDial(
                    members = activeMembers,
                    strategy = rg.strategy,
                    ringTimeout = rg.ringTimeout,
                    dialOptsVar = "RG_DIAL_OPTS",
                    pickupMark = rg.number,
                    memoryKey = "RGMEM/${rg.id}",
                    labelPrefix = "",
                    doneLabel = "done",
                )
            }
            appendLine(" same => n(done),Set(__NO_VM=0)")
            appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"ANSWER\"]?end)")
            appendLine(" same => n(unavailable),Set(__NO_VM=0)")
            if (unavailableAudio != null) {
                appendSafeAnswer("rg_unavail")
                appendLine(" same => n,Playback(custom/$unavailableAudio)")
            }
            val failoverAction = if (rg.failoverDest.type == DestinationType.VOICEMAIL &&
                unavailableAudio != null &&
                rg.voicemailSkipGreeting
            ) {
                val ext = rg.failoverDest.id?.let { lookup.extById[it] }
                val mailbox = ext?.number ?: rg.failoverDest.value?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
                if (mailbox != null) "VoiceMail(${mailbox}@default,s)" else "Hangup()"
            } else {
                lookup.compileDestination(rg.failoverDest)
            }
            appendLine(" same => n,$failoverAction")
            appendLine(" same => n(end),Hangup()")
            appendLine()
        }

        // IVRs (SEC-07: restrict transfers to callee only, BUG-53: no unused IVR_PROMPT)
        snapshot.ivrs.sortedBy { it.id }.filter { it.enabled }.forEach { ivr ->
            val safeName = AsteriskSanitizer.escapeDialplanString(ivr.name)
            val greeting = ivr.greetingAudioId?.let { lookup.audioById[it]?.storageKey }
            val invalidAudio = ivr.invalidAudioId?.let { lookup.audioById[it]?.storageKey }
            val timeoutAudio = ivr.timeoutAudioId?.let { lookup.audioById[it]?.storageKey }

            appendLine("[ivr-${ivr.id}]")
            if (ivr.directDialExtensions) {
                appendLine("include => from-internal-extensions")
            }
            appendLine("exten => s,1,NoOp(IVR: $safeName)")
            appendLine(" same => n,Set(__XFER_FLAGS=t)")
            appendLine(" same => n,Set(__TRANSFER_CONTEXT=from-internal-extensions)")
            appendLine(" same => n,Answer(500)")
            appendLine(" same => n,Set(__IVR_TRIES=0)")
            if (greeting != null) {
                appendLine(" same => n(menu),Background(custom/$greeting)")
            } else {
                appendLine(" same => n(menu),Wait(0.2)")
            }
            appendLine(" same => n,WaitExten(${ivr.timeoutSeconds})")
            ivr.options.sortedBy { it.digit }.forEach { opt ->
                appendLine("exten => ${opt.digit},1,NoOp(IVR Option ${opt.digit})")
                appendLine(" same => n,${lookup.compileDestination(opt.destination)}")
                appendLine(" same => n,Hangup()")
            }
            appendLine("exten => i,1,NoOp(IVR Invalid Input)")
            appendLine(" same => n,Set(__IVR_TRIES=\$[\${IVR_TRIES} + 1])")
            if (invalidAudio != null) {
                appendLine(" same => n,Playback(custom/$invalidAudio)")
            }
            appendLine(" same => n,GotoIf($[\${IVR_TRIES} < ${ivr.maxRetries}]?s,menu)")
            appendLine(" same => n,${lookup.compileDestination(ivr.invalidDest)}")
            appendLine(" same => n,Hangup()")
            appendLine("exten => t,1,NoOp(IVR Timeout)")
            appendLine(" same => n,Set(__IVR_TRIES=\$[\${IVR_TRIES} + 1])")
            if (timeoutAudio != null) {
                appendLine(" same => n,Playback(custom/$timeoutAudio)")
            }
            appendLine(" same => n,GotoIf($[\${IVR_TRIES} < ${ivr.maxRetries}]?s,menu)")
            appendLine(" same => n,${lookup.compileDestination(ivr.timeoutDest)}")
            appendLine(" same => n,Hangup()")
            appendLine()
        }

        // Time Conditions (BUG-04 `&` weekdays, BUG-22 FWD_DEPTH)
        val tz = snapshot.settings.timezone.ifBlank { "Europe/Berlin" }
        val monthNames = arrayOf("", "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        snapshot.timeConditions.sortedBy { it.id }.forEach { tc ->
            val safeName = AsteriskSanitizer.escapeDialplanString(tc.name)
            appendLine("[timecond-${tc.id}]")
            appendLine("exten => s,1,NoOp(Time Condition: $safeName)")
            appendLine(" same => n,Set(__FWD_DEPTH=\$[\${IF($[\"\${FWD_DEPTH}\"=\"\"]?0:\${FWD_DEPTH})} + 1])")
            appendLine(" same => n,GotoIf($[\${FWD_DEPTH} > $MAX_FWD_DEPTH]?loop-abort)")
            when (tc.manualOverride) {
                "FORCE_OPEN" -> appendLine(" same => n,Goto(open)")
                "FORCE_CLOSED" -> appendLine(" same => n,Goto(closed)")
                else -> {
                    if (tc.useHolidays) {
                        snapshot.holidays.sortedBy { it.date }.forEach { holiday ->
                            val parsed = runCatching { LocalDate.parse(holiday.date) }.getOrNull() ?: return@forEach
                            if (holiday.recurring) {
                                val mon = monthNames[parsed.monthValue]
                                appendLine(" same => n,GotoIfTime(*,*,${parsed.dayOfMonth},$mon,$tz?closed)")
                            } else {
                                appendLine(" same => n,GotoIf($[\"\${STRFTIME(\${EPOCH},$tz,%Y-%m-%d)}\"=\"${holiday.date}\"]?closed)")
                            }
                        }
                    }
                    val group = tc.timeGroupId?.let { lookup.timeGroupById[it] }
                    if (group != null) {
                        group.rules.forEach { rule ->
                            val asteriskDays = rule.daysOfWeek.replace(",", "&")
                            appendLine(" same => n,GotoIfTime(${rule.startTime}-${rule.endTime},$asteriskDays,*,*,$tz?open)")
                        }
                    }
                    appendLine(" same => n,Goto(closed)")
                }
            }
            appendLine(" same => n(open),${lookup.compileDestination(tc.matchDest)}")
            appendLine(" same => n,Hangup()")
            appendLine(" same => n(closed),${lookup.compileDestination(tc.noMatchDest)}")
            appendLine(" same => n,Hangup()")
            appendLine(" same => n(loop-abort),Congestion(3)")
            appendLine(" same => n,Hangup()")
            appendLine()
        }

        // Queues (BUG-35: omit timeout arg when maxWaitSeconds == 0, SEC-07: callee-only transfer)
        snapshot.queues.sortedBy { it.id }.filter { it.enabled }.forEach { q ->
            val safeName = AsteriskSanitizer.escapeDialplanString(q.name)
            val waitArg = if (q.maxWaitSeconds == 0) "" else q.maxWaitSeconds.toString()
            appendLine("[queue-${q.id}]")
            appendLine("exten => s,1,NoOp(Queue ${q.number}: $safeName)")
            appendLine(" same => n,Set(__XFER_FLAGS=t)")
            appendLine(" same => n,Answer()")
            appendLine(" same => n,Queue(queue-${q.id},t,,,$waitArg)")
            appendLine(" same => n,${lookup.compileDestination(q.failoverDest)}")
            appendLine(" same => n,Hangup()")
            appendLine()
        }

        // Conferences
        snapshot.conferences.sortedBy { it.id }.filter { it.enabled }.forEach { conf ->
            val safeName = AsteriskSanitizer.escapeDialplanString(conf.name)
            appendLine("[conf-${conf.id}]")
            appendLine("exten => s,1,NoOp(Conference ${conf.number}: $safeName)")
            appendLine(" same => n,Answer()")
            if (conf.userPin.isBlank() && conf.adminPin.isBlank()) {
                appendLine(" same => n,ConfBridge(conf-${conf.id},conf-${conf.id}-bridge,conf-${conf.id}-user)")
            } else {
                appendLine(" same => n,Set(PIN_TRIES=0)")
                appendLine(" same => n(pinloop),Read(CONF_PIN,,12,,3,10)")
                if (conf.adminPin.isNotBlank()) {
                    appendLine(" same => n,GotoIf($[\"\${CONF_PIN}\"=\"${conf.adminPin}\"]?joinadmin)")
                }
                if (conf.userPin.isNotBlank()) {
                    appendLine(" same => n,GotoIf($[\"\${CONF_PIN}\"=\"${conf.userPin}\"]?joinuser)")
                } else {
                    appendLine(" same => n,Goto(joinuser)")
                }
                appendLine(" same => n,Set(PIN_TRIES=\$[\${PIN_TRIES} + 1])")
                appendLine(" same => n,GotoIf($[\${PIN_TRIES} < 3]?pinloop)")
                appendLine(" same => n,Hangup()")
                appendLine(" same => n(joinadmin),ConfBridge(conf-${conf.id},conf-${conf.id}-bridge,conf-${conf.id}-admin)")
                appendLine(" same => n,Hangup()")
                appendLine(" same => n(joinuser),ConfBridge(conf-${conf.id},conf-${conf.id}-bridge,conf-${conf.id}-user)")
            }
            appendLine(" same => n,Hangup()")
            appendLine()
        }

        // Announcements
        snapshot.audioFiles.sortedBy { it.id }.filter { it.category == "ANNOUNCEMENT" }.forEach { audio ->
            val safeName = AsteriskSanitizer.escapeDialplanString(audio.name)
            appendLine("[announcement-${audio.id}]")
            appendLine("exten => s,1,NoOp(Announcement: $safeName)")
            appendLine(" same => n,Answer()")
            appendLine(" same => n,Playback(custom/${audio.storageKey})")
            appendLine(" same => n,Hangup()")
            appendLine()
        }
    }

    private fun StringBuilder.appendSafeAnswer(labelPrefix: String) {
        appendLine(" same => n,GotoIf($[\"\${CHANNEL(state)}\"=\"Up\"]?${labelPrefix}_answered)")
        appendLine(" same => n,Answer(300)")
        appendLine(" same => n(${labelPrefix}_answered),NoOp(Channel ready)")
    }

    private fun StringBuilder.appendDialOptsSet(ringMusicMode: String, mohClass: String, varName: String) {
        if (ringMusicMode.uppercase() == "MOH") {
            val safeMoh = mohClass.ifBlank { "default" }
            appendLine(" same => n,Set($varName=tm($safeMoh))")
        } else {
            appendLine(" same => n,ExecIf($[\"\${CHANNEL(state)}\"=\"Up\"]?Set($varName=tr):Set($varName=t))")
        }
    }

    private fun StringBuilder.appendAvailabilityCheck(
        members: List<ExtensionDto>,
        availVar: String,
        labelPrefix: String,
    ) {
        appendLine(" same => n,Set($availVar=0)")
        val active = members.filter { it.enabled && !it.dndEnabled }
        if (active.isEmpty()) return
        active.forEachIndexed { idx, ext ->
            val nextLabel = if (idx < active.lastIndex) "${labelPrefix}_chk_${idx + 1}" else "${labelPrefix}_avail_done"
            appendLine(" same => n,GotoIf(\${DB_EXISTS(DND/${ext.number})}?$nextLabel)")
            if (ext.endpointType == "BOTH") {
                appendLine(" same => n,Set(AVAIL_DS1=\${DEVICE_STATE(PJSIP/${ext.number})})")
                appendLine(" same => n,Set(AVAIL_DS2=\${DEVICE_STATE(PJSIP/${ext.number}-webrtc)})")
                appendLine(
                    " same => n,GotoIf($[(\"\${AVAIL_DS1}\"!=\"UNAVAILABLE\" & \"\${AVAIL_DS1}\"!=\"INVALID\" & \"\${AVAIL_DS1}\"!=\"UNKNOWN\") | " +
                        "(\"\${AVAIL_DS2}\"!=\"UNAVAILABLE\" & \"\${AVAIL_DS2}\"!=\"INVALID\" & \"\${AVAIL_DS2}\"!=\"UNKNOWN\")]?${labelPrefix}_avail_yes)",
                )
            } else {
                appendLine(" same => n,Set(AVAIL_DS1=\${DEVICE_STATE(PJSIP/${ext.number})})")
                appendLine(
                    " same => n,GotoIf($[\"\${AVAIL_DS1}\"!=\"UNAVAILABLE\" & \"\${AVAIL_DS1}\"!=\"INVALID\" & \"\${AVAIL_DS1}\"!=\"UNKNOWN\"]?${labelPrefix}_avail_yes)",
                )
            }
            if (idx < active.lastIndex) {
                appendLine(" same => n($nextLabel),NoOp(Check next member)")
            }
        }
        appendLine(" same => n,Goto(${labelPrefix}_avail_done)")
        appendLine(" same => n(${labelPrefix}_avail_yes),Set($availVar=1)")
        appendLine(" same => n(${labelPrefix}_avail_done),NoOp(Availability $availVar)")
    }

    private fun StringBuilder.appendRingGroupDial(
        members: List<ExtensionDto>,
        strategy: String,
        ringTimeout: Int,
        dialOptsVar: String,
        pickupMark: String,
        memoryKey: String,
        labelPrefix: String,
        doneLabel: String,
    ) {
        val active = members.filter { it.enabled && !it.dndEnabled }
        if (active.isEmpty()) return
        val loopLabel = if (labelPrefix.isEmpty()) "loop" else "${labelPrefix}_loop"
        val pfx = if (labelPrefix.isEmpty()) "rg" else "${labelPrefix}_rg"
        when (strategy.uppercase()) {
            "RING_ALL" -> {
                val endpointList = active.flatMap { ext ->
                    if (ext.endpointType == "BOTH") listOf(ext.number, "${ext.number}-webrtc")
                    else listOf(ext.number)
                }.joinToString("|")
                appendLine(" same => n,Set(_PICKUPMARK=$pickupMark)")
                appendLine(" same => n,Gosub(sub-resolve-contacts,s,1($endpointList))")
                appendLine(" same => n,GotoIf($[\"\${RESOLVED_CONTACTS}\"=\"\"]?${pfx}_nocontact)")
                appendLine(" same => n,Dial(\${RESOLVED_CONTACTS},$ringTimeout,\${$dialOptsVar})")
                appendLine(" same => n,Goto(${pfx}_dialed)")
                appendLine(" same => n(${pfx}_nocontact),Set(DIALSTATUS=CHANUNAVAIL)")
                appendLine(" same => n(${pfx}_dialed),NoOp(Ring group dial finished)")
            }
            "HUNT" -> {
                val perMember = (ringTimeout / active.size).coerceAtLeast(5)
                active.forEachIndexed { mIdx, ext ->
                    val endpointList = if (ext.endpointType == "BOTH") "${ext.number}|${ext.number}-webrtc"
                    else ext.number
                    appendLine(" same => n,Set(_PICKUPMARK=${ext.number})")
                    appendLine(" same => n,Gosub(sub-resolve-contacts,s,1($endpointList))")
                    appendLine(" same => n,GotoIf($[\"\${RESOLVED_CONTACTS}\"=\"\"]?${pfx}_h${mIdx}_nc)")
                    appendLine(" same => n,Dial(\${RESOLVED_CONTACTS},$perMember,\${$dialOptsVar})")
                    appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"ANSWER\"]?$doneLabel)")
                    appendLine(" same => n,Goto(${pfx}_h${mIdx}_next)")
                    appendLine(" same => n(${pfx}_h${mIdx}_nc),Set(DIALSTATUS=CHANUNAVAIL)")
                    appendLine(" same => n(${pfx}_h${mIdx}_next),NoOp(Next hunt member)")
                }
            }
            "MEMORY_HUNT" -> {
                val perMember = (ringTimeout / active.size).coerceAtLeast(5)
                val count = active.size
                appendLine(" same => n,Set(RG_IDX=\${IF(\${DB_EXISTS($memoryKey)}?\${DB($memoryKey)}:0)})")
                appendLine(" same => n,Set(RG_NEXT=\$[(\${RG_IDX} + 1) % $count])")
                appendLine(" same => n,Set(DB($memoryKey)=\${RG_NEXT})")
                appendLine(" same => n,Set(RG_LIST=${active.joinToString("|") { it.number }})")
                appendLine(" same => n,Set(RG_TRY=0)")
                appendLine(" same => n($loopLabel),GotoIf($[\${RG_TRY} >= $count]?$doneLabel)")
                appendLine(" same => n,Set(RG_POS=\$[((\${RG_IDX} + \${RG_TRY}) % $count) + 1])")
                appendLine(" same => n,Set(RG_NUM=\${CUT(RG_LIST,|,\${RG_POS})})")
                appendLine(" same => n,Set(_PICKUPMARK=\${RG_NUM})")
                appendLine(" same => n,Dial(Local/\${RG_NUM}@from-internal-extensions/n,$perMember,\${$dialOptsVar})")
                appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"ANSWER\"]?$doneLabel)")
                appendLine(" same => n,Set(RG_TRY=\$[\${RG_TRY} + 1])")
                appendLine(" same => n,Goto($loopLabel)")
            }
            "RANDOM" -> {
                val perMember = (ringTimeout / active.size).coerceAtLeast(5)
                val count = active.size
                appendLine(" same => n,Set(RG_IDX=\${RAND(0,${count - 1})})")
                appendLine(" same => n,Set(RG_LIST=${active.joinToString("|") { it.number }})")
                appendLine(" same => n,Set(RG_TRY=0)")
                appendLine(" same => n($loopLabel),GotoIf($[\${RG_TRY} >= $count]?$doneLabel)")
                appendLine(" same => n,Set(RG_POS=\$[((\${RG_IDX} + \${RG_TRY}) % $count) + 1])")
                appendLine(" same => n,Set(RG_NUM=\${CUT(RG_LIST,|,\${RG_POS})})")
                appendLine(" same => n,Set(_PICKUPMARK=\${RG_NUM})")
                appendLine(" same => n,Dial(Local/\${RG_NUM}@from-internal-extensions/n,$perMember,\${$dialOptsVar})")
                appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"ANSWER\"]?$doneLabel)")
                appendLine(" same => n,Set(RG_TRY=\$[\${RG_TRY} + 1])")
                appendLine(" same => n,Goto($loopLabel)")
            }
        }
    }

    private fun StringBuilder.appendCallFlow(
        route: InboundRouteDto,
        snapshot: PbxSnapshot,
        lookup: SnapshotLookup,
    ) {
        val flow = route.flow ?: return
        val startNode = flow.nodes.firstOrNull { it.type == CallFlowNodeType.START } ?: return
        val orderedNodes = listOf(startNode) + flow.nodes.filter { it.id != startNode.id }.sortedBy { it.id }
        val nodeIndexById = orderedNodes.mapIndexed { idx, node -> node.id to idx }.toMap()
        val edgeTarget = flow.edges.associate { (it.source to it.sourceHandle) to it.target }
        val tz = snapshot.settings.timezone.ifBlank { "Europe/Berlin" }
        val monthNames = arrayOf("", "jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        val safeRouteName = AsteriskSanitizer.escapeDialplanString(route.name)
        val flowCtx = "flow-inroute-${route.id}"

        fun jumpTo(sourceId: String, handle: String): String {
            val targetIdx = edgeTarget[sourceId to handle]?.let { nodeIndexById[it] }
            return if (targetIdx != null) "Goto(n$targetIdx)" else "Hangup()"
        }

        fun externalJumpTo(sourceId: String, handle: String): String {
            val targetIdx = edgeTarget[sourceId to handle]?.let { nodeIndexById[it] }
            return if (targetIdx != null) "Goto($flowCtx,s,n$targetIdx)" else "Hangup()"
        }

        fun resolveMembers(cfg: CallFlowNodeConfig): List<ExtensionDto> {
            val rawIds = when {
                cfg.ringGroupId != null -> lookup.ringGroupById[cfg.ringGroupId]
                    ?.takeIf { it.enabled }?.memberExtensionIds.orEmpty()
                else -> cfg.memberExtensionIds
            }
            return rawIds.mapNotNull { lookup.extById[it] }.filter { it.enabled && !it.dndEnabled }
        }

        val ivrNodes = mutableListOf<Pair<Int, CallFlowNode>>()

        appendLine("[$flowCtx]")
        appendLine("exten => s,1,NoOp(Call Flow for Inbound Route ${route.id}: $safeRouteName)")
        appendLine(" same => n,Set(__XFER_FLAGS=t)")
        appendLine(" same => n,Set(__TRANSFER_CONTEXT=from-internal-extensions)")
        appendLine(" same => n,Set(__FLOW_STEPS=\${IF($[\"\${FLOW_STEPS}\"=\"\"]?0:\${FLOW_STEPS})})")

        orderedNodes.forEachIndexed { idx, node ->
            val cfg = node.config
            val safeLabel = AsteriskSanitizer.escapeDialplanString(node.label.ifBlank { node.id })
            appendLine(" same => n(n$idx),Set(__FLOW_STEPS=\$[\${FLOW_STEPS} + 1])")
            appendLine(" same => n,GotoIf($[\${FLOW_STEPS} > $MAX_FLOW_STEPS]?flow-abort)")
            appendLine(" same => n,NoOp(Node ${node.type}: $safeLabel)")

            when (node.type) {
                CallFlowNodeType.START -> {
                    appendLine(" same => n,${jumpTo(node.id, "next")}")
                }
                CallFlowNodeType.ANNOUNCEMENT -> {
                    val audioKey = cfg.audioId
                        ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }
                    if (audioKey != null) {
                        appendSafeAnswer("n${idx}_ann")
                        appendLine(" same => n,Playback(custom/$audioKey)")
                    }
                    appendLine(" same => n,${jumpTo(node.id, "next")}")
                }
                CallFlowNodeType.AVAILABILITY_CHECK -> {
                    val activeMembers = resolveMembers(cfg)
                    appendAvailabilityCheck(activeMembers, "CF_AVAIL", "n$idx")
                    appendLine(" same => n,GotoIf($[\"\${CF_AVAIL}\"=\"0\"]?n${idx}_off)")
                    appendLine(" same => n,${jumpTo(node.id, "available")}")
                    appendLine(" same => n(n${idx}_off),${jumpTo(node.id, "offline")}")
                }
                CallFlowNodeType.TIME_CONDITION -> {
                    when (cfg.manualOverride) {
                        "FORCE_OPEN" -> appendLine(" same => n,Goto(n${idx}_open)")
                        "FORCE_CLOSED" -> appendLine(" same => n,Goto(n${idx}_closed)")
                        else -> {
                            if (cfg.useHolidays) {
                                snapshot.holidays.sortedBy { it.date }.forEach { holiday ->
                                    val parsed = runCatching { LocalDate.parse(holiday.date) }.getOrNull() ?: return@forEach
                                    if (holiday.recurring) {
                                        val mon = monthNames[parsed.monthValue]
                                        appendLine(" same => n,GotoIfTime(*,*,${parsed.dayOfMonth},$mon,$tz?n${idx}_closed)")
                                    } else {
                                        appendLine(" same => n,GotoIf($[\"\${STRFTIME(\${EPOCH},$tz,%Y-%m-%d)}\"=\"${holiday.date}\"]?n${idx}_closed)")
                                    }
                                }
                            }
                            val group = cfg.timeGroupId?.let { lookup.timeGroupById[it] }
                            if (group != null) {
                                group.rules.forEach { rule ->
                                    val asteriskDays = rule.daysOfWeek.replace(",", "&")
                                    appendLine(" same => n,GotoIfTime(${rule.startTime}-${rule.endTime},$asteriskDays,*,*,$tz?n${idx}_open)")
                                }
                            }
                            appendLine(" same => n,Goto(n${idx}_closed)")
                        }
                    }
                    appendLine(" same => n(n${idx}_open),${jumpTo(node.id, "open")}")
                    appendLine(" same => n(n${idx}_closed),${jumpTo(node.id, "closed")}")
                }
                CallFlowNodeType.RING_GROUP -> {
                    val rg = cfg.ringGroupId?.let { lookup.ringGroupById[it] }
                    val activeMembers = resolveMembers(cfg)
                    val strategy = rg?.strategy ?: cfg.strategy
                    val ringTimeout = rg?.ringTimeout ?: cfg.ringTimeout
                    val cidPrefix = cfg.cidPrefix.ifBlank { rg?.cidPrefix.orEmpty() }
                    val ringMusicMode = rg?.ringMusicMode ?: cfg.ringMusicMode
                    val mohClass = rg?.mohClass ?: cfg.mohClass
                    val connectingAudio = (cfg.connectingAudioId ?: rg?.connectingAudioId)
                        ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }
                    val unavailableAudio = (cfg.unavailableAudioId ?: rg?.unavailableAudioId)
                        ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }
                    val pickupMark = rg?.number ?: activeMembers.firstOrNull()?.number ?: "rg${route.id}$idx"
                    val memoryKey = if (rg != null) "RGMEM/${rg.id}" else "RGMEM/flow-${route.id}-$idx"

                    appendLine(" same => n,Set(DIALSTATUS=)")
                    appendLine(" same => n,Set(__NO_VM=1)")
                    appendLine(" same => n,Set(__XFER_FLAGS=t)")
                    if (cidPrefix.isNotBlank()) {
                        val safePrefix = AsteriskSanitizer.escapeDialplanString(cidPrefix)
                        appendLine(" same => n,Set(CALLERID(name)=$safePrefix\${CALLERID(name)})")
                    }
                    appendAvailabilityCheck(activeMembers, "CF_AVAIL", "n$idx")
                    if (cfg.splitOfflineBranch) {
                        appendLine(" same => n,GotoIf($[\"\${CF_AVAIL}\"=\"0\"]?n${idx}_offline)")
                    } else {
                        appendLine(" same => n,GotoIf($[\"\${CF_AVAIL}\"=\"0\"]?n${idx}_unavail)")
                    }
                    if (connectingAudio != null) {
                        appendSafeAnswer("n${idx}_conn")
                        appendLine(" same => n,Playback(custom/$connectingAudio)")
                    }
                    appendDialOptsSet(ringMusicMode, mohClass, "CF_DIAL_OPTS")
                    if (activeMembers.isNotEmpty()) {
                        appendRingGroupDial(
                            members = activeMembers,
                            strategy = strategy,
                            ringTimeout = ringTimeout,
                            dialOptsVar = "CF_DIAL_OPTS",
                            pickupMark = pickupMark,
                            memoryKey = memoryKey,
                            labelPrefix = "n$idx",
                            doneLabel = "n${idx}_done",
                        )
                    }
                    appendLine(" same => n(n${idx}_done),Set(__NO_VM=0)")
                    appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"ANSWER\"]?n${idx}_end)")
                    if (cfg.splitOfflineBranch) {
                        if (unavailableAudio != null) {
                            appendSafeAnswer("n${idx}_unavail_aud")
                            appendLine(" same => n,Playback(custom/$unavailableAudio)")
                        }
                        appendLine(" same => n,${jumpTo(node.id, "noanswer")}")
                        appendLine(" same => n(n${idx}_offline),Set(__NO_VM=0)")
                        if (unavailableAudio != null) {
                            appendSafeAnswer("n${idx}_offline_aud")
                            appendLine(" same => n,Playback(custom/$unavailableAudio)")
                        }
                        appendLine(" same => n,${jumpTo(node.id, "offline")}")
                    } else {
                        appendLine(" same => n(n${idx}_unavail),Set(__NO_VM=0)")
                        if (unavailableAudio != null) {
                            appendSafeAnswer("n${idx}_unavail_aud")
                            appendLine(" same => n,Playback(custom/$unavailableAudio)")
                        }
                        appendLine(" same => n,${jumpTo(node.id, "unavailable")}")
                    }
                    appendLine(" same => n(n${idx}_end),Hangup()")
                }
                CallFlowNodeType.IVR_MENU -> {
                    ivrNodes.add(idx to node)
                    appendLine(" same => n,Goto($flowCtx-ivr-$idx,s,1)")
                }
                CallFlowNodeType.EXTENSION -> {
                    val ext = cfg.extensionId?.let { lookup.extById[it] }
                    if (ext == null || !ext.enabled) {
                        appendLine(" same => n,${jumpTo(node.id, "unavailable")}")
                    } else {
                        val hasUnavailableEdge = edgeTarget.containsKey(node.id to "unavailable")
                        val endpointList = if (ext.endpointType == "BOTH") {
                            "${ext.number}|${ext.number}-webrtc"
                        } else {
                            ext.number
                        }
                        appendLine(" same => n,Set(DIALSTATUS=)")
                        appendLine(" same => n,Set(__NO_VM=1)")
                        appendLine(" same => n,Set(__XFER_FLAGS=t)")
                        appendLine(" same => n,Set(_PICKUPMARK=${ext.number})")
                        if (ext.dndEnabled) {
                            appendLine(" same => n,Set(DIALSTATUS=BUSY)")
                        } else {
                            appendLine(" same => n,GotoIf(\${DB_EXISTS(DND/${ext.number})}?n${idx}_dnd)")
                            appendLine(" same => n,Gosub(sub-resolve-contacts,s,1($endpointList))")
                            appendLine(" same => n,GotoIf($[\"\${RESOLVED_CONTACTS}\"=\"\"]?n${idx}_nc)")
                            appendDialOptsSet(cfg.ringMusicMode, cfg.mohClass, "CF_DIAL_OPTS")
                            appendLine(" same => n,Dial(\${RESOLVED_CONTACTS},${cfg.ringTimeout},\${CF_DIAL_OPTS})")
                            appendLine(" same => n,Goto(n${idx}_after)")
                            appendLine(" same => n(n${idx}_nc),Set(DIALSTATUS=CHANUNAVAIL)")
                            appendLine(" same => n,Goto(n${idx}_after)")
                            appendLine(" same => n(n${idx}_dnd),Set(DIALSTATUS=BUSY)")
                            appendLine(" same => n(n${idx}_after),NoOp(Extension dial finished)")
                        }
                        appendLine(" same => n,Set(__NO_VM=0)")
                        appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"ANSWER\"]?n${idx}_end)")
                        if (hasUnavailableEdge) {
                            appendLine(" same => n,${jumpTo(node.id, "unavailable")}")
                        } else {
                            val vmEnabled = ext.voicemailEnabled && ext.voicemailPin.isNotBlank()
                            val busyAction = ext.cfBusy?.let { lookup.compileDestination(it) }
                                ?: if (vmEnabled) "VoiceMail(${ext.number}@default,b)" else "Busy(5)"
                            val noAnswerAction = ext.cfNoAnswer?.let { lookup.compileDestination(it) }
                                ?: if (vmEnabled) "VoiceMail(${ext.number}@default,u)" else "Hangup()"
                            appendLine(" same => n,GotoIf($[\"\${DIALSTATUS}\"=\"BUSY\"]?n${idx}_busy)")
                            appendLine(" same => n,$noAnswerAction")
                            appendLine(" same => n,Goto(n${idx}_end)")
                            appendLine(" same => n(n${idx}_busy),$busyAction")
                        }
                        appendLine(" same => n(n${idx}_end),Hangup()")
                    }
                }
                CallFlowNodeType.QUEUE -> {
                    val q = cfg.queueId?.let { lookup.queueById[it] }
                    if (q == null || !q.enabled) {
                        appendLine(" same => n,${jumpTo(node.id, "failover")}")
                    } else {
                        val waitArg = if (q.maxWaitSeconds == 0) "" else q.maxWaitSeconds.toString()
                        appendLine(" same => n,Set(__XFER_FLAGS=t)")
                        appendSafeAnswer("n${idx}_q")
                        appendLine(" same => n,Queue(queue-${q.id},t,,,$waitArg)")
                        appendLine(" same => n,${jumpTo(node.id, "failover")}")
                    }
                }
                CallFlowNodeType.VOICEMAIL -> {
                    val ext = cfg.extensionId?.let { lookup.extById[it] }
                    if (ext == null) {
                        appendLine(" same => n,Hangup()")
                    } else {
                        val flag = when (cfg.voicemailGreeting) {
                            "SKIP" -> "s"
                            "BUSY" -> "b"
                            else -> "u"
                        }
                        appendLine(" same => n,VoiceMail(${ext.number}@default,$flag)")
                        appendLine(" same => n,Hangup()")
                    }
                }
                CallFlowNodeType.CONFERENCE -> {
                    val conf = cfg.conferenceId?.let { lookup.confById[it] }
                    if (conf != null && conf.enabled) {
                        appendLine(" same => n,Goto(conf-${conf.id},s,1)")
                    } else {
                        appendLine(" same => n,Hangup()")
                    }
                }
                CallFlowNodeType.EXTERNAL -> {
                    val number = runCatching { AsteriskSanitizer.validateExternalNumber(cfg.externalNumber) }.getOrNull()
                    if (number != null) {
                        appendLine(" same => n,Goto(outbound-routes,$number,1)")
                    } else {
                        appendLine(" same => n,Hangup()")
                    }
                }
                CallFlowNodeType.END -> {
                    if (cfg.endAction == "BUSY") {
                        appendLine(" same => n,Busy(5)")
                    }
                    appendLine(" same => n,Hangup()")
                }
            }
        }

        appendLine(" same => n(flow-abort),NoOp(Call flow step limit exceeded)")
        appendLine(" same => n,Congestion(3)")
        appendLine(" same => n,Hangup()")
        appendLine()

        ivrNodes.forEach { (idx, node) ->
            val cfg = node.config
            val safeIvrLabel = AsteriskSanitizer.escapeDialplanString(node.label.ifBlank { node.id })
            val greeting = cfg.greetingAudioId
                ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }
            val invalidAudio = cfg.invalidAudioId
                ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }
            val timeoutAudio = cfg.timeoutAudioId
                ?.let { lookup.audioById[it]?.takeIf { a -> a.category == "ANNOUNCEMENT" }?.storageKey }

            appendLine("[$flowCtx-ivr-$idx]")
            if (cfg.directDialExtensions) {
                appendLine("include => from-internal-extensions")
            }
            appendLine("exten => s,1,NoOp(Flow IVR: $safeIvrLabel)")
            appendLine(" same => n,Set(__XFER_FLAGS=t)")
            appendLine(" same => n,Set(__TRANSFER_CONTEXT=from-internal-extensions)")
            appendSafeAnswer("ivr${idx}_ans")
            appendLine(" same => n,Set(__IVR_TRIES=0)")
            if (greeting != null) {
                appendLine(" same => n(menu),Background(custom/$greeting)")
            } else {
                appendLine(" same => n(menu),Wait(0.2)")
            }
            appendLine(" same => n,WaitExten(${cfg.timeoutSeconds})")
            cfg.ivrBranches.sortedBy { it.digit }.forEach { branch ->
                val handle = CallFlowValidator.ivrBranchHandle(branch.digit)
                appendLine("exten => ${branch.digit},1,NoOp(Flow IVR Option ${branch.digit})")
                appendLine(" same => n,${externalJumpTo(node.id, handle)}")
                appendLine(" same => n,Hangup()")
            }
            appendLine("exten => i,1,NoOp(Flow IVR Invalid Input)")
            appendLine(" same => n,Set(__IVR_TRIES=\$[\${IVR_TRIES} + 1])")
            if (invalidAudio != null) {
                appendLine(" same => n,Playback(custom/$invalidAudio)")
            }
            appendLine(" same => n,GotoIf($[\${IVR_TRIES} < ${cfg.maxRetries}]?s,menu)")
            appendLine(" same => n,${externalJumpTo(node.id, "invalid")}")
            appendLine(" same => n,Hangup()")
            appendLine("exten => t,1,NoOp(Flow IVR Timeout)")
            appendLine(" same => n,Set(__IVR_TRIES=\$[\${IVR_TRIES} + 1])")
            if (timeoutAudio != null) {
                appendLine(" same => n,Playback(custom/$timeoutAudio)")
            }
            appendLine(" same => n,GotoIf($[\${IVR_TRIES} < ${cfg.maxRetries}]?s,menu)")
            appendLine(" same => n,${externalJumpTo(node.id, "timeout")}")
            appendLine(" same => n,Hangup()")
            appendLine()
        }
    }
}
