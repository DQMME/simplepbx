<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, Copy, Eye, EyeOff, RefreshCw, Users, KeyRound } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import DestinationPicker from '@/components/common/DestinationPicker.vue'
import StatusBadge, { type BadgeTone } from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { defaultDestination, normalizeDestination } from '@/utils/destination'
import { generateNumericPin, generateSecurePassword } from '@/utils/password'
import type {
  Destination,
  EndpointMode,
  Extension,
  ExtensionCredentials,
  ExtensionInput,
} from '@/types/pbx'

type DrawerTab = 'general' | 'blf' | 'forwarding' | 'voicemail' | 'credentials'

const { t } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const items = ref<Extension[]>([])
const loading = ref(false)
const saving = ref(false)
const drawerOpen = ref(false)
const activeTab = ref<DrawerTab>('general')
const editingId = ref<number | null>(null)
const showPassword = ref(false)
const credentials = ref<ExtensionCredentials | null>(null)
const credentialsLoading = ref(false)
const hasExistingPassword = ref(false)
const hasExistingVoicemailPin = ref(false)

const cfAllEnabled = ref(false)
const cfBusyEnabled = ref(false)
const cfNoAnswerEnabled = ref(false)

const form = reactive<{
  number: string
  name: string
  callerIdName: string
  callerIdNumber: string
  password: string
  endpointType: EndpointMode
  codecs: string
  mediaEncryption: 'none' | 'sdes'
  maxContacts: number
  mobilePushMode: boolean
  ringTimeout: number
  voicemailEnabled: boolean
  voicemailPin: string
  voicemailEmail: string
  voicemailAttach: boolean
  dndEnabled: boolean
  cfUnconditional: Destination
  cfBusy: Destination
  cfNoAnswer: Destination
  pickupGroup: string
  callGroup: string
  enabled: boolean
  notes: string
}>({
  number: '',
  name: '',
  callerIdName: '',
  callerIdNumber: '',
  password: '',
  endpointType: 'BOTH',
  codecs: 'opus,g722,alaw,ulaw',
  mediaEncryption: 'none',
  maxContacts: 5,
  mobilePushMode: false,
  ringTimeout: 30,
  voicemailEnabled: true,
  voicemailPin: '',
  voicemailEmail: '',
  voicemailAttach: false,
  dndEnabled: false,
  cfUnconditional: defaultDestination('EXTENSION'),
  cfBusy: defaultDestination('VOICEMAIL'),
  cfNoAnswer: defaultDestination('VOICEMAIL'),
  pickupGroup: '1',
  callGroup: '1',
  enabled: true,
  notes: '',
})

const tabs = computed<{ id: DrawerTab; label: string }[]>(() => [
  { id: 'general', label: t('extensions.tabs.general') },
  { id: 'blf', label: t('extensions.tabs.blf') },
  { id: 'forwarding', label: t('extensions.tabs.forwarding') },
  { id: 'voicemail', label: t('extensions.tabs.voicemail') },
  { id: 'credentials', label: t('extensions.tabs.credentials') },
])

function modeBadge(mode: EndpointMode): { label: string; tone: BadgeTone } {
  if (mode === 'BOTH') return { label: t('status.both'), tone: 'emerald' }
  if (mode === 'WEBRTC') return { label: t('status.webrtc'), tone: 'amber' }
  return { label: t('status.sip'), tone: 'zinc' }
}

function isSipOnline(ext: Extension): boolean {
  return live.endpointByNumber.get(ext.number)?.sipOnline ?? ext.sipOnline
}

function isWebRtcOnline(ext: Extension): boolean {
  return live.endpointByNumber.get(ext.number)?.webrtcOnline ?? ext.webrtcOnline
}

