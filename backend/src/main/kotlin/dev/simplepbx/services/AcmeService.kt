package dev.simplepbx.services

import dev.simplepbx.asterisk.AmiGateway
import dev.simplepbx.config.AppConfig
import dev.simplepbx.db.AcmeSettingsTable
import dev.simplepbx.db.DatabaseFactory
import dev.simplepbx.domain.AcmeConfigDto
import dev.simplepbx.domain.AcmeOverviewDto
import dev.simplepbx.domain.AcmeProviderCatalog
import dev.simplepbx.domain.AcmeTriggerRequest
import dev.simplepbx.domain.AcmeWorkerStatusDto
import dev.simplepbx.domain.ApiException
import dev.simplepbx.domain.OkResponse
import dev.simplepbx.domain.TlsCertificateInfoDto
import dev.simplepbx.domain.UpdateAcmeConfigRequest
import dev.simplepbx.security.AsteriskSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
private data class AcmeWorkerConfigFile(
    val enabled: Boolean,
    val domain: String,
    val extraDomains: List<String>,
    val email: String,
    val provider: String,
    val dnsHook: String,
    val staging: Boolean,
    val dnsSleepSeconds: Int,
    val caServer: String,
    val autoRenew: Boolean,
    val credentials: Map<String, String>,
    val updatedAt: String,
)

@Serializable
private data class AcmeWorkerRequestFile(
    val requestId: String,
    val action: String,
    val forceStaging: Boolean,
    val requestedAt: String,
)

@Serializable
private data class AcmeWorkerHeartbeatFile(
    val ts: String = "",
    val version: String = "",
    val busy: Boolean = false,
    val availableHooks: List<String> = emptyList(),
)

@Serializable
private data class AcmeWorkerStatusFile(
    val state: String = "idle",
    val lastAction: String? = null,
    val lastRunAt: String? = null,
    val lastSuccessAt: String? = null,
    val domain: String? = null,
    val dnsHook: String? = null,
    val staging: Boolean = false,
    val certInstalled: Boolean = false,
    val lastError: String? = null,
)

