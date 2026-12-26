import { describe, expect, it } from 'vitest'
import { base64UrlToBuffer, bufferToBase64Url } from '@/utils/webauthn'

describe('WebAuthn base64url helpers', () => {
  it('round-trips arbitrary bytes including URL-safe characters without padding', () => {
    const sample = new Uint8Array([0, 251, 255, 62, 63, 128, 129, 130, 254, 1, 2])
    const encoded = bufferToBase64Url(sample)

    expect(encoded).not.toContain('+')
    expect(encoded).not.toContain('/')
    expect(encoded).not.toContain('=')

    const decoded = new Uint8Array(base64UrlToBuffer(encoded))
    expect(Array.from(decoded)).toEqual(Array.from(sample))
  })

  it('handles subarray views with non-zero byteOffset', () => {
    const backing = new Uint8Array([99, 1, 2, 3, 4, 88])
    const view = backing.subarray(1, 5)
    const encoded = bufferToBase64Url(view)
    const decoded = new Uint8Array(base64UrlToBuffer(encoded))
    expect(Array.from(decoded)).toEqual([1, 2, 3, 4])
  })

  it('decodes base64url strings of lengths requiring 1, 2, or 0 padding chars', () => {
    for (const input of [[1], [1, 2], [1, 2, 3], [250, 251, 252, 253]]) {
      const encoded = bufferToBase64Url(new Uint8Array(input))
      const decoded = new Uint8Array(base64UrlToBuffer(encoded))
      expect(Array.from(decoded)).toEqual(input)
    }
  })
})
