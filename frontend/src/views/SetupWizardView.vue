<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { Check, Sun, Moon, RefreshCw } from 'lucide-vue-next'
import BrandLogo from '@/components/common/BrandLogo.vue'
import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'
import { useToastStore } from '@/stores/toast'
import { pbxApi } from '@/api/pbx'
import { generateNumericPin, generateSecurePassword } from '@/utils/password'
import { detectInitialLocale, setAppLocale } from '@/i18n'
import type { LocaleCode } from '@/types/pbx'

const { t, locale } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const theme = useThemeStore()
const toast = useToastStore()

const step = ref<1 | 2 | 3>(1)
const error = ref('')
const detectingIp = ref(false)
const detectedIpSource = ref<string | null>(null)
const externalIpTouched = ref(false)
const autoDetectAttempted = ref(false)

const form = reactive({
  username: 'admin',
  displayName: 'Administrator',
  language: detectInitialLocale() as LocaleCode,
  password: '',
  confirmPassword: '',
  externalIp: '',
  localNetworks: '192.168.0.0/16, 10.0.0.0/8, 172.16.0.0/12',
  sipDomain:
    typeof window !== 'undefined'
      ? window.location.hostname.replace(/^\[|\]$/g, '')
      : 'localhost',
  createDemoExtensions: true,
})

const steps = computed(() => [
  { id: 1 as const, label: t('auth.setupSteps.admin') },
  { id: 2 as const, label: t('auth.setupSteps.network') },
  { id: 3 as const, label: t('auth.setupSteps.demo') },
])

function switchLanguage(lang: LocaleCode): void {
  form.language = lang
  setAppLocale(lang)
}

async function detectServerIp(force = false): Promise<void> {
  detectingIp.value = true
  try {
    const res = await pbxApi.detectSetupNetwork()
    autoDetectAttempted.value = true
    if (res.externalIp) {
      detectedIpSource.value = res.source ?? null
      if (force || !externalIpTouched.value || !form.externalIp.trim()) {
        form.externalIp = res.externalIp
      }
    } else if (force) {
      detectedIpSource.value = null
      toast.warning(t('auth.externalIpNotDetected'))
    }
  } catch {
    autoDetectAttempted.value = true
    if (force) toast.warning(t('auth.externalIpNotDetected'))
  } finally {
    detectingIp.value = false
  }
}

onMounted(() => {
  void detectServerIp(false)
})

function nextStep(): void {
  error.value = ''
  if (step.value === 1) {
    if (!form.username.trim()) {
      error.value = t('common.validationError')
      return
    }
    if (form.password.length < 8) {
      error.value = t('auth.passwordMinLength')
      return
    }
    if (form.password !== form.confirmPassword) {
      error.value = t('auth.passwordMismatch')
      return
    }
    step.value = 2
  } else if (step.value === 2) {
    step.value = 3
  }
}

async function finishSetup(): Promise<void> {
  error.value = ''
  try {
    await auth.setup({
      username: form.username.trim(),
      password: form.password,
      displayName: form.displayName.trim() || undefined,
      language: form.language,
    })
    // Persist initial network/NAT defaults now that the admin session cookie is active.
    try {
      const current = await pbxApi.getSettings()
      await pbxApi.updateSettings({
        sipUdpPort: current.sipUdpPort,
        sipTcpPort: current.sipTcpPort,
        sipTlsPort: current.sipTlsPort,
        sipUdpEnabled: current.sipUdpEnabled,
        sipTcpEnabled: current.sipTcpEnabled,
        sipTlsEnabled: current.sipTlsEnabled,
        rtpStart: current.rtpStart,
        rtpEnd: current.rtpEnd,
        localNets: form.localNetworks.trim() || current.localNets,
        externalIp: form.externalIp.trim(),
        stunServer: current.stunServer,
        pbxDomain: form.sipDomain.trim(),
        autoApply: current.autoApply,
        timezone: current.timezone,
      })
    } catch {
      toast.warning(t('auth.setupNetworkWarning'))
    }
    if (form.createDemoExtensions) {
      let failedDemo = false
      for (const demo of [
        { number: '100', name: 'Demo 100' },
        { number: '101', name: 'Demo 101' },
      ]) {
        try {
          await pbxApi.createExtension({
            number: demo.number,
            name: demo.name,
            callerIdName: demo.name,
            callerIdNumber: demo.number,
            password: generateSecurePassword(20),
            endpointType: 'BOTH',
            codecs: 'opus,g722,alaw,ulaw',
            ringTimeout: 30,
            voicemailEnabled: true,
            voicemailPin: generateNumericPin(6),
            voicemailEmail: '',
            voicemailAttach: false,
            dndEnabled: false,
            cfUnconditional: null,
            cfBusy: null,
            cfNoAnswer: null,
            pickupGroup: '1',
            callGroup: '1',
            enabled: true,
            notes: '',
          })
        } catch {
          failedDemo = true
        }
      }
      if (failedDemo) {
        toast.warning(t('auth.setupDemoWarning'))
      }
    }
    toast.success(t('auth.setupSuccess'))
    void router.replace({ name: 'dashboard' })
  } catch (err) {
    error.value = err instanceof Error ? err.message : t('common.unknownError')
  }
}
</script>

