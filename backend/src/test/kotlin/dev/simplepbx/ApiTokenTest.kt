package dev.simplepbx

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.asterisk.NoopAmiGateway
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.ApiTokensTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.ApiScopeCatalogResponse
import dev.simplepbx.domain.ApiTokenDto
import dev.simplepbx.domain.CreateApiTokenRequest
import dev.simplepbx.domain.CreateApiTokenResponse
import dev.simplepbx.domain.ExtensionCredentialsDto
import dev.simplepbx.domain.ExtensionDto
import dev.simplepbx.domain.ExtensionRequest
import dev.simplepbx.domain.SetupRequest
import dev.simplepbx.domain.UpdateApiTokenRequest
import dev.simplepbx.domain.WhoamiResponse
import dev.simplepbx.services.BackupService
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ApiTokenTest {
    @TempDir
    lateinit var tempDir: Path

    private val testJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private fun testConfig(rateLimitMax: Int = 10): AppConfig = AppConfig(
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
        rateLimitMax = rateLimitMax,
        detectPublicIp = false,
    )

    @Test
    fun `api token CRUD, scoping, session-only routes, CSRF bypass, and no cookie fallback`() = testApplication {
        val cfg = testConfig(rateLimitMax = 20)
        application {
            configureSimplePbx(cfg, amiOverride = NoopAmiGateway())
        }
        val sessionClient = createClient {
            install(HttpCookies)
            install(ContentNegotiation) { json(testJson) }
        }
        val bareClient = createClient {
            install(ContentNegotiation) { json(testJson) }
        }

        // Bootstrap admin session
        val setupRes = sessionClient.post("/api/auth/setup") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(SetupRequest("admin", "StrongPass!123", "Admin", "de"))
        }
        assertEquals(HttpStatusCode.Created, setupRes.status)

        // Scope catalog available to browser session
        val scopeCatalogRes = sessionClient.get("/api/tokens/scopes")
        assertEquals(HttpStatusCode.OK, scopeCatalogRes.status)
        val catalog = scopeCatalogRes.body<ApiScopeCatalogResponse>()
        assertEquals(18, catalog.scopes.size)
        assertEquals(4, catalog.presets.size)

        // Session whoami
        val sessionWhoami = sessionClient.get("/api/whoami").body<WhoamiResponse>()
        assertEquals("session", sessionWhoami.authType)
        assertEquals("admin", sessionWhoami.username)
        assertEquals(18, sessionWhoami.scopes.size)

        // Past expiry rejected
        val pastRes = sessionClient.post("/api/tokens") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                CreateApiTokenRequest(
                    name = "Past Token",
                    scopes = listOf("extensions:read"),
                    expiresAt = Instant.now().minus(1, ChronoUnit.DAYS).toString(),
                ),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, pastRes.status)

        // Create read-only token
        val readCreated = sessionClient.post("/api/tokens") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(CreateApiTokenRequest("Reader", listOf("extensions:read"), expiresInDays = 30))
        }
        assertEquals(HttpStatusCode.Created, readCreated.status)
        val readResp = readCreated.body<CreateApiTokenResponse>()
        assertTrue(readResp.token.startsWith("spbx_"))
        assertEquals(48, readResp.token.length)
        assertEquals(readResp.token.take(13), readResp.item.prefix)
        assertFalse(readResp.item.expired)

        // List tokens must never expose full secret or hash
        val listRaw = sessionClient.get("/api/tokens").bodyAsText()
        assertFalse(listRaw.contains(readResp.token))
        assertFalse(listRaw.contains("tokenHash"))
        val listed = sessionClient.get("/api/tokens").body<List<ApiTokenDto>>()
        assertEquals(1, listed.size)
        assertEquals("Reader", listed.first().name)

        // Bearer whoami
        val tokenWhoami = bareClient.get("/api/whoami") {
            header(HttpHeaders.Authorization, "Bearer ${readResp.token}")
        }.body<WhoamiResponse>()
        assertEquals("api_token", tokenWhoami.authType)
        assertEquals("Reader", tokenWhoami.tokenName)
        assertEquals(listOf("extensions:read"), tokenWhoami.scopes)

        // Read-only token can list extensions
        val extListRes = bareClient.get("/api/extensions") {
            header(HttpHeaders.Authorization, "Bearer ${readResp.token}")
        }
        assertEquals(HttpStatusCode.OK, extListRes.status)

        // Read-only token cannot create extensions (INSUFFICIENT_SCOPE)
        val deniedWrite = bareClient.post("/api/extensions") {
            header(HttpHeaders.Authorization, "Bearer ${readResp.token}")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "200", name = "Denied"))
        }
        assertEquals(HttpStatusCode.Forbidden, deniedWrite.status)
        assertTrue(deniedWrite.bodyAsText().contains("INSUFFICIENT_SCOPE"))

        // API token rejected on session-only routes
        for (path in listOf("/api/tokens", "/api/tokens/scopes")) {
            val res = bareClient.get(path) {
                header(HttpHeaders.Authorization, "Bearer ${readResp.token}")
            }
            assertEquals(HttpStatusCode.Forbidden, res.status)
            assertTrue(res.bodyAsText().contains("SESSION_REQUIRED"))
        }
        val pwRes = bareClient.post("/api/auth/password") {
            header(HttpHeaders.Authorization, "Bearer ${readResp.token}")
            contentType(ContentType.Application.Json)
            setBody(mapOf("currentPassword" to "x", "newPassword" to "y"))
        }
        assertEquals(HttpStatusCode.Forbidden, pwRes.status)
        assertTrue(pwRes.bodyAsText().contains("SESSION_REQUIRED"))

        // Create write + credentials token
        val writeResp = sessionClient.post("/api/tokens") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(CreateApiTokenRequest("Provisioner", listOf("extensions:write", "extensions:credentials")))
        }.body<CreateApiTokenResponse>()

        // Mutating Bearer request succeeds WITHOUT X-SimplePBX-CSRF
        val createExtRes = bareClient.post("/api/extensions") {
            header(HttpHeaders.Authorization, "Bearer ${writeResp.token}")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "201", name = "API Created"))
        }
        assertEquals(HttpStatusCode.Created, createExtRes.status)
        val ext = createExtRes.body<ExtensionDto>()

        // Read-only token denied on credentials; credentials token allowed
        val credsDenied = bareClient.get("/api/extensions/${ext.id}/credentials") {
            header(HttpHeaders.Authorization, "Bearer ${readResp.token}")
        }
        assertEquals(HttpStatusCode.Forbidden, credsDenied.status)
        assertTrue(credsDenied.bodyAsText().contains("INSUFFICIENT_SCOPE"))

        val credsAllowed = bareClient.get("/api/extensions/${ext.id}/credentials") {
            header(HttpHeaders.Authorization, "Bearer ${writeResp.token}")
        }
        assertEquals(HttpStatusCode.OK, credsAllowed.status)
        assertEquals("201", credsAllowed.body<ExtensionCredentialsDto>().extension)

        // Cookie mutating request STILL requires X-SimplePBX-CSRF
        val cookieNoCsrf = sessionClient.post("/api/extensions") {
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "202", name = "No CSRF"))
        }
        assertEquals(HttpStatusCode.Forbidden, cookieNoCsrf.status)
        assertTrue(cookieNoCsrf.bodyAsText().contains("CSRF_MISSING"))

        // Invalid Bearer header WITH valid session cookie must return 401 (NO fallback to cookie!)
        val noFallback = sessionClient.get("/api/extensions") {
            header(HttpHeaders.Authorization, "Bearer spbx_invalid_token_value")
        }
        assertEquals(HttpStatusCode.Unauthorized, noFallback.status)
        assertTrue(noFallback.bodyAsText().contains("INVALID_API_TOKEN"))

        // Update token name, scopes, and clear expiry
        val updated = sessionClient.patch("/api/tokens/${readResp.item.id}") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(UpdateApiTokenRequest(name = "Reader Renamed", scopes = listOf("extensions:read", "cdrs:read"), clearExpiry = true))
        }.body<ApiTokenDto>()
        assertEquals("Reader Renamed", updated.name)
        assertEquals(listOf("extensions:read", "cdrs:read"), updated.scopes)
        assertEquals(null, updated.expiresAt)

        // Revoke token -> immediate 401
        val delRes = sessionClient.delete("/api/tokens/${readResp.item.id}") {
            header("X-SimplePBX-CSRF", "1")
        }
        assertEquals(HttpStatusCode.OK, delRes.status)
        val afterRevoke = bareClient.get("/api/extensions") {
            header(HttpHeaders.Authorization, "Bearer ${readResp.token}")
        }
        assertEquals(HttpStatusCode.Unauthorized, afterRevoke.status)
    }

    @Test
    fun `expired tokens return 401 TOKEN_EXPIRED and invalid bearer bursts hit 429`() = testApplication {
        val cfg = testConfig(rateLimitMax = 2) // bearer failure limit = maxOf(2*3, 30) = 30
        application {
            configureSimplePbx(cfg, amiOverride = NoopAmiGateway())
        }
        val sessionClient = createClient {
            install(HttpCookies)
            install(ContentNegotiation) { json(testJson) }
        }
        val bareClient = createClient {
            install(ContentNegotiation) { json(testJson) }
        }

        assertEquals(
            HttpStatusCode.Created,
            sessionClient.post("/api/auth/setup") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(SetupRequest("admin", "StrongPass!123", "Admin", "en"))
            }.status,
        )

        val created = sessionClient.post("/api/tokens") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(CreateApiTokenRequest("Expiring Soon", listOf("dashboard:read"), expiresInDays = 7))
        }.body<CreateApiTokenResponse>()

        // Backdate expiry in DB to simulate elapsed time deterministically
        val db = DatabaseFactory(cfg.dbFile).also { it.init() }
        try {
            db.tx {
                ApiTokensTable.update({ ApiTokensTable.id eq created.item.id }) {
                    it[expiresAt] = Instant.now().minus(5, ChronoUnit.MINUTES).toString()
                }
            }
        } finally {
            db.close()
        }

        val expiredRes = bareClient.get("/api/dashboard") {
            header(HttpHeaders.Authorization, "Bearer ${created.token}")
        }
        assertEquals(HttpStatusCode.Unauthorized, expiredRes.status)
        assertTrue(expiredRes.bodyAsText().contains("TOKEN_EXPIRED"))

        // Flood invalid bearer tokens until 429 triggers (threshold = 30)
        var saw429 = false
        for (i in 1..32) {
            val res = bareClient.get("/api/whoami") {
                header(HttpHeaders.Authorization, "Bearer spbx_bad_token_$i")
            }
            if (res.status == HttpStatusCode.TooManyRequests) {
                saw429 = true
                assertTrue(res.bodyAsText().contains("RATE_LIMITED"))
                break
            }
        }
        assertTrue(saw429, "Expected 429 RATE_LIMITED after repeated invalid Bearer attempts")
    }

    @Test
    fun `openapi spec requires auth and serves valid 3_1_0 schema`() = testApplication {
        val cfg = testConfig()
        application {
            configureSimplePbx(cfg, amiOverride = NoopAmiGateway())
        }
        val sessionClient = createClient {
            install(HttpCookies)
            install(ContentNegotiation) { json(testJson) }
        }
        val bareClient = createClient {
            install(ContentNegotiation) { json(testJson) }
        }

        assertEquals(HttpStatusCode.Unauthorized, bareClient.get("/api/openapi.json").status)

        assertEquals(
            HttpStatusCode.Created,
            sessionClient.post("/api/auth/setup") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(SetupRequest("admin", "StrongPass!123", "Admin", "en"))
            }.status,
        )

        val tokenResp = sessionClient.post("/api/tokens") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(CreateApiTokenRequest("Docs Reader", listOf("dashboard:read")))
        }.body<CreateApiTokenResponse>()

        for (raw in listOf(
            sessionClient.get("/api/openapi.json"),
            bareClient.get("/api/openapi.json") { header(HttpHeaders.Authorization, "Bearer ${tokenResp.token}") },
        )) {
            assertEquals(HttpStatusCode.OK, raw.status)
            val parsed = testJson.parseToJsonElement(raw.bodyAsText()).jsonObject
            assertEquals("3.1.0", parsed["openapi"]?.jsonPrimitive?.content)
            val schemes = parsed["components"]?.jsonObject?.get("securitySchemes")?.jsonObject
            assertNotNull(schemes?.get("bearerAuth"))
            val paths = parsed["paths"]?.jsonObject
            assertNotNull(paths)
            for (expected in listOf("/api/extensions", "/api/routes/inbound", "/api/ring-groups", "/api/cdrs", "/api/whoami")) {
                assertNotNull(paths[expected], "Missing OpenAPI path $expected")
            }
        }
    }

    @Test
    fun `legacy backup without api_tokens table restores cleanly`() = runBlocking {
        val cfg = testConfig()
        val db = DatabaseFactory(cfg.dbFile).also { it.init() }
        val configApply = ConfigApplyService(cfg, db, NoopAmiGateway(), testJson)
        val backup = BackupService(cfg, db, configApply)
        try {
            val freshArchive = backup.createBackup()
            // Repack archive after dropping api_tokens from simplepbx.db
            val legacyArchive = rewriteBackupDroppingTable(freshArchive, "api_tokens")
            backup.restoreBackup(legacyArchive)
        } finally {
            db.close()
        }
    }

    private fun rewriteBackupDroppingTable(archive: ByteArray, tableName: String): ByteArray {
        val extractedDb = tempDir.resolve("legacy-db.sqlite")
        val otherEntries = mutableListOf<Pair<String, ByteArray>>()
        GzipCompressorInputStream(ByteArrayInputStream(archive)).use { gz ->
            TarArchiveInputStream(gz).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (!entry.isFile) continue
                    val bytes = tar.readBytes()
                    if (entry.name == "simplepbx.db") {
                        Files.write(extractedDb, bytes)
                    } else {
                        otherEntries += entry.name to bytes
                    }
                }
            }
        }
        DriverManager.getConnection("jdbc:sqlite:${extractedDb.toAbsolutePath().normalize()}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("DROP TABLE IF EXISTS $tableName;")
            }
        }
        val dbBytes = Files.readAllBytes(extractedDb)
        Files.deleteIfExists(extractedDb)

        val out = ByteArrayOutputStream()
        GzipCompressorOutputStream(out).use { gz ->
            TarArchiveOutputStream(gz).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                val dbEntry = TarArchiveEntry("simplepbx.db").apply { size = dbBytes.size.toLong() }
                tar.putArchiveEntry(dbEntry)
                tar.write(dbBytes)
                tar.closeArchiveEntry()
                for ((name, bytes) in otherEntries) {
                    val entry = TarArchiveEntry(name).apply { size = bytes.size.toLong() }
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return out.toByteArray()
    }
}
