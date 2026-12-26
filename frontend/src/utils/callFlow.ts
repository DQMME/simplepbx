import type {
  AudioFile,
  CallFlowDefinition,
  CallFlowEdge,
  CallFlowIvrBranch,
  CallFlowNode,
  CallFlowNodeConfig,
  CallFlowNodeType,
  CallFlowPosition,
  CallQueue,
  ConferenceRoom,
  Extension,
  InboundRoute,
  IvrMenu,
  MohClass,
  RingGroup,
  TimeCondition,
  TimeGroup,
  Trunk,
} from '@/types/pbx'

export type FlowPortTone = 'emerald' | 'amber' | 'rose' | 'zinc'

export interface FlowPort {
  id: string
  label: string
  tone: FlowPortTone
}

export type FlowTemplateId = 'ringgroup_voicemail' | 'business_hours_ivr' | 'blank'

export interface FlowValidationIssue {
  severity: 'error' | 'warning'
  nodeId?: string
  message: string
}

export interface CallFlowRefs {
  extensions: Extension[]
  ringGroups: RingGroup[]
  ivrs: IvrMenu[]
  queues: CallQueue[]
  conferences: ConferenceRoom[]
  timeConditions: TimeCondition[]
  timeGroups: TimeGroup[]
  audioFiles: AudioFile[]
  mohClasses: MohClass[]
  trunks: Trunk[]
}

export type TranslateFn = (key: string, params?: Record<string, string | number> | number) => string

export const ALLOWED_IVR_DIGITS = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '*', '0', '#'] as const

export const NODE_ID_PATTERN = /^[a-zA-Z0-9_-]{1,32}$/

const EXTERNAL_NUMBER_PATTERN = /^[+]?[0-9*#]{2,32}$/

const NODE_PREFIX: Record<CallFlowNodeType, string> = {
  START: 'start',
  TIME_CONDITION: 'tc',
  AVAILABILITY_CHECK: 'avail',
  IVR_MENU: 'ivr',
  RING_GROUP: 'rg',
  EXTENSION: 'ext',
  QUEUE: 'q',
  ANNOUNCEMENT: 'ann',
  VOICEMAIL: 'vm',
  CONFERENCE: 'conf',
  EXTERNAL: 'out',
  END: 'end',
}

const INSTANT_OR_LOOP_ONLY_TYPES = new Set<CallFlowNodeType>([
  'START',
  'TIME_CONDITION',
  'AVAILABILITY_CHECK',
  'ANNOUNCEMENT',
])

export function isTerminalNodeType(type: CallFlowNodeType): boolean {
  return type === 'VOICEMAIL' || type === 'CONFERENCE' || type === 'EXTERNAL' || type === 'END'
}

function randomShortToken(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID().replace(/-/g, '').slice(0, 8)
  }
  return Math.random().toString(36).slice(2, 10)
}

export function generateNodeId(type: CallFlowNodeType, existingIds?: Set<string>): string {
  const prefix = NODE_PREFIX[type]
  if (type === 'START' && (!existingIds || !existingIds.has('start'))) {
    return 'start'
  }
  for (let i = 0; i < 20; i++) {
    const candidate = `${prefix}_${randomShortToken()}`.slice(0, 32)
    if (!existingIds || !existingIds.has(candidate)) {
      return candidate
    }
  }
  let counter = 1
  while (existingIds?.has(`${prefix}_${counter}`)) {
    counter++
  }
  return `${prefix}_${counter}`.slice(0, 32)
}

export function ivrBranchHandle(digit: string): string {
  const trimmed = digit.trim()
  if (trimmed === '*') return 'digit_star'
  if (trimmed === '#') return 'digit_hash'
  if (/^[0-9]$/.test(trimmed)) return `digit_${trimmed}`
  return `digit_${trimmed.replace(/[^a-zA-Z0-9_-]/g, '') || 'x'}`
}

