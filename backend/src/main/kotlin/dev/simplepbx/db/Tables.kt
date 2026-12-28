package dev.simplepbx.db

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

object AdminUsersTable : Table("admin_users") {
    val id = integer("id").autoIncrement()
    val username = varchar("username", 64).uniqueIndex()
    val passwordHash = text("password_hash")
    val displayName = varchar("display_name", 120)
    val language = varchar("language", 16).default("de")
    val tokenVersion = integer("token_version").default(1)
    val totpSecret = text("totp_secret").nullable()
    val totpEnabled = bool("totp_enabled").default(false)
    val totpLastUsedStep = long("totp_last_used_step").nullable()
    val createdAt = text("created_at")
    val updatedAt = text("updated_at")
    override val primaryKey = PrimaryKey(id)
}

object AdminPasskeysTable : Table("admin_passkeys") {
    val id = integer("id").autoIncrement()
    val userId = integer("user_id").references(AdminUsersTable.id, onDelete = ReferenceOption.CASCADE)
    val credentialId = varchar("credential_id", 512).uniqueIndex()
    val name = varchar("name", 120)
    val publicKeyCbor = text("public_key_cbor")
    val algorithm = integer("algorithm")
    val signCount = long("sign_count").default(0)
    val transports = varchar("transports", 255).default("")
    val aaguid = varchar("aaguid", 64).default("")
    val backupEligible = bool("backup_eligible").default(false)
    val backedUp = bool("backed_up").default(false)
    val createdAt = text("created_at")
    val lastUsedAt = text("last_used_at").nullable()
    override val primaryKey = PrimaryKey(id)
}

object AdminRecoveryCodesTable : Table("admin_recovery_codes") {
    val id = integer("id").autoIncrement()
    val userId = integer("user_id").references(AdminUsersTable.id, onDelete = ReferenceOption.CASCADE)
    val codeHash = text("code_hash")
    val createdAt = text("created_at")
    override val primaryKey = PrimaryKey(id)
}

object ApiTokensTable : Table("api_tokens") {
    val id = integer("id").autoIncrement()
    val userId = integer("user_id").references(AdminUsersTable.id, onDelete = ReferenceOption.CASCADE)
    val name = varchar("name", 120)
    val tokenPrefix = varchar("token_prefix", 24)
    val tokenHash = varchar("token_hash", 64).uniqueIndex()
    val scopesJson = text("scopes_json")
    val expiresAt = text("expires_at").nullable()
    val lastUsedAt = text("last_used_at").nullable()
    val lastUsedIp = varchar("last_used_ip", 64).nullable()
    val createdAt = text("created_at")
    override val primaryKey = PrimaryKey(id)
}

object SystemSettingsTable : Table("system_settings") {
    val id = integer("id")
    val sipUdpPort = integer("sip_udp_port").default(5060)
    val sipTcpPort = integer("sip_tcp_port").default(5060)
    val sipTlsPort = integer("sip_tls_port").default(5061)
    val sipUdpEnabled = bool("sip_udp_enabled").default(true)
    val sipTcpEnabled = bool("sip_tcp_enabled").default(true)
    val sipTlsEnabled = bool("sip_tls_enabled").default(true)
    val rtpStart = integer("rtp_start").default(10000)
    val rtpEnd = integer("rtp_end").default(10199)
    val localNets = text("local_nets").default("10.0.0.0/8,172.16.0.0/12,192.168.0.0/16")
    val externalIp = text("external_ip").default("")
    val stunServer = text("stun_server").default("stun.l.google.com:19302")
    val pbxDomain = text("pbx_domain").default("")
    val autoApply = bool("auto_apply").default(true)
    val configDirty = bool("config_dirty").default(true)
    val lastAppliedAt = text("last_applied_at").nullable()
    val timezone = varchar("timezone", 64).default("Europe/Berlin")
    override val primaryKey = PrimaryKey(id)
}

