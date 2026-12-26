<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { Menu, Phone, Sun, Moon, Monitor, LogOut, RefreshCw, Download } from 'lucide-vue-next'
import { useAuthStore } from '@/stores/auth'
import { useLiveStore } from '@/stores/live'
import { usePwaStore } from '@/stores/pwa'
import { useSoftphoneStore } from '@/stores/softphone'
import { useThemeStore } from '@/stores/theme'
import { useToastStore } from '@/stores/toast'
import { useWebRtcSoftphone } from '@/composables/useWebRtcSoftphone'

const emit = defineEmits<{
  openMobileMenu: []
}>()

const { t, locale } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const live = useLiveStore()
const pwa = usePwaStore()
const softphone = useSoftphoneStore()
const theme = useThemeStore()
const toast = useToastStore()
const rtc = useWebRtcSoftphone()

const applying = ref(false)

const themeIcon = computed(() => {
  if (theme.mode === 'light') return Sun
  if (theme.mode === 'dark') return Moon
  return Monitor
})

const themeTooltip = computed(() => {
  if (theme.mode === 'light') return `${t('topbar.theme')}: ${t('topbar.themeLight')}`
  if (theme.mode === 'dark') return `${t('topbar.theme')}: ${t('topbar.themeDark')}`
  return `${t('topbar.theme')}: ${t('topbar.themeSystem')}`
})

async function handleApply(): Promise<void> {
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

async function toggleLanguage(): Promise<void> {
  const next = locale.value === 'de' ? 'en' : 'de'
  await auth.updateLanguage(next)
}

async function handleInstall(): Promise<void> {
  const outcome = await pwa.promptInstall()
  if (outcome === 'accepted') {
    toast.success(t('pwa.installed'))
  }
}

async function handleLogout(): Promise<void> {
  rtc.disconnect()
  live.disconnect()
  softphone.resetAll()
  await auth.logout()
  toast.info(t('auth.logoutSuccess'))
  void router.push({ name: 'login' })
}
</script>

<template>
  <header class="sticky top-0 z-30 flex h-14 shrink-0 items-center justify-between gap-3 border-b border-line bg-surface/95 px-4 backdrop-blur-sm lg:px-6">
    <div class="flex min-w-0 items-center gap-3">
      <button
        type="button"
        class="pbx-btn pbx-btn-ghost p-1.5 lg:hidden"
        :aria-label="t('nav.openMenu')"
        @click="emit('openMobileMenu')"
      >
        <Menu class="h-5 w-5" />
      </button>

      <!-- AMI status indicator -->
      <div
        class="inline-flex items-center gap-2 rounded-full border border-line bg-canvas px-2.5 py-1 text-xs font-medium text-ink-muted"
        :title="live.amiConnected ? t('topbar.amiConnected') : t('topbar.amiDisconnected')"
      >
        <span class="relative flex h-2 w-2 shrink-0">
          <span
            v-if="live.amiConnected"
            class="absolute inline-flex h-full w-full rounded-full bg-emerald-500/40"
          />
          <span
            class="relative inline-flex h-2 w-2 rounded-full"
            :class="live.amiConnected ? 'bg-emerald-500' : 'bg-rose-500'"
          />
        </span>
        <span class="hidden sm:inline">
          {{ live.amiConnected ? t('topbar.amiConnected') : t('topbar.amiDisconnected') }}
        </span>
      </div>

      <!-- Pending apply button -->
      <button
        v-if="live.configStatus.dirty"
        type="button"
        class="inline-flex items-center gap-1.5 rounded-full border border-amber-200 bg-amber-50 px-2.5 py-1 text-xs font-medium text-amber-800 transition-colors hover:bg-amber-100 disabled:opacity-60 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300 dark:hover:bg-amber-500/20"
        :disabled="applying"
        @click="handleApply"
      >
        <RefreshCw class="h-3 w-3" :class="applying ? 'animate-spin' : ''" />
        <span>{{ applying ? t('common.applying') : t('topbar.pendingApply') }}</span>
      </button>
    </div>

    <div class="flex items-center gap-1.5">
      <!-- Softphone button -->
      <button
        type="button"
        class="pbx-btn pbx-btn-secondary relative h-8 px-2.5 text-xs"
        :class="
          softphone.hasIncomingCall
            ? 'border-amber-400 bg-amber-50 text-amber-800 dark:border-amber-500/50 dark:bg-amber-500/15 dark:text-amber-300'
            : ''
        "
        :title="t('topbar.softphone')"
        @click="softphone.toggleDrawer()"
      >
        <span class="relative flex items-center">
          <Phone class="h-3.5 w-3.5" :class="softphone.hasIncomingCall ? 'animate-bounce' : ''" />
          <span
            v-if="softphone.isRegistered || softphone.hasIncomingCall"
            class="absolute -top-0.5 -right-0.5 h-1.5 w-1.5 rounded-full"
            :class="softphone.hasIncomingCall ? 'bg-amber-500 animate-ping' : 'bg-emerald-500'"
          />
        </span>
        <span class="hidden sm:inline">{{ t('topbar.softphone') }}</span>
        <span
          v-if="softphone.registeredExtension"
          class="hidden font-mono text-[11px] text-ink-muted tabular-nums md:inline"
        >
          {{ softphone.registeredExtension }}
        </span>
      </button>

      <!-- Install PWA button -->
      <button
        v-if="pwa.canInstall && !pwa.isStandalone"
        type="button"
        class="pbx-btn pbx-btn-ghost h-8 px-2.5 text-xs"
        :title="t('pwa.install')"
        :aria-label="t('pwa.install')"
        :disabled="pwa.installing"
        @click="handleInstall"
      >
        <Download class="h-4 w-4 shrink-0" />
        <span class="hidden sm:inline">{{ t('pwa.install') }}</span>
      </button>

      <!-- Language switch -->
      <button
        type="button"
        class="pbx-btn pbx-btn-ghost h-8 px-2 font-mono text-xs uppercase"
        :title="t('topbar.language')"
        :aria-label="t('topbar.language')"
        @click="toggleLanguage"
      >
        {{ locale === 'de' ? 'DE' : 'EN' }}
      </button>

      <!-- Theme cycle -->
      <button
        type="button"
        class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
        :title="themeTooltip"
        :aria-label="themeTooltip"
        @click="theme.cycle()"
      >
        <component :is="themeIcon" class="h-4 w-4 shrink-0" />
      </button>

      <!-- Sign out -->
      <button
        type="button"
        class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
        :title="t('topbar.logout')"
        :aria-label="t('topbar.logout')"
        @click="handleLogout"
      >
        <LogOut class="h-4 w-4 shrink-0" />
      </button>
    </div>
  </header>
</template>
