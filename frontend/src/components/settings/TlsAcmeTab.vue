<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  ExternalLink,
  Plus,
  RefreshCw,
  Save,
  ShieldAlert,
  ShieldCheck,
  Terminal,
  Trash2,
} from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useToastStore } from '@/stores/toast'
import StatusBadge, { type BadgeTone } from '@/components/common/StatusBadge.vue'
import type { AcmeOverview, AcmeProvider } from '@/types/pbx'

interface CustomEnvRow {
  key: string
  value: string
  saved?: boolean
}

const props = defineProps<{
  defaultDomain?: string
}>()

const { t, locale } = useI18n()
const toast = useToastStore()

const providers = ref<AcmeProvider[]>([])
const overview = ref<AcmeOverview | null>(null)
const loading = ref(false)
const saving = ref(false)
const triggering = ref(false)
const reloading = ref(false)

const form = reactive({
  enabled: false,
  domain: '',
  extraDomainsText: '',
  email: '',
  provider: 'netcup',
  dnsHook: 'dns_netcup',
  staging: false,
  dnsSleepSeconds: 300,
  caServer: 'letsencrypt',
  autoRenew: true,
})

const credentialInputs = reactive<Record<string, string>>({})
const clearCredentialKeys = ref<Set<string>>(new Set())
const customEnvRows = ref<CustomEnvRow[]>([])
let pollTimer: ReturnType<typeof setInterval> | null = null

const isDe = computed(() => locale.value === 'de')

const activeProvider = computed<AcmeProvider | null>(() =>
  providers.value.find((p) => p.id === form.provider) ?? providers.value[0] ?? null,
)

const configuredSet = computed(() => new Set(overview.value?.config.configuredCredentialKeys ?? []))

const certBadge = computed<{ label: string; tone: BadgeTone }>(() => {
  const c = overview.value?.certificate
  if (!c || !c.present) return { label: t('settings.tls.cert.missing'), tone: 'zinc' }
  if (c.daysRemaining < 0) return { label: t('settings.tls.cert.expired'), tone: 'rose' }
  if (c.selfSigned) return { label: t('settings.tls.cert.selfSigned'), tone: 'amber' }
  if (c.isStagingIssuer) return { label: t('settings.tls.cert.staging'), tone: 'amber' }
  if (c.daysRemaining < 14) return { label: t('settings.tls.cert.expiringSoon'), tone: 'amber' }
  return { label: t('settings.tls.cert.valid'), tone: 'emerald' }
})

const workerBadge = computed<{ label: string; tone: BadgeTone; pulse: boolean }>(() => {
  const w = overview.value?.worker
  if (!w || !w.online) return { label: t('settings.tls.worker.offline'), tone: 'zinc', pulse: false }
  if (w.state === 'running' || w.busy) return { label: t('settings.tls.worker.running'), tone: 'amber', pulse: true }
  if (w.state === 'error') return { label: t('settings.tls.worker.error'), tone: 'rose', pulse: false }
  if (w.state === 'success') return { label: t('settings.tls.worker.success'), tone: 'emerald', pulse: false }
  return { label: t('settings.tls.worker.idle'), tone: 'emerald', pulse: false }
})