object SipTrunksTable : Table("sip_trunks") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 100).uniqueIndex()
    val providerPreset = varchar("provider_preset", 40).default("generic")
    val authMode = varchar("auth_mode", 20).default("REGISTRATION")
    val host = varchar("host", 253)
    val port = integer("port").default(5060)
    val transport = varchar("transport", 10).default("udp")
    val username = varchar("username", 100).default("")
    val authUsername = varchar("auth_username", 100).default("")
    val password = text("password").default("")
    val fromUser = varchar("from_user", 100).default("")
    val fromDomain = varchar("from_domain", 253).default("")
    val contactUser = varchar("contact_user", 100).default("")
    val outboundProxy = varchar("outbound_proxy", 253).default("")
    val matchHosts = text("match_hosts").default("")
    val codecs = varchar("codecs", 100).default("g722,alaw,ulaw")
    val dtmfMode = varchar("dtmf_mode", 20).default("rfc4733")
    val mediaEncryption = varchar("media_encryption", 16).default("none")
    val sendPai = bool("send_pai").default(true)
    val trustIdInbound = bool("trust_id_inbound").default(true)
    val qualifyFrequency = integer("qualify_frequency").default(60)
    val enabled = bool("enabled").default(true)
    val notes = text("notes").default("")
    override val primaryKey = PrimaryKey(id)
}

object ExtensionsTable : Table("extensions") {
    val id = integer("id").autoIncrement()
    val number = varchar("number", 20).uniqueIndex()
    val name = varchar("name", 100)
    val callerIdName = varchar("caller_id_name", 100).default("")
    val callerIdNumber = varchar("caller_id_number", 40).default("")
    val password = text("password")
    val endpointType = varchar("endpoint_type", 16).default("BOTH")
    val codecs = varchar("codecs", 100).default("opus,g722,alaw,ulaw")
    val mediaEncryption = varchar("media_encryption", 16).default("none")
    val maxContacts = integer("max_contacts").default(5)
    val mobilePushMode = bool("mobile_push_mode").default(false)
    val ringTimeout = integer("ring_timeout").default(30)
    val voicemailEnabled = bool("voicemail_enabled").default(true)
    val voicemailPin = varchar("voicemail_pin", 20).default("")
    val voicemailEmail = varchar("voicemail_email", 160).default("")
    val voicemailAttach = bool("voicemail_attach").default(false)
    val dndEnabled = bool("dnd_enabled").default(false)
    val cfUnconditionalJson = text("cf_unconditional_json").nullable()
    val cfBusyJson = text("cf_busy_json").nullable()
    val cfNoAnswerJson = text("cf_no_answer_json").nullable()
    val pickupGroup = varchar("pickup_group", 32).default("1")
    val callGroup = varchar("call_group", 32).default("1")
    val enabled = bool("enabled").default(true)
    val notes = text("notes").default("")
    override val primaryKey = PrimaryKey(id)
}

object InboundRoutesTable : Table("inbound_routes") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 100)
    val trunkId = integer("trunk_id").references(SipTrunksTable.id, onDelete = ReferenceOption.RESTRICT).nullable()
    val didPattern = varchar("did_pattern", 64).default("")
    val cidFilter = varchar("cid_filter", 64).default("")
    val cidPrefix = varchar("cid_prefix", 40).default("")
    val priority = integer("priority").default(10)
    val destinationJson = text("destination_json")
    val flowJson = text("flow_json").nullable()
    val enabled = bool("enabled").default(true)
    override val primaryKey = PrimaryKey(id)
}

object OutboundRoutesTable : Table("outbound_routes") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 100)
    val dialPattern = varchar("dial_pattern", 64)
    val stripDigits = integer("strip_digits").default(0)
    val prependDigits = varchar("prepend_digits", 32).default("")
    val callerIdOverride = varchar("caller_id_override", 40).default("")
    val trunkIdsJson = text("trunk_ids_json")
    val priority = integer("priority").default(10)
    val enabled = bool("enabled").default(true)
    override val primaryKey = PrimaryKey(id)
}

object AudioFilesTable : Table("audio_files") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 120)
    val category = varchar("category", 20)
    val mohClass = varchar("moh_class", 40).default("default")
    val storageKey = varchar("storage_key", 80).uniqueIndex()
    val originalFilename = varchar("original_filename", 200)
    val durationSeconds = integer("duration_seconds").default(0)
    val sizeBytes = long("size_bytes").default(0)
    val createdAt = text("created_at")
    override val primaryKey = PrimaryKey(id)
}

