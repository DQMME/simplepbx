<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, Grid3x3 } from 'lucide-vue-next'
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
import { defaultDestination, normalizeDestination } from '@/utils/destination'
import type { Destination, IvrMenu, IvrMenuInput, IvrOption } from '@/types/pbx'

const { t } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const DIGITS = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '*', '0', '#']

const menus = ref<IvrMenu[]>([])
const loading = ref(false)
const saving = ref(false)
const drawerOpen = ref(false)
const editingId = ref<number | null>(null)
const selectedDigit = ref<string>('1')

const form = reactive<{
  name: string
  number: string
  greetingAudioId: number | null
  invalidAudioId: number | null
  timeoutAudioId: number | null
  timeoutSeconds: number
  maxRetries: number
  directDialExtensions: boolean
  invalidDest: Destination
  timeoutDest: Destination
  enabled: boolean
  digitMap: Record<string, { enabled: boolean; destination: Destination }>
}>({
  name: '',
  number: '',
  greetingAudioId: null,
  invalidAudioId: null,
  timeoutAudioId: null,
  timeoutSeconds: 10,
  maxRetries: 3,
  directDialExtensions: false,
  invalidDest: defaultDestination('HANGUP'),
  timeoutDest: defaultDestination('HANGUP'),
  enabled: true,
  digitMap: createEmptyDigitMap(),
})

function createEmptyDigitMap() {
  const map: Record<string, { enabled: boolean; destination: Destination }> = {}
  for (const d of DIGITS) {
    map[d] = { enabled: false, destination: defaultDestination('EXTENSION') }
  }
  return map
}

const greetingOptions = computed(() =>
  pbx.audioFiles.filter((a) => a.category === 'ANNOUNCEMENT'),
)

const conflictingDirectDialDigits = computed(() => {
  if (!form.directDialExtensions) return []
  return DIGITS.filter(
    (d) =>
      /^[0-9]$/.test(d) &&
      form.digitMap[d]?.enabled &&
      pbx.extensions.some((ext) => ext.number.startsWith(d)),
  )
})

const currentSlot = computed(() => form.digitMap[selectedDigit.value]!)

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    await pbx.loadReferenceData()
    const list = await pbxApi.listIvrs()
    menus.value = list
    pbx.ivrs = list
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingId.value = null
  selectedDigit.value = '1'
  form.name = ''
  form.number = ''
  form.greetingAudioId = null
  form.invalidAudioId = null
  form.timeoutAudioId = null
  form.timeoutSeconds = 10
  form.maxRetries = 3
  form.directDialExtensions = false
  form.invalidDest = defaultDestination('HANGUP')
  form.timeoutDest = defaultDestination('HANGUP')
  form.enabled = true
  form.digitMap = createEmptyDigitMap()
  drawerOpen.value = true
}

function openEdit(menu: IvrMenu): void {
  editingId.value = menu.id
  selectedDigit.value = '1'
  form.name = menu.name
  form.number = menu.number ?? ''
  form.greetingAudioId = menu.greetingAudioId ?? null
  form.invalidAudioId = menu.invalidAudioId ?? null
  form.timeoutAudioId = menu.timeoutAudioId ?? null
  form.timeoutSeconds = menu.timeoutSeconds
  form.maxRetries = menu.maxRetries
  form.directDialExtensions = menu.directDialExtensions
  form.invalidDest = { ...menu.invalidDest }
  form.timeoutDest = { ...menu.timeoutDest }
  form.enabled = menu.enabled
  const map = createEmptyDigitMap()
  for (const opt of menu.options ?? []) {
    if (map[opt.digit]) {
      map[opt.digit] = { enabled: true, destination: { ...opt.destination } }
    }
  }
  form.digitMap = map
  drawerOpen.value = true
}

