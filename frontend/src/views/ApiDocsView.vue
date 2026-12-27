<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  Check,
  CheckCircle2,
  Copy,
  Download,
  KeyRound,
  Lock,
  Menu,
  Search,
  ShieldCheck,
  X,
  XCircle,
} from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useApiPlaygroundStore } from '@/stores/apiPlayground'
import { useToastStore } from '@/stores/toast'
import ApiSchemaTable from '@/components/api/ApiSchemaTable.vue'
import ApiPlaygroundPanel from '@/components/api/ApiPlaygroundPanel.vue'
import {
  endpointKey,
  parseOpenApiDocument,
  type OpenApiDocument,
  type ParsedEndpoint,
} from '@/utils/openApi'
import type { ApiScopeCatalog, WhoamiResponse } from '@/types/pbx'

type ActiveSection = 'quickstart' | 'scopes' | 'endpoint'

const { t, locale } = useI18n()
const playground = useApiPlaygroundStore()
const toast = useToastStore()

const loading = ref(true)
const loadError = ref('')
const openApiDoc = ref<OpenApiDocument | null>(null)
const scopeCatalog = ref<ApiScopeCatalog>({ scopes: [], presets: [] })
const searchQuery = ref('')
const activeSection = ref<ActiveSection>('quickstart')
const selectedEndpointKey = ref('')
const mobileNavOpen = ref(false)
const verifyingToken = ref(false)
const verifyError = ref('')
const copiedKey = ref('')
const searchInputRef = ref<HTMLInputElement | null>(null)

const groups = computed(() => (openApiDoc.value ? parseOpenApiDocument(openApiDoc.value) : []))
const allEndpoints = computed(() => groups.value.flatMap((g) => g.endpoints))

const filteredGroups = computed(() => {
  const q = searchQuery.value.trim().toLowerCase()
  if (!q) return groups.value
  return groups.value
    .map((g) => ({
      ...g,
      endpoints: g.endpoints.filter(
        (ep) =>
          ep.path.toLowerCase().includes(q) ||
          ep.method.toLowerCase().includes(q) ||
          ep.summary.toLowerCase().includes(q) ||
          (ep.requiredScope ?? '').toLowerCase().includes(q) ||
          g.name.toLowerCase().includes(q),
      ),
    }))
    .filter((g) => g.endpoints.length > 0)
})

const selectedEndpoint = computed<ParsedEndpoint | null>(() => {
  if (!selectedEndpointKey.value) return allEndpoints.value[0] ?? null
  return allEndpoints.value.find((ep) => ep.key === selectedEndpointKey.value) ?? allEndpoints.value[0] ?? null
})

const baseUrl = computed(() => openApiDoc.value?.servers?.[0]?.url || window.location.origin)

const verifiedHasScope = computed(() => {
  const ep = selectedEndpoint.value
  if (!ep || ep.isPublic || !ep.requiredScope) return null
  if (playground.authMode !== 'token' || !playground.verifiedIdentity) return null
  return playground.verifiedIdentity.scopes.includes(ep.requiredScope)
})

const quickStartCurl = computed(
  () =>
    `# 1. Verify token identity & granted scopes\ncurl -H 'Authorization: Bearer <YOUR_API_TOKEN>' '${baseUrl.value}/api/whoami'\n\n# 2. List extensions\ncurl -H 'Authorization: Bearer <YOUR_API_TOKEN>' '${baseUrl.value}/api/extensions'`,
)

const errorExampleJson = JSON.stringify(
  {
    error: {
      code: 'INSUFFICIENT_SCOPE',
      message: "API token is missing required scope 'extensions:write'",
      details: { requiredScope: 'extensions:write' },
    },
  },
  null,
  2,
)

