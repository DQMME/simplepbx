package dev.simplepbx

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.asterisk.NoopAmiGateway
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.CdrRecordsTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.domain.AuthStatusResponse
import dev.simplepbx.domain.ChangePasswordRequest
import dev.simplepbx.domain.ConferenceDto
import dev.simplepbx.domain.ConferenceRequest
import dev.simplepbx.domain.ConfigPreviewDto
import dev.simplepbx.domain.Destination
import dev.simplepbx.domain.DestinationType
import dev.simplepbx.domain.ExtensionCredentialsDto
import dev.simplepbx.domain.ExtensionDto
import dev.simplepbx.domain.ExtensionRequest
import dev.simplepbx.domain.HolidayDto
import dev.simplepbx.domain.InboundRouteDto
import dev.simplepbx.domain.InboundRouteRequest
import dev.simplepbx.domain.IvrMenuDto
import dev.simplepbx.domain.IvrMenuRequest
import dev.simplepbx.domain.IvrOptionDto
import dev.simplepbx.domain.LoginRequest
import dev.simplepbx.domain.MohClassDto
import dev.simplepbx.domain.MohClassRequest
import dev.simplepbx.domain.OutboundRouteDto
import dev.simplepbx.domain.OutboundRouteRequest
import dev.simplepbx.domain.PagedCdrResponse
import dev.simplepbx.domain.QueueDto
import dev.simplepbx.domain.QueueMemberDto
import dev.simplepbx.domain.QueueRequest
import dev.simplepbx.domain.RingGroupDto
import dev.simplepbx.domain.RingGroupRequest
import dev.simplepbx.domain.SetupRequest
import dev.simplepbx.domain.SipTrunkDto
import dev.simplepbx.domain.SipTrunkRequest
import dev.simplepbx.domain.TimeConditionDto
import dev.simplepbx.domain.TimeConditionOverrideRequest
import dev.simplepbx.domain.TimeConditionRequest
import dev.simplepbx.domain.TimeGroupDto
import dev.simplepbx.domain.TimeGroupRequest
import dev.simplepbx.domain.TimeRuleDto
import dev.simplepbx.domain.WebRtcConfigDto
import dev.simplepbx.services.BackupService
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ApiIntegrationTest {
    @TempDir
    lateinit var tempDir: Path

    private val testJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private fun testConfig(rateLimitMax: Int = 5): AppConfig = AppConfig(
        port = 8080,
        dataDir = tempDir,
        asteriskConfDir = tempDir.resolve("asterisk/simplepbx"),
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
    )

    @Test
    fun `full API workflow, CSRF, auth, masking, credentials, CRUD, referential integrity, exports, and CDR filtering`() = testApplication {
        val cfg = testConfig(rateLimitMax = 100)
        application {
            configureSimplePbx(cfg, NoopAmiGateway())
        }

        val client = createClient {
            install(ContentNegotiation) { json(testJson) }
            install(HttpCookies)
        }

        // Unauthenticated health & status
        val statusBefore = client.get("/api/auth/status").body<AuthStatusResponse>()
        assertTrue(statusBefore.setupRequired)
        assertFalse(statusBefore.authenticated)

        // Protected route rejects unauthenticated calls
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/extensions").status)

        // CSRF rejected without X-SimplePBX-CSRF header
        val noCsrf = client.post("/api/auth/setup") {
            contentType(ContentType.Application.Json)
            setBody(SetupRequest("admin", "StrongPass1!", "Admin", "de"))
        }
        assertEquals(HttpStatusCode.Forbidden, noCsrf.status)

        // Setup succeeds with CSRF header and sets cookie
        val setupResp = client.post("/api/auth/setup") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(SetupRequest("admin", "StrongPass1!", "Admin", "de"))
        }
        assertEquals(HttpStatusCode.Created, setupResp.status)
        val initialCookieHeader = setupResp.headers["Set-Cookie"]!!.substringBefore(";")

        // Second setup fails 409
        val secondSetup = client.post("/api/auth/setup") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(SetupRequest("admin2", "StrongPass1!", "Admin2", "en"))
        }
        assertEquals(HttpStatusCode.Conflict, secondSetup.status)

        // Parking range 700-709 is reserved (BUG-24)
        val reservedParking = client.post("/api/extensions") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "705", name = "Reserved", endpointType = "SIP"))
        }
        assertEquals(HttpStatusCode.Conflict, reservedParking.status)

        // Create extensions (BOTH + SIP); verify password & voicemailPin are MASKED on GET/POST (SEC-12 / BUG-25)
        val ext1 = client.post("/api/extensions") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "100", name = "Anna Müller", endpointType = "BOTH", password = "SipPassword1")) // secret-scan:allow
        }.body<ExtensionDto>()
        assertEquals("100", ext1.number)
        assertEquals("", ext1.password)
        assertTrue(ext1.hasPassword)
        assertEquals("", ext1.voicemailPin)
        assertTrue(ext1.hasVoicemailPin)

        // Explicit /credentials endpoint reveals secrets on demand
        val creds = client.get("/api/extensions/${ext1.id}/credentials").body<ExtensionCredentialsDto>()
        assertEquals("100", creds.extension)
        assertEquals("100-webrtc", creds.webrtcAuthUsername)
        assertEquals("SipPassword1", creds.password)
        assertEquals(6, creds.voicemailPin.length)
        assertNotEquals("100", creds.voicemailPin)

        val webrtcCfg = client.get("/api/extensions/${ext1.id}/webrtc-config").body<WebRtcConfigDto>()
        assertEquals("100-webrtc", webrtcCfg.authUsername)
        assertEquals("/ws/sip", webrtcCfg.wsPath)

        // Create trunk and verify password masked on GET
        val trunk = client.post("/api/trunks") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                SipTrunkRequest(
                    name = "Telekom",
                    providerPreset = "telekom",
                    authMode = "REGISTRATION",
                    host = "sip-trunk.telekom.de",
                    username = "+4930123456",
                    password = "SuperSecretTrunkPassword", // secret-scan:allow
                ),
            )
        }.body<SipTrunkDto>()
        assertEquals("", trunk.password)
        assertTrue(trunk.hasPassword)

        // Updating trunk with blank password keeps existing secret
        val trunkUpdated = client.put("/api/trunks/${trunk.id}") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                SipTrunkRequest(
                    name = "Telekom",
                    providerPreset = "telekom",
                    authMode = "REGISTRATION",
                    host = "sip-trunk.telekom.de",
                    username = "+4930123456",
                    password = "",
                ),
            )
        }.body<SipTrunkDto>()
        assertTrue(trunkUpdated.hasPassword)

        // Inbound + Outbound routes
        val inbound = client.post("/api/routes/inbound") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                InboundRouteRequest(
                    name = "Main Inbound",
                    trunkId = trunk.id,
                    didPattern = "_+4930.",
                    destination = Destination(DestinationType.EXTENSION, id = ext1.id),
                ),
            )
        }.body<InboundRouteDto>()
        assertEquals(ext1.id, inbound.destination.id)

        val outbound = client.post("/api/routes/outbound") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                OutboundRouteRequest(
                    name = "All Outbound",
                    dialPattern = "_0.",
                    trunkIds = listOf(trunk.id),
                ),
            )
        }.body<OutboundRouteDto>()
        assertEquals(listOf(trunk.id), outbound.trunkIds)

        // Ring group, IVR, TimeGroup, Holidays preset, TimeCondition, Queue, Conference, MoH
        val rg = client.post("/api/ring-groups") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(RingGroupRequest(number = "600", name = "Team", memberExtensionIds = listOf(ext1.id)))
        }.body<RingGroupDto>()
        assertEquals("600", rg.number)

        val ivr = client.post("/api/ivrs") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                IvrMenuRequest(
                    number = "7000",
                    name = "Main IVR",
                    options = listOf(IvrOptionDto("1", Destination(DestinationType.RING_GROUP, id = rg.id))),
                ),
            )
        }.body<IvrMenuDto>()
        assertEquals(1, ivr.options.size)

        val tg = client.post("/api/time-groups") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(TimeGroupRequest("Business", listOf(TimeRuleDto("09:00", "17:00", "mon-fri"))))
        }.body<TimeGroupDto>()

        val holidays = client.post("/api/holidays/preset/de/2026") {
            header("X-SimplePBX-CSRF", "1")
        }.body<List<HolidayDto>>()
        assertEquals(9, holidays.size)

        val tc = client.post("/api/time-conditions") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                TimeConditionRequest(
                    name = "Office Hours",
                    timeGroupId = tg.id,
                    matchDest = Destination(DestinationType.IVR, id = ivr.id),
                    noMatchDest = Destination(DestinationType.HANGUP),
                ),
            )
        }.body<TimeConditionDto>()

        val overridden = client.patch("/api/time-conditions/${tc.id}/override") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(TimeConditionOverrideRequest("FORCE_CLOSED"))
        }.body<TimeConditionDto>()
        assertEquals("FORCE_CLOSED", overridden.manualOverride)

        val queue = client.post("/api/queues") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(QueueRequest(number = "800", name = "Support", members = listOf(QueueMemberDto(ext1.id, penalty = 1))))
        }.body<QueueDto>()
        assertEquals(1, queue.members.size)

        val conf = client.post("/api/conferences") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ConferenceRequest(number = "900", name = "Room 1", userPin = "1234"))
        }.body<ConferenceDto>()
        assertEquals("900", conf.number)

        val moh = client.post("/api/moh-classes") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(MohClassRequest("lounge"))
        }.body<MohClassDto>()
        assertEquals("lounge", moh.name)

        // Invalid MoH mode returns 400 (BUG-19)
        val badMoh = client.post("/api/moh-classes") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(MohClassRequest("badmoh", mode = "bogus"))
        }
        assertEquals(HttpStatusCode.BadRequest, badMoh.status)

        // Non-existent destination ID rejected (BUG-41)
        val badDest = client.post("/api/routes/inbound") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                InboundRouteRequest(
                    name = "Bad Route",
                    destination = Destination(DestinationType.EXTENSION, id = 99999),
                ),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, badDest.status)

        // Referential integrity: deleting extension or trunk still in use returns 409
        val delExtConflict = client.delete("/api/extensions/${ext1.id}") { header("X-SimplePBX-CSRF", "1") }
        assertEquals(HttpStatusCode.Conflict, delExtConflict.status)
        assertTrue(delExtConflict.bodyAsText().contains("references"))

        val delTrunkConflict = client.delete("/api/trunks/${trunk.id}") { header("X-SimplePBX-CSRF", "1") }
        assertEquals(HttpStatusCode.Conflict, delTrunkConflict.status)

        // Voicemail path traversal rejected
        val vmTraversal = client.get("/api/voicemail/..%2Fetc/INBOX/msg0000/audio")
        assertTrue(vmTraversal.status == HttpStatusCode.BadRequest || vmTraversal.status == HttpStatusCode.NotFound)

        // Config preview REDACTS passwords & voicemail PINs, while tar.gz export keeps full credentials!
        val preview = client.get("/api/config/preview").body<ConfigPreviewDto>()
        assertEquals(9, preview.files.size)
        val previewPjsip = preview.files.first { it.name == "pjsip_simplepbx.conf" }.content
        assertFalse(previewPjsip.contains("SuperSecretTrunkPassword"))
        assertFalse(previewPjsip.contains("SipPassword1"))
        assertTrue(previewPjsip.contains("password=***REDACTED***"))
        val previewVm = preview.files.first { it.name == "voicemail_simplepbx.conf" }.content
        assertTrue(previewVm.contains("100 => ***,"))

        val exportBytes = client.get("/api/config/export").bodyAsBytes()
        val entries = listTarEntries(exportBytes)
        assertTrue("simplepbx/pjsip_simplepbx.conf" in entries)
        assertTrue("simplepbx/extensions_simplepbx.conf" in entries)
        assertTrue("README-NATIVE.md" in entries)

        // Backup creation produces valid tar.gz containing simplepbx.db
        val backupBytes = client.post("/api/system/backup") { header("X-SimplePBX-CSRF", "1") }.bodyAsBytes()
        val backupEntries = listTarEntries(backupBytes)
        assertTrue("simplepbx.db" in backupEntries)

        // CDR end-date filter inclusivity (BUG-10) & CSV formula neutralization
        DatabaseFactory(cfg.dbFile).use { db ->
            db.init()
            db.tx {
                CdrRecordsTable.insert {
                    it[uniqueId] = "u-1"
                    it[startTime] = "2026-04-05T23:45:00Z"
                    it[src] = "=CMD|' /C calc'!A0"
                    it[dst] = "100"
                    it[direction] = "INBOUND"
                    it[disposition] = "ANSWERED"
                    it[durationSeconds] = 10
                    it[billsec] = 8
                    it[trunkName] = "Telekom"
                    it[userfield] = "INBOUND:Telekom"
                }
            }
        }
        val paged = client.get("/api/cdrs?from=2026-04-05&to=2026-04-05").body<PagedCdrResponse>()
        assertEquals(1L, paged.total)
        val csv = client.get("/api/cdrs/export").bodyAsText()
        assertTrue(csv.contains("'=CMD|' /C calc'!A0"))

        // SEC-03: Token revocation on password change & logout using raw client without cookie jar
        val rawClient = createClient {
            install(ContentNegotiation) { json(testJson) }
        }
        val pwResp = client.post("/api/auth/password") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ChangePasswordRequest("StrongPass1!", "NewStrongPass2!"))
        }
        assertEquals(HttpStatusCode.OK, pwResp.status)
        // Old cookie is immediately revoked!
        val revokedAfterPw = rawClient.get("/api/extensions") {
            header("Cookie", initialCookieHeader)
        }
        assertEquals(HttpStatusCode.Unauthorized, revokedAfterPw.status)
        // Fresh cookie from password change still works!
        val freshCookieHeader = pwResp.headers["Set-Cookie"]!!.substringBefore(";")
        assertEquals(HttpStatusCode.OK, rawClient.get("/api/extensions") {
            header("Cookie", freshCookieHeader)
        }.status)
        // Logout revokes fresh cookie too!
        val logoutResp = rawClient.post("/api/auth/logout") {
            header("X-SimplePBX-CSRF", "1")
            header("Cookie", freshCookieHeader)
        }
        assertEquals(HttpStatusCode.OK, logoutResp.status)
        assertEquals(HttpStatusCode.Unauthorized, rawClient.get("/api/extensions") {
            header("Cookie", freshCookieHeader)
        }.status)
    }

    @Test
    fun `backup restore rejects tampered database containing Asterisk dialplan injection (SEC-01)`() {
        val cfg = testConfig()
        DatabaseFactory(cfg.dbFile).use { db ->
            db.init()
            val configApply = ConfigApplyService(cfg, db, NoopAmiGateway(), testJson)
            val backupSvc = BackupService(cfg, db, configApply)

            // Seed a valid extension then create a backup
            db.tx {
                ExtensionsTable.insert {
                    it[number] = "100"
                    it[name] = "Valid"
                    it[password] = "SafePass123"
                }
            }
            val validArchive = runBlocking { backupSvc.createBackup() }

            // Tamper with extracted SQLite DB to inject a newline into extension.name
            val tamperedDbFile = tempDir.resolve("tampered.db")
            extractSingleFile(validArchive, "simplepbx.db", tamperedDbFile)
            DatabaseFactory(tamperedDbFile).use { tdb ->
                tdb.init()
                tdb.tx {
                    ExtensionsTable.update({ ExtensionsTable.number eq "100" }) {
                        it[name] = "Evil\n[globals]\nINJECT=1"
                    }
                }
            }
            val tamperedArchive = createTarGz(mapOf("simplepbx.db" to Files.readAllBytes(tamperedDbFile)))

            assertThrows<Exception> {
                runBlocking { backupSvc.restoreBackup(tamperedArchive) }
            }
        }
    }

    @Test
    fun `rate limits auth login endpoint with 429`() = testApplication {
        val cfg = testConfig(rateLimitMax = 2)
        application {
            configureSimplePbx(cfg, NoopAmiGateway())
        }
        val client = createClient {
            install(ContentNegotiation) { json(testJson) }
        }
        val req1 = client.post("/api/auth/login") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("admin", "wrong1"))
        }
        val req2 = client.post("/api/auth/login") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("admin", "wrong2"))
        }
        val req3 = client.post("/api/auth/login") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("admin", "wrong3"))
        }
        assertEquals(HttpStatusCode.Unauthorized, req1.status)
        assertEquals(HttpStatusCode.Unauthorized, req2.status)
        assertEquals(HttpStatusCode.TooManyRequests, req3.status)
    }

    @Test
    fun `serves SPA static assets with correct MIME types and falls back to index for client routes`() = testApplication {
        val cfg = testConfig()
        application {
            configureSimplePbx(cfg, NoopAmiGateway())
        }

        val indexRes = client.get("/")
        assertEquals(HttpStatusCode.OK, indexRes.status)
        assertTrue(indexRes.headers["Content-Type"]?.contains("text/html", ignoreCase = true) == true)
        assertTrue(indexRes.bodyAsText().contains("SimplePBX Test"))

        val themeRes = client.get("/theme-init.js")
        assertEquals(HttpStatusCode.OK, themeRes.status)
        assertTrue(
            themeRes.headers["Content-Type"]?.contains("javascript", ignoreCase = true) == true,
            "Expected javascript content-type for /theme-init.js, got ${themeRes.headers["Content-Type"]}",
        )
        assertTrue(themeRes.bodyAsText().contains("simplepbx-theme"))

        val jsRes = client.get("/assets/app.js")
        assertEquals(HttpStatusCode.OK, jsRes.status)
        assertTrue(
            jsRes.headers["Content-Type"]?.contains("javascript", ignoreCase = true) == true,
            "Expected javascript content-type for /assets/app.js, got ${jsRes.headers["Content-Type"]}",
        )
        assertTrue(jsRes.bodyAsText().contains("appLoaded"))

        val cssRes = client.get("/assets/app.css")
        assertEquals(HttpStatusCode.OK, cssRes.status)
        assertTrue(
            cssRes.headers["Content-Type"]?.contains("text/css", ignoreCase = true) == true,
            "Expected text/css content-type for /assets/app.css, got ${cssRes.headers["Content-Type"]}",
        )
        assertTrue(cssRes.bodyAsText().contains("#18181b"))

        val svgRes = client.get("/favicon.svg")
        assertEquals(HttpStatusCode.OK, svgRes.status)
        assertTrue(
            svgRes.headers["Content-Type"]?.contains("image/svg+xml", ignoreCase = true) == true,
            "Expected image/svg+xml content-type for /favicon.svg, got ${svgRes.headers["Content-Type"]}",
        )

        val spaRes = client.get("/extensions")
        assertEquals(HttpStatusCode.OK, spaRes.status)
        assertTrue(spaRes.headers["Content-Type"]?.contains("text/html", ignoreCase = true) == true)
        assertTrue(spaRes.bodyAsText().contains("SimplePBX Test"))

        val missingApi = client.get("/api/does-not-exist")
        assertEquals(HttpStatusCode.NotFound, missingApi.status)
        assertTrue(
            missingApi.headers["Content-Type"]?.contains("application/json", ignoreCase = true) == true,
            "Expected application/json content-type for /api/does-not-exist, got ${missingApi.headers["Content-Type"]}",
        )
        assertTrue(missingApi.bodyAsText().contains("NOT_FOUND"))
    }

    private fun listTarEntries(gzipTarBytes: ByteArray): Set<String> {
        val names = mutableSetOf<String>()
        GzipCompressorInputStream(ByteArrayInputStream(gzipTarBytes)).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    names.add(entry.name)
                }
            }
        }
        return names
    }

    private fun extractSingleFile(gzipTarBytes: ByteArray, targetName: String, outPath: Path) {
        GzipCompressorInputStream(ByteArrayInputStream(gzipTarBytes)).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (entry.name == targetName) {
                        Files.newOutputStream(outPath).use { out -> tar.copyTo(out) }
                        return
                    }
                }
            }
        }
        error("Entry $targetName not found in archive")
    }

    private fun createTarGz(files: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        GzipCompressorOutputStream(baos).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                files.forEach { (name, bytes) ->
                    val entry = TarArchiveEntry(name)
                    entry.size = bytes.size.toLong()
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        return baos.toByteArray()
    }
}
