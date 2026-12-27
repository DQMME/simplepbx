export interface OpenApiSchema {
  $ref?: string
  type?: string | string[]
  format?: string
  description?: string
  enum?: unknown[]
  default?: unknown
  example?: unknown
  minimum?: number
  maximum?: number
  properties?: Record<string, OpenApiSchema>
  required?: string[]
  items?: OpenApiSchema
  additionalProperties?: boolean | OpenApiSchema
}

export interface OpenApiParameter {
  name: string
  in: 'path' | 'query' | 'header' | 'cookie'
  required?: boolean
  description?: string
  schema?: OpenApiSchema
}

export interface OpenApiMediaType {
  schema?: OpenApiSchema
  example?: unknown
}

export interface OpenApiResponse {
  description?: string
  content?: Record<string, OpenApiMediaType>
}

export interface OpenApiOperation {
  operationId?: string
  tags?: string[]
  summary?: string
  description?: string
  security?: Array<Record<string, string[]>>
  'x-required-scope'?: string
  parameters?: OpenApiParameter[]
  requestBody?: {
    required?: boolean
    description?: string
    content?: Record<string, OpenApiMediaType>
  }
  responses?: Record<string, OpenApiResponse>
}

export interface OpenApiTag {
  name: string
  description?: string
}

export interface OpenApiDocument {
  openapi: string
  info: {
    title: string
    version: string
    description?: string
  }
  servers?: Array<{ url: string; description?: string }>
  tags?: OpenApiTag[]
  paths: Record<string, Record<string, OpenApiOperation>>
  components?: {
    schemas?: Record<string, OpenApiSchema>
    securitySchemes?: Record<string, unknown>
  }
}

export type HttpMethodLower = 'get' | 'post' | 'put' | 'patch' | 'delete'

export interface ParsedEndpoint {
  key: string
  method: HttpMethodLower
  path: string
  tag: string
  operationId: string
  summary: string
  description: string
  requiredScope: string | null
  isPublic: boolean
  isMultipart: boolean
  parameters: OpenApiParameter[]
  requestContentType: string | null
  requestSchema: OpenApiSchema | null
  responses: Array<{
    status: string
    description: string
    contentType: string | null
    schema: OpenApiSchema | null
  }>
}

export interface EndpointGroup {
  name: string
  description: string
  endpoints: ParsedEndpoint[]
}

const HTTP_METHODS: HttpMethodLower[] = ['get', 'post', 'put', 'patch', 'delete']
const MAX_SCHEMA_DEPTH = 6

export function endpointKey(method: string, path: string): string {
  return `${method.toLowerCase()} ${path}`
}

export function primaryType(schema?: OpenApiSchema | null): string {
  if (!schema) return 'any'
  if (typeof schema.type === 'string') return schema.type
  if (Array.isArray(schema.type)) {
    const nonNull = schema.type.find((t) => t !== 'null')
    return nonNull ?? 'null'
  }
  if (schema.properties) return 'object'
  if (schema.items) return 'array'
  return 'any'
}

export function isNullable(schema?: OpenApiSchema | null): boolean {
  if (!schema) return false
  return Array.isArray(schema.type) && schema.type.includes('null')
}

export function resolveSchema(
  doc: OpenApiDocument | null,
  schema: OpenApiSchema | undefined | null,
  depth = 0,
  seenRefs: ReadonlySet<string> = new Set(),
): OpenApiSchema | null {
  if (!schema) return null
  if (depth >= MAX_SCHEMA_DEPTH) return schema
  if (!schema.$ref) return schema

  const ref = schema.$ref
  const prefix = '#/components/schemas/'
  if (!ref.startsWith(prefix) || seenRefs.has(ref)) {
    return { type: 'object', description: schema.description ?? ref.slice(prefix.length) }
  }
  const name = ref.slice(prefix.length)
  const target = doc?.components?.schemas?.[name]
  if (!target) {
    return { type: 'object', description: name }
  }
  const nextSeen = new Set(seenRefs)
  nextSeen.add(ref)
  return resolveSchema(doc, target, depth + 1, nextSeen)
}

