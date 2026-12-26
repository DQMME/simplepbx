import { createI18n } from 'vue-i18n'
import de from '@/i18n/de.json'
import en from '@/i18n/en.json'
import type { LocaleCode } from '@/types/pbx'

export const LOCALE_STORAGE_KEY = 'simplepbx-locale'

export function detectInitialLocale(): LocaleCode {
  try {
    const stored = window.localStorage.getItem(LOCALE_STORAGE_KEY)
    if (stored === 'de' || stored === 'en') {
      return stored
    }
  } catch {
    // Ignore storage errors
  }
  const browserLang = typeof navigator !== 'undefined' ? navigator.language.toLowerCase() : 'en'
  return browserLang.startsWith('de') ? 'de' : 'en'
}

export const i18n = createI18n({
  legacy: false,
  locale: detectInitialLocale(),
  fallbackLocale: 'en',
  messages: {
    de,
    en,
  },
})

export function setAppLocale(locale: LocaleCode): void {
  i18n.global.locale.value = locale
  try {
    window.localStorage.setItem(LOCALE_STORAGE_KEY, locale)
  } catch {
    // Ignore storage errors
  }
  if (typeof document !== 'undefined') {
    document.documentElement.lang = locale
  }
}
