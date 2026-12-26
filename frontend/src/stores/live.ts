import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { pbxApi } from '@/api/pbx'
import { useAuthStore } from '@/stores/auth'
import type {
  ConfigApplyResult,
  ConfigStatus,
  LiveCall,
  LiveConference,
  LiveEndpoint,
  LiveEventMessage,
  LiveQueue,
  LiveState,
  LiveTrunk,
} from '@/types/pbx'

export const useLiveStore = defineStore('live', () => {
  const socketConnected = ref(false)
  const amiConnected = ref(false)
  const endpoints = ref<LiveEndpoint[]>([])
  const trunks = ref<LiveTrunk[]>([])
  const calls = ref<LiveCall[]>([])
  const queues = ref<LiveQueue[]>([])
  const conferences = ref<LiveConference[]>([])
  const cdrRevision = ref(0)
  const configStatus = ref<ConfigStatus>({
    dirty: false,
    autoApply: true,
    lastAppliedAt: null,
  })
  const bannerDismissed = ref(false)

  let ws: WebSocket | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let reconnectAttempts = 0
  let intentionalClose = false

  const endpointByNumber = computed(() => {
    const map = new Map<string, LiveEndpoint>()
    for (const ep of endpoints.value) {
      map.set(ep.number, ep)
    }
    return map
  })

  const trunkById = computed(() => {
    const map = new Map<number, LiveTrunk>()
    for (const t of trunks.value) {
      map.set(t.trunkId, t)
    }
    return map
  })

  const showPendingBanner = computed(
    () => configStatus.value.dirty && !configStatus.value.autoApply && !bannerDismissed.value,
  )

  function applyConfigStatus(next: Partial<ConfigStatus>): void {
    const wasDirty = configStatus.value.dirty
    configStatus.value = { ...configStatus.value, ...next }
    if (next.dirty && !wasDirty) {
      bannerDismissed.value = false
    }
    if (next.dirty === false) {
      bannerDismissed.value = false
    }
  }

  function applySnapshot(snapshot: Partial<LiveState>): void {
    if (typeof snapshot.amiConnected === 'boolean') {
      amiConnected.value = snapshot.amiConnected
    }
    if (Array.isArray(snapshot.endpoints)) endpoints.value = snapshot.endpoints
    if (Array.isArray(snapshot.trunks)) trunks.value = snapshot.trunks
    if (Array.isArray(snapshot.activeCalls)) calls.value = snapshot.activeCalls
    if (Array.isArray(snapshot.queues)) queues.value = snapshot.queues
    if (Array.isArray(snapshot.conferences)) conferences.value = snapshot.conferences
  }

  function handleMessage(raw: string): void {
    let event: LiveEventMessage
    try {
      event = JSON.parse(raw) as LiveEventMessage
    } catch {
      return
    }
    const kind = event.type.toLowerCase()
    switch (kind) {
      case 'state_sync':
      case 'snapshot':
        if (event.payload && typeof event.payload === 'object') {
          applySnapshot(event.payload as Partial<LiveState>)
        }
        break
      case 'endpoint_update':
      case 'endpoints':
        if (Array.isArray(event.payload)) endpoints.value = event.payload as LiveEndpoint[]
        break
      case 'trunk_update':
      case 'trunks':
        if (Array.isArray(event.payload)) trunks.value = event.payload as LiveTrunk[]
        break
      case 'calls_update':
      case 'calls':
        if (Array.isArray(event.payload)) calls.value = event.payload as LiveCall[]
        break
      case 'queues_update':
      case 'queues':
        if (Array.isArray(event.payload)) queues.value = event.payload as LiveQueue[]
        break
      case 'conferences_update':
      case 'conferences':
        if (Array.isArray(event.payload)) conferences.value = event.payload as LiveConference[]
        break
      case 'cdr_new':
      case 'cdr':
        cdrRevision.value += 1
        break
      case 'config_status':
        if (event.payload && typeof event.payload === 'object') {
          applyConfigStatus(event.payload as Partial<ConfigStatus>)
        }
        break
      case 'ami_status':
        if (typeof event.payload === 'boolean') {
          amiConnected.value = event.payload
        } else if (event.payload && typeof event.payload === 'object') {
          const obj = event.payload as { connected?: boolean; amiConnected?: boolean }
          amiConnected.value = Boolean(obj.connected ?? obj.amiConnected)
        }
        break
      default:
        break
    }
  }

  function scheduleReconnect(): void {
    if (intentionalClose || reconnectTimer) return
    const auth = useAuthStore()
    if (!auth.authenticated) return
    const delayMs = Math.min(30000, 1000 * Math.pow(1.6, reconnectAttempts))
    reconnectAttempts += 1
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null
      if (useAuthStore().authenticated && !intentionalClose) {
        openSocket()
      }
    }, delayMs)
  }

  function openSocket(): void {
    if (typeof window === 'undefined') return
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) {
      return
    }
    const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    const url = `${protocol}//${window.location.host}/ws/events`
    try {
      ws = new WebSocket(url)
    } catch {
      scheduleReconnect()
      return
    }
    ws.onopen = () => {
      socketConnected.value = true
      reconnectAttempts = 0
    }
    ws.onmessage = (event: MessageEvent) => {
      if (typeof event.data === 'string') {
        handleMessage(event.data)
      }
    }
    ws.onerror = () => {
      socketConnected.value = false
    }
    ws.onclose = () => {
      socketConnected.value = false
      ws = null
      if (!intentionalClose) {
        scheduleReconnect()
      }
    }
  }

  async function refreshInitial(): Promise<void> {
    try {
      const [live, status] = await Promise.all([pbxApi.getLiveState(), pbxApi.getConfigStatus()])
      applySnapshot(live)
      applyConfigStatus(status)
    } catch {
      // Transient startup errors recover via WebSocket sync.
    }
  }

  async function refreshConfigStatus(): Promise<void> {
    try {
      const status = await pbxApi.getConfigStatus()
      applyConfigStatus(status)
    } catch {
      // Keep last known status
    }
  }

  function connect(): void {
    intentionalClose = false
    void refreshInitial()
    openSocket()
  }

  function disconnect(): void {
    intentionalClose = true
    if (reconnectTimer) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
    if (ws) {
      ws.close()
      ws = null
    }
    socketConnected.value = false
  }

  async function applyConfig(): Promise<ConfigApplyResult> {
    const result = await pbxApi.applyConfig()
    applyConfigStatus({ dirty: false, lastAppliedAt: result.appliedAt })
    return result
  }

  function dismissBanner(): void {
    bannerDismissed.value = true
  }

  return {
    socketConnected,
    amiConnected,
    endpoints,
    trunks,
    calls,
    queues,
    conferences,
    cdrRevision,
    configStatus,
    showPendingBanner,
    endpointByNumber,
    trunkById,
    connect,
    disconnect,
    refreshInitial,
    refreshConfigStatus,
    applyConfigStatus,
    applyConfig,
    dismissBanner,
  }
})
