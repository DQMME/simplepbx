<script setup lang="ts">
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  Trash2,
  X,
  Plus,
  ArrowLeft,
  ArrowRight,
  AlertCircle,
  AlertTriangle,
  Unlink,
} from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import AudioPlayer from '@/components/common/AudioPlayer.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import {
  ALLOWED_IVR_DIGITS,
  getNodeOutputPorts,
  type CallFlowRefs,
  type FlowValidationIssue,
} from '@/utils/callFlow'
import { FLOW_NODE_META, FLOW_PORT_DOT_CLASS } from '@/components/flow/flowNodeMeta'
import type {
  CallFlowEdge,
  CallFlowIvrBranch,
  CallFlowNode,
  CallFlowNodeConfig,
} from '@/types/pbx'

export interface RouteMetaForm {
  name: string
  priority: number
  trunkId: number | null
  didPattern: string
  cidFilter: string
  cidPrefix: string
  enabled: boolean
}

const props = defineProps<{
  selectedNode: CallFlowNode | null
  allNodes: CallFlowNode[]
  edges: CallFlowEdge[]
  refsData: CallFlowRefs
  issues: FlowValidationIssue[]
  routeMeta: RouteMetaForm
}>()

const emit = defineEmits<{
  updateNodeLabel: [nodeId: string, label: string]
  updateNodeConfig: [nodeId: string, patch: Partial<CallFlowNodeConfig>]
  deleteNode: [nodeId: string]
  removeEdge: [edgeId: string]
  updateRouteMeta: [patch: Partial<RouteMetaForm>]
}>()

const { t } = useI18n()

const memberToAdd = ref<number | ''>('')

const announcementFiles = computed(() =>
  props.refsData.audioFiles.filter((a) => a.category === 'ANNOUNCEMENT'),
)

const isRouteView = computed(() => !props.selectedNode || props.selectedNode.type === 'START')

const nodeIssues = computed(() => {
  if (!props.selectedNode) return []
  return props.issues.filter((i) => i.nodeId === props.selectedNode!.id)
})

const nodePorts = computed(() => {
  if (!props.selectedNode) return []
  return getNodeOutputPorts(props.selectedNode, t)
})

const outgoingEdges = computed(() => {
  if (!props.selectedNode) return []
  return props.edges.filter((e) => e.source === props.selectedNode!.id)
})

const nodeLabelMap = computed(() => {
  const map = new Map<string, string>()
  for (const n of props.allNodes) {
    map.set(n.id, n.label)
  }
  return map
})

const ringGroupMode = computed<'existing' | 'inline'>(() => {
  const cfg = props.selectedNode?.config
  if (!cfg) return 'existing'
  return cfg.ringGroupId != null ? 'existing' : 'inline'
})

const availabilityMode = computed<'existing' | 'extensions'>(() => {
  const cfg = props.selectedNode?.config
  if (!cfg) return 'existing'
  return cfg.ringGroupId != null ? 'existing' : 'extensions'
})

const selectedRingGroup = computed(() => {
  const id = props.selectedNode?.config.ringGroupId
  if (id == null) return null
  return props.refsData.ringGroups.find((rg) => rg.id === id) ?? null
})

const selectedVoicemailExt = computed(() => {
  const id = props.selectedNode?.config.extensionId
  if (id == null) return null
  return props.refsData.extensions.find((e) => e.id === id) ?? null
})

function extNumberById(id: number): string {
  const ext = props.refsData.extensions.find((e) => e.id === id)
  return ext ? ext.number : `#${id}`
}

function edgeForPort(portId: string): CallFlowEdge | undefined {
  return outgoingEdges.value.find((e) => e.sourceHandle === portId)
}

function patchConfig(patch: Partial<CallFlowNodeConfig>): void {
  if (!props.selectedNode) return
  emit('updateNodeConfig', props.selectedNode.id, patch)
}

function onSelectRingGroupMode(mode: 'existing' | 'inline'): void {
  if (!props.selectedNode) return
  if (mode === 'existing') {
    const firstRg = props.refsData.ringGroups[0] ?? null
    patchConfig({
      ringGroupId: firstRg ? firstRg.id : null,
      ...(firstRg
        ? {
            ringMusicMode: firstRg.ringMusicMode || 'RINGBACK',
            mohClass: firstRg.mohClass || 'default',
            connectingAudioId: firstRg.connectingAudioId ?? null,
            unavailableAudioId: firstRg.unavailableAudioId ?? null,
          }
        : {}),
    })
  } else {
    patchConfig({
      ringGroupId: null,
      memberExtensionIds: props.selectedNode.config.memberExtensionIds?.length
        ? [...props.selectedNode.config.memberExtensionIds]
        : [],
      strategy: props.selectedNode.config.strategy || 'RING_ALL',
      ringTimeout: props.selectedNode.config.ringTimeout ?? 30,
    })
  }
}

function onPickRingGroup(rawValue: string): void {
  const id = rawValue ? Number(rawValue) : null
  const rg = id != null ? props.refsData.ringGroups.find((r) => r.id === id) : undefined
  if (props.selectedNode?.type === 'RING_GROUP' && rg) {
    patchConfig({
      ringGroupId: rg.id,
      ringMusicMode: rg.ringMusicMode || 'RINGBACK',
      mohClass: rg.mohClass || 'default',
      connectingAudioId: rg.connectingAudioId ?? null,
      unavailableAudioId: rg.unavailableAudioId ?? null,
    })
    return
  }
  patchConfig({ ringGroupId: id })
}

