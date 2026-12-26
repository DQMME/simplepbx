import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { pbxApi } from '@/api/pbx'
import { setAppLocale } from '@/i18n'
import type { LocaleCode, LoginPayload, SetupPayload, UserProfile } from '@/types/pbx'

export const useAuthStore = defineStore('auth', () => {
  const checked = ref(false)
  const setupRequired = ref(false)
  const authenticated = ref(false)
  const user = ref<UserProfile | null>(null)
  const loading = ref(false)

  const displayName = computed(() => user.value?.displayName || user.value?.username || 'Admin')

  function applyUser(nextUser: UserProfile | null): void {
    user.value = nextUser
    authenticated.value = nextUser != null
    if (nextUser?.language === 'de' || nextUser?.language === 'en') {
      setAppLocale(nextUser.language)
    }
    checked.value = true
  }

  async function fetchStatus(force = false): Promise<void> {
    if (checked.value && !force) return
    loading.value = true
    try {
      const status = await pbxApi.authStatus()
      setupRequired.value = status.setupRequired
      applyUser(status.authenticated ? (status.user ?? null) : null)
    } catch {
      checked.value = true
      authenticated.value = false
    } finally {
      loading.value = false
    }
  }

  async function setup(payload: SetupPayload): Promise<void> {
    loading.value = true
    try {
      const res = await pbxApi.setup(payload)
      setupRequired.value = false
      applyUser(res.user)
      setAppLocale(payload.language)
    } finally {
      loading.value = false
    }
  }

  async function login(payload: LoginPayload): Promise<void> {
    loading.value = true
    try {
      const res = await pbxApi.login(payload)
      setupRequired.value = false
      applyUser(res.user)
    } finally {
      loading.value = false
    }
  }

  async function logout(): Promise<void> {
    try {
      await pbxApi.logout()
    } finally {
      authenticated.value = false
      user.value = null
    }
  }

  async function updateLanguage(language: LocaleCode): Promise<void> {
    setAppLocale(language)
    if (!authenticated.value) return
    try {
      const res = await pbxApi.updateProfile({ language })
      user.value = res.user
    } catch {
      // Keep local preference even if profile sync fails temporarily.
    }
  }

  function handleUnauthorized(): void {
    authenticated.value = false
    user.value = null
  }

  return {
    checked,
    setupRequired,
    authenticated,
    user,
    loading,
    displayName,
    fetchStatus,
    setup,
    login,
    logout,
    updateLanguage,
    handleUnauthorized,
  }
})
