package dev.simplepbx.domain

import kotlinx.serialization.Serializable

@Serializable
data class OkResponse(val ok: Boolean = true)

@Serializable
data class HealthResponse(
    val status: String,
    val amiConnected: Boolean,
    val setupRequired: Boolean,
)

@Serializable
data class AdminUserDto(
    val id: Int,
    val username: String,
    val displayName: String,
    val language: String,
)

@Serializable
data class AuthStatusResponse(
    val setupRequired: Boolean,
    val authenticated: Boolean,
    val user: AdminUserDto? = null,
    val passkeysAvailable: Boolean = false,
)

@Serializable
data class AuthUserResponse(val user: AdminUserDto)

@Serializable
data class TwoFactorMethodsDto(
    val totp: Boolean,
    val passkey: Boolean,
    val recoveryCode: Boolean,
)

@Serializable
data class LoginResponse(
    val user: AdminUserDto? = null,
    val requiresTwoFactor: Boolean = false,
    val challengeToken: String? = null,
    val methods: TwoFactorMethodsDto? = null,
)

@Serializable
data class PasskeyDto(
    val id: Int,
    val name: String,
    val algorithm: Int,
    val transports: List<String> = emptyList(),
    val backupEligible: Boolean = false,
    val backedUp: Boolean = false,
    val createdAt: String,
    val lastUsedAt: String? = null,
)

@Serializable
data class TwoFactorStatusResponse(
    val totpEnabled: Boolean,
    val recoveryCodesRemaining: Int,
    val passkeys: List<PasskeyDto>,
)

@Serializable
data class TotpSetupResponse(
    val secret: String,
    val otpauthUri: String,
    val qrModules: List<String>,
)

@Serializable
data class TotpEnableRequest(
    val code: String,
)

@Serializable
data class TotpEnableResponse(
    val recoveryCodes: List<String>,
)

@Serializable
data class PasswordConfirmRequest(
    val currentPassword: String,
)

@Serializable
data class VerifyTwoFactorTotpRequest(
    val challengeToken: String,
    val code: String? = null,
    val recoveryCode: String? = null,
)

@Serializable
data class PasskeyRegisterOptionsRequest(
    val name: String? = null,
)

@Serializable
data class WebAuthnRpDto(
    val id: String,
    val name: String,
)

@Serializable
data class WebAuthnUserDto(
    val id: String,
    val name: String,
    val displayName: String,
)

@Serializable
data class WebAuthnPubKeyCredParamDto(
    val type: String = "public-key",
    val alg: Int,
)

@Serializable
data class WebAuthnCredentialDescriptorDto(
    val type: String = "public-key",
    val id: String,
    val transports: List<String> = emptyList(),
)

@Serializable
data class WebAuthnAuthenticatorSelectionDto(
    val residentKey: String = "preferred",
    val userVerification: String = "preferred",
)

@Serializable
data class WebAuthnCreationOptionsDto(
    val challenge: String,
    val rp: WebAuthnRpDto,
    val user: WebAuthnUserDto,
    val pubKeyCredParams: List<WebAuthnPubKeyCredParamDto>,
    val timeout: Long = 60_000,
    val attestation: String = "none",
    val excludeCredentials: List<WebAuthnCredentialDescriptorDto> = emptyList(),
    val authenticatorSelection: WebAuthnAuthenticatorSelectionDto = WebAuthnAuthenticatorSelectionDto(),
)

@Serializable
data class PasskeyRegisterOptionsResponse(
    val challengeId: String,
    val publicKey: WebAuthnCreationOptionsDto,
)

@Serializable
data class WebAuthnRegistrationResponseDto(
    val clientDataJSON: String,
    val attestationObject: String,
    val transports: List<String> = emptyList(),
)

@Serializable
data class WebAuthnRegistrationCredential(
    val id: String,
    val rawId: String,
    val type: String = "public-key",
    val response: WebAuthnRegistrationResponseDto,
)

