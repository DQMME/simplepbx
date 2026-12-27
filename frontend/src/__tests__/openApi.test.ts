import { describe, expect, it } from 'vitest'
import {
  buildExampleFromSchema,
  buildRequestUrl,
  generateCodeSnippet,
  parseOpenApiDocument,
  resolveSchema,
  type OpenApiDocument,
} from '@/utils/openApi'

const sampleDoc: OpenApiDocument = {
  openapi: '3.1.0',
  info: { title: 'SimplePBX REST API', version: '1.0.0' },
  servers: [{ url: 'https://pbx.example.com' }],
  tags: [{ name: 'Extensions', description: 'Endpoints' }],
  paths: {
    '/api/extensions': {
      get: {
        operationId: 'listExtensions',
        tags: ['Extensions'],
        summary: 'List extensions',
        'x-required-scope': 'extensions:read',
        responses: {
          '200': {
            description: 'OK',
            content: {
              'application/json': {
                schema: { type: 'array', items: { $ref: '#/components/schemas/Extension' } },
              },
            },
          },
        },
      },
      post: {
        operationId: 'createExtension',
        tags: ['Extensions'],
        summary: 'Create extension',
        'x-required-scope': 'extensions:write',
        requestBody: {
          required: true,
          content: {
            'application/json': {
              schema: { $ref: '#/components/schemas/Extension' },
            },
          },
        },
        responses: { '201': { description: 'Created' } },
      },
    },
  },
  components: {
    schemas: {
      Extension: {
        type: 'object',
        required: ['number', 'name'],
        properties: {
          number: { type: 'string', example: '105' },
          name: { type: 'string', example: 'Front Desk' },
          enabled: { type: 'boolean', default: true },
          endpointType: { type: 'string', enum: ['BOTH', 'SIP', 'WEBRTC'] },
        },
      },
      RecursiveNode: {
        type: 'object',
        properties: {
          label: { type: 'string', example: 'root' },
          next: { $ref: '#/components/schemas/RecursiveNode' },
        },
      },
    },
  },
}

describe('openApi utilities', () => {
  it('parses grouped endpoints and preserves scope metadata', () => {
    const groups = parseOpenApiDocument(sampleDoc)
    expect(groups).toHaveLength(1)
    expect(groups[0]?.name).toBe('Extensions')
    expect(groups[0]?.endpoints).toHaveLength(2)
    expect(groups[0]?.endpoints[0]?.requiredScope).toBe('extensions:read')
    expect(groups[0]?.endpoints[1]?.requestContentType).toBe('application/json')
  })

  it('guards against recursive $ref cycles when resolving schemas and building examples', () => {
    const resolved = resolveSchema(sampleDoc, { $ref: '#/components/schemas/RecursiveNode' })
    expect(resolved?.type).toBe('object')
    const example = buildExampleFromSchema(sampleDoc, { $ref: '#/components/schemas/RecursiveNode' }) as Record<
      string,
      unknown
    >
    expect(example.label).toBe('root')
    expect(example.next).toEqual({})
  })

  it('builds clean request examples from schema defaults, enums, and examples', () => {
    const ex = buildExampleFromSchema(sampleDoc, { $ref: '#/components/schemas/Extension' })
    expect(ex).toEqual({
      number: '105',
      name: 'Front Desk',
      enabled: true,
      endpointType: 'BOTH',
    })
  })

  it('encodes path parameters and skips empty query parameters', () => {
    const url = buildRequestUrl(
      'https://pbx.example.com/',
      '/api/voicemail/{mailbox}/{folder}/{msgId}/audio',
      { mailbox: '100', folder: 'IN BOX', msgId: 'msg0001' },
      { search: 'hello', empty: '   ' },
    )
    expect(url).toBe('https://pbx.example.com/api/voicemail/100/IN%20BOX/msg0001/audio?search=hello')
  })

  it('masks tokens by default and safely escapes single quotes in shell snippets', () => {
    const maskedCurl = generateCodeSnippet('curl', {
      method: 'POST',
      url: 'https://pbx.example.com/api/extensions',
      token: "spbx_secret'quote", // secret-scan:allow
      includeRawToken: false,
      bodyText: `{"name":"O'Reilly"}`,
    })
    expect(maskedCurl).toContain('<YOUR_API_TOKEN>')
    expect(maskedCurl).not.toContain('spbx_secret')
    expect(maskedCurl).toContain(`'{"name":"O'\\''Reilly"}'`)

    const rawJs = generateCodeSnippet('javascript', {
      method: 'GET',
      url: 'https://pbx.example.com/api/extensions',
      token: 'spbx_real_token', // secret-scan:allow
      includeRawToken: true,
    })
    expect(rawJs).toContain('Bearer spbx_real_token')

    const py = generateCodeSnippet('python', {
      method: 'GET',
      url: 'https://pbx.example.com/api/extensions',
      token: 'spbx_real_token', // secret-scan:allow
      includeRawToken: false,
    })
    expect(py).toContain('<YOUR_API_TOKEN>')
    expect(py).toContain('import requests')
  })
})
