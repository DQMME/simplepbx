export type LocaleCode = 'de' | 'en'
export type ThemeMode = 'light' | 'dark' | 'system'

export type DestinationType =
  | 'EXTENSION'
  | 'RING_GROUP'
  | 'IVR'
  | 'QUEUE'
  | 'VOICEMAIL'
  | 'CONFERENCE'
  | 'TIME_CONDITION'
  | 'ANNOUNCEMENT'
  | 'EXTERNAL'
  | 'HANGUP'
  | 'BUSY'

export interface Destination {
  type: DestinationType
  id?: number | null
  value?: string | null
}

export interface ApiErrorBody {
  code: string
  message: string
  details?: {
    references?: Array<{
      type: string
      id: number
      name: string
      field: string
    }>
    [key: string]: unknown
  } | unknown
}

export interface ApiErrorPayload {
  error: ApiErrorBody
}

export interface OkResponse {
  ok: boolean
}

export interface HealthResponse {
  status: string
  amiConnected: boolean
  setupRequired: boolean
}

export interface UserProfile {
  id: number
  username: string
  displayName: string
  language: LocaleCode
}

export interface AuthStatus {
  setupRequired: boolean
  authenticated: boolean
  user?: UserProfile | null
  passkeysAvailable?: boolean
}

export interface AuthUserResponse {
  user: UserProfile
}

export interface TwoFactorMethods {
  totp: boolean
  passkey: boolean
  recoveryCode: boolean
}

export interface LoginResponse {
  user?: UserProfile | null
  requiresTwoFactor?: boolean
  challengeToken?: string | null
  methods?: TwoFactorMethods | null
}

export interface PasskeyItem {
  id: number
  name: string
  algorithm: number
  transports: string[]
  backupEligible: boolean
  backedUp: boolean
  createdAt: string
  lastUsedAt?: string | null
}

export interface TwoFactorStatus {
  totpEnabled: boolean
  recoveryCodesRemaining: number
  passkeys: PasskeyItem[]
}

export interface TotpSetupResponse {
  secret: string
  otpauthUri: string
  qrModules: string[]
}

export interface TotpEnableResponse {
  recoveryCodes: string[]
}

export interface WebAuthnCredentialDescriptor {
  type: 'public-key'
  id: string
  transports?: string[]
}

export interface WebAuthnCreationOptions {
  challenge: string
  rp: { id: string; name: string }
  user: { id: string; name: string; displayName: string }
  pubKeyCredParams: Array<{ type: 'public-key'; alg: number }>
  timeout: number
  attestation: string
  excludeCredentials: WebAuthnCredentialDescriptor[]
  authenticatorSelection: {
    residentKey: string
    userVerification: string
  }
}

export interface PasskeyRegisterOptionsResponse {
  challengeId: string
  publicKey: WebAuthnCreationOptions
}

export interface WebAuthnRegistrationCredential {
  id: string
  rawId: string
  type: 'public-key'
  response: {
    clientDataJSON: string
    attestationObject: string
    transports: string[]
  }
}

export interface WebAuthnRequestOptions {
  challenge: string
  rpId: string
  timeout: number
  userVerification: string
  allowCredentials: WebAuthnCredentialDescriptor[]
}

export interface PasskeyAuthOptionsResponse {
  challengeId: string
  publicKey: WebAuthnRequestOptions
}

export interface WebAuthnAssertionCredential {
  id: string
  rawId: string
  type: 'public-key'
  response: {
    clientDataJSON: string
    authenticatorData: string
    signature: string
    userHandle?: string | null
  }
}

export interface SetupPayload {
  username: string
  password: string
  displayName?: string
  language: LocaleCode
}

export interface LoginPayload {
  username: string
  password: string
}

export interface PasswordChangePayload {
  currentPassword: string
  newPassword: string
}

export interface ProfileUpdatePayload {
  language?: LocaleCode
  displayName?: string
}

export type EndpointMode = 'SIP' | 'WEBRTC' | 'BOTH'

export interface Extension {
  id: number
  number: string
  name: string
  callerIdName: string
  callerIdNumber: string
  password?: string
  hasPassword?: boolean
  endpointType: EndpointMode
  codecs: string
  mediaEncryption?: 'none' | 'sdes' | string
  maxContacts?: number
  mobilePushMode?: boolean
  ringTimeout: number
  voicemailEnabled: boolean
  voicemailPin?: string
  hasVoicemailPin?: boolean
  voicemailEmail: string
  voicemailAttach: boolean
  dndEnabled: boolean
  cfUnconditional?: Destination | null
  cfBusy?: Destination | null
  cfNoAnswer?: Destination | null
  pickupGroup: string
  callGroup: string
  enabled: boolean
  notes: string
  onlineStatus: string
  sipOnline: boolean
  webrtcOnline: boolean
}

