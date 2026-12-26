<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { Moon, Sun } from 'lucide-vue-next'
import { ApiError } from '@/api/client'
import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'
import { setAppLocale } from '@/i18n'

const { t, locale } = useI18n()
const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const theme = useThemeStore()

const username = ref('')
const password = ref('')
const error = ref('')

async function onSubmit(): Promise<void> {
  error.value = ''
  try {
    await auth.login({
      username: username.value.trim(),
      password: password.value,
    })
    const rawRedirect = typeof route.query.redirect === 'string' ? route.query.redirect : ''
    const redirect =
      rawRedirect.startsWith('/') && !rawRedirect.startsWith('//') && !rawRedirect.startsWith('/\\')
        ? rawRedirect
        : '/'
    void router.replace(redirect)
  } catch (err) {
    if (err instanceof ApiError && err.status === 401) {
      error.value = t('auth.invalidCredentials')
    } else {
      error.value = err instanceof Error ? err.message : t('common.unknownError')
    }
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
        <Moon v-if="theme.resolved === 'dark'" class="h-4 w-4" />
        <Sun v-else class="h-4 w-4" />
      </button>
    </div>

    <div class="w-full max-w-sm">
      <div class="mb-6 flex flex-col items-center text-center">
        <div class="mb-3 flex h-10 w-10 items-center justify-center rounded-lg bg-zinc-900 dark:bg-zinc-800">
          <span class="h-2.5 w-2.5 rounded-full bg-emerald-500" />
        </div>
        <h1 class="text-xl font-semibold tracking-tight text-ink">{{ t('auth.loginTitle') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('auth.loginSubtitle') }}</p>
      </div>

      <form class="pbx-card space-y-4 p-6" @submit.prevent="onSubmit">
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
    </div>
  </div>
</template>
