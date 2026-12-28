package dev.simplepbx

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.asterisk.NoopAmiGateway
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AudioFilesTable
import dev.simplepbx.db.CdrRecordsTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.ExtensionsTable
import dev.simplepbx.db.InboundRoutesTable
import dev.simplepbx.domain.AcmeConfigDto
import dev.simplepbx.domain.AcmeOverviewDto
import dev.simplepbx.domain.AcmeProviderDto
import dev.simplepbx.domain.AcmeTriggerRequest
import dev.simplepbx.domain.AuthStatusResponse
import dev.simplepbx.domain.CallFlowDefinition
import dev.simplepbx.domain.CallFlowEdge
import dev.simplepbx.domain.CallFlowIvrBranch
import dev.simplepbx.domain.CallFlowNode
import dev.simplepbx.domain.CallFlowNodeConfig
import dev.simplepbx.domain.CallFlowNodeType
import dev.simplepbx.domain.CallFlowPosition
import dev.simplepbx.domain.DetectedNetworkDto
import dev.simplepbx.domain.UpdateAcmeConfigRequest
import dev.simplepbx.services.AudioService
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
import dev.simplepbx.domain.LoginResponse
import dev.simplepbx.domain.MohClassDto
import dev.simplepbx.domain.MohClassRequest
import dev.simplepbx.domain.OutboundRouteDto
import dev.simplepbx.domain.OutboundRouteRequest
import dev.simplepbx.domain.PagedCdrResponse
import dev.simplepbx.domain.PasskeyAssertionVerifyRequest
import dev.simplepbx.domain.PasskeyAuthOptionsResponse
import dev.simplepbx.domain.PasskeyDto
import dev.simplepbx.domain.PasskeyRegisterOptionsResponse
import dev.simplepbx.domain.PasskeyRegisterVerifyRequest
import dev.simplepbx.domain.PasskeyRenameRequest
import dev.simplepbx.domain.PasswordConfirmRequest
import dev.simplepbx.domain.QueueDto
import dev.simplepbx.domain.QueueMemberDto
import dev.simplepbx.domain.QueueRequest
import dev.simplepbx.domain.RingGroupDto
import dev.simplepbx.domain.RingGroupRequest
import dev.simplepbx.domain.SetupRequest
import dev.simplepbx.domain.SipTrunkDto
import dev.simplepbx.domain.TrunkTestRequest
import dev.simplepbx.domain.TrunkTestResponse
import dev.simplepbx.domain.SipTrunkRequest
import dev.simplepbx.domain.SystemSettingsDto
import dev.simplepbx.domain.TimeConditionDto
import dev.simplepbx.domain.TimeConditionOverrideRequest
import dev.simplepbx.domain.TimeConditionRequest
import dev.simplepbx.domain.TimeGroupDto
import dev.simplepbx.domain.TimeGroupRequest
import dev.simplepbx.domain.TimeRuleDto
import dev.simplepbx.domain.TotpEnableRequest
import dev.simplepbx.domain.TotpEnableResponse
import dev.simplepbx.domain.TotpSetupResponse
import dev.simplepbx.domain.TwoFactorPasskeyOptionsRequest
import dev.simplepbx.domain.TwoFactorPasskeyVerifyRequest
import dev.simplepbx.domain.TwoFactorStatusResponse
import dev.simplepbx.domain.UpdateSystemSettingsRequest
import dev.simplepbx.domain.VerifyTwoFactorTotpRequest
import dev.simplepbx.domain.WebRtcConfigDto
import dev.simplepbx.security.TotpService
import dev.simplepbx.services.BackupService
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.head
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
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.sql.DriverManager
import java.time.Instant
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

        // Setup network auto-detection is available before initial setup completes
        val setupNetResp = client.get("/api/auth/setup/network")
        assertEquals(HttpStatusCode.OK, setupNetResp.status)
        val setupNet = setupNetResp.body<DetectedNetworkDto>()
        assertTrue(setupNet.detectedAt.isNotBlank())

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
        assertEquals(5, ext1.maxContacts)
        assertFalse(ext1.mobilePushMode)

        // Verify mobilePushMode & maxContacts persistence and validation
        val extPush = client.post("/api/extensions") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "199", name = "Push Mobile", endpointType = "BOTH", maxContacts = 7, mobilePushMode = true))
        }.body<ExtensionDto>()
        assertEquals(7, extPush.maxContacts)
        assertTrue(extPush.mobilePushMode)
        val extPushFetched = client.get("/api/extensions/${extPush.id}").body<ExtensionDto>()
        assertEquals(7, extPushFetched.maxContacts)
        assertTrue(extPushFetched.mobilePushMode)
        val extPushUpdated = client.put("/api/extensions/${extPush.id}") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "199", name = "Push Mobile", endpointType = "BOTH", maxContacts = 3, mobilePushMode = false))
        }.body<ExtensionDto>()
        assertEquals(3, extPushUpdated.maxContacts)
        assertFalse(extPushUpdated.mobilePushMode)
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/extensions") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(ExtensionRequest(number = "198", name = "Invalid Min", maxContacts = 0))
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/extensions") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(ExtensionRequest(number = "198", name = "Invalid Max", maxContacts = 11))
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.delete("/api/extensions/${extPush.id}") { header("X-SimplePBX-CSRF", "1") }.status,
        )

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
                    mediaEncryption = "sdes",
                ),
            )
        }.body<SipTrunkDto>()
        assertEquals("", trunk.password)
        assertTrue(trunk.hasPassword)
        assertEquals("sdes", trunk.mediaEncryption)

        val ssrfTestResp = client.post("/api/trunks/test") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                TrunkTestRequest(
                    authMode = "IP_AUTH",
                    host = "169.254.169.254",
                    port = 5060,
                    transport = "udp",
                ),
            )
        }.body<TrunkTestResponse>()
        assertFalse(ssrfTestResp.ok)
        assertTrue(ssrfTestResp.steps.any { it.step == "dns" && it.status == "error" })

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
        assertEquals(10, preview.files.size)
        val previewPjsip = preview.files.first { it.name == "pjsip_simplepbx.conf" }.content
        assertFalse(previewPjsip.contains("SuperSecretTrunkPassword"))
        assertFalse(previewPjsip.contains("SipPassword1"))
        assertTrue(previewPjsip.contains("password=***REDACTED***"))
        val previewVm = preview.files.first { it.name == "voicemail_simplepbx.conf" }.content
        assertTrue(previewVm.contains("100 => ***,"))

        val exportBytes = client.get("/api/config/export").bodyAsBytes()
        val entries = listTarEntries(exportBytes)
        assertTrue("simplepbx/pjsip_simplepbx.conf" in entries)
        assertTrue("simplepbx/codecs_simplepbx.conf" in entries)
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

        // PWA static headers, MIME types, HEAD support, and CSP directives
        val csp = indexRes.headers["Content-Security-Policy"].orEmpty()
        assertTrue(csp.contains("worker-src 'self'"), "Expected worker-src 'self' in CSP: $csp")
        assertTrue(csp.contains("manifest-src 'self'"), "Expected manifest-src 'self' in CSP: $csp")
        assertTrue(csp.contains("font-src 'self' data:"), "Expected font-src 'self' data: in CSP: $csp")

        val manifestRes = client.get("/manifest.webmanifest")
        assertEquals(HttpStatusCode.OK, manifestRes.status)
        assertTrue(
            manifestRes.headers["Content-Type"]?.contains("application/manifest+json", ignoreCase = true) == true,
            "Expected application/manifest+json for /manifest.webmanifest, got ${manifestRes.headers["Content-Type"]}",
        )
        assertTrue(manifestRes.headers["Cache-Control"]?.contains("no-cache", ignoreCase = true) == true)
        assertEquals(HttpStatusCode.OK, client.head("/manifest.webmanifest").status)

        val swRes = client.get("/sw.js")
        assertEquals(HttpStatusCode.OK, swRes.status)
        assertTrue(swRes.headers["Content-Type"]?.contains("javascript", ignoreCase = true) == true)
        assertTrue(swRes.headers["Cache-Control"]?.contains("no-cache", ignoreCase = true) == true)
        assertEquals(HttpStatusCode.OK, client.head("/sw.js").status)

        val offlineRes = client.get("/offline.html")
        assertEquals(HttpStatusCode.OK, offlineRes.status)
        assertTrue(offlineRes.headers["Content-Type"]?.contains("text/html", ignoreCase = true) == true)
        assertTrue(offlineRes.headers["Cache-Control"]?.contains("no-cache", ignoreCase = true) == true)

        val icoRes = client.get("/favicon.ico")
        assertEquals(HttpStatusCode.OK, icoRes.status)
        assertTrue(
            icoRes.headers["Content-Type"]?.contains("image/x-icon", ignoreCase = true) == true,
            "Expected image/x-icon for /favicon.ico, got ${icoRes.headers["Content-Type"]}",
        )

        val pngRes = client.get("/icons/icon-192.png")
        assertEquals(HttpStatusCode.OK, pngRes.status)
        assertTrue(pngRes.headers["Content-Type"]?.contains("image/png", ignoreCase = true) == true)

        assertTrue(jsRes.headers["Cache-Control"]?.contains("max-age=31536000", ignoreCase = true) == true)
    }

    @Test
    fun `end-to-end 2FA flows with TOTP, recovery codes, passkeys, and legacy DB migration`() = testApplication {
        // Verify legacy DB migration adds 2FA columns cleanly
        val legacyDbPath = tempDir.resolve("legacy.db")
        DriverManager.getConnection("jdbc:sqlite:${legacyDbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE admin_users (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        username VARCHAR(64) NOT NULL UNIQUE,
                        password_hash TEXT NOT NULL,
                        display_name VARCHAR(120) NOT NULL,
                        language VARCHAR(16) NOT NULL DEFAULT 'de',
                        created_at TEXT NOT NULL,
                        updated_at TEXT NOT NULL
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE sip_trunks (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        name VARCHAR(100) NOT NULL UNIQUE,
                        provider_preset VARCHAR(40) NOT NULL DEFAULT 'generic',
                        auth_mode VARCHAR(20) NOT NULL DEFAULT 'REGISTRATION',
                        host VARCHAR(253) NOT NULL,
                        port INTEGER NOT NULL DEFAULT 5060,
                        transport VARCHAR(10) NOT NULL DEFAULT 'udp',
                        username VARCHAR(100) NOT NULL DEFAULT '',
                        auth_username VARCHAR(100) NOT NULL DEFAULT '',
                        password TEXT NOT NULL DEFAULT '',
                        from_user VARCHAR(100) NOT NULL DEFAULT '',
                        from_domain VARCHAR(253) NOT NULL DEFAULT '',
                        contact_user VARCHAR(100) NOT NULL DEFAULT '',
                        outbound_proxy VARCHAR(253) NOT NULL DEFAULT '',
                        match_hosts TEXT NOT NULL DEFAULT '',
                        codecs VARCHAR(100) NOT NULL DEFAULT 'g722,alaw,ulaw',
                        dtmf_mode VARCHAR(20) NOT NULL DEFAULT 'rfc4733',
                        send_pai INTEGER NOT NULL DEFAULT 1,
                        trust_id_inbound INTEGER NOT NULL DEFAULT 1,
                        qualify_frequency INTEGER NOT NULL DEFAULT 60,
                        enabled INTEGER NOT NULL DEFAULT 1,
                        notes TEXT NOT NULL DEFAULT ''
                    );
                    """.trimIndent(),
                )
            }
        }
        val legacyFactory = DatabaseFactory(legacyDbPath)
        legacyFactory.init()
        legacyFactory.close()
        DriverManager.getConnection("jdbc:sqlite:${legacyDbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { stmt ->
                val cols = mutableSetOf<String>()
                stmt.executeQuery("PRAGMA table_info(admin_users);").use { rs ->
                    while (rs.next()) cols.add(rs.getString("name").lowercase())
                }
                assertTrue(cols.containsAll(setOf("token_version", "totp_secret", "totp_enabled", "totp_last_used_step")))
                val trunkCols = mutableSetOf<String>()
                stmt.executeQuery("PRAGMA table_info(sip_trunks);").use { rs ->
                    while (rs.next()) trunkCols.add(rs.getString("name").lowercase())
                }
                assertTrue("media_encryption" in trunkCols)
                val extCols = mutableSetOf<String>()
                stmt.executeQuery("PRAGMA table_info(extensions);").use { rs ->
                    while (rs.next()) extCols.add(rs.getString("name").lowercase())
                }
                assertTrue("media_encryption" in extCols)
                assertTrue("max_contacts" in extCols)
                assertTrue("mobile_push_mode" in extCols)
            }
        }

        val cfg = testConfig(rateLimitMax = 100)
        application {
            configureSimplePbx(cfg, NoopAmiGateway())
        }
        val client = createClient {
            install(ContentNegotiation) { json(testJson) }
            install(HttpCookies)
        }
        val totpHelper = TotpService(cfg.jwtSecret)

        assertEquals(
            HttpStatusCode.Created,
            client.post("/api/auth/setup") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(SetupRequest("admin", "StrongPass1!", "Admin", "en"))
            }.status,
        )

        // Setup & enable TOTP
        val setup = client.post("/api/auth/2fa/totp/setup") {
            header("X-SimplePBX-CSRF", "1")
        }.body<TotpSetupResponse>()
        assertTrue(setup.qrModules.size >= 21)

        val enableCode = totpHelper.computeCode(setup.secret, Instant.now().epochSecond / 30L)
        val enabled = client.post("/api/auth/2fa/totp/enable") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(TotpEnableRequest(enableCode))
        }.body<TotpEnableResponse>()
        assertEquals(8, enabled.recoveryCodes.size)

        // Logout & login -> requiresTwoFactor
        assertEquals(HttpStatusCode.OK, client.post("/api/auth/logout") { header("X-SimplePBX-CSRF", "1") }.status)
        val loginCh = client.post("/api/auth/login") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("admin", "StrongPass1!"))
        }.body<LoginResponse>()
        assertTrue(loginCh.requiresTwoFactor)
        assertTrue(loginCh.methods?.totp == true)
        assertTrue(loginCh.methods?.recoveryCode == true)

        // Same TOTP step used during enable must be rejected as replay
        val replayRes = client.post("/api/auth/2fa/totp/verify") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(VerifyTwoFactorTotpRequest(loginCh.challengeToken!!, code = enableCode))
        }
        assertEquals(HttpStatusCode.Unauthorized, replayRes.status)

        // Sign in using a single-use recovery code
        val firstRecovery = enabled.recoveryCodes.first()
        val recLogin = client.post("/api/auth/2fa/totp/verify") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(VerifyTwoFactorTotpRequest(loginCh.challengeToken!!, recoveryCode = firstRecovery))
        }
        assertEquals(HttpStatusCode.OK, recLogin.status)

        // Register a Passkey (ES256)
        val origin = "https://pbx.example.com"
        val rpId = "pbx.example.com"
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val credId = byteArrayOf(11, 12, 13, 14, 15, 16, 17, 18, 19, 20)
        val cose = WebAuthnServiceTest.encodeEs256Cose(kp.public as ECPublicKey)

        val regOpts = client.post("/api/auth/2fa/passkeys/register/options") {
            header("X-SimplePBX-CSRF", "1")
            header("Origin", origin)
            header("Host", rpId)
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Test Key"}""")
        }.body<PasskeyRegisterOptionsResponse>()
        val regCred = WebAuthnServiceTest.buildRegistrationCredential(
            credId = credId,
            coseKey = cose,
            challenge = regOpts.publicKey.challenge,
            rpId = rpId,
            origin = origin,
            flags = 0x45,
            signCount = 1L,
        )
        val createdPk = client.post("/api/auth/2fa/passkeys/register/verify") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(PasskeyRegisterVerifyRequest(regOpts.challengeId, "Laptop Key", regCred))
        }.body<PasskeyDto>()
        assertEquals("Laptop Key", createdPk.name)

        // Rename passkey
        val renamed = client.patch("/api/auth/2fa/passkeys/${createdPk.id}") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(PasskeyRenameRequest("Work Key"))
        }.body<PasskeyDto>()
        assertEquals("Work Key", renamed.name)

        val statusAfter = client.get("/api/auth/status").body<AuthStatusResponse>()
        assertTrue(statusAfter.passkeysAvailable)
        val twoFactorStatus = client.get("/api/auth/2fa/status").body<TwoFactorStatusResponse>()
        assertTrue(twoFactorStatus.totpEnabled)
        assertEquals(7, twoFactorStatus.recoveryCodesRemaining)
        assertEquals(1, twoFactorStatus.passkeys.size)

        // Logout -> password + passkey 2FA login
        assertEquals(HttpStatusCode.OK, client.post("/api/auth/logout") { header("X-SimplePBX-CSRF", "1") }.status)
        val pkLoginCh = client.post("/api/auth/login") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(LoginRequest("admin", "StrongPass1!"))
        }.body<LoginResponse>()
        assertTrue(pkLoginCh.requiresTwoFactor && pkLoginCh.methods?.passkey == true)

        val pk2faOpts = client.post("/api/auth/2fa/passkey/options") {
            header("X-SimplePBX-CSRF", "1")
            header("Origin", origin)
            header("Host", rpId)
            contentType(ContentType.Application.Json)
            setBody(TwoFactorPasskeyOptionsRequest(pkLoginCh.challengeToken!!))
        }.body<PasskeyAuthOptionsResponse>()
        val assertion1 = WebAuthnServiceTest.buildAssertion(
            credId, kp, "SHA256withECDSA", pk2faOpts.publicKey.challenge, rpId, origin, flags = 0x05, signCount = 2L,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/auth/2fa/passkey/verify") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(TwoFactorPasskeyVerifyRequest(pkLoginCh.challengeToken!!, pk2faOpts.challengeId, assertion1))
            }.status,
        )

        // Logout -> passwordless passkey login
        assertEquals(HttpStatusCode.OK, client.post("/api/auth/logout") { header("X-SimplePBX-CSRF", "1") }.status)
        val pwlessOpts = client.post("/api/auth/passkey/login/options") {
            header("X-SimplePBX-CSRF", "1")
            header("Origin", origin)
            header("Host", rpId)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }.body<PasskeyAuthOptionsResponse>()
        val assertion2 = WebAuthnServiceTest.buildAssertion(
            credId, kp, "SHA256withECDSA", pwlessOpts.publicKey.challenge, rpId, origin, flags = 0x05, signCount = 3L,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/auth/passkey/login/verify") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(PasskeyAssertionVerifyRequest(pwlessOpts.challengeId, assertion2))
            }.status,
        )

        // Disable TOTP and delete passkey (requires password)
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/auth/2fa/totp/disable") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(PasswordConfirmRequest("StrongPass1!"))
            }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            client.post("/api/auth/2fa/passkeys/${createdPk.id}/delete") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(PasswordConfirmRequest("StrongPass1!"))
            }.status,
        )

        val final2fa = client.get("/api/auth/2fa/status").body<TwoFactorStatusResponse>()
        assertFalse(final2fa.totpEnabled)
        assertEquals(0, final2fa.recoveryCodesRemaining)
        assertTrue(final2fa.passkeys.isEmpty())
    }

    @Test
    fun `setup network endpoint locks down after setup and ACME routes mask secrets`() = testApplication {
        val cfg = testConfig(rateLimitMax = 100)
        application {
            configureSimplePbx(cfg, NoopAmiGateway())
        }
        val client = createClient {
            install(ContentNegotiation) { json(testJson) }
            install(HttpCookies)
        }

        assertEquals(HttpStatusCode.OK, client.get("/api/auth/setup/network").status)
        assertEquals(
            HttpStatusCode.Created,
            client.post("/api/auth/setup") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(SetupRequest("admin", "StrongPass1!", "Admin", "en"))
            }.status,
        )
        assertEquals(HttpStatusCode.Forbidden, client.get("/api/auth/setup/network").status)
        assertEquals(HttpStatusCode.OK, client.get("/api/settings/detect-ip").status)

        val providers = client.get("/api/acme/providers").body<List<AcmeProviderDto>>()
        assertEquals(listOf("netcup", "cloudflare", "hetzner", "ionos", "custom"), providers.map { it.id })

        val secretToken = "hetzner-secret-token-value-xyz" // secret-scan:allow
        val savedCfg = client.put("/api/acme/config") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                UpdateAcmeConfigRequest(
                    enabled = true,
                    domain = "pbx.example.com",
                    email = "ops@example.com",
                    provider = "hetzner",
                    dnsHook = "dns_hetznercloud",
                    dnsSleepSeconds = 30,
                    credentials = mapOf("HETZNER_TOKEN" to secretToken),
                ),
            )
        }.body<AcmeConfigDto>()
        assertEquals(listOf("HETZNER_TOKEN"), savedCfg.configuredCredentialKeys)

        val statusBody = client.get("/api/acme/status").body<AcmeOverviewDto>()
        assertEquals(listOf("HETZNER_TOKEN"), statusBody.config.configuredCredentialKeys)
        assertFalse(statusBody.worker.online)
        assertFalse(statusBody.toString().contains(secretToken))

        val offlineResp = client.post("/api/acme/trigger") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(AcmeTriggerRequest(action = "issue", forceStaging = true))
        }
        assertEquals(HttpStatusCode.ServiceUnavailable, offlineResp.status)

        // Verify 48 kHz WAV header builder
        val wavHeader = AudioService.buildPcmWavHeader(dataSize = 96_000L, sampleRate = 48_000)
        assertEquals(44, wavHeader.size)
        assertEquals("RIFF", String(wavHeader, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wavHeader, 8, 4, Charsets.US_ASCII))
    }

    @Test
    fun `SIP TLS port, per-transport toggles, validation guards, and legacy system_settings migration`() = testApplication {
        // 1. Verify legacy system_settings table migrates cleanly with defaults (5061, 1, 1, 1)
        val legacyDbPath = tempDir.resolve("legacy-settings.db")
        DriverManager.getConnection("jdbc:sqlite:${legacyDbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE system_settings (
                        id INTEGER PRIMARY KEY,
                        sip_udp_port INTEGER NOT NULL DEFAULT 5060,
                        sip_tcp_port INTEGER NOT NULL DEFAULT 5060,
                        rtp_start INTEGER NOT NULL DEFAULT 10000,
                        rtp_end INTEGER NOT NULL DEFAULT 10199,
                        local_nets TEXT NOT NULL DEFAULT '10.0.0.0/8',
                        external_ip TEXT NOT NULL DEFAULT '',
                        stun_server TEXT NOT NULL DEFAULT '',
                        pbx_domain TEXT NOT NULL DEFAULT '',
                        auto_apply INTEGER NOT NULL DEFAULT 1,
                        config_dirty INTEGER NOT NULL DEFAULT 1,
                        last_applied_at TEXT,
                        timezone VARCHAR(64) NOT NULL DEFAULT 'Europe/Berlin'
                    );
                    """.trimIndent(),
                )
                stmt.execute("INSERT INTO system_settings (id) VALUES (1);")
            }
        }
        DatabaseFactory(legacyDbPath).use { factory ->
            factory.init()
        }
        DriverManager.getConnection("jdbc:sqlite:${legacyDbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeQuery(
                    "SELECT sip_tls_port, sip_udp_enabled, sip_tcp_enabled, sip_tls_enabled FROM system_settings WHERE id = 1;",
                ).use { rs ->
                    assertTrue(rs.next())
                    assertEquals(5061, rs.getInt("sip_tls_port"))
                    assertEquals(1, rs.getInt("sip_udp_enabled"))
                    assertEquals(1, rs.getInt("sip_tcp_enabled"))
                    assertEquals(1, rs.getInt("sip_tls_enabled"))
                }
            }
        }

        // 2. Verify API flows, credentials, config preview, and guardrails
        val cfg = testConfig(rateLimitMax = 100)
        application {
            configureSimplePbx(cfg, NoopAmiGateway())
        }
        val client = createClient {
            install(ContentNegotiation) { json(testJson) }
            install(HttpCookies)
        }

        assertEquals(
            HttpStatusCode.Created,
            client.post("/api/auth/setup") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(SetupRequest("admin", "StrongPass1!", "Admin", "en"))
            }.status,
        )

        val ext = client.post("/api/extensions") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                ExtensionRequest(
                    number = "100",
                    name = "Alice",
                    endpointType = "BOTH",
                ),
            )
        }.body<ExtensionDto>()

        // Update to TLS-only on custom port 5065
        val updated = client.put("/api/settings") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                UpdateSystemSettingsRequest(
                    sipUdpPort = 5060,
                    sipTcpPort = 5060,
                    sipTlsPort = 5065,
                    sipUdpEnabled = false,
                    sipTcpEnabled = false,
                    sipTlsEnabled = true,
                    rtpStart = 10000,
                    rtpEnd = 10199,
                    localNets = "10.0.0.0/8,192.168.0.0/16",
                    externalIp = "203.0.113.10",
                    stunServer = "stun.l.google.com:19302",
                    pbxDomain = "pbx.example.com",
                    autoApply = true,
                    timezone = "Europe/Berlin",
                ),
            )
        }
        assertEquals(HttpStatusCode.OK, updated.status)
        val persisted = client.get("/api/settings").body<SystemSettingsDto>()
        assertEquals(5065, persisted.sipTlsPort)
        assertFalse(persisted.sipUdpEnabled)
        assertFalse(persisted.sipTcpEnabled)
        assertTrue(persisted.sipTlsEnabled)

        val creds = client.get("/api/extensions/${ext.id}/credentials").body<ExtensionCredentialsDto>()
        assertEquals(5065, creds.sipTlsPort)
        assertFalse(creds.sipUdpEnabled)
        assertFalse(creds.sipTcpEnabled)
        assertTrue(creds.sipTlsEnabled)

        val preview = client.get("/api/config/preview").body<ConfigPreviewDto>()
        val pjsip = preview.files.first { it.name == "pjsip_simplepbx.conf" }.content
        assertFalse(pjsip.contains("[transport-udp]"))
        assertFalse(pjsip.contains("[transport-tcp]"))
        assertTrue(pjsip.contains("[transport-tls]"))
        assertTrue(pjsip.contains("bind=0.0.0.0:5065"))

        // Reject TCP/TLS port collision (400)
        assertEquals(
            HttpStatusCode.BadRequest,
            client.put("/api/settings") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    UpdateSystemSettingsRequest(
                        sipUdpPort = 5060,
                        sipTcpPort = 5065,
                        sipTlsPort = 5065,
                        sipUdpEnabled = false,
                        sipTcpEnabled = true,
                        sipTlsEnabled = true,
                        rtpStart = 10000,
                        rtpEnd = 10199,
                        localNets = "10.0.0.0/8",
                    ),
                )
            }.status,
        )

        // Reject reserved internal port 8088 (400)
        assertEquals(
            HttpStatusCode.BadRequest,
            client.put("/api/settings") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    UpdateSystemSettingsRequest(
                        sipUdpPort = 5060,
                        sipTcpPort = 5060,
                        sipTlsPort = 8088,
                        sipUdpEnabled = false,
                        sipTcpEnabled = false,
                        sipTlsEnabled = true,
                        rtpStart = 10000,
                        rtpEnd = 10199,
                        localNets = "10.0.0.0/8",
                    ),
                )
            }.status,
        )

        // Reject enabled UDP trunk while UDP is disabled (400)
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/trunks") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    SipTrunkRequest(
                        name = "UdpTrunk",
                        authMode = "IP_AUTH",
                        host = "203.0.113.50",
                        port = 5060,
                        transport = "udp",
                        enabled = true,
                    ),
                )
            }.status,
        )

        // Re-enable UDP, create enabled UDP trunk, then reject disabling UDP (409)
        assertEquals(
            HttpStatusCode.OK,
            client.put("/api/settings") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    UpdateSystemSettingsRequest(
                        sipUdpPort = 5060,
                        sipTcpPort = 5060,
                        sipTlsPort = 5065,
                        sipUdpEnabled = true,
                        sipTcpEnabled = false,
                        sipTlsEnabled = true,
                        rtpStart = 10000,
                        rtpEnd = 10199,
                        localNets = "10.0.0.0/8",
                    ),
                )
            }.status,
        )
        assertEquals(
            HttpStatusCode.Created,
            client.post("/api/trunks") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    SipTrunkRequest(
                        name = "UdpTrunk",
                        authMode = "IP_AUTH",
                        host = "203.0.113.50",
                        port = 5060,
                        transport = "udp",
                        enabled = true,
                    ),
                )
            }.status,
        )
        assertEquals(
            HttpStatusCode.Conflict,
            client.put("/api/settings") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    UpdateSystemSettingsRequest(
                        sipUdpPort = 5060,
                        sipTcpPort = 5060,
                        sipTlsPort = 5065,
                        sipUdpEnabled = false,
                        sipTcpEnabled = false,
                        sipTlsEnabled = true,
                        rtpStart = 10000,
                        rtpEnd = 10199,
                        localNets = "10.0.0.0/8",
                    ),
                )
            }.status,
        )
    }

    @Test
    fun `enhanced ring groups, call flow CRUD, validation, reference integrity, backup fail-closed, and legacy migration`() = testApplication {
        // 1. Legacy ring_groups + inbound_routes migration (preserves MOH for non-default moh_class)
        val legacyFlowDbPath = tempDir.resolve("legacy-ring-flow.db")
        DriverManager.getConnection("jdbc:sqlite:${legacyFlowDbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute(
                    """
                    CREATE TABLE ring_groups (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        number VARCHAR(20) NOT NULL UNIQUE,
                        name VARCHAR(100) NOT NULL,
                        strategy VARCHAR(24) NOT NULL DEFAULT 'RING_ALL',
                        member_extension_ids_json TEXT NOT NULL,
                        ring_timeout INTEGER NOT NULL DEFAULT 30,
                        cid_prefix VARCHAR(40) NOT NULL DEFAULT '',
                        moh_class VARCHAR(40) NOT NULL DEFAULT 'default',
                        failover_dest_json TEXT NOT NULL,
                        enabled INTEGER NOT NULL DEFAULT 1
                    );
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO ring_groups (number, name, member_extension_ids_json, moh_class, failover_dest_json)
                    VALUES ('600', 'DefaultRG', '[]', 'default', '{"type":"HANGUP"}');
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    INSERT INTO ring_groups (number, name, member_extension_ids_json, moh_class, failover_dest_json)
                    VALUES ('601', 'JazzRG', '[]', 'jazz', '{"type":"HANGUP"}');
                    """.trimIndent(),
                )
                stmt.execute(
                    """
                    CREATE TABLE inbound_routes (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        name VARCHAR(100) NOT NULL,
                        trunk_id INTEGER,
                        did_pattern VARCHAR(64) NOT NULL DEFAULT '',
                        cid_filter VARCHAR(64) NOT NULL DEFAULT '',
                        cid_prefix VARCHAR(40) NOT NULL DEFAULT '',
                        priority INTEGER NOT NULL DEFAULT 10,
                        destination_json TEXT NOT NULL,
                        enabled INTEGER NOT NULL DEFAULT 1
                    );
                    """.trimIndent(),
                )
            }
        }
        DatabaseFactory(legacyFlowDbPath).use { it.init() }
        DriverManager.getConnection("jdbc:sqlite:${legacyFlowDbPath.toAbsolutePath()}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeQuery(
                    "SELECT number, ring_music_mode, connecting_audio_id, unavailable_audio_id, voicemail_skip_greeting FROM ring_groups ORDER BY number;",
                ).use { rs ->
                    assertTrue(rs.next())
                    assertEquals("600", rs.getString("number"))
                    assertEquals("RINGBACK", rs.getString("ring_music_mode"))
                    assertTrue(rs.getObject("connecting_audio_id") == null)
                    assertTrue(rs.getObject("unavailable_audio_id") == null)
                    assertEquals(1, rs.getInt("voicemail_skip_greeting"))

                    assertTrue(rs.next())
                    assertEquals("601", rs.getString("number"))
                    assertEquals("MOH", rs.getString("ring_music_mode"))
                    assertEquals(1, rs.getInt("voicemail_skip_greeting"))
                }
                val inrouteCols = mutableSetOf<String>()
                stmt.executeQuery("PRAGMA table_info(inbound_routes);").use { rs ->
                    while (rs.next()) inrouteCols.add(rs.getString("name").lowercase())
                }
                assertTrue("flow_json" in inrouteCols)
            }
        }

        // 2. API flows
        val cfg = testConfig(rateLimitMax = 100)
        application {
            configureSimplePbx(cfg, NoopAmiGateway())
        }
        val client = createClient {
            install(ContentNegotiation) { json(testJson) }
            install(HttpCookies)
        }

        assertEquals(
            HttpStatusCode.Created,
            client.post("/api/auth/setup") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(SetupRequest("admin", "StrongPass1!", "Admin", "en"))
            }.status,
        )

        val ext1 = client.post("/api/extensions") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "100", name = "Alice", endpointType = "SIP"))
        }.body<ExtensionDto>()
        val ext2 = client.post("/api/extensions") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(ExtensionRequest(number = "101", name = "Bob", endpointType = "SIP"))
        }.body<ExtensionDto>()
        val tg = client.post("/api/time-groups") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(TimeGroupRequest("Office", listOf(TimeRuleDto("09:00", "17:00", "mon-fri"))))
        }.body<TimeGroupDto>()
        val moh = client.post("/api/moh-classes") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(MohClassRequest("jazz"))
        }.body<MohClassDto>()
        val mohUnused = client.post("/api/moh-classes") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(MohClassRequest("ambient"))
        }.body<MohClassDto>()

        // Seed ANNOUNCEMENT and MOH audio files directly to avoid requiring ffmpeg in unit test container
        val (annAudioId, mohAudioId, flowAnnAudioId) = DatabaseFactory(cfg.dbFile).use { db ->
            db.init()
            db.tx {
                val annId = AudioFilesTable.insert {
                    it[name] = "Welcome"
                    it[category] = "ANNOUNCEMENT"
                    it[mohClass] = "default"
                    it[storageKey] = "annkey1"
                    it[originalFilename] = "welcome.wav"
                    it[durationSeconds] = 3
                    it[sizeBytes] = 1024
                    it[createdAt] = "2026-01-01T00:00:00Z"
                } get AudioFilesTable.id
                val mohId = AudioFilesTable.insert {
                    it[name] = "Track"
                    it[category] = "MOH"
                    it[mohClass] = "default"
                    it[storageKey] = "mohkey1"
                    it[originalFilename] = "track.wav"
                    it[durationSeconds] = 30
                    it[sizeBytes] = 4096
                    it[createdAt] = "2026-01-01T00:00:00Z"
                } get AudioFilesTable.id
                val flowAnnId = AudioFilesTable.insert {
                    it[name] = "FlowNotice"
                    it[category] = "ANNOUNCEMENT"
                    it[mohClass] = "default"
                    it[storageKey] = "flowann1"
                    it[originalFilename] = "notice.wav"
                    it[durationSeconds] = 2
                    it[sizeBytes] = 512
                    it[createdAt] = "2026-01-01T00:00:00Z"
                } get AudioFilesTable.id
                Triple(annId, mohId, flowAnnId)
            }
        }

        // Reject MOH audio in RingGroup connectingAudioId / unavailableAudioId and invalid ringMusicMode
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/ring-groups") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(RingGroupRequest(number = "610", name = "BadConn", memberExtensionIds = listOf(ext1.id), connectingAudioId = mohAudioId))
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/ring-groups") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(RingGroupRequest(number = "610", name = "BadUnavail", memberExtensionIds = listOf(ext1.id), unavailableAudioId = mohAudioId))
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/ring-groups") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(RingGroupRequest(number = "610", name = "BadMode", memberExtensionIds = listOf(ext1.id), ringMusicMode = "BOGUS"))
            }.status,
        )

        // Create enhanced RingGroup
        val rg = client.post("/api/ring-groups") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(
                RingGroupRequest(
                    number = "610",
                    name = "EnhancedRG",
                    memberExtensionIds = listOf(ext1.id),
                    ringMusicMode = "MOH",
                    mohClass = "default",
                    connectingAudioId = annAudioId,
                    unavailableAudioId = annAudioId,
                    voicemailSkipGreeting = false,
                ),
            )
        }.body<RingGroupDto>()
        assertEquals("MOH", rg.ringMusicMode)
        assertEquals(annAudioId, rg.connectingAudioId)
        assertEquals(annAudioId, rg.unavailableAudioId)
        assertFalse(rg.voicemailSkipGreeting)

        // Audio referenced by RingGroup returns 409 on delete
        assertEquals(
            HttpStatusCode.Conflict,
            client.delete("/api/audio/$annAudioId") { header("X-SimplePBX-CSRF", "1") }.status,
        )

        // CallFlow validation failures (400)
        val pos = CallFlowPosition(0.0, 0.0)
        // Missing START node
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/routes/inbound") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    InboundRouteRequest(
                        name = "NoStart",
                        flow = CallFlowDefinition(1, listOf(CallFlowNode("end1", CallFlowNodeType.END, "End", pos)), emptyList()),
                    ),
                )
            }.status,
        )
        // Invalid handle on splitOfflineBranch = true RING_GROUP
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/routes/inbound") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    InboundRouteRequest(
                        name = "BadHandle",
                        flow = CallFlowDefinition(
                            1,
                            listOf(
                                CallFlowNode("s", CallFlowNodeType.START, "Start", pos),
                                CallFlowNode("r", CallFlowNodeType.RING_GROUP, "RG", pos, CallFlowNodeConfig(memberExtensionIds = listOf(ext1.id), splitOfflineBranch = true)),
                                CallFlowNode("e", CallFlowNodeType.END, "End", pos),
                            ),
                            listOf(
                                CallFlowEdge("e1", "s", "next", "r"),
                                CallFlowEdge("e2", "r", "unavailable", "e"),
                            ),
                        ),
                    ),
                )
            }.status,
        )
        // Unguarded cycle: TIME_CONDITION -> AVAILABILITY_CHECK -> TIME_CONDITION
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/routes/inbound") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    InboundRouteRequest(
                        name = "Cycle",
                        flow = CallFlowDefinition(
                            1,
                            listOf(
                                CallFlowNode("s", CallFlowNodeType.START, "Start", pos),
                                CallFlowNode("tc", CallFlowNodeType.TIME_CONDITION, "TC", pos, CallFlowNodeConfig(timeGroupId = tg.id)),
                                CallFlowNode("av", CallFlowNodeType.AVAILABILITY_CHECK, "AV", pos, CallFlowNodeConfig(memberExtensionIds = listOf(ext1.id))),
                            ),
                            listOf(
                                CallFlowEdge("e1", "s", "next", "tc"),
                                CallFlowEdge("e2", "tc", "open", "av"),
                                CallFlowEdge("e3", "av", "available", "tc"),
                            ),
                        ),
                    ),
                )
            }.status,
        )
        // MOH audio in ANNOUNCEMENT node rejected (400)
        assertEquals(
            HttpStatusCode.BadRequest,
            client.post("/api/routes/inbound") {
                header("X-SimplePBX-CSRF", "1")
                contentType(ContentType.Application.Json)
                setBody(
                    InboundRouteRequest(
                        name = "MohAnn",
                        flow = CallFlowDefinition(
                            1,
                            listOf(
                                CallFlowNode("s", CallFlowNodeType.START, "Start", pos),
                                CallFlowNode("a", CallFlowNodeType.ANNOUNCEMENT, "Ann", pos, CallFlowNodeConfig(audioId = mohAudioId)),
                            ),
                            listOf(CallFlowEdge("e1", "s", "next", "a")),
                        ),
                    ),
                )
            }.status,
        )

        // Valid CallFlow CRUD (destination omitted -> defaults to HANGUP)
        val flow = CallFlowDefinition(
            version = 1,
            nodes = listOf(
                CallFlowNode("s", CallFlowNodeType.START, "Start", pos),
                CallFlowNode("tc", CallFlowNodeType.TIME_CONDITION, "Hours", pos, CallFlowNodeConfig(timeGroupId = tg.id)),
                CallFlowNode("rg_ref", CallFlowNodeType.RING_GROUP, "RefRG", pos, CallFlowNodeConfig(ringGroupId = rg.id)),
                CallFlowNode("ext_node", CallFlowNodeType.EXTENSION, "BobNode", pos, CallFlowNodeConfig(extensionId = ext2.id, ringMusicMode = "MOH", mohClass = moh.name)),
                CallFlowNode("amb_node", CallFlowNodeType.EXTENSION, "AmbRingback", pos, CallFlowNodeConfig(extensionId = ext2.id, ringMusicMode = "RINGBACK", mohClass = mohUnused.name)),
                CallFlowNode("ann_node", CallFlowNodeType.ANNOUNCEMENT, "Notice", pos, CallFlowNodeConfig(audioId = flowAnnAudioId)),
                CallFlowNode("ivr", CallFlowNodeType.IVR_MENU, "Menu", pos, CallFlowNodeConfig(greetingAudioId = annAudioId, ivrBranches = listOf(CallFlowIvrBranch("*", "Star")))),
                CallFlowNode("end", CallFlowNodeType.END, "Done", pos),
            ),
            edges = listOf(
                CallFlowEdge("e1", "s", "next", "tc"),
                CallFlowEdge("e2", "tc", "open", "ivr"),
                CallFlowEdge("e3", "tc", "closed", "ann_node"),
                CallFlowEdge("e4", "ann_node", "next", "ext_node"),
                CallFlowEdge("e5", "ivr", "digit_star", "rg_ref"),
                CallFlowEdge("e6", "ivr", "timeout", "amb_node"),
                CallFlowEdge("e7", "rg_ref", "unavailable", "end"),
            ),
        )
        val route = client.post("/api/routes/inbound") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody("""{"name":"VisualFlow","flow":${testJson.encodeToString(CallFlowDefinition.serializer(), flow)}}""")
        }.body<InboundRouteDto>()
        assertEquals(DestinationType.HANGUP, route.destination.type)
        assertEquals(flow, route.flow)

        // ReferenceChecker 409 for CallFlow refs (audio, timeGroup, ringGroup, extension, mohClass with MOH)
        assertEquals(HttpStatusCode.Conflict, client.delete("/api/audio/$flowAnnAudioId") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.Conflict, client.delete("/api/time-groups/${tg.id}") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.Conflict, client.delete("/api/ring-groups/${rg.id}") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.Conflict, client.delete("/api/extensions/${ext2.id}") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.Conflict, client.delete("/api/moh-classes/${moh.id}") { header("X-SimplePBX-CSRF", "1") }.status)
        // MoH class referenced only with ringMusicMode == RINGBACK is NOT blocked
        assertEquals(HttpStatusCode.OK, client.delete("/api/moh-classes/${mohUnused.id}") { header("X-SimplePBX-CSRF", "1") }.status)

        // Backup restore rejects tampered flow_json with unguarded cycle (fail closed)
        val backupArchive = client.post("/api/system/backup") { header("X-SimplePBX-CSRF", "1") }.bodyAsBytes()
        val tamperedDb = tempDir.resolve("tampered-flow.db")
        extractSingleFile(backupArchive, "simplepbx.db", tamperedDb)
        DatabaseFactory(tamperedDb).use { tdb ->
            tdb.init()
            val badCycle = CallFlowDefinition(
                1,
                listOf(
                    CallFlowNode("s", CallFlowNodeType.START, "Start", pos),
                    CallFlowNode("tc", CallFlowNodeType.TIME_CONDITION, "TC", pos),
                    CallFlowNode("av", CallFlowNodeType.AVAILABILITY_CHECK, "AV", pos, CallFlowNodeConfig(memberExtensionIds = listOf(ext1.id))),
                ),
                listOf(
                    CallFlowEdge("e1", "s", "next", "tc"),
                    CallFlowEdge("e2", "tc", "open", "av"),
                    CallFlowEdge("e3", "av", "available", "tc"),
                ),
            )
            tdb.tx {
                InboundRoutesTable.update({ InboundRoutesTable.id eq route.id }) {
                    it[flowJson] = testJson.encodeToString(CallFlowDefinition.serializer(), badCycle)
                }
            }
        }
        val tamperedArchive = createTarGz(mapOf("simplepbx.db" to Files.readAllBytes(tamperedDb)))
        DatabaseFactory(cfg.dbFile).use { db ->
            db.init()
            val configApply = ConfigApplyService(cfg, db, NoopAmiGateway(), testJson)
            val backupSvc = BackupService(cfg, db, configApply)
            assertThrows<Exception> {
                runBlocking { backupSvc.restoreBackup(tamperedArchive) }
            }
        }

        // Update route to remove flow -> flow becomes null
        val cleared = client.put("/api/routes/inbound/${route.id}") {
            header("X-SimplePBX-CSRF", "1")
            contentType(ContentType.Application.Json)
            setBody(InboundRouteRequest(name = "VisualFlow", destination = Destination(DestinationType.HANGUP), flow = null))
        }.body<InboundRouteDto>()
        assertEquals(null, cleared.flow)

        // Now flow audio, timeGroup, ringGroup, ext2, moh can be deleted
        assertEquals(HttpStatusCode.OK, client.delete("/api/audio/$flowAnnAudioId") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.OK, client.delete("/api/time-groups/${tg.id}") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.OK, client.delete("/api/ring-groups/${rg.id}") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.OK, client.delete("/api/extensions/${ext2.id}") { header("X-SimplePBX-CSRF", "1") }.status)
        assertEquals(HttpStatusCode.OK, client.delete("/api/moh-classes/${moh.id}") { header("X-SimplePBX-CSRF", "1") }.status)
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