function onSelectAvailabilityMode(mode: 'existing' | 'extensions'): void {
  if (mode === 'existing') {
    patchConfig({ ringGroupId: props.refsData.ringGroups[0]?.id ?? null })
  } else {
    patchConfig({
      ringGroupId: null,
      memberExtensionIds: props.selectedNode?.config.memberExtensionIds?.length
        ? [...props.selectedNode.config.memberExtensionIds]
        : [],
    })
  }
}

function addMember(): void {
  if (!props.selectedNode || typeof memberToAdd.value !== 'number') return
  const current = props.selectedNode.config.memberExtensionIds ?? []
  if (current.includes(memberToAdd.value)) {
    memberToAdd.value = ''
    return
  }
  patchConfig({ memberExtensionIds: [...current, memberToAdd.value] })
  memberToAdd.value = ''
}

function removeMember(idx: number): void {
  if (!props.selectedNode) return
  const current = [...(props.selectedNode.config.memberExtensionIds ?? [])]
  current.splice(idx, 1)
  patchConfig({ memberExtensionIds: current })
}

function moveMember(idx: number, delta: number): void {
  if (!props.selectedNode) return
  const current = [...(props.selectedNode.config.memberExtensionIds ?? [])]
  const target = idx + delta
  if (target < 0 || target >= current.length) return
  const tmp = current[idx]!
  current[idx] = current[target]!
  current[target] = tmp
  patchConfig({ memberExtensionIds: current })
}

const usedIvrDigits = computed(() => {
  const list = props.selectedNode?.config.ivrBranches ?? []
  return new Set(list.map((b) => b.digit))
})

const canAddIvrBranch = computed(() =>
  ALLOWED_IVR_DIGITS.some((d) => !usedIvrDigits.value.has(d)),
)

function addIvrBranch(): void {
  if (!props.selectedNode) return
  const nextDigit = ALLOWED_IVR_DIGITS.find((d) => !usedIvrDigits.value.has(d))
  if (!nextDigit) return
  const current = props.selectedNode.config.ivrBranches ?? []
  patchConfig({ ivrBranches: [...current, { digit: nextDigit, label: '' }] })
}

function updateIvrBranch(idx: number, patch: Partial<CallFlowIvrBranch>): void {
  if (!props.selectedNode) return
  const current = (props.selectedNode.config.ivrBranches ?? []).map((b, i) =>
    i === idx ? { ...b, ...patch } : { ...b },
  )
  patchConfig({ ivrBranches: current })
}

function removeIvrBranch(idx: number): void {
  if (!props.selectedNode) return
  const current = [...(props.selectedNode.config.ivrBranches ?? [])]
  current.splice(idx, 1)
  patchConfig({ ivrBranches: current })
}

function toNullableId(raw: string): number | null {
  if (!raw) return null
  const num = Number(raw)
  return Number.isFinite(num) ? num : null
}

function toClampedNumber(raw: string, min: number, max: number, fallback: number): number {
  const num = Number(raw)
  if (!Number.isFinite(num)) return fallback
  return Math.min(max, Math.max(min, Math.round(num)))
}
</script>

