<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import {
  Plus,
  Pencil,
  Trash2,
  ChevronDown,
  ChevronUp,
  Network,
  RefreshCw,
  PlugZap,
  CheckCircle2,
  XCircle,
  AlertTriangle,
  Loader2,
} from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import StatusBadge, { type BadgeTone } from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { Trunk, TrunkInput, TrunkPreset, TrunkTestResponse } from '@/types/pbx'

const { t, locale } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const trunks = ref<Trunk[]>([])
const presets = ref<TrunkPreset[]>([])
const loading = ref(false)
const saving = ref(false)
const drawerOpen = ref(false)
const editingId = ref<number | null>(null)
const hasExistingPassword = ref(false)
const showAdvanced = ref(false)
const testing = ref(false)
const testResult = ref<TrunkTestResponse | null>(null)
const selectedPresetNote = computed(() => {
  const preset = presets.value.find((p) => p.id === form.providerPreset)
  if (!preset) return ''
  return locale.value === 'de' ? preset.notesDe : preset.notesEn
})

const form = reactive<TrunkInput>({
  name: '',
  providerPreset: 'generic',
  authMode: 'REGISTRATION',
  host: '',
  port: 5060,
  transport: 'udp',
  username: '',
  authUsername: '',
  password: '',
  fromUser: '',
  fromDomain: '',
  contactUser: '',
  outboundProxy: '',
  matchHosts: '',
  codecs: 'g722,alaw,ulaw',
  dtmfMode: 'rfc4733',
  mediaEncryption: 'none',
  sendPai: true,
  trustIdInbound: true,
  qualifyFrequency: 60,
  enabled: true,
  notes: '',
})

watch(
  () => form.transport,
  (next, prev) => {
    if (next === 'tls' && form.port === 5060) {
      form.port = 5061
    } else if ((next === 'udp' || next === 'tcp') && prev === 'tls' && form.port === 5061) {
      form.port = 5060
    }
  },
)

function statusToneFor(status: string): BadgeTone {
  const s = status.toUpperCase()
  if (s === 'REGISTERED' || s === 'REACHABLE' || s === 'OK' || s === 'ONLINE' || s === 'READY' || s === 'NONQUALIFIED') {
    return 'emerald'
  }
  if (s === 'PENDING' || s === 'REGISTERING' || s === 'UNREGISTERED') {
    return 'amber'
  }
  if (s === 'DISABLED') {
    return 'zinc'
  }
  return 'rose'
}

function liveStatusFor(trunk: Trunk): string {
  return live.trunkById.get(trunk.id)?.status || trunk.registrationStatus || 'UNKNOWN'
}

