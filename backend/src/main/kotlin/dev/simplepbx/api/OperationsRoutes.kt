package dev.simplepbx.api

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.asterisk.LiveStateService
import dev.simplepbx.asterisk.SipWebSocketProxy
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.AcmeProviderCatalog
import dev.simplepbx.domain.AcmeTriggerRequest
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.ApiScope
import dev.simplepbx.domain.HangupChannelRequest
import dev.simplepbx.domain.MohClassRequest
import dev.simplepbx.domain.OkResponse
import dev.simplepbx.domain.UpdateAcmeConfigRequest
import dev.simplepbx.domain.UpdateSystemSettingsRequest
import dev.simplepbx.domain.VoicemailMoveRequest
import dev.simplepbx.security.ApiTokenService
import dev.simplepbx.security.AuthService
import dev.simplepbx.security.createRequireAuthPlugin
import dev.simplepbx.security.resolveAuth
import dev.simplepbx.security.withScope
import dev.simplepbx.services.AcmeService
import dev.simplepbx.services.AudioService
import dev.simplepbx.services.AudioStreamSource
import dev.simplepbx.services.BackupService
import dev.simplepbx.services.CdrFilter
import dev.simplepbx.services.CdrService
import dev.simplepbx.services.MohClassService
import dev.simplepbx.services.PublicIpDetector
import dev.simplepbx.services.SystemService
import dev.simplepbx.services.SystemSettingsService
import dev.simplepbx.services.VoicemailService
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.server.application.install
import io.ktor.server.plugins.ratelimit.RateLimitName
import io.ktor.server.plugins.ratelimit.rateLimit
import io.ktor.server.request.receive
import io.ktor.server.request.receiveMultipart
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.websocket.webSocket
import io.ktor.utils.io.readAvailable
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

