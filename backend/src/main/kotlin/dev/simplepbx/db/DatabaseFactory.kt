package dev.simplepbx.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.slf4j.LoggerFactory
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.Path

class DatabaseFactory(val dbFile: Path) : Closeable {
    private val logger = LoggerFactory.getLogger(DatabaseFactory::class.java)
    private val lock = Any()

    @Volatile
    private var dataSource: HikariDataSource? = null

    @Volatile
    private var database: Database? = null

    fun init() {
        synchronized(lock) {
            closeInternal()
            dbFile.parent?.let { Files.createDirectories(it) }
            val config = HikariConfig().apply {
                jdbcUrl = "jdbc:sqlite:${dbFile.toAbsolutePath().normalize()}"
                driverClassName = "org.sqlite.JDBC"
                maximumPoolSize = 1
                minimumIdle = 1
                poolName = "simplepbx-sqlite"
                // Execute SQLite PRAGMAs on connection creation via sqlite-jdbc properties + init SQL
                addDataSourceProperty("journal_mode", "WAL")
                addDataSourceProperty("foreign_keys", "true")
                addDataSourceProperty("busy_timeout", "5000")
                connectionTestQuery = "SELECT 1"
            }
            val ds = HikariDataSource(config)
            ds.connection.use { conn ->
                conn.createStatement().use { stmt ->
                    stmt.execute("PRAGMA journal_mode=WAL;")
                    stmt.execute("PRAGMA foreign_keys=ON;")
                    stmt.execute("PRAGMA busy_timeout=5000;")
                }
            }
            val db = Database.connect(ds)
            dataSource = ds
            database = db

            transaction(db) {
                SchemaUtils.create(*AllTables)
            }
            ds.connection.use { conn ->
                ensureSchemaMigrations(conn)
            }
            transaction(db) {
                seedDefaults()
            }
            logger.info("SQLite database initialized at {}", dbFile)
        }
    }

    private fun seedDefaults() {
        if (SystemSettingsTable.selectAll().empty()) {
            SystemSettingsTable.insert {
                it[id] = 1
                it[sipUdpPort] = 5060
                it[sipTcpPort] = 5060
                it[sipTlsPort] = 5061
                it[sipUdpEnabled] = true
                it[sipTcpEnabled] = true
                it[sipTlsEnabled] = true
                it[rtpStart] = 10000
                it[rtpEnd] = 10199
                it[localNets] = "10.0.0.0/8,172.16.0.0/12,192.168.0.0/16"
                it[externalIp] = ""
                it[stunServer] = "stun.l.google.com:19302"
                it[pbxDomain] = ""
                it[autoApply] = true
                it[configDirty] = true
                it[lastAppliedAt] = null
                it[timezone] = "Europe/Berlin"
            }
        }
        if (MohClassesTable.selectAll().empty()) {
            MohClassesTable.insert {
                it[name] = "default"
                it[mode] = "files"
            }
        }
        if (AcmeSettingsTable.selectAll().empty()) {
            AcmeSettingsTable.insert {
                it[id] = 1
                it[enabled] = false
                it[domain] = ""
                it[extraDomains] = ""
                it[email] = ""
                it[provider] = "netcup"
                it[dnsHook] = "dns_netcup"
                it[staging] = false
                it[dnsSleepSeconds] = 300
                it[caServer] = "letsencrypt"
                it[autoRenew] = true
                it[credentialsEncrypted] = ""
                it[updatedAt] = ""
            }
        }
    }

    fun currentDatabase(): Database = synchronized(lock) {
        database ?: throw IllegalStateException("Database is not initialized")
    }

    fun <T> tx(block: () -> T): T = transaction(currentDatabase()) { block() }

    fun <T> withAutoCommitConnection(block: (java.sql.Connection) -> T): T {
        val ds = synchronized(lock) { dataSource ?: throw IllegalStateException("Database is not initialized") }
        return ds.connection.use { conn ->
            val prev = conn.autoCommit
            conn.autoCommit = true
            try {
                block(conn)
            } finally {
                runCatching { conn.autoCommit = prev }
            }
        }
    }

    suspend fun <T> dbQuery(block: () -> T): T = withContext(Dispatchers.IO) {
        transaction(currentDatabase()) { block() }
    }

    private fun closeInternal() {
        runCatching { dataSource?.close() }
        dataSource = null
        database = null
    }

