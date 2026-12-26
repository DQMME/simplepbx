package dev.simplepbx.asterisk

import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.TrunkTestRequest
import dev.simplepbx.domain.TrunkTestResponse
import dev.simplepbx.domain.TrunkTestStepDto
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.security.auth.x500.X500Principal

class TrunkConnectionTester(
    private val ami: AmiGateway,
    private val allowLoopback: Boolean = false,
) {
    private val random = SecureRandom()

    suspend fun test(req: TrunkTestRequest): TrunkTestResponse = withContext(Dispatchers.IO) {
        val totalStart = System.currentTimeMillis()
        val steps = mutableListOf<TrunkTestStepDto>()

        val authMode = req.authMode.uppercase(Locale.ROOT)
        if (authMode !in ALLOWED_AUTH_MODES) {
            throw ApiException.BadRequest("authMode must be REGISTRATION or IP_AUTH")
        }
        val transport = req.transport.lowercase(Locale.ROOT)
        if (transport !in ALLOWED_TRANSPORTS) {
            throw ApiException.BadRequest("transport must be udp, tcp, or tls")
        }
        val mediaEncryption = req.mediaEncryption.lowercase(Locale.ROOT)
        if (mediaEncryption !in ALLOWED_MEDIA_ENCRYPTION) {
            throw ApiException.BadRequest("mediaEncryption must be none or sdes")
        }
        if (req.port !in 1..65535) {
            throw ApiException.BadRequest("port must be between 1 and 65535")
        }
        val host = AsteriskSanitizer.validateHost(req.host, "host")
        val fromDomain = AsteriskSanitizer.validateHost(req.fromDomain, "fromDomain", allowEmpty = true).ifBlank { host }
        val outboundProxy = AsteriskSanitizer.validateHostPort(req.outboundProxy, "outboundProxy", allowEmpty = true)
        val username = AsteriskSanitizer.validateUsername(req.username, "username", allowEmpty = authMode == "IP_AUTH")
        val authUsername = AsteriskSanitizer.validateUsername(req.authUsername, "authUsername", allowEmpty = true)
            .ifBlank { username }
        val password = if (!req.password.isNullOrBlank()) {
            AsteriskSanitizer.validatePassword(req.password, "password")
        } else {
            ""
        }

        if (authMode == "REGISTRATION") {
            if (username.isBlank()) {
                throw ApiException.BadRequest("username is required for REGISTRATION trunks")
            }
            if (password.isBlank()) {
                throw ApiException.BadRequest("password is required for REGISTRATION trunks")
            }
        }

        val (targetHost, targetPort) = parseTargetHostPort(outboundProxy, host, req.port)

        // Step 1: DNS resolution + SSRF guard
        val dnsStart = System.currentTimeMillis()
        val resolvedAddress = try {
            val addresses = InetAddress.getAllByName(targetHost)
            val chosen = addresses.firstOrNull { isAllowedAddress(it) }
                ?: run {
                    steps.add(
                        TrunkTestStepDto(
                            step = "dns",
                            status = "error",
                            message = "Target address is blocked by security policy",
                            detail = targetHost,
                            durationMs = System.currentTimeMillis() - dnsStart,
                        ),
                    )
                    return@withContext TrunkTestResponse(
                        ok = false,
                        summary = "Target address is not allowed",
                        totalDurationMs = System.currentTimeMillis() - totalStart,
                        steps = steps,
                    )
                }
            steps.add(
                TrunkTestStepDto(
                    step = "dns",
                    status = "ok",
                    message = "Resolved $targetHost",
                    detail = chosen.hostAddress,
                    durationMs = System.currentTimeMillis() - dnsStart,
                ),
            )
            chosen
        } catch (e: Exception) {
            steps.add(
                TrunkTestStepDto(
                    step = "dns",
                    status = "error",
                    message = "DNS resolution failed for $targetHost",
                    detail = e.message.orEmpty().take(160),
                    durationMs = System.currentTimeMillis() - dnsStart,
                ),
            )
            return@withContext TrunkTestResponse(
                ok = false,
                summary = "DNS resolution failed for $targetHost",
                totalDurationMs = System.currentTimeMillis() - totalStart,
                steps = steps,
            )
        }

        // Step 2 & Step 3: Transport handshake + live SIP probe
        val sipProbe = runSipProbe(
            transport = transport,
            authMode = authMode,
            targetHost = targetHost,
            targetAddress = resolvedAddress,
            targetPort = targetPort,
            registrarDomain = fromDomain,
            useOutboundProxy = outboundProxy.isNotBlank(),
            username = username,
            authUsername = authUsername,
            password = password,
            steps = steps,
        )

        // Step 4: Check local Asterisk readiness (TLS transport / SRTP module)
        checkAsteriskReadiness(transport, mediaEncryption, steps)

        val totalMs = System.currentTimeMillis() - totalStart
        val hasError = steps.any { it.status == "error" }
        val ok = sipProbe.ok && !hasError
        TrunkTestResponse(
            ok = ok,
            summary = sipProbe.summary,
            sipStatusCode = sipProbe.statusCode,
            sipStatusReason = sipProbe.statusReason,
            totalDurationMs = totalMs,
            steps = steps,
        )
    }

    private data class ProbeOutcome(
        val ok: Boolean,
        val summary: String,
        val statusCode: Int? = null,
        val statusReason: String? = null,
    )

    private data class SipResponse(
        val statusCode: Int,
        val reasonPhrase: String,
        val headers: Map<String, List<String>>,
    ) {
        fun firstHeader(name: String): String? =
            headers[name.lowercase(Locale.ROOT)]?.firstOrNull()
    }

    private data class DigestChallenge(
        val realm: String,
        val nonce: String,
        val qop: String?,
        val opaque: String?,
        val algorithm: String,
    )

    private fun runSipProbe(
        transport: String,
        authMode: String,
        targetHost: String,
        targetAddress: InetAddress,
        targetPort: Int,
        registrarDomain: String,
        useOutboundProxy: Boolean,
        username: String,
        authUsername: String,
        password: String,
        steps: MutableList<TrunkTestStepDto>,
    ): ProbeOutcome {
        return when (transport) {
            "udp" -> runUdpProbe(
                authMode = authMode,
                targetHost = targetHost,
                targetAddress = targetAddress,
                targetPort = targetPort,
                registrarDomain = registrarDomain,
                useOutboundProxy = useOutboundProxy,
                username = username,
                authUsername = authUsername,
                password = password,
                steps = steps,
            )
            "tcp", "tls" -> runStreamProbe(
                transport = transport,
                authMode = authMode,
                targetHost = targetHost,
                targetAddress = targetAddress,
                targetPort = targetPort,
                registrarDomain = registrarDomain,
                useOutboundProxy = useOutboundProxy,
                username = username,
                authUsername = authUsername,
                password = password,
                steps = steps,
            )
            else -> ProbeOutcome(false, "Unsupported transport: $transport")
        }
    }

    private fun runUdpProbe(
        authMode: String,
        targetHost: String,
        targetAddress: InetAddress,
        targetPort: Int,
        registrarDomain: String,
        useOutboundProxy: Boolean,
        username: String,
        authUsername: String,
        password: String,
        steps: MutableList<TrunkTestStepDto>,
    ): ProbeOutcome {
        val transportStart = System.currentTimeMillis()
        val socket = try {
            DatagramSocket().apply {
                soTimeout = SOCKET_TIMEOUT_MS
            }
        } catch (e: Exception) {
            steps.add(
                TrunkTestStepDto(
                    step = "transport",
                    status = "error",
                    message = "Failed to open UDP socket",
                    detail = e.message.orEmpty().take(160),
                    durationMs = System.currentTimeMillis() - transportStart,
                ),
            )
            return ProbeOutcome(false, "UDP socket failed")
        }

        return socket.use { udp ->
            steps.add(
                TrunkTestStepDto(
                    step = "transport",
                    status = "ok",
                    message = "UDP socket ready for $targetHost:$targetPort",
                    detail = "UDP",
                    durationMs = System.currentTimeMillis() - transportStart,
                ),
            )
            val localIp = udp.localAddress?.hostAddress?.takeUnless { it == "0.0.0.0" || it == "::" } ?: "127.0.0.1"
            val localPort = udp.localPort
            executeSipExchange(
                transport = "udp",
                authMode = authMode,
                targetHost = targetHost,
                targetPort = targetPort,
                localHost = localIp,
                localPort = localPort,
                registrarDomain = registrarDomain,
                useOutboundProxy = useOutboundProxy,
                username = username,
                authUsername = authUsername,
                password = password,
                steps = steps,
                sendAndRead = { raw, callId ->
                    val data = raw.toByteArray(StandardCharsets.UTF_8)
                    udp.send(DatagramPacket(data, data.size, targetAddress, targetPort))
                    readUdpFinalResponse(udp, callId)
                },
                reconnect = { /* UDP is connectionless */ },
            )
        }
    }

    private fun runStreamProbe(
        transport: String,
        authMode: String,
        targetHost: String,
        targetAddress: InetAddress,
        targetPort: Int,
        registrarDomain: String,
        useOutboundProxy: Boolean,
        username: String,
        authUsername: String,
        password: String,
        steps: MutableList<TrunkTestStepDto>,
    ): ProbeOutcome {
        val transportStart = System.currentTimeMillis()
        var socket: Socket = try {
            openStreamSocket(transport, targetHost, targetAddress, targetPort)
        } catch (e: SSLException) {
            steps.add(
                TrunkTestStepDto(
                    step = "transport",
                    status = "error",
                    message = "TLS handshake or certificate verification failed",
                    detail = e.message.orEmpty().take(200),
                    durationMs = System.currentTimeMillis() - transportStart,
                ),
            )
            return ProbeOutcome(false, "TLS handshake failed")
        } catch (e: Exception) {
            steps.add(
                TrunkTestStepDto(
                    step = "transport",
                    status = "error",
                    message = "${transport.uppercase(Locale.ROOT)} connection failed to $targetHost:$targetPort",
                    detail = e.message.orEmpty().take(200),
                    durationMs = System.currentTimeMillis() - transportStart,
                ),
            )
            return ProbeOutcome(false, "${transport.uppercase(Locale.ROOT)} connection failed")
        }

        val detail = if (socket is SSLSocket) {
            val protocol = socket.session.protocol
            val peerCn = runCatching {
                val cert = socket.session.peerCertificates.firstOrNull() as? X509Certificate
                cert?.subjectX500Principal?.let { extractCommonName(it) }
            }.getOrNull().orEmpty()
            if (peerCn.isNotBlank()) "$protocol · CN=$peerCn" else protocol
        } else {
            "TCP"
        }

        steps.add(
            TrunkTestStepDto(
                step = "transport",
                status = "ok",
                message = if (transport == "tls") "TLS handshake & certificate verified" else "TCP connected to $targetHost:$targetPort",
                detail = detail,
                durationMs = System.currentTimeMillis() - transportStart,
            ),
        )

        var input = BufferedInputStream(socket.getInputStream())
        try {
            val localIp = socket.localAddress?.hostAddress?.takeUnless { it == "0.0.0.0" || it == "::" } ?: "127.0.0.1"
            val localPort = socket.localPort
            return executeSipExchange(
                transport = transport,
                authMode = authMode,
                targetHost = targetHost,
                targetPort = targetPort,
                localHost = localIp,
                localPort = localPort,
                registrarDomain = registrarDomain,
                useOutboundProxy = useOutboundProxy,
                username = username,
                authUsername = authUsername,
                password = password,
                steps = steps,
                sendAndRead = { raw, callId ->
                    val out = socket.getOutputStream()
                    out.write(raw.toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    readStreamFinalResponse(input, callId)
                },
                reconnect = {
                    runCatching { socket.close() }
                    socket = openStreamSocket(transport, targetHost, targetAddress, targetPort)
                    input = BufferedInputStream(socket.getInputStream())
                },
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun openStreamSocket(
        transport: String,
        targetHost: String,
        targetAddress: InetAddress,
        targetPort: Int,
    ): Socket {
        val rawSocket = Socket()
        try {
            rawSocket.soTimeout = SOCKET_TIMEOUT_MS
            rawSocket.tcpNoDelay = true
            rawSocket.connect(InetSocketAddress(targetAddress, targetPort), SOCKET_TIMEOUT_MS)
            if (transport != "tls") {
                return rawSocket
            }
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val sslSocket = factory.createSocket(rawSocket, targetHost, targetPort, true) as SSLSocket
            sslSocket.soTimeout = SOCKET_TIMEOUT_MS
            val params = sslSocket.sslParameters
            params.endpointIdentificationAlgorithm = "HTTPS"
            if (!isIpLiteral(targetHost)) {
                params.serverNames = listOf(SNIHostName(targetHost))
            }
            sslSocket.sslParameters = params
            sslSocket.startHandshake()
            return sslSocket
        } catch (e: Exception) {
            runCatching { rawSocket.close() }
            throw e
        }
    }

    private fun executeSipExchange(
        transport: String,
        authMode: String,
        targetHost: String,
        targetPort: Int,
        localHost: String,
        localPort: Int,
        registrarDomain: String,
        useOutboundProxy: Boolean,
        username: String,
        authUsername: String,
        password: String,
        steps: MutableList<TrunkTestStepDto>,
        sendAndRead: (String, String) -> SipResponse,
        reconnect: () -> Unit,
    ): ProbeOutcome {
        val sipStart = System.currentTimeMillis()
        val method = if (authMode == "REGISTRATION") "REGISTER" else "OPTIONS"
        val callId = "${randomHex(16)}@simplepbx-probe"
        val fromTag = randomHex(8)
        val uriDomain = AsteriskSanitizer.formatSipUriHost(registrarDomain)
        val requestUri = if (method == "REGISTER") {
            if (targetPort != 5060) "sip:$uriDomain:$targetPort" else "sip:$uriDomain"
        } else {
            "sip:${AsteriskSanitizer.formatSipUriHost(targetHost)}:$targetPort"
        }
        val aorUri = if (authMode == "REGISTRATION") "sip:$username@$uriDomain" else "sip:probe@$uriDomain"
        val routeHeader = if (useOutboundProxy) {
            val proxyHost = AsteriskSanitizer.formatSipUriHost(targetHost)
            val transportParam = if (transport != "udp") ";transport=$transport" else ""
            "sip:$proxyHost:$targetPort;lr$transportParam"
        } else {
            null
        }

        val firstResp = try {
            val msg = buildSipRequest(
                method = method,
                requestUri = requestUri,
                aorUri = aorUri,
                fromTag = fromTag,
                callId = callId,
                cseq = 1,
                transport = transport,
                localHost = localHost,
                localPort = localPort,
                routeUri = routeHeader,
                authHeaderName = null,
                authHeaderValue = null,
                expiresZero = method == "REGISTER",
            )
            sendAndRead(msg, callId)
        } catch (e: SocketTimeoutException) {
            steps.add(
                TrunkTestStepDto(
                    step = "sip",
                    status = "error",
                    message = "No SIP response received (timeout after ${SOCKET_TIMEOUT_MS / 1000}s)",
                    detail = "$method $requestUri",
                    durationMs = System.currentTimeMillis() - sipStart,
                ),
            )
            return ProbeOutcome(false, "SIP timeout")
        } catch (e: Exception) {
            steps.add(
                TrunkTestStepDto(
                    step = "sip",
                    status = "error",
                    message = "SIP request failed",
                    detail = e.message.orEmpty().take(200),
                    durationMs = System.currentTimeMillis() - sipStart,
                ),
            )
            return ProbeOutcome(false, "SIP request failed")
        }

        val finalResp = if (method == "REGISTER" && (firstResp.statusCode == 401 || firstResp.statusCode == 407)) {
            val isProxy = firstResp.statusCode == 407
            val challengeHeader = firstResp.firstHeader(if (isProxy) "proxy-authenticate" else "www-authenticate")
            val challenge = challengeHeader?.let { parseDigestChallenge(it) }
            if (challenge == null) {
                steps.add(
                    TrunkTestStepDto(
                        step = "sip",
                        status = "error",
                        message = "Server returned ${firstResp.statusCode} ${firstResp.reasonPhrase} without supported Digest challenge",
                        detail = "SIP ${firstResp.statusCode}",
                        durationMs = System.currentTimeMillis() - sipStart,
                    ),
                )
                return ProbeOutcome(false, "Unsupported auth challenge", firstResp.statusCode, firstResp.reasonPhrase)
            }

            val authValue = buildDigestHeader(
                challenge = challenge,
                method = method,
                digestUri = requestUri,
                username = authUsername,
                password = password,
            ) ?: run {
                steps.add(
                    TrunkTestStepDto(
                        step = "sip",
                        status = "error",
                        message = "Unsupported Digest algorithm: ${challenge.algorithm}",
                        detail = "SIP ${firstResp.statusCode}",
                        durationMs = System.currentTimeMillis() - sipStart,
                    ),
                )
                return ProbeOutcome(false, "Unsupported Digest algorithm", firstResp.statusCode, firstResp.reasonPhrase)
            }

            val authMsg = buildSipRequest(
                method = method,
                requestUri = requestUri,
                aorUri = aorUri,
                fromTag = fromTag,
                callId = callId,
                cseq = 2,
                transport = transport,
                localHost = localHost,
                localPort = localPort,
                routeUri = routeHeader,
                authHeaderName = if (isProxy) "Proxy-Authorization" else "Authorization",
                authHeaderValue = authValue,
                expiresZero = true,
            )

            try {
                try {
                    sendAndRead(authMsg, callId)
                } catch (_: Exception) {
                    reconnect()
                    sendAndRead(authMsg, callId)
                }
            } catch (e: SocketTimeoutException) {
                steps.add(
                    TrunkTestStepDto(
                        step = "sip",
                        status = "error",
                        message = "Timed out waiting for authenticated SIP response",
                        detail = "SIP ${firstResp.statusCode} challenge received",
                        durationMs = System.currentTimeMillis() - sipStart,
                    ),
                )
                return ProbeOutcome(false, "SIP auth timeout", firstResp.statusCode, firstResp.reasonPhrase)
            } catch (e: Exception) {
                steps.add(
                    TrunkTestStepDto(
                        step = "sip",
                        status = "error",
                        message = "Authenticated SIP REGISTER failed",
                        detail = e.message.orEmpty().take(200),
                        durationMs = System.currentTimeMillis() - sipStart,
                    ),
                )
                return ProbeOutcome(false, "SIP auth failed")
            }
        } else {
            firstResp
        }

        val code = finalResp.statusCode
        val reason = finalResp.reasonPhrase
        val duration = System.currentTimeMillis() - sipStart
        return if (authMode == "IP_AUTH" && code in 200..699) {
            steps.add(
                TrunkTestStepDto(
                    step = "sip",
                    status = "ok",
                    message = "Peer responded to SIP OPTIONS ($code $reason)",
                    detail = "SIP $code $reason",
                    durationMs = duration,
                ),
            )
            ProbeOutcome(true, "SIP $code $reason", code, reason)
        } else if (code in 200..299) {
            steps.add(
                TrunkTestStepDto(
                    step = "sip",
                    status = "ok",
                    message = "SIP REGISTER authentication succeeded ($code $reason)",
                    detail = "SIP $code $reason",
                    durationMs = duration,
                ),
            )
            ProbeOutcome(true, "SIP $code $reason", code, reason)
        } else if (code == 401 || code == 403) {
            steps.add(
                TrunkTestStepDto(
                    step = "sip",
                    status = "error",
                    message = "Authentication rejected ($code $reason) — check SIP-ID, auth username, and password",
                    detail = "SIP $code $reason",
                    durationMs = duration,
                ),
            )
            ProbeOutcome(false, "SIP $code $reason", code, reason)
        } else {
            steps.add(
                TrunkTestStepDto(
                    step = "sip",
                    status = "error",
                    message = "Unexpected SIP response ($code $reason)",
                    detail = "SIP $code $reason",
                    durationMs = duration,
                ),
            )
            ProbeOutcome(false, "SIP $code $reason", code, reason)
        }
    }

    private suspend fun checkAsteriskReadiness(
        transport: String,
        mediaEncryption: String,
        steps: MutableList<TrunkTestStepDto>,
    ) {
        val start = System.currentTimeMillis()
        if (!ami.connected.value) {
            steps.add(
                TrunkTestStepDto(
                    step = "asterisk",
                    status = "warn",
                    message = "AMI is disconnected — skipped local Asterisk TLS/SRTP check",
                    durationMs = System.currentTimeMillis() - start,
                ),
            )
            return
        }

        val issues = mutableListOf<String>()
        var hasError = false
        val details = mutableListOf<String>()

        if (transport == "tls") {
            val out = runCatching { ami.sendCommand("pjsip show transport transport-tls") }.getOrDefault("")
            if (out.contains("transport-tls", ignoreCase = true) && !out.contains("Unable to find", ignoreCase = true)) {
                details.add("transport-tls active")
            } else {
                issues.add("Asterisk transport-tls is not active (apply config or restart Asterisk)")
            }
        } else {
            details.add("transport-$transport")
        }

        if (mediaEncryption == "sdes") {
            val out = runCatching { ami.sendCommand("module show like res_srtp") }.getOrDefault("")
            if (out.contains("res_srtp.so", ignoreCase = true) && out.contains("Running", ignoreCase = true)) {
                details.add("res_srtp running")
            } else {
                hasError = true
                issues.add("Asterisk module res_srtp.so is not loaded (required for SRTP)")
            }
        }

        steps.add(
            TrunkTestStepDto(
                step = "asterisk",
                status = when {
                    hasError -> "error"
                    issues.isNotEmpty() -> "warn"
                    else -> "ok"
                },
                message = if (issues.isEmpty()) "Asterisk is ready for this trunk configuration" else issues.joinToString("; "),
                detail = details.joinToString(" · "),
                durationMs = System.currentTimeMillis() - start,
            ),
        )
    }

    private fun buildSipRequest(
        method: String,
        requestUri: String,
        aorUri: String,
        fromTag: String,
        callId: String,
        cseq: Int,
        transport: String,
        localHost: String,
        localPort: Int,
        routeUri: String?,
        authHeaderName: String?,
        authHeaderValue: String?,
        expiresZero: Boolean,
    ): String = buildString {
        val branch = "z9hG4bK${randomHex(12)}"
        val transportUpper = transport.uppercase(Locale.ROOT)
        val safeLocalHost = AsteriskSanitizer.formatSipUriHost(localHost)
        append("$method $requestUri SIP/2.0\r\n")
        append("Via: SIP/2.0/$transportUpper $safeLocalHost:$localPort;branch=$branch;rport\r\n")
        append("Max-Forwards: 70\r\n")
        if (routeUri != null) {
            append("Route: <$routeUri>\r\n")
        }
        append("From: <$aorUri>;tag=$fromTag\r\n")
        append("To: <$aorUri>\r\n")
        append("Call-ID: $callId\r\n")
        append("CSeq: $cseq $method\r\n")
        if (expiresZero) {
            val contactHost = "$safeLocalHost:$localPort"
            val contactParams = if (transport != "udp") ";transport=$transport" else ""
            append("Contact: <sip:probe@$contactHost$contactParams>;expires=0\r\n")
            append("Expires: 0\r\n")
        }
        if (authHeaderName != null && authHeaderValue != null) {
            append("$authHeaderName: $authHeaderValue\r\n")
        }
        append("User-Agent: SimplePBX-Probe/1.0\r\n")
        append("Allow: INVITE, ACK, CANCEL, OPTIONS, BYE\r\n")
        append("Content-Length: 0\r\n\r\n")
    }

    private fun readUdpFinalResponse(socket: DatagramSocket, expectedCallId: String): SipResponse {
        val buf = ByteArray(16 * 1024)
        var provisionalCount = 0
        while (provisionalCount <= MAX_PROVISIONAL_RESPONSES) {
            val packet = DatagramPacket(buf, buf.size)
            socket.receive(packet)
            val text = String(packet.data, packet.offset, packet.length, StandardCharsets.UTF_8)
            val resp = parseSipResponse(text) ?: continue
            val respCallId = resp.firstHeader("call-id") ?: resp.firstHeader("i")
            if (respCallId != null && respCallId != expectedCallId) continue
            if (resp.statusCode in 100..199) {
                provisionalCount++
                continue
            }
            return resp
        }
        throw IllegalStateException("Too many provisional SIP responses")
    }

    private fun readStreamFinalResponse(input: BufferedInputStream, expectedCallId: String): SipResponse {
        var provisionalCount = 0
        while (provisionalCount <= MAX_PROVISIONAL_RESPONSES) {
            val headerBytes = ByteArrayOutputStream()
            var matchState = 0
            while (true) {
                val b = input.read()
                if (b == -1) throw IllegalStateException("Connection closed by remote SIP server")
                headerBytes.write(b)
                if (headerBytes.size() > MAX_HEADER_BYTES) {
                    throw IllegalStateException("SIP response headers exceed 16 KB limit")
                }
                matchState = when {
                    matchState == 0 && b == '\r'.code -> 1
                    matchState == 1 && b == '\n'.code -> 2
                    matchState == 2 && b == '\r'.code -> 3
                    matchState == 3 && b == '\n'.code -> 4
                    b == '\r'.code -> 1
                    else -> 0
                }
                if (matchState == 4) break
            }

            val headerText = headerBytes.toString(StandardCharsets.UTF_8)
            val resp = parseSipResponse(headerText)
                ?: throw IllegalStateException("Malformed SIP response from server")

            val contentLength = (resp.firstHeader("content-length") ?: resp.firstHeader("l"))
                ?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            if (contentLength > MAX_BODY_BYTES) {
                throw IllegalStateException("SIP response body exceeds 64 KB limit")
            }
            if (contentLength > 0) {
                var remaining = contentLength
                val sink = ByteArray(4096)
                while (remaining > 0) {
                    val read = input.read(sink, 0, minOf(remaining, sink.size))
                    if (read == -1) break
                    remaining -= read
                }
            }

            val respCallId = resp.firstHeader("call-id") ?: resp.firstHeader("i")
            if (respCallId != null && respCallId != expectedCallId) continue
            if (resp.statusCode in 100..199) {
                provisionalCount++
                continue
            }
            return resp
        }
        throw IllegalStateException("Too many provisional SIP responses")
    }

    private fun parseSipResponse(raw: String): SipResponse? {
        val headerSection = raw.substringBefore("\r\n\r\n")
        val lines = headerSection.split("\r\n")
        if (lines.isEmpty()) return null
        val startLine = lines.first().trim()
        val match = STATUS_LINE_REGEX.matchEntire(startLine) ?: return null
        val code = match.groupValues[1].toIntOrNull() ?: return null
        val reason = match.groupValues[2].trim()
        val headers = mutableMapOf<String, MutableList<String>>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim().lowercase(Locale.ROOT)
            val value = line.substring(idx + 1).trim()
            headers.getOrPut(key) { mutableListOf() }.add(value)
        }
        return SipResponse(code, reason, headers)
    }

    private fun parseDigestChallenge(headerValue: String): DigestChallenge? {
        val trimmed = headerValue.trim()
        if (!trimmed.startsWith("Digest ", ignoreCase = true)) return null
        val paramsRaw = trimmed.substring(7)
        val params = mutableMapOf<String, String>()
        var i = 0
        while (i < paramsRaw.length) {
            while (i < paramsRaw.length && (paramsRaw[i] == ' ' || paramsRaw[i] == '\t' || paramsRaw[i] == ',')) i++
            val eqIdx = paramsRaw.indexOf('=', i)
            if (eqIdx <= i) break
            val key = paramsRaw.substring(i, eqIdx).trim().lowercase(Locale.ROOT)
            i = eqIdx + 1
            while (i < paramsRaw.length && paramsRaw[i] == ' ') i++
            val value = if (i < paramsRaw.length && paramsRaw[i] == '"') {
                i++
                val sb = StringBuilder()
                while (i < paramsRaw.length) {
                    val ch = paramsRaw[i++]
                    if (ch == '\\' && i < paramsRaw.length) {
                        sb.append(paramsRaw[i++])
                    } else if (ch == '"') {
                        break
                    } else {
                        sb.append(ch)
                    }
                }
                sb.toString()
            } else {
                val endIdx = paramsRaw.indexOf(',', i).let { if (it == -1) paramsRaw.length else it }
                val token = paramsRaw.substring(i, endIdx).trim()
                i = endIdx
                token
            }
            params[key] = value
        }
        val realm = params["realm"] ?: return null
        val nonce = params["nonce"] ?: return null
        val qop = params["qop"]?.split(",")?.map { it.trim().lowercase(Locale.ROOT) }
            ?.firstOrNull { it == "auth" }
        return DigestChallenge(
            realm = realm,
            nonce = nonce,
            qop = qop,
            opaque = params["opaque"],
            algorithm = params["algorithm"]?.trim()?.uppercase(Locale.ROOT) ?: "MD5",
        )
    }

    private fun buildDigestHeader(
        challenge: DigestChallenge,
        method: String,
        digestUri: String,
        username: String,
        password: String,
    ): String? {
        val jcaAlg = when (challenge.algorithm) {
            "MD5" -> "MD5"
            "SHA-256" -> "SHA-256"
            "SHA-512-256" -> "SHA-512/256"
            else -> return null
        }
        val ha1 = digestHex(jcaAlg, "$username:${challenge.realm}:$password")
        val ha2 = digestHex(jcaAlg, "$method:$digestUri")
        val nc = "00000001"
        val cnonce = randomHex(8)
        val response = if (challenge.qop == "auth") {
            digestHex(jcaAlg, "$ha1:${challenge.nonce}:$nc:$cnonce:auth:$ha2")
        } else {
            digestHex(jcaAlg, "$ha1:${challenge.nonce}:$ha2")
        }
        return buildString {
            append("Digest ")
            append("username=\"${escapeQuoted(username)}\", ")
            append("realm=\"${escapeQuoted(challenge.realm)}\", ")
            append("nonce=\"${escapeQuoted(challenge.nonce)}\", ")
            append("uri=\"${escapeQuoted(digestUri)}\", ")
            append("response=\"$response\", ")
            append("algorithm=${challenge.algorithm}")
            if (challenge.qop == "auth") {
                append(", qop=auth, nc=$nc, cnonce=\"$cnonce\"")
            }
            if (!challenge.opaque.isNullOrEmpty()) {
                append(", opaque=\"${escapeQuoted(challenge.opaque)}\"")
            }
        }
    }

    private fun digestHex(jcaAlgorithm: String, value: String): String {
        val digest = MessageDigest.getInstance(jcaAlgorithm).digest(value.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun escapeQuoted(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun isAllowedAddress(addr: InetAddress): Boolean {
        if (addr.isLinkLocalAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) return false
        if (!allowLoopback && addr.isLoopbackAddress) return false
        return true
    }

    private fun isIpLiteral(host: String): Boolean =
        IPV4_REGEX.matches(host) || host.contains(':')

    private fun extractCommonName(principal: X500Principal): String {
        val rfc = principal.getName(X500Principal.RFC2253)
        return Regex("(?:^|,)CN=([^,]+)").find(rfc)?.groupValues?.get(1)?.trim().orEmpty()
    }

    private fun parseTargetHostPort(outboundProxy: String, host: String, defaultPort: Int): Pair<String, Int> {
        if (outboundProxy.isBlank()) return host to defaultPort
        val raw = outboundProxy.trim().removePrefix("sip:").removePrefix("sips:").substringBefore(';')
        if (raw.startsWith("[")) {
            val closeIdx = raw.indexOf(']')
            val ipv6 = raw.substring(1, closeIdx)
            val rest = raw.substring(closeIdx + 1)
            val port = if (rest.startsWith(":")) rest.substring(1).toIntOrNull() ?: defaultPort else defaultPort
            return ipv6 to port
        }
        val colonCount = raw.count { it == ':' }
        if (colonCount == 1) {
            val idx = raw.lastIndexOf(':')
            val h = raw.substring(0, idx)
            val p = raw.substring(idx + 1).toIntOrNull() ?: defaultPort
            return h to p
        }
        return raw to defaultPort
    }

    companion object {
        private val ALLOWED_AUTH_MODES = setOf("REGISTRATION", "IP_AUTH")
        private val ALLOWED_TRANSPORTS = setOf("udp", "tcp", "tls")
        private val ALLOWED_MEDIA_ENCRYPTION = setOf("none", "sdes")
        private val STATUS_LINE_REGEX = Regex("^SIP/2\\.0\\s+(\\d{3})\\s*(.*)$")
        private val IPV4_REGEX = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")
        private const val SOCKET_TIMEOUT_MS = 4_000
        private const val MAX_PROVISIONAL_RESPONSES = 5
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_BODY_BYTES = 64 * 1024
    }
}
