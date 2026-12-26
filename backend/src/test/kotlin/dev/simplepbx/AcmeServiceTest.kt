package dev.simplepbx

import dev.simplepbx.asterisk.NoopAmiGateway
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.AcmeProviderCatalog
import dev.simplepbx.domain.AcmeTriggerRequest
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.UpdateAcmeConfigRequest
import dev.simplepbx.services.AcmeService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AcmeServiceTest {
    @TempDir
    lateinit var tempDir: Path

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private fun buildService(): Pair<AcmeService, AppConfig> {
        val cfg = AppConfig(
            port = 8080,
            dataDir = tempDir,
            asteriskConfDir = tempDir.resolve("asterisk/simplepbx"),
            asteriskKeysDir = tempDir.resolve("asterisk/keys"),
            acmeStateDir = tempDir.resolve("acme"),
            soundsDir = tempDir.resolve("asterisk/sounds/custom"),
            mohDir = tempDir.resolve("asterisk/moh"),
            voicemailDir = tempDir.resolve("asterisk/voicemail"),
            jwtSecret = "0123456789abcdef0123456789abcdef0123456789abcdef",
            cookieSecure = false,
            trustForwardedHeaders = false,
            publicOrigins = emptySet(),
            asteriskAmiHost = "127.0.0.1",
            asteriskAmiPort = 5038,
            asteriskAmiUser = "simplepbx",
            asteriskAmiSecret = "test-secret-value-12345",
            asteriskHttpHost = "127.0.0.1",
            asteriskHttpPort = 8088,
            asteriskAmiEnabled = false,
            rateLimitMax = 10,
            detectPublicIp = false,
        )
        val db = DatabaseFactory(cfg.dbFile).also { it.init() }
        return AcmeService(cfg, db, NoopAmiGateway(), json) to cfg
    }

    @Test
    fun `catalog exposes Netcup, Cloudflare, Hetzner Cloud, IONOS, and custom`() {
        val ids = AcmeProviderCatalog.all.map { it.id }
        assertEquals(listOf("netcup", "cloudflare", "hetzner", "ionos", "custom"), ids)
        assertEquals("dns_netcup", AcmeProviderCatalog.byId("netcup")?.dnsHook)
        assertEquals("dns_cf", AcmeProviderCatalog.byId("cloudflare")?.dnsHook)
        assertEquals("dns_hetznercloud", AcmeProviderCatalog.byId("hetzner")?.dnsHook)
        assertEquals("dns_ionos", AcmeProviderCatalog.byId("ionos")?.dnsHook)
        assertTrue(AcmeProviderCatalog.byId("custom")!!.supportsCustomHook)
    }

    @Test
    fun `validates domains, hooks, and rejects dangerous env var keys`() {
        assertEquals("pbx.example.com", AcmeService.validateAcmeDomain("PBX.Example.Com"))
        assertEquals("*.example.com", AcmeService.validateAcmeDomain("*.example.com"))
        assertFailsWith<ApiException.BadRequest> { AcmeService.validateAcmeDomain("localhost") }
        assertFailsWith<ApiException.BadRequest> { AcmeService.validateAcmeDomain("-bad.example.com") }

        assertEquals("dns_hetznercloud", AcmeService.validateDnsHook("dns_hetznercloud"))
        assertFailsWith<ApiException.BadRequest> { AcmeService.validateDnsHook("cf") }
        assertFailsWith<ApiException.BadRequest> { AcmeService.validateDnsHook("dns_bad;rm") }

        assertEquals("HETZNER_TOKEN", AcmeService.validateEnvKey("HETZNER_TOKEN"))
        assertFailsWith<ApiException.BadRequest> { AcmeService.validateEnvKey("LD_PRELOAD") }
        assertFailsWith<ApiException.BadRequest> { AcmeService.validateEnvKey("PATH") }
        assertFailsWith<ApiException.BadRequest> { AcmeService.validateEnvKey("HOME") }
    }

    @Test
    fun `encrypts credentials, masks them in overview, and requires online worker to trigger`() = runBlocking {
        val (service, cfg) = buildService()
        val secretVal = "super-secret-netcup-rest-key-123456" // secret-scan:allow

        val saved = service.updateConfig(
            UpdateAcmeConfigRequest(
                enabled = true,
                domain = "pbx.example.com",
                email = "admin@example.com",
                provider = "netcup",
                dnsHook = "dns_netcup",
                dnsSleepSeconds = 300,
                credentials = mapOf("NC_Apikey" to secretVal),
            ),
        )
        assertEquals(listOf("NC_Apikey"), saved.configuredCredentialKeys)

        val overview = service.getOverview()
        assertEquals(listOf("NC_Apikey"), overview.config.configuredCredentialKeys)
        assertFalse(overview.toString().contains(secretVal))
        assertFalse(overview.worker.online)

        // Trigger while worker offline must fail with 503
        assertFailsWith<ApiException.ServiceUnavailable> {
            service.trigger(AcmeTriggerRequest(action = "issue", forceStaging = true))
        }

        // Write fresh heartbeat -> trigger succeeds and writes request.json
        Files.createDirectories(cfg.acmeStateDir)
        Files.writeString(
            cfg.acmeStateDir.resolve("heartbeat.json"),
            """{"ts":"${Instant.now()}","version":"v3.1.8","busy":false,"availableHooks":["dns_netcup","dns_cf"]}""",
        )
        val triggered = service.trigger(AcmeTriggerRequest(action = "issue", forceStaging = true))
        assertTrue(triggered.worker.online)
        assertTrue(Files.exists(cfg.acmeStateDir.resolve("request.json")))
        val reqText = Files.readString(cfg.acmeStateDir.resolve("request.json"))
        assertTrue(reqText.contains("\"forceStaging\":true"))
    }
}
