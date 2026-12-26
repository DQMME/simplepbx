const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_'

export function generateSecurePassword(length = 20): string {
  const safeLength = Math.max(12, Math.min(64, length))
  const bytes = new Uint32Array(safeLength)
  crypto.getRandomValues(bytes)
  let out = ''
  for (let i = 0; i < safeLength; i += 1) {
    const idx = (bytes[i] ?? 0) % ALPHABET.length
    out += ALPHABET.charAt(idx)
  }
  return out
}

export function generateNumericPin(length = 4): string {
  const safeLength = Math.max(4, Math.min(12, length))
  const bytes = new Uint32Array(safeLength)
  crypto.getRandomValues(bytes)
  let out = ''
  for (let i = 0; i < safeLength; i += 1) {
    out += String((bytes[i] ?? 0) % 10)
  }
  return out
}
