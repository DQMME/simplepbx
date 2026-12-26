import { beforeEach, describe, expect, it } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import {
  THEME_COLOR_DARK,
  THEME_COLOR_LIGHT,
  THEME_STORAGE_KEY,
  readStoredTheme,
  resolveEffectiveTheme,
} from '@/utils/theme'
import { useThemeStore } from '@/stores/theme'

describe('theme utilities & store', () => {
  beforeEach(() => {
    window.localStorage.clear()
    document.documentElement.classList.remove('dark')
    let meta = document.querySelector('meta[name="theme-color"]')
    if (!meta) {
      meta = document.createElement('meta')
      meta.setAttribute('name', 'theme-color')
      document.head.appendChild(meta)
    }
    meta.setAttribute('content', THEME_COLOR_DARK)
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

  it('persists mode changes, toggles document dark class, and syncs theme-color meta', () => {
    const store = useThemeStore()
    const meta = document.querySelector('meta[name="theme-color"]')

    store.setMode('dark')
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe('dark')
    expect(document.documentElement.classList.contains('dark')).toBe(true)
    expect(meta?.getAttribute('content')).toBe(THEME_COLOR_DARK)

    store.setMode('light')
    expect(window.localStorage.getItem(THEME_STORAGE_KEY)).toBe('light')
    expect(document.documentElement.classList.contains('dark')).toBe(false)
    expect(meta?.getAttribute('content')).toBe(THEME_COLOR_LIGHT)

    store.cycle()
    expect(store.mode).toBe('dark')
    expect(meta?.getAttribute('content')).toBe(THEME_COLOR_DARK)
    store.cycle()
    expect(store.mode).toBe('system')
  })
})
