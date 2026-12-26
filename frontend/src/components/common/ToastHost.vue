<script setup lang="ts">
import { CheckCircle2, AlertCircle, AlertTriangle, Info, X } from 'lucide-vue-next'
import { useI18n } from 'vue-i18n'
import { useToastStore, type ToastTone } from '@/stores/toast'

const toast = useToastStore()
const { t } = useI18n()

function iconFor(tone: ToastTone) {
  switch (tone) {
    case 'success':
      return CheckCircle2
    case 'error':
      return AlertCircle
    case 'warning':
      return AlertTriangle
    default:
      return Info
  }
}

function toneClass(tone: ToastTone): string {
  switch (tone) {
    case 'success':
      return 'border-emerald-200 dark:border-emerald-500/30'
    case 'error':
      return 'border-rose-200 dark:border-rose-500/30'
    case 'warning':
      return 'border-amber-200 dark:border-amber-500/30'
    default:
      return 'border-line'
  }
}

function iconColor(tone: ToastTone): string {
  switch (tone) {
    case 'success':
      return 'text-emerald-600 dark:text-emerald-400'
    case 'error':
      return 'text-rose-600 dark:text-rose-400'
    case 'warning':
      return 'text-amber-600 dark:text-amber-400'
    default:
      return 'text-ink-muted'
  }
}
</script>

<template>
  <Teleport to="body">
    <div
      aria-live="polite"
      aria-atomic="false"
      class="pointer-events-none fixed right-4 bottom-4 z-[70] flex w-full max-w-sm flex-col gap-2"
    >
      <TransitionGroup name="pbx-toast">
        <div
          v-for="item in toast.items"
          :key="item.id"
          role="status"
          class="pointer-events-auto flex items-start gap-2.5 rounded-lg border bg-surface px-3.5 py-2.5 text-sm text-ink shadow-[0_12px_28px_-8px_rgba(0,0,0,0.18)]"
          :class="toneClass(item.tone)"
        >
          <component :is="iconFor(item.tone)" class="mt-0.5 h-4 w-4 shrink-0" :class="iconColor(item.tone)" />
          <p class="min-w-0 flex-1 leading-5">{{ item.message }}</p>
          <button
            type="button"
            class="-mr-1 -mt-0.5 rounded p-1 text-ink-subtle hover:bg-subtle hover:text-ink"
            :aria-label="t('common.close')"
            @click="toast.remove(item.id)"
          >
            <X class="h-3.5 w-3.5" />
          </button>
        </div>
      </TransitionGroup>
    </div>
  </Teleport>
</template>