export function buildExampleFromSchema(
  doc: OpenApiDocument | null,
  rawSchema: OpenApiSchema | undefined | null,
  depth = 0,
  seenRefs: ReadonlySet<string> = new Set(),
): unknown {
  if (!rawSchema || depth >= MAX_SCHEMA_DEPTH) return null
  if (rawSchema.example !== undefined) return rawSchema.example
  if (rawSchema.$ref) {
    const ref = rawSchema.$ref
    if (seenRefs.has(ref)) return {}
    const prefix = '#/components/schemas/'
    const target = ref.startsWith(prefix) ? doc?.components?.schemas?.[ref.slice(prefix.length)] : undefined
    if (!target) return {}
    const nextSeen = new Set(seenRefs)
    nextSeen.add(ref)
    return buildExampleFromSchema(doc, target, depth + 1, nextSeen)
  }

  const resolved = resolveSchema(doc, rawSchema, depth, seenRefs)
  if (!resolved) return null
  if (resolved.default !== undefined) return resolved.default
  if (Array.isArray(resolved.enum) && resolved.enum.length > 0) return resolved.enum[0]

  const kind = primaryType(resolved)
  if (kind === 'object') {
    if (!resolved.properties) return {}
    const result: Record<string, unknown> = {}
    for (const [key, prop] of Object.entries(resolved.properties)) {
      if (prop.format === 'binary') continue
      result[key] = buildExampleFromSchema(doc, prop, depth + 1, seenRefs)
    }
    return result
  }
  if (kind === 'array') {
    if (!resolved.items) return []
    const sample = buildExampleFromSchema(doc, resolved.items, depth + 1, seenRefs)
    return sample === null || sample === undefined ? [] : [sample]
  }
  if (kind === 'integer' || kind === 'number') {
    if (typeof resolved.minimum === 'number') return resolved.minimum
    return 0
  }
  if (kind === 'boolean') return false
  if (kind === 'string') {
    if (resolved.format === 'date-time') return '2027-01-01T12:00:00Z'
    if (resolved.format === 'date') return '2027-01-01'
    if (resolved.format === 'email') return 'user@example.com'
    return ''
  }
  return null
}

export function parseOpenApiDocument(doc: OpenApiDocument): EndpointGroup[] {
  const tagDescMap = new Map<string, string>()
  const orderedGroups = new Map<string, EndpointGroup>()

  for (const tag of doc.tags ?? []) {
    tagDescMap.set(tag.name, tag.description ?? '')
    orderedGroups.set(tag.name, { name: tag.name, description: tag.description ?? '', endpoints: [] })
  }

  for (const [path, pathItem] of Object.entries(doc.paths ?? {})) {
    for (const method of HTTP_METHODS) {
      const op = pathItem?.[method]
      if (!op) continue

      const tagName = op.tags?.[0] ?? 'Other'
      let group = orderedGroups.get(tagName)
      if (!group) {
        group = { name: tagName, description: tagDescMap.get(tagName) ?? '', endpoints: [] }
        orderedGroups.set(tagName, group)
      }

      const contentMap = op.requestBody?.content ?? {}
      const requestContentType = contentMap['application/json']
        ? 'application/json'
        : contentMap['multipart/form-data']
          ? 'multipart/form-data'
          : (Object.keys(contentMap)[0] ?? null)
      const requestSchema = requestContentType ? (contentMap[requestContentType]?.schema ?? null) : null

      const responses = Object.entries(op.responses ?? {})
        .sort(([a], [b]) => a.localeCompare(b))
        .map(([status, resp]) => {
          const rContent = resp.content ?? {}
          const rType = rContent['application/json'] ? 'application/json' : (Object.keys(rContent)[0] ?? null)
          return {
            status,
            description: resp.description ?? '',
            contentType: rType,
            schema: rType ? (rContent[rType]?.schema ?? null) : null,
          }
        })

      group.endpoints.push({
        key: endpointKey(method, path),
        method,
        path,
        tag: tagName,
        operationId: op.operationId ?? `${method}_${path}`,
        summary: op.summary ?? `${method.toUpperCase()} ${path}`,
        description: op.description ?? '',
        requiredScope: op['x-required-scope'] ?? null,
        isPublic: Array.isArray(op.security) && op.security.length === 0,
        isMultipart: requestContentType === 'multipart/form-data',
        parameters: op.parameters ?? [],
        requestContentType,
        requestSchema,
        responses,
      })
    }
  }

  return Array.from(orderedGroups.values()).filter((g) => g.endpoints.length > 0)
}