@Serializable
data class PasskeyRegisterVerifyRequest(
    val challengeId: String,
    val name: String? = null,
    val credential: WebAuthnRegistrationCredential,
)

@Serializable
data class PasskeyRenameRequest(
    val name: String,
)

@Serializable
data class PasskeyLoginOptionsRequest(
    val username: String? = null,
)

@Serializable
data class TwoFactorPasskeyOptionsRequest(
    val challengeToken: String,
)

@Serializable
data class WebAuthnRequestOptionsDto(
    val challenge: String,
    val rpId: String,
    val timeout: Long = 60_000,
    val userVerification: String = "preferred",
    val allowCredentials: List<WebAuthnCredentialDescriptorDto> = emptyList(),
)

@Serializable
data class PasskeyAuthOptionsResponse(
    val challengeId: String,
    val publicKey: WebAuthnRequestOptionsDto,
)

@Serializable
data class WebAuthnAssertionResponseDto(
    val clientDataJSON: String,
    val authenticatorData: String,
    val signature: String,
    val userHandle: String? = null,
)

@Serializable
data class WebAuthnAssertionCredential(
    val id: String,
    val rawId: String,
    val type: String = "public-key",
    val response: WebAuthnAssertionResponseDto,
)

@Serializable
data class PasskeyAssertionVerifyRequest(
    val challengeId: String,
    val credential: WebAuthnAssertionCredential,
)

@Serializable
data class TwoFactorPasskeyVerifyRequest(
    val challengeToken: String,
    val challengeId: String,
    val credential: WebAuthnAssertionCredential,
)

@Serializable
data class SetupRequest(
    val username: String,
    val password: String,
    val displayName: String? = null,
    val language: String? = "de",
    val setupToken: String? = null,
)

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
)

@Serializable
data class ChangePasswordRequest(
    val currentPassword: String,
    val newPassword: String,
)

@Serializable
data class UpdateProfileRequest(
    val displayName: String? = null,
    val language: String? = null,
)

@Serializable
data class SystemSettingsDto(
    val sipUdpPort: Int = 5060,
    val sipTcpPort: Int = 5060,
    val sipTlsPort: Int = 5061,
    val sipUdpEnabled: Boolean = true,
    val sipTcpEnabled: Boolean = true,
    val sipTlsEnabled: Boolean = true,
    val rtpStart: Int = 10000,
    val rtpEnd: Int = 10199,
    val localNets: String = "10.0.0.0/8,172.16.0.0/12,192.168.0.0/16",
    val externalIp: String = "",
    val stunServer: String = "stun.l.google.com:19302",
    val pbxDomain: String = "",
    val autoApply: Boolean = true,
    val configDirty: Boolean = true,
    val lastAppliedAt: String? = null,
    val timezone: String = "Europe/Berlin",
)

@Serializable
data class UpdateSystemSettingsRequest(
    val sipUdpPort: Int,
    val sipTcpPort: Int,
    val sipTlsPort: Int = 5061,
    val sipUdpEnabled: Boolean = true,
    val sipTcpEnabled: Boolean = true,
    val sipTlsEnabled: Boolean = true,
    val rtpStart: Int,
    val rtpEnd: Int,
    val localNets: String,
    val externalIp: String = "",
    val stunServer: String = "",
    val pbxDomain: String = "",
    val autoApply: Boolean = true,
    val timezone: String = "Europe/Berlin",
)

@Serializable
data class ExtensionDto(
    val id: Int,
    val number: String,
    val name: String,
    val callerIdName: String,
    val callerIdNumber: String,
    val password: String = "",
    val hasPassword: Boolean = true,
    val endpointType: String,
    val codecs: String,
    val mediaEncryption: String = "none",
    val maxContacts: Int = 5,
    val mobilePushMode: Boolean = false,
    val ringTimeout: Int,
    val voicemailEnabled: Boolean,
    val voicemailPin: String = "",
    val hasVoicemailPin: Boolean = false,
    val voicemailEmail: String,
    val voicemailAttach: Boolean,
    val dndEnabled: Boolean,
    val cfUnconditional: Destination? = null,
    val cfBusy: Destination? = null,
    val cfNoAnswer: Destination? = null,
    val pickupGroup: String,
    val callGroup: String,
    val enabled: Boolean,
    val notes: String,
    val onlineStatus: String = "UNKNOWN",
    val sipOnline: Boolean = false,
    val webrtcOnline: Boolean = false,
)

