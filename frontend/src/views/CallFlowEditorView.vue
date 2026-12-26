<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  VueFlow,
  MarkerType,
  useVueFlow,
  type Connection,
  type Edge,
  type GraphNode,
  type Node as FlowCanvasNode,
} from '@vue-flow/core'
import { Background } from '@vue-flow/background'
import { Controls } from '@vue-flow/controls'
import '@vue-flow/core/dist/style.css'
import '@vue-flow/core/dist/theme-default.css'
import '@vue-flow/controls/dist/style.css'
import {
  ArrowLeft,
  Save,
  LayoutGrid,
  Maximize2,
  ChevronDown,
  AlertCircle,
  AlertTriangle,
  CheckCircle2,
  PanelLeft,
  PanelRight,
  Sparkles,
} from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import FlowNodeCard from '@/components/flow/FlowNodeCard.vue'
import FlowBlockPalette from '@/components/flow/FlowBlockPalette.vue'
import FlowNodeInspector, { type RouteMetaForm } from '@/components/flow/FlowNodeInspector.vue'
import { FLOW_DRAG_MIME, FLOW_PORT_STROKE } from '@/components/flow/flowNodeMeta'
import {
  autoLayoutFlow,
  createDefaultNode,
  createFlowEdge,
  createTemplateFlow,
  getNodeOutputPorts,
  hydrateFlowFromInboundRoute,
  validateFlowClient,
  type CallFlowRefs,
  type FlowTemplateId,
  type FlowValidationIssue,
} from '@/utils/callFlow'
import type {
  CallFlowDefinition,
  CallFlowEdge,
  CallFlowNode,
  CallFlowNodeConfig,
  CallFlowNodeType,
  InboundRouteInput,
} from '@/types/pbx'

interface CanvasNodeData {
  node: CallFlowNode
}

const VALID_NODE_TYPES: ReadonlySet<string> = new Set<CallFlowNodeType>([
  'START',
  'TIME_CONDITION',
  'AVAILABILITY_CHECK',
  'IVR_MENU',
  'RING_GROUP',
  'EXTENSION',
  'QUEUE',
  'ANNOUNCEMENT',
  'VOICEMAIL',
  'CONFERENCE',
  'EXTERNAL',
  'END',
])

const TEMPLATE_OPTIONS: FlowTemplateId[] = [
  'ringgroup_voicemail',
  'business_hours_ivr',
  'blank',
]

const route = useRoute()
const router = useRouter()
const { t } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const {
  fitView,
  screenToFlowCoordinate,
  setCenter,
  updateNodeInternals,
  getNodes,
  getEdges,
  setNodes,
  setEdges,
  addNodes,
  addEdges,
  removeNodes,
  removeEdges,
  updateNodeData,
} = useVueFlow('simplepbx-flow-editor')

const loading = ref(true)
const saving = ref(false)
const routeId = ref<number | null>(null)
const selectedNodeId = ref<string | null>(null)

const templatesOpen = ref(false)
const validationOpen = ref(false)
const showPaletteMobile = ref(false)
const showInspectorMobile = ref(false)

const templatesRef = ref<HTMLElement | null>(null)
const validationRef = ref<HTMLElement | null>(null)
const canvasWrapperRef = ref<HTMLElement | null>(null)

const routeMeta = reactive<RouteMetaForm>({
  name: '',
  priority: 10,
  trunkId: null,
  didPattern: '',
  cidFilter: '',
  cidPrefix: '',
  enabled: true,
})

const refsData = computed<CallFlowRefs>(() => ({
  extensions: pbx.extensions,
  ringGroups: pbx.ringGroups,
  ivrs: pbx.ivrs,
  queues: pbx.queues,
  conferences: pbx.conferences,
  timeConditions: pbx.timeConditions,
  timeGroups: pbx.timeGroups,
  audioFiles: pbx.audioFiles,
  mohClasses: pbx.mohClasses,
  trunks: pbx.trunks,
}))

function extractFlowNode(gn: GraphNode): CallFlowNode | null {
  const data = gn.data as CanvasNodeData | undefined
  if (!data?.node) return null
  return {
    ...data.node,
    position: { x: Math.round(gn.position.x), y: Math.round(gn.position.y) },
  }
}

const allCallFlowNodes = computed<CallFlowNode[]>(() => {
  const result: CallFlowNode[] = []
  for (const gn of getNodes.value) {
    const node = extractFlowNode(gn)
    if (node) result.push(node)
  }
  return result
})

