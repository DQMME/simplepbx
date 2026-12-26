<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { ArrowLeft, KeyRound, Moon, ShieldCheck, Sun } from 'lucide-vue-next'
import BrandLogo from '@/components/common/BrandLogo.vue'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'
import { setAppLocale } from '@/i18n'
import { isWebAuthnSupported, WebAuthnClientError } from '@/utils/webauthn'
import type { TwoFactorMethods } from '@/types/pbx'

const { t, locale } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const theme = useThemeStore()

const username = ref('')
const password = ref('')
const error = ref('')

// Two-factor challenge state
const challengeToken = ref<string | null>(null)
const challengeMethods = ref<TwoFactorMethods | null>(null)
const totpCode = ref('')
const recoveryCode = ref('')
const useRecovery = ref(false)

const passkeySupported = computed(() => isWebAuthnSupported())

function resolveRedirect(): string {
  const rawRedirect = typeof route.query.redirect === 'string' ? route.query.redirect : ''
  return rawRedirect.startsWith('/') && !rawRedirect.startsWith('//') && !rawRedirect.startsWith('/\\')
    ? rawRedirect
    : '/'
}

function resetTwoFactor(): void {
  challengeToken.value = null
  challengeMethods.value = null
  totpCode.value = ''
  recoveryCode.value = ''
  useRecovery.value = false
  error.value = ''
}

function mapError(err: unknown): string {
  if (err instanceof WebAuthnClientError) {
    if (err.code === 'PASSKEY_CANCELLED') return t('auth.passkey.cancelled')
    if (err.code === 'PASSKEY_UNSUPPORTED') return t('auth.passkey.unsupported')
    return t('auth.passkey.failed')
  }
  if (err instanceof ApiError) {
    if (err.code === 'TWO_FACTOR_EXPIRED') {
      resetTwoFactor()
      return t('auth.twoFactor.expired')
    }
    if (err.code === 'INVALID_TWO_FACTOR_CODE' || err.code === 'INVALID_RECOVERY_CODE') {
      return t('auth.twoFactor.invalidCode')
    }
    if (err.status === 401 && !challengeToken.value) {
      return t('auth.invalidCredentials')
    }
    return err.message
  }
  return err instanceof Error ? err.message : t('common.unknownError')
}

async function onSubmitPassword(): Promise<void> {
  error.value = ''
  try {
    const res = await auth.login({
      username: username.value.trim(),
      password: password.value,
    })
    if (res.requiresTwoFactor && res.challengeToken && res.methods) {
      challengeToken.value = res.challengeToken
      challengeMethods.value = res.methods
      useRecovery.value = !res.methods.totp && !res.methods.passkey && res.methods.recoveryCode
      password.value = ''
      return
    }
    void router.replace(resolveRedirect())
  } catch (err) {
    error.value = mapError(err)
  }
}

async function onPasskeyPasswordlessLogin(): Promise<void> {
  error.value = ''
  try {
    await auth.loginWithPasskey(username.value.trim() || undefined)
    void router.replace(resolveRedirect())
  } catch (err) {
    error.value = mapError(err)
  }
}

async function onVerifyCode(): Promise<void> {
  if (!challengeToken.value) return
  error.value = ''
  try {
    if (useRecovery.value) {
      await auth.verifyTwoFactorTotp({
        challengeToken: challengeToken.value,
        recoveryCode: recoveryCode.value.trim(),
      })
    } else {
      await auth.verifyTwoFactorTotp({
        challengeToken: challengeToken.value,
        code: totpCode.value.trim(),
      })
    }
    void router.replace(resolveRedirect())
  } catch (err) {
    error.value = mapError(err)
  }
}

async function onVerifyTwoFactorPasskey(): Promise<void> {
  if (!challengeToken.value) return
  error.value = ''
  try {
    await auth.verifyTwoFactorPasskey(challengeToken.value)
    void router.replace(resolveRedirect())
  } catch (err) {
    error.value = mapError(err)
  }
}

function toggleLanguage(): void {
  setAppLocale(locale.value === 'de' ? 'en' : 'de')
}
</script>