async function loadExtensions(): Promise<void> {
  loading.value = true
  try {
    const data = await pbxApi.listExtensions()
    items.value = data
    pbx.extensions = data
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingId.value = null
  form.number = ''
  form.name = ''
  form.callerIdName = ''
  form.callerIdNumber = ''
  form.password = generateSecurePassword(20)
  form.endpointType = 'BOTH'
  form.codecs = 'opus,g722,alaw,ulaw'
  form.mediaEncryption = 'none'
  form.maxContacts = 5
  form.mobilePushMode = false
  form.ringTimeout = 30
  form.voicemailEnabled = true
  form.voicemailPin = generateNumericPin(6)
  hasExistingPassword.value = false
  hasExistingVoicemailPin.value = false
  form.voicemailEmail = ''
  form.voicemailAttach = false
  form.dndEnabled = false
  cfAllEnabled.value = false
  cfBusyEnabled.value = false
  cfNoAnswerEnabled.value = false
  form.cfUnconditional = defaultDestination('EXTENSION')
  form.cfBusy = defaultDestination('VOICEMAIL')
  form.cfNoAnswer = defaultDestination('VOICEMAIL')
  form.pickupGroup = '1'
  form.callGroup = '1'
  form.enabled = true
  form.notes = ''
  showPassword.value = false
  credentials.value = null
  activeTab.value = 'general'
  drawerOpen.value = true
}

function openEdit(ext: Extension): void {
  editingId.value = ext.id
  form.number = ext.number
  form.name = ext.name
  form.callerIdName = ext.callerIdName
  form.callerIdNumber = ext.callerIdNumber
  form.password = ''
  form.endpointType = ext.endpointType
  form.codecs = ext.codecs || 'opus,g722,alaw,ulaw'
  form.mediaEncryption = ext.mediaEncryption === 'sdes' ? 'sdes' : 'none'
  form.maxContacts = ext.maxContacts ?? 5
  form.mobilePushMode = Boolean(ext.mobilePushMode)
  form.ringTimeout = ext.ringTimeout
  form.voicemailEnabled = ext.voicemailEnabled
  form.voicemailPin = ''
  hasExistingPassword.value = Boolean(ext.hasPassword ?? true)
  hasExistingVoicemailPin.value = Boolean(ext.hasVoicemailPin ?? true)
  form.voicemailEmail = ext.voicemailEmail
  form.voicemailAttach = ext.voicemailAttach
  form.dndEnabled = ext.dndEnabled
  cfAllEnabled.value = ext.cfUnconditional != null
  cfBusyEnabled.value = ext.cfBusy != null
  cfNoAnswerEnabled.value = ext.cfNoAnswer != null
  form.cfUnconditional = ext.cfUnconditional ? { ...ext.cfUnconditional } : defaultDestination('EXTENSION')
  form.cfBusy = ext.cfBusy ? { ...ext.cfBusy } : defaultDestination('VOICEMAIL')
  form.cfNoAnswer = ext.cfNoAnswer ? { ...ext.cfNoAnswer } : defaultDestination('VOICEMAIL')
  form.pickupGroup = ext.pickupGroup
  form.callGroup = ext.callGroup
  form.enabled = ext.enabled
  form.notes = ext.notes
  showPassword.value = false
  credentials.value = null
  activeTab.value = 'general'
  drawerOpen.value = true
}

async function loadCredentials(): Promise<void> {
  if (editingId.value == null) return
  credentialsLoading.value = true
  try {
    credentials.value = await pbxApi.getExtensionCredentials(editingId.value)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    credentialsLoading.value = false
  }
}

const credentialRows = computed(() => {
  const c = credentials.value
  if (!c) return []
  const rows = [
    { label: t('extensions.credentials.server'), value: c.domain },
    { label: t('extensions.credentials.username'), value: c.authUsername },
  ]
  if (form.endpointType !== 'SIP' && c.webrtcAuthUsername) {
    rows.push({ label: t('extensions.credentials.webrtcUsername'), value: c.webrtcAuthUsername })
  }
  rows.push({ label: t('extensions.credentials.password'), value: c.password })
  if (c.voicemailPin) {
    rows.push({ label: t('extensions.credentials.voicemailPin'), value: c.voicemailPin })
  }
  if (form.endpointType !== 'WEBRTC') {
    if (c.sipTlsEnabled !== false) {
      rows.push({ label: t('extensions.credentials.sipTlsPort'), value: String(c.sipTlsPort) })
    }
    if (c.sipUdpEnabled !== false) {
      rows.push({ label: t('extensions.credentials.sipUdpPort'), value: String(c.sipUdpPort) })
    }
    if (c.sipTcpEnabled !== false) {
      rows.push({ label: t('extensions.credentials.sipTcpPort'), value: String(c.sipTcpPort) })
    }
  }
  if (form.endpointType !== 'SIP') {
    rows.push({ label: t('extensions.credentials.wsEndpoint'), value: c.wsPath })
    rows.push({ label: t('extensions.credentials.stun'), value: c.stunServer })
  }
  return rows
})

async function copyText(value: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(value)
    toast.success(t('common.copied'))
  } catch {
    toast.error(t('common.unknownError'))
  }
}