object RingGroupsTable : Table("ring_groups") {
    val id = integer("id").autoIncrement()
    val number = varchar("number", 20).uniqueIndex()
    val name = varchar("name", 100)
    val strategy = varchar("strategy", 24).default("RING_ALL")
    val memberExtensionIdsJson = text("member_extension_ids_json")
    val ringTimeout = integer("ring_timeout").default(30)
    val cidPrefix = varchar("cid_prefix", 40).default("")
    val mohClass = varchar("moh_class", 40).default("default")
    val ringMusicMode = varchar("ring_music_mode", 16).default("RINGBACK")
    val connectingAudioId = integer("connecting_audio_id").references(AudioFilesTable.id, onDelete = ReferenceOption.RESTRICT).nullable()
    val unavailableAudioId = integer("unavailable_audio_id").references(AudioFilesTable.id, onDelete = ReferenceOption.RESTRICT).nullable()
    val voicemailSkipGreeting = bool("voicemail_skip_greeting").default(true)
    val failoverDestJson = text("failover_dest_json")
    val enabled = bool("enabled").default(true)
    override val primaryKey = PrimaryKey(id)
}

object IvrMenusTable : Table("ivr_menus") {
    val id = integer("id").autoIncrement()
    val number = varchar("number", 20).uniqueIndex().nullable()
    val name = varchar("name", 100)
    val greetingAudioId = integer("greeting_audio_id").references(AudioFilesTable.id, onDelete = ReferenceOption.RESTRICT).nullable()
    val invalidAudioId = integer("invalid_audio_id").references(AudioFilesTable.id, onDelete = ReferenceOption.RESTRICT).nullable()
    val timeoutAudioId = integer("timeout_audio_id").references(AudioFilesTable.id, onDelete = ReferenceOption.RESTRICT).nullable()
    val timeoutSeconds = integer("timeout_seconds").default(10)
    val maxRetries = integer("max_retries").default(3)
    val directDialExtensions = bool("direct_dial_extensions").default(false)
    val invalidDestJson = text("invalid_dest_json")
    val timeoutDestJson = text("timeout_dest_json")
    val enabled = bool("enabled").default(true)
    override val primaryKey = PrimaryKey(id)
}

object IvrOptionsTable : Table("ivr_options") {
    val id = integer("id").autoIncrement()
    val ivrId = integer("ivr_id").references(IvrMenusTable.id, onDelete = ReferenceOption.CASCADE)
    val digit = varchar("digit", 4)
    val destinationJson = text("destination_json")
    override val primaryKey = PrimaryKey(id)
}

object TimeGroupsTable : Table("time_groups") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 100).uniqueIndex()
    val rulesJson = text("rules_json")
    override val primaryKey = PrimaryKey(id)
}

object HolidaysTable : Table("holidays") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 100)
    val date = varchar("date", 10)
    val recurring = bool("recurring").default(false)
    override val primaryKey = PrimaryKey(id)
}

object TimeConditionsTable : Table("time_conditions") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 100).uniqueIndex()
    val timeGroupId = integer("time_group_id").references(TimeGroupsTable.id, onDelete = ReferenceOption.RESTRICT).nullable()
    val useHolidays = bool("use_holidays").default(true)
    val manualOverride = varchar("manual_override", 20).default("AUTO")
    val matchDestJson = text("match_dest_json")
    val noMatchDestJson = text("no_match_dest_json")
    override val primaryKey = PrimaryKey(id)
}