<template>
  <div class="flex min-h-screen flex-col items-center justify-center bg-canvas px-4 py-10">
    <div class="fixed top-4 right-4 flex items-center gap-1.5">
      <button
        type="button"
        class="pbx-btn pbx-btn-ghost h-8 px-2 font-mono text-xs uppercase"
        @click="toggleLanguage"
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

    <div class="w-full max-w-sm">
      <div class="mb-6 flex flex-col items-center text-center">
        <div class="mb-3">
          <BrandLogo :size="44" />
        </div>
        <h1 class="text-xl font-semibold tracking-tight text-ink">
          {{ challengeToken ? t('auth.twoFactor.title') : t('auth.loginTitle') }}
        </h1>
        <p class="mt-1 text-sm text-ink-muted">
          {{ challengeToken ? t('auth.twoFactor.subtitle') : t('auth.loginSubtitle') }}
        </p>
      </div>

      <!-- Step 1: Password or Passkey -->
      <div v-if="!challengeToken" class="pbx-card space-y-4 p-6">
        <form class="space-y-4" @submit.prevent="onSubmitPassword">
          <div>
            <label for="login-username" class="pbx-label">{{ t('auth.username') }}</label>
            <input
              id="login-username"
              v-model="username"
              type="text"
              class="pbx-input"
              required
              autocomplete="username"
              autofocus
            />
          </div>

          <div>
            <label for="login-password" class="pbx-label">{{ t('auth.password') }}</label>
            <input
              id="login-password"
              v-model="password"
              type="password"
              class="pbx-input"
              required
              autocomplete="current-password"
            />
          </div>

          <p
            v-if="error"
            role="alert"
            class="rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
          >
            {{ error }}
          </p>

          <button type="submit" class="pbx-btn pbx-btn-primary w-full" :disabled="auth.loading">
            {{ auth.loading ? t('auth.signingIn') : t('auth.signIn') }}
          </button>
        </form>

        <template v-if="auth.passkeysAvailable && passkeySupported">
          <div class="relative flex items-center py-0.5">
            <div class="flex-1 border-t border-line" />
            <span class="px-2.5 text-xs text-ink-subtle">{{ t('auth.passkey.or') }}</span>
            <div class="flex-1 border-t border-line" />
          </div>
          <button
            type="button"
            class="pbx-btn pbx-btn-secondary w-full"
            :disabled="auth.loading"
            @click="onPasskeyPasswordlessLogin"
          >
            <KeyRound class="h-4 w-4 shrink-0" />
            <span>{{ t('auth.passkey.signInWithPasskey') }}</span>
          </button>
        </template>
      </div>

      <!-- Step 2: Two-Factor Challenge -->
      <div v-else class="pbx-card space-y-4 p-6">
        <button
          v-if="challengeMethods?.passkey && passkeySupported"
          type="button"
          class="pbx-btn pbx-btn-primary w-full"
          :disabled="auth.loading"
          @click="onVerifyTwoFactorPasskey"
        >
          <KeyRound class="h-4 w-4 shrink-0" />
          <span>{{ t('auth.twoFactor.verifyWithPasskey') }}</span>
        </button>

        <div
          v-if="challengeMethods?.passkey && passkeySupported && (challengeMethods?.totp || challengeMethods?.recoveryCode)"
          class="relative flex items-center py-0.5"
        >
          <div class="flex-1 border-t border-line" />
          <span class="px-2.5 text-xs text-ink-subtle">{{ t('auth.passkey.or') }}</span>
          <div class="flex-1 border-t border-line" />
        </div>

        <form
          v-if="challengeMethods?.totp || challengeMethods?.recoveryCode"
          class="space-y-4"
          @submit.prevent="onVerifyCode"
        >
          <div v-if="!useRecovery && challengeMethods?.totp">
            <label for="login-totp" class="pbx-label">{{ t('auth.twoFactor.codeLabel') }}</label>
            <input
              id="login-totp"
              v-model="totpCode"
              type="text"
              inputmode="numeric"
              autocomplete="one-time-code"
              maxlength="10"
              class="pbx-input font-mono tracking-widest tabular-nums"
              placeholder="000000"
              required
              autofocus
            />
          </div>

          <div v-else>
            <label for="login-recovery" class="pbx-label">{{ t('auth.twoFactor.recoveryLabel') }}</label>
            <input
              id="login-recovery"
              v-model="recoveryCode"
              type="text"
              autocomplete="off"
              class="pbx-input font-mono uppercase tracking-wider"
              placeholder="XXXX-XXXX"
              required
              autofocus
            />
          </div>

          <button
            type="submit"
            class="pbx-btn w-full"
            :class="challengeMethods?.passkey && passkeySupported ? 'pbx-btn-secondary' : 'pbx-btn-primary'"
            :disabled="auth.loading"
          >
            <ShieldCheck class="h-4 w-4 shrink-0" />
            <span>{{ t('auth.twoFactor.verifyBtn') }}</span>
          </button>

          <button
            v-if="challengeMethods?.totp && challengeMethods?.recoveryCode"
            type="button"
            class="w-full text-center text-xs text-ink-muted hover:text-ink"
            @click="useRecovery = !useRecovery; error = ''"
          >
            {{ useRecovery ? t('auth.twoFactor.useTotp') : t('auth.twoFactor.useRecovery') }}
          </button>
        </form>

        <p
          v-if="error"
          role="alert"
          class="rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
        >
          {{ error }}
        </p>

        <div class="border-t border-line pt-3">
          <button type="button" class="pbx-btn pbx-btn-ghost w-full text-xs" @click="resetTwoFactor">
            <ArrowLeft class="h-3.5 w-3.5 shrink-0" />
            <span>{{ t('auth.twoFactor.backToLogin') }}</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