@Serializable
data class ExtensionRequest(
    val number: String,
    val name: String,
    val callerIdName: String = "",
    val callerIdNumber: String = "",
    val password: String = "",
    val endpointType: String = "BOTH",
    val codecs: String = "opus,g722,alaw,ulaw",
    val mediaEncryption: String = "none",
    val maxContacts: Int = 5,
    val mobilePushMode: Boolean = false,
    val ringTimeout: Int = 30,
    val voicemailEnabled: Boolean = true,
    val voicemailPin: String = "",
    val voicemailEmail: String = "",
    val voicemailAttach: Boolean = false,
    val dndEnabled: Boolean = false,
    val cfUnconditional: Destination? = null,
    val cfBusy: Destination? = null,
    val cfNoAnswer: Destination? = null,
    val pickupGroup: String = "1",
    val callGroup: String = "1",
    val enabled: Boolean = true,
    val notes: String = "",
)

@Serializable
data class WebRtcConfigDto(
    val extension: String,
    val authUsername: String,
    val password: String,
    val wsPath: String,
    val domain: String,
    val stunServer: String,
    val displayName: String,
)

@Serializable
data class ExtensionCredentialsDto(
    val extension: String,
    val authUsername: String,
    val webrtcAuthUsername: String? = null,
    val password: String,
    val voicemailPin: String,
    val domain: String,
    val sipUdpPort: Int,
    val sipTcpPort: Int,
    val sipTlsPort: Int = 5061,
    val sipUdpEnabled: Boolean = true,
    val sipTcpEnabled: Boolean = true,
    val sipTlsEnabled: Boolean = true,
    val wsPath: String,
    val stunServer: String,
    val displayName: String,
)

@Serializable
data class SipTrunkDto(
    val id: Int,
    val name: String,
    val providerPreset: String,
    val authMode: String,
    val host: String,
    val port: Int,
    val transport: String,
    val username: String,
    val authUsername: String,
    val password: String = "",
    val hasPassword: Boolean,
    val fromUser: String,
    val fromDomain: String,
    val contactUser: String,
    val outboundProxy: String,
    val matchHosts: String,
    val codecs: String,
    val dtmfMode: String,
    val mediaEncryption: String = "none",
    val sendPai: Boolean,
    val trustIdInbound: Boolean,
    val qualifyFrequency: Int,
    val enabled: Boolean,
    val notes: String,
    val registrationStatus: String = "UNKNOWN",
)

@Serializable
data class SipTrunkRequest(
    val name: String,
    val providerPreset: String = "generic",
    val authMode: String = "REGISTRATION",
    val host: String,
    val port: Int = 5060,
    val transport: String = "udp",
    val username: String = "",
    val authUsername: String = "",
    val password: String? = null,
    val fromUser: String = "",
    val fromDomain: String = "",
    val contactUser: String = "",
    val outboundProxy: String = "",
    val matchHosts: String = "",
    val codecs: String = "g722,alaw,ulaw",
    val dtmfMode: String = "rfc4733",
    val mediaEncryption: String = "none",
    val sendPai: Boolean = true,
    val trustIdInbound: Boolean = true,
    val qualifyFrequency: Int = 60,
    val enabled: Boolean = true,
    val notes: String = "",
)

@Serializable
data class InboundRouteDto(
    val id: Int,
    val name: String,
    val trunkId: Int? = null,
    val didPattern: String,
    val cidFilter: String,
    val cidPrefix: String,
    val priority: Int,
    val destination: Destination,
    val enabled: Boolean,
    val flow: CallFlowDefinition? = null,
)