const allCallFlowEdges = computed<CallFlowEdge[]>(() =>
  getEdges.value.map((e) => ({
    id: e.id,
    source: e.source,
    sourceHandle: e.sourceHandle ?? 'next',
    target: e.target,
  })),
)

const currentFlowDefinition = computed<CallFlowDefinition>(() => ({
  version: 1,
  nodes: allCallFlowNodes.value,
  edges: allCallFlowEdges.value,
}))

const validationIssues = computed<FlowValidationIssue[]>(() =>
  validateFlowClient(currentFlowDefinition.value, refsData.value, t),
)

const errorIssues = computed(() => validationIssues.value.filter((i) => i.severity === 'error'))
const warningIssues = computed(() => validationIssues.value.filter((i) => i.severity === 'warning'))

const issuesByNodeId = computed(() => {
  const map = new Map<string, FlowValidationIssue[]>()
  for (const issue of validationIssues.value) {
    if (!issue.nodeId) continue
    const list = map.get(issue.nodeId) ?? []
    list.push(issue)
    map.set(issue.nodeId, list)
  }
  return map
})

const selectedNode = computed<CallFlowNode | null>(() => {
  if (!selectedNodeId.value) return null
  return allCallFlowNodes.value.find((n) => n.id === selectedNodeId.value) ?? null
})

function buildVisualEdge(edge: CallFlowEdge, nodesById: Map<string, CallFlowNode>): Edge {
  const sourceNode = nodesById.get(edge.source)
  const port = sourceNode
    ? getNodeOutputPorts(sourceNode, t).find((p) => p.id === edge.sourceHandle)
    : undefined
  const stroke = port ? FLOW_PORT_STROKE[port.tone] : '#71717a'
  return {
    id: edge.id,
    source: edge.source,
    sourceHandle: edge.sourceHandle,
    target: edge.target,
    type: 'smoothstep',
    animated: false,
    deletable: true,
    markerEnd: {
      type: MarkerType.ArrowClosed,
      width: 14,
      height: 14,
      color: stroke,
    },
    style: {
      stroke,
      strokeWidth: 2,
    },
  }
}

function applyFlowDefinition(def: CallFlowDefinition, fit = true): void {
  const nodesById = new Map<string, CallFlowNode>()
  for (const node of def.nodes) {
    nodesById.set(node.id, node)
  }
  const nextNodes: FlowCanvasNode<CanvasNodeData>[] = def.nodes.map((node) => ({
    id: node.id,
    type: 'pbxFlow',
    position: { x: node.position.x, y: node.position.y },
    deletable: node.type !== 'START',
    data: { node },
  }))
  const nextEdges: Edge[] = def.edges
    .filter((e) => nodesById.has(e.source) && nodesById.has(e.target))
    .map((e) => buildVisualEdge(e, nodesById))

  setNodes(nextNodes)
  setEdges(nextEdges)
  selectedNodeId.value = null

  if (fit) {
    void nextTick(() => {
      window.setTimeout(() => {
        void fitView({ padding: 0.22, maxZoom: 1 })
      }, 40)
    })
  }
}

function isValidConnection(connection: Connection): boolean {
  if (!connection.source || !connection.target) return false
  if (connection.source === connection.target) return false
  const targetGraphNode = getNodes.value.find((n) => n.id === connection.target)
  const targetData = targetGraphNode?.data as CanvasNodeData | undefined
  if (!targetData?.node || targetData.node.type === 'START') return false
  return true
}

function onConnect(connection: Connection): void {
  if (!isValidConnection(connection)) return
  const sourceHandle = connection.sourceHandle || 'next'
  const edge = createFlowEdge(connection.source, sourceHandle, connection.target)
  const nodesById = new Map<string, CallFlowNode>()
  for (const n of allCallFlowNodes.value) {
    nodesById.set(n.id, n)
  }
  // Replace any existing edge from the exact same (source, sourceHandle)
  const conflictingIds = getEdges.value
    .filter((e) => e.source === edge.source && (e.sourceHandle ?? 'next') === edge.sourceHandle)
    .map((e) => e.id)
  if (conflictingIds.length > 0) {
    removeEdges(conflictingIds)
  }
  addEdges([buildVisualEdge(edge, nodesById)])
}

function onNodeClick(payload: { node: FlowCanvasNode }): void {
  selectedNodeId.value = payload.node.id
  showInspectorMobile.value = true
}

