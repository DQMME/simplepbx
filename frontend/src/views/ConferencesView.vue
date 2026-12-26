<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, Headphones, Mic, MicOff, UserX } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import type { ConferenceRoom, ConferenceRoomInput, LiveConference } from '@/types/pbx'

const { t } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const rooms = ref<ConferenceRoom[]>([])
const loading = ref(false)
const saving = ref(false)
const drawerOpen = ref(false)
const editingId = ref<number | null>(null)

const form = reactive<ConferenceRoomInput>({
  number: '',
  name: '',
  userPin: '',
  adminPin: '',
  waitForAdmin: false,
  startMuted: false,
  maxMembers: 25,
  enabled: true,
})

function liveFor(room: ConferenceRoom): LiveConference | undefined {
  return live.conferences.find((c) => c.conference === room.number || c.conference === `conf-${room.id}`)
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    const list = await pbxApi.listConferences()
    rooms.value = list
    pbx.conferences = list
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingId.value = null
  Object.assign(form, {
    number: '',
    name: '',
    userPin: '',
    adminPin: '',
    waitForAdmin: false,
    startMuted: false,
    maxMembers: 25,
    enabled: true,
  })
  drawerOpen.value = true
}

function openEdit(room: ConferenceRoom): void {
  editingId.value = room.id
  Object.assign(form, {
    number: room.number,
    name: room.name,
    userPin: room.userPin,
    adminPin: room.adminPin,
    waitForAdmin: room.waitForAdmin,
    startMuted: room.startMuted,
    maxMembers: room.maxMembers,
    enabled: room.enabled,
  })
  drawerOpen.value = true
}