export function getNodeOutputPorts(node: CallFlowNode, t: TranslateFn): FlowPort[] {
  switch (node.type) {
    case 'START':
    case 'ANNOUNCEMENT':
      return [{ id: 'next', label: t('flow.ports.next'), tone: 'emerald' }]
    case 'TIME_CONDITION':
      return [
        { id: 'open', label: t('flow.ports.open'), tone: 'emerald' },
        { id: 'closed', label: t('flow.ports.closed'), tone: 'amber' },
      ]
    case 'AVAILABILITY_CHECK':
      return [
        { id: 'available', label: t('flow.ports.available'), tone: 'emerald' },
        { id: 'offline', label: t('flow.ports.offline'), tone: 'amber' },
      ]
    case 'RING_GROUP':
      if (node.config.splitOfflineBranch) {
        return [
          { id: 'offline', label: t('flow.ports.offline'), tone: 'amber' },
          { id: 'noanswer', label: t('flow.ports.noanswer'), tone: 'rose' },
        ]
      }
      return [{ id: 'unavailable', label: t('flow.ports.unavailable'), tone: 'amber' }]
    case 'IVR_MENU': {
      const branches = Array.isArray(node.config.ivrBranches) ? node.config.ivrBranches : []
      const ports: FlowPort[] = branches.map((b) => {
        const trimmedLabel = (b.label ?? '').trim()
        return {
          id: ivrBranchHandle(b.digit),
          label: trimmedLabel ? `${b.digit} · ${trimmedLabel}` : b.digit,
          tone: 'emerald',
        }
      })
      ports.push(
        { id: 'invalid', label: t('flow.ports.invalid'), tone: 'amber' },
        { id: 'timeout', label: t('flow.ports.timeout'), tone: 'rose' },
      )
      return ports
    }
    case 'EXTENSION':
      return [{ id: 'unavailable', label: t('flow.ports.unavailable'), tone: 'amber' }]
    case 'QUEUE':
      return [{ id: 'failover', label: t('flow.ports.failover'), tone: 'amber' }]
    case 'VOICEMAIL':
    case 'CONFERENCE':
    case 'EXTERNAL':
    case 'END':
      return []
  }
}

export function defaultNodeConfig(type: CallFlowNodeType): CallFlowNodeConfig {
  switch (type) {
    case 'START':
      return {}
    case 'TIME_CONDITION':
      return { timeGroupId: null, useHolidays: true, manualOverride: 'AUTO' }
    case 'AVAILABILITY_CHECK':
      return { ringGroupId: null, memberExtensionIds: [] }
    case 'IVR_MENU':
      return {
        greetingAudioId: null,
        invalidAudioId: null,
        timeoutAudioId: null,
        timeoutSeconds: 10,
        maxRetries: 3,
        directDialExtensions: false,
        ivrBranches: [
          { digit: '1', label: '' },
          { digit: '2', label: '' },
        ],
      }
    case 'RING_GROUP':
      return {
        ringGroupId: null,
        memberExtensionIds: [],
        strategy: 'RING_ALL',
        ringTimeout: 30,
        cidPrefix: '',
        ringMusicMode: 'RINGBACK',
        mohClass: 'default',
        connectingAudioId: null,
        unavailableAudioId: null,
        splitOfflineBranch: false,
      }
    case 'EXTENSION':
      return {
        extensionId: null,
        ringTimeout: 30,
        ringMusicMode: 'RINGBACK',
        mohClass: 'default',
      }
    case 'QUEUE':
      return { queueId: null }
    case 'ANNOUNCEMENT':
      return { audioId: null }
    case 'VOICEMAIL':
      return { extensionId: null, voicemailGreeting: 'SKIP' }
    case 'CONFERENCE':
      return { conferenceId: null }
    case 'EXTERNAL':
      return { externalNumber: '' }
    case 'END':
      return { endAction: 'HANGUP' }
  }
}

export function createDefaultNode(
  type: CallFlowNodeType,
  position: CallFlowPosition,
  t: TranslateFn,
  existingIds?: Set<string>,
): CallFlowNode {
  return {
    id: generateNodeId(type, existingIds),
    type,
    label: t(`flow.nodeTypes.${type}`),
    position: { x: Math.round(position.x), y: Math.round(position.y) },
    config: defaultNodeConfig(type),
  }
}

export function createFlowEdge(source: string, sourceHandle: string, target: string): CallFlowEdge {
  return {
    id: `e_${source}_${sourceHandle}_${target}`,
    source,
    sourceHandle,
    target,
  }
}

function cloneNode(node: CallFlowNode): CallFlowNode {
  return {
    id: node.id,
    type: node.type,
    label: node.label,
    position: { x: node.position.x, y: node.position.y },
    config: {
      ...node.config,
      memberExtensionIds: node.config.memberExtensionIds ? [...node.config.memberExtensionIds] : undefined,
      ivrBranches: node.config.ivrBranches
        ? node.config.ivrBranches.map((b) => ({ digit: b.digit, label: b.label }))
        : undefined,
    },
  }
}