async function saveMenu(): Promise<void> {
  if (!form.name.trim()) {
    toast.warning(t('common.validationError'))
    return
  }
  saving.value = true
  const options: IvrOption[] = []
  for (const d of DIGITS) {
    const slot = form.digitMap[d]
    if (slot?.enabled) {
      options.push({ digit: d, destination: normalizeDestination(slot.destination) })
    }
  }
  const payload: IvrMenuInput = {
    name: form.name.trim(),
    number: form.number.trim() || null,
    greetingAudioId: form.greetingAudioId,
    invalidAudioId: form.invalidAudioId,
    timeoutAudioId: form.timeoutAudioId,
    timeoutSeconds: form.timeoutSeconds,
    maxRetries: form.maxRetries,
    directDialExtensions: form.directDialExtensions,
    invalidDest: normalizeDestination(form.invalidDest),
    timeoutDest: normalizeDestination(form.timeoutDest),
    options,
    enabled: form.enabled,
  }
  try {
    if (editingId.value == null) await pbxApi.createIvr(payload)
    else await pbxApi.updateIvr(editingId.value, payload)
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

async function deleteMenu(menu: IvrMenu): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: menu.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteIvr(menu.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

function greetingName(audioId: number | null | undefined): string {
  if (audioId == null) return '—'
  return pbx.audioFiles.find((a) => a.id === audioId)?.name ?? `#${audioId}`
}

onMounted(() => {
  void loadAll()
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('ivr.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('ivr.subtitle') }}</p>
      </div>
      <button type="button" class="pbx-btn pbx-btn-primary h-9" @click="openCreate">
        <Plus class="h-4 w-4" />
        {{ t('ivr.create') }}
      </button>
    </header>

    <EmptyState
      v-if="!loading && menus.length === 0"
      :icon="Grid3x3"
      :title="t('ivr.emptyTitle')"
      :description="t('ivr.emptyBody')"
    >
      <template #action>
        <button type="button" class="pbx-btn pbx-btn-primary" @click="openCreate">
          <Plus class="h-4 w-4" />
          {{ t('ivr.create') }}
        </button>
      </template>
    </EmptyState>

    <section v-else class="pbx-card overflow-hidden">
      <div class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('common.name') }}</th>
              <th>{{ t('common.number') }}</th>
              <th>{{ t('ivr.fields.greeting') }}</th>
              <th>{{ t('ivr.fields.keypad') }}</th>
              <th>{{ t('common.timeout') }}</th>
              <th class="text-right">{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="menu in menus" :key="menu.id" :class="menu.enabled ? '' : 'opacity-60'">
              <td class="font-medium text-ink">{{ menu.name }}</td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">{{ menu.number || '—' }}</td>
              <td class="text-xs text-ink-muted">{{ greetingName(menu.greetingAudioId) }}</td>
              <td>
                <div class="flex flex-wrap gap-1">
                  <StatusBadge v-for="opt in menu.options" :key="opt.digit" :label="opt.digit" tone="zinc" mono />
                </div>
              </td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">
                {{ menu.timeoutSeconds }}{{ t('common.secondsShort') }} × {{ menu.maxRetries }}
              </td>
              <td class="text-right">
                <div class="inline-flex items-center gap-1">
                  <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openEdit(menu)">
                    <Pencil class="h-3.5 w-3.5" />
                  </button>
                  <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteMenu(menu)">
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
      :title="editingId == null ? t('ivr.createTitle') : t('ivr.editTitle')"
      width-class="max-w-2xl"
      @close="drawerOpen = false"
    >
      <form id="ivr-form" class="space-y-5" @submit.prevent="saveMenu">
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('ivr.fields.name') }}</label>
            <input v-model="form.name" type="text" class="pbx-input" required />
          </div>
          <div>
            <label class="pbx-label">{{ t('ivr.fields.number') }}</label>
            <input v-model="form.number" type="text" class="pbx-input font-mono tabular-nums" placeholder="7000" />
            <p class="pbx-hint">{{ t('common.internalNumberHint', { example: '7000' }) }}</p>
          </div>
        </div>
        <div class="space-y-2">
          <label class="pbx-label">{{ t('ivr.fields.greeting') }}</label>
          <div class="flex flex-wrap items-center gap-3">
            <select v-model="form.greetingAudioId" class="pbx-input flex-1">
              <option :value="null">{{ t('ivr.fields.noGreeting') }}</option>
              <option v-for="audio in greetingOptions" :key="audio.id" :value="audio.id">{{ audio.name }}</option>
            </select>
            <AudioPlayer v-if="form.greetingAudioId != null" :src="pbxApi.audioStreamUrl(form.greetingAudioId)" />
          </div>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('ivr.fields.invalidAudio') }}</label>
            <select v-model="form.invalidAudioId" class="pbx-input">
              <option :value="null">{{ t('ivr.fields.noGreeting') }}</option>
              <option v-for="audio in greetingOptions" :key="audio.id" :value="audio.id">{{ audio.name }}</option>
            </select>
          </div>
          <div>
            <label class="pbx-label">{{ t('ivr.fields.timeoutAudio') }}</label>
            <select v-model="form.timeoutAudioId" class="pbx-input">
              <option :value="null">{{ t('ivr.fields.noGreeting') }}</option>
              <option v-for="audio in greetingOptions" :key="audio.id" :value="audio.id">{{ audio.name }}</option>
            </select>
          </div>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('ivr.fields.timeoutSeconds') }}</label>
            <input v-model.number="form.timeoutSeconds" type="number" min="2" max="60" class="pbx-input font-mono tabular-nums" />
          </div>
          <div>
            <label class="pbx-label">{{ t('ivr.fields.maxRetries') }}</label>
            <input v-model.number="form.maxRetries" type="number" min="1" max="10" class="pbx-input font-mono tabular-nums" />
          </div>
        </div>
        <div class="space-y-3">
          <label class="pbx-label">{{ t('ivr.fields.keypad') }}</label>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-5">
            <div class="grid grid-cols-3 gap-1.5 sm:col-span-2">
              <button
                v-for="digit in DIGITS"
                :key="digit"
                type="button"
                class="flex h-11 flex-col items-center justify-center rounded-lg border font-mono text-sm font-medium transition-colors"
                :class="
                  selectedDigit === digit
                    ? 'border-emerald-500 bg-emerald-50 text-emerald-800 dark:bg-emerald-500/15 dark:text-emerald-300'
                    : form.digitMap[digit]?.enabled
                      ? 'border-line-strong bg-surface text-ink'
                      : 'border-line bg-canvas text-ink-subtle hover:bg-subtle'
                "
                @click="selectedDigit = digit"
              >
                <span>{{ digit }}</span>
                <span v-if="form.digitMap[digit]?.enabled" class="mt-0.5 h-1 w-1 rounded-full bg-emerald-500" />
              </button>
            </div>
            <div class="space-y-3 rounded-lg border border-line bg-canvas p-4 sm:col-span-3">
              <div class="flex items-center justify-between">
                <span class="font-mono text-sm font-semibold text-ink">{{ selectedDigit }}</span>
                <label class="flex items-center gap-2 text-xs font-medium text-ink">
                  <input v-model="currentSlot.enabled" type="checkbox" class="h-3.5 w-3.5 accent-emerald-600" />
                  {{ currentSlot.enabled ? t('common.enabled') : t('ivr.unassigned') }}
                </label>
              </div>
              <DestinationPicker
                v-if="currentSlot.enabled"
                v-model="currentSlot.destination"
                :label="t('routing.inbound.destination')"
                compact
              />
            </div>
          </div>
        </div>
        <DestinationPicker v-model="form.invalidDest" :label="t('ivr.fields.invalidDestination')" />
        <DestinationPicker v-model="form.timeoutDest" :label="t('ivr.fields.timeoutDestination')" />
        <div class="flex flex-wrap gap-5">
          <label class="flex items-center gap-2 text-sm text-ink">
            <input v-model="form.directDialExtensions" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('ivr.fields.directDial') }}
          </label>
          <label class="flex items-center gap-2 text-sm text-ink">
            <input v-model="form.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
            {{ t('common.enabled') }}
          </label>
        </div>
        <p
          v-if="conflictingDirectDialDigits.length > 0"
          class="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
        >
          {{ t('ivr.fields.directDialConflict', { digits: conflictingDirectDialDigits.join(', ') }) }}
        </p>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="drawerOpen = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="ivr-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
