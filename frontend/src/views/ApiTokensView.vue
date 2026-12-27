<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  AlertTriangle,
  BookOpen,
  Check,
  Copy,
  KeyRound,
  Pencil,
  Plus,
  ShieldAlert,
  Sparkles,
  Trash2,
} from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useApiPlaygroundStore } from '@/stores/apiPlayground'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type {
  ApiScopeCatalog,
  ApiScopeDefinition,
  ApiTokenItem,
  ApiTokenPreset,
} from '@/types/pbx'

type ExpiryPreset = '7d' | '30d' | '90d' | '365d' | 'custom' | 'never'

const { t, locale } = useI18n()
const router = useRouter()
const playground = useApiPlaygroundStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const loading = ref(true)
const saving = ref(false)
const tokens = ref<ApiTokenItem[]>([])
const catalog = ref<ApiScopeCatalog>({ scopes: [], presets: [] })
const newlyCreatedToken = ref<{ raw: string; item: ApiTokenItem } | null>(null)
const copiedKey = ref('')

const drawerOpen = ref(false)
const editingToken = ref<ApiTokenItem | null>(null)

const form = reactive({
  name: '',
  scopes: [] as string[],
  expiryPreset: '90d' as ExpiryPreset,
  customExpiryLocal: '',
})

const baseApiUrl = computed(() => `${window.location.origin}/api`)

const activeCount = computed(() => tokens.value.filter((item) => !item.expired).length)
const expiredCount = computed(() => tokens.value.filter((item) => item.expired).length)
const expiringSoonCount = computed(() => {
  const now = Date.now()
  const sevenDays = 7 * 24 * 60 * 60 * 1000
  return tokens.value.filter((item) => {
    if (item.expired || !item.expiresAt) return false
    const exp = Date.parse(item.expiresAt)
    return !Number.isNaN(exp) && exp > now && exp - now <= sevenDays
  }).length
})

const scopeGroups = computed(() => {
  const grouped = new Map<string, ApiScopeDefinition[]>()
  for (const scope of catalog.value.scopes) {
    const bucket = grouped.get(scope.group) ?? []
    bucket.push(scope)
    grouped.set(scope.group, bucket)
  }
  return Array.from(grouped.entries()).map(([group, scopes]) => ({ group, scopes }))
})

const quickCurlSnippet = computed(() => {
  const raw = newlyCreatedToken.value?.raw ?? '<YOUR_API_TOKEN>'
  return `curl -H 'Authorization: Bearer ${raw}' '${window.location.origin}/api/whoami'`
})

function scopeLabel(scope: ApiScopeDefinition): string {
  return locale.value === 'de' ? scope.labelDe : scope.labelEn
}

function scopeDescription(scope: ApiScopeDefinition): string {
  return locale.value === 'de' ? scope.descriptionDe : scope.descriptionEn
}

function presetLabel(preset: ApiTokenPreset): string {
  return locale.value === 'de' ? preset.labelDe : preset.labelEn
}

function groupLabel(group: string): string {
  const key = `apiTokens.groups.${group}`
  const translated = t(key)
  return translated === key ? group : translated
}