function methodBadgeClass(method: string): string {
  const m = method.toLowerCase()
  if (m === 'get') return 'bg-emerald-50 text-emerald-700 border-emerald-200 dark:bg-emerald-500/15 dark:text-emerald-300 dark:border-emerald-500/30'
  if (m === 'post') return 'bg-sky-50 text-sky-700 border-sky-200 dark:bg-sky-500/15 dark:text-sky-300 dark:border-sky-500/30'
  if (m === 'put' || m === 'patch') return 'bg-amber-50 text-amber-800 border-amber-200 dark:bg-amber-500/15 dark:text-amber-300 dark:border-amber-500/30'
  return 'bg-rose-50 text-rose-700 border-rose-200 dark:bg-rose-500/15 dark:text-rose-300 dark:border-rose-500/30'
}

function methodTextClass(method: string): string {
  const m = method.toLowerCase()
  if (m === 'get') return 'text-emerald-700 dark:text-emerald-400'
  if (m === 'post') return 'text-sky-700 dark:text-sky-400'
  if (m === 'put' || m === 'patch') return 'text-amber-700 dark:text-amber-400'
  return 'text-rose-700 dark:text-rose-400'
}

function selectEndpoint(key: string): void {
  selectedEndpointKey.value = key
  activeSection.value = 'endpoint'
  mobileNavOpen.value = false
}

function selectSection(section: ActiveSection): void {
  activeSection.value = section
  mobileNavOpen.value = false
}

function jumpToEndpointString(raw: string): void {
  const [method, ...rest] = raw.trim().split(/\s+/)
  const path = rest.join(' ')
  if (!method || !path) return
  const key = endpointKey(method, path)
  if (allEndpoints.value.some((ep) => ep.key === key)) {
    selectEndpoint(key)
  }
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

async function downloadSpec(): Promise<void> {
  try {
    await pbxApi.downloadOpenApiSpec()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}

async function verifyToken(): Promise<void> {
  verifyError.value = ''
  playground.setVerifiedIdentity(null)
  const raw = playground.token.trim()
  if (!raw) {
    verifyError.value = t('apiDocs.auth.enterToken')
    return
  }
  verifyingToken.value = true
  try {
    const res = await fetch('/api/whoami', {
      method: 'GET',
      headers: {
        Accept: 'application/json',
        Authorization: `Bearer ${raw}`,
      },
      credentials: 'omit',
    })
    if (!res.ok) {
      const errJson = (await res.json().catch(() => null)) as { error?: { message?: string } } | null
      verifyError.value = errJson?.error?.message ?? `HTTP ${res.status}`
      return
    }
    const data = (await res.json()) as WhoamiResponse
    playground.setVerifiedIdentity(data)
    playground.setAuthMode('token')
    toast.success(t('apiDocs.auth.verifiedToast', { name: data.tokenName || data.username }))
  } catch (err) {
    verifyError.value = err instanceof Error ? err.message : t('common.unknownError')
  } finally {
    verifyingToken.value = false
  }
}

function onGlobalKeyDown(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null
  const inInput = target && ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName)
  if (event.key === '/' && !inInput) {
    event.preventDefault()
    searchInputRef.value?.focus()
  }
}

async function loadData(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const [spec, scopes] = await Promise.all([
      pbxApi.getOpenApiSpec(),
      pbxApi.getApiScopeCatalog(),
    ])
    openApiDoc.value = spec as unknown as OpenApiDocument
    scopeCatalog.value = scopes
    if (allEndpoints.value.length > 0 && !selectedEndpointKey.value) {
      selectedEndpointKey.value = allEndpoints.value[0]!.key
    }
    if (playground.authMode === 'token' && playground.token && !playground.verifiedIdentity) {
      void verifyToken()
    }
  } catch (err) {
    loadError.value = err instanceof Error ? err.message : t('common.loadFailed')
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  window.addEventListener('keydown', onGlobalKeyDown)
  void loadData()
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onGlobalKeyDown)
})
</script>

