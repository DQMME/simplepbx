package dev.simplepbx.services

import dev.simplepbx.domain.DetectedNetworkDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

class PublicIpDetector(
    private val enabled: Boolean = true,
    private val endpoints: List<URI> = DEFAULT_ENDPOINTS,
    private val fetcher: suspend (URI) -> String? = ::defaultFetch,
) {
    private val logger = LoggerFactory.getLogger(PublicIpDetector::class.java)

    suspend fun detect(): DetectedNetworkDto {
        val now = Instant.now().toString()
        if (!enabled) {
            return DetectedNetworkDto(externalIp = null, source = null, detectedAt = now)
        }
        for (endpoint in endpoints) {
            val raw = runCatching { fetcher(endpoint) }
                .onFailure { logger.debug("Public IP lookup via {} failed: {}", endpoint.host, it.message) }
                .getOrNull()
                ?.trim()
                ?: continue
            if (isPublicIpv4(raw)) {
                return DetectedNetworkDto(
                    externalIp = raw,
                    source = endpoint.host,
                    detectedAt = now,
                )
            }
        }
        return DetectedNetworkDto(externalIp = null, source = null, detectedAt = now)
    }

    companion object {
        private val IPV4_REGEX = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")
        private const val MAX_RESPONSE_BYTES = 64

        val DEFAULT_ENDPOINTS: List<URI> = listOf(
            URI.create("https://api4.ipify.org"),
            URI.create("https://ipv4.icanhazip.com"),
            URI.create("https://ifconfig.me/ip"),
        )

        private val httpClient: HttpClient by lazy {
            HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(2_500))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build()
        }

        fun isPublicIpv4(candidate: String): Boolean {
            if (!IPV4_REGEX.matches(candidate)) return false
            val octets = candidate.split('.').map { it.toInt() }
            val a = octets[0]
            val b = octets[1]
            return when {
                a == 0 -> false // 0.0.0.0/8
                a == 10 -> false // 10.0.0.0/8
                a == 100 && b in 64..127 -> false // 100.64.0.0/10 CGNAT
                a == 127 -> false // 127.0.0.0/8 loopback
                a == 169 && b == 254 -> false // 169.254.0.0/16 link-local
                a == 172 && b in 16..31 -> false // 172.16.0.0/12 private
                a == 192 && b == 168 -> false // 192.168.0.0/16 private
                a in 224..239 -> false // multicast
                a >= 240 -> false // reserved / broadcast
                else -> true
            }
        }

        private suspend fun defaultFetch(uri: URI): String? = withContext(Dispatchers.IO) {
            val req = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(3))
                .header("Accept", "text/plain")
                .header("User-Agent", "SimplePBX/1.0")
                .GET()
                .build()
            val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream())
            if (resp.statusCode() !in 200..299) return@withContext null
            resp.body().use { input ->
                val buf = ByteArray(MAX_RESPONSE_BYTES)
                val read = input.readNBytes(buf, 0, buf.size)
                if (read <= 0) null else String(buf, 0, read, Charsets.US_ASCII)
            }
        }
    }
}