async function saveExtension(): Promise<void> {
  if (!form.number.trim() || !form.name.trim()) {
    toast.warning(t('common.validationError'))
    return
  }
  saving.value = true
  const payload: ExtensionInput = {
    number: form.number.trim(),
    name: form.name.trim(),
    callerIdName: form.callerIdName.trim(),
    callerIdNumber: form.callerIdNumber.trim(),
    password: form.password.trim(),
    endpointType: form.endpointType,
    codecs: form.codecs.trim() || 'opus,g722,alaw,ulaw',
    mediaEncryption: form.mediaEncryption,
    maxContacts: form.maxContacts,
    mobilePushMode: form.mobilePushMode,
    ringTimeout: form.ringTimeout,
    voicemailEnabled: form.voicemailEnabled,
    voicemailPin: form.voicemailPin.trim(),
    voicemailEmail: form.voicemailEmail.trim(),
    voicemailAttach: form.voicemailAttach,
    dndEnabled: form.dndEnabled,
    cfUnconditional: cfAllEnabled.value ? normalizeDestination(form.cfUnconditional) : null,
    cfBusy: cfBusyEnabled.value ? normalizeDestination(form.cfBusy) : null,
    cfNoAnswer: cfNoAnswerEnabled.value ? normalizeDestination(form.cfNoAnswer) : null,
    pickupGroup: form.pickupGroup.trim(),
    callGroup: form.callGroup.trim(),
    enabled: form.enabled,
    notes: form.notes.trim(),
  }
  try {
    if (editingId.value == null) {
      await pbxApi.createExtension(payload)
    } else {
      await pbxApi.updateExtension(editingId.value, payload)
    }
    toast.success(t('common.saveSuccess'))
    drawerOpen.value = false
    await loadExtensions()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function removeExtension(ext: Extension): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: `${ext.number} — ${ext.name}` }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteExtension(ext.id)
    toast.success(t('common.deleteSuccess'))
    await loadExtensions()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

onMounted(() => {
  void loadExtensions()
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('extensions.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('extensions.subtitle') }}</p>
      </div>
      <div class="flex items-center gap-2">
        <button type="button" class="pbx-btn pbx-btn-secondary h-9" :disabled="loading" @click="loadExtensions">
          <RefreshCw class="h-3.5 w-3.5" :class="loading ? 'animate-spin' : ''" />
          {{ t('common.refresh') }}
        </button>
        <button type="button" class="pbx-btn pbx-btn-primary h-9" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('extensions.create') }}
        </button>
      </div>
    </header>

    <EmptyState
      v-if="!loading && items.length === 0"
      :icon="Users"
      :title="t('extensions.emptyTitle')"
      :description="t('extensions.emptyBody')"
    >
      <template #action>
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('extensions.create') }}
        </button>
      </template>
    </EmptyState>

    <section v-else class="pbx-card overflow-hidden">
      <div class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('extensions.columns.extension') }}</th>
              <th>{{ t('extensions.columns.name') }}</th>
              <th>{{ t('extensions.columns.mode') }}</th>
              <th>{{ t('extensions.columns.liveStatus') }}</th>
              <th>{{ t('extensions.columns.features') }}</th>
              <th class="text-right">{{ t('extensions.columns.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="ext in items" :key="ext.id" :class="ext.enabled ? '' : 'opacity-60'">
              <td class="font-mono text-sm font-semibold text-ink tabular-nums">{{ ext.number }}</td>
              <td>
                <div class="font-medium text-ink">{{ ext.name }}</div>
                <div v-if="ext.voicemailEmail" class="text-xs text-ink-subtle">{{ ext.voicemailEmail }}</div>
              </td>
              <td>
                <StatusBadge :label="modeBadge(ext.endpointType).label" :tone="modeBadge(ext.endpointType).tone" />
              </td>
              <td>
                <div class="flex flex-wrap items-center gap-1.5">
                  <StatusBadge
                    v-if="ext.endpointType === 'SIP' || ext.endpointType === 'BOTH'"
                    :label="t('status.sip')"
                    :tone="isSipOnline(ext) ? 'emerald' : 'zinc'"
                    dot
                  />
                  <StatusBadge
                    v-if="ext.endpointType === 'WEBRTC' || ext.endpointType === 'BOTH'"
                    :label="t('status.webrtc')"
                    :tone="isWebRtcOnline(ext) ? 'emerald' : 'zinc'"
                    dot
                  />
                </div>
              </td>
              <td>
                <div class="flex flex-wrap items-center gap-1">
                  <StatusBadge v-if="ext.mediaEncryption === 'sdes'" label="SRTP" tone="emerald" mono />
                  <StatusBadge v-if="ext.mobilePushMode" :label="t('extensions.features.push')" tone="emerald" mono />
                  <StatusBadge v-if="ext.voicemailEnabled" :label="t('extensions.features.vm')" tone="zinc" mono />
                  <StatusBadge v-if="ext.dndEnabled" :label="t('extensions.features.dnd')" tone="amber" mono />
                  <StatusBadge
                    v-if="ext.cfUnconditional || ext.cfBusy || ext.cfNoAnswer"
                    :label="t('extensions.features.fwd')"
                    tone="emerald"
                    mono
                  />
                </div>
              </td>
              <td class="text-right">
                <div class="inline-flex items-center gap-1">
                  <button
                    type="button"
                    class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
                    :aria-label="t('common.edit')"
                    @click="openEdit(ext)"
                  >
                    <Pencil class="h-3.5 w-3.5" />
                  </button>
                  <button
                    type="button"
                    class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600 dark:hover:text-rose-400"
                    :aria-label="t('common.delete')"
                    @click="removeExtension(ext)"
                  >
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
      :title="editingId == null ? t('extensions.createTitle') : t('extensions.editTitle', { number: form.number })"
      width-class="max-w-2xl"
      @close="drawerOpen = false"
    >
      <div class="mb-5 flex gap-1 overflow-x-auto border-b border-line pb-2">
        <button
          v-for="tab in tabs"
          :key="tab.id"
          type="button"
          class="rounded-md px-3 py-1.5 text-xs font-medium whitespace-nowrap transition-colors"
          :class="activeTab === tab.id ? 'bg-subtle text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink'"
          @click="activeTab = tab.id"
        >
          {{ tab.label }}
        </button>
      </div>

      <form id="ext-form" class="space-y-4" @submit.prevent="saveExtension">
        <!-- General -->
        <div v-show="activeTab === 'general'" class="space-y-4">
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div>
              <label class="pbx-label">{{ t('extensions.fields.number') }}</label>
              <input v-model="form.number" type="text" class="pbx-input font-mono tabular-nums" placeholder="100" required />
              <p class="pbx-hint">{{ t('extensions.fields.numberHint') }}</p>
            </div>
            <div>
              <label class="pbx-label">{{ t('extensions.fields.name') }}</label>
              <input v-model="form.name" type="text" class="pbx-input" required />
            </div>
          </div>

          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div>
              <label class="pbx-label">{{ t('extensions.fields.mode') }}</label>
              <select v-model="form.endpointType" class="pbx-input">
                <option value="BOTH">{{ t('status.both') }}</option>
                <option value="SIP">{{ t('status.sip') }}</option>
                <option value="WEBRTC">{{ t('status.webrtc') }}</option>
              </select>
            </div>
            <div>
              <label class="pbx-label">{{ t('trunks.fields.codecs') }}</label>
              <input v-model="form.codecs" type="text" class="pbx-input font-mono text-xs" />
            </div>
          </div>

          <div class="grid grid-cols-1 gap-4" :class="form.endpointType === 'SIP' || form.endpointType === 'BOTH' ? 'sm:grid-cols-2' : ''">
            <div v-if="form.endpointType === 'SIP' || form.endpointType === 'BOTH'">
              <label class="pbx-label">{{ t('trunks.fields.mediaEncryption') }}</label>
              <select v-model="form.mediaEncryption" class="pbx-input">
                <option value="none">{{ t('trunks.fields.mediaEncryptionNone') }}</option>
                <option value="sdes">{{ t('extensions.fields.mediaEncryptionSdes') }}</option>
              </select>
              <p class="pbx-hint">{{ t('extensions.fields.mediaEncryptionHint') }}</p>
            </div>
            <div>
              <label class="pbx-label">{{ t('extensions.fields.maxContacts') }}</label>
              <input v-model.number="form.maxContacts" type="number" min="1" max="10" class="pbx-input font-mono tabular-nums" />
              <p class="pbx-hint">{{ t('extensions.fields.maxContactsHint') }}</p>
            </div>
          </div>

          <label
            v-if="form.endpointType === 'SIP' || form.endpointType === 'BOTH'"
            class="flex items-start gap-2.5 rounded-lg border border-line bg-canvas p-3.5 text-sm text-ink"
          >
            <input v-model="form.mobilePushMode" type="checkbox" class="mt-0.5 h-4 w-4 shrink-0 accent-emerald-600" />
            <span>
              <span class="block font-medium text-ink">{{ t('extensions.fields.mobilePushMode') }}</span>
              <span class="mt-0.5 block text-xs text-ink-muted">{{ t('extensions.fields.mobilePushModeHint') }}</span>
            </span>
          </label>

          <div>
            <label class="pbx-label">{{ t('extensions.fields.sipPassword') }}</label>
            <div class="flex gap-2">
              <div class="relative flex-1">
                <input
                  v-model="form.password"
                  :type="showPassword ? 'text' : 'password'"
                  class="pbx-input pr-10 font-mono text-xs"
                  autocomplete="new-password"
                />
                <button
                  type="button"
                  class="absolute inset-y-0 right-2 flex items-center text-ink-subtle hover:text-ink"
                  :aria-label="showPassword ? t('common.hide') : t('common.show')"
                  @click="showPassword = !showPassword"
                >
                  <EyeOff v-if="showPassword" class="h-4 w-4" />
                  <Eye v-else class="h-4 w-4" />
                </button>
              </div>
              <button
                type="button"
                class="pbx-btn pbx-btn-secondary shrink-0 text-xs"
                @click="form.password = generateSecurePassword(20)"
              >
                <KeyRound class="h-3.5 w-3.5" />
                {{ t('common.generate') }}
              </button>
            </div>
            <p v-if="editingId != null && hasExistingPassword" class="pbx-hint">{{ t('extensions.fields.sipPasswordHint') }}</p>
          </div>

          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div>
              <label class="pbx-label">{{ t('extensions.fields.callerIdName') }}</label>
              <input v-model="form.callerIdName" type="text" class="pbx-input" />
            </div>
            <div>
              <label class="pbx-label">{{ t('extensions.fields.noAnswerTimeout') }}</label>
              <input v-model.number="form.ringTimeout" type="number" min="5" max="120" class="pbx-input font-mono tabular-nums" />
            </div>
          </div>

          <div>
            <label class="pbx-label">{{ t('extensions.fields.callerIdNumber') }}</label>
            <input
              v-model="form.callerIdNumber"
              type="text"
              class="pbx-input font-mono tabular-nums"
              :placeholder="t('extensions.fields.callerIdNumberPlaceholder')"
            />
            <p class="pbx-hint">{{ t('extensions.fields.callerIdNumberHint') }}</p>
          </div>

          <label class="flex items-center gap-2.5 text-sm text-ink">
            <input v-model="form.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('extensions.fields.enabled') }}
          </label>
        </div>

        <!-- BLF & Pickup -->
        <div v-show="activeTab === 'blf'" class="space-y-4">
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div>
              <label class="pbx-label">{{ t('extensions.fields.callGroup') }}</label>
              <input v-model="form.callGroup" type="text" class="pbx-input font-mono" placeholder="1" />
            </div>
            <div>
              <label class="pbx-label">{{ t('extensions.fields.pickupGroup') }}</label>
              <input v-model="form.pickupGroup" type="text" class="pbx-input font-mono" placeholder="1" />
            </div>
          </div>
          <div>
            <label class="pbx-label">{{ t('common.description') }}</label>
            <textarea v-model="form.notes" rows="3" class="pbx-input" />
          </div>
        </div>

        <!-- DND & Forwards -->
        <div v-show="activeTab === 'forwarding'" class="space-y-4">
          <label class="flex items-center gap-2.5 text-sm text-ink">
            <input v-model="form.dndEnabled" type="checkbox" class="h-4 w-4 accent-amber-600" />
            {{ t('extensions.fields.dndEnabled') }}
          </label>

          <div class="space-y-2 rounded-lg border border-line bg-canvas p-3.5">
            <label class="flex items-center gap-2 text-xs font-medium text-ink">
              <input v-model="cfAllEnabled" type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" />
              {{ t('extensions.fields.callForwardAll') }}
            </label>
            <DestinationPicker v-if="cfAllEnabled" v-model="form.cfUnconditional" compact />
          </div>

          <div class="space-y-2 rounded-lg border border-line bg-canvas p-3.5">
            <label class="flex items-center gap-2 text-xs font-medium text-ink">
              <input v-model="cfBusyEnabled" type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" />
              {{ t('extensions.fields.callForwardBusy') }}
            </label>
            <DestinationPicker v-if="cfBusyEnabled" v-model="form.cfBusy" compact />
          </div>

          <div class="space-y-2 rounded-lg border border-line bg-canvas p-3.5">
            <label class="flex items-center gap-2 text-xs font-medium text-ink">
              <input v-model="cfNoAnswerEnabled" type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" />
              {{ t('extensions.fields.callForwardNoAnswer') }}
            </label>
            <DestinationPicker v-if="cfNoAnswerEnabled" v-model="form.cfNoAnswer" compact />
          </div>
        </div>

        <!-- Voicemail -->
        <div v-show="activeTab === 'voicemail'" class="space-y-4">
          <label class="flex items-center gap-2.5 text-sm text-ink">
            <input v-model="form.voicemailEnabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('extensions.fields.voicemailEnabled') }}
          </label>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <div>
              <label class="pbx-label">{{ t('extensions.fields.voicemailPin') }}</label>
              <div class="flex gap-2">
                <input v-model="form.voicemailPin" type="text" class="pbx-input font-mono tabular-nums" autocomplete="off" />
                <button
                  type="button"
                  class="pbx-btn pbx-btn-secondary shrink-0 text-xs"
                  @click="form.voicemailPin = generateNumericPin(6)"
                >
                  {{ t('common.generate') }}
                </button>
              </div>
              <p v-if="editingId != null && hasExistingVoicemailPin" class="pbx-hint">{{ t('extensions.fields.voicemailPinHint') }}</p>
            </div>
            <div>
              <label class="pbx-label">{{ t('extensions.fields.email') }}</label>
              <input v-model="form.voicemailEmail" type="email" class="pbx-input" />
            </div>
          </div>
          <label class="flex items-center gap-2.5 text-sm text-ink">
            <input v-model="form.voicemailAttach" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('extensions.fields.voicemailAttachAudio') }}
          </label>
        </div>

        <!-- Credentials -->
        <div v-show="activeTab === 'credentials'" class="space-y-4">
          <div v-if="editingId == null" class="rounded-lg border border-line bg-subtle p-4 text-sm text-ink-muted">
            {{ t('extensions.credentials.saveFirst') }}
          </div>
          <template v-else>
            <div class="rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300">
              {{ t('extensions.credentials.warning') }}
            </div>
            <div v-if="!credentials">
              <button
                type="button"
                class="pbx-btn pbx-btn-secondary"
                :disabled="credentialsLoading"
                @click="loadCredentials"
              >
                <KeyRound class="h-4 w-4" />
                {{ t('extensions.credentials.loadBtn') }}
              </button>
            </div>
            <dl v-else class="divide-y divide-line rounded-lg border border-line bg-canvas">
              <div
                v-for="row in credentialRows"
                :key="row.label"
                class="flex items-center justify-between gap-3 px-4 py-2.5"
              >
                <dt class="text-xs font-medium text-ink-muted">{{ row.label }}</dt>
                <dd class="flex min-w-0 items-center gap-2">
                  <span class="truncate font-mono text-xs text-ink tabular-nums">{{ row.value || '—' }}</span>
                  <button
                    v-if="row.value"
                    type="button"
                    class="rounded p-1 text-ink-subtle hover:bg-subtle hover:text-ink"
                    :aria-label="t('common.copy')"
                    @click="copyText(row.value)"
                  >
                    <Copy class="h-3.5 w-3.5" />
                  </button>
                </dd>
              </div>
            </dl>
          </template>
        </div>
      </form>

      <template #footer>
        <div class="flex items-center justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="drawerOpen = false">
            {{ t('common.cancel') }}
          </button>
          <button type="submit" form="ext-form" class="pbx-btn pbx-btn-primary" :disabled="saving">
            {{ t('common.save') }}
          </button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