export interface ExtensionInput {
  number: string
  name: string
  callerIdName: string
  callerIdNumber: string
  password?: string
  endpointType: EndpointMode
  codecs: string
  mediaEncryption?: 'none' | 'sdes' | string
  maxContacts?: number
  mobilePushMode?: boolean
  ringTimeout: number
  voicemailEnabled: boolean
  voicemailPin?: string
  voicemailEmail: string
  voicemailAttach: boolean
  dndEnabled: boolean
  cfUnconditional?: Destination | null
  cfBusy?: Destination | null
  cfNoAnswer?: Destination | null
  pickupGroup: string
  callGroup: string
  enabled: boolean
  notes: string
}

export interface ExtensionCredentials {
  extension: string
  authUsername: string
  webrtcAuthUsername?: string | null
  password: string
  voicemailPin: string
  domain: string
  sipUdpPort: number
  sipTcpPort: number
  sipTlsPort: number
  sipUdpEnabled: boolean
  sipTcpEnabled: boolean
  sipTlsEnabled: boolean
  wsPath: string
  stunServer: string
  displayName: string
}

export interface WebRtcConfig {
  extension: string
  authUsername: string
  password: string
  wsPath: string
  domain: string
  stunServer: string
  displayName: string
}

export interface TrunkPreset {
  id: string
  name: string
  authMode: 'REGISTRATION' | 'IP_AUTH'
  host: string
  port: number
  transport: 'udp' | 'tcp' | 'tls' | string
  fromDomain: string
  outboundProxy: string
  codecs: string
  dtmfMode: string
  mediaEncryption: 'none' | 'sdes' | string
  sendPai: boolean
  trustIdInbound: boolean
  qualifyFrequency: number
  notesDe: string
  notesEn: string
}

export interface Trunk {
  id: number
  name: string
  providerPreset: string
  authMode: 'REGISTRATION' | 'IP_AUTH' | string
  host: string
  port: number
  transport: 'udp' | 'tcp' | 'tls' | string
  username: string
  authUsername: string
  password: string
  hasPassword: boolean
  fromUser: string
  fromDomain: string
  contactUser: string
  outboundProxy: string
  matchHosts: string
  codecs: string
  dtmfMode: string
  mediaEncryption: 'none' | 'sdes' | string
  sendPai: boolean
  trustIdInbound: boolean
  qualifyFrequency: number
  enabled: boolean
  notes: string
  registrationStatus: string
}

export interface TrunkInput {
  name: string
  providerPreset: string
  authMode: 'REGISTRATION' | 'IP_AUTH' | string
  host: string
  port: number
  transport: 'udp' | 'tcp' | 'tls' | string
  username: string
  authUsername: string
  password?: string | null
  fromUser: string
  fromDomain: string
  contactUser: string
  outboundProxy: string
  matchHosts: string
  codecs: string
  dtmfMode: string
  mediaEncryption: 'none' | 'sdes' | string
  sendPai: boolean
  trustIdInbound: boolean
  qualifyFrequency: number
  enabled: boolean
  notes: string
}

export interface TrunkTestRequest {
  existingTrunkId?: number | null
  authMode: 'REGISTRATION' | 'IP_AUTH' | string
  host: string
  port: number
  transport: 'udp' | 'tcp' | 'tls' | string
  username: string
  authUsername: string
  password?: string | null
  fromDomain: string
  outboundProxy: string
  mediaEncryption: 'none' | 'sdes' | string
}

export interface TrunkTestStep {
  step: string
  status: 'ok' | 'warn' | 'error' | string
  message: string
  detail: string
  durationMs: number
}

export interface TrunkTestResponse {
  ok: boolean
  summary: string
  sipStatusCode?: number | null
  sipStatusReason?: string | null
  totalDurationMs: number
  steps: TrunkTestStep[]
}

export type CallFlowNodeType =
  | 'START'
  | 'TIME_CONDITION'
  | 'AVAILABILITY_CHECK'
  | 'IVR_MENU'
  | 'RING_GROUP'
  | 'EXTENSION'
  | 'QUEUE'
  | 'ANNOUNCEMENT'
  | 'VOICEMAIL'
  | 'CONFERENCE'
  | 'EXTERNAL'
  | 'END'

export interface CallFlowPosition {
  x: number
  y: number
}