export function autoLayoutFlow(flow: CallFlowDefinition): CallFlowDefinition {
  const X_STEP = 290
  const Y_STEP = 190
  const START_Y = 48
  const CENTER_X = 480

  const nodeMap = new Map<string, CallFlowNode>()
  for (const node of flow.nodes) {
    nodeMap.set(node.id, node)
  }

  const startNode = flow.nodes.find((n) => n.type === 'START') ?? flow.nodes[0]
  if (!startNode) {
    return { version: 1, nodes: [], edges: flow.edges.map((e) => ({ ...e })) }
  }

  const outgoing = new Map<string, CallFlowEdge[]>()
  for (const edge of flow.edges) {
    if (!nodeMap.has(edge.source) || !nodeMap.has(edge.target)) continue
    const list = outgoing.get(edge.source) ?? []
    list.push(edge)
    outgoing.set(edge.source, list)
  }

  // BFS reachable order with topological relaxation capped to avoid cycles
  const ranks = new Map<string, number>()
  const firstOrder = new Map<string, number>()
  let orderCounter = 0

  ranks.set(startNode.id, 0)
  firstOrder.set(startNode.id, orderCounter++)

  const queue: string[] = [startNode.id]
  const visitCount = new Map<string, number>([[startNode.id, 1]])
  const maxVisits = Math.max(1, flow.nodes.length)

  while (queue.length > 0) {
    const currentId = queue.shift()!
    const currentRank = ranks.get(currentId) ?? 0
    const edges = outgoing.get(currentId) ?? []
    for (const edge of edges) {
      const targetId = edge.target
      if (!firstOrder.has(targetId)) {
        firstOrder.set(targetId, orderCounter++)
      }
      const nextRank = currentRank + 1
      const prevRank = ranks.get(targetId)
      const count = visitCount.get(targetId) ?? 0
      if (prevRank === undefined || (nextRank > prevRank && count < maxVisits)) {
        ranks.set(targetId, nextRank)
        visitCount.set(targetId, count + 1)
        queue.push(targetId)
      }
    }
  }

  let maxRank = 0
  for (const r of ranks.values()) {
    if (r > maxRank) maxRank = r
  }

  // Place disconnected nodes cleanly below the connected graph
  const disconnected: CallFlowNode[] = []
  for (const node of flow.nodes) {
    if (!ranks.has(node.id)) {
      disconnected.push(node)
    }
  }
  if (disconnected.length > 0) {
    const disconnectedRank = maxRank + 1
    disconnected.forEach((node, idx) => {
      ranks.set(node.id, disconnectedRank)
      firstOrder.set(node.id, orderCounter + idx)
    })
  }

  const layers = new Map<number, CallFlowNode[]>()
  for (const node of flow.nodes) {
    const r = ranks.get(node.id) ?? 0
    const bucket = layers.get(r) ?? []
    bucket.push(node)
    layers.set(r, bucket)
  }

  const positionedNodes = new Map<string, CallFlowPosition>()
  for (const [rank, nodes] of layers.entries()) {
    nodes.sort((a, b) => (firstOrder.get(a.id) ?? 0) - (firstOrder.get(b.id) ?? 0))
    const totalWidth = (nodes.length - 1) * X_STEP
    const startX = CENTER_X - totalWidth / 2
    nodes.forEach((node, idx) => {
      positionedNodes.set(node.id, {
        x: Math.round(startX + idx * X_STEP),
        y: Math.round(START_Y + rank * Y_STEP),
      })
    })
  }

  return {
    version: 1,
    nodes: flow.nodes.map((node) => {
      const cloned = cloneNode(node)
      const pos = positionedNodes.get(node.id)
      if (pos) {
        cloned.position = pos
      }
      return cloned
    }),
    edges: flow.edges.map((e) => ({ ...e })),
  }
}