@Serializable
data class InboundRouteRequest(
    val name: String,
    val trunkId: Int? = null,
    val didPattern: String = "",
    val cidFilter: String = "",
    val cidPrefix: String = "",
    val priority: Int = 10,
    val destination: Destination = Destination(DestinationType.HANGUP),
    val enabled: Boolean = true,
    val flow: CallFlowDefinition? = null,
)

@Serializable
data class OutboundRouteDto(
    val id: Int,
    val name: String,
    val dialPattern: String,
    val stripDigits: Int,
    val prependDigits: String,
    val callerIdOverride: String,
    val trunkIds: List<Int>,
    val priority: Int,
    val enabled: Boolean,
)

@Serializable
data class OutboundRouteRequest(
    val name: String,
    val dialPattern: String,
    val stripDigits: Int = 0,
    val prependDigits: String = "",
    val callerIdOverride: String = "",
    val trunkIds: List<Int>,
    val priority: Int = 10,
    val enabled: Boolean = true,
)

@Serializable
data class RingGroupDto(
    val id: Int,
    val number: String,
    val name: String,
    val strategy: String,
    val memberExtensionIds: List<Int>,
    val ringTimeout: Int,
    val cidPrefix: String,
    val mohClass: String,
    val ringMusicMode: String = "RINGBACK",
    val connectingAudioId: Int? = null,
    val unavailableAudioId: Int? = null,
    val voicemailSkipGreeting: Boolean = true,
    val failoverDest: Destination,
    val enabled: Boolean,
)

@Serializable
data class RingGroupRequest(
    val number: String,
    val name: String,
    val strategy: String = "RING_ALL",
    val memberExtensionIds: List<Int>,
    val ringTimeout: Int = 30,
    val cidPrefix: String = "",
    val mohClass: String = "default",
    val ringMusicMode: String = "RINGBACK",
    val connectingAudioId: Int? = null,
    val unavailableAudioId: Int? = null,
    val voicemailSkipGreeting: Boolean = true,
    val failoverDest: Destination = Destination(DestinationType.HANGUP),
    val enabled: Boolean = true,
)

@Serializable
data class IvrOptionDto(
    val digit: String,
    val destination: Destination,
)

@Serializable
data class IvrMenuDto(
    val id: Int,
    val number: String? = null,
    val name: String,
    val greetingAudioId: Int? = null,
    val invalidAudioId: Int? = null,
    val timeoutAudioId: Int? = null,
    val timeoutSeconds: Int,
    val maxRetries: Int,
    val directDialExtensions: Boolean,
    val invalidDest: Destination,
    val timeoutDest: Destination,
    val options: List<IvrOptionDto>,
    val enabled: Boolean,
)

@Serializable
data class IvrMenuRequest(
    val number: String? = null,
    val name: String,
    val greetingAudioId: Int? = null,
    val invalidAudioId: Int? = null,
    val timeoutAudioId: Int? = null,
    val timeoutSeconds: Int = 10,
    val maxRetries: Int = 3,
    val directDialExtensions: Boolean = false,
    val invalidDest: Destination = Destination(DestinationType.HANGUP),
    val timeoutDest: Destination = Destination(DestinationType.HANGUP),
    val options: List<IvrOptionDto> = emptyList(),
    val enabled: Boolean = true,
)

@Serializable
data class TimeRuleDto(
    val startTime: String,
    val endTime: String,
    val daysOfWeek: String,
)

@Serializable
data class TimeGroupDto(
    val id: Int,
    val name: String,
    val rules: List<TimeRuleDto>,
)

@Serializable
data class TimeGroupRequest(
    val name: String,
    val rules: List<TimeRuleDto>,
)

@Serializable
data class HolidayDto(
    val id: Int,
    val name: String,
    val date: String,
    val recurring: Boolean,
)