export function buildRequestUrl(
  baseUrl: string,
  path: string,
  pathParams: Record<string, string>,
  queryParams: Record<string, string>,
): string {
  const cleanBase = baseUrl.trim().replace(/\/+$/, '')
  const resolvedPath = path.replace(/\{([^}]+)\}/g, (_match, rawName: string) => {
    const val = (pathParams[rawName] ?? '').trim()
    return val ? encodeURIComponent(val) : `{${rawName}}`
  })
  const search = new URLSearchParams()
  for (const [key, value] of Object.entries(queryParams)) {
    const trimmed = value.trim()
    if (trimmed) search.set(key, trimmed)
  }
  const qs = search.toString()
  return `${cleanBase}${resolvedPath}${qs ? `?${qs}` : ''}`
}

export interface CodeSnippetOptions {
  method: string
  url: string
  token?: string
  includeRawToken?: boolean
  isPublic?: boolean
  isMultipart?: boolean
  bodyText?: string
}

function escapeSingleQuotedShell(value: string): string {
  return value.replace(/'/g, `'\\''`)
}

export function generateCodeSnippet(lang: 'curl' | 'javascript' | 'python', opts: CodeSnippetOptions): string {
  const method = opts.method.toUpperCase()
  const bearer = opts.isPublic
    ? null
    : opts.includeRawToken && opts.token?.trim()
      ? opts.token.trim()
      : '<YOUR_API_TOKEN>'
  const hasBody = method !== 'GET' && method !== 'DELETE' && !opts.isMultipart && Boolean(opts.bodyText?.trim())
  const compactBody = hasBody ? opts.bodyText!.trim() : ''

  if (lang === 'curl') {
    const lines: string[] = [`curl -X ${method} '${escapeSingleQuotedShell(opts.url)}'`]
    if (bearer) {
      lines.push(`  -H 'Authorization: Bearer ${escapeSingleQuotedShell(bearer)}'`)
    }
    if (opts.isMultipart) {
      lines.push(`  -F 'file=@./sample.wav'`)
    } else if (hasBody) {
      lines.push(`  -H 'Content-Type: application/json'`)
      lines.push(`  -d '${escapeSingleQuotedShell(compactBody)}'`)
    }
    return lines.join(' \\\n')
  }

  if (lang === 'javascript') {
    const headerLines: string[] = []
    if (bearer) {
      headerLines.push(`    'Authorization': 'Bearer ${bearer.replace(/'/g, "\\'")}',`)
    }
    if (hasBody) {
      headerLines.push(`    'Content-Type': 'application/json',`)
    }
    const parts: string[] = [
      `const response = await fetch(${JSON.stringify(opts.url)}, {`,
      `  method: ${JSON.stringify(method)},`,
    ]
    if (headerLines.length > 0) {
      parts.push('  headers: {')
      parts.push(...headerLines)
      parts.push('  },')
    }
    if (opts.isMultipart) {
      parts.push('  body: formData, // FormData containing "file"')
    } else if (hasBody) {
      parts.push(`  body: JSON.stringify(${compactBody}),`)
    }
    parts.push('});')
    parts.push('const data = await response.json();')
    parts.push('console.log(response.status, data);')
    return parts.join('\n')
  }

  // python
  const lines: string[] = ['import requests', '']
  const headers: string[] = []
  if (bearer) {
    headers.push(`    "Authorization": f"Bearer {${JSON.stringify(bearer)}}",`)
  }
  if (hasBody) {
    headers.push(`    "Content-Type": "application/json",`)
  }
  if (headers.length > 0) {
    lines.push('headers = {')
    lines.push(...headers)
    lines.push('}')
  }
  const args: string[] = [JSON.stringify(opts.url)]
  if (headers.length > 0) args.push('headers=headers')
  if (opts.isMultipart) {
    lines.push('with open("sample.wav", "rb") as f:')
    lines.push(`    response = requests.${method.toLowerCase()}(${args.join(', ')}, files={"file": f}, timeout=15)`)
  } else if (hasBody) {
    args.push(`data=${JSON.stringify(compactBody)}`)
    args.push('timeout=15')
    lines.push(`response = requests.${method.toLowerCase()}(${args.join(', ')})`)
  } else {
    args.push('timeout=15')
    lines.push(`response = requests.${method.toLowerCase()}(${args.join(', ')})`)
  }
  lines.push('print(response.status_code, response.json())')
  return lines.join('\n')
}