export function createTemplateFlow(
  templateId: FlowTemplateId,
  refs: CallFlowRefs,
  t: TranslateFn,
): CallFlowDefinition {
  const startNode: CallFlowNode = {
    id: 'start',
    type: 'START',
    label: t('flow.nodeTypes.START'),
    position: { x: 0, y: 0 },
    config: {},
  }

  if (templateId === 'blank') {
    return autoLayoutFlow({ version: 1, nodes: [startNode], edges: [] })
  }

  const firstVmExt =
    refs.extensions.find((e) => e.voicemailEnabled) ?? refs.extensions[0] ?? null
  const firstRg = refs.ringGroups[0] ?? null
  const firstExtIds = refs.extensions.slice(0, 2).map((e) => e.id)

  if (templateId === 'ringgroup_voicemail') {
    const rgNode: CallFlowNode = {
      id: 'rg_main',
      type: 'RING_GROUP',
      label: firstRg ? firstRg.name : t('flow.nodeTypes.RING_GROUP'),
      position: { x: 0, y: 0 },
      config: {
        ringGroupId: firstRg ? firstRg.id : null,
        memberExtensionIds: firstRg ? [] : firstExtIds,
        strategy: firstRg?.strategy ?? 'RING_ALL',
        ringTimeout: firstRg?.ringTimeout ?? 30,
        cidPrefix: firstRg?.cidPrefix ?? '',
        ringMusicMode: firstRg?.ringMusicMode ?? 'RINGBACK',
        mohClass: firstRg?.mohClass ?? 'default',
        connectingAudioId: firstRg?.connectingAudioId ?? null,
        unavailableAudioId: firstRg?.unavailableAudioId ?? null,
        splitOfflineBranch: false,
      },
    }
    const vmNode: CallFlowNode = {
      id: 'vm_main',
      type: 'VOICEMAIL',
      label: t('flow.nodeTypes.VOICEMAIL'),
      position: { x: 0, y: 0 },
      config: {
        extensionId: firstVmExt ? firstVmExt.id : null,
        voicemailGreeting: 'SKIP',
      },
    }
    return autoLayoutFlow({
      version: 1,
      nodes: [startNode, rgNode, vmNode],
      edges: [
        createFlowEdge('start', 'next', 'rg_main'),
        createFlowEdge('rg_main', 'unavailable', 'vm_main'),
      ],
    })
  }

  // business_hours_ivr
  const firstTimeGroup = refs.timeGroups[0] ?? null
  const secondExt = refs.extensions[1] ?? refs.extensions[0] ?? null
  const firstAnnouncement = refs.audioFiles.find((a) => a.category === 'ANNOUNCEMENT') ?? null

  const tcNode: CallFlowNode = {
    id: 'tc_hours',
    type: 'TIME_CONDITION',
    label: firstTimeGroup ? firstTimeGroup.name : t('flow.nodeTypes.TIME_CONDITION'),
    position: { x: 0, y: 0 },
    config: {
      timeGroupId: firstTimeGroup ? firstTimeGroup.id : null,
      useHolidays: true,
      manualOverride: 'AUTO',
    },
  }
  const ivrNode: CallFlowNode = {
    id: 'ivr_main',
    type: 'IVR_MENU',
    label: t('flow.nodeTypes.IVR_MENU'),
    position: { x: 0, y: 0 },
    config: {
      greetingAudioId: firstAnnouncement ? firstAnnouncement.id : null,
      invalidAudioId: null,
      timeoutAudioId: null,
      timeoutSeconds: 10,
      maxRetries: 3,
      directDialExtensions: false,
      ivrBranches: [
        { digit: '1', label: 'Team' },
        { digit: '2', label: secondExt ? secondExt.name : 'Direct' },
      ],
    },
  }
  const annClosed: CallFlowNode = {
    id: 'ann_closed',
    type: 'ANNOUNCEMENT',
    label: t('flow.ports.closed'),
    position: { x: 0, y: 0 },
    config: {
      audioId: null,
    },
  }
  const rgNode: CallFlowNode = {
    id: 'rg_team',
    type: 'RING_GROUP',
    label: firstRg ? firstRg.name : t('flow.nodeTypes.RING_GROUP'),
    position: { x: 0, y: 0 },
    config: {
      ringGroupId: firstRg ? firstRg.id : null,
      memberExtensionIds: firstRg ? [] : firstExtIds,
      strategy: firstRg?.strategy ?? 'RING_ALL',
      ringTimeout: firstRg?.ringTimeout ?? 30,
      cidPrefix: firstRg?.cidPrefix ?? '',
      ringMusicMode: firstRg?.ringMusicMode ?? 'RINGBACK',
      mohClass: firstRg?.mohClass ?? 'default',
      connectingAudioId: firstRg?.connectingAudioId ?? null,
      unavailableAudioId: firstRg?.unavailableAudioId ?? null,
      splitOfflineBranch: false,
    },
  }
  const extNode: CallFlowNode = {
    id: 'ext_direct',
    type: 'EXTENSION',
    label: secondExt ? secondExt.name : t('flow.nodeTypes.EXTENSION'),
    position: { x: 0, y: 0 },
    config: {
      extensionId: secondExt ? secondExt.id : null,
      ringTimeout: 30,
      ringMusicMode: 'RINGBACK',
      mohClass: 'default',
    },
  }
  const endNode: CallFlowNode = {
    id: 'end_invalid',
    type: 'END',
    label: t('flow.nodeTypes.END'),
    position: { x: 0, y: 0 },
    config: { endAction: 'HANGUP' },
  }
  const vmNode: CallFlowNode = {
    id: 'vm_after',
    type: 'VOICEMAIL',
    label: t('flow.nodeTypes.VOICEMAIL'),
    position: { x: 0, y: 0 },
    config: {
      extensionId: firstVmExt ? firstVmExt.id : null,
      voicemailGreeting: 'SKIP',
    },
  }

  return autoLayoutFlow({
    version: 1,
    nodes: [startNode, tcNode, ivrNode, annClosed, rgNode, extNode, endNode, vmNode],
    edges: [
      createFlowEdge('start', 'next', 'tc_hours'),
      createFlowEdge('tc_hours', 'open', 'ivr_main'),
      createFlowEdge('tc_hours', 'closed', 'ann_closed'),
      createFlowEdge('ann_closed', 'next', 'vm_after'),
      createFlowEdge('ivr_main', 'digit_1', 'rg_team'),
      createFlowEdge('ivr_main', 'digit_2', 'ext_direct'),
      createFlowEdge('ivr_main', 'invalid', 'end_invalid'),
      createFlowEdge('ivr_main', 'timeout', 'vm_after'),
      createFlowEdge('rg_team', 'unavailable', 'vm_after'),
      createFlowEdge('ext_direct', 'unavailable', 'vm_after'),
    ],
  })
}