fun Route.registerOperationsRoutes(
    config: AppConfig,
    authService: AuthService,
    apiTokenService: ApiTokenService,
    db: DatabaseFactory,
    json: Json,
    voicemail: VoicemailService,
    audio: AudioService,
    mohClasses: MohClassService,
    cdrs: CdrService,
    liveState: LiveStateService,
    configApply: ConfigApplyService,
    settings: SystemSettingsService,
    system: SystemService,
    backup: BackupService,
    publicIpDetector: PublicIpDetector,
    acme: AcmeService,
    sipWsProxy: SipWebSocketProxy,
) {
    val activeEventWsCount = AtomicInteger(0)

    route("/api") {
        route("/voicemail") {
            withScope(authService, db, apiTokenService, ApiScope.VOICEMAIL_READ) {
                get {
                    val mailbox = call.request.queryParameters["mailbox"]
                    val folder = call.request.queryParameters["folder"]
                    call.respond(voicemail.list(mailbox, folder))
                }
                get("/{mailbox}/{folder}/{msgId}/audio") {
                    val file = voicemail.resolveAudioFile(
                        call.stringParam("mailbox"),
                        call.stringParam("folder"),
                        call.stringParam("msgId"),
                    )
                    call.response.header(HttpHeaders.ContentType, "audio/wav")
                    call.respondFile(file)
                }
            }
            withScope(authService, db, apiTokenService, ApiScope.VOICEMAIL_WRITE) {
                post("/{mailbox}/{folder}/{msgId}/move") {
                    val req = call.receive<VoicemailMoveRequest>()
                    val moved = voicemail.move(
                        call.stringParam("mailbox"),
                        call.stringParam("folder"),
                        call.stringParam("msgId"),
                        req.targetFolder,
                    )
                    call.respond(moved)
                }
                delete("/{mailbox}/{folder}/{msgId}") {
                    voicemail.delete(
                        call.stringParam("mailbox"),
                        call.stringParam("folder"),
                        call.stringParam("msgId"),
                    )
                    call.respond(OkResponse())
                }
            }
        }

        route("/audio") {
            withScope(authService, db, apiTokenService, ApiScope.AUDIO_READ) {
                get {
                    call.respond(audio.list(call.request.queryParameters["category"]))
                }
                get("/{id}/stream") {
                    when (val source = audio.resolveStreamSource(call.intParam("id"))) {
                        is AudioStreamSource.SlnAsWav -> {
                            val safeFilename = source.downloadName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                            val pcmSize = Files.size(source.pcmFile)
                            val header = AudioService.buildPcmWavHeader(pcmSize, source.sampleRate)
                            call.response.header(
                                HttpHeaders.ContentDisposition,
                                ContentDisposition.Inline.withParameter(ContentDisposition.Parameters.FileName, safeFilename).toString(),
                            )
                            call.respondOutputStream(ContentType.parse("audio/wav")) {
                                write(header)
                                Files.newInputStream(source.pcmFile).use { input ->
                                    input.copyTo(this)
                                }
                            }
                        }
                        is AudioStreamSource.WavFile -> {
                            val safeFilename = source.downloadName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                            call.response.header(HttpHeaders.ContentType, "audio/wav")
                            call.response.header(
                                HttpHeaders.ContentDisposition,
                                ContentDisposition.Inline.withParameter(ContentDisposition.Parameters.FileName, safeFilename).toString(),
                            )
                            call.respondFile(source.file)
                        }
                    }
                }
            }
            withScope(authService, db, apiTokenService, ApiScope.AUDIO_WRITE) {
                rateLimit(RateLimitName("upload")) {
                    post {
                        val multipart = call.receiveMultipart(formFieldLimit = 30L * 1024L * 1024L)
                        var name = ""
                        var category = "ANNOUNCEMENT"
                        var mohClass: String? = null
                        var filename = ""
                        var bytes: ByteArray? = null

                        multipart.forEachPart { part ->
                            when (part) {
                                is PartData.FormItem -> {
                                    when (part.name) {
                                        "name" -> name = part.value
                                        "category" -> category = part.value
                                        "mohClass" -> mohClass = part.value
                                    }
                                }
                                is PartData.FileItem -> {
                                    if (part.name == "file") {
                                        filename = part.originalFileName.orEmpty()
                                        bytes = part.readBytesLimited(AudioService.MAX_UPLOAD_BYTES)
                                    }
                                }
                                else -> Unit
                            }
                            part.release()
                        }
                        val fileBytes = bytes ?: throw ApiException.BadRequest("Missing multipart field 'file'")
                        val effectiveName = name.ifBlank { filename.substringBeforeLast('.') }
                        val created = audio.upload(effectiveName, category, mohClass, filename, fileBytes)
                        call.respond(HttpStatusCode.Created, created)
                    }
                }
                delete("/{id}") {
                    audio.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/moh-classes") {
            withScope(authService, db, apiTokenService, ApiScope.AUDIO_READ) {
                get { call.respond(mohClasses.list()) }
            }
            withScope(authService, db, apiTokenService, ApiScope.AUDIO_WRITE) {
                post {
                    val req = call.receive<MohClassRequest>()
                    call.respond(HttpStatusCode.Created, mohClasses.create(req))
                }
                delete("/{id}") {
                    mohClasses.delete(call.intParam("id"))
                    call.respond(OkResponse())
                }
            }
        }

        route("/cdrs") {
            withScope(authService, db, apiTokenService, ApiScope.CDRS_READ) {
                get {
                    val filter = CdrFilter(
                        direction = call.request.queryParameters["direction"],
                        disposition = call.request.queryParameters["disposition"],
                        search = call.request.queryParameters["search"],
                        from = call.request.queryParameters["from"],
                        to = call.request.queryParameters["to"],
                        page = call.request.queryParameters["page"]?.toIntOrNull() ?: 1,
                        pageSize = call.request.queryParameters["pageSize"]?.toIntOrNull() ?: 50,
                    )
                    call.respond(cdrs.query(filter))
                }
                get("/export") {
                    val filter = CdrFilter(
                        direction = call.request.queryParameters["direction"],
                        disposition = call.request.queryParameters["disposition"],
                        search = call.request.queryParameters["search"],
                        from = call.request.queryParameters["from"],
                        to = call.request.queryParameters["to"],
                    )
                    val csv = cdrs.exportCsv(filter)
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "simplepbx-cdr.csv").toString(),
                    )
                    call.respondText(csv, ContentType.Text.CSV)
                }
            }
        }

        route("/live") {
            withScope(authService, db, apiTokenService, ApiScope.DASHBOARD_READ) {
                get("/state") {
                    call.respond(liveState.refreshSnapshot(queryAmi = true))
                }
            }
            withScope(authService, db, apiTokenService, ApiScope.LIVE_CONTROL) {
                post("/channels/hangup") {
                    val req = call.receive<HangupChannelRequest>()
                    liveState.hangupChannel(req.channel)
                    call.respond(OkResponse())
                }
            }
        }

        route("/config") {
            withScope(authService, db, apiTokenService, ApiScope.CONFIG_READ) {
                get("/status") { call.respond(configApply.getStatus()) }
                get("/preview") { call.respond(configApply.previewConfig()) }
                get("/export") {
                    val archive = configApply.exportTarGz()
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "simplepbx-asterisk-config.tar.gz").toString(),
                    )
                    call.respondBytes(archive, ContentType.parse("application/gzip"))
                }
            }
            withScope(authService, db, apiTokenService, ApiScope.CONFIG_APPLY) {
                post("/apply") { call.respond(configApply.applyConfig()) }
            }
        }

        route("/settings") {
            withScope(authService, db, apiTokenService, ApiScope.SYSTEM_READ) {
                get { call.respond(settings.get()) }
                get("/detect-ip") { call.respond(publicIpDetector.detect()) }
            }
            withScope(authService, db, apiTokenService, ApiScope.SYSTEM_WRITE) {
                put {
                    val req = call.receive<UpdateSystemSettingsRequest>()
                    call.respond(settings.update(req))
                }
            }
        }

        route("/acme") {
            withScope(authService, db, apiTokenService, ApiScope.SYSTEM_READ) {
                get("/providers") { call.respond(AcmeProviderCatalog.all) }
                get("/status") { call.respond(acme.getOverview()) }
            }
            withScope(authService, db, apiTokenService, ApiScope.SYSTEM_WRITE) {
                put("/config") {
                    val req = call.receive<UpdateAcmeConfigRequest>()
                    call.respond(acme.updateConfig(req))
                }
                rateLimit(RateLimitName("acme-trigger")) {
                    post("/trigger") {
                        val req = call.receive<AcmeTriggerRequest>()
                        call.respond(HttpStatusCode.Accepted, acme.trigger(req))
                    }
                }
                post("/reload") { call.respond(acme.reloadAsteriskTls()) }
            }
        }

        route("/system") {
            withScope(authService, db, apiTokenService, ApiScope.SYSTEM_READ) {
                get("/diagnostics") { call.respond(system.getDiagnostics()) }
            }
            withScope(authService, db, apiTokenService, ApiScope.SYSTEM_WRITE) {
                post("/backup") {
                    val archivePath = backup.createBackupToFile()
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "simplepbx-backup.tar.gz").toString(),
                    )
                    try {
                        call.respondOutputStream(ContentType.parse("application/gzip")) {
                            Files.newInputStream(archivePath).use { input ->
                                input.copyTo(this)
                            }
                        }
                    } finally {
                        runCatching {
                            Files.deleteIfExists(archivePath)
                            Files.deleteIfExists(archivePath.parent)
                        }
                    }
                }
                rateLimit(RateLimitName("upload")) {
                    post("/restore") {
                        val multipart = call.receiveMultipart(formFieldLimit = 105L * 1024L * 1024L)
                        var tmpArchive: Path? = null
                        try {
                            multipart.forEachPart { part ->
                                if (part is PartData.FileItem && (part.name == "file" || part.name == "backup")) {
                                    tmpArchive = part.streamToTempFile(config.dataDir, BackupService.MAX_ARCHIVE_BYTES)
                                }
                                part.release()
                            }
                            val path = tmpArchive ?: throw ApiException.BadRequest("Missing backup archive file")
                            backup.restoreBackupFromFile(path)
                            call.respond(OkResponse())
                        } finally {
                            tmpArchive?.let { runCatching { Files.deleteIfExists(it) } }
                        }
                    }
                }
            }
        }
    }

    // Authenticated real-time event WebSocket with CSWSH Origin check and connection cap
    route("/ws/events") {
        install(createRequireAuthPlugin(authService, db, config, respondPlain401 = true))
        webSocket {
            if (call.resolveAuth(authService, db) == null) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
                return@webSocket
            }
            if (activeEventWsCount.incrementAndGet() > MAX_EVENT_WS_CONNECTIONS) {
                activeEventWsCount.decrementAndGet()
                close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "Too many event listeners"))
                return@webSocket
            }
            try {
                val initialSnapshot = liveState.refreshSnapshot()
                val initEnvelope = buildJsonObject {
                    put("type", "state_sync")
                    put("payload", json.encodeToJsonElement(initialSnapshot))
                }
                send(Frame.Text(json.encodeToString(JsonElement.serializer(), initEnvelope)))

                liveState.wsEvents.collect { message ->
                    send(Frame.Text(message))
                }
            } finally {
                activeEventWsCount.decrementAndGet()
            }
        }
    }

    // Authenticated Asterisk SIP WebSocket proxy
    sipWsProxy.register(this)
}