@Serializable
data class HolidayRequest(
    val name: String,
    val date: String,
    val recurring: Boolean = false,
)

@Serializable
data class TimeConditionDto(
    val id: Int,
    val name: String,
    val timeGroupId: Int? = null,
    val useHolidays: Boolean,
    val manualOverride: String,
    val matchDest: Destination,
    val noMatchDest: Destination,
)

@Serializable
data class TimeConditionRequest(
    val name: String,
    val timeGroupId: Int? = null,
    val useHolidays: Boolean = true,
    val manualOverride: String = "AUTO",
    val matchDest: Destination,
    val noMatchDest: Destination,
)

@Serializable
data class TimeConditionOverrideRequest(
    val manualOverride: String,
)

@Serializable
data class QueueMemberDto(
    val extensionId: Int,
    val extensionNumber: String? = null,
    val extensionName: String? = null,
    val penalty: Int = 0,
    val paused: Boolean = false,
)

@Serializable
data class QueueDto(
    val id: Int,
    val number: String,
    val name: String,
    val strategy: String,
    val mohClass: String,
    val memberTimeout: Int,
    val wrapupTime: Int,
    val maxWaitSeconds: Int,
    val announceFrequency: Int,
    val announcePosition: Boolean,
    val joinEmpty: Boolean,
    val leaveWhenEmpty: Boolean,
    val failoverDest: Destination,
    val members: List<QueueMemberDto>,
    val enabled: Boolean,
)

@Serializable
data class QueueRequest(
    val number: String,
    val name: String,
    val strategy: String = "ringall",
    val mohClass: String = "default",
    val memberTimeout: Int = 20,
    val wrapupTime: Int = 5,
    val maxWaitSeconds: Int = 300,
    val announceFrequency: Int = 60,
    val announcePosition: Boolean = false,
    val joinEmpty: Boolean = true,
    val leaveWhenEmpty: Boolean = false,
    val failoverDest: Destination = Destination(DestinationType.HANGUP),
    val members: List<QueueMemberDto> = emptyList(),
    val enabled: Boolean = true,
)

@Serializable
data class QueuePauseRequest(val paused: Boolean)

@Serializable
data class ConferenceDto(
    val id: Int,
    val number: String,
    val name: String,
    val userPin: String,
    val adminPin: String,
    val waitForAdmin: Boolean,
    val startMuted: Boolean,
    val maxMembers: Int,
    val enabled: Boolean,
)

@Serializable
data class ConferenceRequest(
    val number: String,
    val name: String,
    val userPin: String = "",
    val adminPin: String = "",
    val waitForAdmin: Boolean = false,
    val startMuted: Boolean = false,
    val maxMembers: Int = 25,
    val enabled: Boolean = true,
)

@Serializable
data class ConferenceMuteRequest(
    val channel: String,
    val muted: Boolean,
)

@Serializable
data class ConferenceKickRequest(
    val channel: String,
)

@Serializable
data class AudioFileDto(
    val id: Int,
    val name: String,
    val category: String,
    val mohClass: String,
    val storageKey: String,
    val originalFilename: String,
    val durationSeconds: Int,
    val sizeBytes: Long,
    val createdAt: String,
    val highRes: Boolean = false,
)

@Serializable
data class MohClassDto(
    val id: Int,
    val name: String,
    val mode: String,
)

@Serializable
data class MohClassRequest(
    val name: String,
    val mode: String = "files",
)

@Serializable
data class VoicemailMessageDto(
    val mailbox: String,
    val folder: String,
    val msgId: String,
    val callerId: String,
    val origDate: String,
    val origTime: Long,
    val durationSeconds: Int,
    val hasAudio: Boolean,
)

@Serializable
data class VoicemailMoveRequest(
    val targetFolder: String,
)

@Serializable
data class CdrRecordDto(
    val id: Long,
    val uniqueId: String,
    val startTime: String,
    val answerTime: String? = null,
    val endTime: String? = null,
    val src: String,
    val dst: String,
    val direction: String,
    val disposition: String,
    val durationSeconds: Int,
    val billsec: Int,
    val trunkName: String,
    val userfield: String,
)