<template>
  <div class="flex min-h-screen flex-col items-center justify-center bg-canvas px-4 py-10">
    <div class="fixed top-4 right-4 flex items-center gap-1.5">
      <button
        type="button"
        class="pbx-btn pbx-btn-ghost h-8 px-2 font-mono text-xs uppercase"
        @click="switchLanguage(locale === 'de' ? 'en' : 'de')"
      >
        {{ locale === 'de' ? 'DE' : 'EN' }}
      </button>
      <button
        type="button"
        class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
        :aria-label="t('topbar.theme')"
        @click="theme.cycle()"
      >
        <Moon v-if="theme.resolved === 'dark'" class="h-4 w-4 shrink-0" />
        <Sun v-else class="h-4 w-4 shrink-0" />
      </button>
    </div>

    <div class="w-full max-w-xl">
      <div class="mb-6 flex items-center gap-3">
        <BrandLogo :size="40" />
        <div>
          <h1 class="text-xl font-semibold tracking-tight text-ink">{{ t('auth.setupTitle') }}</h1>
          <p class="text-sm text-ink-muted">{{ t('auth.setupSubtitle') }}</p>
        </div>
      </div>

      <!-- Step indicator -->
      <ol class="mb-6 grid grid-cols-3 gap-2">
        <li
          v-for="item in steps"
          :key="item.id"
          class="flex items-center gap-2 rounded-lg border px-3 py-2 text-xs font-medium transition-colors"
          :class="
            step === item.id
              ? 'border-emerald-500/50 bg-emerald-50 text-emerald-800 dark:bg-emerald-500/10 dark:text-emerald-300'
              : step > item.id
                ? 'border-line bg-surface text-ink'
                : 'border-line bg-transparent text-ink-subtle'
          "
        >
          <span
            class="flex h-5 w-5 shrink-0 items-center justify-center rounded-full border font-mono text-[11px]"
            :class="
              step > item.id
                ? 'border-emerald-600 bg-emerald-600 text-white dark:border-emerald-500 dark:bg-emerald-500 dark:text-zinc-950'
                : step === item.id
                  ? 'border-emerald-600 text-emerald-700 dark:border-emerald-400 dark:text-emerald-300'
                  : 'border-line-strong text-ink-subtle'
            "
          >
            <Check v-if="step > item.id" class="h-3 w-3" />
            <span v-else>{{ item.id }}</span>
          </span>
          <span class="truncate">{{ item.label }}</span>
        </li>
      </ol>

      <div class="pbx-card p-6">
        <form @submit.prevent="step < 3 ? nextStep() : finishSetup()">
          <!-- Step 1: Admin & Language -->
          <div v-if="step === 1" class="space-y-4">
            <div class="grid grid-cols-2 gap-2">
              <button
                type="button"
                class="rounded-lg border px-3 py-2 text-sm font-medium transition-colors"
                :class="
                  form.language === 'de'
                    ? 'border-emerald-500 bg-emerald-50 text-emerald-800 dark:bg-emerald-500/10 dark:text-emerald-300'
                    : 'border-line bg-surface text-ink-muted hover:bg-subtle'
                "
                @click="switchLanguage('de')"
              >
                Deutsch
              </button>
              <button
                type="button"
                class="rounded-lg border px-3 py-2 text-sm font-medium transition-colors"
                :class="
                  form.language === 'en'
                    ? 'border-emerald-500 bg-emerald-50 text-emerald-800 dark:bg-emerald-500/10 dark:text-emerald-300'
                    : 'border-line bg-surface text-ink-muted hover:bg-subtle'
                "
                @click="switchLanguage('en')"
              >
                English
              </button>
            </div>

            <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div>
                <label for="setup-username" class="pbx-label">{{ t('auth.username') }}</label>
                <input
                  id="setup-username"
                  v-model="form.username"
                  type="text"
                  class="pbx-input"
                  required
                  autocomplete="username"
                />
              </div>
              <div>
                <label for="setup-display" class="pbx-label">{{ t('auth.displayName') }}</label>
                <input
                  id="setup-display"
                  v-model="form.displayName"
                  type="text"
                  class="pbx-input"
                />
              </div>
            </div>

            <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div>
                <label for="setup-password" class="pbx-label">{{ t('auth.password') }}</label>
                <input
                  id="setup-password"
                  v-model="form.password"
                  type="password"
                  class="pbx-input"
                  minlength="8"
                  required
                  autocomplete="new-password"
                />
              </div>
              <div>
                <label for="setup-confirm" class="pbx-label">{{ t('auth.confirmPassword') }}</label>
                <input
                  id="setup-confirm"
                  v-model="form.confirmPassword"
                  type="password"
                  class="pbx-input"
                  minlength="8"
                  required
                  autocomplete="new-password"
                />
              </div>
            </div>
          </div>

          <!-- Step 2: Network & NAT -->
          <div v-else-if="step === 2" class="space-y-4">
            <div>
              <label for="setup-domain" class="pbx-label">{{ t('auth.sipDomain') }}</label>
              <input
                id="setup-domain"
                v-model="form.sipDomain"
                type="text"
                class="pbx-input font-mono"
              />
              <p class="pbx-hint">{{ t('auth.sipDomainHint') }}</p>
            </div>
            <div>
              <div class="mb-1 flex flex-wrap items-center justify-between gap-2">
                <label for="setup-ext-ip" class="text-sm font-medium text-ink">
                  {{ t('auth.externalIp') }}
                </label>
                <span
                  v-if="detectingIp"
                  class="text-[11px] font-medium text-ink-subtle"
                >
                  {{ t('auth.externalIpDetecting') }}
                </span>
                <span
                  v-else-if="detectedIpSource"
                  class="text-[11px] font-medium text-emerald-700 dark:text-emerald-400"
                >
                  {{ t('auth.externalIpDetected', { source: detectedIpSource }) }}
                </span>
                <span
                  v-else-if="autoDetectAttempted && !form.externalIp.trim()"
                  class="text-[11px] font-medium text-amber-700 dark:text-amber-400"
                >
                  {{ t('auth.externalIpNotDetected') }}
                </span>
              </div>
              <div class="flex gap-2">
                <input
                  id="setup-ext-ip"
                  v-model="form.externalIp"
                  type="text"
                  class="pbx-input flex-1 font-mono tabular-nums"
                  placeholder="203.0.113.10"
                  @input="externalIpTouched = true"
                />
                <button
                  type="button"
                  class="pbx-btn pbx-btn-secondary shrink-0 px-3 text-xs"
                  :disabled="detectingIp"
                  @click="detectServerIp(true)"
                >
                  <RefreshCw class="h-3.5 w-3.5 shrink-0" :class="detectingIp ? 'animate-spin' : ''" />
                  {{ t('auth.redetectIp') }}
                </button>
              </div>
              <p class="pbx-hint">{{ t('auth.externalIpHint') }}</p>
              <div
                role="note"
                class="mt-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs leading-relaxed text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
              >
                {{ t('auth.externalIpImportant') }}
              </div>
            </div>
            <div>
              <label for="setup-local-nets" class="pbx-label">{{ t('auth.localNetworks') }}</label>
              <input
                id="setup-local-nets"
                v-model="form.localNetworks"
                type="text"
                class="pbx-input font-mono text-xs"
              />
              <p class="pbx-hint">{{ t('auth.localNetworksHint') }}</p>
            </div>
          </div>

          <!-- Step 3: Demo Extensions -->
          <div v-else class="space-y-4">
            <label class="flex cursor-pointer items-start gap-3 rounded-lg border border-line bg-canvas p-4 transition-colors hover:border-line-strong">
              <input
                v-model="form.createDemoExtensions"
                type="checkbox"
                class="mt-0.5 h-4 w-4 rounded border-line-strong accent-emerald-600"
              />
              <span>
                <span class="block text-sm font-medium text-ink">{{ t('auth.createDemoLabel') }}</span>
                <span class="mt-0.5 block text-xs leading-relaxed text-ink-muted">{{ t('auth.createDemoHint') }}</span>
              </span>
            </label>

            <div class="rounded-lg border border-line bg-subtle px-4 py-3 text-sm text-ink-muted">
              <p class="font-medium text-ink">{{ t('auth.setupSummaryTitle') }}</p>
              <p class="mt-1 text-xs leading-relaxed">{{ t('auth.setupSummaryBody') }}</p>
            </div>
          </div>

          <p
            v-if="error"
            role="alert"
            class="mt-4 rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
          >
            {{ error }}
          </p>

          <div class="mt-6 flex items-center justify-between gap-3 border-t border-line pt-4">
            <button
              v-if="step > 1"
              type="button"
              class="pbx-btn pbx-btn-secondary"
              @click="step = (step - 1) as 1 | 2"
            >
              {{ t('common.back') }}
            </button>
            <div v-else />
            <button type="submit" class="pbx-btn pbx-btn-primary" :disabled="auth.loading">
              {{ step < 3 ? t('common.continue') : t('common.finish') }}
            </button>
          </div>
        </form>
      </div>
    </div>
  </div>
</template>