function formatDate(iso?: string | null): string {
  if (!iso) return '—'
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return iso
  return new Intl.DateTimeFormat(isDe.value ? 'de-DE' : 'en-US', {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(parsed)
}

function syncPolling(): void {
  const running = Boolean(overview.value?.worker.busy || overview.value?.worker.state === 'running')
  if (running && !pollTimer) {
    pollTimer = setInterval(() => {
      void loadStatus(true)
    }, 3000)
  } else if (!running && pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function applyOverviewToForm(data: AcmeOverview, hydrateForm: boolean): void {
  overview.value = data
  if (hydrateForm) {
    const c = data.config
    form.enabled = c.enabled
    form.domain = c.domain || props.defaultDomain || ''
    form.extraDomainsText = c.extraDomains.join(', ')
    form.email = c.email
    form.provider = c.provider || 'netcup'
    form.dnsHook = c.dnsHook || 'dns_netcup'
    form.staging = c.staging
    form.dnsSleepSeconds = c.dnsSleepSeconds
    form.caServer = c.caServer || 'letsencrypt'
    form.autoRenew = c.autoRenew
    clearCredentialKeys.value = new Set()
    Object.keys(credentialInputs).forEach((k) => delete credentialInputs[k])

    // Populate saved env keys when using third-party custom provider.
    const presetKeys = new Set(activeProvider.value?.fields.map((f) => f.key) ?? [])
    if (form.provider === 'custom') {
      customEnvRows.value = c.configuredCredentialKeys.map((key) => ({ key, value: '', saved: true }))
    } else {
      customEnvRows.value = c.configuredCredentialKeys
        .filter((k) => !presetKeys.has(k))
        .map((key) => ({ key, value: '', saved: true }))
    }
  }
  syncPolling()
}

function onProviderChange(): void {
  const preset = activeProvider.value
  if (!preset) return
  if (!preset.supportsCustomHook) {
    form.dnsHook = preset.dnsHook
  } else if (!form.dnsHook.startsWith('dns_')) {
    form.dnsHook = ''
  }
  form.dnsSleepSeconds = preset.defaultDnsSleep
  clearCredentialKeys.value = new Set()
  if (preset.supportsCustomHook && customEnvRows.value.length === 0) {
    const savedKeys = overview.value?.config.configuredCredentialKeys ?? []
    customEnvRows.value = savedKeys.length > 0
      ? savedKeys.map((key) => ({ key, value: '', saved: true }))
      : [{ key: '', value: '', saved: false }]
  }
}

function toggleClearKey(key: string): void {
  const next = new Set(clearCredentialKeys.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  clearCredentialKeys.value = next
}

function addCustomRow(): void {
  customEnvRows.value.push({ key: '', value: '', saved: false })
}

function removeCustomRow(index: number): void {
  const row = customEnvRows.value[index]
  if (row?.saved && row.key) {
    const next = new Set(clearCredentialKeys.value)
    next.add(row.key)
    clearCredentialKeys.value = next
  }
  customEnvRows.value.splice(index, 1)
}

function buildCredentialsPayload(): Record<string, string> {
  const creds: Record<string, string> = {}
  const preset = activeProvider.value
  if (preset && !preset.supportsCustomHook) {
    for (const field of preset.fields) {
      const val = (credentialInputs[field.key] ?? '').trim()
      if (val && !clearCredentialKeys.value.has(field.key)) {
        creds[field.key] = val
      }
    }
  }
  for (const row of customEnvRows.value) {
    const key = row.key.trim()
    const val = row.value.trim()
    if (key && val) {
      creds[key] = val
    }
  }
  return creds
}

async function loadStatus(silent = false): Promise<void> {
  if (!silent) loading.value = true
  try {
    const data = await pbxApi.getAcmeStatus()
    applyOverviewToForm(data, !silent)
  } catch (err) {
    if (!silent) {
      toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
    }
  } finally {
    if (!silent) loading.value = false
  }
}

async function saveConfig(): Promise<boolean> {
  saving.value = true
  try {
    const extraDomains = form.extraDomainsText
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean)
    await pbxApi.updateAcmeConfig({
      enabled: form.enabled,
      domain: form.domain.trim(),
      extraDomains,
      email: form.email.trim(),
      provider: form.provider,
      dnsHook: form.dnsHook.trim(),
      staging: form.staging,
      dnsSleepSeconds: form.dnsSleepSeconds,
      caServer: form.caServer,
      autoRenew: form.autoRenew,
      credentials: buildCredentialsPayload(),
      clearCredentialKeys: Array.from(clearCredentialKeys.value),
    })
    toast.success(t('common.saveSuccess'))
    await loadStatus(false)
    return true
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
    return false
  } finally {
    saving.value = false
  }
}

async function triggerAction(action: 'issue' | 'renew', forceStaging = false): Promise<void> {
  const saved = await saveConfig()
  if (!saved) return
  triggering.value = true
  try {
    const data = await pbxApi.triggerAcme({ action, forceStaging })
    applyOverviewToForm(data, false)
    toast.success(t('settings.tls.actions.triggered'))
    // Immediately start short poll while worker picks up request.json
    if (!pollTimer) {
      pollTimer = setInterval(() => {
        void loadStatus(true)
      }, 3000)
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  } finally {
    triggering.value = false
  }
}

async function reloadTls(): Promise<void> {
  reloading.value = true
  try {
    await pbxApi.reloadAcmeTls()
    toast.success(t('settings.tls.actions.reloaded'))
    await loadStatus(true)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  } finally {
    reloading.value = false
  }
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    const [provList, status] = await Promise.all([
      pbxApi.listAcmeProviders(),
      pbxApi.getAcmeStatus(),
    ])
    providers.value = provList
    applyOverviewToForm(status, true)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadAll()
})

onUnmounted(() => {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
})
</script>

<template>
  <div class="space-y-6">
    <!-- Live Status Cards -->
    <div class="grid grid-cols-1 gap-4 lg:grid-cols-2">
      <!-- Active TLS Certificate -->
      <section class="pbx-card flex flex-col justify-between gap-4 p-5">
        <div class="space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-2">
              <ShieldCheck
                v-if="overview?.certificate.present && !overview.certificate.selfSigned && overview.certificate.daysRemaining >= 0"
                class="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400"
              />
              <ShieldAlert v-else class="h-4 w-4 shrink-0 text-amber-600 dark:text-amber-400" />
              <h2 class="text-sm font-semibold text-ink">{{ t('settings.tls.cert.title') }}</h2>
            </div>
            <StatusBadge :label="certBadge.label" :tone="certBadge.tone" dot />
          </div>

          <dl v-if="overview?.certificate.present" class="grid grid-cols-2 gap-x-4 gap-y-2 text-xs">
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.cert.subject') }}</dt>
              <dd class="mt-0.5 truncate font-mono text-ink">{{ overview.certificate.subjectCn || '—' }}</dd>
            </div>
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.cert.issuer') }}</dt>
              <dd class="mt-0.5 truncate font-mono text-ink">{{ overview.certificate.issuer || '—' }}</dd>
            </div>
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.cert.validUntil') }}</dt>
              <dd class="mt-0.5 font-mono text-ink tabular-nums">{{ formatDate(overview.certificate.validUntil) }}</dd>
            </div>
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.cert.daysRemaining') }}</dt>
              <dd class="mt-0.5 font-mono font-medium text-ink tabular-nums">
                {{ overview.certificate.daysRemaining }} d
              </dd>
            </div>
            <div v-if="overview.certificate.sans.length > 0" class="col-span-2">
              <dt class="text-ink-subtle">{{ t('settings.tls.cert.sans') }}</dt>
              <dd class="mt-0.5 truncate font-mono text-[11px] text-ink-muted">
                {{ overview.certificate.sans.join(', ') }}
              </dd>
            </div>
            <div class="col-span-2">
              <dt class="text-ink-subtle">{{ t('settings.tls.cert.fingerprint') }}</dt>
              <dd class="mt-0.5 truncate font-mono text-[11px] text-ink-muted">
                {{ overview.certificate.fingerprintSha256 }}
              </dd>
            </div>
          </dl>
          <p v-else class="text-xs text-ink-muted">{{ overview?.certificate.error || t('settings.tls.cert.missingHint') }}</p>
        </div>

        <div class="flex flex-wrap items-center justify-end gap-2 border-t border-line pt-3">
          <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" :disabled="loading" @click="loadStatus(false)">
            <RefreshCw class="h-3.5 w-3.5 shrink-0" :class="loading ? 'animate-spin' : ''" />
            {{ t('common.refresh') }}
          </button>
          <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" :disabled="reloading" @click="reloadTls">
            <RefreshCw class="h-3.5 w-3.5 shrink-0" :class="reloading ? 'animate-spin' : ''" />
            {{ t('settings.tls.actions.reloadTls') }}
          </button>
        </div>
      </section>

      <!-- ACME Worker Status -->
      <section class="pbx-card flex flex-col justify-between gap-4 p-5">
        <div class="space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <h2 class="text-sm font-semibold text-ink">{{ t('settings.tls.worker.title') }}</h2>
            <StatusBadge
              :label="workerBadge.label"
              :tone="workerBadge.tone"
              dot
              :pulse="workerBadge.pulse"
            />
          </div>

          <dl class="grid grid-cols-2 gap-x-4 gap-y-2 text-xs">
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.worker.version') }}</dt>
              <dd class="mt-0.5 font-mono text-ink">{{ overview?.worker.acmeVersion || '—' }}</dd>
            </div>
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.worker.hooks') }}</dt>
              <dd class="mt-0.5 font-mono text-ink tabular-nums">
                {{ overview?.worker.availableHooks.length ?? 0 }}
              </dd>
            </div>
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.worker.lastRun') }}</dt>
              <dd class="mt-0.5 font-mono text-ink tabular-nums">{{ formatDate(overview?.worker.lastRunAt) }}</dd>
            </div>
            <div>
              <dt class="text-ink-subtle">{{ t('settings.tls.worker.lastSuccess') }}</dt>
              <dd class="mt-0.5 font-mono text-ink tabular-nums">{{ formatDate(overview?.worker.lastSuccessAt) }}</dd>
            </div>
          </dl>

          <p
            v-if="overview?.worker.lastError"
            class="rounded-md border border-rose-200 bg-rose-50 px-3 py-2 font-mono text-[11px] text-rose-700 dark:border-rose-500/30 dark:bg-rose-500/10 dark:text-rose-300"
          >
            {{ overview.worker.lastError }}
          </p>

          <div
            v-if="overview && !overview.worker.online"
            class="rounded-md border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
          >
            <p class="font-medium">{{ t('settings.tls.worker.offlineTitle') }}</p>
            <code class="mt-1 block font-mono text-[11px]">docker compose --profile acme up -d</code>
          </div>
        </div>

        <p class="border-t border-line pt-3 text-xs text-ink-subtle">
          {{ t('settings.tls.worker.autoReloadNote') }}
        </p>
      </section>
    </div>

    <!-- ACME DNS-01 Configuration -->
    <form class="pbx-card space-y-5 p-6" @submit.prevent="saveConfig">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h2 class="text-sm font-semibold text-ink">{{ t('settings.tls.form.title') }}</h2>
          <p class="mt-0.5 text-xs text-ink-muted">{{ t('settings.tls.form.subtitle') }}</p>
        </div>
        <div class="flex flex-wrap items-center gap-4 text-xs text-ink">
          <label class="flex items-center gap-2">
            <input v-model="form.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('common.enabled') }}
          </label>
          <label class="flex items-center gap-2">
            <input v-model="form.autoRenew" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('settings.tls.form.autoRenew') }}
          </label>
          <label class="flex items-center gap-2">
            <input v-model="form.staging" type="checkbox" class="h-4 w-4 accent-amber-600" />
            {{ t('settings.tls.form.staging') }}
          </label>
        </div>
      </div>

      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div>
          <label class="pbx-label">{{ t('settings.tls.form.domain') }}</label>
          <input
            v-model="form.domain"
            type="text"
            class="pbx-input font-mono text-xs"
            placeholder="pbx.example.com"
          />
          <p class="pbx-hint">{{ t('settings.tls.form.domainHint') }}</p>
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.tls.form.email') }}</label>
          <input
            v-model="form.email"
            type="email"
            class="pbx-input text-xs"
            placeholder="admin@example.com"
          />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.tls.form.extraDomains') }}</label>
          <input
            v-model="form.extraDomainsText"
            type="text"
            class="pbx-input font-mono text-xs"
            placeholder="sip.example.com, *.pbx.example.com"
          />
        </div>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label class="pbx-label">{{ t('settings.tls.form.caServer') }}</label>
            <select v-model="form.caServer" class="pbx-input text-xs">
              <option value="letsencrypt">Let's Encrypt</option>
              <option value="zerossl">ZeroSSL</option>
              <option value="buypass">Buypass</option>
            </select>
          </div>
          <div>
            <label class="pbx-label">{{ t('settings.tls.form.dnsSleep') }}</label>
            <input
              v-model.number="form.dnsSleepSeconds"
              type="number"
              min="0"
              max="900"
              class="pbx-input font-mono text-xs tabular-nums"
            />
          </div>
        </div>
      </div>

      <!-- DNS Provider Selection -->
      <div class="grid grid-cols-1 gap-4 border-t border-line pt-5 sm:grid-cols-2">
        <div>
          <label class="pbx-label">{{ t('settings.tls.form.provider') }}</label>
          <select v-model="form.provider" class="pbx-input text-xs" @change="onProviderChange">
            <option v-for="p in providers" :key="p.id" :value="p.id">
              {{ p.name }}
            </option>
          </select>
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.tls.form.dnsHook') }}</label>
          <input
            v-model="form.dnsHook"
            type="text"
            list="acme-dns-hooks"
            class="pbx-input font-mono text-xs"
            :readonly="!activeProvider?.supportsCustomHook"
            placeholder="dns_desec"
          />
          <datalist id="acme-dns-hooks">
            <option v-for="hook in overview?.worker.availableHooks ?? []" :key="hook" :value="hook" />
          </datalist>
        </div>
      </div>

      <!-- Inline Provider Setup Guide -->
      <div v-if="activeProvider" class="rounded-lg border border-line bg-canvas p-4 text-xs">
        <div class="flex flex-wrap items-start justify-between gap-2">
          <div>
            <h3 class="font-semibold text-ink">
              {{ t('settings.tls.guide.title', { provider: activeProvider.name }) }}
            </h3>
            <p class="mt-0.5 text-ink-muted">
              {{ isDe ? activeProvider.summaryDe : activeProvider.summaryEn }}
            </p>
          </div>
          <a
            :href="activeProvider.docsUrl"
            target="_blank"
            rel="noopener noreferrer"
            class="inline-flex shrink-0 items-center gap-1 font-medium text-emerald-700 hover:underline dark:text-emerald-400"
          >
            {{ t('settings.tls.guide.docsLink') }}
            <ExternalLink class="h-3 w-3" />
          </a>
        </div>
        <ol class="mt-3 list-decimal space-y-1.5 pl-4 text-ink-muted">
          <li v-for="(step, idx) in (isDe ? activeProvider.stepsDe : activeProvider.stepsEn)" :key="idx">
            {{ step }}
          </li>
        </ol>
      </div>

      <!-- Provider-Specific Fields -->
      <div v-if="activeProvider && !activeProvider.supportsCustomHook" class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div v-for="field in activeProvider.fields" :key="field.key">
          <div class="mb-1 flex items-center justify-between gap-2">
            <label class="text-xs font-medium text-ink">
              {{ isDe ? field.labelDe : field.labelEn }}
              <span v-if="field.required" class="text-rose-500">*</span>
            </label>
            <div v-if="configuredSet.has(field.key)" class="flex items-center gap-1.5">
              <StatusBadge
                :label="clearCredentialKeys.has(field.key) ? t('settings.tls.form.willClear') : t('settings.tls.form.saved')"
                :tone="clearCredentialKeys.has(field.key) ? 'rose' : 'emerald'"
              />
              <button
                type="button"
                class="rounded p-0.5 text-ink-subtle hover:text-rose-600"
                :aria-label="t('common.remove')"
                @click="toggleClearKey(field.key)"
              >
                <Trash2 class="h-3 w-3" />
              </button>
            </div>
          </div>
          <input
            v-model="credentialInputs[field.key]"
            :type="field.secret ? 'password' : 'text'"
            class="pbx-input font-mono text-xs"
            autocomplete="new-password"
            :placeholder="configuredSet.has(field.key) ? t('settings.tls.form.keepStored') : field.placeholder"
            :disabled="clearCredentialKeys.has(field.key)"
          />
          <p class="pbx-hint">{{ isDe ? field.hintDe : field.hintEn }}</p>
        </div>
      </div>

      <!-- Custom / Third-Party Env Var Editor -->
      <div v-else class="space-y-3">
        <div class="flex items-center justify-between">
          <div>
            <p class="text-xs font-medium text-ink">{{ t('settings.tls.form.customEnvTitle') }}</p>
            <p class="text-xs text-ink-subtle">{{ t('settings.tls.form.customEnvHint') }}</p>
          </div>
          <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" @click="addCustomRow">
            <Plus class="h-3.5 w-3.5" />
            {{ t('common.add') }}
          </button>
        </div>
        <div
          v-for="(row, idx) in customEnvRows"
          :key="idx"
          class="grid grid-cols-1 items-center gap-2 sm:grid-cols-12"
        >
          <div class="sm:col-span-5">
            <input
              v-model="row.key"
              type="text"
              class="pbx-input font-mono text-xs"
              placeholder="DEDYN_TOKEN"
              :readonly="row.saved"
            />
          </div>
          <div class="sm:col-span-6">
            <input
              v-model="row.value"
              type="password"
              class="pbx-input font-mono text-xs"
              autocomplete="new-password"
              :placeholder="row.saved ? t('settings.tls.form.keepStored') : 'value'"
            />
          </div>
          <div class="flex justify-end sm:col-span-1">
            <button
              type="button"
              class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600"
              :aria-label="t('common.delete')"
              @click="removeCustomRow(idx)"
            >
              <Trash2 class="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      </div>

      <!-- Actions -->
      <div class="flex flex-wrap items-center justify-end gap-2 border-t border-line pt-4">
        <button type="submit" class="pbx-btn pbx-btn-secondary" :disabled="saving || triggering">
          <Save class="h-4 w-4 shrink-0" />
          {{ t('common.save') }}
        </button>
        <button
          type="button"
          class="pbx-btn pbx-btn-secondary"
          :disabled="saving || triggering || !form.domain.trim()"
          @click="triggerAction('issue', true)"
        >
          {{ t('settings.tls.actions.stagingTest') }}
        </button>
        <button
          type="button"
          class="pbx-btn pbx-btn-primary"
          :disabled="saving || triggering || !form.domain.trim()"
          @click="triggerAction(overview?.certificate.present && !overview.certificate.selfSigned ? 'renew' : 'issue', false)"
        >
          <ShieldCheck class="h-4 w-4 shrink-0" />
          {{
            overview?.certificate.present && !overview.certificate.selfSigned
              ? t('settings.tls.actions.renewNow')
              : t('settings.tls.actions.issueNow')
          }}
        </button>
      </div>
    </form>

    <!-- Live Log Viewer -->
    <section class="pbx-card overflow-hidden">
      <div class="flex items-center justify-between border-b border-line px-4 py-2.5">
        <div class="flex items-center gap-2 text-xs font-semibold text-ink">
          <Terminal class="h-3.5 w-3.5 shrink-0 text-ink-subtle" />
          {{ t('settings.tls.logs.title') }}
        </div>
        <button type="button" class="pbx-btn pbx-btn-ghost h-7 px-2 text-xs" @click="loadStatus(true)">
          <RefreshCw class="h-3 w-3 shrink-0" />
          {{ t('common.refresh') }}
        </button>
      </div>
      <div class="max-h-72 overflow-auto bg-zinc-950 p-4 font-mono text-[11px] leading-5 text-zinc-100">
        <template v-if="overview?.recentLogs.length">
          <div v-for="(line, i) in overview.recentLogs" :key="i" class="whitespace-pre-wrap break-all">{{ line }}</div>
        </template>
        <p v-else class="text-zinc-500">{{ t('settings.tls.logs.empty') }}</p>
      </div>
    </section>
  </div>
</template>
