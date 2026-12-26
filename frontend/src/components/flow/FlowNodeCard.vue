<script setup lang="ts">
import { computed, nextTick, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { Handle, Position, useVueFlow } from '@vue-flow/core'
import { AlertCircle, AlertTriangle } from 'lucide-vue-next'
import type { CallFlowNode } from '@/types/pbx'
import {
  getNodeOutputPorts,
  resolveNodeSummary,
  type CallFlowRefs,
  type FlowValidationIssue,
} from '@/utils/callFlow'
import { FLOW_NODE_META, FLOW_PORT_DOT_CLASS } from '@/components/flow/flowNodeMeta'

export interface FlowNodeCardData {
  node: CallFlowNode
  refs: CallFlowRefs
  issues: FlowValidationIssue[]
}

const props = defineProps<{
  id: string
  data: FlowNodeCardData
  selected?: boolean
}>()

const { t } = useI18n()
const { updateNodeInternals } = useVueFlow()

const meta = computed(() => FLOW_NODE_META[props.data.node.type])
const ports = computed(() => getNodeOutputPorts(props.data.node, t))
const summary = computed(() => resolveNodeSummary(props.data.node, props.data.refs, t))

const errorCount = computed(() => props.data.issues.filter((i) => i.severity === 'error').length)
const warningCount = computed(() => props.data.issues.filter((i) => i.severity === 'warning').length)

const portSignature = computed(() => ports.value.map((p) => p.id).join('|'))

watch(portSignature, () => {
  void nextTick(() => {
    updateNodeInternals([props.id])
  })
})

const cardStyle = computed(() => {
  const count = ports.value.length
  if (count > 3) {
    const computedWidth = Math.min(540, 252 + (count - 3) * 58)
    return { width: `${computedWidth}px` }
  }
  return { width: '252px' }
})

const borderClass = computed(() => {
  if (props.selected) {
    return 'border-emerald-500 ring-2 ring-emerald-500/60 shadow-md'
  }
  if (errorCount.value > 0) {
    return 'border-rose-400 dark:border-rose-500/60 hover:border-rose-500'
  }
  if (warningCount.value > 0) {
    return 'border-amber-400 dark:border-amber-500/60 hover:border-amber-500'
  }
  return 'border-line hover:border-line-strong'
})

const firstIssueMessage = computed(() => props.data.issues[0]?.message ?? '')
</script>

<template>
  <div
    class="relative rounded-xl border bg-surface text-ink shadow-xs transition-[border-color,box-shadow] select-none"
    :class="borderClass"
    :style="cardStyle"
  >
    <Handle
      v-if="data.node.type !== 'START'"
      type="target"
      :position="Position.Top"
      class="pbx-flow-handle pbx-flow-handle-target"
    />

    <div class="flex items-start gap-2.5 p-3">
      <div
        class="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border"
        :class="meta.badgeClass"
      >
        <component :is="meta.icon" class="h-4 w-4" :class="meta.iconClass" />
      </div>

      <div class="min-w-0 flex-1">
        <div class="flex items-center justify-between gap-1.5">
          <h3 class="truncate text-[13px] font-semibold leading-5 text-ink" :title="data.node.label">
            {{ data.node.label }}
          </h3>

          <span
            v-if="errorCount > 0"
            class="inline-flex shrink-0 items-center gap-0.5 rounded-full border border-rose-200 bg-rose-50 px-1.5 py-0.5 text-[10px] font-semibold text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-300"
            :title="firstIssueMessage"
          >
            <AlertCircle class="h-2.5 w-2.5" />
            <span class="font-mono tabular-nums">{{ errorCount }}</span>
          </span>
          <span
            v-else-if="warningCount > 0"
            class="inline-flex shrink-0 items-center gap-0.5 rounded-full border border-amber-200 bg-amber-50 px-1.5 py-0.5 text-[10px] font-semibold text-amber-700 dark:border-amber-500/30 dark:bg-amber-500/15 dark:text-amber-300"
            :title="firstIssueMessage"
          >
            <AlertTriangle class="h-2.5 w-2.5" />
            <span class="font-mono tabular-nums">{{ warningCount }}</span>
          </span>
        </div>

        <p class="mt-0.5 line-clamp-2 text-xs leading-snug text-ink-muted" :title="summary">
          {{ summary }}
        </p>
      </div>
    </div>

    <div
      v-if="ports.length > 0"
      class="flex items-stretch justify-around gap-1.5 rounded-b-xl border-t border-line bg-canvas/70 px-2 pt-2 pb-2.5"
    >
      <div
        v-for="port in ports"
        :key="port.id"
        class="relative flex min-w-0 flex-1 items-center justify-center gap-1 rounded-md border border-line bg-surface px-1.5 py-1 text-[11px] font-medium text-ink-muted"
        :title="port.label"
      >
        <span
          class="h-1.5 w-1.5 shrink-0 rounded-full"
          :class="FLOW_PORT_DOT_CLASS[port.tone]"
        />
        <span class="truncate">{{ port.label }}</span>
        <Handle
          :id="port.id"
          type="source"
          :position="Position.Bottom"
          class="pbx-flow-handle pbx-flow-handle-source"
        />
      </div>
    </div>
  </div>
</template>
