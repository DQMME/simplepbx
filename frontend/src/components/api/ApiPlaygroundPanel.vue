<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { AlertTriangle, Check, Copy, Play, RotateCcw, Sparkles } from 'lucide-vue-next'
import { CSRF_HEADER_NAME, CSRF_HEADER_VALUE } from '@/api/client'
import { useApiPlaygroundStore } from '@/stores/apiPlayground'
import { useToastStore } from '@/stores/toast'
import {
  buildExampleFromSchema,
  buildRequestUrl,
  generateCodeSnippet,
  type OpenApiDocument,
  type ParsedEndpoint,
} from '@/utils/openApi'

type SnippetLang = 'curl' | 'javascript' | 'python'

const props = defineProps<{
  doc: OpenApiDocument
  endpoint: ParsedEndpoint
  baseUrl: string
}>()

const { t } = useI18n()
const playground = useApiPlaygroundStore()
const toast = useToastStore()

const lang = ref<SnippetLang>('curl')
const includeRawToken = ref(false)
const pathParams = reactive<Record<string, string>>({})
const queryParams = reactive<Record<string, string>>({})
const bodyText = ref('')
const uploadFile = ref<File | null>(null)
const uploadFields = reactive({
  name: '',
  category: 'ANNOUNCEMENT',
  mohClass: 'default',
})

const sending = ref(false)
const copiedKey = ref('')
const responseState = ref<{
  status: number
  statusText: string
  latencyMs: number
  contentType: string
  body: string
  isJson: boolean
} | null>(null)
const requestError = ref('')

const isMutating = computed(() => ['post', 'put', 'patch', 'delete'].includes(props.endpoint.method))
const pathParamDefs = computed(() => props.endpoint.parameters.filter((p) => p.in === 'path'))
const queryParamDefs = computed(() => props.endpoint.parameters.filter((p) => p.in === 'query'))
const isAudioUpload = computed(() => props.endpoint.isMultipart && props.endpoint.path === '/api/audio')

const hasJsonBody = computed(
  () => isMutating.value && !props.endpoint.isMultipart && Boolean(props.endpoint.requestSchema),
)

const resolvedUrl = computed(() =>
  buildRequestUrl(props.baseUrl, props.endpoint.path, pathParams, queryParams),
)

const snippet = computed(() =>
  generateCodeSnippet(lang.value, {
    method: props.endpoint.method,
    url: resolvedUrl.value,
    token: playground.token,
    includeRawToken: includeRawToken.value,
    isPublic: props.endpoint.isPublic,
    isMultipart: props.endpoint.isMultipart,
    bodyText: bodyText.value,
  }),
)

const statusBadgeClasses = computed(() => {
  const s = responseState.value?.status ?? 0
  if (s >= 200 && s < 300) {
    return 'bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-500/15 dark:text-emerald-300 dark:border-emerald-500/30'
  }
  if (s >= 400) {
    return 'bg-rose-50 text-rose-700 border-rose-200 dark:bg-rose-500/15 dark:text-rose-300 dark:border-rose-500/30'
  }
  return 'bg-amber-50 text-amber-800 border-amber-200 dark:bg-amber-500/15 dark:text-amber-300 dark:border-amber-500/30'
})

function resetForEndpoint(): void {
  Object.keys(pathParams).forEach((k) => delete pathParams[k])
  Object.keys(queryParams).forEach((k) => delete queryParams[k])
  for (const param of pathParamDefs.value) {
    pathParams[param.name] = param.schema?.example !== undefined ? String(param.schema.example) : ''
  }
  for (const param of queryParamDefs.value) {
    queryParams[param.name] = ''
  }
  resetBody()
  uploadFile.value = null
  responseState.value = null
  requestError.value = ''
}