export interface CallFlowIvrBranch {
  digit: string
  label: string
}

export interface CallFlowNodeConfig {
  ringGroupId?: number | null
  memberExtensionIds?: number[]
  strategy?: RingStrategy | string
  ringTimeout?: number
  cidPrefix?: string
  ringMusicMode?: RingMusicMode | string
  mohClass?: string
  connectingAudioId?: number | null
  unavailableAudioId?: number | null
  splitOfflineBranch?: boolean
  audioId?: number | null
  greetingAudioId?: number | null
  invalidAudioId?: number | null
  timeoutAudioId?: number | null
  timeoutSeconds?: number
  maxRetries?: number
  directDialExtensions?: boolean
  ivrBranches?: CallFlowIvrBranch[]
  timeGroupId?: number | null
  useHolidays?: boolean
  manualOverride?: TimeOverrideMode | string
  extensionId?: number | null
  voicemailGreeting?: 'SKIP' | 'UNAVAILABLE' | 'BUSY' | string
  queueId?: number | null
  conferenceId?: number | null
  externalNumber?: string
  endAction?: 'HANGUP' | 'BUSY' | string
}

export interface CallFlowNode {
  id: string
  type: CallFlowNodeType
  label: string
  position: CallFlowPosition
  config: CallFlowNodeConfig
}

export interface CallFlowEdge {
  id: string
  source: string
  sourceHandle: string
  target: string
}

export interface CallFlowDefinition {
  version: number
  nodes: CallFlowNode[]
  edges: CallFlowEdge[]
}

export interface InboundRoute {
  id: number
  name: string
  trunkId?: number | null
  didPattern: string
  cidFilter: string
  cidPrefix: string
  priority: number
  destination: Destination
  flow?: CallFlowDefinition | null
  enabled: boolean
}

export interface InboundRouteInput extends Omit<InboundRoute, 'id'> {}

export interface OutboundRoute {
  id: number
  name: string
  dialPattern: string
  stripDigits: number
  prependDigits: string
  callerIdOverride: string
  trunkIds: number[]
  priority: number
  enabled: boolean
}

export interface OutboundRouteInput extends Omit<OutboundRoute, 'id'> {}

export type RingStrategy = 'RING_ALL' | 'HUNT' | 'MEMORY_HUNT' | 'RANDOM'
export type RingMusicMode = 'RINGBACK' | 'MOH'

export interface RingGroup {
  id: number
  number: string
  name: string
  strategy: RingStrategy | string
  memberExtensionIds: number[]
  ringTimeout: number
  cidPrefix: string
  ringMusicMode: RingMusicMode
  mohClass: string
  connectingAudioId: number | null
  unavailableAudioId: number | null
  voicemailSkipGreeting: boolean
  failoverDest: Destination
  enabled: boolean
}

export interface RingGroupInput extends Omit<RingGroup, 'id'> {}

export interface IvrOption {
  digit: string
  destination: Destination
}

export interface IvrMenu {
  id: number
  number?: string | null
  name: string
  greetingAudioId?: number | null
  invalidAudioId?: number | null
  timeoutAudioId?: number | null
  timeoutSeconds: number
  maxRetries: number
  directDialExtensions: boolean
  invalidDest: Destination
  timeoutDest: Destination
  options: IvrOption[]
  enabled: boolean
}

export interface IvrMenuInput extends Omit<IvrMenu, 'id'> {}

export interface TimeRule {
  startTime: string
  endTime: string
  daysOfWeek: string
}

export interface TimeGroup {
  id: number
  name: string
  rules: TimeRule[]
}

export interface TimeGroupInput extends Omit<TimeGroup, 'id'> {}

export interface Holiday {
  id: number
  name: string
  date: string
  recurring: boolean
}

export interface HolidayInput {
  name: string
  date: string
  recurring: boolean
}

export type TimeOverrideMode = 'AUTO' | 'FORCE_OPEN' | 'FORCE_CLOSED'

export interface TimeCondition {
  id: number
  name: string
  timeGroupId?: number | null
  useHolidays: boolean
  manualOverride: TimeOverrideMode | string
  matchDest: Destination
  noMatchDest: Destination
}

export interface TimeConditionInput extends Omit<TimeCondition, 'id'> {}

export type QueueStrategy = 'ringall' | 'leastrecent' | 'fewestcalls' | 'random' | 'rrmemory' | 'linear'

export interface QueueMember {
  extensionId: number
  extensionNumber?: string | null
  extensionName?: string | null
  penalty: number
  paused: boolean
}

