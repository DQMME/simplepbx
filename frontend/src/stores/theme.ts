import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import type { ThemeMode } from '@/types/pbx'
import {
  THEME_STORAGE_KEY,
  applyThemeToDocument,
  readStoredTheme,
  resolveEffectiveTheme,
} from '@/utils/theme'

export const useThemeStore = defineStore('theme', () => {
  const mode = ref<ThemeMode>('system')
  const systemPrefersDark = ref(false)
  let mediaQuery: MediaQueryList | null = null
  let mediaListener: ((event: MediaQueryListEvent) => void) | null = null

  const resolved = computed<'light' | 'dark'>(() =>
    resolveEffectiveTheme(mode.value, systemPrefersDark.value),
  )

  function syncDocument(): void {
    applyThemeToDocument(resolved.value)
  }

  function init(): void {
    mode.value = readStoredTheme(typeof window !== 'undefined' ? window.localStorage : null)
    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      mediaQuery = window.matchMedia('(prefers-color-scheme: dark)')
      systemPrefersDark.value = mediaQuery.matches
      if (!mediaListener) {
        mediaListener = (event: MediaQueryListEvent) => {
          systemPrefersDark.value = event.matches
          if (mode.value === 'system') {
            syncDocument()
          }
        }
        mediaQuery.addEventListener('change', mediaListener)
      }
    }
    syncDocument()
  }

  function setMode(next: ThemeMode): void {
    mode.value = next
    try {
      window.localStorage.setItem(THEME_STORAGE_KEY, next)
    } catch {
      // Ignore storage access errors
    }
    syncDocument()
  }

  function cycle(): void {
    const order: ThemeMode[] = ['light', 'dark', 'system']
    const idx = order.indexOf(mode.value)
    const next = order[(idx + 1) % order.length] ?? 'system'
    setMode(next)
  }

  function dispose(): void {
    if (mediaQuery && mediaListener) {
      mediaQuery.removeEventListener('change', mediaListener)
      mediaListener = null
    }
  }

  return {
    mode,
    resolved,
    systemPrefersDark,
    init,
    setMode,
    cycle,
    dispose,
  }
})
