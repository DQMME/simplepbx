package dev.simplepbx.config

import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64

data class AppConfig(
    val port: Int,
    val dataDir: Path,
    val asteriskConfDir: Path,
    val asteriskKeysDir: Path = dataDir.resolve("asterisk/keys"),
    val acmeStateDir: Path = dataDir.resolve("acme"),
    val soundsDir: Path,
    val mohDir: Path,
    val voicemailDir: Path,
    val jwtSecret: String,
    val cookieSecure: Boolean,
    val trustForwardedHeaders: Boolean,
    val publicOrigins: Set<String>,
    val asteriskAmiHost: String,
    val asteriskAmiPort: Int,
    val asteriskAmiUser: String,
    val asteriskAmiSecret: String,
    val asteriskHttpHost: String,
    val asteriskHttpPort: Int,
    val asteriskAmiEnabled: Boolean,
    val rateLimitMax: Int,
    val setupToken: String = "",
    val detectPublicIp: Boolean = true,
    val dbFile: Path = dataDir.resolve("simplepbx.db"),
) {
    companion object {
        private val logger = LoggerFactory.getLogger(AppConfig::class.java)
        private const val MIN_JWT_SECRET_LENGTH = 32
        private const val JWT_SECRET_FILE = "jwt.secret"

        fun fromEnv(env: Map<String, String> = System.getenv()): AppConfig {
            val port = env["SIMPLEPBX_PORT"]?.trim()?.toIntOrNull()?.also {
                require(it in 1..65535) { "SIMPLEPBX_PORT must be between 1 and 65535" }
            } ?: 8080

            val dataDir = Path.of(env["SIMPLEPBX_DATA_DIR"]?.takeIf { it.isNotBlank() } ?: "./data").toAbsolutePath().normalize()
            Files.createDirectories(dataDir)

            val asteriskConfDir = Path.of(
                env["SIMPLEPBX_ASTERISK_CONF_DIR"]?.takeIf { it.isNotBlank() } ?: dataDir.resolve("asterisk/simplepbx").toString(),
            ).toAbsolutePath().normalize()
            val asteriskKeysDir = Path.of(
                env["SIMPLEPBX_ASTERISK_KEYS_DIR"]?.takeIf { it.isNotBlank() } ?: dataDir.resolve("asterisk/keys").toString(),
            ).toAbsolutePath().normalize()
            val acmeStateDir = Path.of(
                env["SIMPLEPBX_ACME_STATE_DIR"]?.takeIf { it.isNotBlank() } ?: dataDir.resolve("acme").toString(),
            ).toAbsolutePath().normalize()
            val soundsDir = Path.of(
                env["SIMPLEPBX_SOUNDS_DIR"]?.takeIf { it.isNotBlank() } ?: dataDir.resolve("asterisk/sounds/custom").toString(),
            ).toAbsolutePath().normalize()
            val mohDir = Path.of(
                env["SIMPLEPBX_MOH_DIR"]?.takeIf { it.isNotBlank() } ?: dataDir.resolve("asterisk/moh").toString(),
            ).toAbsolutePath().normalize()
            val voicemailDir = Path.of(
                env["SIMPLEPBX_VOICEMAIL_DIR"]?.takeIf { it.isNotBlank() } ?: dataDir.resolve("asterisk/voicemail").toString(),
            ).toAbsolutePath().normalize()

            val jwtSecret = resolveJwtSecret(env["SIMPLEPBX_JWT_SECRET"], dataDir)
            val cookieSecure = env["SIMPLEPBX_COOKIE_SECURE"]?.trim()?.equals("true", ignoreCase = true) ?: false
            val trustForwardedHeaders = env["SIMPLEPBX_TRUST_FORWARDED_HEADERS"]?.trim()?.equals("true", ignoreCase = true) ?: false
            val publicOrigins = env["SIMPLEPBX_PUBLIC_ORIGINS"]
                ?.split(",")
                ?.map { it.trim().trimEnd('/') }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()

            val amiEnabled = env["ASTERISK_AMI_ENABLED"]?.trim()?.let { !it.equals("false", ignoreCase = true) } ?: true
            val amiHost = env["ASTERISK_AMI_HOST"]?.takeIf { it.isNotBlank() }?.trim() ?: "127.0.0.1"
            val amiPort = env["ASTERISK_AMI_PORT"]?.trim()?.toIntOrNull()?.also {
                require(it in 1..65535) { "ASTERISK_AMI_PORT must be between 1 and 65535" }
            } ?: 5038
            val amiUser = env["ASTERISK_AMI_USER"]?.takeIf { it.isNotBlank() }?.trim() ?: "simplepbx"
            val amiSecret = env["ASTERISK_AMI_SECRET"]?.trim().orEmpty()
            if (amiEnabled) {
                if (amiSecret.isBlank()) {
                    throw IllegalStateException("ASTERISK_AMI_SECRET must be set when ASTERISK_AMI_ENABLED=true")
                }
                if (amiSecret.startsWith("change-me", ignoreCase = true)) {
                    throw IllegalStateException("ASTERISK_AMI_SECRET must not use a placeholder 'change-me' value")
                }
                if (amiSecret.length < MIN_AMI_SECRET_LENGTH) {
                    throw IllegalStateException("ASTERISK_AMI_SECRET must be at least $MIN_AMI_SECRET_LENGTH characters (32+ recommended)")
                }
            }

            val httpHost = env["ASTERISK_HTTP_HOST"]?.takeIf { it.isNotBlank() }?.trim() ?: "127.0.0.1"
            val httpPort = env["ASTERISK_HTTP_PORT"]?.trim()?.toIntOrNull()?.also {
                require(it in 1..65535) { "ASTERISK_HTTP_PORT must be between 1 and 65535" }
            } ?: 8088

            val rateLimitMax = env["SIMPLEPBX_RATE_LIMIT_MAX"]?.trim()?.toIntOrNull()?.also {
                require(it in 1..1000) { "SIMPLEPBX_RATE_LIMIT_MAX must be between 1 and 1000" }
            } ?: 10

            val setupToken = env["SIMPLEPBX_SETUP_TOKEN"]?.trim().orEmpty()
            val detectPublicIp = env["SIMPLEPBX_DETECT_PUBLIC_IP"]?.trim()?.let { !it.equals("false", ignoreCase = true) } ?: true

            return AppConfig(
                port = port,
                dataDir = dataDir,
                asteriskConfDir = asteriskConfDir,
                asteriskKeysDir = asteriskKeysDir,
                acmeStateDir = acmeStateDir,
                soundsDir = soundsDir,
                mohDir = mohDir,
                voicemailDir = voicemailDir,
                jwtSecret = jwtSecret,
                cookieSecure = cookieSecure,
                trustForwardedHeaders = trustForwardedHeaders,
                publicOrigins = publicOrigins,
                asteriskAmiHost = amiHost,
                asteriskAmiPort = amiPort,
                asteriskAmiUser = amiUser,
                asteriskAmiSecret = amiSecret,
                asteriskHttpHost = httpHost,
                asteriskHttpPort = httpPort,
                asteriskAmiEnabled = amiEnabled,
                rateLimitMax = rateLimitMax,
                setupToken = setupToken,
                detectPublicIp = detectPublicIp,
            )
        }

        private const val MIN_AMI_SECRET_LENGTH = 16

        private fun resolveJwtSecret(envValue: String?, dataDir: Path): String {
            if (!envValue.isNullOrBlank()) {
                val trimmed = envValue.trim()
                require(!trimmed.startsWith("change-me", ignoreCase = true)) {
                    "SIMPLEPBX_JWT_SECRET must not use a placeholder 'change-me' value"
                }
                require(trimmed.length >= MIN_JWT_SECRET_LENGTH) {
                    "SIMPLEPBX_JWT_SECRET must be at least $MIN_JWT_SECRET_LENGTH characters"
                }
                return trimmed
            }

            val secretFile = dataDir.resolve(JWT_SECRET_FILE)
            if (Files.exists(secretFile)) {
                tightenPermissions(secretFile)
                val stored = Files.readString(secretFile).trim()
                if (stored.length >= MIN_JWT_SECRET_LENGTH) {
                    return stored
                }
                logger.warn("Stored JWT secret file was invalid; regenerating")
            }

            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            val generated = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            Files.createDirectories(dataDir)
            val tmpFile = dataDir.resolve(".$JWT_SECRET_FILE.tmp")
            val attrs = runCatching {
                java.nio.file.attribute.PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
            }.getOrNull()
            Files.deleteIfExists(tmpFile)
            if (attrs != null) {
                Files.createFile(tmpFile, attrs)
            } else {
                Files.createFile(tmpFile)
            }
            Files.writeString(tmpFile, generated)
            tightenPermissions(tmpFile)
            try {
                Files.move(tmpFile, secretFile, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(tmpFile, secretFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            tightenPermissions(secretFile)
            logger.info("Generated persistent JWT secret at {}", secretFile)
            return generated
        }

        private fun tightenPermissions(path: Path) {
            runCatching {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
            }.onFailure {
                logger.debug("Could not apply POSIX 0600 permissions to {}: {}", path, it.message)
            }
        }
    }
}