private const val MAX_EVENT_WS_CONNECTIONS = 32

private suspend fun PartData.FileItem.readBytesLimited(maxBytes: Int): ByteArray {
    val channel = provider()
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    var total = 0
    while (!channel.isClosedForRead) {
        val read = channel.readAvailable(chunk, 0, chunk.size)
        if (read == -1) break
        if (read == 0) continue
        total += read
        if (total > maxBytes) {
            throw ApiException.PayloadTooLarge("Uploaded file exceeds maximum allowed size")
        }
        out.write(chunk, 0, read)
    }
    return out.toByteArray()
}

private suspend fun PartData.FileItem.streamToTempFile(dataDir: Path, maxBytes: Int): Path {
    val staging = dataDir.resolve(".staging")
    Files.createDirectories(staging)
    runCatching {
        Files.setPosixFilePermissions(
            staging,
            java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"),
        )
    }
    val fileAttrs = runCatching {
        java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
            java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"),
        )
    }.getOrNull()
    val tmp = if (fileAttrs != null) {
        Files.createTempFile(staging, "restore-upload-", ".tar.gz", fileAttrs)
    } else {
        Files.createTempFile(staging, "restore-upload-", ".tar.gz")
    }
    val channel = provider()
    val chunk = ByteArray(8192)
    var total = 0L
    try {
        Files.newOutputStream(tmp).buffered().use { out ->
            while (!channel.isClosedForRead) {
                val read = channel.readAvailable(chunk, 0, chunk.size)
                if (read == -1) break
                if (read == 0) continue
                total += read
                if (total > maxBytes) {
                    throw ApiException.PayloadTooLarge("Uploaded backup exceeds maximum allowed size")
                }
                out.write(chunk, 0, read)
            }
        }
        return tmp
    } catch (e: Exception) {
        runCatching { Files.deleteIfExists(tmp) }
        throw e
    }
}