export interface CallQueue {
  id: number
  number: string
  name: string
  strategy: QueueStrategy | string
  mohClass: string
  memberTimeout: number
  wrapupTime: number
  maxWaitSeconds: number
  announceFrequency: number
  announcePosition: boolean
  joinEmpty: boolean
  leaveWhenEmpty: boolean
  failoverDest: Destination
  members: QueueMember[]
  enabled: boolean
}

export interface CallQueueInput extends Omit<CallQueue, 'id'> {}

export interface ConferenceRoom {
  id: number
  number: string
  name: string
  userPin: string
  adminPin: string
  waitForAdmin: boolean
  startMuted: boolean
  maxMembers: number
  enabled: boolean
}

export interface ConferenceRoomInput extends Omit<ConferenceRoom, 'id'> {}

export interface VoicemailMessage {
  mailbox: string
  folder: string
  msgId: string
  callerId: string
  origDate: string
  origTime: number
  durationSeconds: number
  hasAudio: boolean
}

export type AudioCategory = 'ANNOUNCEMENT' | 'MOH'

export interface AudioFile {
  id: number
  name: string
  category: AudioCategory | string
  mohClass: string
  storageKey: string
  originalFilename: string
  durationSeconds: number
  sizeBytes: number
  createdAt: string
  highRes?: boolean
}

export interface MohClass {
  id: number
  name: string
  mode: string
}

export interface MohClassInput {
  name: string
  mode: string
}

export interface CdrRecord {
  id: number
  uniqueId: string
  startTime: string
  answerTime?: string | null
  endTime?: string | null
  src: string
  dst: string
  direction: string
  disposition: string
  durationSeconds: number
  billsec: number
  trunkName: string
  userfield: string
}

export interface CdrPage {
  items: CdrRecord[]
  total: number
  page: number
  pageSize: number
}

export interface CdrQuery {
  search?: string
  direction?: string
  disposition?: string
  from?: string
  to?: string
  page?: number
  pageSize?: number
}

export interface LiveEndpoint {
  number: string
  status: string
  sipOnline: boolean
  webrtcOnline: boolean
  deviceState: string
  contactAddress: string
  endpointType?: EndpointMode
}

export interface LiveTrunk {
  trunkId: number
  name: string
  status: string
  authMode: string
}

export interface LiveCall {
  channel: string
  uniqueId: string
  callerIdNum: string
  callerIdName: string
  connectedLineNum: string
  extension: string
  context: string
  state: string
  startedAt: string
  durationSeconds: number
}

export interface LiveQueueMember {
  name: string
  location: string
  membership: string
  status: string
  paused: boolean
  callsTaken: number
}

export interface LiveQueue {
  queueName: string
  callsWaiting: number
  holdTime: number
  completed: number
  abandoned: number
  members: LiveQueueMember[]
}

export interface LiveConferenceParticipant {
  channel: string
  callerIdNum: string
  callerIdName: string
  muted: boolean
  admin: boolean
  talking: boolean
}

export interface LiveConference {
  conference: string
  members: LiveConferenceParticipant[]
}

export interface LiveState {
  amiConnected: boolean
  endpoints: LiveEndpoint[]
  trunks: LiveTrunk[]
  activeCalls: LiveCall[]
  queues: LiveQueue[]
  conferences: LiveConference[]
  updatedAt: string
}

export interface ConfigStatus {
  dirty: boolean
  lastAppliedAt?: string | null
  autoApply: boolean
}

export interface ConfigApplyResult {
  ok: boolean
  appliedAt: string
  reloadedModules: string[]
  filesWritten: string[]
}

export interface GeneratedFile {
  name: string
  content: string
}

export interface ConfigPreview {
  files: GeneratedFile[]
}

export interface DashboardSummary {
  amiConnected: boolean
  configDirty: boolean
  lastAppliedAt?: string | null
  extensionCount: number
  onlineExtensions: number
  trunkCount: number
  registeredTrunks: number
  activeCallCount: number
  unreadVoicemails: number
  callsToday: number
  answeredToday: number
  missedToday: number
  recentCalls: CdrRecord[]
}

export interface PbxSettings {
  sipUdpPort: number
  sipTcpPort: number
  sipTlsPort: number
  sipUdpEnabled: boolean
  sipTcpEnabled: boolean
  sipTlsEnabled: boolean
  rtpStart: number
  rtpEnd: number
  localNets: string
  externalIp: string
  stunServer: string
  pbxDomain: string
  autoApply: boolean
  configDirty?: boolean
  lastAppliedAt?: string | null
  timezone: string
}