export function hydrateFlowFromInboundRoute(
  route: InboundRoute,
  refs: CallFlowRefs,
  t: TranslateFn,
): CallFlowDefinition {
  if (route.flow && Array.isArray(route.flow.nodes) && route.flow.nodes.length > 0) {
    const nodes = route.flow.nodes.map(cloneNode)
    const edges = (route.flow.edges ?? []).map((e) => ({ ...e }))
    if (!nodes.some((n) => n.type === 'START')) {
      const startNode: CallFlowNode = {
        id: generateNodeId('START', new Set(nodes.map((n) => n.id))),
        type: 'START',
        label: t('flow.nodeTypes.START'),
        position: { x: 480, y: 48 },
        config: {},
      }
      nodes.unshift(startNode)
    }
    return {
      version: 1,
      nodes,
      edges,
    }
  }

  const startNode: CallFlowNode = {
    id: 'start',
    type: 'START',
    label: t('flow.nodeTypes.START'),
    position: { x: 0, y: 0 },
    config: {},
  }

  const dest = route.destination
  let targetNode: CallFlowNode

  switch (dest.type) {
    case 'EXTENSION': {
      const ext = refs.extensions.find((e) => e.id === dest.id)
      targetNode = {
        id: 'ext_1',
        type: 'EXTENSION',
        label: ext ? `${ext.number} — ${ext.name}` : t('flow.nodeTypes.EXTENSION'),
        position: { x: 0, y: 0 },
        config: {
          extensionId: dest.id ?? null,
          ringTimeout: ext?.ringTimeout ?? 30,
          ringMusicMode: 'RINGBACK',
          mohClass: 'default',
        },
      }
      break
    }
    case 'RING_GROUP': {
      const rg = refs.ringGroups.find((r) => r.id === dest.id)
      targetNode = {
        id: 'rg_1',
        type: 'RING_GROUP',
        label: rg ? `${rg.number} — ${rg.name}` : t('flow.nodeTypes.RING_GROUP'),
        position: { x: 0, y: 0 },
        config: {
          ringGroupId: dest.id ?? null,
          memberExtensionIds: [],
          strategy: rg?.strategy ?? 'RING_ALL',
          ringTimeout: rg?.ringTimeout ?? 30,
          cidPrefix: rg?.cidPrefix ?? '',
          ringMusicMode: rg?.ringMusicMode ?? 'RINGBACK',
          mohClass: rg?.mohClass ?? 'default',
          connectingAudioId: rg?.connectingAudioId ?? null,
          unavailableAudioId: rg?.unavailableAudioId ?? null,
          splitOfflineBranch: false,
        },
      }
      break
    }
    case 'IVR': {
      const ivr = refs.ivrs.find((i) => i.id === dest.id)
      const ivrBranches: CallFlowIvrBranch[] = (ivr?.options ?? []).map((opt) => ({
        digit: opt.digit,
        label: '',
      }))
      targetNode = {
        id: 'ivr_1',
        type: 'IVR_MENU',
        label: ivr ? ivr.name : t('flow.nodeTypes.IVR_MENU'),
        position: { x: 0, y: 0 },
        config: {
          greetingAudioId: ivr?.greetingAudioId ?? null,
          invalidAudioId: ivr?.invalidAudioId ?? null,
          timeoutAudioId: ivr?.timeoutAudioId ?? null,
          timeoutSeconds: ivr?.timeoutSeconds ?? 10,
          maxRetries: ivr?.maxRetries ?? 3,
          directDialExtensions: ivr?.directDialExtensions ?? false,
          ivrBranches,
        },
      }
      break
    }
    case 'QUEUE': {
      const q = refs.queues.find((item) => item.id === dest.id)
      targetNode = {
        id: 'q_1',
        type: 'QUEUE',
        label: q ? `${q.number} — ${q.name}` : t('flow.nodeTypes.QUEUE'),
        position: { x: 0, y: 0 },
        config: { queueId: dest.id ?? null },
      }
      break
    }
    case 'VOICEMAIL': {
      const ext = refs.extensions.find((e) => e.id === dest.id)
      targetNode = {
        id: 'vm_1',
        type: 'VOICEMAIL',
        label: ext ? `${t('flow.nodeTypes.VOICEMAIL')} ${ext.number}` : t('flow.nodeTypes.VOICEMAIL'),
        position: { x: 0, y: 0 },
        config: { extensionId: dest.id ?? null, voicemailGreeting: 'UNAVAILABLE' },
      }
      break
    }
    case 'CONFERENCE': {
      const conf = refs.conferences.find((c) => c.id === dest.id)
      targetNode = {
        id: 'conf_1',
        type: 'CONFERENCE',
        label: conf ? `${conf.number} — ${conf.name}` : t('flow.nodeTypes.CONFERENCE'),
        position: { x: 0, y: 0 },
        config: { conferenceId: dest.id ?? null },
      }
      break
    }
    case 'TIME_CONDITION': {
      const tc = refs.timeConditions.find((item) => item.id === dest.id)
      targetNode = {
        id: 'tc_1',
        type: 'TIME_CONDITION',
        label: tc ? tc.name : t('flow.nodeTypes.TIME_CONDITION'),
        position: { x: 0, y: 0 },
        config: {
          timeGroupId: tc?.timeGroupId ?? null,
          useHolidays: tc?.useHolidays ?? true,
          manualOverride: tc?.manualOverride ?? 'AUTO',
        },
      }
      break
    }
    case 'ANNOUNCEMENT': {
      const audio = refs.audioFiles.find((a) => a.id === dest.id)
      targetNode = {
        id: 'ann_1',
        type: 'ANNOUNCEMENT',
        label: audio ? audio.name : t('flow.nodeTypes.ANNOUNCEMENT'),
        position: { x: 0, y: 0 },
        config: { audioId: dest.id ?? null },
      }
      break
    }
    case 'EXTERNAL':
      targetNode = {
        id: 'out_1',
        type: 'EXTERNAL',
        label: dest.value?.trim() || t('flow.nodeTypes.EXTERNAL'),
        position: { x: 0, y: 0 },
        config: { externalNumber: dest.value?.trim() ?? '' },
      }
      break
    case 'BUSY':
      targetNode = {
        id: 'end_1',
        type: 'END',
        label: t('flow.summary.busy'),
        position: { x: 0, y: 0 },
        config: { endAction: 'BUSY' },
      }
      break
    case 'HANGUP':
    default:
      targetNode = {
        id: 'end_1',
        type: 'END',
        label: t('flow.summary.hangup'),
        position: { x: 0, y: 0 },
        config: { endAction: 'HANGUP' },
      }
      break
  }

  return autoLayoutFlow({
    version: 1,
    nodes: [startNode, targetNode],
    edges: [createFlowEdge('start', 'next', targetNode.id)],
  })
}

