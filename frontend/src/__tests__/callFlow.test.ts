import { describe, expect, it } from 'vitest'
import {
  NODE_ID_PATTERN,
  autoLayoutFlow,
  createDefaultNode,
  createFlowEdge,
  createTemplateFlow,
  getNodeOutputPorts,
  hydrateFlowFromInboundRoute,
  ivrBranchHandle,
  validateFlowClient,
  type CallFlowRefs,
} from '@/utils/callFlow'
import type { CallFlowDefinition, CallFlowNode, InboundRoute } from '@/types/pbx'

function t(key: string, params?: Record<string, string | number> | number): string {
  if (typeof params === 'number') return `${key}:${params}`
  if (params) return `${key}(${JSON.stringify(params)})`
  return key
}

function makeRefs(overrides: Partial<CallFlowRefs> = {}): CallFlowRefs {
  return {
    extensions: [
      {
        id: 1,
        number: '100',
        name: 'Alice',
        callerIdName: 'Alice',
        callerIdNumber: '100',
        endpointType: 'BOTH',
        codecs: 'opus,alaw',
        ringTimeout: 30,
        voicemailEnabled: true,
        voicemailEmail: 'alice@example.com',
        voicemailAttach: true,
        dndEnabled: false,
        pickupGroup: '',
        callGroup: '',
        enabled: true,
        notes: '',
        onlineStatus: 'online',
        sipOnline: true,
        webrtcOnline: false,
      },
      {
        id: 2,
        number: '101',
        name: 'Bob',
        callerIdName: 'Bob',
        callerIdNumber: '101',
        endpointType: 'SIP',
        codecs: 'alaw',
        ringTimeout: 30,
        voicemailEnabled: false,
        voicemailEmail: '',
        voicemailAttach: false,
        dndEnabled: false,
        pickupGroup: '',
        callGroup: '',
        enabled: true,
        notes: '',
        onlineStatus: 'offline',
        sipOnline: false,
        webrtcOnline: false,
      },
    ],
    ringGroups: [
      {
        id: 10,
        number: '600',
        name: 'Support',
        strategy: 'RING_ALL',
        memberExtensionIds: [1, 2],
        ringTimeout: 25,
        cidPrefix: 'SUP:',
        ringMusicMode: 'MOH',
        mohClass: 'default',
        connectingAudioId: 100,
        unavailableAudioId: null,
        voicemailSkipGreeting: true,
        failoverDest: { type: 'HANGUP', id: null, value: null },
        enabled: true,
      },
    ],
    ivrs: [],
    queues: [
      {
        id: 20,
        number: '700',
        name: 'Sales',
        strategy: 'ringall',
        mohClass: 'default',
        memberTimeout: 20,
        wrapupTime: 5,
        maxWaitSeconds: 120,
        announceFrequency: 30,
        announcePosition: true,
        joinEmpty: true,
        leaveWhenEmpty: false,
        failoverDest: { type: 'HANGUP', id: null, value: null },
        members: [],
        enabled: true,
      },
    ],
    conferences: [],
    timeConditions: [],
    timeGroups: [
      {
        id: 30,
        name: 'Office Hours',
        rules: [{ startTime: '09:00', endTime: '17:00', daysOfWeek: 'mon-fri' }],
      },
    ],
    audioFiles: [
      {
        id: 100,
        name: 'Welcome.wav',
        category: 'ANNOUNCEMENT',
        mohClass: '',
        storageKey: 'welcome.wav',
        originalFilename: 'welcome.wav',
        durationSeconds: 6,
        sizeBytes: 12000,
        createdAt: '2026-01-01T00:00:00Z',
      },
    ],
    mohClasses: [{ id: 1, name: 'default', mode: 'files' }],
    trunks: [],
    ...overrides,
  }
}