<template>
  <div class="flex min-h-0 flex-1 flex-col bg-canvas">
    <!-- Top Utility Bar -->
    <header class="flex flex-wrap items-center justify-between gap-3 border-b border-line bg-surface px-4 py-2.5 lg:px-6">
      <div class="flex items-center gap-2.5">
        <button
          type="button"
          class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 lg:hidden"
          :aria-label="t('nav.openMenu')"
          @click="mobileNavOpen = !mobileNavOpen"
        >
          <X v-if="mobileNavOpen" class="h-4 w-4" />
          <Menu v-else class="h-4 w-4" />
        </button>
        <h1 class="text-sm font-semibold tracking-tight text-ink">{{ t('apiDocs.title') }}</h1>
        <span class="rounded-full border border-line bg-subtle px-2 py-0.5 font-mono text-[11px] text-ink-muted">
          OpenAPI {{ openApiDoc?.openapi ?? '3.1.0' }}
        </span>
      </div>

      <!-- Auth switcher -->
      <div class="flex flex-wrap items-center gap-2">
        <div class="inline-flex rounded-lg border border-line bg-subtle p-0.5 text-xs">
          <button
            type="button"
            class="rounded-md px-2.5 py-1 font-medium transition-colors"
            :class="playground.authMode === 'session' ? 'bg-surface text-ink' : 'text-ink-muted hover:text-ink'"
            @click="playground.setAuthMode('session'); verifyError = ''"
          >
            {{ t('apiDocs.auth.session') }}
          </button>
          <button
            type="button"
            class="rounded-md px-2.5 py-1 font-medium transition-colors"
            :class="playground.authMode === 'token' ? 'bg-surface text-ink' : 'text-ink-muted hover:text-ink'"
            @click="playground.setAuthMode('token')"
          >
            {{ t('apiDocs.auth.apiToken') }}
          </button>
        </div>

        <form
          v-if="playground.authMode === 'token'"
          class="flex items-center gap-1.5"
          @submit.prevent="verifyToken"
        >
          <input
            :value="playground.token"
            type="password"
            autocomplete="off"
            spellcheck="false"
            class="pbx-input h-8 w-44 py-1 font-mono text-xs sm:w-56"
            placeholder="spbx_..."
            @input="playground.setToken(($event.target as HTMLInputElement).value, false)"
          />
          <button type="submit" class="pbx-btn pbx-btn-secondary h-8 px-2.5 text-xs" :disabled="verifyingToken">
            <ShieldCheck class="h-3.5 w-3.5 shrink-0" />
            <span>{{ t('apiDocs.auth.verify') }}</span>
          </button>
          <span
            v-if="playground.verifiedIdentity"
            class="inline-flex items-center gap-1 rounded-full border border-emerald-200 bg-emerald-50 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300"
          >
            <CheckCircle2 class="h-3 w-3 shrink-0" />
            {{ playground.verifiedIdentity.scopes.length }} {{ t('apiDocs.auth.scopesShort') }}
          </span>
        </form>

        <button type="button" class="pbx-btn pbx-btn-secondary h-8 px-2.5 text-xs" @click="downloadSpec">
          <Download class="h-3.5 w-3.5 shrink-0" />
          <span class="hidden sm:inline">openapi.json</span>
        </button>

        <router-link to="/api-tokens" class="pbx-btn pbx-btn-primary h-8 px-2.5 text-xs">
          <KeyRound class="h-3.5 w-3.5 shrink-0" />
          <span class="hidden sm:inline">{{ t('nav.apiTokens') }}</span>
        </router-link>
      </div>
    </header>

    <div
      v-if="verifyError"
      role="alert"
      class="flex items-center justify-between gap-2 border-b border-rose-200 bg-rose-50 px-4 py-1.5 text-xs text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300 lg:px-6"
    >
      <span>{{ verifyError }}</span>
      <button type="button" class="hover:underline" @click="verifyError = ''">{{ t('common.close') }}</button>
    </div>

    <!-- Main Split Workspace -->
    <div v-if="loading" class="flex flex-1 items-center justify-center p-8 text-sm text-ink-muted">
      {{ t('app.loading') }}
    </div>

    <div v-else-if="loadError" class="flex flex-1 items-center justify-center p-8">
      <div class="pbx-card max-w-md p-6 text-center">
        <p class="text-sm text-rose-600 dark:text-rose-400">{{ loadError }}</p>
        <button type="button" class="pbx-btn pbx-btn-secondary mt-4" @click="loadData">{{ t('common.refresh') }}</button>
      </div>
    </div>

    <div v-else class="relative flex min-h-0 flex-1 overflow-hidden">
      <!-- Navigation Sidebar -->
      <aside
        class="w-72 shrink-0 flex-col border-r border-line bg-surface lg:flex"
        :class="mobileNavOpen ? 'absolute inset-y-0 left-0 z-30 flex shadow-xl' : 'hidden'"
      >
        <div class="border-b border-line p-3">
          <div class="relative">
            <Search class="pointer-events-none absolute top-1/2 left-2.5 h-3.5 w-3.5 -translate-y-1/2 text-ink-subtle" />
            <input
              ref="searchInputRef"
              v-model="searchQuery"
              type="search"
              class="pbx-input h-8 pr-7 pl-8 text-xs"
              :placeholder="t('apiDocs.searchPlaceholder')"
            />
            <kbd class="pointer-events-none absolute top-1/2 right-2 -translate-y-1/2 rounded border border-line bg-subtle px-1 text-[10px] text-ink-subtle">
              /
            </kbd>
          </div>
        </div>

        <nav class="flex-1 space-y-4 overflow-y-auto px-2.5 py-3">
          <div class="space-y-0.5">
            <button
              type="button"
              class="flex w-full items-center gap-2 rounded-md px-2.5 py-1.5 text-left text-xs font-medium transition-colors"
              :class="activeSection === 'quickstart' ? 'bg-subtle text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink'"
              @click="selectSection('quickstart')"
            >
              {{ t('apiDocs.nav.quickStart') }}
            </button>
            <button
              type="button"
              class="flex w-full items-center gap-2 rounded-md px-2.5 py-1.5 text-left text-xs font-medium transition-colors"
              :class="activeSection === 'scopes' ? 'bg-subtle text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink'"
              @click="selectSection('scopes')"
            >
              {{ t('apiDocs.nav.scopes') }}
            </button>
          </div>

          <div v-for="group in filteredGroups" :key="group.name" class="space-y-0.5">
            <div class="px-2.5 pb-1 text-[11px] font-semibold text-ink-subtle">{{ group.name }}</div>
            <button
              v-for="ep in group.endpoints"
              :key="ep.key"
              type="button"
              class="flex w-full items-center gap-2 rounded-md px-2.5 py-1.5 text-left text-xs transition-colors"
              :class="
                activeSection === 'endpoint' && selectedEndpoint?.key === ep.key
                  ? 'bg-subtle font-medium text-ink'
                  : 'text-ink-muted hover:bg-subtle hover:text-ink'
              "
              @click="selectEndpoint(ep.key)"
            >
              <span class="w-11 shrink-0 font-mono text-[10px] font-semibold uppercase" :class="methodTextClass(ep.method)">
                {{ ep.method }}
              </span>
              <span class="min-w-0 flex-1 truncate">{{ ep.summary }}</span>
            </button>
          </div>

          <p v-if="filteredGroups.length === 0" class="px-2.5 py-4 text-center text-xs text-ink-subtle">
            {{ t('common.noResults') }}
          </p>
        </nav>
      </aside>

      <!-- Scrollable Reference Content -->
      <div class="min-w-0 flex-1 overflow-y-auto px-5 py-6 lg:px-10 lg:py-8">
        <!-- Quick Start & Authentication -->
        <article v-if="activeSection === 'quickstart'" class="max-w-[72ch] space-y-6">
          <header class="space-y-2">
            <h2 class="text-2xl font-semibold tracking-tight text-ink">{{ t('apiDocs.quickStart.title') }}</h2>
            <p class="text-sm leading-relaxed text-ink-muted">{{ t('apiDocs.quickStart.intro') }}</p>
          </header>

          <section class="pbx-card space-y-2 p-5">
            <div class="flex items-center justify-between gap-2">
              <h3 class="text-sm font-semibold text-ink">{{ t('apiDocs.quickStart.baseUrl') }}</h3>
              <button type="button" class="pbx-btn pbx-btn-ghost h-7 px-2 text-xs" @click="copyText(baseUrl, 'base')">
                <Check v-if="copiedKey === 'base'" class="h-3.5 w-3.5 text-emerald-600" />
                <Copy v-else class="h-3.5 w-3.5" />
                <span>{{ t('common.copy') }}</span>
              </button>
            </div>
            <code class="block rounded-lg border border-line bg-subtle px-3 py-2 font-mono text-xs text-ink">
              {{ baseUrl }}
            </code>
          </section>

          <section class="space-y-2.5">
            <h3 class="text-base font-semibold text-ink">{{ t('apiDocs.quickStart.authTitle') }}</h3>
            <p class="text-sm leading-relaxed text-ink-muted">{{ t('apiDocs.quickStart.authBody') }}</p>
            <div class="overflow-hidden rounded-xl border border-line bg-zinc-950 text-zinc-100">
              <div class="flex items-center justify-between border-b border-zinc-800 px-3.5 py-2">
                <span class="font-mono text-[11px] text-zinc-400">cURL</span>
                <button type="button" class="inline-flex items-center gap-1 rounded px-2 py-0.5 text-xs text-zinc-300 hover:bg-zinc-800" @click="copyText(quickStartCurl, 'qs')">
                  <Check v-if="copiedKey === 'qs'" class="h-3.5 w-3.5 text-emerald-400" />
                  <Copy v-else class="h-3.5 w-3.5" />
                  <span>{{ t('common.copy') }}</span>
                </button>
              </div>
              <pre class="overflow-x-auto p-3.5 font-mono text-xs leading-6"><code>{{ quickStartCurl }}</code></pre>
            </div>
          </section>

          <section class="space-y-2.5">
            <h3 class="text-base font-semibold text-ink">{{ t('apiDocs.quickStart.errorsTitle') }}</h3>
            <p class="text-sm leading-relaxed text-ink-muted">{{ t('apiDocs.quickStart.errorsBody') }}</p>
            <pre class="overflow-x-auto rounded-xl border border-line bg-zinc-950 p-3.5 font-mono text-xs leading-5 text-zinc-100"><code>{{ errorExampleJson }}</code></pre>
            <div class="pbx-card overflow-hidden">
              <table class="pbx-table text-xs">
                <thead>
                  <tr>
                    <th>HTTP</th>
                    <th>{{ t('apiDocs.quickStart.meaning') }}</th>
                  </tr>
                </thead>
                <tbody>
                  <tr><td class="font-mono">200 / 201</td><td>{{ t('apiDocs.quickStart.status200') }}</td></tr>
                  <tr><td class="font-mono">400</td><td>{{ t('apiDocs.quickStart.status400') }}</td></tr>
                  <tr><td class="font-mono">401</td><td>{{ t('apiDocs.quickStart.status401') }}</td></tr>
                  <tr><td class="font-mono">403</td><td>{{ t('apiDocs.quickStart.status403') }}</td></tr>
                  <tr><td class="font-mono">409</td><td>{{ t('apiDocs.quickStart.status409') }}</td></tr>
                  <tr><td class="font-mono">429</td><td>{{ t('apiDocs.quickStart.status429') }}</td></tr>
                </tbody>
              </table>
            </div>
          </section>
        </article>

        <!-- Scopes Reference -->
        <article v-else-if="activeSection === 'scopes'" class="max-w-4xl space-y-6">
          <header class="space-y-1.5">
            <h2 class="text-2xl font-semibold tracking-tight text-ink">{{ t('apiDocs.scopes.title') }}</h2>
            <p class="text-sm text-ink-muted">{{ t('apiDocs.scopes.subtitle') }}</p>
          </header>

          <div class="pbx-card overflow-x-auto">
            <table class="pbx-table min-w-[680px] text-xs">
              <thead>
                <tr>
                  <th>Scope</th>
                  <th>{{ t('apiDocs.scopes.level') }}</th>
                  <th>{{ t('common.description') }}</th>
                  <th>{{ t('apiDocs.scopes.endpoints') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="scope in scopeCatalog.scopes" :key="scope.id">
                  <td class="whitespace-nowrap">
                    <code class="rounded bg-subtle px-1.5 py-0.5 font-mono text-[11px] font-medium text-ink">{{ scope.id }}</code>
                  </td>
                  <td class="whitespace-nowrap">
                    <span
                      class="rounded-full border px-2 py-0.5 text-[10px] font-medium"
                      :class="
                        scope.riskLevel === 'sensitive'
                          ? 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/15 dark:text-amber-300'
                          : scope.riskLevel === 'write'
                            ? 'border-sky-200 bg-sky-50 text-sky-700 dark:border-sky-500/30 dark:bg-sky-500/15 dark:text-sky-300'
                            : 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                      "
                    >
                      {{ scope.riskLevel }}
                    </span>
                  </td>
                  <td class="max-w-xs text-ink-muted">
                    {{ locale === 'de' ? scope.descriptionDe : scope.descriptionEn }}
                  </td>
                  <td>
                    <div class="flex flex-wrap gap-1">
                      <button
                        v-for="rawEp in scope.endpoints"
                        :key="rawEp"
                        type="button"
                        class="rounded border border-line bg-surface px-1.5 py-0.5 font-mono text-[10px] text-ink-muted transition-colors hover:border-emerald-500 hover:text-emerald-700 dark:hover:text-emerald-400"
                        @click="jumpToEndpointString(rawEp)"
                      >
                        {{ rawEp }}
                      </button>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </article>

        <!-- Endpoint Detail Two-Column View -->
        <div
          v-else-if="selectedEndpoint && openApiDoc"
          class="grid grid-cols-1 gap-8 xl:grid-cols-[minmax(0,1fr)_440px]"
        >
          <article class="min-w-0 space-y-6">
            <header class="space-y-3 border-b border-line pb-5">
              <h2 class="text-2xl font-semibold tracking-tight text-ink">{{ selectedEndpoint.summary }}</h2>

              <div class="flex flex-wrap items-center gap-2">
                <span
                  class="rounded-md border px-2 py-0.5 font-mono text-xs font-semibold uppercase"
                  :class="methodBadgeClass(selectedEndpoint.method)"
                >
                  {{ selectedEndpoint.method }}
                </span>
                <code class="min-w-0 rounded-md border border-line bg-subtle px-2.5 py-0.5 font-mono text-xs text-ink">
                  {{ selectedEndpoint.path }}
                </code>
                <span
                  v-if="selectedEndpoint.isPublic"
                  class="rounded-full border border-line bg-subtle px-2 py-0.5 text-[11px] font-medium text-ink-muted"
                >
                  {{ t('apiDocs.endpoint.public') }}
                </span>
                <span
                  v-else-if="selectedEndpoint.requiredScope"
                  class="inline-flex items-center gap-1 rounded-full border border-line bg-surface px-2 py-0.5 font-mono text-[11px] text-ink-muted"
                >
                  <Lock class="h-3 w-3 shrink-0 text-ink-subtle" />
                  {{ selectedEndpoint.requiredScope }}
                </span>
                <span
                  v-if="verifiedHasScope === true"
                  class="inline-flex items-center gap-1 rounded-full border border-emerald-200 bg-emerald-50 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300"
                >
                  <CheckCircle2 class="h-3 w-3 shrink-0" />
                  {{ t('apiDocs.endpoint.tokenAllowed') }}
                </span>
                <span
                  v-else-if="verifiedHasScope === false"
                  class="inline-flex items-center gap-1 rounded-full border border-rose-200 bg-rose-50 px-2 py-0.5 text-[11px] font-medium text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/15 dark:text-rose-300"
                >
                  <XCircle class="h-3 w-3 shrink-0" />
                  {{ t('apiDocs.endpoint.tokenMissingScope') }}
                </span>
              </div>

              <p v-if="selectedEndpoint.description" class="max-w-[70ch] text-sm leading-relaxed text-ink-muted">
                {{ selectedEndpoint.description }}
              </p>
            </header>

            <!-- Parameters -->
            <section v-if="selectedEndpoint.parameters.length > 0" class="space-y-2.5">
              <h3 class="text-sm font-semibold text-ink">{{ t('apiDocs.endpoint.parameters') }}</h3>
              <div class="pbx-card overflow-x-auto">
                <table class="pbx-table text-xs">
                  <thead>
                    <tr>
                      <th>{{ t('common.name') }}</th>
                      <th>{{ t('apiDocs.endpoint.in') }}</th>
                      <th>{{ t('apiDocs.endpoint.type') }}</th>
                      <th>{{ t('common.description') }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="param in selectedEndpoint.parameters" :key="`${param.in}-${param.name}`">
                      <td class="whitespace-nowrap">
                        <code class="font-mono font-semibold text-ink">{{ param.name }}</code>
                        <span v-if="param.required" class="ml-1.5 text-[10px] font-medium text-rose-600 dark:text-rose-400">required</span>
                      </td>
                      <td class="font-mono text-ink-subtle">{{ param.in }}</td>
                      <td class="font-mono text-ink-subtle">{{ param.schema?.type ?? 'string' }}</td>
                      <td class="text-ink-muted">{{ param.description ?? '—' }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </section>

            <!-- Request Body Schema -->
            <section v-if="selectedEndpoint.requestSchema" class="space-y-2.5">
              <div class="flex items-center justify-between gap-2">
                <h3 class="text-sm font-semibold text-ink">{{ t('apiDocs.endpoint.requestBody') }}</h3>
                <code class="font-mono text-[11px] text-ink-subtle">{{ selectedEndpoint.requestContentType }}</code>
              </div>
              <ApiSchemaTable :doc="openApiDoc" :schema="selectedEndpoint.requestSchema" />
            </section>

            <!-- Responses -->
            <section class="space-y-3">
              <h3 class="text-sm font-semibold text-ink">{{ t('apiDocs.endpoint.responses') }}</h3>
              <div
                v-for="resp in selectedEndpoint.responses"
                :key="resp.status"
                class="space-y-2"
              >
                <div class="flex flex-wrap items-center gap-2">
                  <span
                    class="rounded border px-1.5 py-0.5 font-mono text-xs font-semibold tabular-nums"
                    :class="
                      resp.status.startsWith('2')
                        ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-500/30 dark:bg-emerald-500/15 dark:text-emerald-300'
                        : 'border-line bg-subtle text-ink-muted'
                    "
                  >
                    {{ resp.status }}
                  </span>
                  <span class="text-xs text-ink-muted">{{ resp.description }}</span>
                  <code v-if="resp.contentType" class="ml-auto font-mono text-[11px] text-ink-subtle">{{ resp.contentType }}</code>
                </div>
                <ApiSchemaTable
                  v-if="resp.schema && resp.contentType === 'application/json'"
                  :doc="openApiDoc"
                  :schema="resp.schema"
                />
              </div>
            </section>
          </article>

          <div class="xl:sticky xl:top-6 xl:self-start">
            <ApiPlaygroundPanel
              :doc="openApiDoc"
              :endpoint="selectedEndpoint"
              :base-url="baseUrl"
            />
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