export function resolveNodeSummary(node: CallFlowNode, refs: CallFlowRefs, t: TranslateFn): string {
  const audioById = (id: number | null | undefined) =>
    id != null ? refs.audioFiles.find((a) => a.id === id) : undefined
  const extById = (id: number | null | undefined) =>
    id != null ? refs.extensions.find((e) => e.id === id) : undefined

  switch (node.type) {
    case 'START':
      return t('flow.nodeTypes.START')
    case 'TIME_CONDITION': {
      const tg = refs.timeGroups.find((g) => g.id === node.config.timeGroupId)
      if (!tg) return t('flow.summary.noTimeGroup')
      const mode = node.config.manualOverride ?? 'AUTO'
      if (mode === 'FORCE_OPEN') return `${tg.name} · ${t('status.forceOpen')}`
      if (mode === 'FORCE_CLOSED') return `${tg.name} · ${t('status.forceClosed')}`
      return tg.name
    }
    case 'AVAILABILITY_CHECK': {
      if (node.config.ringGroupId != null) {
        const rg = refs.ringGroups.find((r) => r.id === node.config.ringGroupId)
        return rg ? `${rg.number} — ${rg.name}` : t('flow.summary.unconfigured')
      }
      const ids = node.config.memberExtensionIds ?? []
      if (!ids.length) return t('flow.summary.noMembers')
      return ids
        .map((id) => extById(id)?.number ?? `#${id}`)
        .slice(0, 4)
        .join(', ') + (ids.length > 4 ? ` +${ids.length - 4}` : '')
    }
    case 'IVR_MENU': {
      const greeting = audioById(node.config.greetingAudioId)
      const count = node.config.ivrBranches?.length ?? 0
      const parts: string[] = []
      if (greeting) parts.push(greeting.name)
      else parts.push(t('flow.summary.noAudio'))
      parts.push(t('flow.summary.branches', count))
      return parts.join(' · ')
    }
    case 'RING_GROUP': {
      const parts: string[] = []
      if (node.config.ringGroupId != null) {
        const rg = refs.ringGroups.find((r) => r.id === node.config.ringGroupId)
        parts.push(rg ? `${rg.number} — ${rg.name}` : t('flow.summary.unconfigured'))
      } else {
        const ids = node.config.memberExtensionIds ?? []
        if (!ids.length) parts.push(t('flow.summary.noMembers'))
        else {
          const preview = ids
            .map((id) => extById(id)?.number ?? `#${id}`)
            .slice(0, 3)
            .join(', ')
          parts.push(ids.length > 3 ? `${preview} +${ids.length - 3}` : preview)
        }
        parts.push(`${node.config.ringTimeout ?? 30}${t('common.secondsShort')}`)
      }
      if (node.config.ringMusicMode === 'MOH') {
        parts.push(t('flow.summary.moh'))
      }
      const audioCount =
        (node.config.connectingAudioId != null ? 1 : 0) +
        (node.config.unavailableAudioId != null ? 1 : 0)
      if (audioCount > 0) {
        parts.push(t('flow.summary.audioCount', audioCount))
      }
      return parts.join(' · ')
    }
    case 'EXTENSION': {
      const ext = extById(node.config.extensionId)
      if (!ext) return t('flow.summary.unconfigured')
      const parts = [`${ext.number} — ${ext.name}`, `${node.config.ringTimeout ?? 30}${t('common.secondsShort')}`]
      if (node.config.ringMusicMode === 'MOH') parts.push(t('flow.summary.moh'))
      return parts.join(' · ')
    }
    case 'QUEUE': {
      const q = refs.queues.find((item) => item.id === node.config.queueId)
      return q ? `${q.number} — ${q.name}` : t('flow.summary.unconfigured')
    }
    case 'ANNOUNCEMENT': {
      const audio = audioById(node.config.audioId)
      return audio ? audio.name : t('flow.summary.noAudio')
    }
    case 'VOICEMAIL': {
      const ext = extById(node.config.extensionId)
      if (!ext) return t('flow.summary.unconfigured')
      const greetingKey =
        node.config.voicemailGreeting === 'UNAVAILABLE'
          ? 'flow.summary.voicemailUnavailable'
          : node.config.voicemailGreeting === 'BUSY'
            ? 'flow.summary.voicemailBusy'
            : 'flow.summary.voicemailSkip'
      return `${ext.number} — ${ext.name} · ${t(greetingKey)}`
    }
    case 'CONFERENCE': {
      const conf = refs.conferences.find((c) => c.id === node.config.conferenceId)
      return conf ? `${conf.number} — ${conf.name}` : t('flow.summary.unconfigured')
    }
    case 'EXTERNAL':
      return node.config.externalNumber?.trim() || t('flow.summary.unconfigured')
    case 'END':
      return node.config.endAction === 'BUSY' ? t('flow.summary.busy') : t('flow.summary.hangup')
  }
}

