<script setup lang="ts">
import { computed, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  Phone,
  PhoneOff,
  PhoneIncoming,
  Mic,
  MicOff,
  Pause,
  Play,
  Delete,
} from 'lucide-vue-next'
import SlideOver from '@/components/common/SlideOver.vue'
import StatusBadge, { type BadgeTone } from '@/components/common/StatusBadge.vue'
import { usePbxStore } from '@/stores/pbx'
import { useWebRtcSoftphone } from '@/composables/useWebRtcSoftphone'
import { formatDuration } from '@/utils/format'

const { t } = useI18n()
const pbx = usePbxStore()
const {
  store,
  registerExtension,
  disconnect,
  makeCall,
  answerCall,
  rejectCall,
  hangup,
  toggleMute,
  toggleHold,
  sendDigit,
  backspace,
} = useWebRtcSoftphone()

const KEYPAD = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '*', '0', '#']

watch(
  () => pbx.webrtcExtensions,
  (list) => {
    if (store.selectedExtensionId == null && list.length > 0) {
      store.selectedExtensionId = list[0]?.id ?? null
    }
  },
  { immediate: true },
)

const statusBadge = computed<{ label: string; tone: BadgeTone; pulse: boolean }>(() => {
  switch (store.registrationState) {
    case 'registered':
      return { label: t('status.registered'), tone: 'emerald', pulse: false }
    case 'connecting':
      return { label: t('status.connecting'), tone: 'amber', pulse: true }
    case 'error':
      return { label: t('status.error'), tone: 'rose', pulse: false }
    default:
      return { label: t('status.disconnected'), tone: 'zinc', pulse: false }
  }
})

function onToggleRegistration(): void {
  if (store.isRegistered || store.registrationState === 'connecting') {
    disconnect()
  } else if (store.selectedExtensionId != null) {
    void registerExtension(store.selectedExtensionId)
  }
}

function onSubmitCall(): void {
  if (store.isInCall) {
    hangup()
    return
  }
  makeCall()
}
</script>