function onPaneReady(): void {
  void nextTick(() => {
    void fitView({ padding: 0.22, maxZoom: 1 })
  })
}

function onPaneClick(): void {
  selectedNodeId.value = null
  showPaletteMobile.value = false
  showInspectorMobile.value = false
}

function onDragOver(event: DragEvent): void {
  event.preventDefault()
  if (event.dataTransfer) {
    event.dataTransfer.dropEffect = 'copy'
  }
}

function addNodeAt(type: CallFlowNodeType, x: number, y: number): void {
  const existingIds = new Set(getNodes.value.map((n) => n.id))
  const newNode = createDefaultNode(type, { x, y }, t, existingIds)
  addNodes([
    {
      id: newNode.id,
      type: 'pbxFlow',
      position: { x: newNode.position.x, y: newNode.position.y },
      deletable: true,
      data: { node: newNode },
    },
  ])
  selectedNodeId.value = newNode.id
  showPaletteMobile.value = false
  showInspectorMobile.value = true
}

function onDrop(event: DragEvent): void {
  event.preventDefault()
  const rawType =
    event.dataTransfer?.getData(FLOW_DRAG_MIME) ||
    event.dataTransfer?.getData('text/plain') ||
    ''
  if (!VALID_NODE_TYPES.has(rawType) || rawType === 'START') return
  const coords = screenToFlowCoordinate({ x: event.clientX, y: event.clientY })
  addNodeAt(rawType as CallFlowNodeType, coords.x - 126, coords.y - 36)
}

function onAddFromPalette(type: CallFlowNodeType): void {
  const rect = canvasWrapperRef.value?.getBoundingClientRect()
  const centerX = rect ? rect.left + rect.width / 2 : window.innerWidth / 2
  const centerY = rect ? rect.top + rect.height / 2 : window.innerHeight / 2
  const coords = screenToFlowCoordinate({ x: centerX, y: centerY })
  const stagger = (getNodes.value.length % 5) * 24 - 48
  addNodeAt(type, coords.x - 126 + stagger, coords.y - 40 + stagger)
}

function updateNodeLabel(nodeId: string, label: string): void {
  const target = getNodes.value.find((n) => n.id === nodeId)
  const current = target ? extractFlowNode(target) : null
  if (!current) return
  updateNodeData<CanvasNodeData>(nodeId, { node: { ...current, label } }, { replace: true })
}

function updateNodeConfig(nodeId: string, patch: Partial<CallFlowNodeConfig>): void {
  const target = getNodes.value.find((n) => n.id === nodeId)
  const current = target ? extractFlowNode(target) : null
  if (!current) return
  const nextNode: CallFlowNode = {
    ...current,
    config: { ...current.config, ...patch },
  }
  updateNodeData<CanvasNodeData>(nodeId, { node: nextNode }, { replace: true })

  const validPorts = new Set(getNodeOutputPorts(nextNode, t).map((p) => p.id))
  const orphanedEdgeIds = getEdges.value
    .filter((e) => e.source === nodeId && !validPorts.has(e.sourceHandle ?? 'next'))
    .map((e) => e.id)
  if (orphanedEdgeIds.length > 0) {
    removeEdges(orphanedEdgeIds)
  }
  void nextTick(() => {
    updateNodeInternals([nodeId])
  })
}

function deleteNode(nodeId: string): void {
  const target = getNodes.value.find((n) => n.id === nodeId)
  const current = target ? extractFlowNode(target) : null
  if (!current || current.type === 'START') return
  removeNodes([nodeId], true)
  if (selectedNodeId.value === nodeId) {
    selectedNodeId.value = null
  }
}

function removeEdgeById(edgeId: string): void {
  removeEdges([edgeId])
}

function updateRouteMeta(patch: Partial<RouteMetaForm>): void {
  Object.assign(routeMeta, patch)
}

async function applyTemplate(templateId: FlowTemplateId): Promise<void> {
  templatesOpen.value = false
  if (getNodes.value.length > 1) {
    const ok = await confirm({
      title: t('flow.templateReplaceTitle'),
      message: t('flow.templateReplaceMessage', {
        name: t(`flow.templateNames.${templateId}`),
      }),
      confirmLabel: t('common.confirm'),
    })
    if (!ok) return
  }
  const tpl = createTemplateFlow(templateId, refsData.value, t)
  applyFlowDefinition(tpl, true)
}