describe('callFlow utilities', () => {
  it('maps IVR digits including *, # and numbers to exact handles', () => {
    expect(ivrBranchHandle('0')).toBe('digit_0')
    expect(ivrBranchHandle('5')).toBe('digit_5')
    expect(ivrBranchHandle('*')).toBe('digit_star')
    expect(ivrBranchHandle('#')).toBe('digit_hash')

    const ivrNode: CallFlowNode = {
      id: 'ivr_1',
      type: 'IVR_MENU',
      label: 'Main IVR',
      position: { x: 0, y: 0 },
      config: {
        ivrBranches: [
          { digit: '1', label: 'Sales' },
          { digit: '*', label: 'Repeat' },
          { digit: '#', label: 'Confirm' },
        ],
      },
    }
    const ports = getNodeOutputPorts(ivrNode, t)
    expect(ports.map((p) => p.id)).toEqual([
      'digit_1',
      'digit_star',
      'digit_hash',
      'invalid',
      'timeout',
    ])
    expect(ports[0]?.label).toBe('1 · Sales')
  })

  it('returns split vs combined handles for RING_GROUP nodes', () => {
    const combined: CallFlowNode = {
      id: 'rg_1',
      type: 'RING_GROUP',
      label: 'Team',
      position: { x: 0, y: 0 },
      config: { splitOfflineBranch: false },
    }
    expect(getNodeOutputPorts(combined, t).map((p) => p.id)).toEqual(['unavailable'])

    const split: CallFlowNode = {
      ...combined,
      config: { splitOfflineBranch: true },
    }
    expect(getNodeOutputPorts(split, t).map((p) => p.id)).toEqual(['offline', 'noanswer'])
  })

  it('generates safe node IDs matching ^[a-zA-Z0-9_-]{1,32}$', () => {
    const node = createDefaultNode('AVAILABILITY_CHECK', { x: 10.7, y: 20.2 }, t)
    expect(node.id).toMatch(NODE_ID_PATTERN)
    expect(node.position).toEqual({ x: 11, y: 20 })
  })

  it('creates template flows with valid nodes, edges, and references', () => {
    const refs = makeRefs()

    const rgVm = createTemplateFlow('ringgroup_voicemail', refs, t)
    expect(rgVm.version).toBe(1)
    expect(rgVm.nodes.map((n) => n.type)).toEqual(['START', 'RING_GROUP', 'VOICEMAIL'])
    expect(rgVm.edges).toHaveLength(2)
    expect(validateFlowClient(rgVm, refs, t)).toEqual([])

    const business = createTemplateFlow('business_hours_ivr', refs, t)
    expect(business.version).toBe(1)
    expect(business.nodes.some((n) => n.type === 'TIME_CONDITION')).toBe(true)
    expect(business.nodes.some((n) => n.type === 'IVR_MENU')).toBe(true)
    expect(business.edges.some((e) => e.sourceHandle === 'open')).toBe(true)
    expect(business.edges.some((e) => e.sourceHandle === 'closed')).toBe(true)
    expect(business.nodes.every((n) => NODE_ID_PATTERN.test(n.id))).toBe(true)

    const blank = createTemplateFlow('blank', refs, t)
    expect(blank.nodes).toHaveLength(1)
    expect(blank.nodes[0]?.type).toBe('START')
    expect(blank.edges).toEqual([])
  })

  it('hydrates existing flow or converts legacy destination cleanly', () => {
    const refs = makeRefs()

    const legacyRoute: InboundRoute = {
      id: 1,
      name: 'Support Line',
      trunkId: null,
      didPattern: '',
      cidFilter: '',
      cidPrefix: '',
      priority: 10,
      destination: { type: 'RING_GROUP', id: 10, value: null },
      flow: null,
      enabled: true,
    }
    const fromLegacy = hydrateFlowFromInboundRoute(legacyRoute, refs, t)
    expect(fromLegacy.nodes).toHaveLength(2)
    expect(fromLegacy.nodes[0]?.type).toBe('START')
    expect(fromLegacy.nodes[1]?.type).toBe('RING_GROUP')
    expect(fromLegacy.nodes[1]?.config.ringGroupId).toBe(10)
    expect(fromLegacy.nodes[1]?.config.ringMusicMode).toBe('MOH')
    expect(fromLegacy.nodes[1]?.config.connectingAudioId).toBe(100)
    expect(fromLegacy.edges[0]?.sourceHandle).toBe('next')

    const existingFlow = createTemplateFlow('ringgroup_voicemail', refs, t)
    const flowRoute: InboundRoute = {
      ...legacyRoute,
      flow: existingFlow,
    }
    const hydrated = hydrateFlowFromInboundRoute(flowRoute, refs, t)
    expect(hydrated).toEqual(existingFlow)
    expect(hydrated).not.toBe(existingFlow)
  })

  it('performs deterministic top-down layered layout with centered ranks', () => {
    const flow: CallFlowDefinition = {
      version: 1,
      nodes: [
        { id: 'start', type: 'START', label: 'Start', position: { x: 0, y: 0 }, config: {} },
        { id: 'tc', type: 'TIME_CONDITION', label: 'TC', position: { x: 0, y: 0 }, config: {} },
        { id: 'a', type: 'ANNOUNCEMENT', label: 'A', position: { x: 0, y: 0 }, config: {} },
        { id: 'b', type: 'END', label: 'B', position: { x: 0, y: 0 }, config: {} },
        { id: 'orphan', type: 'END', label: 'Orphan', position: { x: 0, y: 0 }, config: {} },
      ],
      edges: [
        createFlowEdge('start', 'next', 'tc'),
        createFlowEdge('tc', 'open', 'a'),
        createFlowEdge('tc', 'closed', 'b'),
      ],
    }

    const laidOut = autoLayoutFlow(flow)
    const pos = new Map(laidOut.nodes.map((n) => [n.id, n.position]))
    expect(pos.get('tc')!.y - pos.get('start')!.y).toBe(190)
    expect(pos.get('a')!.y).toBe(pos.get('b')!.y)
    expect(pos.get('b')!.x - pos.get('a')!.x).toBe(290)
    expect(pos.get('a')!.x + pos.get('b')!.x).toBe(pos.get('tc')!.x * 2)
    expect(pos.get('orphan')!.y).toBeGreaterThan(pos.get('a')!.y)
  })

  it('validates missing audio error, unconnected port warning, voicemail disabled warning, and unguarded cycle error', () => {
    const refs = makeRefs()

    const badFlow: CallFlowDefinition = {
      version: 1,
      nodes: [
        { id: 'start', type: 'START', label: 'Start', position: { x: 0, y: 0 }, config: {} },
        {
          id: 'ann_1',
          type: 'ANNOUNCEMENT',
          label: 'Missing Audio',
          position: { x: 0, y: 0 },
          config: { audioId: null },
        },
        {
          id: 'tc_1',
          type: 'TIME_CONDITION',
          label: 'TC 1',
          position: { x: 0, y: 0 },
          config: { timeGroupId: 30 },
        },
        {
          id: 'tc_2',
          type: 'TIME_CONDITION',
          label: 'TC 2',
          position: { x: 0, y: 0 },
          config: { timeGroupId: 30 },
        },
        {
          id: 'vm_disabled',
          type: 'VOICEMAIL',
          label: 'VM Bob',
          position: { x: 0, y: 0 },
          config: { extensionId: 2, voicemailGreeting: 'SKIP' },
        },
      ],
      edges: [
        createFlowEdge('start', 'next', 'ann_1'),
        createFlowEdge('ann_1', 'next', 'tc_1'),
        createFlowEdge('tc_1', 'open', 'tc_2'),
        createFlowEdge('tc_2', 'open', 'tc_1'),
        createFlowEdge('tc_2', 'closed', 'vm_disabled'),
      ],
    }

    const issues = validateFlowClient(badFlow, refs, t)
    expect(
      issues.some((i) => i.severity === 'error' && i.nodeId === 'ann_1' && i.message === 'flow.validation.missingAudio'),
    ).toBe(true)
    expect(
      issues.some((i) => i.severity === 'error' && i.message === 'flow.validation.unguardedCycle'),
    ).toBe(true)
    expect(
      issues.some(
        (i) => i.severity === 'warning' && i.nodeId === 'tc_1' && i.message.startsWith('flow.validation.unconnectedPort'),
      ),
    ).toBe(true)
    expect(
      issues.some(
        (i) => i.severity === 'warning' && i.nodeId === 'vm_disabled' && i.message === 'flow.validation.voicemailDisabled',
      ),
    ).toBe(true)
  })
})
