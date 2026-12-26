import type { ApiErrorPayload } from '@/types/pbx'

export const CSRF_HEADER_NAME = 'X-SimplePBX-CSRF'
export const CSRF_HEADER_VALUE = '1'

const MUTATING_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly details?: unknown

  constructor(status: number, code: string, message: string, details?: unknown) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.details = details
  }
}

type UnauthorizedHandler = () => void
let onUnauthorizedHandler: UnauthorizedHandler | null = null

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null): void {
  onUnauthorizedHandler = handler
}

export interface RequestOptions extends Omit<RequestInit, 'body'> {
  body?: unknown
  skipUnauthorizedRedirect?: boolean
}

function buildHeaders(method: string, existing?: HeadersInit, isJsonBody = false): Headers {
  const headers = new Headers(existing)
  if (!headers.has('Accept')) {
    headers.set('Accept', 'application/json')
  }
  if (isJsonBody && !headers.has('Content-Type')) {
    headers.set('Content-Type', 'application/json')
  }
  if (MUTATING_METHODS.has(method.toUpperCase())) {
    headers.set(CSRF_HEADER_NAME, CSRF_HEADER_VALUE)
  }
  return headers
}

async function parseErrorResponse(response: Response): Promise<ApiError> {
  let payload: Record<string, unknown> | null = null
  try {
    const contentType = response.headers.get('content-type') ?? ''
    if (contentType.includes('application/json')) {
      payload = (await response.json()) as Record<string, unknown>
    } else {
      const text = (await response.text()).trim()
      if (text) {
        return new ApiError(response.status, 'HTTP_ERROR', text)
      }
    }
  } catch {
    // Fall back to HTTP status text when error body cannot be parsed.
  }

  const nestedError =
    payload && typeof payload.error === 'object' && payload.error !== null
      ? (payload.error as Partial<ApiErrorPayload['error']>)
      : null

  if (nestedError) {
    const code = typeof nestedError.code === 'string' && nestedError.code ? nestedError.code : `HTTP_${response.status}`
    const message =
      typeof nestedError.message === 'string' && nestedError.message
        ? nestedError.message
        : response.statusText || `Request failed (${response.status})`
    return new ApiError(response.status, code, message, nestedError.details)
  }

  const flatCode = typeof payload?.error === 'string' && payload.error ? payload.error : `HTTP_${response.status}`
  const flatMessage =
    typeof payload?.message === 'string' && payload.message
      ? payload.message
      : response.statusText || `Request failed (${response.status})`
  return new ApiError(response.status, flatCode, flatMessage, payload?.details)
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const method = (options.method ?? 'GET').toUpperCase()
  const isFormData = typeof FormData !== 'undefined' && options.body instanceof FormData
  const hasJsonBody = options.body !== undefined && !isFormData

  const headers = buildHeaders(method, options.headers, hasJsonBody)
  const fetchBody: BodyInit | undefined = isFormData
    ? (options.body as FormData)
    : hasJsonBody
      ? JSON.stringify(options.body)
      : undefined

  const response = await fetch(path, {
    ...options,
    method,
    headers,
    body: fetchBody,
    credentials: 'same-origin',
  })

  if (!response.ok) {
    if (response.status === 401 && !options.skipUnauthorizedRedirect && onUnauthorizedHandler) {
      onUnauthorizedHandler()
    }
    throw await parseErrorResponse(response)
  }

  if (response.status === 204) {
    return undefined as T
  }

  const contentType = response.headers.get('content-type') ?? ''
  if (!contentType.includes('application/json')) {
    const text = await response.text()
    return (text ? text : undefined) as T
  }
  return (await response.json()) as T
}

export const apiClient = {
  get<T>(path: string, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T> {
    return apiRequest<T>(path, { ...options, method: 'GET' })
  },
  post<T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T> {
    return apiRequest<T>(path, { ...options, method: 'POST', body })
  },
  put<T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T> {
    return apiRequest<T>(path, { ...options, method: 'PUT', body })
  },
  patch<T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T> {
    return apiRequest<T>(path, { ...options, method: 'PATCH', body })
  },
  delete<T>(path: string, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T> {
    return apiRequest<T>(path, { ...options, method: 'DELETE' })
  },
  upload<T>(path: string, formData: FormData, options?: Omit<RequestOptions, 'method' | 'body'>): Promise<T> {
    return apiRequest<T>(path, { ...options, method: 'POST', body: formData })
  },
  async downloadBlob(
    path: string,
    filename: string,
    options: Omit<RequestOptions, 'body'> = {},
  ): Promise<void> {
    const method = (options.method ?? 'GET').toUpperCase()
    const headers = buildHeaders(method, options.headers, false)
    const response = await fetch(path, {
      ...options,
      method,
      headers,
      credentials: 'same-origin',
    })
    if (!response.ok) {
      if (response.status === 401 && !options.skipUnauthorizedRedirect && onUnauthorizedHandler) {
        onUnauthorizedHandler()
      }
      throw await parseErrorResponse(response)
    }
    const blob = await response.blob()
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = filename
    document.body.appendChild(link)
    link.click()
    link.remove()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  },
}

export function buildQueryString(params: Record<string, string | number | boolean | null | undefined>): string {
  const qs = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && String(value) !== '') {
      qs.set(key, String(value))
    }
  }
  const encoded = qs.toString()
  return encoded ? `?${encoded}` : ''
}
