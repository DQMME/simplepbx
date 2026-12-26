<script setup lang="ts">
import { computed } from 'vue'

export type BadgeTone = 'emerald' | 'amber' | 'rose' | 'zinc'

const props = withDefaults(
  defineProps<{
    label: string
    tone?: BadgeTone
    dot?: boolean
    pulse?: boolean
    mono?: boolean
  }>(),
  {
    tone: 'zinc',
    dot: false,
    pulse: false,
    mono: false,
  },
)

const containerClass = computed(() => {
  switch (props.tone) {
    case 'emerald':
      return 'bg-emerald-50 text-emerald-800 border-emerald-200 dark:bg-emerald-500/10 dark:text-emerald-300 dark:border-emerald-500/25'
    case 'amber':
      return 'bg-amber-50 text-amber-800 border-amber-200 dark:bg-amber-500/10 dark:text-amber-300 dark:border-amber-500/25'
    case 'rose':
      return 'bg-rose-50 text-rose-800 border-rose-200 dark:bg-rose-500/10 dark:text-rose-300 dark:border-rose-500/25'
    default:
      return 'bg-subtle text-ink-muted border-line'
  }
})

const dotClass = computed(() => {
  switch (props.tone) {
    case 'emerald':
      return 'bg-emerald-500'
    case 'amber':
      return 'bg-amber-500'
    case 'rose':
      return 'bg-rose-500'
    default:
      return 'bg-zinc-400 dark:bg-zinc-500'
  }
})
</script>

<template>
  <span
    class="inline-flex items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs font-medium leading-4 whitespace-nowrap"
    :class="[containerClass, mono ? 'font-mono tabular-nums' : '']"
  >
    <span v-if="dot" class="relative flex h-1.5 w-1.5 shrink-0">
      <span
        v-if="pulse"
        class="absolute inline-flex h-full w-full animate-ping rounded-full opacity-70"
        :class="dotClass"
      />
      <span class="relative inline-flex h-1.5 w-1.5 rounded-full" :class="dotClass" />
    </span>
    {{ label }}
  </span>
</template>
