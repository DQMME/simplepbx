<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, Radio, ArrowLeft, ArrowRight, X } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import DestinationPicker from '@/components/common/DestinationPicker.vue'
import AudioPlayer from '@/components/common/AudioPlayer.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { defaultDestination, formatDestinationSummary, normalizeDestination } from '@/utils/destination'
import type { DestinationType, RingGroup, RingGroupInput } from '@/types/pbx'

const { t } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const groups = ref<RingGroup[]>([])
const loading = ref(false)
const saving = ref(false)
const drawerOpen = ref(false)
const editingId = ref<number | null>(null)
const memberToAdd = ref<number | ''>('')

const form = reactive<RingGroupInput>({
  number: '',
  name: '',
  strategy: 'RING_ALL',
  memberExtensionIds: [],
  ringTimeout: 30,
  cidPrefix: '',
  ringMusicMode: 'RINGBACK',
  mohClass: 'default',
  connectingAudioId: null,
  unavailableAudioId: null,
  voicemailSkipGreeting: true,
  failoverDest: defaultDestination('HANGUP'),
  enabled: true,
})

const announcementOptions = computed(() =>
  pbx.audioFiles.filter((a) => a.category === 'ANNOUNCEMENT'),
)

function groupAudioCount(group: RingGroup): number {
  return (group.connectingAudioId != null ? 1 : 0) + (group.unavailableAudioId != null ? 1 : 0)
}

function extNumberById(id: number): string {
  return pbx.extensions.find((e) => e.id === id)?.number ?? `#${id}`
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    await pbx.loadReferenceData()
    const list = await pbxApi.listRingGroups()
    groups.value = list
    pbx.ringGroups = list
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingId.value = null
  memberToAdd.value = ''
  Object.assign(form, {
    number: '',
    name: '',
    strategy: 'RING_ALL',
    memberExtensionIds: [],
    ringTimeout: 30,
    cidPrefix: '',
    ringMusicMode: 'RINGBACK',
    mohClass: 'default',
    connectingAudioId: null,
    unavailableAudioId: null,
    voicemailSkipGreeting: true,
    failoverDest: defaultDestination('HANGUP'),
    enabled: true,
  })
  drawerOpen.value = true
}

function openEdit(group: RingGroup): void {
  editingId.value = group.id
  memberToAdd.value = ''
  Object.assign(form, {
    number: group.number,
    name: group.name,
    strategy: group.strategy,
    memberExtensionIds: [...group.memberExtensionIds],
    ringTimeout: group.ringTimeout,
    cidPrefix: group.cidPrefix,
    ringMusicMode: group.ringMusicMode || 'RINGBACK',
    mohClass: group.mohClass || 'default',
    connectingAudioId: group.connectingAudioId ?? null,
    unavailableAudioId: group.unavailableAudioId ?? null,
    voicemailSkipGreeting: group.voicemailSkipGreeting ?? true,
    failoverDest: { ...group.failoverDest },
    enabled: group.enabled,
  })
  drawerOpen.value = true
}

function addMember(): void {
  if (typeof memberToAdd.value !== 'number') return
  if (form.memberExtensionIds.includes(memberToAdd.value)) return
  form.memberExtensionIds.push(memberToAdd.value)
  memberToAdd.value = ''
}

function moveMember(idx: number, delta: number): void {
  const target = idx + delta
  if (target < 0 || target >= form.memberExtensionIds.length) return
  const next = [...form.memberExtensionIds]
  const tmp = next[idx]!
  next[idx] = next[target]!
  next[target] = tmp
  form.memberExtensionIds = next
}

function failoverText(group: RingGroup): string {
  return formatDestinationSummary(group.failoverDest, {
    typeLabel: (type: DestinationType) => t(`destinations.types.${type}`),
    resolveName: (type, id) => pbx.resolveDestinationName(type, id),
  })
}