@Serializable
data class PagedCdrResponse(
    val items: List<CdrRecordDto>,
    val total: Long,
    val page: Int,
    val pageSize: Int,
)

@Serializable
data class LiveEndpointDto(
    val number: String,
    val endpointType: String = "BOTH",
    val status: String,
    val sipOnline: Boolean,
    val webrtcOnline: Boolean,
    val deviceState: String,
    val contactAddress: String = "",
)

@Serializable
data class LiveTrunkDto(
    val trunkId: Int,
    val name: String,
    val status: String,
    val authMode: String,
)

@Serializable
data class ActiveCallDto(
    val channel: String,
    val uniqueId: String,
    val callerIdNum: String,
    val callerIdName: String,
    val connectedLineNum: String,
    val extension: String,
    val context: String,
    val state: String,
    val startedAt: String,
    val durationSeconds: Int,
)

@Serializable
data class LiveQueueMemberDto(
    val name: String,
    val location: String,
    val membership: String,
    val status: String,
    val paused: Boolean,
    val callsTaken: Int,
)

@Serializable
data class LiveQueueDto(
    val queueName: String,
    val callsWaiting: Int,
    val holdTime: Int,
    val completed: Int,
    val abandoned: Int,
    val members: List<LiveQueueMemberDto>,
)

@Serializable
data class LiveConferenceMemberDto(
    val channel: String,
    val callerIdNum: String,
    val callerIdName: String,
    val muted: Boolean,
    val admin: Boolean,
    val talking: Boolean,
)

@Serializable
data class LiveConferenceDto(
    val conference: String,
    val members: List<LiveConferenceMemberDto>,
)

@Serializable
data class LiveStateDto(
    val amiConnected: Boolean,
    val endpoints: List<LiveEndpointDto>,
    val trunks: List<LiveTrunkDto>,
    val activeCalls: List<ActiveCallDto>,
    val queues: List<LiveQueueDto>,
    val conferences: List<LiveConferenceDto>,
    val updatedAt: String,
)

@Serializable
data class HangupChannelRequest(val channel: String)

@Serializable
data class ConfigStatusDto(
    val dirty: Boolean,
    val lastAppliedAt: String? = null,
    val autoApply: Boolean,
)

@Serializable
data class GeneratedFileDto(
    val name: String,
    val content: String,
)

@Serializable
data class ConfigPreviewDto(
    val files: List<GeneratedFileDto>,
)

@Serializable
data class ConfigApplyResultDto(
    val ok: Boolean,
    val appliedAt: String,
    val reloadedModules: List<String>,
    val filesWritten: List<String>,
    val failedCommands: List<String> = emptyList(),
)

@Serializable
data class DiagnosticsDto(
    val amiConnected: Boolean,
    val asteriskVersion: String,
    val uptime: String,
    val pjsipEndpointsSummary: String,
    val pjsipRegistrationsSummary: String,
    val modulesSummary: String,
)

@Serializable
data class DashboardDto(
    val amiConnected: Boolean,
    val configDirty: Boolean,
    val lastAppliedAt: String? = null,
    val extensionCount: Int,
    val onlineExtensions: Int,
    val trunkCount: Int,
    val registeredTrunks: Int,
    val activeCallCount: Int,
    val unreadVoicemails: Int,
    val callsToday: Long,
    val answeredToday: Long,
    val missedToday: Long,
    val recentCalls: List<CdrRecordDto>,
)

@Serializable
data class ReferenceItem(
    val type: String,
    val id: Int,
    val name: String,
    val field: String,
)

@Serializable
data class ReferencesDetails(
    val references: List<ReferenceItem>,
)

