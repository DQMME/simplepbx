import { beforeEach, describe, expect, it } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { THEME_STORAGE_KEY, readStoredTheme, resolveEffectiveTheme } from '@/utils/theme'
import { useThemeStore } from '@/stores/theme'

describe('theme utilities & store', () => {
  beforeEach(() => {
    window.localStorage.clear()
    document.documentElement.classList.remove('dark')
    setActivePinia(createPinia())
  })

  it('resolves light, dark, and system preferences accurately', () => {
    expect(resolveEffectiveTheme('light', true)).toBe('light')
    expect(resolveEffectiveTheme('dark', false)).toBe('dark')
    expect(resolveEffectiveTheme('system', true)).toBe('dark')
    expect(resolveEffectiveTheme('system', false)).toBe('light')
  })

  it('defaults to system when storage is empty or invalid', () => {
    expect(readStoredTheme(window.localStorage)).toBe('system')
    window.localStorage.setItem(THEME_STORAGE_KEY, 'sepia')
    expect(readStoredTheme(window.localStorage)).toBe('system')
  })

  it('persists mode changes and toggles document dark class', () => {
    const store = useThemeStore()
    store.setMode('dark')
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark')
    expect(document.documentElement.classList.contains('dark')).toBe(true)

    store.setMode('light')
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe('light')
    expect(document.documentElement.classList.contains('dark')).toBe(false)

    store.cycle()
    expect(store.mode).toBe('dark')
    store.cycle()
    expect(store.mode).toBe('system')
  })
})
