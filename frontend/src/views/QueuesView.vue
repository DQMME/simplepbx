<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, Layers, Pause, Play, X } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import DestinationPicker from '@/components/common/DestinationPicker.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { defaultDestination, normalizeDestination } from '@/utils/destination'
import type { CallQueue, CallQueueInput, LiveQueue, QueueMember } from '@/types/pbx'

const { t } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const queues = ref<CallQueue[]>([])
const loading = ref(false)
const saving = ref(false)
const drawerOpen = ref(false)
const editingId = ref<number | null>(null)
const memberExtIdToAdd = ref<number | ''>('')

const form = reactive<CallQueueInput>({
  number: '',
  name: '',
  strategy: 'ringall',
  mohClass: 'default',
  memberTimeout: 20,
  wrapupTime: 5,
  maxWaitSeconds: 300,
  announceFrequency: 60,
  announcePosition: false,
  joinEmpty: true,
  leaveWhenEmpty: false,
  failoverDest: defaultDestination('HANGUP'),
  members: [],
  enabled: true,
})

function liveFor(queue: CallQueue): LiveQueue | undefined {
  return live.queues.find((lq) => lq.queueName === queue.name || lq.queueName === queue.number || lq.queueName === `queue-${queue.id}`)
}

function extNumberFor(member: QueueMember): string {
  return member.extensionNumber || pbx.extensions.find((e) => e.id === member.extensionId)?.number || `#${member.extensionId}`
}

function isMemberPaused(queue: CallQueue, member: QueueMember): boolean {
  const num = extNumberFor(member)
  const expectedLoc = `Local/${num}@from-internal-extensions/n`
  const liveMember = liveFor(queue)?.members.find(
    (m) => m.location === expectedLoc || m.name === num,
  )
  return liveMember ? liveMember.paused : member.paused
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    await pbx.loadReferenceData()
    const list = await pbxApi.listQueues()
    queues.value = list
    pbx.queues = list
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingId.value = null
  memberExtIdToAdd.value = ''
  Object.assign(form, {
    number: '',
    name: '',
    strategy: 'ringall',
    mohClass: 'default',
    memberTimeout: 20,
    wrapupTime: 5,
    maxWaitSeconds: 300,
    announceFrequency: 60,
    announcePosition: false,
    joinEmpty: true,
    leaveWhenEmpty: false,
    failoverDest: defaultDestination('HANGUP'),
    members: [],
    enabled: true,
  })
  drawerOpen.value = true
}

function openEdit(q: CallQueue): void {
  editingId.value = q.id
  memberExtIdToAdd.value = ''
  Object.assign(form, {
    number: q.number,
    name: q.name,
    strategy: q.strategy,
    mohClass: q.mohClass || 'default',
    memberTimeout: q.memberTimeout,
    wrapupTime: q.wrapupTime,
    maxWaitSeconds: q.maxWaitSeconds,
    announceFrequency: q.announceFrequency,
    announcePosition: q.announcePosition,
    joinEmpty: q.joinEmpty,
    leaveWhenEmpty: q.leaveWhenEmpty,
    failoverDest: { ...q.failoverDest },
    members: q.members.map((m) => ({ ...m })),
    enabled: q.enabled,
  })
  drawerOpen.value = true
}

function addMember(): void {
  if (typeof memberExtIdToAdd.value !== 'number') return
  const ext = pbx.extensions.find((e) => e.id === memberExtIdToAdd.value)
  if (!ext || form.members.some((m) => m.extensionId === ext.id)) return
  form.members.push({
    extensionId: ext.id,
    extensionNumber: ext.number,
    extensionName: ext.name,
    penalty: 0,
    paused: false,
  })
  memberExtIdToAdd.value = ''
}

