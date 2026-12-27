<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  Copy,
  Download,
  FileCode2,
  KeyRound,
  Pencil,
  Plus,
  RefreshCw,
  Save,
  ShieldCheck,
  Smartphone,
  Trash2,
  Upload,
} from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useAuthStore } from '@/stores/auth'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import StatusBadge from '@/components/common/StatusBadge.vue'
import TlsAcmeTab from '@/components/settings/TlsAcmeTab.vue'
import { createPasskeyCredential, isWebAuthnSupported, WebAuthnClientError } from '@/utils/webauthn'
import type {
  ConfigPreview,
  PasskeyItem,
  PbxSettings,
  SystemDiagnostics,
  TotpSetupResponse,
  TwoFactorStatus,
} from '@/types/pbx'

type SettingsTab = 'network' | 'tls' | 'config' | 'diagnostics' | 'backup' | 'security'

const { t, locale } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const tab = ref<SettingsTab>('network')
const saving = ref(false)
const detectingIp = ref(false)
const applying = ref(false)
const downloadingBackup = ref(false)

const settings = reactive<PbxSettings>({
  sipUdpPort: 5060,
  sipTcpPort: 5060,
  sipTlsPort: 5061,
  sipUdpEnabled: true,
  sipTcpEnabled: true,
  sipTlsEnabled: true,
  rtpStart: 10000,
  rtpEnd: 10199,
  localNets: '10.0.0.0/8,172.16.0.0/12,192.168.0.0/16',
  externalIp: '',
  stunServer: 'stun.l.google.com:19302',
  pbxDomain: '',
  autoApply: true,
  timezone: 'Europe/Berlin',
})

const tcpTlsPortConflict = computed(
  () => settings.sipTcpEnabled && settings.sipTlsEnabled && settings.sipTcpPort === settings.sipTlsPort,
)

const allSipTransportsDisabled = computed(
  () => !settings.sipUdpEnabled && !settings.sipTcpEnabled && !settings.sipTlsEnabled,
)

const configPreview = ref<ConfigPreview | null>(null)
const selectedFilename = ref('')
const activePreviewFile = computed(() =>
  configPreview.value?.files.find((f) => f.name === selectedFilename.value) ??
  configPreview.value?.files[0] ??
  null,
)

const diagnostics = ref<SystemDiagnostics | null>(null)
const restoreFile = ref<File | null>(null)
const restoring = ref(false)

const pwForm = reactive({
  currentPassword: '',
  newPassword: '',
  confirmPassword: '',
})

// Security / 2FA state
const twoFactorStatus = ref<TwoFactorStatus | null>(null)
const loadingSecurity = ref(false)
const totpSetupData = ref<TotpSetupResponse | null>(null)
const totpConfirmCode = ref('')
const recoveryCodesOnce = ref<string[]>([])
const totpBusy = ref(false)
const disableTotpPassword = ref('')
const showDisableTotp = ref(false)
const regenPassword = ref('')
const showRegenCodes = ref(false)

const passkeySupported = computed(() => isWebAuthnSupported())
const newPasskeyName = ref('')
const passkeyBusy = ref(false)
const editingPasskeyId = ref<number | null>(null)
const editingPasskeyName = ref('')
const deletingPasskeyId = ref<number | null>(null)
const deletePasskeyPassword = ref('')

const qrSize = computed(() => totpSetupData.value?.qrModules.length ?? 0)
const qrCells = computed(() => {
  const rows = totpSetupData.value?.qrModules ?? []
  const cells: Array<{ x: number; y: number }> = []
  for (let y = 0; y < rows.length; y++) {
    const row = rows[y] ?? ''
    for (let x = 0; x < row.length; x++) {
      if (row[x] === '1') cells.push({ x, y })
    }
  }
  return cells
})

function formatAlg(alg: number): string {
  if (alg === -7) return 'ES256'
  if (alg === -8) return 'EdDSA'
  if (alg === -257) return 'RS256'
  return `COSE ${alg}`
}

function formatDate(iso?: string | null): string {
  if (!iso) return t('settings.security.passkeys.neverUsed')
  const parsed = new Date(iso)
  if (Number.isNaN(parsed.getTime())) return iso
  return new Intl.DateTimeFormat(locale.value === 'de' ? 'de-DE' : 'en-US', {
    dateStyle: 'medium',
    timeStyle: 'short',
  }).format(parsed)
}

async function copyText(text: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text)
    toast.success(t('common.copied'))
  } catch {
    toast.error(t('common.unknownError'))
  }
}