export function validateFlowClient(
  flow: CallFlowDefinition,
  refs: CallFlowRefs,
  t: TranslateFn,
): FlowValidationIssue[] {
  const issues: FlowValidationIssue[] = []
  const nodeMap = new Map<string, CallFlowNode>()
  for (const node of flow.nodes) {
    nodeMap.set(node.id, node)
  }

  const startNode = flow.nodes.find((n) => n.type === 'START')
  if (!startNode) {
    issues.push({ severity: 'error', message: t('flow.validation.missingStart') })
  }

  const audioIds = new Set(refs.audioFiles.map((a) => a.id))
  const extMap = new Map(refs.extensions.map((e) => [e.id, e]))
  const rgIds = new Set(refs.ringGroups.map((r) => r.id))
  const queueIds = new Set(refs.queues.map((q) => q.id))
  const confIds = new Set(refs.conferences.map((c) => c.id))
  const timeGroupIds = new Set(refs.timeGroups.map((g) => g.id))

  // Index outgoing edges by source -> handle set
  const outgoingByNode = new Map<string, CallFlowEdge[]>()
  const edgeHandlesByNode = new Map<string, Set<string>>()
  for (const edge of flow.edges) {
    if (!nodeMap.has(edge.source) || !nodeMap.has(edge.target)) continue
    const list = outgoingByNode.get(edge.source) ?? []
    list.push(edge)
    outgoingByNode.set(edge.source, list)
    const set = edgeHandlesByNode.get(edge.source) ?? new Set<string>()
    set.add(edge.sourceHandle)
    edgeHandlesByNode.set(edge.source, set)
  }

  for (const node of flow.nodes) {
    const cfg = node.config
    switch (node.type) {
      case 'ANNOUNCEMENT':
        if (cfg.audioId == null || !audioIds.has(cfg.audioId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingAudio'),
          })
        }
        break
      case 'RING_GROUP':
        if (cfg.ringGroupId != null) {
          if (!rgIds.has(cfg.ringGroupId)) {
            issues.push({
              severity: 'error',
              nodeId: node.id,
              message: t('flow.validation.missingRingGroup'),
            })
          }
        } else if (!cfg.memberExtensionIds || cfg.memberExtensionIds.length === 0) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingMembers'),
          })
        } else if (cfg.memberExtensionIds.some((id) => !extMap.has(id))) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingExtension'),
          })
        }
        if (cfg.connectingAudioId != null && !audioIds.has(cfg.connectingAudioId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.invalidAudioRef'),
          })
        }
        if (cfg.unavailableAudioId != null && !audioIds.has(cfg.unavailableAudioId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.invalidAudioRef'),
          })
        }
        break
      case 'AVAILABILITY_CHECK':
        if (cfg.ringGroupId != null) {
          if (!rgIds.has(cfg.ringGroupId)) {
            issues.push({
              severity: 'error',
              nodeId: node.id,
              message: t('flow.validation.missingRingGroup'),
            })
          }
        } else if (!cfg.memberExtensionIds || cfg.memberExtensionIds.length === 0) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingMembers'),
          })
        } else if (cfg.memberExtensionIds.some((id) => !extMap.has(id))) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingExtension'),
          })
        }
        break
      case 'EXTENSION':
        if (cfg.extensionId == null || !extMap.has(cfg.extensionId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingExtension'),
          })
        }
        break
      case 'QUEUE':
        if (cfg.queueId == null || !queueIds.has(cfg.queueId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingQueue'),
          })
        }
        break
      case 'CONFERENCE':
        if (cfg.conferenceId == null || !confIds.has(cfg.conferenceId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingConference'),
          })
        }
        break
      case 'VOICEMAIL': {
        if (cfg.extensionId == null || !extMap.has(cfg.extensionId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingExtension'),
          })
        } else if (!extMap.get(cfg.extensionId)!.voicemailEnabled) {
          issues.push({
            severity: 'warning',
            nodeId: node.id,
            message: t('flow.validation.voicemailDisabled'),
          })
        }
        break
      }
      case 'EXTERNAL': {
        const val = (cfg.externalNumber ?? '').trim()
        if (!val || !EXTERNAL_NUMBER_PATTERN.test(val)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.invalidExternal'),
          })
        }
        break
      }
      case 'TIME_CONDITION':
        if (cfg.timeGroupId == null || !timeGroupIds.has(cfg.timeGroupId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.missingTimeGroup'),
          })
        }
        break
      case 'IVR_MENU': {
        if (cfg.greetingAudioId != null && !audioIds.has(cfg.greetingAudioId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.invalidAudioRef'),
          })
        } else if (cfg.greetingAudioId == null) {
          issues.push({
            severity: 'warning',
            nodeId: node.id,
            message: t('flow.validation.missingIvrGreeting'),
          })
        }
        if (cfg.invalidAudioId != null && !audioIds.has(cfg.invalidAudioId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.invalidAudioRef'),
          })
        }
        if (cfg.timeoutAudioId != null && !audioIds.has(cfg.timeoutAudioId)) {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.invalidAudioRef'),
          })
        }
        const seenDigits = new Set<string>()
        for (const branch of cfg.ivrBranches ?? []) {
          const digit = (branch.digit ?? '').trim()
          if (!digit) continue
          if (seenDigits.has(digit)) {
            issues.push({
              severity: 'error',
              nodeId: node.id,
              message: t('flow.validation.duplicateIvrDigit', { digit }),
            })
          }
          seenDigits.add(digit)
        }
        break
      }
      case 'START':
      case 'END':
        break
    }

    // Check unconnected output ports
    const connectedHandles = edgeHandlesByNode.get(node.id) ?? new Set<string>()
    for (const port of getNodeOutputPorts(node, t)) {
      if (!connectedHandles.has(port.id)) {
        if (node.type === 'START') {
          issues.push({
            severity: 'error',
            nodeId: node.id,
            message: t('flow.validation.startUnconnected'),
          })
        } else {
          issues.push({
            severity: 'warning',
            nodeId: node.id,
            message: t('flow.validation.unconnectedPort', { port: port.label }),
          })
        }
      }
    }
  }

  // Detect unguarded instantaneous cycles (cycles consisting only of non-interactive pass-through nodes)
  const color = new Map<string, 0 | 1 | 2>() // 0 unvisited, 1 visiting, 2 done
  const reportedCycleNodes = new Set<string>()

  function dfs(nodeId: string, stack: string[]): void {
    const node = nodeMap.get(nodeId)
    if (!node || !INSTANT_OR_LOOP_ONLY_TYPES.has(node.type)) {
      color.set(nodeId, 2)
      return
    }
    color.set(nodeId, 1)
    stack.push(nodeId)
    for (const edge of outgoingByNode.get(nodeId) ?? []) {
      const targetNode = nodeMap.get(edge.target)
      if (!targetNode || !INSTANT_OR_LOOP_ONLY_TYPES.has(targetNode.type)) continue
      const targetState = color.get(edge.target) ?? 0
      if (targetState === 1) {
        const cycleStartIdx = stack.indexOf(edge.target)
        const cycleNodes = cycleStartIdx >= 0 ? stack.slice(cycleStartIdx) : [edge.target]
        const key = [...cycleNodes].sort().join(',')
        if (!reportedCycleNodes.has(key)) {
          reportedCycleNodes.add(key)
          issues.push({
            severity: 'error',
            nodeId: edge.target,
            message: t('flow.validation.unguardedCycle'),
          })
        }
      } else if (targetState === 0) {
        dfs(edge.target, stack)
      }
    }
    stack.pop()
    color.set(nodeId, 2)
  }

  for (const node of flow.nodes) {
    if ((color.get(node.id) ?? 0) === 0 && INSTANT_OR_LOOP_ONLY_TYPES.has(node.type)) {
      dfs(node.id, [])
    }
  }

  return issues
}