async function saveRoom(): Promise<void> {
  if (!form.number.trim() || !form.name.trim()) return
  saving.value = true
  const payload: ConferenceRoomInput = {
    ...form,
    number: form.number.trim(),
    name: form.name.trim(),
    userPin: form.userPin.trim(),
    adminPin: form.adminPin.trim(),
  }
  try {
    if (editingId.value == null) await pbxApi.createConference(payload)
    else await pbxApi.updateConference(editingId.value, payload)
    toast.success(t('common.saveSuccess'))
    drawerOpen.value = false
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function deleteRoom(room: ConferenceRoom): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: `${room.number} — ${room.name}` }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteConference(room.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

async function toggleMute(roomNumber: string, channel: string, muted: boolean): Promise<void> {
  try {
    await pbxApi.muteConferenceParticipant(roomNumber, channel, muted)
    toast.success(muted ? t('conferences.live.muted') : t('conferences.live.unmuted'))
    void live.refreshInitial()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}

async function kick(roomNumber: string, channel: string): Promise<void> {
  try {
    await pbxApi.kickConferenceParticipant(roomNumber, channel)
    toast.success(t('conferences.live.kicked'))
    void live.refreshInitial()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}

onMounted(() => {
  void loadAll()
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('conferences.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('conferences.subtitle') }}</p>
      </div>
      <button type="button" class="pbx-btn pbx-btn-primary h-9" @click="openCreate">
        <Plus class="h-4 w-4" />
        {{ t('conferences.create') }}
      </button>
    </header>

    <EmptyState
      v-if="!loading && rooms.length === 0"
      :icon="Headphones"
      :title="t('conferences.emptyTitle')"
      :description="t('conferences.emptyBody')"
    >
      <template #action>
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('conferences.create') }}
        </button>
      </template>
    </EmptyState>

    <div v-else class="space-y-4">
      <section v-for="room in rooms" :key="room.id" class="pbx-card overflow-hidden">
        <div class="flex flex-wrap items-center justify-between gap-3 border-b border-line px-5 py-3.5">
          <div class="flex flex-wrap items-center gap-2.5">
            <span class="font-mono text-sm font-semibold text-ink tabular-nums">{{ room.number }}</span>
            <h2 class="text-sm font-semibold text-ink">{{ room.name }}</h2>
            <StatusBadge
              :label="`${liveFor(room)?.members.length ?? 0} / ${room.maxMembers}`"
              :tone="(liveFor(room)?.members.length ?? 0) > 0 ? 'emerald' : 'zinc'"
              mono
            />
            <StatusBadge v-if="room.waitForAdmin" :label="t('conferences.fields.waitForAdmin')" tone="zinc" />
            <StatusBadge v-if="room.startMuted" :label="t('conferences.fields.muteOnJoin')" tone="zinc" />
          </div>
          <div class="flex items-center gap-1">
            <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openEdit(room)">
              <Pencil class="h-3.5 w-3.5" />
            </button>
            <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteRoom(room)">
              <Trash2 class="h-3.5 w-3.5" />
            </button>
          </div>
        </div>

        <div v-if="!liveFor(room)?.members.length" class="px-5 py-5 text-xs text-ink-muted">
          {{ t('conferences.live.noParticipants') }}
        </div>
        <table v-else class="pbx-table">
          <tbody>
            <tr v-for="p in liveFor(room)!.members" :key="p.channel">
              <td class="font-mono text-xs tabular-nums">
                <span class="font-medium text-ink">{{ p.callerIdNum }}</span>
                <span v-if="p.callerIdName" class="ml-2 font-sans text-ink-muted">{{ p.callerIdName }}</span>
                <StatusBadge v-if="p.admin" :label="t('conferences.live.adminBadge')" tone="emerald" class="ml-2" />
              </td>
              <td>
                <StatusBadge
                  :label="p.muted ? t('conferences.live.mutedStatus') : t('status.connected')"
                  :tone="p.muted ? 'amber' : 'emerald'"
                  dot
                />
              </td>
              <td class="text-right">
                <div class="inline-flex items-center gap-1.5">
                  <button
                    type="button"
                    class="pbx-btn pbx-btn-secondary h-7 px-2.5 text-xs"
                    @click="toggleMute(room.number, p.channel, !p.muted)"
                  >
                    <Mic v-if="p.muted" class="h-3 w-3" />
                    <MicOff v-else class="h-3 w-3" />
                    {{ p.muted ? t('conferences.live.unmute') : t('conferences.live.mute') }}
                  </button>
                  <button
                    type="button"
                    class="pbx-btn pbx-btn-danger h-7 px-2.5 text-xs"
                    @click="kick(room.number, p.channel)"
                  >
                    <UserX class="h-3 w-3" />
                    {{ t('conferences.live.kick') }}
                  </button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </section>
    </div>

    <SlideOver
      :open="drawerOpen"
      :title="editingId == null ? t('conferences.createTitle') : t('conferences.editTitle', { number: form.number })"
      @close="drawerOpen = false"
    >
      <form id="conf-form" class="space-y-4" @submit.prevent="saveRoom">
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div>
            <label class="pbx-label">{{ t('conferences.fields.number') }}</label>
            <input v-model="form.number" type="text" class="pbx-input font-mono tabular-nums" placeholder="900" required />
            <p class="pbx-hint">{{ t('common.internalNumberHint', { example: '900' }) }}</p>
          </div>
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('conferences.fields.name') }}</label>
            <input v-model="form.name" type="text" class="pbx-input" required />
          </div>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('conferences.fields.userPin') }}</label>
            <input v-model="form.userPin" type="text" class="pbx-input font-mono tabular-nums" />
          </div>
          <div>
            <label class="pbx-label">{{ t('conferences.fields.adminPin') }}</label>
            <input v-model="form.adminPin" type="text" class="pbx-input font-mono tabular-nums" />
          </div>
          <div>
            <label class="pbx-label">{{ t('conferences.fields.maxMembers') }}</label>
            <input v-model.number="form.maxMembers" type="number" min="2" max="500" class="pbx-input font-mono tabular-nums" />
          </div>
        </div>
        <div class="space-y-2.5">
          <label class="flex items-center gap-2 text-sm text-ink">
            <input v-model="form.waitForAdmin" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('conferences.fields.waitForAdmin') }}
          </label>
          <label class="flex items-center gap-2 text-sm text-ink">
            <input v-model="form.startMuted" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('conferences.fields.muteOnJoin') }}
          </label>
          <label class="flex items-center gap-2 text-sm text-ink">
            <input v-model="form.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('common.enabled') }}
          </label>
        </div>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="drawerOpen = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="conf-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
