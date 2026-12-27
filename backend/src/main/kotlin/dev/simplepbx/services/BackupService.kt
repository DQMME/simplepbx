package dev.simplepbx.services

import dev.simplepbx.asterisk.ConfigApplyService
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AllTables
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.ApiException
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.jetbrains.exposed.v1.jdbc.Database
import org.slf4j.LoggerFactory
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.sql.DriverManager

class BackupService(
    private val config: AppConfig,
    private val db: DatabaseFactory,
    private val configApply: ConfigApplyService,
) {
    private val logger = LoggerFactory.getLogger(BackupService::class.java)
    private val restoreMutex = Mutex()

    /**
     * BUG-02 & SEC-13: Stage VACUUM INTO inside a 0700 directory under dataDir and stream tar.gz to a file (not heap).
     */
    suspend fun createBackupToFile(): Path = withContext(Dispatchers.IO) {
        val stagingDir = createPrivateStagingDir("backup")
        val tempDb = stagingDir.resolve("simplepbx.db")
        val archiveFile = createPrivateStagingDir("backup-out").resolve("simplepbx-backup.tar.gz")
        try {
            val escapedPath = tempDb.toAbsolutePath().normalize().toString().replace("'", "''")
            db.withAutoCommitConnection { conn ->
                conn.createStatement().use { stmt ->
                    stmt.execute("VACUUM INTO '$escapedPath';")
                }
            }

            Files.newOutputStream(archiveFile).buffered().use { out ->
                writeBackupStream(tempDb, out)
            }
            archiveFile
        } catch (e: Exception) {
            runCatching { deleteRecursively(archiveFile.parent) }
            throw e
        } finally {
            runCatching { deleteRecursively(stagingDir) }
        }
    }

    suspend fun createBackup(): ByteArray {
        val archiveFile = createBackupToFile()
        return try {
            withContext(Dispatchers.IO) { Files.readAllBytes(archiveFile) }
        } finally {
            withContext(Dispatchers.IO) { runCatching { deleteRecursively(archiveFile.parent) } }
        }
    }

    private fun writeBackupStream(dbPath: Path, out: OutputStream) {
        GzipCompressorOutputStream(out).use { gzip ->
            TarArchiveOutputStream(gzip).use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                addFileToTar(tar, "simplepbx.db", dbPath)
                addDirectoryToTar(tar, "sounds", config.soundsDir)
                addDirectoryToTar(tar, "moh", config.mohDir)
            }
        }
    }

    suspend fun restoreBackup(archiveBytes: ByteArray) {
        if (archiveBytes.isEmpty()) throw ApiException.BadRequest("Backup archive is empty")
        if (archiveBytes.size > MAX_ARCHIVE_BYTES) throw ApiException.PayloadTooLarge("Backup archive exceeds limit")
        val staging = withContext(Dispatchers.IO) { createPrivateStagingDir("restore-in") }
        val tmpArchive = staging.resolve("upload.tar.gz")
        try {
            withContext(Dispatchers.IO) { Files.write(tmpArchive, archiveBytes) }
            restoreBackupFromFile(tmpArchive)
        } finally {
            withContext(Dispatchers.IO) { deleteRecursively(staging) }
        }
    }

    /**
     * BUG-02, SEC-01 & SEC-13: Serialized restore with symlink/Zip-Slip/entry-count checks, PRAGMA trusted_schema=OFF,
     * schema verification, AsteriskSanitizer snapshot validation, mount-root preservation, and .bak rollback.
     */
    suspend fun restoreBackupFromFile(archiveFile: Path): Unit = restoreMutex.withLock {
        val size = withContext(Dispatchers.IO) { Files.size(archiveFile) }
        if (size <= 0L) throw ApiException.BadRequest("Backup archive is empty")
        if (size > MAX_ARCHIVE_BYTES) throw ApiException.PayloadTooLarge("Backup archive exceeds limit")

        val tempDir = withContext(Dispatchers.IO) { createPrivateStagingDir("restore") }
        val backupDbCopy = withContext(Dispatchers.IO) { createPrivateStagingDir("rollback").resolve("simplepbx.db.bak") }
        try {
            withContext(Dispatchers.IO) {
                Files.newInputStream(archiveFile).buffered().use { input ->
                    extractArchiveSafely(input, tempDir)
                }
                val restoredDb = tempDir.resolve("simplepbx.db")
                if (!Files.isRegularFile(restoredDb, LinkOption.NOFOLLOW_LINKS)) {
                    throw ApiException.BadRequest("Backup archive does not contain simplepbx.db")
                }

                verifySqliteIntegrityAndSchema(restoredDb)

                // SEC-01 & REM-03: Enforce PRAGMA trusted_schema = OFF on every connection inspecting the candidate DB
                val candidateUrl = "jdbc:sqlite:${restoredDb.toAbsolutePath().normalize()}"
                val candidateDb = Database.connect(
                    getNewConnection = {
                        DriverManager.getConnection(candidateUrl).also { conn ->
                            conn.createStatement().use { stmt ->
                                stmt.execute("PRAGMA trusted_schema = OFF;")
                            }
                        }
                    },
                )
                val candidateSnapshot = try {
                    configApply.loadSnapshotFromDatabase(candidateDb)
                } catch (e: Exception) {
                    throw ApiException.BadRequest("Backup database contains invalid or unreadable configuration: ${e.message}")
                }
                configApply.validateSnapshot(candidateSnapshot)

                // Prepare rollback copy of current DB before swapping
                if (Files.isRegularFile(config.dbFile, LinkOption.NOFOLLOW_LINKS)) {
                    Files.copy(config.dbFile, backupDbCopy, StandardCopyOption.REPLACE_EXISTING)
                }

                db.close()
                var swapped = false
                try {
                    Files.createDirectories(config.dbFile.parent)
                    Files.deleteIfExists(Path.of("${config.dbFile}-wal"))
                    Files.deleteIfExists(Path.of("${config.dbFile}-shm"))
                    Files.copy(restoredDb, config.dbFile, StandardCopyOption.REPLACE_EXISTING)
                    swapped = true

                    val soundsSrc = tempDir.resolve("sounds")
                    if (Files.isDirectory(soundsSrc, LinkOption.NOFOLLOW_LINKS)) {
                        replaceDirectoryContents(soundsSrc, config.soundsDir)
                    }
                    val mohSrc = tempDir.resolve("moh")
                    if (Files.isDirectory(mohSrc, LinkOption.NOFOLLOW_LINKS)) {
                        replaceDirectoryContents(mohSrc, config.mohDir)
                    }
                } catch (e: Exception) {
                    if (swapped && Files.isRegularFile(backupDbCopy, LinkOption.NOFOLLOW_LINKS)) {
                        runCatching {
                            Files.deleteIfExists(Path.of("${config.dbFile}-wal"))
                            Files.deleteIfExists(Path.of("${config.dbFile}-shm"))
                            Files.copy(backupDbCopy, config.dbFile, StandardCopyOption.REPLACE_EXISTING)
                        }
                    }
                    throw e
                } finally {
                    db.init()
                }
            }
            configApply.markDirty()
            logger.info("Restored SimplePBX backup successfully")
        } finally {
            withContext(Dispatchers.IO) {
                deleteRecursively(backupDbCopy.parent)
                deleteRecursively(tempDir)
            }
        }
    }

    private fun extractArchiveSafely(input: InputStream, destRoot: Path) {
        val canonicalRoot = destRoot.toAbsolutePath().normalize().toFile().canonicalFile.toPath()
        var totalBytes = 0L
        var entryCount = 0
        GzipCompressorInputStream(input).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_ARCHIVE_ENTRIES) {
                        throw ApiException.PayloadTooLarge("Backup archive exceeds $MAX_ARCHIVE_ENTRIES entries limit")
                    }
                    val entryName = entry.name.replace('\\', '/')
                    if (entryName.isEmpty() || entryName.startsWith("/") || entryName.contains("..")) {
                        throw ApiException.BadRequest("Archive contains unsafe path '$entryName'")
                    }
                    if (entry.isSymbolicLink || entry.isLink || entry.isFIFO || entry.isCharacterDevice || entry.isBlockDevice) {
                        throw ApiException.BadRequest("Archive contains forbidden special file '$entryName'")
                    }
                    val target = AsteriskSanitizer.assertContainedPath(canonicalRoot, canonicalRoot.resolve(entryName))
                    if (entry.isDirectory) {
                        Files.createDirectories(target)
                    } else if (entry.isFile) {
                        target.parent?.let { Files.createDirectories(it) }
                        Files.newOutputStream(target).use { out ->
                            val buf = ByteArray(8192)
                            while (true) {
                                val read = tar.read(buf)
                                if (read <= 0) break
                                totalBytes += read
                                if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                    throw ApiException.PayloadTooLarge("Uncompressed backup exceeds 100 MB limit")
                                }
                                out.write(buf, 0, read)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun verifySqliteIntegrityAndSchema(dbPath: Path) {
        DriverManager.getConnection("jdbc:sqlite:${dbPath.toAbsolutePath().normalize()}").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA trusted_schema = OFF;")
                stmt.executeQuery("PRAGMA integrity_check;").use { rs ->
                    if (!rs.next() || !rs.getString(1).equals("ok", ignoreCase = true)) {
                        throw ApiException.BadRequest("Backup SQLite database failed integrity check")
                    }
                }
                val tables = mutableSetOf<String>()
                stmt.executeQuery("SELECT name FROM sqlite_master WHERE type='table';").use { rs ->
                    while (rs.next()) {
                        tables.add(rs.getString(1))
                    }
                }
                val optionalNewTables = setOf("admin_passkeys", "admin_recovery_codes", "acme_settings", "api_tokens")
                val required = AllTables.map { it.tableName }.filter { it !in optionalNewTables }
                val missing = required.filter { it !in tables }
                if (missing.isNotEmpty()) {
                    throw ApiException.BadRequest("Backup database is missing required tables: ${missing.joinToString(",")}")
                }
                DatabaseFactory.ensureSchemaMigrations(conn)
            }
        }
    }

    private fun addFileToTar(tar: TarArchiveOutputStream, entryName: String, path: Path) {
        val entry = TarArchiveEntry(path.toFile(), entryName)
        entry.mode = 0b110_100_000 // 0640
        tar.putArchiveEntry(entry)
        Files.copy(path, tar)
        tar.closeArchiveEntry()
    }

    private fun addDirectoryToTar(tar: TarArchiveOutputStream, prefix: String, dir: Path) {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(dir).use { stream ->
            stream.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.forEach { file ->
                val rel = dir.relativize(file).toString().replace('\\', '/')
                addFileToTar(tar, "$prefix/$rel", file)
            }
        }
    }

    /**
     * BUG-02: Preserve existing mount-point directory; delete only its children and copy files back in with 2775/0664 perms.
     */
    private fun replaceDirectoryContents(sourceDir: Path, targetDir: Path) {
        Files.createDirectories(targetDir)
        runCatching {
            Files.setPosixFilePermissions(targetDir, PosixFilePermissions.fromString("rwxrwxr-x"))
        }
        // Delete children only — never remove targetDir itself (it may be a Docker bind mount / volume root)
        Files.list(targetDir).use { stream ->
            stream.toList().forEach { child -> deleteRecursively(child) }
        }
        Files.walk(sourceDir).use { stream ->
            stream.forEach { src ->
                val rel = sourceDir.relativize(src)
                if (rel.toString().isEmpty()) return@forEach
                val dst = AsteriskSanitizer.assertContainedPath(targetDir, targetDir.resolve(rel))
                if (Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(dst)
                    runCatching { Files.setPosixFilePermissions(dst, PosixFilePermissions.fromString("rwxrwxr-x")) }
                } else if (Files.isRegularFile(src, LinkOption.NOFOLLOW_LINKS)) {
                    dst.parent?.let { Files.createDirectories(it) }
                    Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING)
                    runCatching { Files.setPosixFilePermissions(dst, PosixFilePermissions.fromString("rw-rw-r--")) }
                }
            }
        }
    }

    private fun createPrivateStagingDir(prefix: String): Path {
        Files.createDirectories(config.dataDir)
        val stagingRoot = config.dataDir.resolve(".staging")
        Files.createDirectories(stagingRoot)
        runCatching { Files.setPosixFilePermissions(stagingRoot, PosixFilePermissions.fromString("rwx------")) }
        val attrs = runCatching {
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        }.getOrNull()
        val dir = if (attrs != null) {
            Files.createTempDirectory(stagingRoot, "$prefix-", attrs)
        } else {
            Files.createTempDirectory(stagingRoot, "$prefix-")
        }
        runCatching { Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------")) }
        return dir
    }

    private fun deleteRecursively(path: Path?) {
        if (path == null || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(path).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    companion object {
        const val MAX_ARCHIVE_BYTES = 100 * 1024 * 1024
        private const val MAX_UNCOMPRESSED_BYTES = 250L * 1024 * 1024
        private const val MAX_ARCHIVE_ENTRIES = 5_000
    }
}
