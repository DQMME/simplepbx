<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Voicemail, Download, Trash2, MailOpen, Mail, RefreshCw } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import AudioPlayer from '@/components/common/AudioPlayer.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatDuration } from '@/utils/format'
import type { VoicemailMessage } from '@/types/pbx'

const { t } = useI18n()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const messages = ref<VoicemailMessage[]>([])
const selectedMailbox = ref('')
const selectedFolder = ref('INBOX')
const loading = ref(false)

const FOLDERS = ['INBOX', 'Old']

async function loadMessages(): Promise<void> {
  loading.value = true
  try {
    messages.value = await pbxApi.listVoicemail(
      selectedMailbox.value || undefined,
      selectedFolder.value || undefined,
    )
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

async function moveMessage(msg: VoicemailMessage, targetFolder: string): Promise<void> {
  try {
    await pbxApi.moveVoicemail(msg.mailbox, msg.folder, msg.msgId, targetFolder)
    toast.success(t('voicemail.moved'))
    await loadMessages()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}

async function deleteMessage(msg: VoicemailMessage): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: `${msg.callerId} (${msg.mailbox})` }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteVoicemail(msg.mailbox, msg.folder, msg.msgId)
    toast.success(t('common.deleteSuccess'))
    await loadMessages()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

onMounted(() => {
  void pbx.loadReferenceData()
  void loadMessages()
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('voicemail.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('voicemail.subtitle') }}</p>
      </div>
      <button type="button" class="pbx-btn pbx-btn-secondary h-9" :disabled="loading" @click="loadMessages">
        <RefreshCw class="h-3.5 w-3.5" :class="loading ? 'animate-spin' : ''" />
        {{ t('common.refresh') }}
      </button>
    </header>

    <section class="pbx-card flex flex-wrap items-center gap-3 p-4">
      <div class="flex items-center gap-2">
        <label for="vm-mailbox" class="text-xs font-medium text-ink-muted">{{ t('voicemail.mailboxFilter') }}</label>
        <select id="vm-mailbox" v-model="selectedMailbox" class="pbx-input h-9 w-48 text-xs" @change="loadMessages">
          <option value="">{{ t('voicemail.allMailboxes') }}</option>
          <option v-for="ext in pbx.extensions.filter((e) => e.voicemailEnabled)" :key="ext.id" :value="ext.number">
            {{ ext.number }} — {{ ext.name }}
          </option>
        </select>
      </div>

      <div class="flex items-center gap-2">
        <label for="vm-folder" class="text-xs font-medium text-ink-muted">{{ t('voicemail.folderFilter') }}</label>
        <select id="vm-folder" v-model="selectedFolder" class="pbx-input h-9 w-44 text-xs" @change="loadMessages">
          <option v-for="folder in FOLDERS" :key="folder" :value="folder">
            {{ t(`voicemail.folders.${folder}`) }}
          </option>
        </select>
      </div>
    </section>

    <EmptyState
      v-if="!loading && messages.length === 0"
      :icon="Voicemail"
      :title="t('voicemail.emptyTitle')"
      :description="t('voicemail.emptyBody')"
    />

    <section v-else class="pbx-card overflow-hidden">
      <div class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('voicemail.mailboxFilter') }}</th>
              <th>{{ t('dashboard.caller') }}</th>
              <th>{{ t('dashboard.time') }}</th>
              <th>{{ t('dashboard.duration') }}</th>
              <th>{{ t('voicemail.audioColumn') }}</th>
              <th class="text-right">{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="msg in messages" :key="`${msg.mailbox}-${msg.folder}-${msg.msgId}`">
              <td class="font-mono text-sm font-medium text-ink tabular-nums">
                {{ msg.mailbox }}
                <StatusBadge v-if="msg.folder === 'INBOX'" :label="t('voicemail.unread')" tone="amber" dot class="ml-1.5" />
              </td>
              <td class="font-mono text-xs text-ink tabular-nums">{{ msg.callerId }}</td>
              <td class="font-mono text-xs text-ink-muted tabular-nums whitespace-nowrap">{{ msg.origDate || '—' }}</td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">{{ formatDuration(msg.durationSeconds) }}</td>
              <td>
                <AudioPlayer
                  v-if="msg.hasAudio"
                  :src="pbxApi.voicemailAudioUrl(msg.mailbox, msg.folder, msg.msgId)"
                  :duration-hint="msg.durationSeconds"
                />
                <span v-else class="text-xs text-ink-subtle">—</span>
              </td>
              <td class="text-right">
                <div class="inline-flex items-center gap-1">
                  <button
                    type="button"
                    class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
                    :title="msg.folder === 'INBOX' ? t('voicemail.markRead') : t('voicemail.markUnread')"
                    :aria-label="msg.folder === 'INBOX' ? t('voicemail.markRead') : t('voicemail.markUnread')"
                    @click="moveMessage(msg, msg.folder === 'INBOX' ? 'Old' : 'INBOX')"
                  >
                    <MailOpen v-if="msg.folder === 'INBOX'" class="h-3.5 w-3.5" />
                    <Mail v-else class="h-3.5 w-3.5" />
                  </button>
                  <a
                    v-if="msg.hasAudio"
                    :href="pbxApi.voicemailAudioUrl(msg.mailbox, msg.folder, msg.msgId)"
                    download
                    class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
                    :title="t('common.download')"
                    :aria-label="t('common.download')"
                  >
                    <Download class="h-3.5 w-3.5" />
                  </a>
                  <button
                    type="button"
                    class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600"
                    :aria-label="t('common.delete')"
                    @click="deleteMessage(msg)"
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
  </div>
</template>