async function loadData(): Promise<void> {
  loading.value = true
  try {
    const [list, presetList] = await Promise.all([
      pbxApi.listTrunks(),
      pbxApi.listTrunkPresets(),
      live.refreshInitial(),
    ])
    trunks.value = list
    pbx.trunks = list
    presets.value = presetList
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function applyPreset(preset: TrunkPreset): void {
  const prevPresetName = presets.value.find((p) => p.id === form.providerPreset)?.name
  form.providerPreset = preset.id
  if (!form.name.trim() || form.name === prevPresetName) {
    form.name = preset.name
  }
  form.host = preset.host
  form.port = preset.port
  form.transport = preset.transport
  form.authMode = preset.authMode
  form.outboundProxy = preset.outboundProxy
  form.fromDomain = preset.fromDomain
  form.codecs = preset.codecs || 'g722,alaw,ulaw'
  form.dtmfMode = preset.dtmfMode || 'rfc4733'
  form.mediaEncryption = preset.mediaEncryption || 'none'
  form.sendPai = preset.sendPai
  form.trustIdInbound = preset.trustIdInbound
  form.qualifyFrequency = preset.qualifyFrequency
  testResult.value = null
}

function openCreate(): void {
  editingId.value = null
  hasExistingPassword.value = false
  showAdvanced.value = false
  testResult.value = null
  Object.assign(form, {
    name: '',
    providerPreset: 'generic',
    authMode: 'REGISTRATION',
    host: '',
    port: 5060,
    transport: 'udp',
    username: '',
    authUsername: '',
    password: '',
    fromUser: '',
    fromDomain: '',
    contactUser: '',
    outboundProxy: '',
    matchHosts: '',
    codecs: 'g722,alaw,ulaw',
    dtmfMode: 'rfc4733',
    mediaEncryption: 'none',
    sendPai: true,
    trustIdInbound: true,
    qualifyFrequency: 60,
    enabled: true,
    notes: '',
  })
  drawerOpen.value = true
}

function openEdit(trunk: Trunk): void {
  editingId.value = trunk.id
  hasExistingPassword.value = trunk.hasPassword
  showAdvanced.value = false
  testResult.value = null
  Object.assign(form, {
    name: trunk.name,
    providerPreset: trunk.providerPreset || 'generic',
    authMode: trunk.authMode,
    host: trunk.host,
    port: trunk.port,
    transport: trunk.transport,
    username: trunk.username,
    authUsername: trunk.authUsername,
    password: '',
    fromUser: trunk.fromUser,
    fromDomain: trunk.fromDomain,
    contactUser: trunk.contactUser,
    outboundProxy: trunk.outboundProxy,
    matchHosts: trunk.matchHosts,
    codecs: trunk.codecs,
    dtmfMode: trunk.dtmfMode,
    mediaEncryption: trunk.mediaEncryption || 'none',
    sendPai: trunk.sendPai,
    trustIdInbound: trunk.trustIdInbound,
    qualifyFrequency: trunk.qualifyFrequency,
    enabled: trunk.enabled,
    notes: trunk.notes,
  })
  drawerOpen.value = true
}

async function runConnectionTest(): Promise<void> {
  if (!form.host.trim()) {
    toast.warning(t('trunks.test.missingFields'))
    return
  }
  if (form.authMode === 'REGISTRATION') {
    const hasPw = Boolean(form.password?.trim()) || (editingId.value != null && hasExistingPassword.value)
    if (!form.username.trim() || !hasPw) {
      toast.warning(t('trunks.test.missingFields'))
      return
    }
  }
  testing.value = true
  testResult.value = null
  try {
    testResult.value = await pbxApi.testTrunk({
      existingTrunkId: editingId.value,
      authMode: form.authMode,
      host: form.host.trim(),
      port: form.port,
      transport: form.transport,
      username: form.username.trim(),
      authUsername: form.authUsername.trim(),
      password: form.password?.trim() ? form.password : null,
      fromDomain: form.fromDomain.trim(),
      outboundProxy: form.outboundProxy.trim(),
      mediaEncryption: form.mediaEncryption || 'none',
    })
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('trunks.test.failed'))
  } finally {
    testing.value = false
  }
}

function stepLabel(step: string): string {
  const key = `trunks.test.steps.${step}`
  const translated = t(key)
  return translated === key ? step : translated
}

async function saveTrunk(): Promise<void> {
  if (!form.name.trim() || !form.host.trim()) {
    toast.warning(t('common.validationError'))
    return
  }
  saving.value = true
  const payload: TrunkInput = {
    ...form,
    name: form.name.trim(),
    host: form.host.trim(),
    username: form.username.trim(),
    authUsername: form.authUsername.trim(),
    password: form.password?.trim() ? form.password : null,
    fromUser: form.fromUser.trim(),
    fromDomain: form.fromDomain.trim(),
    contactUser: form.contactUser.trim(),
    outboundProxy: form.outboundProxy.trim(),
    matchHosts: form.matchHosts.trim(),
    mediaEncryption: form.mediaEncryption || 'none',
    notes: form.notes.trim(),
  }
  try {
    if (editingId.value == null) await pbxApi.createTrunk(payload)
    else await pbxApi.updateTrunk(editingId.value, payload)
    toast.success(t('common.saveSuccess'))
    drawerOpen.value = false
    await loadData()
    void live.refreshConfigStatus()
    setTimeout(() => {
      void live.refreshInitial()
    }, 2000)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function removeTrunk(trunk: Trunk): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: trunk.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteTrunk(trunk.id)
    toast.success(t('common.deleteSuccess'))
    await loadData()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

onMounted(() => {
  void loadData()
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('trunks.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('trunks.subtitle') }}</p>
      </div>
      <div class="flex items-center gap-2">
        <button type="button" class="pbx-btn pbx-btn-secondary h-9" :disabled="loading" @click="loadData">
          <RefreshCw class="h-3.5 w-3.5" :class="loading ? 'animate-spin' : ''" />
          {{ t('common.refresh') }}
        </button>
        <button type="button" class="pbx-btn pbx-btn-primary h-9" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('trunks.create') }}
        </button>
      </div>
    </header>

    <EmptyState
      v-if="!loading && trunks.length === 0"
      :icon="Network"
      :title="t('trunks.emptyTitle')"
      :description="t('trunks.emptyBody')"
    >
      <template #action>
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('trunks.create') }}
        </button>
      </template>
    </EmptyState>

    <section v-else class="pbx-card overflow-hidden">
      <div class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('trunks.columns.name') }}</th>
              <th>{{ t('trunks.columns.host') }}</th>
              <th>{{ t('trunks.columns.auth') }}</th>
              <th>{{ t('trunks.columns.status') }}</th>
              <th class="text-right">{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="trunk in trunks" :key="trunk.id" :class="trunk.enabled ? '' : 'opacity-60'">
              <td>
                <div class="font-medium text-ink">{{ trunk.name }}</div>
                <div v-if="trunk.providerPreset" class="font-mono text-[11px] text-ink-subtle">{{ trunk.providerPreset }}</div>
              </td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">
                {{ trunk.host }}:{{ trunk.port }}
                <span class="ml-1 uppercase text-ink-subtle">({{ trunk.transport }})</span>
                <StatusBadge v-if="trunk.mediaEncryption === 'sdes'" label="SRTP" tone="emerald" mono class="ml-1.5" />
              </td>
              <td>
                <StatusBadge
                  :label="trunk.authMode === 'IP_AUTH' ? 'IP-Auth' : 'Register'"
                  tone="zinc"
                  mono
                />
              </td>
              <td>
                <StatusBadge
                  :label="liveStatusFor(trunk)"
                  :tone="statusToneFor(liveStatusFor(trunk))"
                  dot
                />
              </td>
              <td class="text-right">
                <div class="inline-flex items-center gap-1">
                  <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openEdit(trunk)">
                    <Pencil class="h-3.5 w-3.5" />
                  </button>
                  <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="removeTrunk(trunk)">
                    <Trash2 class="h-3.5 w-3.5" />
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <SlideOver
      :open="drawerOpen"
      :title="editingId == null ? t('trunks.createTitle') : t('trunks.editTitle', { name: form.name })"
      width-class="max-w-2xl"
      @close="drawerOpen = false"
    >
      <form id="trunk-form" class="space-y-5" @submit.prevent="saveTrunk">
        <div v-if="editingId == null && presets.length > 0">
          <p class="pbx-label">{{ t('trunks.presetHeading') }}</p>
          <p class="mb-2 text-xs text-ink-subtle">{{ t('trunks.presetHint') }}</p>
          <div class="grid grid-cols-2 gap-2 sm:grid-cols-3">
            <button
              v-for="preset in presets"
              :key="preset.id"
              type="button"
              class="rounded-lg border px-3 py-2.5 text-left transition-colors"
              :class="
                form.providerPreset === preset.id
                  ? 'border-emerald-500 bg-emerald-50 dark:bg-emerald-500/10'
                  : 'border-line bg-canvas hover:border-line-strong hover:bg-subtle'
              "
              @click="applyPreset(preset)"
            >
              <span class="block truncate text-xs font-semibold text-ink">{{ preset.name }}</span>
              <span class="mt-0.5 block truncate font-mono text-[11px] text-ink-subtle">{{ preset.host || preset.authMode }}</span>
            </button>
          </div>
        </div>
        <p v-if="selectedPresetNote" class="rounded-lg border border-line bg-subtle px-3 py-2 text-xs text-ink-muted">
          {{ selectedPresetNote }}
        </p>

        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('trunks.fields.name') }}</label>
            <input v-model="form.name" type="text" class="pbx-input" required />
          </div>
          <div>
            <label class="pbx-label">{{ t('trunks.fields.authMode') }}</label>
            <select v-model="form.authMode" class="pbx-input">
              <option value="REGISTRATION">{{ t('trunks.fields.authRegister') }}</option>
              <option value="IP_AUTH">{{ t('trunks.fields.authIp') }}</option>
            </select>
          </div>
        </div>

        <div class="grid grid-cols-1 gap-4 sm:grid-cols-4">
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('trunks.fields.host') }}</label>
            <input v-model="form.host" type="text" class="pbx-input font-mono text-xs" required />
          </div>
          <div>
            <label class="pbx-label">{{ t('trunks.fields.port') }}</label>
            <input v-model.number="form.port" type="number" min="1" max="65535" class="pbx-input font-mono tabular-nums" />
          </div>
          <div>
            <label class="pbx-label">{{ t('trunks.fields.transport') }}</label>
            <select v-model="form.transport" class="pbx-input font-mono text-xs uppercase">
              <option value="udp">UDP</option>
              <option value="tcp">TCP</option>
              <option value="tls">TLS</option>
            </select>
          </div>
        </div>

        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('trunks.fields.outboundProxy') }}</label>
            <input
              v-model="form.outboundProxy"
              type="text"
              class="pbx-input font-mono text-xs"
              :placeholder="t('trunks.fields.outboundProxyPlaceholder')"
            />
            <p class="pbx-hint">{{ t('trunks.fields.outboundProxyHint') }}</p>
          </div>
          <div>
            <label class="pbx-label">{{ t('trunks.fields.mediaEncryption') }}</label>
            <select v-model="form.mediaEncryption" class="pbx-input text-xs">
              <option value="none">{{ t('trunks.fields.mediaEncryptionNone') }}</option>
              <option value="sdes">{{ t('trunks.fields.mediaEncryptionSdes') }}</option>
            </select>
          </div>
        </div>

        <div v-if="form.authMode === 'REGISTRATION'" class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('trunks.fields.username') }}</label>
            <input
              v-model="form.username"
              type="text"
              class="pbx-input font-mono text-xs"
              :placeholder="t('trunks.fields.usernamePlaceholder')"
            />
            <p class="pbx-hint">{{ t('trunks.fields.usernameHint') }}</p>
          </div>
          <div>
            <label class="pbx-label">{{ t('trunks.fields.authUsername') }}</label>
            <input v-model="form.authUsername" type="text" class="pbx-input font-mono text-xs" />
          </div>
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('trunks.fields.password') }}</label>
            <input v-model="form.password" type="password" class="pbx-input font-mono text-xs" autocomplete="new-password" />
            <p v-if="editingId != null && hasExistingPassword" class="pbx-hint">{{ t('trunks.passwordKept') }}</p>
          </div>
        </div>

        <div v-else>
          <label class="pbx-label">{{ t('trunks.fields.matchHosts') }}</label>
          <input v-model="form.matchHosts" type="text" class="pbx-input font-mono text-xs" placeholder="203.0.113.0/24" />
        </div>

        <div class="rounded-lg border border-line">
          <button
            type="button"
            class="flex w-full items-center justify-between px-4 py-2.5 text-left text-xs font-medium text-ink hover:bg-subtle"
            @click="showAdvanced = !showAdvanced"
          >
            <span>{{ t('trunks.advancedToggle') }}</span>
            <ChevronUp v-if="showAdvanced" class="h-4 w-4 text-ink-subtle" />
            <ChevronDown v-else class="h-4 w-4 text-ink-subtle" />
          </button>

          <div v-show="showAdvanced" class="space-y-4 border-t border-line p-4">
            <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div>
                <label class="pbx-label">{{ t('trunks.fields.codecs') }}</label>
                <input v-model="form.codecs" type="text" class="pbx-input font-mono text-xs" />
              </div>
              <div>
                <label class="pbx-label">{{ t('trunks.fields.fromDomain') }}</label>
                <input v-model="form.fromDomain" type="text" class="pbx-input font-mono text-xs" />
              </div>
              <div>
                <label class="pbx-label">{{ t('trunks.fields.fromUser') }}</label>
                <input v-model="form.fromUser" type="text" class="pbx-input font-mono text-xs" />
                <p class="pbx-hint">{{ t('trunks.fields.fromUserHint') }}</p>
              </div>
              <div>
                <label class="pbx-label">{{ t('trunks.fields.dtmfMode') }}</label>
                <select v-model="form.dtmfMode" class="pbx-input font-mono text-xs">
                  <option value="rfc4733">rfc4733</option>
                  <option value="inband">inband</option>
                  <option value="info">info</option>
                  <option value="auto">auto</option>
                </select>
              </div>
              <div>
                <label class="pbx-label">{{ t('trunks.fields.qualifyFrequency') }}</label>
                <input v-model.number="form.qualifyFrequency" type="number" min="0" max="600" class="pbx-input font-mono tabular-nums" />
              </div>
            </div>

            <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
              <label class="flex items-center gap-2 text-xs text-ink">
                <input v-model="form.trustIdInbound" type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" />
                {{ t('trunks.fields.trustIdInbound') }}
              </label>
              <label class="flex items-center gap-2 text-xs text-ink">
                <input v-model="form.sendPai" type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" />
                {{ t('trunks.fields.sendPai') }}
              </label>
            </div>
          </div>
        </div>

        <label class="flex items-center gap-2.5 text-sm text-ink">
          <input v-model="form.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
          {{ t('trunks.fields.enabled') }}
        </label>

        <div
          v-if="testResult"
          class="space-y-2.5 rounded-lg border p-3.5 text-xs"
          :class="
            testResult.ok
              ? 'border-emerald-200 bg-emerald-50 dark:border-emerald-500/30 dark:bg-emerald-500/10'
              : 'border-rose-200 bg-rose-50 dark:border-rose-500/30 dark:bg-rose-500/10'
          "
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-2 font-semibold text-ink">
              <CheckCircle2 v-if="testResult.ok" class="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
              <XCircle v-else class="h-4 w-4 shrink-0 text-rose-600 dark:text-rose-400" />
              <span>{{ testResult.ok ? t('trunks.test.passed') : t('trunks.test.failed') }}</span>
            </div>
            <div class="flex items-center gap-2 font-mono text-[11px] text-ink-muted tabular-nums">
              <StatusBadge
                v-if="testResult.sipStatusCode"
                :label="`SIP ${testResult.sipStatusCode}`"
                :tone="testResult.ok ? 'emerald' : 'rose'"
                mono
              />
              <span>{{ testResult.totalDurationMs }} ms</span>
            </div>
          </div>
          <ul class="space-y-1.5 border-t border-line/70 pt-2">
            <li v-for="step in testResult.steps" :key="step.step" class="flex items-start gap-2">
              <CheckCircle2
                v-if="step.status === 'ok'"
                class="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-600 dark:text-emerald-400"
              />
              <AlertTriangle
                v-else-if="step.status === 'warn'"
                class="mt-0.5 h-3.5 w-3.5 shrink-0 text-amber-600 dark:text-amber-400"
              />
              <XCircle v-else class="mt-0.5 h-3.5 w-3.5 shrink-0 text-rose-600 dark:text-rose-400" />
              <div class="min-w-0 flex-1">
                <div class="flex flex-wrap items-baseline justify-between gap-2">
                  <span class="font-medium text-ink">{{ stepLabel(step.step) }}</span>
                  <span class="font-mono text-[11px] text-ink-subtle tabular-nums">{{ step.durationMs }} ms</span>
                </div>
                <p class="text-ink-muted">{{ step.message }}</p>
                <p v-if="step.detail" class="font-mono text-[11px] text-ink-subtle">{{ step.detail }}</p>
              </div>
            </li>
          </ul>
        </div>
      </form>

      <template #footer>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <button
            type="button"
            class="pbx-btn pbx-btn-secondary"
            :disabled="testing || saving"
            @click="runConnectionTest"
          >
            <Loader2 v-if="testing" class="h-4 w-4 shrink-0 animate-spin" />
            <PlugZap v-else class="h-4 w-4 shrink-0" />
            {{ testing ? t('trunks.test.testing') : t('trunks.test.button') }}
          </button>
          <div class="flex items-center gap-2">
            <button type="button" class="pbx-btn pbx-btn-secondary" @click="drawerOpen = false">
              {{ t('common.cancel') }}
            </button>
            <button type="submit" form="trunk-form" class="pbx-btn pbx-btn-primary" :disabled="saving">
              {{ t('common.save') }}
            </button>
          </div>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