function downloadRecoveryCodes(): void {
  const content = [
    'SimplePBX Recovery Codes',
    'Keep these codes in a safe place. Each code can only be used once.',
    '',
    ...recoveryCodesOnce.value,
    '',
  ].join('\n')
  const blob = new Blob([content], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = 'simplepbx-recovery-codes.txt'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}

async function loadSettings(): Promise<void> {
  try {
    const data = await pbxApi.getSettings()
    Object.assign(settings, data)
    live.applyConfigStatus({
      dirty: Boolean(data.configDirty),
      autoApply: data.autoApply,
      lastAppliedAt: data.lastAppliedAt,
    })
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  }
}

async function detectServerIp(): Promise<void> {
  detectingIp.value = true
  try {
    const res = await pbxApi.detectExternalIp()
    if (res.externalIp) {
      settings.externalIp = res.externalIp
      toast.success(t('auth.externalIpDetected', { source: res.source || 'lookup' }))
    } else {
      toast.warning(t('auth.externalIpNotDetected'))
    }
  } catch {
    toast.warning(t('auth.externalIpNotDetected'))
  } finally {
    detectingIp.value = false
  }
}

async function saveSettings(): Promise<void> {
  if (tcpTlsPortConflict.value) {
    toast.warning(t('settings.network.tcpTlsPortConflict'))
    return
  }
  saving.value = true
  try {
    const saved = await pbxApi.updateSettings({
      sipUdpPort: settings.sipUdpPort,
      sipTcpPort: settings.sipTcpPort,
      sipTlsPort: settings.sipTlsPort,
      sipUdpEnabled: settings.sipUdpEnabled,
      sipTcpEnabled: settings.sipTcpEnabled,
      sipTlsEnabled: settings.sipTlsEnabled,
      rtpStart: settings.rtpStart,
      rtpEnd: settings.rtpEnd,
      localNets: settings.localNets.trim(),
      externalIp: settings.externalIp.trim(),
      stunServer: settings.stunServer.trim(),
      pbxDomain: settings.pbxDomain.trim(),
      autoApply: settings.autoApply,
      timezone: settings.timezone.trim() || 'Europe/Berlin',
    })
    Object.assign(settings, saved)
    toast.success(t('common.saveSuccess'))
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function loadConfigPreview(): Promise<void> {
  try {
    const preview = await pbxApi.getConfigPreview()
    configPreview.value = preview
    if (preview.files.length > 0 && !selectedFilename.value) {
      selectedFilename.value = preview.files[0]?.name ?? ''
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  }
}

async function applyConfigNow(): Promise<void> {
  applying.value = true
  try {
    await live.applyConfig()
    toast.success(t('topbar.applySuccess'))
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('topbar.applyFailed'))
  } finally {
    applying.value = false
  }
}

async function loadDiagnostics(): Promise<void> {
  try {
    diagnostics.value = await pbxApi.getDiagnostics()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  }
}

async function loadTwoFactorStatus(): Promise<void> {
  loadingSecurity.value = true
  try {
    twoFactorStatus.value = await pbxApi.getTwoFactorStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loadingSecurity.value = false
  }
}

function onSelectTab(next: SettingsTab): void {
  tab.value = next
  if (next === 'config') void loadConfigPreview()
  if (next === 'diagnostics') void loadDiagnostics()
  if (next === 'security') void loadTwoFactorStatus()
}

async function startTotpSetup(): Promise<void> {
  totpBusy.value = true
  try {
    totpSetupData.value = await pbxApi.setupTotp()
    totpConfirmCode.value = ''
    recoveryCodesOnce.value = []
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  } finally {
    totpBusy.value = false
  }
}

async function confirmTotpEnable(): Promise<void> {
  totpBusy.value = true
  try {
    const res = await pbxApi.enableTotp(totpConfirmCode.value.trim())
    recoveryCodesOnce.value = res.recoveryCodes
    totpSetupData.value = null
    totpConfirmCode.value = ''
    toast.success(t('settings.security.totp.enableSuccess'))
    await loadTwoFactorStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    totpBusy.value = false
  }
}

async function submitDisableTotp(): Promise<void> {
  totpBusy.value = true
  try {
    await pbxApi.disableTotp(disableTotpPassword.value)
    disableTotpPassword.value = ''
    showDisableTotp.value = false
    recoveryCodesOnce.value = []
    toast.success(t('settings.security.totp.disableSuccess'))
    await loadTwoFactorStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    totpBusy.value = false
  }
}

async function submitRegenerateCodes(): Promise<void> {
  totpBusy.value = true
  try {
    const res = await pbxApi.regenerateRecoveryCodes(regenPassword.value)
    recoveryCodesOnce.value = res.recoveryCodes
    regenPassword.value = ''
    showRegenCodes.value = false
    toast.success(t('settings.security.recovery.regenerated'))
    await loadTwoFactorStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    totpBusy.value = false
  }
}

async function registerPasskey(): Promise<void> {
  if (!passkeySupported.value) {
    toast.error(t('auth.passkey.unsupported'))
    return
  }
  const label = newPasskeyName.value.trim() || 'Passkey'
  passkeyBusy.value = true
  try {
    const options = await pbxApi.getPasskeyRegisterOptions(label)
    const credential = await createPasskeyCredential(options.publicKey)
    await pbxApi.verifyPasskeyRegister({
      challengeId: options.challengeId,
      name: label,
      credential,
    })
    newPasskeyName.value = ''
    toast.success(t('settings.security.passkeys.registerSuccess'))
    await Promise.all([loadTwoFactorStatus(), auth.fetchStatus(true)])
  } catch (err) {
    if (err instanceof WebAuthnClientError) {
      if (err.code === 'PASSKEY_CANCELLED') toast.info(t('auth.passkey.cancelled'))
      else if (err.code === 'PASSKEY_ALREADY_REGISTERED') toast.warning(t('settings.security.passkeys.alreadyRegistered'))
      else if (err.code === 'PASSKEY_UNSUPPORTED') toast.error(t('auth.passkey.unsupported'))
      else toast.error(t('auth.passkey.failed'))
    } else {
      toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
    }
  } finally {
    passkeyBusy.value = false
  }
}

function startRenamePasskey(pk: PasskeyItem): void {
  editingPasskeyId.value = pk.id
  editingPasskeyName.value = pk.name
}

async function savePasskeyRename(id: number): Promise<void> {
  if (!editingPasskeyName.value.trim()) return
  passkeyBusy.value = true
  try {
    await pbxApi.renamePasskey(id, editingPasskeyName.value.trim())
    editingPasskeyId.value = null
    toast.success(t('common.saveSuccess'))
    await loadTwoFactorStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    passkeyBusy.value = false
  }
}

function startDeletePasskey(pk: PasskeyItem): void {
  deletingPasskeyId.value = pk.id
  deletePasskeyPassword.value = ''
}

async function confirmDeletePasskey(id: number): Promise<void> {
  passkeyBusy.value = true
  try {
    await pbxApi.deletePasskey(id, deletePasskeyPassword.value)
    deletingPasskeyId.value = null
    deletePasskeyPassword.value = ''
    toast.success(t('common.deleteSuccess'))
    await Promise.all([loadTwoFactorStatus(), auth.fetchStatus(true)])
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  } finally {
    passkeyBusy.value = false
  }
}

async function downloadConfigArchive(): Promise<void> {
  try {
    await pbxApi.downloadConfigArchive()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}

async function triggerBackupDownload(): Promise<void> {
  downloadingBackup.value = true
  try {
    await pbxApi.downloadBackup()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  } finally {
    downloadingBackup.value = false
  }
}

function onRestoreFileChange(event: Event): void {
  const input = event.target as HTMLInputElement
  restoreFile.value = input.files?.[0] ?? null
}

async function submitRestore(): Promise<void> {
  if (!restoreFile.value) return
  const ok = await confirm({
    title: t('settings.backup.restoreConfirmTitle'),
    message: t('settings.backup.restoreConfirmMessage', { name: restoreFile.value.name }),
    confirmLabel: t('settings.backup.restoreBtn'),
    danger: true,
  })
  if (!ok) return
  restoring.value = true
  try {
    await pbxApi.restoreBackup(restoreFile.value)
    toast.success(t('settings.backup.restoreSuccess'))
    restoreFile.value = null
    await auth.fetchStatus(true)
    if (!auth.authenticated) {
      live.disconnect()
      void router.replace({ name: auth.setupRequired ? 'setup' : 'login' })
      return
    }
    await Promise.all([
      pbx.loadReferenceData(true),
      live.refreshInitial(),
      live.refreshConfigStatus(),
      loadSettings(),
    ])
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('settings.backup.restoreFailed'))
  } finally {
    restoring.value = false
  }
}

async function submitPassword(): Promise<void> {
  if (pwForm.newPassword.length < 8) {
    toast.warning(t('auth.passwordMinLength'))
    return
  }
  if (pwForm.newPassword !== pwForm.confirmPassword) {
    toast.warning(t('auth.passwordMismatch'))
    return
  }
  saving.value = true
  try {
    await pbxApi.changePassword({
      currentPassword: pwForm.currentPassword,
      newPassword: pwForm.newPassword,
    })
    toast.success(t('settings.password.success'))
    pwForm.currentPassword = ''
    pwForm.newPassword = ''
    pwForm.confirmPassword = ''
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

onMounted(() => {
  void loadSettings()
})
</script>

<template>
  <div class="space-y-6">
    <header>
      <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('settings.title') }}</h1>
      <p class="mt-1 text-sm text-ink-muted">{{ t('settings.subtitle') }}</p>
    </header>

    <div class="flex gap-1 overflow-x-auto border-b border-line pb-2">
      <button
        v-for="item in [
          { id: 'network', label: t('settings.tabs.network') },
          { id: 'tls', label: t('settings.tabs.tls') },
          { id: 'config', label: t('settings.tabs.config') },
          { id: 'diagnostics', label: t('settings.tabs.diagnostics') },
          { id: 'backup', label: t('settings.tabs.backup') },
          { id: 'security', label: t('settings.tabs.security') },
        ]"
        :key="item.id"
        type="button"
        class="rounded-md px-3 py-1.5 text-sm font-medium whitespace-nowrap transition-colors"
        :class="tab === item.id ? 'bg-subtle text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink'"
        @click="onSelectTab(item.id as SettingsTab)"
      >
        {{ item.label }}
      </button>
    </div>

    <!-- Network & NAT -->
    <form v-if="tab === 'network'" class="pbx-card space-y-5 p-6" @submit.prevent="saveSettings">
      <div
        v-if="!settings.externalIp.trim()"
        role="alert"
        class="rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
      >
        {{ t('settings.network.externalIpMissingWarning') }}
      </div>
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div>
          <label class="pbx-label">{{ t('settings.network.externalIp') }}</label>
          <div class="flex gap-2">
            <input
              v-model="settings.externalIp"
              type="text"
              class="pbx-input flex-1 font-mono tabular-nums"
              placeholder="203.0.113.10"
            />
            <button
              type="button"
              class="pbx-btn pbx-btn-secondary shrink-0 px-3 text-xs"
              :disabled="detectingIp"
              @click="detectServerIp"
            >
              <RefreshCw class="h-3.5 w-3.5 shrink-0" :class="detectingIp ? 'animate-spin' : ''" />
              {{ t('auth.redetectIp') }}
            </button>
          </div>
          <p class="pbx-hint">{{ t('settings.network.externalIpHint') }}</p>
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.network.sipDomain') }}</label>
          <input v-model="settings.pbxDomain" type="text" class="pbx-input font-mono" />
          <p class="pbx-hint">{{ t('settings.network.sipDomainHint') }}</p>
        </div>
        <div class="sm:col-span-2">
          <label class="pbx-label">{{ t('settings.network.localNetworks') }}</label>
          <input v-model="settings.localNets" type="text" class="pbx-input font-mono text-xs" />
          <p class="pbx-hint">{{ t('settings.network.localNetworksHint') }}</p>
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.network.stunServer') }}</label>
          <input v-model="settings.stunServer" type="text" class="pbx-input font-mono text-xs" />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.network.timezone') }}</label>
          <input v-model="settings.timezone" type="text" class="pbx-input font-mono text-xs" />
        </div>
      </div>

      <div class="space-y-3 border-t border-line pt-4">
        <div>
          <h2 class="text-sm font-medium text-ink">{{ t('settings.network.sipTransportsTitle') }}</h2>
          <p class="pbx-hint mt-0.5">{{ t('settings.network.sipTransportsHint') }}</p>
        </div>
        <div class="grid grid-cols-1 gap-3 sm:grid-cols-3">
          <div
            class="rounded-lg border border-line bg-subtle/40 p-3.5 transition-opacity"
            :class="!settings.sipUdpEnabled ? 'opacity-60' : ''"
          >
            <label class="flex cursor-pointer items-center gap-2 text-sm font-medium text-ink">
              <input v-model="settings.sipUdpEnabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
              <span>{{ t('settings.network.sipUdpLabel') }}</span>
            </label>
            <div class="mt-3">
              <label for="sip-udp-port" class="pbx-label text-xs">{{ t('settings.network.sipUdpPort') }}</label>
              <input
                id="sip-udp-port"
                v-model.number="settings.sipUdpPort"
                type="number"
                min="1024"
                max="65535"
                :disabled="!settings.sipUdpEnabled"
                class="pbx-input font-mono tabular-nums disabled:cursor-not-allowed disabled:opacity-50"
              />
            </div>
          </div>

          <div
            class="rounded-lg border border-line bg-subtle/40 p-3.5 transition-opacity"
            :class="!settings.sipTcpEnabled ? 'opacity-60' : ''"
          >
            <label class="flex cursor-pointer items-center gap-2 text-sm font-medium text-ink">
              <input v-model="settings.sipTcpEnabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
              <span>{{ t('settings.network.sipTcpLabel') }}</span>
            </label>
            <div class="mt-3">
              <label for="sip-tcp-port" class="pbx-label text-xs">{{ t('settings.network.sipTcpPort') }}</label>
              <input
                id="sip-tcp-port"
                v-model.number="settings.sipTcpPort"
                type="number"
                min="1024"
                max="65535"
                :disabled="!settings.sipTcpEnabled"
                class="pbx-input font-mono tabular-nums disabled:cursor-not-allowed disabled:opacity-50"
              />
            </div>
          </div>

          <div
            class="rounded-lg border border-line bg-subtle/40 p-3.5 transition-opacity"
            :class="!settings.sipTlsEnabled ? 'opacity-60' : ''"
          >
            <div class="flex items-center justify-between gap-2">
              <label class="flex cursor-pointer items-center gap-2 text-sm font-medium text-ink">
                <input v-model="settings.sipTlsEnabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
                <span>{{ t('settings.network.sipTlsLabel') }}</span>
              </label>
              <span class="rounded-full bg-emerald-50 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:bg-emerald-500/15 dark:text-emerald-300">
                {{ t('settings.network.recommended') }}
              </span>
            </div>
            <div class="mt-3">
              <label for="sip-tls-port" class="pbx-label text-xs">{{ t('settings.network.sipTlsPort') }}</label>
              <input
                id="sip-tls-port"
                v-model.number="settings.sipTlsPort"
                type="number"
                min="1024"
                max="65535"
                :disabled="!settings.sipTlsEnabled"
                class="pbx-input font-mono tabular-nums disabled:cursor-not-allowed disabled:opacity-50"
              />
            </div>
          </div>
        </div>
        <p v-if="tcpTlsPortConflict" role="alert" class="text-xs text-rose-600 dark:text-rose-400">
          {{ t('settings.network.tcpTlsPortConflict') }}
        </p>
        <p v-if="allSipTransportsDisabled" role="status" class="text-xs text-amber-700 dark:text-amber-300">
          {{ t('settings.network.allSipTransportsDisabled') }}
        </p>
      </div>

      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div>
          <label for="rtp-port-start" class="pbx-label">{{ t('settings.network.rtpPortStart') }}</label>
          <input id="rtp-port-start" v-model.number="settings.rtpStart" type="number" class="pbx-input font-mono tabular-nums" />
        </div>
        <div>
          <label for="rtp-port-end" class="pbx-label">{{ t('settings.network.rtpPortEnd') }}</label>
          <input id="rtp-port-end" v-model.number="settings.rtpEnd" type="number" class="pbx-input font-mono tabular-nums" />
        </div>
      </div>
      <p class="text-xs text-ink-subtle">{{ t('settings.network.sipPortRestartNote') }}</p>

      <div class="border-t border-line pt-4">
        <label class="flex items-start gap-2.5">
          <input v-model="settings.autoApply" type="checkbox" class="mt-0.5 h-4 w-4 accent-emerald-600" />
          <span>
            <span class="block text-sm font-medium text-ink">{{ t('settings.network.autoApply') }}</span>
            <span class="block text-xs text-ink-subtle">{{ t('settings.network.autoApplyHint') }}</span>
          </span>
        </label>
      </div>

      <div class="flex justify-end border-t border-line pt-4">
        <button type="submit" class="pbx-btn pbx-btn-primary" :disabled="saving">
          <Save class="h-4 w-4 shrink-0" />
          {{ t('common.save') }}
        </button>
      </div>
    </form>

    <!-- TLS & ACME Certificate -->
    <TlsAcmeTab v-else-if="tab === 'tls'" :default-domain="settings.pbxDomain" />

    <!-- Config Preview -->
    <section v-else-if="tab === 'config'" class="space-y-4">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 class="text-sm font-semibold text-ink">{{ t('settings.config.title') }}</h2>
          <p class="text-xs text-ink-muted">{{ t('settings.config.subtitle') }}</p>
          <p class="mt-0.5 text-xs text-ink-subtle">{{ t('settings.config.redactedNote') }}</p>
        </div>
        <div class="flex flex-wrap items-center gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" @click="loadConfigPreview">
            <RefreshCw class="h-3.5 w-3.5 shrink-0" />
            {{ t('common.refresh') }}
          </button>
          <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" @click="downloadConfigArchive">
            <Download class="h-3.5 w-3.5 shrink-0" />
            {{ t('settings.config.exportArchive') }}
          </button>
          <button type="button" class="pbx-btn pbx-btn-primary h-8 text-xs" :disabled="applying" @click="applyConfigNow">
            <RefreshCw class="h-3.5 w-3.5 shrink-0" :class="applying ? 'animate-spin' : ''" />
            {{ t('settings.config.applyNow') }}
          </button>
        </div>
      </div>

      <div v-if="!configPreview?.files?.length" class="pbx-card p-8 text-center text-sm text-ink-muted">
        {{ t('settings.config.empty') }}
      </div>
      <div v-else class="pbx-card grid min-h-[420px] grid-cols-1 overflow-hidden md:grid-cols-4">
        <ul class="divide-y divide-line border-b border-line bg-canvas md:border-r md:border-b-0">
          <li v-for="file in configPreview.files" :key="file.name">
            <button
              type="button"
              class="flex w-full items-center gap-2 px-4 py-2.5 text-left font-mono text-xs transition-colors"
              :class="
                activePreviewFile?.name === file.name
                  ? 'bg-surface font-semibold text-emerald-700 dark:text-emerald-400'
                  : 'text-ink-muted hover:bg-subtle hover:text-ink'
              "
              @click="selectedFilename = file.name"
            >
              <FileCode2 class="h-3.5 w-3.5 shrink-0" />
              <span class="truncate">{{ file.name }}</span>
            </button>
          </li>
        </ul>
        <div class="overflow-x-auto bg-zinc-950 p-4 text-zinc-100 md:col-span-3">
          <pre class="font-mono text-xs leading-5"><code>{{ activePreviewFile?.content }}</code></pre>
        </div>
      </div>
    </section>

    <!-- Diagnostics -->
    <section v-else-if="tab === 'diagnostics'" class="space-y-4">
      <div class="flex items-center justify-between">
        <h2 class="text-sm font-semibold text-ink">{{ t('settings.diagnostics.title') }}</h2>
        <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" @click="loadDiagnostics">
          <RefreshCw class="h-3.5 w-3.5 shrink-0" />
          {{ t('common.refresh') }}
        </button>
      </div>

      <template v-if="diagnostics">
        <div class="pbx-card grid grid-cols-1 divide-y divide-line sm:grid-cols-3 sm:divide-x sm:divide-y-0">
          <div class="px-5 py-4">
            <p class="text-xs text-ink-muted">{{ t('settings.diagnostics.amiStatus') }}</p>
            <div class="mt-1.5">
              <StatusBadge
                :label="diagnostics.amiConnected ? t('status.connected') : t('status.disconnected')"
                :tone="diagnostics.amiConnected ? 'emerald' : 'rose'"
                dot
              />
            </div>
          </div>
          <div class="px-5 py-4">
            <p class="text-xs text-ink-muted">{{ t('settings.diagnostics.asteriskVersion') }}</p>
            <p class="mt-1.5 font-mono text-sm font-medium text-ink">{{ diagnostics.asteriskVersion || '—' }}</p>
          </div>
          <div class="px-5 py-4">
            <p class="text-xs text-ink-muted">{{ t('settings.diagnostics.uptime') }}</p>
            <p class="mt-1.5 font-mono text-sm font-medium text-ink tabular-nums">{{ diagnostics.uptime || '—' }}</p>
          </div>
        </div>

        <div class="grid grid-cols-1 gap-4">
          <div v-if="diagnostics.pjsipEndpointsSummary" class="pbx-card overflow-hidden">
            <div class="border-b border-line px-4 py-2.5 text-xs font-semibold text-ink">{{ t('settings.diagnostics.pjsipEndpoints') }}</div>
            <pre class="overflow-x-auto bg-zinc-950 p-4 font-mono text-xs leading-5 text-zinc-100">{{ diagnostics.pjsipEndpointsSummary }}</pre>
          </div>
          <div v-if="diagnostics.pjsipRegistrationsSummary" class="pbx-card overflow-hidden">
            <div class="border-b border-line px-4 py-2.5 text-xs font-semibold text-ink">{{ t('settings.diagnostics.pjsipRegistrations') }}</div>
            <pre class="overflow-x-auto bg-zinc-950 p-4 font-mono text-xs leading-5 text-zinc-100">{{ diagnostics.pjsipRegistrationsSummary }}</pre>
          </div>
          <div v-if="diagnostics.modulesSummary" class="pbx-card overflow-hidden">
            <div class="border-b border-line px-4 py-2.5 text-xs font-semibold text-ink">{{ t('settings.diagnostics.modules') }}</div>
            <pre class="overflow-x-auto bg-zinc-950 p-4 font-mono text-xs leading-5 text-zinc-100">{{ diagnostics.modulesSummary }}</pre>
          </div>
        </div>
      </template>
    </section>

    <!-- Backup & Restore -->
    <section v-else-if="tab === 'backup'" class="grid grid-cols-1 gap-6 md:grid-cols-2">
      <div class="pbx-card flex flex-col justify-between p-6">
        <div>
          <h2 class="text-sm font-semibold text-ink">{{ t('settings.backup.downloadTitle') }}</h2>
          <p class="mt-1.5 text-sm leading-relaxed text-ink-muted">{{ t('settings.backup.downloadBody') }}</p>
        </div>
        <div class="mt-5">
          <button type="button" class="pbx-btn pbx-btn-primary" :disabled="downloadingBackup" @click="triggerBackupDownload">
            <Download class="h-4 w-4 shrink-0" />
            {{ t('settings.backup.downloadBtn') }}
          </button>
        </div>
      </div>

      <div class="pbx-card flex flex-col justify-between p-6">
        <div>
          <h2 class="text-sm font-semibold text-ink">{{ t('settings.backup.restoreTitle') }}</h2>
          <p class="mt-1.5 text-sm leading-relaxed text-ink-muted">{{ t('settings.backup.restoreBody') }}</p>
          <input
            type="file"
            accept=".tar.gz,.tgz"
            class="pbx-input mt-4 text-xs"
            @change="onRestoreFileChange"
          />
        </div>
        <div class="mt-5">
          <button
            type="button"
            class="pbx-btn pbx-btn-danger"
            :disabled="!restoreFile || restoring"
            @click="submitRestore"
          >
            <Upload class="h-4 w-4 shrink-0" />
            {{ t('settings.backup.restoreBtn') }}
          </button>
        </div>
      </div>
    </section>

    <!-- Security: TOTP, Recovery Codes, Passkeys, Password -->
    <section v-else class="max-w-2xl space-y-6">
      <!-- Authenticator App (TOTP) -->
      <div class="pbx-card space-y-4 p-6">
        <div class="flex flex-wrap items-start justify-between gap-3">
          <div class="flex items-start gap-2.5">
            <Smartphone class="mt-0.5 h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
            <div>
              <h2 class="text-sm font-semibold text-ink">{{ t('settings.security.totp.title') }}</h2>
              <p class="mt-0.5 text-xs text-ink-muted">{{ t('settings.security.totp.subtitle') }}</p>
            </div>
          </div>
          <StatusBadge
            :label="twoFactorStatus?.totpEnabled ? t('common.enabled') : t('common.disabled')"
            :tone="twoFactorStatus?.totpEnabled ? 'emerald' : 'zinc'"
            dot
          />
        </div>

        <p v-if="loadingSecurity && !twoFactorStatus" class="text-xs text-ink-muted">{{ t('app.loading') }}</p>

        <!-- Start TOTP setup -->
        <div v-else-if="!twoFactorStatus?.totpEnabled && !totpSetupData" class="pt-1">
          <button type="button" class="pbx-btn pbx-btn-primary h-9 text-xs" :disabled="totpBusy" @click="startTotpSetup">
            <Plus class="h-4 w-4 shrink-0" />
            <span>{{ t('settings.security.totp.setupBtn') }}</span>
          </button>
        </div>

        <!-- TOTP QR Code Setup Flow -->
        <div v-if="totpSetupData" class="space-y-4 border-t border-line pt-4">
          <div class="flex flex-col gap-5 sm:flex-row sm:items-start">
            <div class="shrink-0 self-start rounded-lg border border-line bg-white p-3">
              <svg
                v-if="qrSize > 0"
                width="176"
                height="176"
                :viewBox="`0 0 ${qrSize} ${qrSize}`"
                shape-rendering="crispEdges"
                role="img"
                :aria-label="t('settings.security.totp.qrAlt')"
              >
                <rect :width="qrSize" :height="qrSize" fill="#ffffff" />
                <rect
                  v-for="(cell, idx) in qrCells"
                  :key="idx"
                  :x="cell.x"
                  :y="cell.y"
                  width="1"
                  height="1"
                  fill="#09090b"
                />
              </svg>
            </div>

            <div class="min-w-0 flex-1 space-y-3">
              <p class="text-xs leading-relaxed text-ink-muted">{{ t('settings.security.totp.scanHint') }}</p>

              <div>
                <label class="pbx-label text-xs">{{ t('settings.security.totp.manualKey') }}</label>
                <div class="flex items-center gap-2">
                  <code class="min-w-0 flex-1 truncate rounded-md border border-line bg-subtle px-2.5 py-1.5 font-mono text-xs text-ink">
                    {{ totpSetupData.secret }}
                  </code>
                  <button
                    type="button"
                    class="pbx-btn pbx-btn-secondary h-8 w-8 shrink-0 p-0"
                    :title="t('common.copy')"
                    :aria-label="t('common.copy')"
                    @click="copyText(totpSetupData.secret)"
                  >
                    <Copy class="h-3.5 w-3.5 shrink-0" />
                  </button>
                </div>
              </div>

              <form class="flex flex-wrap items-end gap-2" @submit.prevent="confirmTotpEnable">
                <div class="min-w-[160px] flex-1">
                  <label for="totp-confirm-code" class="pbx-label text-xs">{{ t('settings.security.totp.confirmLabel') }}</label>
                  <input
                    id="totp-confirm-code"
                    v-model="totpConfirmCode"
                    type="text"
                    inputmode="numeric"
                    autocomplete="one-time-code"
                    maxlength="10"
                    class="pbx-input font-mono tracking-widest tabular-nums"
                    placeholder="000000"
                    required
                  />
                </div>
                <button type="submit" class="pbx-btn pbx-btn-primary h-9 text-xs" :disabled="totpBusy">
                  {{ t('settings.security.totp.activateBtn') }}
                </button>
                <button
                  type="button"
                  class="pbx-btn pbx-btn-ghost h-9 text-xs"
                  @click="totpSetupData = null; totpConfirmCode = ''"
                >
                  {{ t('common.cancel') }}
                </button>
              </form>
            </div>
          </div>
        </div>

        <!-- One-time Recovery Codes display -->
        <div
          v-if="recoveryCodesOnce.length > 0"
          class="space-y-3 rounded-lg border border-amber-200 bg-amber-50 p-4 dark:border-amber-500/30 dark:bg-amber-500/10"
        >
          <div>
            <h3 class="text-xs font-semibold text-amber-900 dark:text-amber-200">
              {{ t('settings.security.recovery.title') }}
            </h3>
            <p class="mt-0.5 text-xs text-amber-800 dark:text-amber-300">
              {{ t('settings.security.recovery.onceHint') }}
            </p>
          </div>
          <div class="grid grid-cols-2 gap-2 sm:grid-cols-4">
            <code
              v-for="code in recoveryCodesOnce"
              :key="code"
              class="rounded border border-amber-200 bg-surface px-2.5 py-1.5 text-center font-mono text-xs font-medium text-ink dark:border-amber-500/30"
            >
              {{ code }}
            </code>
          </div>
          <div class="flex flex-wrap gap-2">
            <button
              type="button"
              class="pbx-btn pbx-btn-secondary h-8 text-xs"
              @click="copyText(recoveryCodesOnce.join('\n'))"
            >
              <Copy class="h-3.5 w-3.5 shrink-0" />
              <span>{{ t('settings.security.recovery.copyAll') }}</span>
            </button>
            <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" @click="downloadRecoveryCodes">
              <Download class="h-3.5 w-3.5 shrink-0" />
              <span>{{ t('common.download') }}</span>
            </button>
          </div>
        </div>

        <!-- Active TOTP / Recovery management -->
        <div
          v-if="twoFactorStatus?.totpEnabled || (twoFactorStatus?.passkeys.length ?? 0) > 0"
          class="space-y-3 border-t border-line pt-4"
        >
          <div class="flex flex-wrap items-center justify-between gap-2 text-xs text-ink-muted">
            <span>
              {{ t('settings.security.recovery.remaining', { count: twoFactorStatus?.recoveryCodesRemaining ?? 0 }) }}
            </span>
            <div class="flex flex-wrap gap-2">
              <button
                type="button"
                class="pbx-btn pbx-btn-secondary h-8 text-xs"
                @click="showRegenCodes = !showRegenCodes; showDisableTotp = false"
              >
                <RefreshCw class="h-3.5 w-3.5 shrink-0" />
                <span>{{ t('settings.security.recovery.regenerateBtn') }}</span>
              </button>
              <button
                v-if="twoFactorStatus?.totpEnabled"
                type="button"
                class="pbx-btn pbx-btn-secondary h-8 text-xs text-rose-600 dark:text-rose-400"
                @click="showDisableTotp = !showDisableTotp; showRegenCodes = false"
              >
                {{ t('settings.security.totp.disableBtn') }}
              </button>
            </div>
          </div>

          <form
            v-if="showRegenCodes"
            class="flex flex-wrap items-end gap-2 rounded-lg border border-line bg-canvas p-3"
            @submit.prevent="submitRegenerateCodes"
          >
            <div class="min-w-[200px] flex-1">
              <label class="pbx-label text-xs">{{ t('settings.security.confirmPassword') }}</label>
              <input v-model="regenPassword" type="password" class="pbx-input" required autocomplete="current-password" />
            </div>
            <button type="submit" class="pbx-btn pbx-btn-primary h-9 text-xs" :disabled="totpBusy">
              {{ t('common.confirm') }}
            </button>
            <button type="button" class="pbx-btn pbx-btn-ghost h-9 text-xs" @click="showRegenCodes = false; regenPassword = ''">
              {{ t('common.cancel') }}
            </button>
          </form>

          <form
            v-if="showDisableTotp"
            class="flex flex-wrap items-end gap-2 rounded-lg border border-rose-200 bg-rose-50/60 p-3 dark:border-rose-500/30 dark:bg-rose-500/10"
            @submit.prevent="submitDisableTotp"
          >
            <div class="min-w-[200px] flex-1">
              <label class="pbx-label text-xs">{{ t('settings.security.confirmPassword') }}</label>
              <input v-model="disableTotpPassword" type="password" class="pbx-input" required autocomplete="current-password" />
            </div>
            <button type="submit" class="pbx-btn pbx-btn-danger h-9 text-xs" :disabled="totpBusy">
              {{ t('settings.security.totp.disableBtn') }}
            </button>
            <button type="button" class="pbx-btn pbx-btn-ghost h-9 text-xs" @click="showDisableTotp = false; disableTotpPassword = ''">
              {{ t('common.cancel') }}
            </button>
          </form>
        </div>
      </div>

      <!-- Passkeys (WebAuthn / FIDO2) -->
      <div class="pbx-card space-y-4 p-6">
        <div class="flex flex-wrap items-start justify-between gap-3">
          <div class="flex items-start gap-2.5">
            <KeyRound class="mt-0.5 h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
            <div>
              <h2 class="text-sm font-semibold text-ink">{{ t('settings.security.passkeys.title') }}</h2>
              <p class="mt-0.5 text-xs text-ink-muted">{{ t('settings.security.passkeys.subtitle') }}</p>
            </div>
          </div>
          <StatusBadge
            :label="String(twoFactorStatus?.passkeys.length ?? 0)"
            :tone="(twoFactorStatus?.passkeys.length ?? 0) > 0 ? 'emerald' : 'zinc'"
          />
        </div>

        <form v-if="passkeySupported" class="flex flex-wrap items-end gap-2" @submit.prevent="registerPasskey">
          <div class="min-w-[200px] flex-1">
            <label for="new-passkey-name" class="pbx-label text-xs">{{ t('settings.security.passkeys.nameLabel') }}</label>
            <input
              id="new-passkey-name"
              v-model="newPasskeyName"
              type="text"
              class="pbx-input"
              :placeholder="t('settings.security.passkeys.namePlaceholder')"
            />
          </div>
          <button type="submit" class="pbx-btn pbx-btn-primary h-9 text-xs" :disabled="passkeyBusy">
            <Plus class="h-4 w-4 shrink-0" />
            <span>{{ t('settings.security.passkeys.addBtn') }}</span>
          </button>
        </form>
        <p v-else class="text-xs text-amber-700 dark:text-amber-300">
          {{ t('auth.passkey.unsupported') }}
        </p>

        <div v-if="(twoFactorStatus?.passkeys.length ?? 0) === 0" class="rounded-lg border border-dashed border-line px-4 py-5 text-center text-xs text-ink-muted">
          {{ t('settings.security.passkeys.empty') }}
        </div>

        <ul v-else class="divide-y divide-line rounded-lg border border-line">
          <li v-for="pk in twoFactorStatus?.passkeys" :key="pk.id" class="space-y-3 p-3.5">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div v-if="editingPasskeyId === pk.id" class="flex flex-1 items-center gap-2">
                <input v-model="editingPasskeyName" type="text" class="pbx-input h-8 text-xs" />
                <button type="button" class="pbx-btn pbx-btn-primary h-8 px-2.5 text-xs" :disabled="passkeyBusy" @click="savePasskeyRename(pk.id)">
                  {{ t('common.save') }}
                </button>
                <button type="button" class="pbx-btn pbx-btn-ghost h-8 px-2 text-xs" @click="editingPasskeyId = null">
                  {{ t('common.cancel') }}
                </button>
              </div>
              <div v-else class="min-w-0 flex-1">
                <div class="flex flex-wrap items-center gap-2">
                  <span class="truncate text-sm font-medium text-ink">{{ pk.name }}</span>
                  <span class="rounded bg-subtle px-1.5 py-0.5 font-mono text-[11px] text-ink-muted">
                    {{ formatAlg(pk.algorithm) }}
                  </span>
                  <StatusBadge
                    v-if="pk.backedUp || pk.backupEligible"
                    :label="t('settings.security.passkeys.synced')"
                    tone="emerald"
                  />
                </div>
                <p class="mt-0.5 text-xs text-ink-subtle tabular-nums">
                  {{ t('settings.security.passkeys.created') }}: {{ formatDate(pk.createdAt) }}
                  · {{ t('settings.security.passkeys.lastUsed') }}: {{ formatDate(pk.lastUsedAt) }}
                </p>
              </div>

              <div v-if="editingPasskeyId !== pk.id" class="flex items-center gap-1">
                <button
                  type="button"
                  class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
                  :title="t('common.edit')"
                  :aria-label="t('common.edit')"
                  @click="startRenamePasskey(pk)"
                >
                  <Pencil class="h-3.5 w-3.5 shrink-0" />
                </button>
                <button
                  type="button"
                  class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 text-rose-600 dark:text-rose-400"
                  :title="t('common.delete')"
                  :aria-label="t('common.delete')"
                  @click="startDeletePasskey(pk)"
                >
                  <Trash2 class="h-3.5 w-3.5 shrink-0" />
                </button>
              </div>
            </div>

            <form
              v-if="deletingPasskeyId === pk.id"
              class="flex flex-wrap items-end gap-2 rounded-lg border border-rose-200 bg-rose-50/60 p-3 dark:border-rose-500/30 dark:bg-rose-500/10"
              @submit.prevent="confirmDeletePasskey(pk.id)"
            >
              <div class="min-w-[200px] flex-1">
                <label class="pbx-label text-xs">{{ t('settings.security.confirmPassword') }}</label>
                <input v-model="deletePasskeyPassword" type="password" class="pbx-input" required autocomplete="current-password" />
              </div>
              <button type="submit" class="pbx-btn pbx-btn-danger h-9 text-xs" :disabled="passkeyBusy">
                {{ t('common.delete') }}
              </button>
              <button type="button" class="pbx-btn pbx-btn-ghost h-9 text-xs" @click="deletingPasskeyId = null; deletePasskeyPassword = ''">
                {{ t('common.cancel') }}
              </button>
            </form>
          </li>
        </ul>
      </div>

      <!-- Password -->
      <form class="pbx-card max-w-md space-y-4 p-6" @submit.prevent="submitPassword">
        <div class="flex items-center gap-2">
          <ShieldCheck class="h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
          <h2 class="text-sm font-semibold text-ink">{{ t('settings.password.title') }}</h2>
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.password.current') }}</label>
          <input v-model="pwForm.currentPassword" type="password" class="pbx-input" required autocomplete="current-password" />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.password.new') }}</label>
          <input v-model="pwForm.newPassword" type="password" class="pbx-input" minlength="8" required autocomplete="new-password" />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.password.confirm') }}</label>
          <input v-model="pwForm.confirmPassword" type="password" class="pbx-input" minlength="8" required autocomplete="new-password" />
        </div>
        <div class="pt-2">
          <button type="submit" class="pbx-btn pbx-btn-primary" :disabled="saving">
            {{ t('settings.password.submit') }}
          </button>
        </div>
      </form>

      <!-- API Tokens quick link -->
      <div class="pbx-card flex flex-wrap items-center justify-between gap-4 p-5">
        <div class="flex items-start gap-2.5">
          <KeyRound class="mt-0.5 h-4 w-4 shrink-0 text-emerald-600 dark:text-emerald-400" />
          <div>
            <h2 class="text-sm font-semibold text-ink">{{ t('settings.security.apiTokens.title') }}</h2>
            <p class="mt-0.5 text-xs text-ink-muted">{{ t('settings.security.apiTokens.subtitle') }}</p>
          </div>
        </div>
        <div class="flex items-center gap-2">
          <router-link to="/api-docs" class="pbx-btn pbx-btn-secondary h-8 text-xs">
            {{ t('apiTokens.openDocs') }}
          </router-link>
          <router-link to="/api-tokens" class="pbx-btn pbx-btn-primary h-8 text-xs">
            {{ t('settings.security.apiTokens.manageBtn') }}
          </router-link>
        </div>
      </div>
    </section>
  </div>
</template>
