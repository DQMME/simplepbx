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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed interface AudioStreamSource {
    data class WavFile(val file: File, val downloadName: String) : AudioStreamSource
    data class SlnAsWav(val pcmFile: Path, val sampleRate: Int, val downloadName: String) : AudioStreamSource
}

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
        var sln48Target: Path? = null
        val (durationSec, storedSize) = withContext(Dispatchers.IO) {
            Files.createDirectories(targetBase)
            val tmpInput = Files.createTempFile("simplepbx-audio-", ".$ext")
            try {
                Files.write(tmpInput, fileBytes)
                val wav = AsteriskSanitizer.assertContainedPath(targetBase, targetBase.resolve("$storageKey.wav"))
                val sln16 = AsteriskSanitizer.assertContainedPath(targetBase, targetBase.resolve("$storageKey.sln16"))
                val sln48 = AsteriskSanitizer.assertContainedPath(targetBase, targetBase.resolve("$storageKey.sln48"))
                wavTarget = wav
                sln16Target = sln16
                sln48Target = sln48

                // SEC-06 & BUG-13: Strictly transcode via hardened ffmpeg flags; never fall back to raw copy
                val transcoded = transcodeWithFfmpeg(tmpInput, wav, sln16, sln48, category)
                if (!transcoded) {
                    runCatching { Files.deleteIfExists(wav) }
                    runCatching { Files.deleteIfExists(sln16) }
                    runCatching { Files.deleteIfExists(sln48) }
                    throw ApiException.BadRequest("Audio transcoding failed (invalid audio file or ffmpeg unavailable)")
                }
                val duration = probeDurationSeconds(wav)
                val size = if (Files.exists(sln48)) Files.size(sln48) else Files.size(wav)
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
                sln48Target?.let { runCatching { Files.deleteIfExists(it) } }
            }
            throw e
        }
        configApply.markDirty()
        return AudioFileDto(id, safeName, category, mohClass, storageKey, safeOriginalName, durationSec, storedSize, createdAt, highRes = true)
    }

    suspend fun resolveStreamSource(id: Int): AudioStreamSource {
        val dto = db.dbQuery {
            AudioFilesTable.selectAll().where { AudioFilesTable.id eq id }
                .singleOrNull()?.toDto() ?: throw ApiException.NotFound("Audio file not found")
        }
        val key = AsteriskSanitizer.validateStorageKey(dto.storageKey)
        val baseDir = resolveBaseDir(dto)
        val sln48Path = AsteriskSanitizer.assertContainedPath(baseDir, baseDir.resolve("$key.sln48"))
        if (Files.isRegularFile(sln48Path)) {
            return AudioStreamSource.SlnAsWav(sln48Path, HIGH_RES_SAMPLE_RATE, "${dto.name}.wav")
        }
        val wavPath = AsteriskSanitizer.assertContainedPath(baseDir, baseDir.resolve("$key.wav"))
        if (!Files.exists(wavPath)) {
            throw ApiException.NotFound("Audio file missing on disk")
        }
        return AudioStreamSource.WavFile(wavPath.toFile(), "${dto.name}.wav")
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
            listOf("$key.wav", "$key.sln16", "$key.sln48").forEach { filename ->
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

    private fun transcodeWithFfmpeg(
        input: Path,
        wavTarget: Path,
        sln16Target: Path,
        sln48Target: Path,
        category: String,
    ): Boolean {
        val lra = if (category == "MOH") "11" else "7"
        val filterBase = "highpass=f=60,loudnorm=I=-16:TP=-1.5:LRA=$lra"
        val sln48Ok = runProcess(
            listOf(
                "ffmpeg", "-nostdin",
                "-protocol_whitelist", "file",
                "-format_whitelist", FORMAT_WHITELIST,
                "-y", "-i", input.toString(),
                "-t", MAX_DURATION_SECONDS,
                "-fs", MAX_SLN48_OUTPUT_BYTES,
                "-af", "$filterBase,aresample=48000:resampler=soxr:precision=28:dither_method=triangular",
                "-ar", "48000", "-ac", "1", "-f", "s16le",
                sln48Target.toString(),
            ),
            timeoutSeconds = 45,
        ).first
        val slnOk = runProcess(
            listOf(
                "ffmpeg", "-nostdin",
                "-protocol_whitelist", "file",
                "-format_whitelist", FORMAT_WHITELIST,
                "-y", "-i", input.toString(),
                "-t", MAX_DURATION_SECONDS,
                "-fs", MAX_OUTPUT_BYTES,
                "-af", "$filterBase,aresample=16000:resampler=soxr:precision=28:dither_method=triangular",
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
                "-af", "$filterBase,highpass=f=80,lowpass=f=3700,aresample=8000:resampler=soxr:precision=28:dither_method=triangular",
                "-ar", "8000", "-ac", "1", "-c:a", "pcm_s16le",
                wavTarget.toString(),
            ),
            timeoutSeconds = 30,
        ).first
        if (!wavOk || !slnOk || !sln48Ok) {
            runCatching { Files.deleteIfExists(sln48Target) }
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

    private fun ResultRow.toDto(): AudioFileDto {
        val category = this[AudioFilesTable.category]
        val mohClass = this[AudioFilesTable.mohClass]
        val storageKey = this[AudioFilesTable.storageKey]
        val hasHighRes = runCatching {
            val baseDir = if (category == "MOH") {
                if (mohClass == "default") config.mohDir
                else AsteriskSanitizer.assertContainedPath(config.mohDir, config.mohDir.resolve(mohClass))
            } else {
                config.soundsDir
            }
            val sln48 = AsteriskSanitizer.assertContainedPath(baseDir, baseDir.resolve("${AsteriskSanitizer.validateStorageKey(storageKey)}.sln48"))
            Files.isRegularFile(sln48)
        }.getOrDefault(false)
        return AudioFileDto(
            id = this[AudioFilesTable.id],
            name = this[AudioFilesTable.name],
            category = category,
            mohClass = mohClass,
            storageKey = storageKey,
            originalFilename = this[AudioFilesTable.originalFilename],
            durationSeconds = this[AudioFilesTable.durationSeconds],
            sizeBytes = this[AudioFilesTable.sizeBytes],
            createdAt = this[AudioFilesTable.createdAt],
            highRes = hasHighRes,
        )
    }

    companion object {
        const val MAX_UPLOAD_BYTES = 25 * 1024 * 1024
        const val HIGH_RES_SAMPLE_RATE = 48_000
        private const val MAX_OUTPUT_BYTES = "25000000"
        private const val MAX_SLN48_OUTPUT_BYTES = "64000000"
        private const val MAX_DURATION_SECONDS = "600"
        private const val MAX_CAPTURED_OUTPUT_BYTES = 64 * 1024
        private const val FORMAT_WHITELIST = "wav,mp3,ogg,flac,mov,mp4,m4a,aac"

        fun buildPcmWavHeader(dataSize: Long, sampleRate: Int, channels: Int = 1, bitsPerSample: Int = 16): ByteArray {
            val clampedDataSize = dataSize.coerceAtMost(0xFFFF_FFFFL - 36L).toInt()
            val byteRate = sampleRate * channels * (bitsPerSample / 8)
            val blockAlign = (channels * (bitsPerSample / 8)).toShort()
            val buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            buf.put("RIFF".toByteArray(Charsets.US_ASCII))
            buf.putInt(36 + clampedDataSize)
            buf.put("WAVE".toByteArray(Charsets.US_ASCII))
            buf.put("fmt ".toByteArray(Charsets.US_ASCII))
            buf.putInt(16)
            buf.putShort(1) // PCM
            buf.putShort(channels.toShort())
            buf.putInt(sampleRate)
            buf.putInt(byteRate)
            buf.putShort(blockAlign)
            buf.putShort(bitsPerSample.toShort())
            buf.put("data".toByteArray(Charsets.US_ASCII))
            buf.putInt(clampedDataSize)
            return buf.array()
        }
    }
}
