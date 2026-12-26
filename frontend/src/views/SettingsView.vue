<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { Download, Upload, RefreshCw, Save, FileCode2, ShieldCheck } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useAuthStore } from '@/stores/auth'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import StatusBadge from '@/components/common/StatusBadge.vue'
import type { ConfigPreview, PbxSettings, SystemDiagnostics } from '@/types/pbx'

type SettingsTab = 'network' | 'config' | 'diagnostics' | 'backup' | 'password'

const { t } = useI18n()
const router = useRouter()
const auth = useAuthStore()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const tab = ref<SettingsTab>('network')
const saving = ref(false)
const applying = ref(false)
const downloadingBackup = ref(false)

const settings = reactive<PbxSettings>({
  sipUdpPort: 5060,
  sipTcpPort: 5060,
  rtpStart: 10000,
  rtpEnd: 10199,
  localNets: '10.0.0.0/8,172.16.0.0/12,192.168.0.0/16',
  externalIp: '',
  stunServer: 'stun.l.google.com:19302',
  pbxDomain: '',
  autoApply: true,
  timezone: 'Europe/Berlin',
})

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

async function saveSettings(): Promise<void> {
  saving.value = true
  try {
    const saved = await pbxApi.updateSettings({
      sipUdpPort: settings.sipUdpPort,
      sipTcpPort: settings.sipTcpPort,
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

function onSelectTab(next: SettingsTab): void {
  tab.value = next
  if (next === 'config') void loadConfigPreview()
  if (next === 'diagnostics') void loadDiagnostics()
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
          { id: 'config', label: t('settings.tabs.config') },
          { id: 'diagnostics', label: t('settings.tabs.diagnostics') },
          { id: 'backup', label: t('settings.tabs.backup') },
          { id: 'password', label: t('settings.tabs.password') },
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
      <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <div>
          <label class="pbx-label">{{ t('settings.network.externalIp') }}</label>
          <input v-model="settings.externalIp" type="text" class="pbx-input font-mono tabular-nums" />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.network.sipDomain') }}</label>
          <input v-model="settings.pbxDomain" type="text" class="pbx-input font-mono" />
        </div>
        <div class="sm:col-span-2">
          <label class="pbx-label">{{ t('settings.network.localNetworks') }}</label>
          <input v-model="settings.localNets" type="text" class="pbx-input font-mono text-xs" />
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

      <div class="grid grid-cols-2 gap-4 sm:grid-cols-4">
        <div>
          <label class="pbx-label">{{ t('settings.network.sipUdpPort') }}</label>
          <input v-model.number="settings.sipUdpPort" type="number" class="pbx-input font-mono tabular-nums" />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.network.sipTcpPort') }}</label>
          <input v-model.number="settings.sipTcpPort" type="number" class="pbx-input font-mono tabular-nums" />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.network.rtpPortStart') }}</label>
          <input v-model.number="settings.rtpStart" type="number" class="pbx-input font-mono tabular-nums" />
        </div>
        <div>
          <label class="pbx-label">{{ t('settings.network.rtpPortEnd') }}</label>
          <input v-model.number="settings.rtpEnd" type="number" class="pbx-input font-mono tabular-nums" />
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
          <Save class="h-4 w-4" />
          {{ t('common.save') }}
        </button>
      </div>
    </form>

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
            <RefreshCw class="h-3.5 w-3.5" />
            {{ t('common.refresh') }}
          </button>
          <button type="button" class="pbx-btn pbx-btn-secondary h-8 text-xs" @click="downloadConfigArchive">
            <Download class="h-3.5 w-3.5" />
            {{ t('settings.config.exportArchive') }}
          </button>
          <button type="button" class="pbx-btn pbx-btn-primary h-8 text-xs" :disabled="applying" @click="applyConfigNow">
            <RefreshCw class="h-3.5 w-3.5" :class="applying ? 'animate-spin' : ''" />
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
          <RefreshCw class="h-3.5 w-3.5" />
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
            <Download class="h-4 w-4" />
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
            <Upload class="h-4 w-4" />
            {{ t('settings.backup.restoreBtn') }}
          </button>
        </div>
      </div>
    </section>

    <!-- Password -->
    <form v-else class="pbx-card max-w-md space-y-4 p-6" @submit.prevent="submitPassword">
      <div class="flex items-center gap-2">
        <ShieldCheck class="h-4 w-4 text-emerald-600 dark:text-emerald-400" />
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
  </div>
</template>