<template>
  <aside
    class="flex h-full w-80 shrink-0 flex-col border-l border-line bg-surface lg:w-96"
    :aria-label="t('flow.inspector.routeTitle')"
  >
    <template v-if="isRouteView">
      <div class="border-b border-line px-4 py-3">
        <h2 class="text-sm font-semibold text-ink">{{ t('flow.inspector.routeTitle') }}</h2>
        <p class="mt-0.5 text-xs text-ink-muted">{{ t('flow.inspector.routeSubtitle') }}</p>
      </div>

      <div class="flex-1 space-y-4 overflow-y-auto p-4">
        <div
          v-if="nodeIssues.length > 0"
          class="space-y-1.5"
        >
          <div
            v-for="(issue, idx) in nodeIssues"
            :key="idx"
            class="flex items-start gap-2 rounded-lg border px-2.5 py-2 text-xs"
            :class="
              issue.severity === 'error'
                ? 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300'
                : 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300'
            "
          >
            <AlertCircle v-if="issue.severity === 'error'" class="mt-0.5 h-3.5 w-3.5 shrink-0" />
            <AlertTriangle v-else class="mt-0.5 h-3.5 w-3.5 shrink-0" />
            <span>{{ issue.message }}</span>
          </div>
        </div>

        <div class="grid grid-cols-1 gap-3 sm:grid-cols-3">
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('common.name') }}</label>
            <input
              :value="routeMeta.name"
              type="text"
              class="pbx-input"
              required
              @input="emit('updateRouteMeta', { name: ($event.target as HTMLInputElement).value })"
            />
          </div>
          <div>
            <label class="pbx-label">{{ t('common.priority') }}</label>
            <input
              :value="routeMeta.priority"
              type="number"
              min="0"
              class="pbx-input font-mono tabular-nums"
              @input="emit('updateRouteMeta', { priority: toClampedNumber(($event.target as HTMLInputElement).value, 0, 9999, 10) })"
            />
          </div>
        </div>

        <div>
          <label class="pbx-label">{{ t('routing.inbound.trunk') }}</label>
          <select
            :value="routeMeta.trunkId ?? ''"
            class="pbx-input"
            @change="emit('updateRouteMeta', { trunkId: toNullableId(($event.target as HTMLSelectElement).value) })"
          >
            <option value="">{{ t('routing.inbound.anyTrunk') }}</option>
            <option v-for="tr in refsData.trunks" :key="tr.id" :value="tr.id">{{ tr.name }}</option>
          </select>
        </div>

        <div>
          <label class="pbx-label">{{ t('routing.inbound.didPattern') }}</label>
          <input
            :value="routeMeta.didPattern"
            type="text"
            class="pbx-input font-mono text-xs"
            :placeholder="t('routing.inbound.didPlaceholder')"
            @input="emit('updateRouteMeta', { didPattern: ($event.target as HTMLInputElement).value })"
          />
          <p class="pbx-hint">{{ t('routing.inbound.didHint') }}</p>
        </div>

        <div>
          <label class="pbx-label">{{ t('routing.inbound.callerIdPattern') }}</label>
          <input
            :value="routeMeta.cidFilter"
            type="text"
            class="pbx-input font-mono text-xs"
            :placeholder="t('routing.inbound.callerIdPatternPlaceholder')"
            @input="emit('updateRouteMeta', { cidFilter: ($event.target as HTMLInputElement).value })"
          />
          <p class="pbx-hint">{{ t('routing.inbound.callerIdPatternHint') }}</p>
        </div>

        <div>
          <label class="pbx-label">{{ t('routing.inbound.cidPrefix') }}</label>
          <input
            :value="routeMeta.cidPrefix"
            type="text"
            class="pbx-input"
            @input="emit('updateRouteMeta', { cidPrefix: ($event.target as HTMLInputElement).value })"
          />
        </div>

        <label class="flex items-center gap-2.5 text-sm text-ink">
          <input
            :checked="routeMeta.enabled"
            type="checkbox"
            class="h-4 w-4 accent-emerald-600"
            @change="emit('updateRouteMeta', { enabled: ($event.target as HTMLInputElement).checked })"
          />
          {{ t('common.enabled') }}
        </label>

        <section v-if="selectedNode && nodePorts.length > 0" class="border-t border-line pt-4">
          <h3 class="mb-2 text-xs font-semibold text-ink">{{ t('flow.inspector.outgoing') }}</h3>
          <ul class="space-y-1.5">
            <li
              v-for="port in nodePorts"
              :key="port.id"
              class="flex items-center justify-between gap-2 rounded-lg border border-line bg-canvas px-2.5 py-2 text-xs"
            >
              <span class="flex min-w-0 items-center gap-1.5 font-medium text-ink">
                <span class="h-1.5 w-1.5 shrink-0 rounded-full" :class="FLOW_PORT_DOT_CLASS[port.tone]" />
                <span class="truncate">{{ port.label }}</span>
              </span>
              <span v-if="edgeForPort(port.id)" class="flex min-w-0 items-center gap-1.5 text-ink-muted">
                <span class="max-w-[110px] truncate">{{ nodeLabelMap.get(edgeForPort(port.id)!.target) ?? edgeForPort(port.id)!.target }}</span>
                <button
                  type="button"
                  class="rounded p-0.5 text-ink-subtle hover:bg-subtle hover:text-rose-600"
                  :aria-label="t('flow.inspector.removeConnection')"
                  @click="emit('removeEdge', edgeForPort(port.id)!.id)"
                >
                  <Unlink class="h-3.5 w-3.5" />
                </button>
              </span>
              <span v-else class="text-ink-subtle">{{ t('flow.inspector.notConnected') }}</span>
            </li>
          </ul>
        </section>
      </div>
    </template>

    <template v-else-if="selectedNode">
      <div class="flex items-center justify-between gap-2 border-b border-line px-4 py-3">
        <div class="flex min-w-0 items-center gap-2.5">
          <span
            class="flex h-7 w-7 shrink-0 items-center justify-center rounded-md border"
            :class="FLOW_NODE_META[selectedNode.type].badgeClass"
          >
            <component
              :is="FLOW_NODE_META[selectedNode.type].icon"
              class="h-3.5 w-3.5"
              :class="FLOW_NODE_META[selectedNode.type].iconClass"
            />
          </span>
          <h2 class="truncate text-sm font-semibold text-ink">
            {{ t(`flow.nodeTypes.${selectedNode.type}`) }}
          </h2>
        </div>
        <button
          type="button"
          class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600"
          :title="t('flow.inspector.deleteNode')"
          :aria-label="t('flow.inspector.deleteNode')"
          @click="emit('deleteNode', selectedNode.id)"
        >
          <Trash2 class="h-4 w-4" />
        </button>
      </div>

      <div class="flex-1 space-y-4 overflow-y-auto p-4">
        <div v-if="nodeIssues.length > 0" class="space-y-1.5">
          <div
            v-for="(issue, idx) in nodeIssues"
            :key="idx"
            class="flex items-start gap-2 rounded-lg border px-2.5 py-2 text-xs"
            :class="
              issue.severity === 'error'
                ? 'border-rose-200 bg-rose-50 text-rose-800 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300'
                : 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300'
            "
          >
            <AlertCircle v-if="issue.severity === 'error'" class="mt-0.5 h-3.5 w-3.5 shrink-0" />
            <AlertTriangle v-else class="mt-0.5 h-3.5 w-3.5 shrink-0" />
            <span>{{ issue.message }}</span>
          </div>
        </div>

        <div>
          <label class="pbx-label">{{ t('flow.inspector.nodeLabel') }}</label>
          <input
            :value="selectedNode.label"
            type="text"
            class="pbx-input"
            @input="emit('updateNodeLabel', selectedNode.id, ($event.target as HTMLInputElement).value)"
          />
        </div>

        <!-- RING_GROUP -->
        <template v-if="selectedNode.type === 'RING_GROUP'">
          <div>
            <label class="pbx-label">{{ t('flow.inspector.mode') }}</label>
            <div class="grid grid-cols-2 gap-1 rounded-lg border border-line bg-canvas p-1">
              <button
                type="button"
                class="rounded-md px-2 py-1.5 text-xs font-medium transition-colors"
                :class="
                  ringGroupMode === 'existing'
                    ? 'bg-surface text-ink shadow-xs'
                    : 'text-ink-muted hover:text-ink'
                "
                @click="onSelectRingGroupMode('existing')"
              >
                {{ t('flow.inspector.modeExistingGroup') }}
              </button>
              <button
                type="button"
                class="rounded-md px-2 py-1.5 text-xs font-medium transition-colors"
                :class="
                  ringGroupMode === 'inline'
                    ? 'bg-surface text-ink shadow-xs'
                    : 'text-ink-muted hover:text-ink'
                "
                @click="onSelectRingGroupMode('inline')"
              >
                {{ t('flow.inspector.modeInlineMembers') }}
              </button>
            </div>
          </div>

          <div v-if="ringGroupMode === 'existing'">
            <label class="pbx-label">{{ t('flow.nodeTypes.RING_GROUP') }}</label>
            <select
              :value="selectedNode.config.ringGroupId ?? ''"
              class="pbx-input"
              @change="onPickRingGroup(($event.target as HTMLSelectElement).value)"
            >
              <option value="">{{ t('flow.inspector.selectRingGroup') }}</option>
              <option v-for="rg in refsData.ringGroups" :key="rg.id" :value="rg.id">
                {{ rg.number }} — {{ rg.name }}
              </option>
            </select>
            <p v-if="selectedRingGroup" class="pbx-hint">
              {{ t(`ringGroups.strategies.${selectedRingGroup.strategy}`) }} ·
              {{ t('flow.inspector.membersCount', selectedRingGroup.memberExtensionIds.length) }} ·
              {{ selectedRingGroup.ringTimeout }}{{ t('common.secondsShort') }}
            </p>
          </div>

          <template v-else>
            <div>
              <label class="pbx-label">{{ t('ringGroups.fields.members') }}</label>
              <div
                v-if="selectedNode.config.memberExtensionIds?.length"
                class="mb-2 flex flex-wrap gap-1.5"
              >
                <span
                  v-for="(extId, idx) in selectedNode.config.memberExtensionIds"
                  :key="extId"
                  class="inline-flex items-center gap-1 rounded-md border border-line bg-canvas px-2 py-1 font-mono text-xs text-ink tabular-nums"
                >
                  <button
                    v-if="idx > 0"
                    type="button"
                    class="text-ink-subtle hover:text-ink"
                    :aria-label="t('common.moveUp')"
                    @click="moveMember(idx, -1)"
                  >
                    <ArrowLeft class="h-3 w-3" />
                  </button>
                  {{ extNumberById(extId) }}
                  <button
                    v-if="idx < selectedNode.config.memberExtensionIds.length - 1"
                    type="button"
                    class="text-ink-subtle hover:text-ink"
                    :aria-label="t('common.moveDown')"
                    @click="moveMember(idx, 1)"
                  >
                    <ArrowRight class="h-3 w-3" />
                  </button>
                  <button
                    type="button"
                    class="ml-0.5 text-ink-subtle hover:text-rose-600"
                    :aria-label="t('common.remove')"
                    @click="removeMember(idx)"
                  >
                    <X class="h-3 w-3" />
                  </button>
                </span>
              </div>
              <div class="flex gap-2">
                <select v-model="memberToAdd" class="pbx-input flex-1">
                  <option value="">{{ t('ringGroups.fields.addMember') }}</option>
                  <option v-for="ext in refsData.extensions" :key="ext.id" :value="ext.id">
                    {{ ext.number }} — {{ ext.name }}
                  </option>
                </select>
                <button type="button" class="pbx-btn pbx-btn-secondary px-2.5" @click="addMember">
                  <Plus class="h-4 w-4" />
                </button>
              </div>
            </div>

            <div class="grid grid-cols-2 gap-3">
              <div>
                <label class="pbx-label">{{ t('ringGroups.fields.strategy') }}</label>
                <select
                  :value="selectedNode.config.strategy ?? 'RING_ALL'"
                  class="pbx-input"
                  @change="patchConfig({ strategy: ($event.target as HTMLSelectElement).value })"
                >
                  <option value="RING_ALL">{{ t('ringGroups.strategies.RING_ALL') }}</option>
                  <option value="HUNT">{{ t('ringGroups.strategies.HUNT') }}</option>
                  <option value="MEMORY_HUNT">{{ t('ringGroups.strategies.MEMORY_HUNT') }}</option>
                  <option value="RANDOM">{{ t('ringGroups.strategies.RANDOM') }}</option>
                </select>
              </div>
              <div>
                <label class="pbx-label">{{ t('flow.inspector.ringTimeout') }}</label>
                <input
                  :value="selectedNode.config.ringTimeout ?? 30"
                  type="number"
                  min="5"
                  max="180"
                  class="pbx-input font-mono tabular-nums"
                  @input="patchConfig({ ringTimeout: toClampedNumber(($event.target as HTMLInputElement).value, 5, 180, 30) })"
                />
              </div>
            </div>

            <div>
              <label class="pbx-label">{{ t('ringGroups.fields.callerIdPrefix') }}</label>
              <input
                :value="selectedNode.config.cidPrefix ?? ''"
                type="text"
                class="pbx-input"
                @input="patchConfig({ cidPrefix: ($event.target as HTMLInputElement).value })"
              />
            </div>
          </template>

          <div>
            <label class="pbx-label">{{ t('flow.inspector.ringMusicMode') }}</label>
            <select
              :value="selectedNode.config.ringMusicMode ?? 'RINGBACK'"
              class="pbx-input"
              @change="patchConfig({ ringMusicMode: ($event.target as HTMLSelectElement).value })"
            >
              <option value="RINGBACK">{{ t('ringGroups.fields.ringMusicModes.RINGBACK') }}</option>
              <option value="MOH">{{ t('ringGroups.fields.ringMusicModes.MOH') }}</option>
            </select>
          </div>

          <div v-if="selectedNode.config.ringMusicMode === 'MOH'">
            <label class="pbx-label">{{ t('ringGroups.fields.mohClass') }}</label>
            <select
              :value="selectedNode.config.mohClass ?? 'default'"
              class="pbx-input"
              @change="patchConfig({ mohClass: ($event.target as HTMLSelectElement).value })"
            >
              <option value="default">default</option>
              <option
                v-for="moh in refsData.mohClasses.filter((m) => m.name !== 'default')"
                :key="moh.id"
                :value="moh.name"
              >
                {{ moh.name }}
              </option>
            </select>
          </div>

          <div class="space-y-2">
            <label class="pbx-label">{{ t('flow.inspector.connectingAudio') }}</label>
            <select
              :value="selectedNode.config.connectingAudioId ?? ''"
              class="pbx-input"
              @change="patchConfig({ connectingAudioId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectAudio') }}</option>
              <option v-for="audio in announcementFiles" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="selectedNode.config.connectingAudioId != null"
              :src="pbxApi.audioStreamUrl(selectedNode.config.connectingAudioId)"
              class="w-full"
            />
          </div>

          <div class="space-y-2">
            <label class="pbx-label">{{ t('flow.inspector.unavailableAudio') }}</label>
            <select
              :value="selectedNode.config.unavailableAudioId ?? ''"
              class="pbx-input"
              @change="patchConfig({ unavailableAudioId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectAudio') }}</option>
              <option v-for="audio in announcementFiles" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="selectedNode.config.unavailableAudioId != null"
              :src="pbxApi.audioStreamUrl(selectedNode.config.unavailableAudioId)"
              class="w-full"
            />
          </div>

          <div class="rounded-lg border border-line bg-canvas p-3">
            <label class="flex items-start gap-2.5 text-xs text-ink">
              <input
                :checked="Boolean(selectedNode.config.splitOfflineBranch)"
                type="checkbox"
                class="mt-0.5 h-4 w-4 accent-emerald-600"
                @change="patchConfig({ splitOfflineBranch: ($event.target as HTMLInputElement).checked })"
              />
              <span>
                <span class="block font-medium">{{ t('flow.inspector.splitOfflineBranch') }}</span>
                <span class="mt-0.5 block text-ink-subtle">{{ t('flow.inspector.splitOfflineHint') }}</span>
              </span>
            </label>
          </div>
        </template>

        <!-- AVAILABILITY_CHECK -->
        <template v-else-if="selectedNode.type === 'AVAILABILITY_CHECK'">
          <div>
            <label class="pbx-label">{{ t('flow.inspector.mode') }}</label>
            <div class="grid grid-cols-2 gap-1 rounded-lg border border-line bg-canvas p-1">
              <button
                type="button"
                class="rounded-md px-2 py-1.5 text-xs font-medium transition-colors"
                :class="
                  availabilityMode === 'existing'
                    ? 'bg-surface text-ink shadow-xs'
                    : 'text-ink-muted hover:text-ink'
                "
                @click="onSelectAvailabilityMode('existing')"
              >
                {{ t('flow.inspector.modeExistingGroup') }}
              </button>
              <button
                type="button"
                class="rounded-md px-2 py-1.5 text-xs font-medium transition-colors"
                :class="
                  availabilityMode === 'extensions'
                    ? 'bg-surface text-ink shadow-xs'
                    : 'text-ink-muted hover:text-ink'
                "
                @click="onSelectAvailabilityMode('extensions')"
              >
                {{ t('flow.inspector.modeExtensions') }}
              </button>
            </div>
          </div>

          <div v-if="availabilityMode === 'existing'">
            <label class="pbx-label">{{ t('flow.nodeTypes.RING_GROUP') }}</label>
            <select
              :value="selectedNode.config.ringGroupId ?? ''"
              class="pbx-input"
              @change="onPickRingGroup(($event.target as HTMLSelectElement).value)"
            >
              <option value="">{{ t('flow.inspector.selectRingGroup') }}</option>
              <option v-for="rg in refsData.ringGroups" :key="rg.id" :value="rg.id">
                {{ rg.number }} — {{ rg.name }}
              </option>
            </select>
          </div>

          <div v-else>
            <label class="pbx-label">{{ t('ringGroups.fields.members') }}</label>
            <div
              v-if="selectedNode.config.memberExtensionIds?.length"
              class="mb-2 flex flex-wrap gap-1.5"
            >
              <span
                v-for="(extId, idx) in selectedNode.config.memberExtensionIds"
                :key="extId"
                class="inline-flex items-center gap-1 rounded-md border border-line bg-canvas px-2 py-1 font-mono text-xs text-ink tabular-nums"
              >
                {{ extNumberById(extId) }}
                <button
                  type="button"
                  class="text-ink-subtle hover:text-rose-600"
                  :aria-label="t('common.remove')"
                  @click="removeMember(idx)"
                >
                  <X class="h-3 w-3" />
                </button>
              </span>
            </div>
            <div class="flex gap-2">
              <select v-model="memberToAdd" class="pbx-input flex-1">
                <option value="">{{ t('ringGroups.fields.addMember') }}</option>
                <option v-for="ext in refsData.extensions" :key="ext.id" :value="ext.id">
                  {{ ext.number }} — {{ ext.name }}
                </option>
              </select>
              <button type="button" class="pbx-btn pbx-btn-secondary px-2.5" @click="addMember">
                <Plus class="h-4 w-4" />
              </button>
            </div>
          </div>
        </template>

        <!-- ANNOUNCEMENT -->
        <template v-else-if="selectedNode.type === 'ANNOUNCEMENT'">
          <div class="space-y-2">
            <label class="pbx-label">{{ t('flow.inspector.announcementAudio') }}</label>
            <select
              :value="selectedNode.config.audioId ?? ''"
              class="pbx-input"
              @change="patchConfig({ audioId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectAudio') }}</option>
              <option v-for="audio in announcementFiles" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="selectedNode.config.audioId != null"
              :src="pbxApi.audioStreamUrl(selectedNode.config.audioId)"
              class="w-full"
            />
          </div>
        </template>

        <!-- IVR_MENU -->
        <template v-else-if="selectedNode.type === 'IVR_MENU'">
          <div class="space-y-2">
            <label class="pbx-label">{{ t('flow.inspector.greetingAudio') }}</label>
            <select
              :value="selectedNode.config.greetingAudioId ?? ''"
              class="pbx-input"
              @change="patchConfig({ greetingAudioId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectAudio') }}</option>
              <option v-for="audio in announcementFiles" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="selectedNode.config.greetingAudioId != null"
              :src="pbxApi.audioStreamUrl(selectedNode.config.greetingAudioId)"
              class="w-full"
            />
          </div>

          <div class="space-y-2">
            <label class="pbx-label">{{ t('flow.inspector.invalidAudio') }}</label>
            <select
              :value="selectedNode.config.invalidAudioId ?? ''"
              class="pbx-input"
              @change="patchConfig({ invalidAudioId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectAudio') }}</option>
              <option v-for="audio in announcementFiles" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="selectedNode.config.invalidAudioId != null"
              :src="pbxApi.audioStreamUrl(selectedNode.config.invalidAudioId)"
              class="w-full"
            />
          </div>

          <div class="space-y-2">
            <label class="pbx-label">{{ t('flow.inspector.timeoutAudio') }}</label>
            <select
              :value="selectedNode.config.timeoutAudioId ?? ''"
              class="pbx-input"
              @change="patchConfig({ timeoutAudioId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectAudio') }}</option>
              <option v-for="audio in announcementFiles" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="selectedNode.config.timeoutAudioId != null"
              :src="pbxApi.audioStreamUrl(selectedNode.config.timeoutAudioId)"
              class="w-full"
            />
          </div>

          <div class="grid grid-cols-2 gap-3">
            <div>
              <label class="pbx-label">{{ t('ivr.fields.timeoutSeconds') }}</label>
              <input
                :value="selectedNode.config.timeoutSeconds ?? 10"
                type="number"
                min="2"
                max="60"
                class="pbx-input font-mono tabular-nums"
                @input="patchConfig({ timeoutSeconds: toClampedNumber(($event.target as HTMLInputElement).value, 2, 60, 10) })"
              />
            </div>
            <div>
              <label class="pbx-label">{{ t('ivr.fields.maxRetries') }}</label>
              <input
                :value="selectedNode.config.maxRetries ?? 3"
                type="number"
                min="1"
                max="10"
                class="pbx-input font-mono tabular-nums"
                @input="patchConfig({ maxRetries: toClampedNumber(($event.target as HTMLInputElement).value, 1, 10, 3) })"
              />
            </div>
          </div>

          <label class="flex items-center gap-2 text-xs text-ink">
            <input
              :checked="Boolean(selectedNode.config.directDialExtensions)"
              type="checkbox"
              class="h-4 w-4 accent-emerald-600"
              @change="patchConfig({ directDialExtensions: ($event.target as HTMLInputElement).checked })"
            />
            {{ t('flow.inspector.directDial') }}
          </label>

          <div class="space-y-2">
            <div class="flex items-center justify-between">
              <label class="pbx-label mb-0">{{ t('flow.inspector.ivrBranches') }}</label>
              <button
                type="button"
                class="pbx-btn pbx-btn-secondary h-7 px-2 text-xs"
                :disabled="!canAddIvrBranch"
                @click="addIvrBranch"
              >
                <Plus class="h-3.5 w-3.5" />
                {{ t('flow.inspector.addBranch') }}
              </button>
            </div>
            <p v-if="!selectedNode.config.ivrBranches?.length" class="text-xs text-ink-subtle">
              {{ t('flow.inspector.noBranches') }}
            </p>
            <div v-else class="space-y-1.5">
              <div
                v-for="(branch, idx) in selectedNode.config.ivrBranches"
                :key="`${idx}-${branch.digit}`"
                class="flex items-center gap-1.5"
              >
                <select
                  :value="branch.digit"
                  class="pbx-input w-16 px-2 font-mono text-xs"
                  :aria-label="t('flow.inspector.branchDigit')"
                  @change="updateIvrBranch(idx, { digit: ($event.target as HTMLSelectElement).value })"
                >
                  <option
                    v-for="digit in ALLOWED_IVR_DIGITS"
                    :key="digit"
                    :value="digit"
                    :disabled="digit !== branch.digit && usedIvrDigits.has(digit)"
                  >
                    {{ digit }}
                  </option>
                </select>
                <input
                  :value="branch.label"
                  type="text"
                  class="pbx-input flex-1 text-xs"
                  :placeholder="t('flow.inspector.branchLabelPlaceholder')"
                  :aria-label="t('flow.inspector.branchLabel')"
                  @input="updateIvrBranch(idx, { label: ($event.target as HTMLInputElement).value })"
                />
                <button
                  type="button"
                  class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600"
                  :aria-label="t('common.remove')"
                  @click="removeIvrBranch(idx)"
                >
                  <X class="h-3.5 w-3.5" />
                </button>
              </div>
            </div>
          </div>
        </template>

        <!-- TIME_CONDITION -->
        <template v-else-if="selectedNode.type === 'TIME_CONDITION'">
          <div>
            <label class="pbx-label">{{ t('timeConditions.conditions.timeGroup') }}</label>
            <select
              :value="selectedNode.config.timeGroupId ?? ''"
              class="pbx-input"
              @change="patchConfig({ timeGroupId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectTimeGroup') }}</option>
              <option v-for="tg in refsData.timeGroups" :key="tg.id" :value="tg.id">
                {{ tg.name }}
              </option>
            </select>
          </div>

          <label class="flex items-center gap-2 text-xs text-ink">
            <input
              :checked="selectedNode.config.useHolidays ?? true"
              type="checkbox"
              class="h-4 w-4 accent-emerald-600"
              @change="patchConfig({ useHolidays: ($event.target as HTMLInputElement).checked })"
            />
            {{ t('flow.inspector.useHolidays') }}
          </label>

          <div>
            <label class="pbx-label">{{ t('flow.inspector.manualOverride') }}</label>
            <select
              :value="selectedNode.config.manualOverride ?? 'AUTO'"
              class="pbx-input"
              @change="patchConfig({ manualOverride: ($event.target as HTMLSelectElement).value })"
            >
              <option value="AUTO">{{ t('status.auto') }}</option>
              <option value="FORCE_OPEN">{{ t('status.forceOpen') }}</option>
              <option value="FORCE_CLOSED">{{ t('status.forceClosed') }}</option>
            </select>
          </div>
        </template>

        <!-- EXTENSION -->
        <template v-else-if="selectedNode.type === 'EXTENSION'">
          <div>
            <label class="pbx-label">{{ t('flow.nodeTypes.EXTENSION') }}</label>
            <select
              :value="selectedNode.config.extensionId ?? ''"
              class="pbx-input"
              @change="patchConfig({ extensionId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectExtension') }}</option>
              <option v-for="ext in refsData.extensions" :key="ext.id" :value="ext.id">
                {{ ext.number }} — {{ ext.name }}
              </option>
            </select>
          </div>

          <div>
            <label class="pbx-label">{{ t('flow.inspector.ringTimeout') }}</label>
            <input
              :value="selectedNode.config.ringTimeout ?? 30"
              type="number"
              min="5"
              max="180"
              class="pbx-input font-mono tabular-nums"
              @input="patchConfig({ ringTimeout: toClampedNumber(($event.target as HTMLInputElement).value, 5, 180, 30) })"
            />
          </div>

          <div>
            <label class="pbx-label">{{ t('flow.inspector.ringMusicMode') }}</label>
            <select
              :value="selectedNode.config.ringMusicMode ?? 'RINGBACK'"
              class="pbx-input"
              @change="patchConfig({ ringMusicMode: ($event.target as HTMLSelectElement).value })"
            >
              <option value="RINGBACK">{{ t('ringGroups.fields.ringMusicModes.RINGBACK') }}</option>
              <option value="MOH">{{ t('ringGroups.fields.ringMusicModes.MOH') }}</option>
            </select>
          </div>

          <div v-if="selectedNode.config.ringMusicMode === 'MOH'">
            <label class="pbx-label">{{ t('ringGroups.fields.mohClass') }}</label>
            <select
              :value="selectedNode.config.mohClass ?? 'default'"
              class="pbx-input"
              @change="patchConfig({ mohClass: ($event.target as HTMLSelectElement).value })"
            >
              <option value="default">default</option>
              <option
                v-for="moh in refsData.mohClasses.filter((m) => m.name !== 'default')"
                :key="moh.id"
                :value="moh.name"
              >
                {{ moh.name }}
              </option>
            </select>
          </div>
        </template>

        <!-- QUEUE -->
        <template v-else-if="selectedNode.type === 'QUEUE'">
          <div>
            <label class="pbx-label">{{ t('flow.nodeTypes.QUEUE') }}</label>
            <select
              :value="selectedNode.config.queueId ?? ''"
              class="pbx-input"
              @change="patchConfig({ queueId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectQueue') }}</option>
              <option v-for="q in refsData.queues" :key="q.id" :value="q.id">
                {{ q.number }} — {{ q.name }}
              </option>
            </select>
          </div>
        </template>

        <!-- VOICEMAIL -->
        <template v-else-if="selectedNode.type === 'VOICEMAIL'">
          <div>
            <label class="pbx-label">{{ t('flow.nodeTypes.EXTENSION') }}</label>
            <select
              :value="selectedNode.config.extensionId ?? ''"
              class="pbx-input"
              @change="patchConfig({ extensionId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectExtension') }}</option>
              <option v-for="ext in refsData.extensions" :key="ext.id" :value="ext.id">
                {{ ext.number }} — {{ ext.name }}
              </option>
            </select>
            <div v-if="selectedVoicemailExt" class="mt-2 space-y-2">
              <StatusBadge
                :label="
                  selectedVoicemailExt.voicemailEnabled
                    ? t('flow.inspector.voicemailEnabled')
                    : t('flow.inspector.voicemailDisabled')
                "
                :tone="selectedVoicemailExt.voicemailEnabled ? 'emerald' : 'amber'"
                dot
              />
              <p
                v-if="!selectedVoicemailExt.voicemailEnabled"
                class="rounded-lg border border-amber-200 bg-amber-50 px-2.5 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
              >
                {{ t('flow.inspector.voicemailDisabledWarning') }}
              </p>
            </div>
          </div>

          <div>
            <label class="pbx-label">{{ t('flow.inspector.voicemailGreeting') }}</label>
            <select
              :value="selectedNode.config.voicemailGreeting ?? 'SKIP'"
              class="pbx-input"
              @change="patchConfig({ voicemailGreeting: ($event.target as HTMLSelectElement).value })"
            >
              <option value="SKIP">{{ t('flow.inspector.voicemailGreetings.SKIP') }}</option>
              <option value="UNAVAILABLE">{{ t('flow.inspector.voicemailGreetings.UNAVAILABLE') }}</option>
              <option value="BUSY">{{ t('flow.inspector.voicemailGreetings.BUSY') }}</option>
            </select>
          </div>
        </template>

        <!-- CONFERENCE -->
        <template v-else-if="selectedNode.type === 'CONFERENCE'">
          <div>
            <label class="pbx-label">{{ t('flow.nodeTypes.CONFERENCE') }}</label>
            <select
              :value="selectedNode.config.conferenceId ?? ''"
              class="pbx-input"
              @change="patchConfig({ conferenceId: toNullableId(($event.target as HTMLSelectElement).value) })"
            >
              <option value="">{{ t('flow.inspector.selectConference') }}</option>
              <option v-for="conf in refsData.conferences" :key="conf.id" :value="conf.id">
                {{ conf.number }} — {{ conf.name }}
              </option>
            </select>
          </div>
        </template>

        <!-- EXTERNAL -->
        <template v-else-if="selectedNode.type === 'EXTERNAL'">
          <div>
            <label class="pbx-label">{{ t('flow.inspector.externalNumber') }}</label>
            <input
              :value="selectedNode.config.externalNumber ?? ''"
              type="text"
              class="pbx-input font-mono text-xs"
              :placeholder="t('destinations.externalPlaceholder')"
              @input="patchConfig({ externalNumber: ($event.target as HTMLInputElement).value })"
            />
            <p class="pbx-hint">{{ t('destinations.externalHint') }}</p>
          </div>
        </template>

        <!-- END -->
        <template v-else-if="selectedNode.type === 'END'">
          <div>
            <label class="pbx-label">{{ t('flow.inspector.endAction') }}</label>
            <select
              :value="selectedNode.config.endAction ?? 'HANGUP'"
              class="pbx-input"
              @change="patchConfig({ endAction: ($event.target as HTMLSelectElement).value })"
            >
              <option value="HANGUP">{{ t('flow.inspector.endActions.HANGUP') }}</option>
              <option value="BUSY">{{ t('flow.inspector.endActions.BUSY') }}</option>
            </select>
          </div>
        </template>

        <!-- Outgoing connections -->
        <section v-if="nodePorts.length > 0" class="border-t border-line pt-4">
          <h3 class="mb-2 text-xs font-semibold text-ink">{{ t('flow.inspector.outgoing') }}</h3>
          <ul class="space-y-1.5">
            <li
              v-for="port in nodePorts"
              :key="port.id"
              class="flex items-center justify-between gap-2 rounded-lg border border-line bg-canvas px-2.5 py-2 text-xs"
            >
              <span class="flex min-w-0 items-center gap-1.5 font-medium text-ink">
                <span class="h-1.5 w-1.5 shrink-0 rounded-full" :class="FLOW_PORT_DOT_CLASS[port.tone]" />
                <span class="truncate">{{ port.label }}</span>
              </span>
              <span v-if="edgeForPort(port.id)" class="flex min-w-0 items-center gap-1.5 text-ink-muted">
                <span class="max-w-[110px] truncate">{{ nodeLabelMap.get(edgeForPort(port.id)!.target) ?? edgeForPort(port.id)!.target }}</span>
                <button
                  type="button"
                  class="rounded p-0.5 text-ink-subtle hover:bg-subtle hover:text-rose-600"
                  :aria-label="t('flow.inspector.removeConnection')"
                  @click="emit('removeEdge', edgeForPort(port.id)!.id)"
                >
                  <Unlink class="h-3.5 w-3.5" />
                </button>
              </span>
              <span v-else class="text-ink-subtle">{{ t('flow.inspector.notConnected') }}</span>
            </li>
          </ul>
        </section>
      </div>

      <div class="border-t border-line p-3">
        <button
          type="button"
          class="pbx-btn pbx-btn-secondary w-full text-xs text-rose-600 hover:border-rose-300 hover:bg-rose-50 dark:text-rose-400 dark:hover:border-rose-500/40 dark:hover:bg-rose-500/10"
          @click="emit('deleteNode', selectedNode.id)"
        >
          <Trash2 class="h-3.5 w-3.5" />
          {{ t('flow.inspector.deleteNode') }}
        </button>
      </div>
    </template>
  </aside>
</template>