<template>
  <SlideOver
    :open="store.drawerOpen"
    :title="t('softphone.title')"
    width-class="max-w-sm"
    @close="store.closeDrawer()"
  >
    <div class="flex flex-col gap-5">
      <!-- Registration panel -->
      <div class="rounded-lg border border-line bg-canvas p-3.5">
        <div class="flex items-center justify-between gap-2">
          <span class="text-xs font-medium text-ink-muted">{{ t('softphone.extension') }}</span>
          <StatusBadge
            :label="statusBadge.label"
            :tone="statusBadge.tone"
            dot
            :pulse="statusBadge.pulse"
          />
        </div>

        <div v-if="pbx.webrtcExtensions.length" class="mt-2.5 flex items-center gap-2">
          <select
            v-model="store.selectedExtensionId"
            class="pbx-input flex-1 font-mono text-xs"
            :disabled="store.isRegistered || store.registrationState === 'connecting'"
          >
            <option v-for="ext in pbx.webrtcExtensions" :key="ext.id" :value="ext.id">
              {{ ext.number }} — {{ ext.name }}
            </option>
          </select>
          <button
            type="button"
            class="pbx-btn h-9 shrink-0 px-3 text-xs"
            :class="
              store.isRegistered || store.registrationState === 'connecting'
                ? 'pbx-btn-secondary'
                : 'pbx-btn-primary'
            "
            :disabled="store.selectedExtensionId == null"
            @click="onToggleRegistration"
          >
            {{
              store.isRegistered || store.registrationState === 'connecting'
                ? t('softphone.unregister')
                : t('softphone.register')
            }}
          </button>
        </div>
        <p v-else class="mt-2 text-xs text-ink-muted">
          {{ t('softphone.noExtensions') }}
        </p>

        <p v-if="store.errorMessage" class="mt-2 text-xs text-rose-600 dark:text-rose-400">
          {{ store.errorMessage }}
        </p>
      </div>

      <!-- Incoming call card -->
      <div
        v-if="store.hasIncomingCall"
        class="rounded-lg border border-amber-300 bg-amber-50 p-4 text-center dark:border-amber-500/40 dark:bg-amber-500/10"
      >
        <div class="mx-auto flex h-10 w-10 items-center justify-center rounded-full border border-amber-300 bg-surface text-amber-600 dark:border-amber-500/40 dark:text-amber-300">
          <PhoneIncoming class="h-5 w-5 animate-bounce" />
        </div>
        <p class="mt-2 text-xs font-medium text-amber-800 dark:text-amber-300">
          {{ t('softphone.incomingTitle') }}
        </p>
        <p class="mt-1 font-mono text-lg font-semibold text-ink tabular-nums">
          {{ store.remoteDisplayName || store.remoteParty || '—' }}
        </p>
        <p v-if="store.remoteDisplayName && store.remoteParty" class="font-mono text-xs text-ink-muted tabular-nums">
          {{ store.remoteParty }}
        </p>
        <div class="mt-4 grid grid-cols-2 gap-2">
          <button type="button" class="pbx-btn pbx-btn-danger" @click="rejectCall">
            <PhoneOff class="h-4 w-4" />
            {{ t('softphone.reject') }}
          </button>
          <button type="button" class="pbx-btn pbx-btn-primary" @click="answerCall">
            <Phone class="h-4 w-4" />
            {{ t('softphone.answer') }}
          </button>
        </div>
      </div>

      <!-- Active / outgoing call card -->
      <div
        v-else-if="store.callState === 'active' || store.callState === 'outgoing' || store.callState === 'ended'"
        class="rounded-lg border border-line bg-canvas p-4 text-center"
      >
        <p class="text-xs font-medium text-ink-muted">
          {{
            store.callState === 'outgoing'
              ? t('softphone.calling')
              : store.callState === 'ended'
                ? t('softphone.ended')
                : t('softphone.inCall')
          }}
        </p>
        <p class="mt-1 font-mono text-lg font-semibold text-ink tabular-nums">
          {{ store.remoteDisplayName || store.remoteParty || '—' }}
        </p>
        <p class="mt-1 font-mono text-sm text-emerald-600 tabular-nums dark:text-emerald-400">
          {{ formatDuration(store.callDurationSeconds) }}
        </p>

        <div v-if="store.callState === 'active'" class="mt-4 grid grid-cols-2 gap-2">
          <button
            type="button"
            class="pbx-btn text-xs"
            :class="store.muted ? 'pbx-btn-danger' : 'pbx-btn-secondary'"
            @click="toggleMute"
          >
            <MicOff v-if="store.muted" class="h-3.5 w-3.5" />
            <Mic v-else class="h-3.5 w-3.5" />
            {{ store.muted ? t('softphone.unmute') : t('softphone.mute') }}
          </button>
          <button
            type="button"
            class="pbx-btn text-xs"
            :class="store.onHold ? 'border border-amber-300 bg-amber-50 text-amber-800 dark:border-amber-500/40 dark:bg-amber-500/15 dark:text-amber-300' : 'pbx-btn-secondary'"
            @click="toggleHold"
          >
            <Play v-if="store.onHold" class="h-3.5 w-3.5" />
            <Pause v-else class="h-3.5 w-3.5" />
            {{ store.onHold ? t('softphone.resume') : t('softphone.hold') }}
          </button>
        </div>

        <button
          v-if="store.callState !== 'ended'"
          type="button"
          class="pbx-btn pbx-btn-danger mt-3 w-full"
          @click="hangup"
        >
          <PhoneOff class="h-4 w-4" />
          {{ t('softphone.hangup') }}
        </button>
      </div>

      <!-- Dial input -->
      <form class="flex items-center gap-2" @submit.prevent="onSubmitCall">
        <div class="relative flex-1">
          <input
            v-model="store.dialString"
            type="text"
            class="pbx-input pr-9 font-mono text-base tabular-nums"
            :placeholder="t('softphone.dialPlaceholder')"
            autocomplete="off"
          />
          <button
            v-if="store.dialString"
            type="button"
            class="absolute inset-y-0 right-1.5 flex items-center rounded px-1 text-ink-subtle hover:text-ink"
            :aria-label="t('softphone.backspace')"
            @click="backspace"
          >
            <Delete class="h-4 w-4" />
          </button>
        </div>
      </form>
      <p class="-mt-3 text-xs text-ink-subtle">
        {{ t('softphone.dialHint') }}
      </p>

      <!-- Keypad grid -->
      <div class="grid grid-cols-3 gap-2">
        <button
          v-for="digit in KEYPAD"
          :key="digit"
          type="button"
          class="flex h-12 items-center justify-center rounded-lg border border-line bg-surface font-mono text-lg font-medium text-ink transition-colors hover:border-line-strong hover:bg-subtle active:scale-[0.97]"
          @click="sendDigit(digit)"
        >
          {{ digit }}
        </button>
      </div>

      <p class="text-center text-xs text-ink-subtle">
        {{ t('softphone.dtmfHint') }}
      </p>

      <!-- Primary Call Button -->
      <button
        v-if="!store.isInCall && !store.hasIncomingCall && store.callState !== 'ended'"
        type="button"
        class="pbx-btn pbx-btn-primary h-11 w-full text-sm"
        :disabled="!store.isRegistered || !store.dialString.trim()"
        @click="makeCall()"
      >
        <Phone class="h-4 w-4" />
        {{ t('softphone.call') }}
      </button>
    </div>
  </SlideOver>
</template>