object QueuesTable : Table("queues") {
    val id = integer("id").autoIncrement()
    val number = varchar("number", 20).uniqueIndex()
    val name = varchar("name", 100)
    val strategy = varchar("strategy", 24).default("ringall")
    val mohClass = varchar("moh_class", 40).default("default")
    val memberTimeout = integer("member_timeout").default(20)
    val wrapupTime = integer("wrapup_time").default(5)
    val maxWaitSeconds = integer("max_wait_seconds").default(300)
    val announceFrequency = integer("announce_frequency").default(60)
    val announcePosition = bool("announce_position").default(false)
    val joinEmpty = bool("join_empty").default(true)
    val leaveWhenEmpty = bool("leave_when_empty").default(false)
    val failoverDestJson = text("failover_dest_json")
    val enabled = bool("enabled").default(true)
    override val primaryKey = PrimaryKey(id)
}

object QueueMembersTable : Table("queue_members") {
    val id = integer("id").autoIncrement()
    val queueId = integer("queue_id").references(QueuesTable.id, onDelete = ReferenceOption.CASCADE)
    val extensionId = integer("extension_id").references(ExtensionsTable.id, onDelete = ReferenceOption.RESTRICT)
    val penalty = integer("penalty").default(0)
    override val primaryKey = PrimaryKey(id)
}

object ConferencesTable : Table("conferences") {
    val id = integer("id").autoIncrement()
    val number = varchar("number", 20).uniqueIndex()
    val name = varchar("name", 100)
    val userPin = varchar("user_pin", 20).default("")
    val adminPin = varchar("admin_pin", 20).default("")
    val waitForAdmin = bool("wait_for_admin").default(false)
    val startMuted = bool("start_muted").default(false)
    val maxMembers = integer("max_members").default(25)
    val enabled = bool("enabled").default(true)
    override val primaryKey = PrimaryKey(id)
}

object MohClassesTable : Table("moh_classes") {
    val id = integer("id").autoIncrement()
    val name = varchar("name", 40).uniqueIndex()
    val mode = varchar("mode", 20).default("files")
    override val primaryKey = PrimaryKey(id)
}

object CdrRecordsTable : Table("cdr_records") {
    val id = long("id").autoIncrement()
    val uniqueId = varchar("unique_id", 100)
    val startTime = text("start_time")
    val answerTime = text("answer_time").nullable()
    val endTime = text("end_time").nullable()
    val src = varchar("src", 80).default("")
    val dst = varchar("dst", 80).default("")
    val direction = varchar("direction", 20).default("INTERNAL")
    val disposition = varchar("disposition", 40).default("")
    val durationSeconds = integer("duration_seconds").default(0)
    val billsec = integer("billsec").default(0)
    val trunkName = varchar("trunk_name", 100).default("")
    val userfield = text("userfield").default("")
    override val primaryKey = PrimaryKey(id)
    init {
        uniqueIndex("idx_cdr_unique_start", uniqueId, startTime)
        index("idx_cdr_start_time", false, startTime)
    }
}

object AcmeSettingsTable : Table("acme_settings") {
    val id = integer("id")
    val enabled = bool("enabled").default(false)
    val domain = varchar("domain", 253).default("")
    val extraDomains = text("extra_domains").default("")
    val email = varchar("email", 160).default("")
    val provider = varchar("provider", 40).default("netcup")
    val dnsHook = varchar("dns_hook", 64).default("dns_netcup")
    val staging = bool("staging").default(false)
    val dnsSleepSeconds = integer("dns_sleep_seconds").default(300)
    val caServer = varchar("ca_server", 32).default("letsencrypt")
    val autoRenew = bool("auto_renew").default(true)
    val credentialsEncrypted = text("credentials_encrypted").default("")
    val updatedAt = text("updated_at").default("")
    override val primaryKey = PrimaryKey(id)
}

val AllTables = arrayOf(
    AdminUsersTable,
    AdminPasskeysTable,
    AdminRecoveryCodesTable,
    ApiTokensTable,
    SystemSettingsTable,
    AcmeSettingsTable,
    SipTrunksTable,
    ExtensionsTable,
    InboundRoutesTable,
    OutboundRoutesTable,
    AudioFilesTable,
    RingGroupsTable,
    IvrMenusTable,
    IvrOptionsTable,
    TimeGroupsTable,
    HolidaysTable,
    TimeConditionsTable,
    QueuesTable,
    QueueMembersTable,
    ConferencesTable,
    MohClassesTable,
    CdrRecordsTable,
)
