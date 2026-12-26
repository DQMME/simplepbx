<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import type { CallFlowNodeType } from '@/types/pbx'
import { FLOW_DRAG_MIME, FLOW_NODE_META } from '@/components/flow/flowNodeMeta'

const emit = defineEmits<{
  add: [type: CallFlowNodeType]
}>()

const { t } = useI18n()

interface PaletteGroup {
  key: string
  types: CallFlowNodeType[]
}

const groups: PaletteGroup[] = [
  {
    key: 'control',
    types: ['TIME_CONDITION', 'AVAILABILITY_CHECK', 'IVR_MENU'],
  },
  {
    key: 'targets',
    types: ['RING_GROUP', 'EXTENSION', 'QUEUE', 'CONFERENCE', 'EXTERNAL'],
  },
  {
    key: 'audioEnd',
    types: ['ANNOUNCEMENT', 'VOICEMAIL', 'END'],
  },
]

function onDragStart(event: DragEvent, type: CallFlowNodeType): void {
  if (!event.dataTransfer) return
  event.dataTransfer.setData(FLOW_DRAG_MIME, type)
  event.dataTransfer.setData('text/plain', type)
  event.dataTransfer.effectAllowed = 'copy'
}
</script>

<template>
  <aside
    class="flex h-full w-56 shrink-0 flex-col border-r border-line bg-surface"
    :aria-label="t('flow.palette')"
  >
    <div class="border-b border-line px-3.5 py-2.5">
      <h2 class="text-xs font-semibold text-ink">{{ t('flow.palette') }}</h2>
    </div>

    <div class="flex-1 space-y-4 overflow-y-auto p-3">
      <section v-for="group in groups" :key="group.key" class="space-y-1.5">
        <h3 class="px-1 text-[11px] font-medium text-ink-subtle">
          {{ t(`flow.paletteGroups.${group.key}`) }}
        </h3>
        <div class="space-y-1">
          <button
            v-for="type in group.types"
            :key="type"
            type="button"
            draggable="true"
            class="group flex w-full cursor-grab items-center gap-2.5 rounded-lg border border-transparent bg-transparent px-2 py-2 text-left transition-colors hover:border-line hover:bg-subtle active:cursor-grabbing"
            @dragstart="onDragStart($event, type)"
            @click="emit('add', type)"
          >
            <span
              class="flex h-7 w-7 shrink-0 items-center justify-center rounded-md border"
              :class="FLOW_NODE_META[type].badgeClass"
            >
              <component
                :is="FLOW_NODE_META[type].icon"
                class="h-3.5 w-3.5"
                :class="FLOW_NODE_META[type].iconClass"
              />
            </span>
            <span class="min-w-0 flex-1">
              <span class="block truncate text-xs font-medium text-ink">
                {{ t(`flow.nodeTypes.${type}`) }}
              </span>
              <span class="block truncate text-[11px] text-ink-subtle">
                {{ t(`flow.nodeDescriptions.${type}`) }}
              </span>
            </span>
          </button>
        </div>
      </section>
    </div>

    <div class="border-t border-line bg-canvas/60 px-3.5 py-2.5 text-[11px] leading-snug text-ink-subtle">
      {{ t('flow.paletteHint') }}
    </div>
  </aside>
</template>
