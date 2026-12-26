<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { PhoneIncoming, PhoneOff } from 'lucide-vue-next'
import { useWebRtcSoftphone } from '@/composables/useWebRtcSoftphone'

const { t } = useI18n()
const { store, answerCall, rejectCall } = useWebRtcSoftphone()
</script>

<template>
  <Transition name="pbx-toast">
    <div
      v-if="store.hasIncomingCall && !store.drawerOpen"
      role="alert"
      class="fixed top-16 right-4 z-50 flex w-[calc(100%-2rem)] max-w-sm items-center justify-between gap-3 rounded-xl border border-amber-300 bg-surface px-4 py-3 shadow-[0_18px_36px_-10px_rgba(0,0,0,0.24)] dark:border-amber-500/40"
    >
      <div class="flex min-w-0 items-center gap-3">
        <div class="flex h-9 w-9 shrink-0 items-center justify-center rounded-full border border-amber-200 bg-amber-50 text-amber-600 dark:border-amber-500/30 dark:bg-amber-500/15 dark:text-amber-300">
          <PhoneIncoming class="h-4 w-4 animate-bounce" />
        </div>
        <div class="min-w-0">
          <p class="text-xs font-medium text-amber-700 dark:text-amber-300">
            {{ t('softphone.incomingTitle') }}
          </p>
          <p class="truncate font-mono text-sm font-medium text-ink tabular-nums">
            {{ store.remoteDisplayName || store.remoteParty || '—' }}
          </p>
        </div>
      </div>
      <div class="flex shrink-0 items-center gap-1.5">
        <button
          type="button"
          class="pbx-btn pbx-btn-danger h-8 w-8 p-0"
          :title="t('softphone.reject')"
          :aria-label="t('softphone.reject')"
          @click="rejectCall"
        >
          <PhoneOff class="h-3.5 w-3.5" />
        </button>
        <button
          type="button"
          class="pbx-btn pbx-btn-primary h-8 px-3 text-xs"
          @click="answerCall"
        >
          {{ t('softphone.answer') }}
        </button>
      </div>
    </div>
  </Transition>
</template>