@Serializable
data class TrunkTestRequest(
    val existingTrunkId: Int? = null,
    val authMode: String = "REGISTRATION",
    val host: String,
    val port: Int = 5060,
    val transport: String = "udp",
    val username: String = "",
    val authUsername: String = "",
    val password: String? = null,
    val fromDomain: String = "",
    val outboundProxy: String = "",
    val mediaEncryption: String = "none",
)

@Serializable
data class TrunkTestStepDto(
    val step: String,
    val status: String,
    val message: String,
    val detail: String = "",
    val durationMs: Long = 0,
)

@Serializable
data class TrunkTestResponse(
    val ok: Boolean,
    val summary: String,
    val sipStatusCode: Int? = null,
    val sipStatusReason: String? = null,
    val totalDurationMs: Long = 0,
    val steps: List<TrunkTestStepDto>,
)

@Serializable
data class DetectedNetworkDto(
    val externalIp: String? = null,
    val source: String? = null,
    val detectedAt: String,
)

@Serializable
data class AcmeProviderFieldDto(
    val key: String,
    val labelDe: String,
    val labelEn: String,
    val required: Boolean,
    val secret: Boolean,
    val placeholder: String = "",
    val hintDe: String = "",
    val hintEn: String = "",
)

@Serializable
data class AcmeProviderDto(
    val id: String,
    val name: String,
    val dnsHook: String,
    val defaultDnsSleep: Int,
    val supportsCustomHook: Boolean,
    val docsUrl: String,
    val summaryDe: String,
    val summaryEn: String,
    val stepsDe: List<String>,
    val stepsEn: List<String>,
    val fields: List<AcmeProviderFieldDto>,
)

@Serializable
data class AcmeConfigDto(
    val enabled: Boolean = false,
    val domain: String = "",
    val extraDomains: List<String> = emptyList(),
    val email: String = "",
    val provider: String = "netcup",
    val dnsHook: String = "dns_netcup",
    val staging: Boolean = false,
    val dnsSleepSeconds: Int = 300,
    val caServer: String = "letsencrypt",
    val autoRenew: Boolean = true,
    val configuredCredentialKeys: List<String> = emptyList(),
    val updatedAt: String = "",
)

@Serializable
data class UpdateAcmeConfigRequest(
    val enabled: Boolean = false,
    val domain: String = "",
    val extraDomains: List<String> = emptyList(),
    val email: String = "",
    val provider: String = "netcup",
    val dnsHook: String = "",
    val staging: Boolean = false,
    val dnsSleepSeconds: Int = 60,
    val caServer: String = "letsencrypt",
    val autoRenew: Boolean = true,
    val credentials: Map<String, String> = emptyMap(),
    val clearCredentialKeys: List<String> = emptyList(),
)

@Serializable
data class AcmeTriggerRequest(
    val action: String = "issue",
    val forceStaging: Boolean = false,
)

@Serializable
data class TlsCertificateInfoDto(
    val present: Boolean,
    val subjectCn: String = "",
    val sans: List<String> = emptyList(),
    val issuer: String = "",
    val validFrom: String = "",
    val validUntil: String = "",
    val daysRemaining: Long = 0,
    val selfSigned: Boolean = false,
    val isStagingIssuer: Boolean = false,
    val keyAlgorithm: String = "",
    val fingerprintSha256: String = "",
    val error: String? = null,
)

@Serializable
data class AcmeWorkerStatusDto(
    val online: Boolean,
    val heartbeatAt: String? = null,
    val acmeVersion: String = "",
    val busy: Boolean = false,
    val availableHooks: List<String> = emptyList(),
    val state: String = "offline",
    val lastAction: String? = null,
    val lastRunAt: String? = null,
    val lastSuccessAt: String? = null,
    val activeDomain: String? = null,
    val activeDnsHook: String? = null,
    val staging: Boolean = false,
    val certInstalled: Boolean = false,
    val lastError: String? = null,
)

@Serializable
data class AcmeOverviewDto(
    val config: AcmeConfigDto,
    val certificate: TlsCertificateInfoDto,
    val worker: AcmeWorkerStatusDto,
)