function handleAutoLayout(): void {
  const laidOut = autoLayoutFlow(currentFlowDefinition.value)
  applyFlowDefinition(laidOut, true)
}

function handleFitView(): void {
  void fitView({ padding: 0.22, maxZoom: 1, duration: 240 })
}

function focusIssue(issue: FlowValidationIssue): void {
  validationOpen.value = false
  if (!issue.nodeId) return
  const node = getNodes.value.find((n) => n.id === issue.nodeId)
  if (!node) return
  selectedNodeId.value = node.id
  showInspectorMobile.value = true
  void setCenter(node.position.x + 126, node.position.y + 60, { zoom: 1, duration: 280 })
}

async function saveFlow(): Promise<void> {
  if (!routeMeta.name.trim()) {
    toast.warning(t('flow.validation.routeNameRequired'))
    selectedNodeId.value = null
    showInspectorMobile.value = true
    return
  }

  saving.value = true
  const payload: InboundRouteInput = {
    name: routeMeta.name.trim(),
    trunkId: routeMeta.trunkId ?? null,
    didPattern: routeMeta.didPattern.trim(),
    cidFilter: routeMeta.cidFilter.trim(),
    cidPrefix: routeMeta.cidPrefix.trim(),
    priority: routeMeta.priority,
    destination: { type: 'HANGUP', id: null, value: null },
    flow: currentFlowDefinition.value,
    enabled: routeMeta.enabled,
  }

  try {
    if (routeId.value == null) {
      const created = await pbxApi.createInboundRoute(payload)
      routeId.value = created.id
      toast.success(t('common.saveSuccess'))
      void router.replace({ name: 'inbound-flow-edit', params: { id: created.id } })
    } else {
      await pbxApi.updateInboundRoute(routeId.value, payload)
      toast.success(t('common.saveSuccess'))
    }
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function loadInitial(): Promise<void> {
  loading.value = true
  try {
    await pbx.loadReferenceData(true)
    const idParam = route.params.id
    if (typeof idParam === 'string' && idParam.trim() !== '') {
      const numericId = Number(idParam)
      const routes = await pbxApi.listInboundRoutes()
      const existing = routes.find((r) => r.id === numericId)
      if (!existing) {
        toast.error(t('common.loadFailed'))
        void router.replace({ name: 'routing' })
        return
      }
      routeId.value = existing.id
      routeMeta.name = existing.name
      routeMeta.priority = existing.priority
      routeMeta.trunkId = existing.trunkId ?? null
      routeMeta.didPattern = existing.didPattern
      routeMeta.cidFilter = existing.cidFilter
      routeMeta.cidPrefix = existing.cidPrefix
      routeMeta.enabled = existing.enabled
      const hydrated = hydrateFlowFromInboundRoute(existing, refsData.value, t)
      applyFlowDefinition(hydrated, true)
    } else {
      routeId.value = null
      routeMeta.name = t('flow.newRouteName')
      routeMeta.priority = 10
      routeMeta.trunkId = null
      routeMeta.didPattern = ''
      routeMeta.cidFilter = ''
      routeMeta.cidPrefix = ''
      routeMeta.enabled = true
      applyFlowDefinition(createTemplateFlow('ringgroup_voicemail', refsData.value, t), true)
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function handleDocumentClick(event: MouseEvent): void {
  const target = event.target as Node | null
  if (templatesOpen.value && templatesRef.value && !templatesRef.value.contains(target)) {
    templatesOpen.value = false
  }
  if (validationOpen.value && validationRef.value && !validationRef.value.contains(target)) {
    validationOpen.value = false
  }
}

watch(
  () => route.params.id,
  (nextId, prevId) => {
    if (nextId !== prevId && String(nextId ?? '') !== String(routeId.value ?? '')) {
      void loadInitial()
    }
  },
)

onMounted(() => {
  document.addEventListener('mousedown', handleDocumentClick)
  void loadInitial()
})

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', handleDocumentClick)
})
</script>

<template>
  <div class="flex h-full min-h-0 flex-1 flex-col overflow-hidden bg-canvas">
    <!-- Toolbar -->
    <header class="z-20 flex h-14 shrink-0 items-center justify-between gap-2 border-b border-line bg-surface px-3 lg:px-4">
      <div class="flex min-w-0 items-center gap-2">
        <router-link
          :to="{ name: 'routing' }"
          class="pbx-btn pbx-btn-ghost h-8 w-8 shrink-0 p-0"
          :title="t('flow.backToRouting')"
          :aria-label="t('flow.backToRouting')"
        >
          <ArrowLeft class="h-4 w-4" />
        </router-link>

        <input
          v-model="routeMeta.name"
          type="text"
          class="h-8 w-36 min-w-0 rounded-md border border-transparent bg-transparent px-2 text-sm font-semibold text-ink transition-colors hover:border-line focus:border-emerald-500 focus:bg-canvas focus:outline-none sm:w-52 lg:w-64"
          :placeholder="t('flow.routeNamePlaceholder')"
          :aria-label="t('common.name')"
        />

        <label class="hidden items-center gap-1.5 rounded-full border border-line bg-canvas px-2.5 py-1 text-xs font-medium text-ink-muted sm:inline-flex">
          <input v-model="routeMeta.enabled" type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" />
          <span>{{ t('common.enabled') }}</span>
        </label>
      </div>

      <div class="flex items-center gap-1.5">
        <!-- Mobile panel toggles -->
        <button
          type="button"
          class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 lg:hidden"
          :title="t('flow.togglePalette')"
          :aria-label="t('flow.togglePalette')"
          @click="showPaletteMobile = !showPaletteMobile; if (showPaletteMobile) showInspectorMobile = false"
        >
          <PanelLeft class="h-4 w-4" />
        </button>

        <!-- Templates dropdown -->
        <div ref="templatesRef" class="relative hidden sm:block">
          <button
            type="button"
            class="pbx-btn pbx-btn-secondary h-8 px-2.5 text-xs"
            @click="templatesOpen = !templatesOpen"
          >
            <Sparkles class="h-3.5 w-3.5" />
            <span class="hidden md:inline">{{ t('flow.templates') }}</span>
            <ChevronDown class="h-3.5 w-3.5 opacity-60" />
          </button>
          <div
            v-if="templatesOpen"
            class="absolute right-0 mt-1.5 w-60 rounded-lg border border-line bg-elevated p-1 shadow-lg"
          >
            <button
              v-for="tplId in TEMPLATE_OPTIONS"
              :key="tplId"
              type="button"
              class="flex w-full items-center rounded-md px-2.5 py-2 text-left text-xs font-medium text-ink hover:bg-subtle"
              @click="applyTemplate(tplId)"
            >
              {{ t(`flow.templateNames.${tplId}`) }}
            </button>
          </div>
        </div>

        <button
          type="button"
          class="pbx-btn pbx-btn-secondary hidden h-8 px-2.5 text-xs sm:inline-flex"
          :title="t('flow.autoLayout')"
          :aria-label="t('flow.autoLayout')"
          @click="handleAutoLayout"
        >
          <LayoutGrid class="h-3.5 w-3.5" />
          <span class="hidden xl:inline">{{ t('flow.autoLayout') }}</span>
        </button>

        <button
          type="button"
          class="pbx-btn pbx-btn-secondary hidden h-8 w-8 p-0 sm:inline-flex"
          :title="t('flow.fitView')"
          :aria-label="t('flow.fitView')"
          @click="handleFitView"
        >
          <Maximize2 class="h-3.5 w-3.5" />
        </button>

        <!-- Validation pill & popover -->
        <div ref="validationRef" class="relative">
          <button
            type="button"
            class="inline-flex h-8 items-center gap-1.5 rounded-full border px-2.5 text-xs font-medium transition-colors"
            :class="
              errorIssues.length > 0
                ? 'border-rose-200 bg-rose-50 text-rose-800 hover:bg-rose-100 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300'
                : warningIssues.length > 0
                  ? 'border-amber-200 bg-amber-50 text-amber-800 hover:bg-amber-100 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300'
                  : 'border-emerald-200 bg-emerald-50 text-emerald-800 hover:bg-emerald-100 dark:border-emerald-500/30 dark:bg-emerald-500/10 dark:text-emerald-300'
            "
            @click="validationOpen = !validationOpen"
          >
            <AlertCircle v-if="errorIssues.length > 0" class="h-3.5 w-3.5 shrink-0" />
            <AlertTriangle v-else-if="warningIssues.length > 0" class="h-3.5 w-3.5 shrink-0" />
            <CheckCircle2 v-else class="h-3.5 w-3.5 shrink-0" />
            <span class="hidden md:inline">
              <template v-if="errorIssues.length > 0">
                {{ t('flow.validation.errorsCount', errorIssues.length) }}
              </template>
              <template v-else-if="warningIssues.length > 0">
                {{ t('flow.validation.warningsCount', warningIssues.length) }}
              </template>
              <template v-else>
                {{ t('flow.validation.ok') }}
              </template>
            </span>
            <span v-if="validationIssues.length > 0" class="font-mono tabular-nums md:hidden">
              {{ validationIssues.length }}
            </span>
          </button>

          <div
            v-if="validationOpen"
            class="absolute right-0 mt-1.5 w-80 max-w-[calc(100vw-2rem)] overflow-hidden rounded-lg border border-line bg-elevated shadow-lg"
          >
            <div class="border-b border-line px-3 py-2 text-xs font-semibold text-ink">
              {{ t('flow.validation.title') }}
            </div>
            <p v-if="validationIssues.length === 0" class="px-3 py-4 text-xs text-ink-muted">
              {{ t('flow.validation.empty') }}
            </p>
            <ul v-else class="max-h-72 divide-y divide-line overflow-y-auto">
              <li v-for="(issue, idx) in validationIssues" :key="idx">
                <button
                  type="button"
                  class="flex w-full items-start gap-2 px-3 py-2.5 text-left text-xs transition-colors hover:bg-subtle"
                  :disabled="!issue.nodeId"
                  @click="focusIssue(issue)"
                >
                  <AlertCircle
                    v-if="issue.severity === 'error'"
                    class="mt-0.5 h-3.5 w-3.5 shrink-0 text-rose-500"
                  />
                  <AlertTriangle
                    v-else
                    class="mt-0.5 h-3.5 w-3.5 shrink-0 text-amber-500"
                  />
                  <span class="min-w-0 flex-1 text-ink">{{ issue.message }}</span>
                </button>
              </li>
            </ul>
          </div>
        </div>

        <button
          type="button"
          class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 lg:hidden"
          :title="t('flow.toggleInspector')"
          :aria-label="t('flow.toggleInspector')"
          @click="showInspectorMobile = !showInspectorMobile; if (showInspectorMobile) showPaletteMobile = false"
        >
          <PanelRight class="h-4 w-4" />
        </button>

        <button
          type="button"
          class="pbx-btn pbx-btn-primary h-8 px-3 text-xs"
          :disabled="saving || loading"
          @click="saveFlow"
        >
          <Save class="h-3.5 w-3.5" />
          <span>{{ t('common.save') }}</span>
        </button>
      </div>
    </header>

    <!-- Workspace -->
    <div class="relative flex min-h-0 flex-1 overflow-hidden">
      <!-- Left Palette (Desktop always visible; Mobile slide-over) -->
      <div class="hidden h-full lg:block">
        <FlowBlockPalette @add="onAddFromPalette" />
      </div>
      <div
        v-if="showPaletteMobile"
        class="absolute inset-y-0 left-0 z-30 h-full shadow-xl lg:hidden"
      >
        <FlowBlockPalette @add="onAddFromPalette" />
      </div>

      <!-- Canvas -->
      <div
        ref="canvasWrapperRef"
        class="pbx-flow-canvas relative min-h-0 min-w-0 flex-1 bg-canvas"
        @dragover="onDragOver"
        @drop="onDrop"
      >
        <div
          v-if="loading"
          class="flex h-full items-center justify-center text-sm text-ink-muted"
        >
          {{ t('app.loading') }}
        </div>
        <VueFlow
          v-else
          id="simplepbx-flow-editor"
          class="h-full w-full"
          :min-zoom="0.3"
          :max-zoom="1.75"
          :snap-to-grid="true"
          :snap-grid="[16, 16]"
          :delete-key-code="['Backspace', 'Delete']"
          :is-valid-connection="isValidConnection"
          :default-edge-options="{ type: 'smoothstep' }"
          @pane-ready="onPaneReady"
          @connect="onConnect"
          @node-click="onNodeClick"
          @pane-click="onPaneClick"
        >
          <Background :gap="20" :size="1.25" class="pbx-flow-background" />
          <Controls position="bottom-left" :show-interactive="false" />

          <template #node-pbxFlow="nodeProps">
            <FlowNodeCard
              :id="nodeProps.id"
              :selected="nodeProps.selected"
              :data="{
                node: nodeProps.data.node,
                refs: refsData,
                issues: issuesByNodeId.get(nodeProps.id) ?? [],
              }"
            />
          </template>
        </VueFlow>
      </div>

      <!-- Right Inspector (Desktop always visible; Mobile slide-over) -->
      <div class="hidden h-full lg:block">
        <FlowNodeInspector
          :selected-node="selectedNode"
          :all-nodes="allCallFlowNodes"
          :edges="allCallFlowEdges"
          :refs-data="refsData"
          :issues="validationIssues"
          :route-meta="routeMeta"
          @update-node-label="updateNodeLabel"
          @update-node-config="updateNodeConfig"
          @delete-node="deleteNode"
          @remove-edge="removeEdgeById"
          @update-route-meta="updateRouteMeta"
        />
      </div>
      <div
        v-if="showInspectorMobile"
        class="absolute inset-y-0 right-0 z-30 h-full shadow-xl lg:hidden"
      >
        <FlowNodeInspector
          :selected-node="selectedNode"
          :all-nodes="allCallFlowNodes"
          :edges="allCallFlowEdges"
          :refs-data="refsData"
          :issues="validationIssues"
          :route-meta="routeMeta"
          @update-node-label="updateNodeLabel"
          @update-node-config="updateNodeConfig"
          @delete-node="deleteNode"
          @remove-edge="removeEdgeById"
          @update-route-meta="updateRouteMeta"
        />
      </div>
    </div>
  </div>
</template>

<style>
.pbx-flow-canvas .vue-flow {
  background-color: var(--pbx-canvas);
  color: var(--pbx-ink);
  --vf-node-bg: var(--pbx-surface);
  --vf-node-text: var(--pbx-ink);
  --vf-connection-path: #10b981;
  --vf-handle: var(--pbx-line-strong);
}

.pbx-flow-canvas .vue-flow__background-pattern.dots {
  fill: var(--pbx-line-strong);
  opacity: 0.6;
}

.dark .pbx-flow-canvas .vue-flow__background-pattern.dots {
  fill: var(--pbx-line-strong);
  opacity: 0.55;
}

.pbx-flow-canvas .vue-flow__node-pbxFlow {
  background: transparent;
  border: 0;
  padding: 0;
  box-shadow: none;
}

.pbx-flow-canvas .vue-flow__node-pbxFlow.selected,
.pbx-flow-canvas .vue-flow__node-pbxFlow:focus,
.pbx-flow-canvas .vue-flow__node-pbxFlow:focus-visible {
  outline: none;
}

.pbx-flow-canvas .pbx-flow-handle {
  width: 11px;
  height: 11px;
  border-radius: 9999px;
  border: 2px solid var(--pbx-line-strong);
  background-color: var(--pbx-surface);
  transition: transform 120ms ease, border-color 120ms ease, background-color 120ms ease;
}

.pbx-flow-canvas .pbx-flow-handle:hover,
.pbx-flow-canvas .pbx-flow-handle.connectingfrom,
.pbx-flow-canvas .pbx-flow-handle.connectingto {
  border-color: #10b981;
  background-color: #10b981;
  transform: translate(-50%, 0) scale(1.2);
}

.pbx-flow-canvas .pbx-flow-handle-target {
  top: -6px;
}

.pbx-flow-canvas .pbx-flow-handle-source {
  bottom: -16px;
}

.pbx-flow-canvas .vue-flow__edge.selected .vue-flow__edge-path {
  stroke: #10b981 !important;
  stroke-width: 3px !important;
}

.pbx-flow-canvas .vue-flow__connection-path {
  stroke: #10b981;
  stroke-width: 2;
}

.pbx-flow-canvas .vue-flow__controls {
  border: 1px solid var(--pbx-line);
  border-radius: 0.5rem;
  overflow: hidden;
  box-shadow: 0 2px 8px rgb(0 0 0 / 0.08);
  background-color: var(--pbx-surface);
}

.pbx-flow-canvas .vue-flow__controls-button {
  background-color: var(--pbx-surface);
  border-bottom: 1px solid var(--pbx-line);
  color: var(--pbx-ink-muted);
  fill: currentColor;
  width: 22px;
  height: 22px;
}

.pbx-flow-canvas .vue-flow__controls-button:last-child {
  border-bottom: 0;
}

.pbx-flow-canvas .vue-flow__controls-button:hover {
  background-color: var(--pbx-subtle);
  color: var(--pbx-ink);
}
</style>