async function saveGroup(): Promise<void> {
  if (!form.number.trim() || !form.name.trim()) {
    toast.warning(t('common.validationError'))
    return
  }
  saving.value = true
  const payload: RingGroupInput = {
    ...form,
    number: form.number.trim(),
    name: form.name.trim(),
    cidPrefix: form.cidPrefix.trim(),
    ringMusicMode: form.ringMusicMode === 'MOH' ? 'MOH' : 'RINGBACK',
    mohClass: form.mohClass.trim() || 'default',
    connectingAudioId: form.connectingAudioId ?? null,
    unavailableAudioId: form.unavailableAudioId ?? null,
    voicemailSkipGreeting: form.voicemailSkipGreeting,
    failoverDest: normalizeDestination(form.failoverDest),
  }
  try {
    if (editingId.value == null) await pbxApi.createRingGroup(payload)
    else await pbxApi.updateRingGroup(editingId.value, payload)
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

async function deleteGroup(group: RingGroup): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: `${group.number} — ${group.name}` }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteRingGroup(group.id)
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
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('ringGroups.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('ringGroups.subtitle') }}</p>
      </div>
      <button type="button" class="pbx-btn pbx-btn-primary h-9" @click="openCreate">
        <Plus class="h-4 w-4" />
        {{ t('ringGroups.create') }}
      </button>
    </header>

    <EmptyState
      v-if="!loading && groups.length === 0"
      :icon="Radio"
      :title="t('ringGroups.emptyTitle')"
      :description="t('ringGroups.emptyBody')"
    >
      <template #action>
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('ringGroups.create') }}
        </button>
      </template>
    </EmptyState>

    <section v-else class="pbx-card overflow-hidden">
      <div class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('common.number') }}</th>
              <th>{{ t('common.name') }}</th>
              <th>{{ t('ringGroups.fields.strategy') }}</th>
              <th>{{ t('ringGroups.fields.members') }}</th>
              <th>{{ t('common.timeout') }}</th>
              <th>{{ t('ringGroups.fields.failover') }}</th>
              <th class="text-right">{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="group in groups" :key="group.id" :class="group.enabled ? '' : 'opacity-60'">
              <td class="font-mono text-sm font-semibold text-ink tabular-nums">{{ group.number }}</td>
              <td>
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="font-medium text-ink">{{ group.name }}</span>
                  <StatusBadge v-if="group.ringMusicMode === 'MOH'" :label="t('ringGroups.badges.moh')" tone="emerald" />
                  <StatusBadge
                    v-if="groupAudioCount(group) > 0"
                    :label="t('ringGroups.badges.audioCount', groupAudioCount(group))"
                    tone="zinc"
                  />
                </div>
              </td>
              <td class="text-xs text-ink-muted">{{ t(`ringGroups.strategies.${group.strategy}`) }}</td>
              <td>
                <div class="flex flex-wrap gap-1">
                  <StatusBadge v-for="extId in group.memberExtensionIds" :key="extId" :label="extNumberById(extId)" tone="zinc" mono />
                </div>
              </td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">{{ group.ringTimeout }}{{ t('common.secondsShort') }}</td>
              <td class="text-xs text-ink-muted">{{ failoverText(group) }}</td>
              <td class="text-right">
                <div class="inline-flex items-center gap-1">
                  <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openEdit(group)">
                    <Pencil class="h-3.5 w-3.5" />
                  </button>
                  <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteGroup(group)">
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
      :title="editingId == null ? t('ringGroups.createTitle') : t('ringGroups.editTitle', { number: form.number })"
      @close="drawerOpen = false"
    >
      <form id="rg-form" class="space-y-4" @submit.prevent="saveGroup">
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div>
            <label class="pbx-label">{{ t('ringGroups.fields.number') }}</label>
            <input v-model="form.number" type="text" class="pbx-input font-mono tabular-nums" placeholder="600" required />
            <p class="pbx-hint">{{ t('common.internalNumberHint', { example: '600' }) }}</p>
          </div>
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('ringGroups.fields.name') }}</label>
            <input v-model="form.name" type="text" class="pbx-input" required />
          </div>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('ringGroups.fields.strategy') }}</label>
            <select v-model="form.strategy" class="pbx-input">
              <option value="RING_ALL">{{ t('ringGroups.strategies.RING_ALL') }}</option>
              <option value="HUNT">{{ t('ringGroups.strategies.HUNT') }}</option>
              <option value="MEMORY_HUNT">{{ t('ringGroups.strategies.MEMORY_HUNT') }}</option>
              <option value="RANDOM">{{ t('ringGroups.strategies.RANDOM') }}</option>
            </select>
          </div>
          <div>
            <label class="pbx-label">{{ t('ringGroups.fields.ringTimeout') }}</label>
            <input v-model.number="form.ringTimeout" type="number" min="5" max="180" class="pbx-input font-mono tabular-nums" />
          </div>
        </div>
        <div>
          <label class="pbx-label">{{ t('ringGroups.fields.members') }}</label>
          <div v-if="form.memberExtensionIds.length" class="mb-2 flex flex-wrap gap-1.5">
            <span
              v-for="(extId, idx) in form.memberExtensionIds"
              :key="extId"
              class="inline-flex items-center gap-1 rounded-md border border-line bg-canvas px-2 py-1 font-mono text-xs text-ink tabular-nums"
            >
              <button v-if="idx > 0" type="button" class="text-ink-subtle hover:text-ink" :aria-label="t('common.moveUp')" @click="moveMember(idx, -1)">
                <ArrowLeft class="h-3 w-3" />
              </button>
              {{ extNumberById(extId) }}
              <button v-if="idx < form.memberExtensionIds.length - 1" type="button" class="text-ink-subtle hover:text-ink" :aria-label="t('common.moveDown')" @click="moveMember(idx, 1)">
                <ArrowRight class="h-3 w-3" />
              </button>
              <button type="button" class="ml-0.5 text-ink-subtle hover:text-rose-600" :aria-label="t('common.remove')" @click="form.memberExtensionIds.splice(idx, 1)">
                <X class="h-3 w-3" />
              </button>
            </span>
          </div>
          <div class="flex gap-2">
            <select v-model="memberToAdd" class="pbx-input flex-1">
              <option value="">{{ t('ringGroups.fields.addMember') }}</option>
              <option v-for="ext in pbx.extensions" :key="ext.id" :value="ext.id">
                {{ ext.number }} — {{ ext.name }}
              </option>
            </select>
            <button type="button" class="pbx-btn pbx-btn-secondary" @click="addMember">{{ t('common.add') }}</button>
          </div>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('ringGroups.fields.callerIdPrefix') }}</label>
            <input v-model="form.cidPrefix" type="text" class="pbx-input" />
          </div>
          <div>
            <label class="pbx-label">{{ t('ringGroups.fields.ringMusicMode') }}</label>
            <select v-model="form.ringMusicMode" class="pbx-input">
              <option value="RINGBACK">{{ t('ringGroups.fields.ringMusicModes.RINGBACK') }}</option>
              <option value="MOH">{{ t('ringGroups.fields.ringMusicModes.MOH') }}</option>
            </select>
          </div>
        </div>
        <div v-if="form.ringMusicMode === 'MOH'">
          <label class="pbx-label">{{ t('ringGroups.fields.mohClass') }}</label>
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
        <div class="space-y-2">
          <label class="pbx-label">{{ t('ringGroups.fields.connectingAudio') }}</label>
          <div class="flex flex-wrap items-center gap-3">
            <select v-model="form.connectingAudioId" class="pbx-input flex-1">
              <option :value="null">{{ t('ringGroups.fields.noAudio') }}</option>
              <option v-for="audio in announcementOptions" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="form.connectingAudioId != null"
              :src="pbxApi.audioStreamUrl(form.connectingAudioId)"
            />
          </div>
          <p class="pbx-hint">{{ t('ringGroups.fields.connectingAudioHint') }}</p>
        </div>
        <div class="space-y-2">
          <label class="pbx-label">{{ t('ringGroups.fields.unavailableAudio') }}</label>
          <div class="flex flex-wrap items-center gap-3">
            <select v-model="form.unavailableAudioId" class="pbx-input flex-1">
              <option :value="null">{{ t('ringGroups.fields.noAudio') }}</option>
              <option v-for="audio in announcementOptions" :key="audio.id" :value="audio.id">
                {{ audio.name }}
              </option>
            </select>
            <AudioPlayer
              v-if="form.unavailableAudioId != null"
              :src="pbxApi.audioStreamUrl(form.unavailableAudioId)"
            />
          </div>
          <p class="pbx-hint">{{ t('ringGroups.fields.unavailableAudioHint') }}</p>
        </div>
        <DestinationPicker v-model="form.failoverDest" :label="t('ringGroups.fields.failover')" />
        <div
          v-if="form.unavailableAudioId != null && form.failoverDest.type === 'VOICEMAIL'"
          class="rounded-lg border border-line bg-canvas p-3"
        >
          <label class="flex items-start gap-2.5 text-sm text-ink">
            <input
              v-model="form.voicemailSkipGreeting"
              type="checkbox"
              class="mt-0.5 h-4 w-4 accent-emerald-600"
            />
            <span>
              <span class="block font-medium">{{ t('ringGroups.fields.voicemailSkipGreeting') }}</span>
              <span class="mt-0.5 block text-xs text-ink-subtle">
                {{ t('ringGroups.fields.voicemailSkipGreetingHint') }}
              </span>
            </span>
          </label>
        </div>
        <label class="flex items-center gap-2 text-sm text-ink">
          <input v-model="form.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
          {{ t('common.enabled') }}
        </label>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="drawerOpen = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="rg-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
