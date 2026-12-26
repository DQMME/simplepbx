import { describe, expect, it } from 'vitest'
import de from '@/i18n/de.json'
import en from '@/i18n/en.json'

function flattenEntries(obj: Record<string, unknown>, prefix = ''): Map<string, string> {
  const result = new Map<string, string>()
  for (const [key, value] of Object.entries(obj)) {
    const fullKey = prefix ? `${prefix}.${key}` : key
    if (value && typeof value === 'object' && !Array.isArray(value)) {
      for (const [nestedKey, nestedValue] of flattenEntries(value as Record<string, unknown>, fullKey)) {
        result.set(nestedKey, nestedValue)
      }
    } else {
      result.set(fullKey, typeof value === 'string' ? value : String(value))
    }
  }
  return result
}

describe('i18n message parity', () => {
  it('has identical translation keys in de.json and en.json with non-empty values', () => {
    const deMap = flattenEntries(de as Record<string, unknown>)
    const enMap = flattenEntries(en as Record<string, unknown>)

    const missingInDe = [...enMap.keys()].filter((key) => !deMap.has(key))
    const missingInEn = [...deMap.keys()].filter((key) => !enMap.has(key))

    expect(missingInDe).toEqual([])
    expect(missingInEn).toEqual([])

    const emptyDe = [...deMap.entries()].filter(([, value]) => !value.trim()).map(([key]) => key)
    const emptyEn = [...enMap.entries()].filter(([, value]) => !value.trim()).map(([key]) => key)

    expect(emptyDe).toEqual([])
    expect(emptyEn).toEqual([])
  })
})
