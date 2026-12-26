<script setup lang="ts">
import { ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { RefreshCw, X } from 'lucide-vue-next'
import { useLiveStore } from '@/stores/live'
import { useToastStore } from '@/stores/toast'

const { t } = useI18n()
const live = useLiveStore()
const toast = useToastStore()
const applying = ref(false)

async function applyNow(): Promise<void> {
  if (applying.value) return
  applying.value = true
  try {
    await live.applyConfig()
    toast.success(t('topbar.applySuccess'))
  } catch (error) {
    toast.error(error instanceof Error ? error.message : t('topbar.applyFailed'))
  } finally {
    applying.value = false
  }
}
</script>

<template>
  <Transition name="pbx-toast">
    <div
      v-if="live.showPendingBanner"
      class="fixed bottom-5 left-1/2 z-30 flex w-max max-w-[calc(100vw-2rem)] -translate-x-1/2 flex-wrap items-center justify-center gap-3 rounded-xl border border-amber-200 bg-surface px-4 py-2.5 shadow-[0_16px_36px_-10px_rgba(0,0,0,0.2)] sm:flex-nowrap dark:border-amber-500/30"
    >
      <span class="h-2 w-2 shrink-0 rounded-full bg-amber-500" />
      <p class="text-sm leading-snug text-ink">
        {{ t('common.unsavedHint') }}
      </p>
      <button
        type="button"
        class="pbx-btn pbx-btn-primary h-7 px-3 text-xs"
        :disabled="applying"
        @click="applyNow"
      >
        <RefreshCw class="h-3 w-3" :class="applying ? 'animate-spin' : ''" />
        {{ applying ? t('common.applying') : t('common.apply') }}
      </button>
      <button
        type="button"
        class="rounded p-1 text-ink-subtle hover:bg-subtle hover:text-ink"
        :aria-label="t('topbar.dismiss')"
        @click="live.dismissBanner()"
      >
        <X class="h-3.5 w-3.5" />
      </button>
    </div>
  </Transition>
</template>