function resetBody(): void {
  if (!hasJsonBody.value || !props.endpoint.requestSchema) {
    bodyText.value = ''
    return
  }
  const example = buildExampleFromSchema(props.doc, props.endpoint.requestSchema)
  bodyText.value = example !== null && example !== undefined ? JSON.stringify(example, null, 2) : '{}'
}

function formatJsonBody(): void {
  if (!bodyText.value.trim()) return
  try {
    const parsed = JSON.parse(bodyText.value)
    bodyText.value = JSON.stringify(parsed, null, 2)
  } catch {
    toast.warning(t('apiDocs.playground.invalidJson'))
  }
}

function onFileChange(event: Event): void {
  const input = event.target as HTMLInputElement
  uploadFile.value = input.files?.[0] ?? null
}

async function copyText(text: string, key: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text)
    copiedKey.value = key
    toast.success(t('common.copied'))
    setTimeout(() => {
      if (copiedKey.value === key) copiedKey.value = ''
    }, 1800)
  } catch {
    toast.error(t('common.unknownError'))
  }
}

async function sendRequest(): Promise<void> {
  requestError.value = ''
  responseState.value = null

  if (resolvedUrl.value.includes('{') && resolvedUrl.value.includes('}')) {
    requestError.value = t('apiDocs.playground.missingPathParam')
    return
  }

  const headers = new Headers()
  headers.set('Accept', 'application/json')

  const usingToken = !props.endpoint.isPublic && playground.authMode === 'token'
  if (usingToken) {
    if (!playground.token.trim()) {
      requestError.value = t('apiDocs.playground.missingToken')
      return
    }
    headers.set('Authorization', `Bearer ${playground.token.trim()}`)
  } else if (!props.endpoint.isPublic && isMutating.value) {
    headers.set(CSRF_HEADER_NAME, CSRF_HEADER_VALUE)
  }

  let fetchBody: BodyInit | undefined
  if (props.endpoint.isMultipart) {
    if (!uploadFile.value) {
      requestError.value = t('apiDocs.playground.missingFile')
      return
    }
    const fd = new FormData()
    fd.append('file', uploadFile.value)
    if (isAudioUpload.value) {
      if (uploadFields.name.trim()) fd.append('name', uploadFields.name.trim())
      fd.append('category', uploadFields.category)
      if (uploadFields.category === 'MOH' && uploadFields.mohClass.trim()) {
        fd.append('mohClass', uploadFields.mohClass.trim())
      }
    }
    fetchBody = fd
  } else if (hasJsonBody.value && bodyText.value.trim()) {
    try {
      JSON.parse(bodyText.value)
    } catch {
      requestError.value = t('apiDocs.playground.invalidJson')
      return
    }
    headers.set('Content-Type', 'application/json')
    fetchBody = bodyText.value
  }

  sending.value = true
  const start = performance.now()
  try {
    const res = await fetch(resolvedUrl.value, {
      method: props.endpoint.method.toUpperCase(),
      headers,
      body: fetchBody,
      credentials: usingToken ? 'omit' : 'same-origin',
    })
    const latencyMs = Math.round(performance.now() - start)
    const contentType = res.headers.get('content-type') ?? ''

    let formattedBody = ''
    let isJson = false
    if (contentType.includes('application/json')) {
      const text = await res.text()
      try {
        formattedBody = JSON.stringify(JSON.parse(text), null, 2)
        isJson = true
      } catch {
        formattedBody = text
      }
    } else if (
      contentType.startsWith('audio/') ||
      contentType.includes('application/gzip') ||
      contentType.includes('octet-stream')
    ) {
      const blob = await res.blob()
      formattedBody = `[Binary ${contentType || 'stream'} — ${blob.size.toLocaleString()} bytes]`
    } else {
      formattedBody = await res.text()
    }

    responseState.value = {
      status: res.status,
      statusText: res.statusText,
      latencyMs,
      contentType: contentType || '—',
      body: formattedBody,
      isJson,
    }
  } catch (err) {
    requestError.value = err instanceof Error ? err.message : t('common.unknownError')
  } finally {
    sending.value = false
  }
}