class AcmeService(
    private val config: AppConfig,
    private val db: DatabaseFactory,
    private val ami: AmiGateway,
    private val json: Json,
) {
    private val logger = LoggerFactory.getLogger(AcmeService::class.java)
    private val random = SecureRandom()
    private val aesKey = SecretKeySpec(
        MessageDigest.getInstance("SHA-256")
            .digest("simplepbx-acme-v1:${config.jwtSecret}".toByteArray(StandardCharsets.UTF_8)),
        "AES",
    )

    suspend fun getOverview(): AcmeOverviewDto {
        val (dto, _) = loadConfigAndCredentials()
        val cert = withContext(Dispatchers.IO) { readCertificateInfo(config.asteriskKeysDir.resolve("asterisk.pem")) }
        val worker = withContext(Dispatchers.IO) { readWorkerStatus() }
        val logs = withContext(Dispatchers.IO) { readRecentLogs() }
        return AcmeOverviewDto(
            config = dto,
            certificate = cert,
            worker = worker,
            recentLogs = logs,
        )
    }

    suspend fun updateConfig(req: UpdateAcmeConfigRequest): AcmeConfigDto {
        val provider = req.provider.trim().lowercase().ifBlank { "netcup" }
        val preset = AcmeProviderCatalog.byId(provider)
            ?: throw ApiException.BadRequest("Unsupported ACME DNS provider '$provider'")
        val dnsHook = if (preset.supportsCustomHook) {
            validateDnsHook(req.dnsHook)
        } else {
            req.dnsHook.trim().ifBlank { preset.dnsHook }.also { validateDnsHook(it) }
        }
        val domain = req.domain.trim().lowercase().also {
            if (it.isNotEmpty() || req.enabled) validateAcmeDomain(it, "domain")
        }
        val extraDomains = req.extraDomains
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .onEach { validateAcmeDomain(it, "extraDomains") }
        val email = AsteriskSanitizer.validateEmail(req.email, "email")
        val caServer = req.caServer.trim().lowercase().ifBlank { "letsencrypt" }
        if (caServer !in ALLOWED_CA_SERVERS) {
            throw ApiException.BadRequest("caServer must be one of: ${ALLOWED_CA_SERVERS.joinToString(", ")}")
        }
        val dnsSleep = req.dnsSleepSeconds.coerceIn(0, MAX_DNS_SLEEP_SECONDS)

        val (_, existingCreds) = loadConfigAndCredentials()
        val mergedCreds = existingCreds.toMutableMap()
        req.clearCredentialKeys.forEach { key -> mergedCreds.remove(key.trim()) }
        req.credentials.forEach { (rawKey, rawVal) ->
            val key = validateEnvKey(rawKey)
            val value = rawVal.trim()
            if (value.any { it.code < 0x20 || it.code == 0x7F }) {
                throw ApiException.BadRequest("Credential value for '$key' contains control characters")
            }
            if (value.length > MAX_CREDENTIAL_VALUE_LEN) {
                throw ApiException.BadRequest("Credential value for '$key' is too long")
            }
            if (value.isNotEmpty()) {
                mergedCreds[key] = value
            }
        }

        val updatedAt = Instant.now().toString()
        val encryptedCreds = encryptCredentials(mergedCreds)
        val extraDomainsRaw = extraDomains.joinToString(",")

        db.dbQuery {
            AcmeSettingsTable.update({ AcmeSettingsTable.id eq 1 }) {
                it[enabled] = req.enabled
                it[AcmeSettingsTable.domain] = domain
                it[AcmeSettingsTable.extraDomains] = extraDomainsRaw
                it[AcmeSettingsTable.email] = email
                it[AcmeSettingsTable.provider] = preset.id
                it[AcmeSettingsTable.dnsHook] = dnsHook
                it[staging] = req.staging
                it[dnsSleepSeconds] = dnsSleep
                it[AcmeSettingsTable.caServer] = caServer
                it[autoRenew] = req.autoRenew
                it[credentialsEncrypted] = encryptedCreds
                it[AcmeSettingsTable.updatedAt] = updatedAt
            }
        }

        val dto = AcmeConfigDto(
            enabled = req.enabled,
            domain = domain,
            extraDomains = extraDomains,
            email = email,
            provider = preset.id,
            dnsHook = dnsHook,
            staging = req.staging,
            dnsSleepSeconds = dnsSleep,
            caServer = caServer,
            autoRenew = req.autoRenew,
            configuredCredentialKeys = mergedCreds.keys.sorted(),
            updatedAt = updatedAt,
        )
        writeWorkerConfig(dto, mergedCreds)
        return dto
    }

    suspend fun trigger(req: AcmeTriggerRequest): AcmeOverviewDto {
        val action = req.action.trim().lowercase().ifBlank { "issue" }
        if (action !in ALLOWED_ACTIONS) {
            throw ApiException.BadRequest("action must be one of: ${ALLOWED_ACTIONS.joinToString(", ")}")
        }
        val (dto, creds) = loadConfigAndCredentials()
        if (dto.domain.isBlank()) {
            throw ApiException.BadRequest("Configure a domain before requesting a certificate")
        }
        validateAcmeDomain(dto.domain, "domain")
        validateDnsHook(dto.dnsHook)

        val preset = AcmeProviderCatalog.byId(dto.provider)
        if (preset != null) {
            val missing = preset.fields.filter { it.required && creds[it.key].isNullOrBlank() }.map { it.key }
            if (missing.isNotEmpty()) {
                throw ApiException.BadRequest("Missing required credentials for ${preset.name}: ${missing.joinToString(", ")}")
            }
        } else if (creds.isEmpty()) {
            throw ApiException.BadRequest("Configure at least one DNS API credential before issuing a certificate")
        }

        val worker = withContext(Dispatchers.IO) { readWorkerStatus() }
        if (!worker.online) {
            throw ApiException.ServiceUnavailable(
                "ACME container is not running. Start it with 'docker compose --profile acme up -d' or enable the acme service in Dokploy.",
                "ACME_WORKER_OFFLINE",
            )
        }

        // Always sync latest config.json right before issuing a request.
        writeWorkerConfig(dto, creds)
        val requestPayload = AcmeWorkerRequestFile(
            requestId = UUID.randomUUID().toString(),
            action = action,
            forceStaging = req.forceStaging,
            requestedAt = Instant.now().toString(),
        )
        withContext(Dispatchers.IO) {
            writeJsonAtomic(
                config.acmeStateDir.resolve("request.json"),
                json.encodeToString(requestPayload),
            )
        }
        return getOverview()
    }

    suspend fun reloadAsteriskTls(): OkResponse {
        if (!ami.connected.value) {
            throw ApiException.ServiceUnavailable("Asterisk AMI is not connected", "AMI_DISCONNECTED")
        }
        val out = ami.sendCommand("module reload res_pjsip.so")
        if (out.contains("Unable to load", ignoreCase = true) || out.contains("Failed to reload", ignoreCase = true)) {
            throw ApiException.BadRequest("Failed to reload res_pjsip.so: ${out.trim().take(200)}")
        }
        return OkResponse(ok = true)
    }

    private suspend fun loadConfigAndCredentials(): Pair<AcmeConfigDto, Map<String, String>> = db.dbQuery {
        val row = AcmeSettingsTable.selectAll().where { AcmeSettingsTable.id eq 1 }.singleOrNull()
            ?: return@dbQuery AcmeConfigDto() to emptyMap()
        val creds = decryptCredentials(row[AcmeSettingsTable.credentialsEncrypted])
        val extra = row[AcmeSettingsTable.extraDomains]
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val dto = AcmeConfigDto(
            enabled = row[AcmeSettingsTable.enabled],
            domain = row[AcmeSettingsTable.domain],
            extraDomains = extra,
            email = row[AcmeSettingsTable.email],
            provider = row[AcmeSettingsTable.provider],
            dnsHook = row[AcmeSettingsTable.dnsHook],
            staging = row[AcmeSettingsTable.staging],
            dnsSleepSeconds = row[AcmeSettingsTable.dnsSleepSeconds],
            caServer = row[AcmeSettingsTable.caServer],
            autoRenew = row[AcmeSettingsTable.autoRenew],
            configuredCredentialKeys = creds.keys.sorted(),
            updatedAt = row[AcmeSettingsTable.updatedAt],
        )
        dto to creds
    }

    private suspend fun writeWorkerConfig(dto: AcmeConfigDto, creds: Map<String, String>) = withContext(Dispatchers.IO) {
        val payload = AcmeWorkerConfigFile(
            enabled = dto.enabled,
            domain = dto.domain,
            extraDomains = dto.extraDomains,
            email = dto.email,
            provider = dto.provider,
            dnsHook = dto.dnsHook,
            staging = dto.staging,
            dnsSleepSeconds = dto.dnsSleepSeconds,
            caServer = dto.caServer,
            autoRenew = dto.autoRenew,
            credentials = creds,
            updatedAt = dto.updatedAt,
        )
        writeJsonAtomic(config.acmeStateDir.resolve("config.json"), json.encodeToString(payload))
    }

    private fun writeJsonAtomic(target: Path, content: String) {
        Files.createDirectories(config.acmeStateDir)
        if (Files.isSymbolicLink(target)) {
            throw ApiException.BadRequest("Refusing to write symlink target ${target.fileName}")
        }
        val tmp = config.acmeStateDir.resolve(".${target.fileName}.${UUID.randomUUID()}.tmp")
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8)
            runCatching {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-rw----"))
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tmp) }
            throw e
        }
    }

    private fun readWorkerStatus(): AcmeWorkerStatusDto {
        val hbFile = config.acmeStateDir.resolve("heartbeat.json")
        val stFile = config.acmeStateDir.resolve("status.json")
        val hb = readJsonFile<AcmeWorkerHeartbeatFile>(hbFile)
        val st = readJsonFile<AcmeWorkerStatusFile>(stFile)
        val hbInstant = hb?.ts?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val online = hbInstant != null && Duration.between(hbInstant, Instant.now()).abs().seconds <= HEARTBEAT_STALE_SECONDS
        val state = when {
            !online -> "offline"
            hb.busy -> "running"
            st != null -> st.state
            else -> "idle"
        }
        return AcmeWorkerStatusDto(
            online = online,
            heartbeatAt = hb?.ts?.takeIf { it.isNotBlank() },
            acmeVersion = hb?.version.orEmpty(),
            busy = hb?.busy ?: false,
            availableHooks = hb?.availableHooks.orEmpty(),
            state = state,
            lastAction = st?.lastAction,
            lastRunAt = st?.lastRunAt,
            lastSuccessAt = st?.lastSuccessAt,
            activeDomain = st?.domain,
            activeDnsHook = st?.dnsHook,
            staging = st?.staging ?: false,
            certInstalled = st?.certInstalled ?: false,
            lastError = st?.lastError,
        )
    }

    private fun readRecentLogs(): List<String> {
        val logFile = config.acmeStateDir.resolve("acme.log")
        if (!Files.isRegularFile(logFile, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        return runCatching {
            Files.readAllLines(logFile, StandardCharsets.UTF_8).takeLast(MAX_LOG_LINES)
        }.getOrElse { emptyList() }
    }

    private inline fun <reified T> readJsonFile(path: Path): T? {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null
        return runCatching {
            json.decodeFromString<T>(Files.readString(path, StandardCharsets.UTF_8))
        }.onFailure {
            logger.debug("Could not parse ACME state file {}: {}", path.fileName, it.message)
        }.getOrNull()
    }

    fun readCertificateInfo(certPath: Path): TlsCertificateInfoDto {
        if (!Files.isRegularFile(certPath, LinkOption.NOFOLLOW_LINKS)) {
            return TlsCertificateInfoDto(present = false)
        }
        return try {
            val cert = Files.newInputStream(certPath).use { input ->
                CertificateFactory.getInstance("X.509").generateCertificate(input) as X509Certificate
            }
            val subjectDn = cert.subjectX500Principal.name
            val issuerDn = cert.issuerX500Principal.name
            val cn = extractCn(subjectDn)
            val sans = cert.subjectAlternativeNames
                ?.mapNotNull { entry ->
                    val type = entry.getOrNull(0) as? Int
                    val value = entry.getOrNull(1) as? String
                    if ((type == 2 || type == 7) && !value.isNullOrBlank()) value else null
                }
                ?.distinct()
                .orEmpty()
            val notBefore = cert.notBefore.toInstant()
            val notAfter = cert.notAfter.toInstant()
            val daysRemaining = ChronoUnit.DAYS.between(Instant.now(), notAfter)
            val selfSigned = cert.subjectX500Principal == cert.issuerX500Principal
            val isStaging = issuerDn.contains("STAGING", ignoreCase = true) ||
                issuerDn.contains("Fake LE", ignoreCase = true) ||
                issuerDn.contains("Pretend Pear", ignoreCase = true) ||
                issuerDn.contains("Bogus Broccoli", ignoreCase = true)
            val fingerprint = MessageDigest.getInstance("SHA-256")
                .digest(cert.encoded)
                .joinToString(":") { "%02X".format(it) }
            TlsCertificateInfoDto(
                present = true,
                subjectCn = cn,
                sans = sans,
                issuer = extractCn(issuerDn).ifBlank { issuerDn },
                validFrom = notBefore.toString(),
                validUntil = notAfter.toString(),
                daysRemaining = daysRemaining,
                selfSigned = selfSigned,
                isStagingIssuer = isStaging,
                keyAlgorithm = cert.publicKey.algorithm,
                fingerprintSha256 = fingerprint,
            )
        } catch (e: Exception) {
            logger.warn("Failed to parse TLS certificate {}: {}", certPath, e.message)
            TlsCertificateInfoDto(present = false, error = "Unable to read certificate: ${e.message}")
        }
    }

    internal fun encryptCredentials(creds: Map<String, String>): String {
        if (creds.isEmpty()) return ""
        val plaintext = json.encodeToString(creds).toByteArray(StandardCharsets.UTF_8)
        val iv = ByteArray(GCM_IV_LENGTH)
        random.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)
        val packed = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(ciphertext, 0, packed, iv.size, ciphertext.size)
        return ENCRYPTED_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(packed)
    }

    internal fun decryptCredentials(stored: String): Map<String, String> {
        if (stored.isBlank()) return emptyMap()
        if (!stored.startsWith(ENCRYPTED_PREFIX)) return emptyMap()
        return runCatching {
            val packed = Base64.getUrlDecoder().decode(stored.removePrefix(ENCRYPTED_PREFIX))
            if (packed.size <= GCM_IV_LENGTH) return@runCatching emptyMap()
            val iv = packed.copyOfRange(0, GCM_IV_LENGTH)
            val ciphertext = packed.copyOfRange(GCM_IV_LENGTH, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plain = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
            json.decodeFromString<Map<String, String>>(plain)
        }.onFailure {
            logger.warn("Failed to decrypt stored ACME credentials: {}", it.message)
        }.getOrElse { emptyMap() }
    }

    companion object {
        private const val ENCRYPTED_PREFIX = "enc:v1:"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_BITS = 128
        private const val MAX_DNS_SLEEP_SECONDS = 900
        private const val MAX_CREDENTIAL_VALUE_LEN = 512
        private const val HEARTBEAT_STALE_SECONDS = 90L
        private const val MAX_LOG_LINES = 120
        private val ALLOWED_CA_SERVERS = setOf("letsencrypt", "zerossl", "buypass")
        private val ALLOWED_ACTIONS = setOf("issue", "renew", "force_renew")
        private val DNS_HOOK_REGEX = Regex("^dns_[A-Za-z0-9_]{1,40}$")
        private val ENV_KEY_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$")
        private val DOMAIN_LABEL_REGEX = Regex("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+$")
        private val CN_REGEX = Regex("(?:^|,)\\s*CN=([^,]+)")
        private val BLOCKED_ENV_KEYS = setOf(
            "PATH", "HOME", "LD_PRELOAD", "LD_LIBRARY_PATH", "IFS", "ENV", "BASH_ENV",
            "SHELL", "LE_WORKING_DIR", "LE_CONFIG_HOME", "ACME_HOME",
            "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY", "ALL_PROXY",
            "http_proxy", "https_proxy", "no_proxy", "all_proxy",
        )

        fun validateAcmeDomain(raw: String, field: String = "domain"): String {
            val trimmed = AsteriskSanitizer.rejectControlChars(raw, field).trim().lowercase()
            if (trimmed.isEmpty() || trimmed.length > 253 || trimmed.contains("..")) {
                throw ApiException.BadRequest("$field must be a valid domain name")
            }
            val body = if (trimmed.startsWith("*.")) trimmed.substring(2) else trimmed
            if (!DOMAIN_LABEL_REGEX.matches(body)) {
                throw ApiException.BadRequest("$field must be a valid domain name (e.g. pbx.example.com or *.example.com)")
            }
            return trimmed
        }

        fun validateDnsHook(raw: String): String {
            val trimmed = AsteriskSanitizer.rejectControlChars(raw, "dnsHook").trim()
            if (!DNS_HOOK_REGEX.matches(trimmed)) {
                throw ApiException.BadRequest("dnsHook must start with 'dns_' and contain only letters, digits, or underscores")
            }
            return trimmed
        }

        fun validateEnvKey(raw: String): String {
            val trimmed = AsteriskSanitizer.rejectControlChars(raw, "credentialKey").trim()
            if (!ENV_KEY_REGEX.matches(trimmed) || trimmed in BLOCKED_ENV_KEYS) {
                throw ApiException.BadRequest("Credential key '$trimmed' is invalid or not allowed")
            }
            return trimmed
        }

        private fun extractCn(dn: String): String =
            CN_REGEX.find(dn)?.groupValues?.get(1)?.trim().orEmpty()
    }
}
