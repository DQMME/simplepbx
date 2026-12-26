<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, ChevronDown, ChevronUp, Network, RefreshCw } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { Trunk, TrunkInput, TrunkPreset } from '@/types/pbx'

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
  sendPai: true,
  trustIdInbound: true,
  qualifyFrequency: 60,
  enabled: true,
  notes: '',
})

function isOnlineStatus(status: string): boolean {
  const s = status.toUpperCase()
  return s === 'REGISTERED' || s === 'REACHABLE' || s === 'OK' || s === 'ONLINE'
}

function liveStatusFor(trunk: Trunk): string {
  return live.trunkById.get(trunk.id)?.status || trunk.registrationStatus || 'UNKNOWN'
}

async function loadData(): Promise<void> {
  loading.value = true
  try {
    const [list, presetList] = await Promise.all([pbxApi.listTrunks(), pbxApi.listTrunkPresets()])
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
  form.sendPai = preset.sendPai
  form.trustIdInbound = preset.trustIdInbound
  form.qualifyFrequency = preset.qualifyFrequency
}

function openCreate(): void {
  editingId.value = null
  hasExistingPassword.value = false
  showAdvanced.value = false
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
    sendPai: trunk.sendPai,
    trustIdInbound: trunk.trustIdInbound,
    qualifyFrequency: trunk.qualifyFrequency,
    enabled: trunk.enabled,
    notes: trunk.notes,
  })
  drawerOpen.value = true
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
    notes: form.notes.trim(),
  }
  try {
    if (editingId.value == null) await pbxApi.createTrunk(payload)
    else await pbxApi.updateTrunk(editingId.value, payload)
    toast.success(t('common.saveSuccess'))
    drawerOpen.value = false
    await loadData()
    void live.refreshConfigStatus()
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
                  :tone="isOnlineStatus(liveStatusFor(trunk)) ? 'emerald' : 'rose'"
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
                <label class="pbx-label">{{ t('trunks.fields.outboundProxy') }}</label>
                <input v-model="form.outboundProxy" type="text" class="pbx-input font-mono text-xs" />
              </div>
              <div>
                <label class="pbx-label">{{ t('trunks.fields.codecs') }}</label>
                <input v-model="form.codecs" type="text" class="pbx-input font-mono text-xs" />
              </div>
              <div>
                <label class="pbx-label">{{ t('trunks.fields.fromUser') }}</label>
                <input v-model="form.fromUser" type="text" class="pbx-input font-mono text-xs" />
                <p class="pbx-hint">{{ t('trunks.fields.fromUserHint') }}</p>
              </div>
              <div>
                <label class="pbx-label">{{ t('trunks.fields.fromDomain') }}</label>
                <input v-model="form.fromDomain" type="text" class="pbx-input font-mono text-xs" />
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
      </form>

      <template #footer>
        <div class="flex items-center justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="drawerOpen = false">
            {{ t('common.cancel') }}
          </button>
          <button type="submit" form="trunk-form" class="pbx-btn pbx-btn-primary" :disabled="saving">
            {{ t('common.save') }}
          </button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
