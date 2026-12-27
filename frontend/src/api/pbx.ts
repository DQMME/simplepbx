import { apiClient, buildQueryString } from '@/api/client'
import type {
  AcmeConfig,
  AcmeOverview,
  AcmeProvider,
  AcmeTriggerPayload,
  ApiScopeCatalog,
  ApiTokenItem,
  AudioFile,
  AuthStatus,
  AuthUserResponse,
  CallQueue,
  CallQueueInput,
  CdrPage,
  CdrQuery,
  ConferenceRoom,
  ConferenceRoomInput,
  ConfigApplyResult,
  ConfigPreview,
  ConfigStatus,
  CreateApiTokenPayload,
  CreateApiTokenResponse,
  DashboardSummary,
  DetectedNetwork,
  Extension,
  ExtensionCredentials,
  ExtensionInput,
  HealthResponse,
  Holiday,
  HolidayInput,
  InboundRoute,
  InboundRouteInput,
  IvrMenu,
  IvrMenuInput,
  LiveState,
  LoginPayload,
  LoginResponse,
  MohClass,
  MohClassInput,
  OkResponse,
  OutboundRoute,
  OutboundRouteInput,
  PasskeyAuthOptionsResponse,
  PasskeyItem,
  PasskeyRegisterOptionsResponse,
  PasswordChangePayload,
  PbxSettings,
  PbxSettingsInput,
  ProfileUpdatePayload,
  RingGroup,
  RingGroupInput,
  SetupPayload,
  SystemDiagnostics,
  TimeCondition,
  TimeConditionInput,
  TimeGroup,
  TimeGroupInput,
  TimeOverrideMode,
  TotpEnableResponse,
  TotpSetupResponse,
  Trunk,
  TrunkInput,
  TrunkPreset,
  TrunkTestRequest,
  TrunkTestResponse,
  TwoFactorStatus,
  UpdateAcmeConfigPayload,
  UpdateApiTokenPayload,
  VoicemailMessage,
  WebAuthnAssertionCredential,
  WebAuthnRegistrationCredential,
  WebRtcConfig,
  WhoamiResponse,
} from '@/types/pbx'