watch(
  () => props.endpoint.key,
  () => resetForEndpoint(),
  { immediate: true },
)
</script>

<template>
  <div class="space-y-4">
    <!-- Code example card -->
    <section class="overflow-hidden rounded-xl border border-line bg-zinc-950 text-zinc-100">
      <div class="flex flex-wrap items-center justify-between gap-2 border-b border-zinc-800 px-3 py-2">
        <div class="flex items-center gap-1">
          <button
            v-for="item in (['curl', 'javascript', 'python'] as SnippetLang[])"
            :key="item"
            type="button"
            class="rounded-md px-2.5 py-1 text-xs font-medium transition-colors"
            :class="lang === item ? 'bg-zinc-800 text-zinc-50' : 'text-zinc-400 hover:text-zinc-200'"
            @click="lang = item"
          >
            {{ item === 'curl' ? 'cURL' : item === 'javascript' ? 'JavaScript' : 'Python' }}
          </button>
        </div>

        <div class="flex items-center gap-2">
          <label
            v-if="!endpoint.isPublic && playground.token"
            class="flex cursor-pointer items-center gap-1.5 text-[11px] text-zinc-400 hover:text-zinc-200"
          >
            <input v-model="includeRawToken" type="checkbox" class="h-3.5 w-3.5 accent-emerald-500" />
            <span>{{ t('apiDocs.playground.includeToken') }}</span>
          </label>
          <button
            type="button"
            class="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs text-zinc-300 transition-colors hover:bg-zinc-800 hover:text-white"
            @click="copyText(snippet, 'snippet')"
          >
            <Check v-if="copiedKey === 'snippet'" class="h-3.5 w-3.5 text-emerald-400" />
            <Copy v-else class="h-3.5 w-3.5" />
            <span>{{ t('common.copy') }}</span>
          </button>
        </div>
      </div>

      <pre class="max-h-72 overflow-auto p-3.5 font-mono text-[11.5px] leading-5 text-zinc-100"><code>{{ snippet }}</code></pre>
    </section>

    <!-- Interactive Playground card -->
    <section class="pbx-card space-y-4 p-4">
      <div class="flex items-center justify-between gap-2">
        <h3 class="text-sm font-semibold text-ink">{{ t('apiDocs.playground.title') }}</h3>
        <span class="rounded bg-subtle px-2 py-0.5 font-mono text-[10px] text-ink-muted">
          {{ endpoint.isPublic ? 'PUBLIC' : playground.authMode === 'token' ? 'BEARER' : 'SESSION' }}
        </span>
      </div>

      <div
        v-if="isMutating"
        class="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
      >
        <AlertTriangle class="mt-0.5 h-3.5 w-3.5 shrink-0" />
        <span>{{ t('apiDocs.playground.mutatingWarning') }}</span>
      </div>

      <!-- Path params -->
      <div v-if="pathParamDefs.length > 0" class="space-y-2">
        <div class="text-xs font-medium text-ink">{{ t('apiDocs.playground.pathParams') }}</div>
        <div v-for="param in pathParamDefs" :key="param.name">
          <label :for="`path-${param.name}`" class="pbx-label text-xs font-mono">{{ param.name }}</label>
          <input
            :id="`path-${param.name}`"
            v-model="pathParams[param.name]"
            type="text"
            class="pbx-input py-1.5 font-mono text-xs"
            :placeholder="param.description"
          />
        </div>
      </div>

      <!-- Query params -->
      <div v-if="queryParamDefs.length > 0" class="space-y-2">
        <div class="text-xs font-medium text-ink">{{ t('apiDocs.playground.queryParams') }}</div>
        <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
          <div v-for="param in queryParamDefs" :key="param.name">
            <label :for="`query-${param.name}`" class="pbx-label text-xs font-mono">{{ param.name }}</label>
            <input
              :id="`query-${param.name}`"
              v-model="queryParams[param.name]"
              type="text"
              class="pbx-input py-1.5 font-mono text-xs"
              :placeholder="param.description"
            />
          </div>
        </div>
      </div>

      <!-- Multipart file upload -->
      <div v-if="endpoint.isMultipart" class="space-y-2.5">
        <div>
          <label class="pbx-label text-xs">file</label>
          <input type="file" class="pbx-input py-1.5 text-xs" @change="onFileChange" />
        </div>
        <div v-if="isAudioUpload" class="grid grid-cols-2 gap-2">
          <div>
            <label class="pbx-label text-xs">name</label>
            <input v-model="uploadFields.name" type="text" class="pbx-input py-1.5 text-xs" />
          </div>
          <div>
            <label class="pbx-label text-xs">category</label>
            <select v-model="uploadFields.category" class="pbx-input py-1.5 text-xs">
              <option value="ANNOUNCEMENT">ANNOUNCEMENT</option>
              <option value="MOH">MOH</option>
            </select>
          </div>
        </div>
      </div>

      <!-- JSON body editor -->
      <div v-if="hasJsonBody" class="space-y-1.5">
        <div class="flex items-center justify-between gap-2">
          <label for="playground-body" class="text-xs font-medium text-ink">{{ t('apiDocs.playground.requestBody') }}</label>
          <div class="flex items-center gap-1">
            <button type="button" class="pbx-btn pbx-btn-ghost h-6 px-2 text-[11px]" @click="formatJsonBody">
              <Sparkles class="h-3 w-3 shrink-0" />
              <span>{{ t('apiDocs.playground.formatJson') }}</span>
            </button>
            <button type="button" class="pbx-btn pbx-btn-ghost h-6 px-2 text-[11px]" @click="resetBody">
              <RotateCcw class="h-3 w-3 shrink-0" />
              <span>{{ t('common.reset') }}</span>
            </button>
          </div>
        </div>
        <textarea
          id="playground-body"
          v-model="bodyText"
          rows="8"
          spellcheck="false"
          class="pbx-input resize-y bg-zinc-950 font-mono text-[11.5px] leading-5 text-zinc-100"
        />
      </div>

      <button
        type="button"
        class="pbx-btn pbx-btn-primary w-full"
        :disabled="sending"
        @click="sendRequest"
      >
        <Play class="h-4 w-4 shrink-0" />
        <span>{{ sending ? t('apiDocs.playground.sending') : t('apiDocs.playground.send') }}</span>
      </button>

      <p v-if="requestError" role="alert" class="rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300">
        {{ requestError }}
      </p>

      <!-- Response viewer -->
      <div v-if="responseState" class="space-y-2 border-t border-line pt-3">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="flex items-center gap-2">
            <span class="rounded-md border px-2 py-0.5 font-mono text-xs font-semibold tabular-nums" :class="statusBadgeClasses">
              {{ responseState.status }} {{ responseState.statusText }}
            </span>
            <span class="font-mono text-xs text-ink-subtle tabular-nums">{{ responseState.latencyMs }} ms</span>
          </div>
          <button
            type="button"
            class="pbx-btn pbx-btn-ghost h-7 px-2 text-xs"
            @click="copyText(responseState.body, 'response')"
          >
            <Check v-if="copiedKey === 'response'" class="h-3.5 w-3.5 text-emerald-600" />
            <Copy v-else class="h-3.5 w-3.5" />
            <span>{{ t('common.copy') }}</span>
          </button>
        </div>
        <div class="truncate font-mono text-[11px] text-ink-subtle">{{ responseState.contentType }}</div>
        <pre class="max-h-72 overflow-auto rounded-lg bg-zinc-950 p-3 font-mono text-[11.5px] leading-5 text-zinc-100"><code>{{ responseState.body || '(empty response)' }}</code></pre>
      </div>
    </section>
  </div>
</template>
