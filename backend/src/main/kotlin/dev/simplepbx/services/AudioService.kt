package dev.simplepbx.services

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AudioFilesTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.db.MohClassesTable
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.AudioFileDto
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

class AudioService(
    private val config: AppConfig,
    private val db: DatabaseFactory,
    private val refs: ReferenceChecker,
    private val configApply: ConfigApplyService,
) {
    private val logger = LoggerFactory.getLogger(AudioService::class.java)
    private val allowedCategories = setOf("ANNOUNCEMENT", "MOH")

    suspend fun list(category: String? = null): List<AudioFileDto> = db.dbQuery {
        val rows = if (!category.isNullOrBlank()) {
            val cat = category.uppercase()
            if (cat !in allowedCategories) throw ApiException.BadRequest("category must be ANNOUNCEMENT or MOH")
            AudioFilesTable.selectAll().where { AudioFilesTable.category eq cat }
        } else {
            AudioFilesTable.selectAll()
        }
        rows.map { it.toDto() }.sortedByDescending { it.createdAt }
    }

    suspend fun upload(
        name: String,
        categoryRaw: String,
        mohClassRaw: String?,
        originalFilename: String,
        fileBytes: ByteArray,
    ): AudioFileDto {
        if (fileBytes.isEmpty()) throw ApiException.BadRequest("Uploaded audio file is empty")
        if (fileBytes.size > MAX_UPLOAD_BYTES) throw ApiException.PayloadTooLarge("Audio file exceeds 25 MB limit")

        val safeName = AsteriskSanitizer.validateName(name)
        val category = categoryRaw.uppercase()
        if (category !in allowedCategories) throw ApiException.BadRequest("category must be ANNOUNCEMENT or MOH")
        val mohClass = if (category == "MOH") {
            AsteriskSanitizer.validateMohClass(mohClassRaw?.ifBlank { "default" } ?: "default")
        } else {
            "default"
        }
        if (category == "MOH") {
            db.dbQuery {
                if (MohClassesTable.selectAll().where { MohClassesTable.name eq mohClass }.empty()) {
                    throw ApiException.BadRequest("MoH class '$mohClass' does not exist")
                }
            }
        }

        val ext = AsteriskSanitizer.validateAudioExtension(originalFilename)
        val storageKey = UUID.randomUUID().toString().replace("-", "")
        val targetBase = if (category == "MOH") {
            if (mohClass == "default") config.mohDir else AsteriskSanitizer.assertContainedPath(config.mohDir, config.mohDir.resolve(mohClass))
        } else {
            config.soundsDir
        }

        var wavTarget: Path? = null
        var sln16Target: Path? = null
        val (durationSec, storedSize) = withContext(Dispatchers.IO) {
            Files.createDirectories(targetBase)
            val tmpInput = Files.createTempFile("simplepbx-audio-", ".$ext")
            try {
                Files.write(tmpInput, fileBytes)
                val wav = AsteriskSanitizer.assertContainedPath(targetBase, targetBase.resolve("$storageKey.wav"))
                val sln16 = AsteriskSanitizer.assertContainedPath(targetBase, targetBase.resolve("$storageKey.sln16"))
                wavTarget = wav
                sln16Target = sln16

                // SEC-06 & BUG-13: Strictly transcode via hardened ffmpeg flags; never fall back to raw copy
                val transcoded = transcodeWithFfmpeg(tmpInput, wav, sln16)
                if (!transcoded) {
                    runCatching { Files.deleteIfExists(wav) }
                    runCatching { Files.deleteIfExists(sln16) }
                    throw ApiException.BadRequest("Audio transcoding failed (invalid audio file or ffmpeg unavailable)")
                }
                val duration = probeDurationSeconds(wav)
                val size = Files.size(wav)
                duration to size
            } finally {
                runCatching { Files.deleteIfExists(tmpInput) }
            }
        }

        val createdAt = Instant.now().toString()
        val safeOriginalName = originalFilename.substringAfterLast('/').substringAfterLast('\\').take(180)
        // BUG-42: Clean up generated audio files if DB insert fails
        val id = try {
            db.dbQuery {
                AudioFilesTable.insert {
                    it[AudioFilesTable.name] = safeName
                    it[AudioFilesTable.category] = category
                    it[AudioFilesTable.mohClass] = mohClass
                    it[AudioFilesTable.storageKey] = storageKey
                    it[AudioFilesTable.originalFilename] = safeOriginalName
                    it[durationSeconds] = durationSec
                    it[sizeBytes] = storedSize
                    it[AudioFilesTable.createdAt] = createdAt
                } get AudioFilesTable.id
            }
        } catch (e: Exception) {
            withContext(Dispatchers.IO) {
                wavTarget?.let { runCatching { Files.deleteIfExists(it) } }
                sln16Target?.let { runCatching { Files.deleteIfExists(it) } }
            }
            throw e
        }
        configApply.markDirty()
        return AudioFileDto(id, safeName, category, mohClass, storageKey, safeOriginalName, durationSec, storedSize, createdAt)
    }

    suspend fun resolveStreamFile(id: Int): Pair<File, String> {
        val dto = db.dbQuery {
            AudioFilesTable.selectAll().where { AudioFilesTable.id eq id }
                .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Audio file not found")
        }
        val key = AsteriskSanitizer.validateStorageKey(dto.storageKey)
        val baseDir = resolveBaseDir(dto)
        val wavPath = AsteriskSanitizer.assertContainedPath(baseDir, baseDir.resolve("$key.wav"))
        if (!Files.exists(wavPath)) {
            throw ApiException.NotFound("Audio file missing on disk")
        }
        return wavPath.toFile() to "${dto.name}.wav"
    }

    suspend fun delete(id: Int) {
        val dto = db.dbQuery {
            val found = AudioFilesTable.selectAll().where { AudioFilesTable.id eq id }
                .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Audio file not found")
            refs.assertNoReferences("Audio file", refs.referencesToAudio(id))
            AudioFilesTable.deleteWhere { AudioFilesTable.id eq id }
            found
        }
        withContext(Dispatchers.IO) {
            val key = AsteriskSanitizer.validateStorageKey(dto.storageKey)
            val baseDir = resolveBaseDir(dto)
            listOf("$key.wav", "$key.sln16").forEach { filename ->
                runCatching {
                    val path = AsteriskSanitizer.assertContainedPath(baseDir, baseDir.resolve(filename))
                    Files.deleteIfExists(path)
                }
            }
        }
        configApply.markDirty()
    }

    private fun resolveBaseDir(dto: AudioFileDto): Path =
        if (dto.category == "MOH") {
            if (dto.mohClass == "default") config.mohDir
            else AsteriskSanitizer.assertContainedPath(config.mohDir, config.mohDir.resolve(dto.mohClass))
        } else {
            config.soundsDir
        }

    private fun transcodeWithFfmpeg(input: Path, wavTarget: Path, sln16Target: Path): Boolean {
        val slnOk = runProcess(
            listOf(
                "ffmpeg", "-nostdin",
                "-protocol_whitelist", "file",
                "-format_whitelist", FORMAT_WHITELIST,
                "-y", "-i", input.toString(),
                "-t", MAX_DURATION_SECONDS,
                "-fs", MAX_OUTPUT_BYTES,
                "-ar", "16000", "-ac", "1", "-f", "s16le",
                sln16Target.toString(),
            ),
            timeoutSeconds = 30,
        ).first
        val wavOk = runProcess(
            listOf(
                "ffmpeg", "-nostdin",
                "-protocol_whitelist", "file",
                "-format_whitelist", FORMAT_WHITELIST,
                "-y", "-i", input.toString(),
                "-t", MAX_DURATION_SECONDS,
                "-fs", MAX_OUTPUT_BYTES,
                "-ar", "8000", "-ac", "1", "-c:a", "pcm_s16le",
                wavTarget.toString(),
            ),
            timeoutSeconds = 30,
        ).first
        if (!wavOk || !slnOk) {
            runCatching { Files.deleteIfExists(sln16Target) }
            runCatching { Files.deleteIfExists(wavTarget) }
            return false
        }
        return true
    }

    private fun probeDurationSeconds(path: Path): Int {
        val (ok, output) = runProcess(
            listOf(
                "ffprobe",
                "-protocol_whitelist", "file",
                "-format_whitelist", FORMAT_WHITELIST,
                "-v", "error",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                path.toString(),
            ),
            timeoutSeconds = 10,
        )
        return if (ok) {
            output.trim().toDoubleOrNull()?.toInt()?.coerceAtLeast(0) ?: 0
        } else {
            0
        }
    }

    /**
     * Drains merged stdout/stderr concurrently with a capped buffer before waitFor() so pipes can never deadlock.
     */
    private fun runProcess(command: List<String>, timeoutSeconds: Long): Pair<Boolean, String> {
        return try {
            val proc = ProcessBuilder(command).redirectErrorStream(true).start()
            val out = ByteArrayOutputStream()
            val readerThread = Thread {
                runCatching {
                    proc.inputStream.use { stream ->
                        val buf = ByteArray(4096)
                        var captured = 0
                        while (true) {
                            val n = stream.read(buf)
                            if (n <= 0) break
                            val remaining = MAX_CAPTURED_OUTPUT_BYTES - captured
                            if (remaining > 0) {
                                val toWrite = minOf(n, remaining)
                                out.write(buf, 0, toWrite)
                                captured += toWrite
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
            val finished = proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                readerThread.join(1_000)
                logger.warn("Audio command timed out: {}", command.firstOrNull())
                return false to ""
            }
            readerThread.join(2_000)
            val text = out.toString(Charsets.UTF_8)
            val ok = proc.exitValue() == 0
            if (!ok) {
                logger.debug("Audio command '{}' exited {}: {}", command.firstOrNull(), proc.exitValue(), text.take(200))
            }
            ok to text
        } catch (e: Exception) {
            logger.warn("Audio command '{}' failed: {}", command.firstOrNull(), e.message)
            false to ""
        }
    }

    private fun ResultRow.toDto() = AudioFileDto(
        id = this[AudioFilesTable.id],
        name = this[AudioFilesTable.name],
        category = this[AudioFilesTable.category],
        mohClass = this[AudioFilesTable.mohClass],
        storageKey = this[AudioFilesTable.storageKey],
        originalFilename = this[AudioFilesTable.originalFilename],
        durationSeconds = this[AudioFilesTable.durationSeconds],
        sizeBytes = this[AudioFilesTable.sizeBytes],
        createdAt = this[AudioFilesTable.createdAt],
    )

    companion object {
        const val MAX_UPLOAD_BYTES = 25 * 1024 * 1024
        private const val MAX_OUTPUT_BYTES = "25000000"
        private const val MAX_DURATION_SECONDS = "600"
        private const val MAX_CAPTURED_OUTPUT_BYTES = 64 * 1024
        private const val FORMAT_WHITELIST = "wav,mp3,ogg,flac,mov,mp4,m4a,aac"
    }
}
