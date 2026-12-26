<script setup lang="ts">
import { onBeforeUnmount, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { AlertTriangle } from 'lucide-vue-next'
import { useConfirm } from '@/composables/useConfirm'

const { t } = useI18n()
const { state, accept, dismiss } = useConfirm()

function onKeyDown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && state.open) {
    event.stopPropagation()
    dismiss()
  }
}

watch(
  () => state.open,
  (isOpen) => {
    if (isOpen) {
      window.addEventListener('keydown', onKeyDown)
    } else {
      window.removeEventListener('keydown', onKeyDown)
    }
  },
)

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeyDown)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="pbx-fade">
      <div
        v-if="state.open"
        class="fixed inset-0 z-[60] flex items-center justify-center bg-zinc-950/40 p-4 dark:bg-black/65 backdrop-blur-[1px]"
        @click.self="dismiss"
      >
        <div
          role="alertdialog"
          aria-modal="true"
          :aria-label="state.title"
          class="w-full max-w-md rounded-xl border border-line bg-surface p-6 shadow-[0_24px_48px_-12px_rgba(0,0,0,0.28)]"
        >
          <div class="flex items-start gap-3.5">
            <div
              class="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border"
              :class="
                state.danger
                  ? 'border-rose-200 bg-rose-50 text-rose-600 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-400'
                  : 'border-amber-200 bg-amber-50 text-amber-600 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-400'
              "
            >
              <AlertTriangle class="h-4.5 w-4.5" />
            </div>
            <div class="min-w-0 flex-1">
              <h3 class="text-sm font-semibold text-ink">{{ state.title }}</h3>
              <p class="mt-1.5 text-sm leading-relaxed text-ink-muted">{{ state.message }}</p>
            </div>
          </div>
          <div class="mt-6 flex items-center justify-end gap-2">
            <button type="button" class="pbx-btn pbx-btn-secondary" @click="dismiss">
              {{ state.cancelLabel || t('common.cancel') }}
            </button>
            <button
              type="button"
              class="pbx-btn"
              :class="state.danger ? 'pbx-btn-danger' : 'pbx-btn-primary'"
              @click="accept"
            >
              {{ state.confirmLabel || t('common.confirm') }}
            </button>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