async function togglePause(queue: CallQueue, member: QueueMember): Promise<void> {
  const num = extNumberFor(member)
  const nextPaused = !isMemberPaused(queue, member)
  try {
    await pbxApi.pauseQueueMember(queue.id, num, nextPaused)
    toast.success(nextPaused ? t('queues.live.paused') : t('queues.live.resumed'))
    void live.refreshInitial()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}

async function saveQueue(): Promise<void> {
  if (!form.number.trim() || !form.name.trim()) {
    toast.warning(t('common.validationError'))
    return
  }
  saving.value = true
  const payload: CallQueueInput = {
    ...form,
    number: form.number.trim(),
    name: form.name.trim(),
    mohClass: form.mohClass.trim() || 'default',
    failoverDest: normalizeDestination(form.failoverDest),
  }
  try {
    if (editingId.value == null) await pbxApi.createQueue(payload)
    else await pbxApi.updateQueue(editingId.value, payload)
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

async function deleteQueue(queue: CallQueue): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: `${queue.number} — ${queue.name}` }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteQueue(queue.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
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
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('queues.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('queues.subtitle') }}</p>
      </div>
      <button type="button" class="pbx-btn pbx-btn-primary h-9" @click="openCreate">
        <Plus class="h-4 w-4" />
        {{ t('queues.create') }}
      </button>
    </header>

    <EmptyState
      v-if="!loading && queues.length === 0"
      :icon="Layers"
      :title="t('queues.emptyTitle')"
      :description="t('queues.emptyBody')"
    >
      <template #action>
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('queues.create') }}
        </button>
      </template>
    </EmptyState>

    <div v-else class="space-y-4">
      <section v-for="queue in queues" :key="queue.id" class="pbx-card overflow-hidden">
        <div class="flex flex-wrap items-center justify-between gap-3 border-b border-line px-5 py-3.5">
          <div class="flex items-center gap-3">
            <span class="font-mono text-sm font-semibold text-ink tabular-nums">{{ queue.number }}</span>
            <h2 class="text-sm font-semibold text-ink">{{ queue.name }}</h2>
            <StatusBadge :label="t(`queues.strategies.${queue.strategy}`)" tone="zinc" />
            <StatusBadge
              :label="`${t('queues.live.waiting')}: ${liveFor(queue)?.callsWaiting ?? 0}`"
              :tone="(liveFor(queue)?.callsWaiting ?? 0) > 0 ? 'amber' : 'zinc'"
              mono
            />
          </div>
          <div class="flex items-center gap-1">
            <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openEdit(queue)">
              <Pencil class="h-3.5 w-3.5" />
            </button>
            <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteQueue(queue)">
              <Trash2 class="h-3.5 w-3.5" />
            </button>
          </div>
        </div>

        <div class="divide-y divide-line">
          <div
            v-for="member in queue.members"
            :key="member.extensionId"
            class="flex flex-wrap items-center justify-between gap-3 px-5 py-2.5 text-sm"
          >
            <div class="flex items-center gap-3">
              <span class="font-mono font-medium text-ink tabular-nums">{{ extNumberFor(member) }}</span>
              <span v-if="member.extensionName" class="text-xs text-ink-muted">{{ member.extensionName }}</span>
              <span class="font-mono text-xs text-ink-subtle tabular-nums">P{{ member.penalty }}</span>
              <StatusBadge
                :label="isMemberPaused(queue, member) ? t('status.paused') : t('status.available')"
                :tone="isMemberPaused(queue, member) ? 'amber' : 'emerald'"
                dot
              />
            </div>

            <button
              type="button"
              class="pbx-btn pbx-btn-secondary h-7 px-2.5 text-xs"
              @click="togglePause(queue, member)"
            >
              <Play v-if="isMemberPaused(queue, member)" class="h-3 w-3" />
              <Pause v-else class="h-3 w-3" />
              {{ isMemberPaused(queue, member) ? t('queues.live.resume') : t('queues.live.pause') }}
            </button>
          </div>
        </div>
      </section>
    </div>

    <SlideOver
      :open="drawerOpen"
      :title="editingId == null ? t('queues.createTitle') : t('queues.editTitle', { number: form.number })"
      @close="drawerOpen = false"
    >
      <form id="queue-form" class="space-y-4" @submit.prevent="saveQueue">
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div>
            <label class="pbx-label">{{ t('queues.fields.number') }}</label>
            <input v-model="form.number" type="text" class="pbx-input font-mono tabular-nums" placeholder="800" required />
            <p class="pbx-hint">{{ t('common.internalNumberHint', { example: '800' }) }}</p>
          </div>
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('queues.fields.name') }}</label>
            <input v-model="form.name" type="text" class="pbx-input" required />
          </div>
        </div>

        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('queues.fields.strategy') }}</label>
            <select v-model="form.strategy" class="pbx-input">
              <option value="ringall">{{ t('queues.strategies.ringall') }}</option>
              <option value="leastrecent">{{ t('queues.strategies.leastrecent') }}</option>
              <option value="fewestcalls">{{ t('queues.strategies.fewestcalls') }}</option>
              <option value="random">{{ t('queues.strategies.random') }}</option>
              <option value="rrmemory">{{ t('queues.strategies.rrmemory') }}</option>
              <option value="linear">{{ t('queues.strategies.linear') }}</option>
            </select>
          </div>
          <div>
            <label class="pbx-label">{{ t('queues.fields.mohClass') }}</label>
            <select v-model="form.mohClass" class="pbx-input">
              <option value="default">default</option>
              <option
                v-for="moh in pbx.mohClasses.filter((m) => m.name !== 'default')"
                :key="moh.id"
                :value="moh.name"
              >
                {{ moh.name }}
              </option>
            </select>
          </div>
        </div>

        <div class="grid grid-cols-2 gap-3 sm:grid-cols-3">
          <div>
            <label class="pbx-label">{{ t('queues.fields.timeoutSeconds') }}</label>
            <input v-model.number="form.memberTimeout" type="number" min="5" class="pbx-input font-mono tabular-nums" />
          </div>
          <div>
            <label class="pbx-label">{{ t('queues.fields.wrapUpSeconds') }}</label>
            <input v-model.number="form.wrapupTime" type="number" min="0" class="pbx-input font-mono tabular-nums" />
          </div>
          <div>
            <label class="pbx-label">{{ t('queues.fields.maxWaitSeconds') }}</label>
            <input v-model.number="form.maxWaitSeconds" type="number" min="0" class="pbx-input font-mono tabular-nums" />
          </div>
        </div>

        <div class="space-y-2">
          <label class="pbx-label">{{ t('queues.fields.members') }}</label>
          <div v-if="form.members.length" class="divide-y divide-line rounded-lg border border-line bg-canvas">
            <div v-for="(m, idx) in form.members" :key="m.extensionId" class="flex items-center gap-3 px-3 py-2">
              <span class="flex-1 font-mono text-sm font-medium text-ink tabular-nums">{{ extNumberFor(m) }}</span>
              <label class="flex items-center gap-1.5 text-xs text-ink-muted">
                {{ t('queues.fields.penalty') }}
                <input v-model.number="m.penalty" type="number" min="0" max="100" class="pbx-input h-7 w-16 px-2 font-mono text-xs tabular-nums" />
              </label>
              <button type="button" class="rounded p-1 text-ink-subtle hover:text-rose-600" :aria-label="t('common.remove')" @click="form.members.splice(idx, 1)">
                <X class="h-3.5 w-3.5" />
              </button>
            </div>
          </div>
          <div class="flex gap-2">
            <select v-model="memberExtIdToAdd" class="pbx-input flex-1">
              <option value="">{{ t('queues.fields.addMember') }}</option>
              <option v-for="ext in pbx.extensions" :key="ext.id" :value="ext.id">
                {{ ext.number }} — {{ ext.name }}
              </option>
            </select>
            <button type="button" class="pbx-btn pbx-btn-secondary" @click="addMember">{{ t('common.add') }}</button>
          </div>
        </div>

        <DestinationPicker v-model="form.failoverDest" :label="t('queues.fields.failover')" />

        <div class="flex flex-wrap gap-5">
          <label class="flex items-center gap-2 text-sm text-ink">
            <input v-model="form.announcePosition" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('queues.fields.announcePosition') }}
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
          <button type="submit" form="queue-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