export interface PbxSettingsInput {
  sipUdpPort: number
  sipTcpPort: number
  sipTlsPort: number
  sipUdpEnabled: boolean
  sipTcpEnabled: boolean
  sipTlsEnabled: boolean
  rtpStart: number
  rtpEnd: number
  localNets: string
  externalIp: string
  stunServer: string
  pbxDomain: string
  autoApply: boolean
  timezone: string
}

export interface SystemDiagnostics {
  amiConnected: boolean
  asteriskVersion: string
  uptime: string
  pjsipEndpointsSummary: string
  pjsipRegistrationsSummary: string
  modulesSummary: string
}

export interface LiveEventMessage {
  type: string
  payload: unknown
}

export interface DetectedNetwork {
  externalIp?: string | null
  source?: string | null
  detectedAt: string
}

export interface AcmeProviderField {
  key: string
  labelDe: string
  labelEn: string
  required: boolean
  secret: boolean
  placeholder: string
  hintDe: string
  hintEn: string
}

export interface AcmeProvider {
  id: string
  name: string
  dnsHook: string
  defaultDnsSleep: number
  supportsCustomHook: boolean
  docsUrl: string
  summaryDe: string
  summaryEn: string
  stepsDe: string[]
  stepsEn: string[]
  fields: AcmeProviderField[]
}

export interface AcmeConfig {
  enabled: boolean
  domain: string
  extraDomains: string[]
  email: string
  provider: string
  dnsHook: string
  staging: boolean
  dnsSleepSeconds: number
  caServer: string
  autoRenew: boolean
  configuredCredentialKeys: string[]
  updatedAt: string
}

export interface UpdateAcmeConfigPayload {
  enabled: boolean
  domain: string
  extraDomains: string[]
  email: string
  provider: string
  dnsHook: string
  staging: boolean
  dnsSleepSeconds: number
  caServer: string
  autoRenew: boolean
  credentials: Record<string, string>
  clearCredentialKeys: string[]
}

export interface AcmeTriggerPayload {
  action: 'issue' | 'renew' | 'force_renew'
  forceStaging?: boolean
}

export interface TlsCertificateInfo {
  present: boolean
  subjectCn: string
  sans: string[]
  issuer: string
  validFrom: string
  validUntil: string
  daysRemaining: number
  selfSigned: boolean
  isStagingIssuer: boolean
  keyAlgorithm: string
  fingerprintSha256: string
  error?: string | null
}

export interface AcmeWorkerStatus {
  online: boolean
  heartbeatAt?: string | null
  acmeVersion: string
  busy: boolean
  availableHooks: string[]
  state: 'offline' | 'idle' | 'running' | 'success' | 'error' | string
  lastAction?: string | null
  lastRunAt?: string | null
  lastSuccessAt?: string | null
  activeDomain?: string | null
  activeDnsHook?: string | null
  staging: boolean
  certInstalled: boolean
  lastError?: string | null
}

export interface AcmeOverview {
  config: AcmeConfig
  certificate: TlsCertificateInfo
  worker: AcmeWorkerStatus
}

export type ApiScopeRisk = 'read' | 'write' | 'sensitive'

export interface ApiScopeDefinition {
  id: string
  group: string
  riskLevel: ApiScopeRisk
  labelDe: string
  labelEn: string
  descriptionDe: string
  descriptionEn: string
  endpoints: string[]
}

export interface ApiTokenPreset {
  id: string
  labelDe: string
  labelEn: string
  descriptionDe: string
  descriptionEn: string
  scopes: string[]
}

export interface ApiScopeCatalog {
  scopes: ApiScopeDefinition[]
  presets: ApiTokenPreset[]
}

export interface ApiTokenItem {
  id: number
  name: string
  prefix: string
  scopes: string[]
  expiresAt?: string | null
  lastUsedAt?: string | null
  lastUsedIp?: string | null
  createdAt: string
  expired: boolean
}

export interface CreateApiTokenPayload {
  name: string
  scopes: string[]
  expiresAt?: string | null
  expiresInDays?: number | null
}

export interface CreateApiTokenResponse {
  token: string
  item: ApiTokenItem
}

export interface UpdateApiTokenPayload {
  name?: string | null
  scopes?: string[] | null
  expiresAt?: string | null
  clearExpiry?: boolean
}

export interface WhoamiResponse {
  authType: 'session' | 'api_token'
  username: string
  userId: number
  tokenId?: number | null
  tokenName?: string | null
  tokenPrefix?: string | null
  scopes: string[]
  expiresAt?: string | null
}