export const pbxApi = {
  // Health & Auth
  health: () => apiClient.get<HealthResponse>('/api/health', { skipUnauthorizedRedirect: true }),
  authStatus: () => apiClient.get<AuthStatus>('/api/auth/status', { skipUnauthorizedRedirect: true }),
  setup: (payload: SetupPayload) =>
    apiClient.post<AuthUserResponse>('/api/auth/setup', payload, { skipUnauthorizedRedirect: true }),
  detectSetupNetwork: () =>
    apiClient.get<DetectedNetwork>('/api/auth/setup/network', { skipUnauthorizedRedirect: true }),
  login: (payload: LoginPayload) =>
    apiClient.post<LoginResponse>('/api/auth/login', payload, { skipUnauthorizedRedirect: true }),
  verifyTwoFactorTotp: (payload: { challengeToken: string; code?: string; recoveryCode?: string }) =>
    apiClient.post<AuthUserResponse>('/api/auth/2fa/totp/verify', payload, { skipUnauthorizedRedirect: true }),
  getTwoFactorPasskeyOptions: (challengeToken: string) =>
    apiClient.post<PasskeyAuthOptionsResponse>(
      '/api/auth/2fa/passkey/options',
      { challengeToken },
      { skipUnauthorizedRedirect: true },
    ),
  verifyTwoFactorPasskey: (payload: {
    challengeToken: string
    challengeId: string
    credential: WebAuthnAssertionCredential
  }) => apiClient.post<AuthUserResponse>('/api/auth/2fa/passkey/verify', payload, { skipUnauthorizedRedirect: true }),
  getPasskeyLoginOptions: (username?: string) =>
    apiClient.post<PasskeyAuthOptionsResponse>(
      '/api/auth/passkey/login/options',
      { username: username || undefined },
      { skipUnauthorizedRedirect: true },
    ),
  verifyPasskeyLogin: (payload: { challengeId: string; credential: WebAuthnAssertionCredential }) =>
    apiClient.post<AuthUserResponse>('/api/auth/passkey/login/verify', payload, { skipUnauthorizedRedirect: true }),
  logout: () => apiClient.post<OkResponse>('/api/auth/logout', undefined, { skipUnauthorizedRedirect: true }),
  changePassword: (payload: PasswordChangePayload) => apiClient.post<OkResponse>('/api/auth/password', payload),
  updateProfile: (payload: ProfileUpdatePayload) => apiClient.patch<AuthUserResponse>('/api/auth/profile', payload),
  getTwoFactorStatus: () => apiClient.get<TwoFactorStatus>('/api/auth/2fa/status'),
  setupTotp: () => apiClient.post<TotpSetupResponse>('/api/auth/2fa/totp/setup'),
  enableTotp: (code: string) => apiClient.post<TotpEnableResponse>('/api/auth/2fa/totp/enable', { code }),
  disableTotp: (currentPassword: string) =>
    apiClient.post<OkResponse>('/api/auth/2fa/totp/disable', { currentPassword }),
  regenerateRecoveryCodes: (currentPassword: string) =>
    apiClient.post<TotpEnableResponse>('/api/auth/2fa/recovery-codes/regenerate', { currentPassword }),
  getPasskeyRegisterOptions: (name?: string) =>
    apiClient.post<PasskeyRegisterOptionsResponse>('/api/auth/2fa/passkeys/register/options', { name }),
  verifyPasskeyRegister: (payload: {
    challengeId: string
    name: string
    credential: WebAuthnRegistrationCredential
  }) => apiClient.post<PasskeyItem>('/api/auth/2fa/passkeys/register/verify', payload),
  renamePasskey: (id: number, name: string) => apiClient.patch<PasskeyItem>(`/api/auth/2fa/passkeys/${id}`, { name }),
  deletePasskey: (id: number, currentPassword: string) =>
    apiClient.post<OkResponse>(`/api/auth/2fa/passkeys/${id}/delete`, { currentPassword }),

  // Dashboard
  dashboard: () => apiClient.get<DashboardSummary>('/api/dashboard'),

  // Extensions
  listExtensions: () => apiClient.get<Extension[]>('/api/extensions'),
  createExtension: (payload: ExtensionInput) => apiClient.post<Extension>('/api/extensions', payload),
  updateExtension: (id: number, payload: ExtensionInput) => apiClient.put<Extension>(`/api/extensions/${id}`, payload),
  deleteExtension: (id: number) => apiClient.delete<OkResponse>(`/api/extensions/${id}`),
  getWebRtcConfig: (id: number) => apiClient.get<WebRtcConfig>(`/api/extensions/${id}/webrtc-config`),
  getExtensionCredentials: (id: number) => apiClient.get<ExtensionCredentials>(`/api/extensions/${id}/credentials`),

  // Trunks
  listTrunkPresets: () => apiClient.get<TrunkPreset[]>('/api/trunks/presets'),
  listTrunks: () => apiClient.get<Trunk[]>('/api/trunks'),
  createTrunk: (payload: TrunkInput) => apiClient.post<Trunk>('/api/trunks', payload),
  updateTrunk: (id: number, payload: TrunkInput) => apiClient.put<Trunk>(`/api/trunks/${id}`, payload),
  deleteTrunk: (id: number) => apiClient.delete<OkResponse>(`/api/trunks/${id}`),
  testTrunk: (payload: TrunkTestRequest) => apiClient.post<TrunkTestResponse>('/api/trunks/test', payload),

  // Routes
  listInboundRoutes: () => apiClient.get<InboundRoute[]>('/api/routes/inbound'),
  createInboundRoute: (payload: InboundRouteInput) => apiClient.post<InboundRoute>('/api/routes/inbound', payload),
  updateInboundRoute: (id: number, payload: InboundRouteInput) =>
    apiClient.put<InboundRoute>(`/api/routes/inbound/${id}`, payload),
  deleteInboundRoute: (id: number) => apiClient.delete<OkResponse>(`/api/routes/inbound/${id}`),

  listOutboundRoutes: () => apiClient.get<OutboundRoute[]>('/api/routes/outbound'),
  createOutboundRoute: (payload: OutboundRouteInput) => apiClient.post<OutboundRoute>('/api/routes/outbound', payload),
  updateOutboundRoute: (id: number, payload: OutboundRouteInput) =>
    apiClient.put<OutboundRoute>(`/api/routes/outbound/${id}`, payload),
  deleteOutboundRoute: (id: number) => apiClient.delete<OkResponse>(`/api/routes/outbound/${id}`),

  // Ring Groups
  listRingGroups: () => apiClient.get<RingGroup[]>('/api/ring-groups'),
  createRingGroup: (payload: RingGroupInput) => apiClient.post<RingGroup>('/api/ring-groups', payload),
  updateRingGroup: (id: number, payload: RingGroupInput) => apiClient.put<RingGroup>(`/api/ring-groups/${id}`, payload),
  deleteRingGroup: (id: number) => apiClient.delete<OkResponse>(`/api/ring-groups/${id}`),

  // IVR
  listIvrs: () => apiClient.get<IvrMenu[]>('/api/ivrs'),
  createIvr: (payload: IvrMenuInput) => apiClient.post<IvrMenu>('/api/ivrs', payload),
  updateIvr: (id: number, payload: IvrMenuInput) => apiClient.put<IvrMenu>(`/api/ivrs/${id}`, payload),
  deleteIvr: (id: number) => apiClient.delete<OkResponse>(`/api/ivrs/${id}`),

  // Time Groups, Holidays & Conditions
  listTimeGroups: () => apiClient.get<TimeGroup[]>('/api/time-groups'),
  createTimeGroup: (payload: TimeGroupInput) => apiClient.post<TimeGroup>('/api/time-groups', payload),
  updateTimeGroup: (id: number, payload: TimeGroupInput) => apiClient.put<TimeGroup>(`/api/time-groups/${id}`, payload),
  deleteTimeGroup: (id: number) => apiClient.delete<OkResponse>(`/api/time-groups/${id}`),

  listHolidays: () => apiClient.get<Holiday[]>('/api/holidays'),
  createHoliday: (payload: HolidayInput) => apiClient.post<Holiday>('/api/holidays', payload),
  loadGermanHolidays: (year: number) => apiClient.post<Holiday[]>(`/api/holidays/preset/de/${year}`),
  deleteHoliday: (id: number) => apiClient.delete<OkResponse>(`/api/holidays/${id}`),

  listTimeConditions: () => apiClient.get<TimeCondition[]>('/api/time-conditions'),
  createTimeCondition: (payload: TimeConditionInput) =>
    apiClient.post<TimeCondition>('/api/time-conditions', payload),
  updateTimeCondition: (id: number, payload: TimeConditionInput) =>
    apiClient.put<TimeCondition>(`/api/time-conditions/${id}`, payload),
  overrideTimeCondition: (id: number, manualOverride: TimeOverrideMode) =>
    apiClient.patch<TimeCondition>(`/api/time-conditions/${id}/override`, { manualOverride }),
  deleteTimeCondition: (id: number) => apiClient.delete<OkResponse>(`/api/time-conditions/${id}`),

  // Queues
  listQueues: () => apiClient.get<CallQueue[]>('/api/queues'),
  createQueue: (payload: CallQueueInput) => apiClient.post<CallQueue>('/api/queues', payload),
  updateQueue: (id: number, payload: CallQueueInput) => apiClient.put<CallQueue>(`/api/queues/${id}`, payload),
  deleteQueue: (id: number) => apiClient.delete<OkResponse>(`/api/queues/${id}`),
  pauseQueueMember: (queueId: number, extNumber: string, paused: boolean) =>
    apiClient.post<OkResponse>(`/api/queues/${queueId}/members/${encodeURIComponent(extNumber)}/pause`, { paused }),

  // Conferences
  listConferences: () => apiClient.get<ConferenceRoom[]>('/api/conferences'),
  createConference: (payload: ConferenceRoomInput) => apiClient.post<ConferenceRoom>('/api/conferences', payload),
  updateConference: (id: number, payload: ConferenceRoomInput) =>
    apiClient.put<ConferenceRoom>(`/api/conferences/${id}`, payload),
  deleteConference: (id: number) => apiClient.delete<OkResponse>(`/api/conferences/${id}`),
  muteConferenceParticipant: (number: string, channel: string, muted: boolean) =>
    apiClient.post<OkResponse>(`/api/conferences/${encodeURIComponent(number)}/mute`, { channel, muted }),
  kickConferenceParticipant: (number: string, channel: string) =>
    apiClient.post<OkResponse>(`/api/conferences/${encodeURIComponent(number)}/kick`, { channel }),

  // Voicemail
  listVoicemail: (mailbox?: string, folder?: string) =>
    apiClient.get<VoicemailMessage[]>(`/api/voicemail${buildQueryString({ mailbox, folder })}`),
  voicemailAudioUrl: (mailbox: string, folder: string, msgId: string) =>
    `/api/voicemail/${encodeURIComponent(mailbox)}/${encodeURIComponent(folder)}/${encodeURIComponent(msgId)}/audio`,
  moveVoicemail: (mailbox: string, folder: string, msgId: string, targetFolder: string) =>
    apiClient.post<VoicemailMessage>(
      `/api/voicemail/${encodeURIComponent(mailbox)}/${encodeURIComponent(folder)}/${encodeURIComponent(msgId)}/move`,
      { targetFolder },
    ),
  deleteVoicemail: (mailbox: string, folder: string, msgId: string) =>
    apiClient.delete<OkResponse>(
      `/api/voicemail/${encodeURIComponent(mailbox)}/${encodeURIComponent(folder)}/${encodeURIComponent(msgId)}`,
    ),

  // Audio & MoH
  listAudio: () => apiClient.get<AudioFile[]>('/api/audio'),
  uploadAudio: (formData: FormData) => apiClient.upload<AudioFile>('/api/audio', formData),
  audioStreamUrl: (id: number) => `/api/audio/${id}/stream`,
  deleteAudio: (id: number) => apiClient.delete<OkResponse>(`/api/audio/${id}`),
  listMohClasses: () => apiClient.get<MohClass[]>('/api/moh-classes'),
  createMohClass: (payload: MohClassInput) => apiClient.post<MohClass>('/api/moh-classes', payload),
  deleteMohClass: (id: number) => apiClient.delete<OkResponse>(`/api/moh-classes/${id}`),

  // CDRs
  listCdrs: (query: CdrQuery) =>
    apiClient.get<CdrPage>(
      `/api/cdrs${buildQueryString({
        search: query.search,
        direction: query.direction,
        disposition: query.disposition,
        from: query.from,
        to: query.to,
        page: query.page,
        pageSize: query.pageSize,
      })}`,
    ),
  cdrExportUrl: (query: Omit<CdrQuery, 'page' | 'pageSize'>) =>
    `/api/cdrs/export${buildQueryString({
      search: query.search,
      direction: query.direction,
      disposition: query.disposition,
      from: query.from,
      to: query.to,
    })}`,

  // Live
  getLiveState: () => apiClient.get<LiveState>('/api/live/state'),
  hangupChannel: (channel: string) => apiClient.post<OkResponse>('/api/live/channels/hangup', { channel }),

  // Config
  getConfigStatus: () => apiClient.get<ConfigStatus>('/api/config/status'),
  getConfigPreview: () => apiClient.get<ConfigPreview>('/api/config/preview'),
  applyConfig: () => apiClient.post<ConfigApplyResult>('/api/config/apply'),
  configExportUrl: () => '/api/config/export',

  // Settings & System
  getSettings: () => apiClient.get<PbxSettings>('/api/settings'),
  detectExternalIp: () => apiClient.get<DetectedNetwork>('/api/settings/detect-ip'),
  updateSettings: (payload: PbxSettingsInput) => apiClient.put<PbxSettings>('/api/settings', payload),
  listAcmeProviders: () => apiClient.get<AcmeProvider[]>('/api/acme/providers'),
  getAcmeStatus: () => apiClient.get<AcmeOverview>('/api/acme/status'),
  updateAcmeConfig: (payload: UpdateAcmeConfigPayload) => apiClient.put<AcmeConfig>('/api/acme/config', payload),
  triggerAcme: (payload: AcmeTriggerPayload) => apiClient.post<AcmeOverview>('/api/acme/trigger', payload),
  reloadAcmeTls: () => apiClient.post<OkResponse>('/api/acme/reload'),
  getDiagnostics: () => apiClient.get<SystemDiagnostics>('/api/system/diagnostics'),
  downloadBackup: () =>
    apiClient.downloadBlob('/api/system/backup', 'simplepbx-backup.tar.gz', { method: 'POST' }),
  downloadCdrCsv: (query: Omit<CdrQuery, 'page' | 'pageSize'>) =>
    apiClient.downloadBlob(
      `/api/cdrs/export${buildQueryString({
        search: query.search,
        direction: query.direction,
        disposition: query.disposition,
        from: query.from,
        to: query.to,
      })}`,
      'simplepbx-cdr.csv',
    ),
  downloadConfigArchive: () =>
    apiClient.downloadBlob('/api/config/export', 'simplepbx-asterisk-config.tar.gz'),
  restoreBackup: (file: File) => {
    const formData = new FormData()
    formData.append('file', file)
    return apiClient.upload<OkResponse>('/api/system/restore', formData)
  },

  // API Tokens & OpenAPI Docs
  whoami: () => apiClient.get<WhoamiResponse>('/api/whoami'),
  getOpenApiSpec: () => apiClient.get<Record<string, unknown>>('/api/openapi.json'),
  downloadOpenApiSpec: () => apiClient.downloadBlob('/api/openapi.json', 'simplepbx-openapi.json'),
  getApiScopeCatalog: () => apiClient.get<ApiScopeCatalog>('/api/tokens/scopes'),
  listApiTokens: () => apiClient.get<ApiTokenItem[]>('/api/tokens'),
  createApiToken: (payload: CreateApiTokenPayload) => apiClient.post<CreateApiTokenResponse>('/api/tokens', payload),
  updateApiToken: (id: number, payload: UpdateApiTokenPayload) =>
    apiClient.patch<ApiTokenItem>(`/api/tokens/${id}`, payload),
  deleteApiToken: (id: number) => apiClient.delete<OkResponse>(`/api/tokens/${id}`),
}
