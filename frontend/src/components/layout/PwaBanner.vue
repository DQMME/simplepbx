<script setup lang="ts">
import { useI18n } from 'vue-i18n'
import { RefreshCw, WifiOff, X } from 'lucide-vue-next'
import { usePwaStore } from '@/stores/pwa'
import { useSoftphoneStore } from '@/stores/softphone'

const { t } = useI18n()
const pwa = usePwaStore()
const softphone = useSoftphoneStore()
</script>

<template>
  <Teleport to="body">
    <div
      class="pointer-events-none fixed inset-x-4 bottom-4 z-[60] flex flex-col gap-2 sm:right-auto sm:left-4 sm:w-auto sm:max-w-sm"
      style="margin-bottom: env(safe-area-inset-bottom);"
    >
      <Transition name="pbx-toast">
        <div
          v-if="!pwa.isOnline"
          role="status"
          aria-live="polite"
          class="pointer-events-auto flex items-start gap-2.5 rounded-lg border border-amber-200 bg-surface px-3.5 py-2.5 text-sm text-ink shadow-[0_12px_28px_-8px_rgba(0,0,0,0.18)] dark:border-amber-500/30"
        >
          <WifiOff class="mt-0.5 h-4 w-4 shrink-0 text-amber-600 dark:text-amber-400" />
          <div class="min-w-0 flex-1">
            <p class="font-medium leading-5 text-ink">{{ t('pwa.offlineTitle') }}</p>
            <p class="text-xs leading-4 text-ink-muted">{{ t('pwa.offlineHint') }}</p>
          </div>
        </div>
      </Transition>

      <Transition name="pbx-toast">
        <div
          v-if="pwa.updateAvailable && !pwa.updateDismissed"
          role="status"
          aria-live="polite"
          class="pointer-events-auto flex items-start gap-2.5 rounded-lg border border-emerald-200 bg-surface px-3.5 py-3 text-sm text-ink shadow-[0_12px_28px_-8px_rgba(0,0,0,0.18)] dark:border-emerald-500/30"
        >
          <span class="mt-1.5 h-2 w-2 shrink-0 rounded-full bg-emerald-500" />
          <div class="min-w-0 flex-1 space-y-2">
            <div>
              <p class="font-medium leading-5 text-ink">{{ t('pwa.updateAvailable') }}</p>
              <p
                v-if="softphone.isInCall || softphone.hasIncomingCall"
                class="mt-0.5 text-xs leading-4 text-amber-700 dark:text-amber-300"
              >
                {{ t('pwa.updateActiveCallHint') }}
              </p>
            </div>
            <button
              type="button"
              class="pbx-btn pbx-btn-primary h-7 px-2.5 text-xs"
              :disabled="pwa.updating"
              @click="pwa.applyUpdate()"
            >
              <RefreshCw class="h-3 w-3 shrink-0" :class="pwa.updating ? 'animate-spin' : ''" />
              <span>{{ pwa.updating ? t('pwa.updating') : t('pwa.updateNow') }}</span>
            </button>
          </div>
          <button
            type="button"
            class="-mr-1 -mt-0.5 rounded p-1 text-ink-subtle hover:bg-subtle hover:text-ink"
            :aria-label="t('common.close')"
            @click="pwa.dismissUpdate()"
          >
            <X class="h-3.5 w-3.5 shrink-0" />
          </button>
        </div>
      </Transition>
    </div>
  </Teleport>
</template>