    override fun close() {
        synchronized(lock) {
            closeInternal()
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(DatabaseFactory::class.java)

        fun ensureSchemaMigrations(conn: java.sql.Connection) {
            val adminColumns = readTableColumns(conn, "admin_users")
            if (adminColumns.isNotEmpty()) {
                val adminMigrations = listOf(
                    "token_version" to "ALTER TABLE admin_users ADD COLUMN token_version INTEGER NOT NULL DEFAULT 1;",
                    "totp_secret" to "ALTER TABLE admin_users ADD COLUMN totp_secret TEXT;",
                    "totp_enabled" to "ALTER TABLE admin_users ADD COLUMN totp_enabled INTEGER NOT NULL DEFAULT 0;",
                    "totp_last_used_step" to "ALTER TABLE admin_users ADD COLUMN totp_last_used_step INTEGER;",
                )
                for ((column, sql) in adminMigrations) {
                    if (column !in adminColumns) {
                        conn.createStatement().use { stmt -> stmt.execute(sql) }
                        logger.info("Migrated admin_users: added {} column", column)
                    }
                }
            }

            val trunkColumns = readTableColumns(conn, "sip_trunks")
            if (trunkColumns.isNotEmpty() && "media_encryption" !in trunkColumns) {
                conn.createStatement().use { stmt ->
                    stmt.execute("ALTER TABLE sip_trunks ADD COLUMN media_encryption VARCHAR(16) NOT NULL DEFAULT 'none';")
                }
                logger.info("Migrated sip_trunks: added media_encryption column")
            }

            val extColumns = readTableColumns(conn, "extensions")
            if (extColumns.isNotEmpty()) {
                val extMigrations = listOf(
                    "media_encryption" to "ALTER TABLE extensions ADD COLUMN media_encryption VARCHAR(16) NOT NULL DEFAULT 'none';",
                    "max_contacts" to "ALTER TABLE extensions ADD COLUMN max_contacts INTEGER NOT NULL DEFAULT 5;",
                    "mobile_push_mode" to "ALTER TABLE extensions ADD COLUMN mobile_push_mode INTEGER NOT NULL DEFAULT 0;",
                )
                for ((column, sql) in extMigrations) {
                    if (column !in extColumns) {
                        conn.createStatement().use { stmt -> stmt.execute(sql) }
                        logger.info("Migrated extensions: added {} column", column)
                    }
                }
            }

            val settingsColumns = readTableColumns(conn, "system_settings")
            if (settingsColumns.isNotEmpty()) {
                val settingsMigrations = listOf(
                    "sip_tls_port" to "ALTER TABLE system_settings ADD COLUMN sip_tls_port INTEGER NOT NULL DEFAULT 5061;",
                    "sip_udp_enabled" to "ALTER TABLE system_settings ADD COLUMN sip_udp_enabled INTEGER NOT NULL DEFAULT 1;",
                    "sip_tcp_enabled" to "ALTER TABLE system_settings ADD COLUMN sip_tcp_enabled INTEGER NOT NULL DEFAULT 1;",
                    "sip_tls_enabled" to "ALTER TABLE system_settings ADD COLUMN sip_tls_enabled INTEGER NOT NULL DEFAULT 1;",
                )
                for ((column, sql) in settingsMigrations) {
                    if (column !in settingsColumns) {
                        conn.createStatement().use { stmt -> stmt.execute(sql) }
                        logger.info("Migrated system_settings: added {} column", column)
                    }
                }
            }

            val ringGroupColumns = readTableColumns(conn, "ring_groups")
            if (ringGroupColumns.isNotEmpty()) {
                if ("ring_music_mode" !in ringGroupColumns) {
                    conn.createStatement().use { stmt ->
                        stmt.execute("ALTER TABLE ring_groups ADD COLUMN ring_music_mode VARCHAR(16) NOT NULL DEFAULT 'RINGBACK';")
                        stmt.execute("UPDATE ring_groups SET ring_music_mode = 'MOH' WHERE moh_class <> '' AND moh_class <> 'default';")
                    }
                    logger.info("Migrated ring_groups: added ring_music_mode column")
                }
                val ringGroupMigrations = listOf(
                    "connecting_audio_id" to "ALTER TABLE ring_groups ADD COLUMN connecting_audio_id INTEGER REFERENCES audio_files(id) ON DELETE RESTRICT;",
                    "unavailable_audio_id" to "ALTER TABLE ring_groups ADD COLUMN unavailable_audio_id INTEGER REFERENCES audio_files(id) ON DELETE RESTRICT;",
                    "voicemail_skip_greeting" to "ALTER TABLE ring_groups ADD COLUMN voicemail_skip_greeting INTEGER NOT NULL DEFAULT 1;",
                )
                for ((column, sql) in ringGroupMigrations) {
                    if (column !in ringGroupColumns) {
                        conn.createStatement().use { stmt -> stmt.execute(sql) }
                        logger.info("Migrated ring_groups: added {} column", column)
                    }
                }
            }

            val inboundRouteColumns = readTableColumns(conn, "inbound_routes")
            if (inboundRouteColumns.isNotEmpty() && "flow_json" !in inboundRouteColumns) {
                conn.createStatement().use { stmt ->
                    stmt.execute("ALTER TABLE inbound_routes ADD COLUMN flow_json TEXT;")
                }
                logger.info("Migrated inbound_routes: added flow_json column")
            }
        }

        private fun readTableColumns(conn: java.sql.Connection, table: String): Set<String> =
            conn.createStatement().use { stmt ->
                stmt.executeQuery("PRAGMA table_info($table);").use { rs ->
                    val cols = mutableSetOf<String>()
                    while (rs.next()) {
                        cols.add(rs.getString("name").lowercase())
                    }
                    cols
                }
            }
    }
}
