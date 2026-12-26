package dev.simplepbx

import dev.simplepbx.asterisk.NoopAmiGateway
import dev.simplepbx.asterisk.TrunkConnectionTester
import dev.simplepbx.domain.TrunkTestRequest
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TrunkConnectionTesterTest {
    private fun md5(input: String): String =
        MessageDigest.getInstance("MD5")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun startMockUdpRegistrar(expectedUser: String, expectedPassword: String): Pair<DatagramSocket, Thread> {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val realm = "sipgate.test"
        val nonce = "testnonce12345"
        val t = thread(isDaemon = true) {
            val buf = ByteArray(8192)
            while (!socket.isClosed) {
                val pkt = try {
                    DatagramPacket(buf, buf.size).also { socket.receive(it) }
                } catch (_: Exception) {
                    break
                }
                val raw = String(pkt.data, pkt.offset, pkt.length, StandardCharsets.UTF_8)
                val headers = raw.split("\r\n").drop(1)
                    .filter { it.contains(':') }
                    .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
                val firstLine = raw.substringBefore("\r\n")
                val method = firstLine.substringBefore(' ')
                val uri = firstLine.substringAfter(' ').substringBefore(' ')
                val via = headers["via"].orEmpty()
                val from = headers["from"].orEmpty()
                val to = headers["to"].orEmpty()
                val callId = headers["call-id"].orEmpty()
                val cseq = headers["cseq"].orEmpty()
                val auth = headers["authorization"]

                val response = if (auth == null) {
                    buildString {
                        append("SIP/2.0 401 Unauthorized\r\n")
                        append("Via: $via\r\n")
                        append("From: $from\r\n")
                        append("To: $to;tag=srvtag1\r\n")
                        append("Call-ID: $callId\r\n")
                        append("CSeq: $cseq\r\n")
                        append("WWW-Authenticate: Digest realm=\"$realm\", nonce=\"$nonce\", qop=\"auth\", algorithm=MD5\r\n")
                        append("Content-Length: 0\r\n\r\n")
                    }
                } else {
                    val ha1 = md5("$expectedUser:$realm:$expectedPassword")
                    val ha2 = md5("$method:$uri")
                    val cnonce = Regex("cnonce=\"([^\"]+)\"").find(auth)?.groupValues?.get(1).orEmpty()
                    val nc = Regex("nc=([^,\\s]+)").find(auth)?.groupValues?.get(1).orEmpty()
                    val clientResp = Regex("response=\"([^\"]+)\"").find(auth)?.groupValues?.get(1).orEmpty()
                    val expectedResp = md5("$ha1:$nonce:$nc:$cnonce:auth:$ha2")
                    val statusLine = if (clientResp == expectedResp) "SIP/2.0 200 OK" else "SIP/2.0 403 Forbidden"
                    buildString {
                        append("$statusLine\r\n")
                        append("Via: $via\r\n")
                        append("From: $from\r\n")
                        append("To: $to;tag=srvtag2\r\n")
                        append("Call-ID: $callId\r\n")
                        append("CSeq: $cseq\r\n")
                        append("Content-Length: 0\r\n\r\n")
                    }
                }
                val out = response.toByteArray(StandardCharsets.UTF_8)
                socket.send(DatagramPacket(out, out.size, pkt.address, pkt.port))
            }
        }
        return socket to t
    }

    private fun startMockTcpOptionsServer(): Pair<ServerSocket, Thread> {
        val server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val t = thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                client.use { sock ->
                    val input = BufferedInputStream(sock.getInputStream())
                    val buf = ByteArrayOutputStream()
                    var state = 0
                    while (true) {
                        val b = input.read()
                        if (b == -1) return@use
                        buf.write(b)
                        state = when {
                            state == 0 && b == '\r'.code -> 1
                            state == 1 && b == '\n'.code -> 2
                            state == 2 && b == '\r'.code -> 3
                            state == 3 && b == '\n'.code -> 4
                            b == '\r'.code -> 1
                            else -> 0
                        }
                        if (state == 4) break
                    }
                    val raw = buf.toString(StandardCharsets.UTF_8)
                    val headers = raw.split("\r\n").drop(1)
                        .filter { it.contains(':') }
                        .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
                    val response = buildString {
                        append("SIP/2.0 200 OK\r\n")
                        append("Via: ${headers["via"].orEmpty()}\r\n")
                        append("From: ${headers["from"].orEmpty()}\r\n")
                        append("To: ${headers["to"].orEmpty()};tag=opt1\r\n")
                        append("Call-ID: ${headers["call-id"].orEmpty()}\r\n")
                        append("CSeq: ${headers["cseq"].orEmpty()}\r\n")
                        append("Content-Length: 0\r\n\r\n")
                    }
                    sock.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                    sock.getOutputStream().flush()
                }
            }
        }
        return server to t
    }

    @Test
    fun `UDP REGISTER with Digest auth succeeds with valid credentials`() = runTest {
        val (sock, thread) = startMockUdpRegistrar("3990793t0", "ValidTestPw!")
        try {
            val tester = TrunkConnectionTester(NoopAmiGateway(), allowLoopback = true)
            val res = tester.test(
                TrunkTestRequest(
                    authMode = "REGISTRATION",
                    host = "127.0.0.1",
                    port = sock.localPort,
                    transport = "udp",
                    username = "3990793t0",
                    password = "ValidTestPw!", // secret-scan:allow
                ),
            )
            assertTrue(res.ok, "Expected ok=true, got: $res")
            assertEquals(200, res.sipStatusCode)
            assertTrue(res.steps.any { it.step == "sip" && it.status == "ok" })
            assertFalse(res.toString().contains("ValidTestPw!"))
        } finally {
            sock.close()
            thread.join(2_000)
        }
    }

    @Test
    fun `UDP REGISTER with wrong password returns 403 and never leaks password`() = runTest {
        val (sock, thread) = startMockUdpRegistrar("3990793t0", "RightPassword!")
        try {
            val tester = TrunkConnectionTester(NoopAmiGateway(), allowLoopback = true)
            val res = tester.test(
                TrunkTestRequest(
                    authMode = "REGISTRATION",
                    host = "127.0.0.1",
                    port = sock.localPort,
                    transport = "udp",
                    username = "3990793t0",
                    password = "WrongPassword123", // secret-scan:allow
                ),
            )
            assertFalse(res.ok)
            assertEquals(403, res.sipStatusCode)
            assertFalse(res.toString().contains("WrongPassword123"))
            assertFalse(res.toString().contains("RightPassword!"))
        } finally {
            sock.close()
            thread.join(2_000)
        }
    }

    @Test
    fun `TCP IP_AUTH OPTIONS succeeds`() = runTest {
        val (server, thread) = startMockTcpOptionsServer()
        try {
            val tester = TrunkConnectionTester(NoopAmiGateway(), allowLoopback = true)
            val res = tester.test(
                TrunkTestRequest(
                    authMode = "IP_AUTH",
                    host = "127.0.0.1",
                    port = server.localPort,
                    transport = "tcp",
                ),
            )
            assertTrue(res.ok, "Expected ok=true, got: $res")
            assertEquals(200, res.sipStatusCode)
            assertTrue(res.steps.any { it.step == "transport" && it.status == "ok" })
        } finally {
            server.close()
            thread.join(2_000)
        }
    }

    @Test
    fun `SSRF guard blocks loopback and link-local addresses by default`() = runTest {
        val tester = TrunkConnectionTester(NoopAmiGateway(), allowLoopback = false)

        val loopbackRes = tester.test(
            TrunkTestRequest(
                authMode = "IP_AUTH",
                host = "127.0.0.1",
                port = 5060,
                transport = "udp",
            ),
        )
        assertFalse(loopbackRes.ok)
        assertTrue(loopbackRes.steps.any { it.step == "dns" && it.status == "error" })

        val metaRes = tester.test(
            TrunkTestRequest(
                authMode = "IP_AUTH",
                host = "169.254.169.254",
                port = 5060,
                transport = "udp",
            ),
        )
        assertFalse(metaRes.ok)
        assertTrue(metaRes.steps.any { it.step == "dns" && it.status == "error" })
    }
}