function formatDate(iso?: string | null): string {
  if (!iso) return '—'
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return iso
  return new Intl.DateTimeFormat(locale.value === 'de' ? 'de-DE' : 'en-US', {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(parsed)
}

function expiryCountdown(iso?: string | null): string {
  if (!iso) return t('apiTokens.neverExpires')
  const diffMs = Date.parse(iso) - Date.now()
  if (Number.isNaN(diffMs)) return iso
  if (diffMs <= 0) return t('apiTokens.expired')
  const hours = Math.floor(diffMs / 3_600_000)
  if (hours < 24) return t('apiTokens.expiresInHours', { count: Math.max(1, hours) })
  const days = Math.ceil(diffMs / 86_400_000)
  return t('apiTokens.expiresInDays', { count: days })
}

function isExpiringSoon(item: ApiTokenItem): boolean {
  if (item.expired || !item.expiresAt) return false
  const diffMs = Date.parse(item.expiresAt) - Date.now()
  return !Number.isNaN(diffMs) && diffMs > 0 && diffMs <= 7 * 24 * 60 * 60 * 1000
}

function toLocalDateTimeInput(iso?: string | null): string {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function isGroupFullySelected(scopes: ApiScopeDefinition[]): boolean {
  return scopes.length > 0 && scopes.every((s) => form.scopes.includes(s.id))
}

function toggleGroup(scopes: ApiScopeDefinition[]): void {
  const ids = scopes.map((s) => s.id)
  if (isGroupFullySelected(scopes)) {
    form.scopes = form.scopes.filter((id) => !ids.includes(id))
  } else {
    const merged = new Set([...form.scopes, ...ids])
    form.scopes = Array.from(merged)
  }
}

function toggleScope(id: string): void {
  if (form.scopes.includes(id)) {
    form.scopes = form.scopes.filter((item) => item !== id)
  } else {
    form.scopes = [...form.scopes, id]
  }
}

function applyPreset(preset: ApiTokenPreset): void {
  form.scopes = [...preset.scopes]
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

function openCreate(): void {
  editingToken.value = null
  form.name = ''
  form.scopes = [...(catalog.value.presets[0]?.scopes ?? [])]
  form.expiryPreset = '90d'
  form.customExpiryLocal = ''
  drawerOpen.value = true
}

function openEdit(item: ApiTokenItem): void {
  editingToken.value = item
  form.name = item.name
  form.scopes = [...item.scopes]
  if (item.expiresAt) {
    form.expiryPreset = 'custom'
    form.customExpiryLocal = toLocalDateTimeInput(item.expiresAt)
  } else {
    form.expiryPreset = 'never'
    form.customExpiryLocal = ''
  }
  drawerOpen.value = true
}

function resolveExpiryPayload(): { expiresAt?: string; expiresInDays?: number; clearExpiry?: boolean } | null {
  if (form.expiryPreset === 'never') {
    return { clearExpiry: true }
  }
  if (form.expiryPreset === 'custom') {
    if (!form.customExpiryLocal) {
      toast.warning(t('apiTokens.customExpiryRequired'))
      return null
    }
    const parsed = new Date(form.customExpiryLocal)
    if (Number.isNaN(parsed.getTime()) || parsed.getTime() <= Date.now()) {
      toast.warning(t('apiTokens.expiryMustBeFuture'))
      return null
    }
    return { expiresAt: parsed.toISOString() }
  }
  const dayMap: Record<'7d' | '30d' | '90d' | '365d', number> = {
    '7d': 7,
    '30d': 30,
    '90d': 90,
    '365d': 365,
  }
  const days = dayMap[form.expiryPreset]
  if (editingToken.value) {
    return { expiresAt: new Date(Date.now() + days * 86_400_000).toISOString() }
  }
  return { expiresInDays: days }
}

async function submitForm(): Promise<void> {
  const name = form.name.trim()
  if (!name) {
    toast.warning(t('apiTokens.nameRequired'))
    return
  }
  if (form.scopes.length === 0) {
    toast.warning(t('apiTokens.scopesRequired'))
    return
  }
  const expiry = resolveExpiryPayload()
  if (!expiry) return

  saving.value = true
  try {
    if (editingToken.value) {
      const updated = await pbxApi.updateApiToken(editingToken.value.id, {
        name,
        scopes: form.scopes,
        expiresAt: expiry.expiresAt ?? null,
        clearExpiry: Boolean(expiry.clearExpiry),
      })
      tokens.value = tokens.value.map((item) => (item.id === updated.id ? updated : item))
      toast.success(t('common.saveSuccess'))
      drawerOpen.value = false
    } else {
      const created = await pbxApi.createApiToken({
        name,
        scopes: form.scopes,
        expiresAt: expiry.expiresAt ?? null,
        expiresInDays: expiry.expiresInDays ?? null,
      })
      newlyCreatedToken.value = { raw: created.token, item: created.item }
      tokens.value = [created.item, ...tokens.value]
      toast.success(t('apiTokens.createdSuccess'))
      drawerOpen.value = false
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function removeToken(item: ApiTokenItem): Promise<void> {
  const ok = await confirm({
    title: t('apiTokens.revokeTitle'),
    message: t('apiTokens.revokeMessage', { name: item.name }),
    confirmLabel: t('apiTokens.revokeBtn'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteApiToken(item.id)
    tokens.value = tokens.value.filter((tItem) => tItem.id !== item.id)
    if (newlyCreatedToken.value?.item.id === item.id) {
      newlyCreatedToken.value = null
    }
    toast.success(t('apiTokens.revokedSuccess'))
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

function testInApiDocs(rawToken: string): void {
  playground.setToken(rawToken, true)
  void router.push({ name: 'api-docs' })
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    const [scopeData, tokenData] = await Promise.all([
      pbxApi.getApiScopeCatalog(),
      pbxApi.listApiTokens(),
    ])
    catalog.value = scopeData
    tokens.value = tokenData
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadAll()
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-start justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('apiTokens.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('apiTokens.subtitle') }}</p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <router-link to="/api-docs" class="pbx-btn pbx-btn-secondary">
          <BookOpen class="h-4 w-4 shrink-0" />
          <span>{{ t('apiTokens.openDocs') }}</span>
        </router-link>
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4 shrink-0" />
          <span>{{ t('apiTokens.newToken') }}</span>
        </button>
      </div>
    </header>

    <!-- One-time token reveal banner -->
    <section
      v-if="newlyCreatedToken"
      role="status"
      class="pbx-card space-y-3 border-emerald-300 bg-emerald-50/70 p-5 dark:border-emerald-500/40 dark:bg-emerald-500/10"
    >
      <div class="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 class="text-sm font-semibold text-emerald-950 dark:text-emerald-200">
            {{ t('apiTokens.revealTitle', { name: newlyCreatedToken.item.name }) }}
          </h2>
          <p class="mt-0.5 text-xs text-emerald-900/90 dark:text-emerald-300">
            {{ t('apiTokens.revealHint') }}
          </p>
        </div>
        <button
          type="button"
          class="pbx-btn pbx-btn-ghost h-8 px-2.5 text-xs text-emerald-900 dark:text-emerald-200"
          @click="newlyCreatedToken = null"
        >
          {{ t('common.close') }}
        </button>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <code class="min-w-0 flex-1 overflow-x-auto rounded-lg border border-emerald-300 bg-surface px-3 py-2 font-mono text-xs text-ink dark:border-emerald-500/40">
          {{ newlyCreatedToken.raw }}
        </code>
        <button
          type="button"
          class="pbx-btn pbx-btn-secondary h-9 text-xs"
          @click="copyText(newlyCreatedToken.raw, 'token')"
        >
          <Check v-if="copiedKey === 'token'" class="h-3.5 w-3.5 shrink-0 text-emerald-600" />
          <Copy v-else class="h-3.5 w-3.5 shrink-0" />
          <span>{{ t('apiTokens.copyToken') }}</span>
        </button>
        <button
          type="button"
          class="pbx-btn pbx-btn-secondary h-9 text-xs"
          @click="copyText(quickCurlSnippet, 'curl')"
        >
          <Check v-if="copiedKey === 'curl'" class="h-3.5 w-3.5 shrink-0 text-emerald-600" />
          <Copy v-else class="h-3.5 w-3.5 shrink-0" />
          <span>{{ t('apiTokens.copyCurl') }}</span>
        </button>
        <button
          type="button"
          class="pbx-btn pbx-btn-primary h-9 text-xs"
          @click="testInApiDocs(newlyCreatedToken.raw)"
        >
          <Sparkles class="h-3.5 w-3.5 shrink-0" />
          <span>{{ t('apiTokens.testInDocs') }}</span>
        </button>
      </div>
    </section>

    <!-- Summary strip -->
    <div class="pbx-card grid grid-cols-1 divide-y divide-line sm:grid-cols-2 sm:divide-x sm:divide-y-0 lg:grid-cols-4">
      <div class="px-5 py-4">
        <p class="text-xs text-ink-muted">{{ t('apiTokens.stats.active') }}</p>
        <p class="mt-1 text-xl font-semibold text-ink tabular-nums">{{ activeCount }}</p>
      </div>
      <div class="px-5 py-4">
        <p class="text-xs text-ink-muted">{{ t('apiTokens.stats.expiringSoon') }}</p>
        <p class="mt-1 text-xl font-semibold tabular-nums" :class="expiringSoonCount > 0 ? 'text-amber-600 dark:text-amber-400' : 'text-ink'">
          {{ expiringSoonCount }}
        </p>
      </div>
      <div class="px-5 py-4">
        <p class="text-xs text-ink-muted">{{ t('apiTokens.stats.expired') }}</p>
        <p class="mt-1 text-xl font-semibold tabular-nums" :class="expiredCount > 0 ? 'text-rose-600 dark:text-rose-400' : 'text-ink'">
          {{ expiredCount }}
        </p>
      </div>
      <div class="px-5 py-4">
        <p class="text-xs text-ink-muted">{{ t('apiTokens.stats.baseUrl') }}</p>
        <div class="mt-1 flex items-center gap-1.5">
          <code class="min-w-0 flex-1 truncate font-mono text-xs text-ink">{{ baseApiUrl }}</code>
          <button
            type="button"
            class="pbx-btn pbx-btn-ghost h-7 w-7 shrink-0 p-0"
            :title="t('common.copy')"
            :aria-label="t('common.copy')"
            @click="copyText(baseApiUrl, 'baseUrl')"
          >
            <Check v-if="copiedKey === 'baseUrl'" class="h-3.5 w-3.5 text-emerald-600" />
            <Copy v-else class="h-3.5 w-3.5" />
          </button>
        </div>
      </div>
    </div>

    <!-- Token table -->
    <div v-if="loading" class="pbx-card space-y-3 p-6">
      <div v-for="i in 3" :key="i" class="h-10 animate-pulse rounded-md bg-subtle" />
    </div>

    <div v-else-if="tokens.length === 0" class="pbx-card p-8">
      <EmptyState
        :icon="KeyRound"
        :title="t('apiTokens.emptyTitle')"
        :description="t('apiTokens.emptyDescription')"
      >
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4 shrink-0" />
          <span>{{ t('apiTokens.newToken') }}</span>
        </button>
      </EmptyState>
    </div>

    <div v-else class="pbx-card overflow-x-auto">
      <table class="pbx-table min-w-[760px]">
        <thead>
          <tr>
            <th>{{ t('apiTokens.columns.name') }}</th>
            <th>{{ t('common.status') }}</th>
            <th>{{ t('apiTokens.columns.scopes') }}</th>
            <th>{{ t('apiTokens.columns.expires') }}</th>
            <th>{{ t('apiTokens.columns.lastUsed') }}</th>
            <th class="text-right">{{ t('common.actions') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in tokens" :key="item.id">
            <td>
              <div class="font-medium text-ink">{{ item.name }}</div>
              <code class="font-mono text-xs text-ink-subtle">{{ item.prefix }}…</code>
            </td>
            <td>
              <StatusBadge
                :label="
                  item.expired
                    ? t('apiTokens.expired')
                    : isExpiringSoon(item)
                      ? t('apiTokens.expiringSoon')
                      : t('common.active')
                "
                :tone="item.expired ? 'rose' : isExpiringSoon(item) ? 'amber' : 'emerald'"
                dot
              />
            </td>
            <td>
              <div class="flex max-w-[280px] flex-wrap items-center gap-1" :title="item.scopes.join(', ')">
                <span
                  v-for="scopeId in item.scopes.slice(0, 3)"
                  :key="scopeId"
                  class="rounded border border-line bg-subtle px-1.5 py-0.5 font-mono text-[11px] text-ink-muted"
                >
                  {{ scopeId }}
                </span>
                <span
                  v-if="item.scopes.length > 3"
                  class="rounded bg-subtle px-1.5 py-0.5 text-[11px] font-medium text-ink-muted tabular-nums"
                >
                  +{{ item.scopes.length - 3 }}
                </span>
              </div>
            </td>
            <td class="tabular-nums">
              <div class="text-xs text-ink">{{ expiryCountdown(item.expiresAt) }}</div>
              <div v-if="item.expiresAt" class="text-[11px] text-ink-subtle">{{ formatDate(item.expiresAt) }}</div>
            </td>
            <td class="tabular-nums">
              <template v-if="item.lastUsedAt">
                <div class="text-xs text-ink">{{ formatDate(item.lastUsedAt) }}</div>
                <div v-if="item.lastUsedIp" class="font-mono text-[11px] text-ink-subtle">{{ item.lastUsedIp }}</div>
              </template>
              <span v-else class="text-xs text-ink-subtle">{{ t('apiTokens.neverUsed') }}</span>
            </td>
            <td class="text-right">
              <div class="inline-flex items-center gap-1">
                <button
                  type="button"
                  class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
                  :title="t('common.edit')"
                  :aria-label="t('common.edit')"
                  @click="openEdit(item)"
                >
                  <Pencil class="h-3.5 w-3.5 shrink-0" />
                </button>
                <button
                  type="button"
                  class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 text-rose-600 dark:text-rose-400"
                  :title="t('apiTokens.revokeBtn')"
                  :aria-label="t('apiTokens.revokeBtn')"
                  @click="removeToken(item)"
                >
                  <Trash2 class="h-3.5 w-3.5 shrink-0" />
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- Create / Edit Drawer -->
    <SlideOver
      :open="drawerOpen"
      :title="editingToken ? t('apiTokens.editTitle') : t('apiTokens.createTitle')"
      width-class="max-w-2xl"
      @close="drawerOpen = false"
    >
      <form id="api-token-form" class="space-y-6" @submit.prevent="submitForm">
        <div>
          <label for="token-name" class="pbx-label">{{ t('apiTokens.form.nameLabel') }}</label>
          <input
            id="token-name"
            v-model="form.name"
            type="text"
            class="pbx-input"
            maxlength="100"
            required
            :placeholder="t('apiTokens.form.namePlaceholder')"
          />
          <p class="pbx-hint">{{ t('apiTokens.form.nameHint') }}</p>
        </div>

        <div class="space-y-3">
          <label class="pbx-label mb-0">{{ t('apiTokens.form.expiryLabel') }}</label>
          <div class="flex flex-wrap gap-1.5">
            <button
              v-for="preset in (['7d', '30d', '90d', '365d', 'custom', 'never'] as ExpiryPreset[])"
              :key="preset"
              type="button"
              class="rounded-md border px-3 py-1.5 text-xs font-medium transition-colors"
              :class="
                form.expiryPreset === preset
                  ? 'border-emerald-600 bg-emerald-50 text-emerald-800 dark:border-emerald-500 dark:bg-emerald-500/15 dark:text-emerald-300'
                  : 'border-line bg-surface text-ink-muted hover:bg-subtle hover:text-ink'
              "
              @click="form.expiryPreset = preset"
            >
              {{ t(`apiTokens.expiryPresets.${preset}`) }}
            </button>
          </div>

          <div v-if="form.expiryPreset === 'custom'" class="max-w-xs">
            <label for="token-custom-expiry" class="pbx-label text-xs">{{ t('apiTokens.form.customExpiryLabel') }}</label>
            <input
              id="token-custom-expiry"
              v-model="form.customExpiryLocal"
              type="datetime-local"
              class="pbx-input font-mono text-xs tabular-nums"
              required
            />
          </div>

          <p
            v-if="form.expiryPreset === 'never'"
            class="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
          >
            <AlertTriangle class="mt-0.5 h-3.5 w-3.5 shrink-0" />
            <span>{{ t('apiTokens.form.neverWarning') }}</span>
          </p>
        </div>

        <div class="space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <label class="pbx-label mb-0">{{ t('apiTokens.form.scopesLabel') }}</label>
            <span class="text-xs text-ink-subtle tabular-nums">
              {{ t('apiTokens.form.selectedCount', { count: form.scopes.length }) }}
            </span>
          </div>

          <div class="flex flex-wrap gap-1.5">
            <button
              v-for="preset in catalog.presets"
              :key="preset.id"
              type="button"
              class="rounded-md border border-line bg-subtle px-2.5 py-1 text-xs font-medium text-ink-muted transition-colors hover:border-line-strong hover:text-ink"
              @click="applyPreset(preset)"
            >
              {{ presetLabel(preset) }}
            </button>
            <button
              type="button"
              class="rounded-md px-2.5 py-1 text-xs text-ink-subtle transition-colors hover:bg-subtle hover:text-ink"
              @click="form.scopes = []"
            >
              {{ t('apiTokens.form.clearAll') }}
            </button>
          </div>

          <div class="space-y-3">
            <div
              v-for="bucket in scopeGroups"
              :key="bucket.group"
              class="rounded-lg border border-line bg-canvas p-3.5"
            >
              <div class="mb-2.5 flex items-center justify-between gap-2">
                <h3 class="text-xs font-semibold text-ink">{{ groupLabel(bucket.group) }}</h3>
                <button
                  type="button"
                  class="text-xs font-medium text-emerald-700 hover:underline dark:text-emerald-400"
                  @click="toggleGroup(bucket.scopes)"
                >
                  {{ isGroupFullySelected(bucket.scopes) ? t('apiTokens.form.deselectGroup') : t('apiTokens.form.selectGroup') }}
                </button>
              </div>
              <div class="space-y-2">
                <label
                  v-for="scope in bucket.scopes"
                  :key="scope.id"
                  class="flex cursor-pointer items-start gap-2.5 rounded-md border border-line bg-surface p-2.5 transition-colors hover:border-line-strong"
                >
                  <input
                    type="checkbox"
                    class="mt-0.5 h-4 w-4 accent-emerald-600"
                    :checked="form.scopes.includes(scope.id)"
                    @change="toggleScope(scope.id)"
                  />
                  <span class="min-w-0 flex-1">
                    <span class="flex flex-wrap items-center gap-2">
                      <span class="text-xs font-medium text-ink">{{ scopeLabel(scope) }}</span>
                      <code class="rounded bg-subtle px-1.5 py-0.5 font-mono text-[11px] text-ink-muted">{{ scope.id }}</code>
                      <span
                        v-if="scope.riskLevel === 'sensitive'"
                        class="inline-flex items-center gap-1 rounded-full border border-amber-200 bg-amber-50 px-1.5 py-0.5 text-[10px] font-medium text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/15 dark:text-amber-300"
                      >
                        <ShieldAlert class="h-3 w-3 shrink-0" />
                        {{ t('apiTokens.sensitive') }}
                      </span>
                    </span>
                    <span class="mt-0.5 block text-xs text-ink-subtle">{{ scopeDescription(scope) }}</span>
                  </span>
                </label>
              </div>
            </div>
          </div>
        </div>
      </form>

      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="drawerOpen = false">
            {{ t('common.cancel') }}
          </button>
          <button type="submit" form="api-token-form" class="pbx-btn pbx-btn-primary" :disabled="saving">
            {{ editingToken ? t('common.save') : t('apiTokens.createBtn') }}
          </button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
