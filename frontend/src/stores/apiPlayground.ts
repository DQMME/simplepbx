import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { WhoamiResponse } from '@/types/pbx'

/**
 * In-memory-only store for the API Docs playground.
 * Tokens are intentionally NEVER written to localStorage or sessionStorage.
 */
export const useApiPlaygroundStore = defineStore('apiPlayground', () => {
  const token = ref('')
  const authMode = ref<'session' | 'token'>('session')
  const verifiedIdentity = ref<WhoamiResponse | null>(null)

  function setToken(rawToken: string, activate = true): void {
    token.value = rawToken.trim()
    verifiedIdentity.value = null
    if (activate && token.value) {
      authMode.value = 'token'
    }
  }

  function clearToken(): void {
    token.value = ''
    verifiedIdentity.value = null
    authMode.value = 'session'
  }

  function setAuthMode(mode: 'session' | 'token'): void {
    authMode.value = mode
    if (mode === 'session') {
      verifiedIdentity.value = null
    }
  }

  function setVerifiedIdentity(identity: WhoamiResponse | null): void {
    verifiedIdentity.value = identity
  }

  return {
    token,
    authMode,
    verifiedIdentity,
    setToken,
    clearToken,
    setAuthMode,
    setVerifiedIdentity,
  }
})
