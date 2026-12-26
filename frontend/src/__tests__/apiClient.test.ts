import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  ApiError,
  CSRF_HEADER_NAME,
  CSRF_HEADER_VALUE,
  apiClient,
  setUnauthorizedHandler,
} from '@/api/client'

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'content-type': 'application/json' },
  })
}

describe('apiClient', () => {
  beforeEach(() => {
    setUnauthorizedHandler(null)
    vi.restoreAllMocks()
  })

  it('omits CSRF header on GET and uses same-origin credentials', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(jsonResponse({ ok: true }))

    const result = await apiClient.get<{ ok: boolean }>('/api/health')

    expect(result).toEqual({ ok: true })
    expect(fetchSpy).toHaveBeenCalledTimes(1)
    const init = fetchSpy.mock.calls[0]?.[1]
    const headers = new Headers(init?.headers)
    expect(init?.credentials).toBe('same-origin')
    expect(init?.method).toBe('GET')
    expect(headers.has(CSRF_HEADER_NAME)).toBe(false)
  })

  it.each(['post', 'put', 'patch', 'delete'] as const)(
    'sends X-SimplePBX-CSRF header on %s requests',
    async (method) => {
      const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(jsonResponse({ ok: true }))

      if (method === 'delete') {
        await apiClient.delete('/api/extensions/1')
      } else {
        await apiClient[method]('/api/extensions/1', { name: 'Desk' })
      }

      const init = fetchSpy.mock.calls[0]?.[1]
      const headers = new Headers(init?.headers)
      expect(headers.get(CSRF_HEADER_NAME)).toBe(CSRF_HEADER_VALUE)
      expect(init?.credentials).toBe('same-origin')
    },
  )

  it('parses structured nested backend error JSON into ApiError', async () => {
    vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(
      jsonResponse(
        {
          error: {
            code: 'CONFLICT',
            message: 'Extension number already exists',
            details: {
              references: [{ type: 'RING_GROUP', id: 1, name: 'Support', field: 'memberExtensionIds' }],
            },
          },
        },
        409,
      ),
    )

    await expect(apiClient.post('/api/extensions', { number: '100' })).rejects.toMatchObject({
      name: 'ApiError',
      status: 409,
      code: 'CONFLICT',
      message: 'Extension number already exists',
      details: {
        references: [{ type: 'RING_GROUP', id: 1, name: 'Support', field: 'memberExtensionIds' }],
      },
    })
  })

  it('invokes unauthorized handler on 401 unless skipped', async () => {
    const onUnauthorized = vi.fn()
    setUnauthorizedHandler(onUnauthorized)

    vi.spyOn(globalThis, 'fetch')
      .mockResolvedValueOnce(jsonResponse({ error: 'UNAUTHORIZED', message: 'Expired' }, 401))
      .mockResolvedValueOnce(jsonResponse({ error: 'UNAUTHORIZED', message: 'Bad login' }, 401))

    await expect(apiClient.get('/api/dashboard')).rejects.toBeInstanceOf(ApiError)
    expect(onUnauthorized).toHaveBeenCalledTimes(1)

    await expect(
      apiClient.post('/api/auth/login', { username: 'a', password: 'b' }, { skipUnauthorizedRedirect: true }),
    ).rejects.toBeInstanceOf(ApiError)
    expect(onUnauthorized).toHaveBeenCalledTimes(1)
  })

  it('uploads FormData without forcing application/json content-type', async () => {
    const fetchSpy = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce(jsonResponse({ id: 7 }))
    const formData = new FormData()
    formData.append('name', 'Greeting')

    await apiClient.upload('/api/audio', formData)

    const init = fetchSpy.mock.calls[0]?.[1]
    const headers = new Headers(init?.headers)
    expect(headers.get(CSRF_HEADER_NAME)).toBe(CSRF_HEADER_VALUE)
    expect(headers.has('Content-Type')).toBe(false)
    expect(init?.body).toBe(formData)
  })
})
