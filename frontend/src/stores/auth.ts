import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { pbxApi } from '@/api/pbx'
import { setAppLocale } from '@/i18n'
import { getPasskeyAssertion } from '@/utils/webauthn'
import type { LocaleCode, LoginPayload, LoginResponse, SetupPayload, UserProfile } from '@/types/pbx'

export const useAuthStore = defineStore('auth', () => {
  const checked = ref(false)
  const setupRequired = ref(false)
  const authenticated = ref(false)
  const passkeysAvailable = ref(false)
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
      passkeysAvailable.value = Boolean(status.passkeysAvailable)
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

  async function login(payload: LoginPayload): Promise<LoginResponse> {
    loading.value = true
    try {
      const res = await pbxApi.login(payload)
      if (!res.requiresTwoFactor && res.user) {
        setupRequired.value = false
        applyUser(res.user)
      }
      return res
    } finally {
      loading.value = false
    }
  }

  async function verifyTwoFactorTotp(payload: {
    challengeToken: string
    code?: string
    recoveryCode?: string
  }): Promise<void> {
    loading.value = true
    try {
      const res = await pbxApi.verifyTwoFactorTotp(payload)
      setupRequired.value = false
      applyUser(res.user)
    } finally {
      loading.value = false
    }
  }

  async function verifyTwoFactorPasskey(challengeToken: string): Promise<void> {
    loading.value = true
    try {
      const options = await pbxApi.getTwoFactorPasskeyOptions(challengeToken)
      const credential = await getPasskeyAssertion(options.publicKey)
      const res = await pbxApi.verifyTwoFactorPasskey({
        challengeToken,
        challengeId: options.challengeId,
        credential,
      })
      setupRequired.value = false
      applyUser(res.user)
    } finally {
      loading.value = false
    }
  }

  async function loginWithPasskey(username?: string): Promise<void> {
    loading.value = true
    try {
      const options = await pbxApi.getPasskeyLoginOptions(username?.trim() || undefined)
      const credential = await getPasskeyAssertion(options.publicKey)
      const res = await pbxApi.verifyPasskeyLogin({
        challengeId: options.challengeId,
        credential,
      })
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
    passkeysAvailable,
    user,
    loading,
    displayName,
    fetchStatus,
    setup,
    login,
    verifyTwoFactorTotp,
    verifyTwoFactorPasskey,
    loginWithPasskey,
    logout,
    updateLanguage,
    handleUnauthorized,
  }
})
