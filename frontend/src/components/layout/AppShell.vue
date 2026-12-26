<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import Sidebar from '@/components/layout/Sidebar.vue'
import Topbar from '@/components/layout/Topbar.vue'
import PendingApplyBanner from '@/components/layout/PendingApplyBanner.vue'
import SoftphoneDrawer from '@/components/softphone/SoftphoneDrawer.vue'
import IncomingCallBanner from '@/components/softphone/IncomingCallBanner.vue'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useWebRtcSoftphone } from '@/composables/useWebRtcSoftphone'

const { t } = useI18n()
const route = useRoute()
const live = useLiveStore()
const pbx = usePbxStore()
const rtc = useWebRtcSoftphone()

const fullBleed = computed(() => Boolean(route.meta.fullBleed))
const mobileMenuOpen = ref(false)
const remoteAudioRef = ref<HTMLAudioElement | null>(null)

onMounted(() => {
  rtc.bindAudioElement(remoteAudioRef.value)
  live.connect()
  void pbx.loadReferenceData()
})

onBeforeUnmount(() => {
  live.disconnect()
  rtc.bindAudioElement(null)
})
</script>

<template>
  <a
    href="#main-content"
    class="sr-only focus:not-sr-only focus:fixed focus:top-2 focus:left-2 focus:z-[80] focus:rounded-md focus:bg-surface focus:px-3 focus:py-2 focus:text-sm focus:font-medium focus:text-ink focus:border focus:border-line"
  >
    {{ t('app.skipToContent') }}
  </a>

  <div
    class="flex bg-canvas text-ink"
    :class="fullBleed ? 'h-dvh overflow-hidden' : 'min-h-screen'"
  >
    <Sidebar :mobile-open="mobileMenuOpen" @close-mobile="mobileMenuOpen = false" />

    <div class="flex min-w-0 flex-1 flex-col" :class="fullBleed ? 'min-h-0' : ''">
      <Topbar @open-mobile-menu="mobileMenuOpen = true" />

      <main
        id="main-content"
        class="flex-1"
        :class="
          fullBleed
            ? 'flex min-h-0 min-w-0 flex-col overflow-hidden'
            : 'mx-auto w-full max-w-[1380px] px-4 py-6 lg:px-8 lg:py-7'
        "
      >
        <router-view />
      </main>
    </div>
  </div>

  <!-- Persistent WebRTC audio sink across route changes -->
  <audio ref="remoteAudioRef" autoplay playsinline class="hidden" />

  <PendingApplyBanner />
  <IncomingCallBanner />
  <SoftphoneDrawer />
</template>
