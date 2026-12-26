import type {
  WebAuthnAssertionCredential,
  WebAuthnCreationOptions,
  WebAuthnRegistrationCredential,
  WebAuthnRequestOptions,
} from '@/types/pbx'

export type WebAuthnErrorCode =
  | 'PASSKEY_UNSUPPORTED'
  | 'PASSKEY_CANCELLED'
  | 'PASSKEY_ALREADY_REGISTERED'
  | 'PASSKEY_FAILED'

export class WebAuthnClientError extends Error {
  readonly code: WebAuthnErrorCode

  constructor(code: WebAuthnErrorCode, message: string) {
    super(message)
    this.name = 'WebAuthnClientError'
    this.code = code
  }
}

export function isWebAuthnSupported(): boolean {
  return (
    typeof window !== 'undefined' &&
    typeof window.PublicKeyCredential !== 'undefined' &&
    typeof navigator !== 'undefined' &&
    typeof navigator.credentials?.create === 'function' &&
    typeof navigator.credentials?.get === 'function'
  )
}

export function base64UrlToBuffer(value: string): ArrayBuffer {
  const normalized = value.replace(/-/g, '+').replace(/_/g, '/')
  const padded = normalized.padEnd(normalized.length + ((4 - (normalized.length % 4)) % 4), '=')
  const binary = atob(padded)
  const bytes = new Uint8Array(binary.length)
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i)
  }
  return bytes.buffer
}

export function bufferToBase64Url(buffer: ArrayBuffer | ArrayBufferView): string {
  const bytes =
    buffer instanceof ArrayBuffer
      ? new Uint8Array(buffer)
      : new Uint8Array(buffer.buffer, buffer.byteOffset, buffer.byteLength)
  let binary = ''
  for (let i = 0; i < bytes.length; i++) {
    binary += String.fromCharCode(bytes[i]!)
  }
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '')
}

function mapWebAuthnError(err: unknown): WebAuthnClientError {
  if (err instanceof WebAuthnClientError) return err
  if (err instanceof DOMException) {
    if (err.name === 'NotAllowedError' || err.name === 'AbortError') {
      return new WebAuthnClientError('PASSKEY_CANCELLED', err.message || 'Passkey operation cancelled')
    }
    if (err.name === 'InvalidStateError') {
      return new WebAuthnClientError('PASSKEY_ALREADY_REGISTERED', err.message || 'Passkey already registered')
    }
    if (err.name === 'NotSupportedError' || err.name === 'SecurityError') {
      return new WebAuthnClientError('PASSKEY_UNSUPPORTED', err.message || 'Passkeys are not supported here')
    }
  }
  return new WebAuthnClientError('PASSKEY_FAILED', err instanceof Error ? err.message : 'Passkey operation failed')
}

export async function createPasskeyCredential(
  options: WebAuthnCreationOptions,
): Promise<WebAuthnRegistrationCredential> {
  if (!isWebAuthnSupported()) {
    throw new WebAuthnClientError('PASSKEY_UNSUPPORTED', 'WebAuthn is not supported in this browser')
  }

  try {
    const publicKey: PublicKeyCredentialCreationOptions = {
      challenge: base64UrlToBuffer(options.challenge),
      rp: {
        id: options.rp.id,
        name: options.rp.name,
      },
      user: {
        id: base64UrlToBuffer(options.user.id),
        name: options.user.name,
        displayName: options.user.displayName,
      },
      pubKeyCredParams: options.pubKeyCredParams.map((p) => ({
        type: 'public-key' as const,
        alg: p.alg,
      })),
      timeout: options.timeout,
      attestation: options.attestation as AttestationConveyancePreference,
      excludeCredentials: options.excludeCredentials.map((cred) => ({
        type: 'public-key' as const,
        id: base64UrlToBuffer(cred.id),
        transports: cred.transports as AuthenticatorTransport[] | undefined,
      })),
      authenticatorSelection: {
        residentKey: options.authenticatorSelection.residentKey as ResidentKeyRequirement,
        userVerification: options.authenticatorSelection.userVerification as UserVerificationRequirement,
      },
    }

    const credential = (await navigator.credentials.create({ publicKey })) as PublicKeyCredential | null
    if (!credential) {
      throw new WebAuthnClientError('PASSKEY_CANCELLED', 'No passkey credential returned')
    }

    const response = credential.response as AuthenticatorAttestationResponse
    const transports = typeof response.getTransports === 'function' ? response.getTransports() : []
    return {
      id: credential.id,
      rawId: bufferToBase64Url(credential.rawId),
      type: 'public-key',
      response: {
        clientDataJSON: bufferToBase64Url(response.clientDataJSON),
        attestationObject: bufferToBase64Url(response.attestationObject),
        transports,
      },
    }
  } catch (err) {
    throw mapWebAuthnError(err)
  }
}

export async function getPasskeyAssertion(
  options: WebAuthnRequestOptions,
): Promise<WebAuthnAssertionCredential> {
  if (!isWebAuthnSupported()) {
    throw new WebAuthnClientError('PASSKEY_UNSUPPORTED', 'WebAuthn is not supported in this browser')
  }

  try {
    const publicKey: PublicKeyCredentialRequestOptions = {
      challenge: base64UrlToBuffer(options.challenge),
      rpId: options.rpId,
      timeout: options.timeout,
      userVerification: options.userVerification as UserVerificationRequirement,
      allowCredentials: options.allowCredentials.map((cred) => ({
        type: 'public-key' as const,
        id: base64UrlToBuffer(cred.id),
        transports: cred.transports as AuthenticatorTransport[] | undefined,
      })),
    }

    const credential = (await navigator.credentials.get({ publicKey })) as PublicKeyCredential | null
    if (!credential) {
      throw new WebAuthnClientError('PASSKEY_CANCELLED', 'No passkey assertion returned')
    }

    const response = credential.response as AuthenticatorAssertionResponse
    return {
      id: credential.id,
      rawId: bufferToBase64Url(credential.rawId),
      type: 'public-key',
      response: {
        clientDataJSON: bufferToBase64Url(response.clientDataJSON),
        authenticatorData: bufferToBase64Url(response.authenticatorData),
        signature: bufferToBase64Url(response.signature),
        userHandle: response.userHandle ? bufferToBase64Url(response.userHandle) : null,
      },
    }
  } catch (err) {
    throw mapWebAuthnError(err)
  }
}
