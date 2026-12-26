package dev.simplepbx.services

import dev.simplepbx.asterisk.LiveStateService
import dev.simplepbx.config.AppConfig
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.VoicemailMessageDto
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

class VoicemailService(
    private val config: AppConfig,
    private val liveState: LiveStateService,
) {
    private val defaultRoot: Path get() = config.voicemailDir.resolve("default")
    // BUG-34: Serialize move/delete operations so message numbering cannot collide
    private val opMutex = Mutex()

    suspend fun list(mailboxFilter: String? = null, folderFilter: String? = null): List<VoicemailMessageDto> =
        withContext(Dispatchers.IO) {
            if (!Files.isDirectory(defaultRoot, LinkOption.NOFOLLOW_LINKS)) return@withContext emptyList()
            val folders = if (!folderFilter.isNullOrBlank()) {
                listOf(AsteriskSanitizer.validateFolder(folderFilter))
            } else {
                listOf("INBOX", "Old")
            }

            val mailboxes = if (!mailboxFilter.isNullOrBlank()) {
                val mb = AsteriskSanitizer.validateMailbox(mailboxFilter)
                listOf(mb)
            } else {
                Files.list(defaultRoot).use { stream ->
                    stream.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                        .map { it.fileName.toString() }
                        .filter { it.matches(Regex("^\\d{1,12}$")) }
                        .sorted()
                        .toList()
                }
            }

            val messages = mutableListOf<VoicemailMessageDto>()
            for (mb in mailboxes) {
                val mbDir = runCatching { AsteriskSanitizer.assertContainedPath(defaultRoot, defaultRoot.resolve(mb)) }.getOrNull()
                    ?: continue
                if (!Files.isDirectory(mbDir, LinkOption.NOFOLLOW_LINKS)) continue
                for (folder in folders) {
                    val folderDir = runCatching { AsteriskSanitizer.assertContainedPath(defaultRoot, mbDir.resolve(folder)) }.getOrNull()
                        ?: continue
                    if (!Files.isDirectory(folderDir, LinkOption.NOFOLLOW_LINKS)) continue
                    Files.list(folderDir).use { stream ->
                        stream.filter {
                            val fn = it.fileName.toString()
                            fn.matches(Regex("^msg\\d{4}\\.txt$")) &&
                                Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) &&
                                runCatching { AsteriskSanitizer.assertContainedPath(defaultRoot, it) }.isSuccess
                        }.forEach { txtPath ->
                            val msgId = txtPath.fileName.toString().removeSuffix(".txt")
                            val wav16Path = folderDir.resolve("$msgId.wav16")
                            val wavPath = folderDir.resolve("$msgId.wav")
                            val meta = parseMessageMetadata(txtPath)
                            val hasWav16 = Files.isRegularFile(wav16Path, LinkOption.NOFOLLOW_LINKS) &&
                                runCatching { AsteriskSanitizer.assertContainedPath(defaultRoot, wav16Path) }.isSuccess
                            val hasWav = Files.isRegularFile(wavPath, LinkOption.NOFOLLOW_LINKS) &&
                                runCatching { AsteriskSanitizer.assertContainedPath(defaultRoot, wavPath) }.isSuccess
                            messages.add(
                                VoicemailMessageDto(
                                    mailbox = mb,
                                    folder = folder,
                                    msgId = msgId,
                                    callerId = meta["callerid"].orEmpty(),
                                    origDate = meta["origdate"].orEmpty(),
                                    origTime = meta["origtime"]?.toLongOrNull() ?: 0L,
                                    durationSeconds = meta["duration"]?.toIntOrNull() ?: 0,
                                    hasAudio = hasWav16 || hasWav,
                                ),
                            )
                        }
                    }
                }
            }
            messages.sortedByDescending { it.origTime }
        }

    suspend fun unreadCount(): Int = list(folderFilter = "INBOX").size

    suspend fun resolveAudioFile(mailbox: String, folder: String, msgId: String): File = withContext(Dispatchers.IO) {
        AsteriskSanitizer.validateVoicemailRef(mailbox, folder, msgId)
        val wav16Path = AsteriskSanitizer.assertContainedPath(
            defaultRoot,
            defaultRoot.resolve(mailbox).resolve(folder).resolve("$msgId.wav16"),
        )
        if (Files.isRegularFile(wav16Path, LinkOption.NOFOLLOW_LINKS)) {
            return@withContext wav16Path.toFile()
        }
        val wavPath = AsteriskSanitizer.assertContainedPath(
            defaultRoot,
            defaultRoot.resolve(mailbox).resolve(folder).resolve("$msgId.wav"),
        )
        if (!Files.isRegularFile(wavPath, LinkOption.NOFOLLOW_LINKS)) {
            throw ApiException.NotFound("Voicemail audio file not found")
        }
        wavPath.toFile()
    }

    suspend fun move(mailbox: String, folder: String, msgId: String, targetFolder: String): VoicemailMessageDto = opMutex.withLock {
        AsteriskSanitizer.validateVoicemailRef(mailbox, folder, msgId)
        val safeTarget = AsteriskSanitizer.validateFolder(targetFolder)
        val movedId = withContext(Dispatchers.IO) {
            val srcDir = AsteriskSanitizer.assertContainedPath(defaultRoot, defaultRoot.resolve(mailbox).resolve(folder))
            val dstDir = AsteriskSanitizer.assertContainedPath(defaultRoot, defaultRoot.resolve(mailbox).resolve(safeTarget))
            val srcTxt = AsteriskSanitizer.assertContainedPath(srcDir, srcDir.resolve("$msgId.txt"))
            if (!Files.isRegularFile(srcTxt, LinkOption.NOFOLLOW_LINKS)) throw ApiException.NotFound("Voicemail message not found")
            if (folder == safeTarget) return@withContext msgId

            Files.createDirectories(dstDir)
            val nextId = nextMessageId(dstDir)
            Files.list(srcDir).use { stream ->
                stream.filter {
                    it.fileName.toString().startsWith("$msgId.") &&
                        Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS)
                }.toList().forEach { file ->
                    AsteriskSanitizer.assertContainedPath(srcDir, file)
                    val suffix = file.fileName.toString().removePrefix(msgId)
                    val target = AsteriskSanitizer.assertContainedPath(dstDir, dstDir.resolve("$nextId$suffix"))
                    Files.move(file, target, StandardCopyOption.REPLACE_EXISTING)
                }
            }
            nextId
        }
        liveState.refreshVoicemail()
        return@withLock list(mailbox, safeTarget).firstOrNull { it.msgId == movedId }
            ?: throw ApiException.NotFound("Moved voicemail message not found")
    }

    suspend fun delete(mailbox: String, folder: String, msgId: String): Unit = opMutex.withLock {
        AsteriskSanitizer.validateVoicemailRef(mailbox, folder, msgId)
        withContext(Dispatchers.IO) {
            val dir = AsteriskSanitizer.assertContainedPath(defaultRoot, defaultRoot.resolve(mailbox).resolve(folder))
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) throw ApiException.NotFound("Voicemail message not found")
            val matching = Files.list(dir).use { stream ->
                stream.filter {
                    it.fileName.toString().startsWith("$msgId.") &&
                        Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS)
                }.toList()
            }
            if (matching.isEmpty()) throw ApiException.NotFound("Voicemail message not found")
            matching.forEach { path ->
                val checked = AsteriskSanitizer.assertContainedPath(dir, path)
                Files.deleteIfExists(checked)
            }
        }
        liveState.refreshVoicemail()
    }

    private fun parseMessageMetadata(path: Path): Map<String, String> {
        val map = mutableMapOf<String, String>()
        runCatching {
            Files.readAllLines(path).forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith(";") || trimmed.startsWith("[")) return@forEach
                val idx = trimmed.indexOf('=')
                if (idx > 0) {
                    map[trimmed.substring(0, idx).trim().lowercase()] = trimmed.substring(idx + 1).trim()
                }
            }
        }
        return map
    }

    private fun nextMessageId(dir: Path): String {
        val existing = Files.list(dir).use { stream ->
            stream.map { it.fileName.toString() }
                .filter { it.matches(Regex("^msg\\d{4}\\..+$")) }
                .map { it.substring(3, 7).toInt() }
                .toList()
        }
        val next = (existing.maxOrNull() ?: -1) + 1
        return "msg" + next.toString().padStart(4, '0')
    }
}
