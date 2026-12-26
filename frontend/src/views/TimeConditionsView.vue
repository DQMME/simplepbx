<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, Clock, CalendarDays } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import SlideOver from '@/components/common/SlideOver.vue'
import DestinationPicker from '@/components/common/DestinationPicker.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { defaultDestination, formatDestinationSummary, normalizeDestination } from '@/utils/destination'
import { formatDate } from '@/utils/format'
import type {
  DestinationType,
  Holiday,
  HolidayInput,
  TimeCondition,
  TimeConditionInput,
  TimeGroup,
  TimeGroupInput,
  TimeOverrideMode,
} from '@/types/pbx'

const { t, locale } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const tab = ref<'conditions' | 'groups' | 'holidays'>('conditions')
const conditions = ref<TimeCondition[]>([])
const groups = ref<TimeGroup[]>([])
const holidays = ref<Holiday[]>([])
const holidayYear = ref(new Date().getFullYear())
const loading = ref(false)
const saving = ref(false)

function destText(dest: TimeCondition['matchDest']): string {
  return formatDestinationSummary(dest, {
    typeLabel: (type: DestinationType) => t(`destinations.types.${type}`),
    resolveName: (type, id) => pbx.resolveDestinationName(type, id),
  })
}

const condDrawer = ref(false)
const editingCondId = ref<number | null>(null)
const condForm = reactive<TimeConditionInput>({
  name: '',
  timeGroupId: null,
  useHolidays: true,
  manualOverride: 'AUTO',
  matchDest: defaultDestination('EXTENSION'),
  noMatchDest: defaultDestination('VOICEMAIL'),
})

const groupDrawer = ref(false)
const editingGroupId = ref<number | null>(null)
const groupForm = reactive<TimeGroupInput>({
  name: '',
  rules: [{ startTime: '08:00', endTime: '17:00', daysOfWeek: 'mon-fri' }],
})

const holidayDrawer = ref(false)
const holidayForm = reactive<HolidayInput>({
  name: '',
  date: `${new Date().getFullYear()}-01-01`,
  recurring: true,
})

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    await pbx.loadReferenceData()
    const [c, g, h] = await Promise.all([
      pbxApi.listTimeConditions(),
      pbxApi.listTimeGroups(),
      pbxApi.listHolidays(),
    ])
    conditions.value = c
    groups.value = g
    holidays.value = h
    pbx.timeConditions = c
    pbx.timeGroups = g
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

async function setOverride(cond: TimeCondition, mode: TimeOverrideMode): Promise<void> {
  try {
    const updated = await pbxApi.overrideTimeCondition(cond.id, mode)
    const idx = conditions.value.findIndex((c) => c.id === cond.id)
    if (idx !== -1) conditions.value[idx] = updated
    toast.success(t('timeConditions.conditions.overrideUpdated'))
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  }
}

function openCondCreate(): void {
  editingCondId.value = null
  Object.assign(condForm, {
    name: '',
    timeGroupId: groups.value[0]?.id ?? null,
    useHolidays: true,
    manualOverride: 'AUTO',
    matchDest: defaultDestination('EXTENSION'),
    noMatchDest: defaultDestination('VOICEMAIL'),
  })
  condDrawer.value = true
}

function openCondEdit(cond: TimeCondition): void {
  editingCondId.value = cond.id
  Object.assign(condForm, {
    name: cond.name,
    timeGroupId: cond.timeGroupId ?? null,
    useHolidays: cond.useHolidays,
    manualOverride: cond.manualOverride,
    matchDest: { ...cond.matchDest },
    noMatchDest: { ...cond.noMatchDest },
  })
  condDrawer.value = true
}

async function saveCond(): Promise<void> {
  if (!condForm.name.trim()) return
  saving.value = true
  const payload: TimeConditionInput = {
    ...condForm,
    name: condForm.name.trim(),
    matchDest: normalizeDestination(condForm.matchDest),
    noMatchDest: normalizeDestination(condForm.noMatchDest),
  }
  try {
    if (editingCondId.value == null) await pbxApi.createTimeCondition(payload)
    else await pbxApi.updateTimeCondition(editingCondId.value, payload)
    toast.success(t('common.saveSuccess'))
    condDrawer.value = false
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function deleteCond(cond: TimeCondition): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: cond.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteTimeCondition(cond.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

function openGroupCreate(): void {
  editingGroupId.value = null
  groupForm.name = ''
  groupForm.rules = [{ startTime: '08:00', endTime: '17:00', daysOfWeek: 'mon-fri' }]
  groupDrawer.value = true
}

function openGroupEdit(group: TimeGroup): void {
  editingGroupId.value = group.id
  groupForm.name = group.name
  groupForm.rules = group.rules.map((r) => ({ ...r }))
  groupDrawer.value = true
}

async function saveGroup(): Promise<void> {
  if (!groupForm.name.trim()) return
  saving.value = true
  try {
    const payload: TimeGroupInput = {
      name: groupForm.name.trim(),
      rules: groupForm.rules,
    }
    if (editingGroupId.value == null) await pbxApi.createTimeGroup(payload)
    else await pbxApi.updateTimeGroup(editingGroupId.value, payload)
    toast.success(t('common.saveSuccess'))
    groupDrawer.value = false
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function deleteGroup(group: TimeGroup): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: group.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteTimeGroup(group.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

async function saveHoliday(): Promise<void> {
  if (!holidayForm.name.trim() || !holidayForm.date) return
  saving.value = true
  try {
    await pbxApi.createHoliday({
      name: holidayForm.name.trim(),
      date: holidayForm.date,
      recurring: holidayForm.recurring,
    })
    toast.success(t('common.saveSuccess'))
    holidayDrawer.value = false
    holidayForm.name = ''
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function loadGermanPreset(): Promise<void> {
  saving.value = true
  try {
    await pbxApi.loadGermanHolidays(holidayYear.value)
    toast.success(t('timeConditions.holidays.loadedGerman', { year: holidayYear.value }))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  } finally {
    saving.value = false
  }
}

async function deleteHoliday(holiday: Holiday): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: holiday.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteHoliday(holiday.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

function groupName(id: number | null | undefined): string {
  if (id == null) return '—'
  return groups.value.find((g) => g.id === id)?.name ?? `#${id}`
}

onMounted(() => {
  void loadAll()
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('timeConditions.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('timeConditions.subtitle') }}</p>
      </div>
      <div class="flex items-center gap-2">
        <template v-if="tab === 'holidays'">
          <input
            v-model.number="holidayYear"
            type="number"
            min="2020"
            max="2040"
            class="pbx-input h-9 w-24 font-mono text-xs tabular-nums"
            :aria-label="t('timeConditions.holidays.year')"
          />
          <button type="button" class="pbx-btn pbx-btn-secondary h-9" :disabled="saving" @click="loadGermanPreset">
            <CalendarDays class="h-3.5 w-3.5" />
            {{ t('timeConditions.holidays.loadGerman') }}
          </button>
        </template>
        <button
          type="button"
          class="pbx-btn pbx-btn-primary h-9"
          @click="
            tab === 'conditions'
              ? openCondCreate()
              : tab === 'groups'
                ? openGroupCreate()
                : (holidayDrawer = true)
          "
        >
          <Plus class="h-4 w-4" />
          {{
            tab === 'conditions'
              ? t('timeConditions.conditions.create')
              : tab === 'groups'
                ? t('timeConditions.groups.create')
                : t('timeConditions.holidays.create')
          }}
        </button>
      </div>
    </header>

    <div class="flex gap-1 border-b border-line pb-2">
      <button
        v-for="item in [
          { id: 'conditions', label: t('timeConditions.tabs.conditions') },
          { id: 'groups', label: t('timeConditions.tabs.groups') },
          { id: 'holidays', label: t('timeConditions.tabs.holidays') },
        ]"
        :key="item.id"
        type="button"
        class="rounded-md px-3 py-1.5 text-sm font-medium transition-colors"
        :class="tab === item.id ? 'bg-subtle text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink'"
        @click="tab = item.id as 'conditions' | 'groups' | 'holidays'"
      >
        {{ item.label }}
      </button>
    </div>

    <template v-if="tab === 'conditions'">
      <EmptyState
        v-if="!loading && conditions.length === 0"
        :icon="Clock"
        :title="t('timeConditions.conditions.emptyTitle')"
        :description="t('timeConditions.conditions.emptyBody')"
      />
      <section v-else class="pbx-card overflow-hidden">
        <div class="overflow-x-auto">
          <table class="pbx-table">
            <thead>
              <tr>
                <th>{{ t('common.name') }}</th>
                <th>{{ t('timeConditions.conditions.timeGroup') }}</th>
                <th>{{ t('timeConditions.conditions.matchDestination') }}</th>
                <th>{{ t('timeConditions.conditions.noMatchDestination') }}</th>
                <th>{{ t('timeConditions.conditions.override') }}</th>
                <th class="text-right">{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="cond in conditions" :key="cond.id">
                <td class="font-medium text-ink">{{ cond.name }}</td>
                <td class="text-xs text-ink-muted">{{ groupName(cond.timeGroupId) }}</td>
                <td class="text-xs text-ink">{{ destText(cond.matchDest) }}</td>
                <td class="text-xs text-ink-muted">{{ destText(cond.noMatchDest) }}</td>
                <td>
                  <div class="inline-flex rounded-md border border-line bg-canvas p-0.5">
                    <button
                      v-for="ov in [
                        { id: 'AUTO', label: t('status.auto') },
                        { id: 'FORCE_OPEN', label: t('status.forceOpen') },
                        { id: 'FORCE_CLOSED', label: t('status.forceClosed') },
                      ]"
                      :key="ov.id"
                      type="button"
                      class="rounded px-2 py-1 text-[11px] font-medium transition-colors"
                      :class="
                        cond.manualOverride === ov.id
                          ? ov.id === 'FORCE_OPEN'
                            ? 'bg-emerald-700 text-white'
                            : ov.id === 'FORCE_CLOSED'
                              ? 'bg-rose-600 text-white'
                              : 'bg-surface text-ink shadow-xs'
                          : 'text-ink-muted hover:text-ink'
                      "
                      @click="setOverride(cond, ov.id as TimeOverrideMode)"
                    >
                      {{ ov.label }}
                    </button>
                  </div>
                </td>
                <td class="text-right">
                  <div class="inline-flex items-center gap-1">
                    <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openCondEdit(cond)">
                      <Pencil class="h-3.5 w-3.5" />
                    </button>
                    <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteCond(cond)">
                      <Trash2 class="h-3.5 w-3.5" />
                    </button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <template v-else-if="tab === 'groups'">
      <EmptyState
        v-if="!loading && groups.length === 0"
        :icon="Clock"
        :title="t('timeConditions.groups.emptyTitle')"
        :description="t('timeConditions.groups.emptyBody')"
      />
      <section v-else class="pbx-card overflow-hidden">
        <div class="overflow-x-auto">
          <table class="pbx-table">
            <thead>
              <tr>
                <th>{{ t('common.name') }}</th>
                <th>{{ t('timeConditions.groups.rules') }}</th>
                <th class="text-right">{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="group in groups" :key="group.id">
                <td class="font-medium text-ink">{{ group.name }}</td>
                <td>
                  <div class="flex flex-wrap gap-1">
                    <StatusBadge
                      v-for="(rule, idx) in group.rules"
                      :key="idx"
                      :label="`${rule.daysOfWeek} ${rule.startTime}–${rule.endTime}`"
                      tone="zinc"
                      mono
                    />
                  </div>
                </td>
                <td class="text-right">
                  <div class="inline-flex items-center gap-1">
                    <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openGroupEdit(group)">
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
    </template>

    <template v-else>
      <EmptyState
        v-if="!loading && holidays.length === 0"
        :icon="CalendarDays"
        :title="t('timeConditions.holidays.emptyTitle')"
        :description="t('timeConditions.holidays.emptyBody')"
      >
        <template #action>
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="loadGermanPreset">
            <CalendarDays class="h-4 w-4" />
            {{ t('timeConditions.holidays.loadGerman') }}
          </button>
        </template>
      </EmptyState>
      <section v-else class="pbx-card overflow-hidden">
        <div class="overflow-x-auto">
          <table class="pbx-table">
            <thead>
              <tr>
                <th>{{ t('timeConditions.holidays.date') }}</th>
                <th>{{ t('timeConditions.holidays.name') }}</th>
                <th>{{ t('timeConditions.holidays.recurring') }}</th>
                <th class="text-right">{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="holiday in holidays" :key="holiday.id">
                <td class="font-mono text-xs tabular-nums">{{ formatDate(holiday.date, locale) }}</td>
                <td class="font-medium text-ink">{{ holiday.name }}</td>
                <td class="text-xs text-ink-muted">{{ holiday.recurring ? t('common.yes') : t('common.no') }}</td>
                <td class="text-right">
                  <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteHoliday(holiday)">
                    <Trash2 class="h-3.5 w-3.5" />
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>
    </template>

    <SlideOver
      :open="condDrawer"
      :title="editingCondId == null ? t('timeConditions.conditions.createTitle') : t('timeConditions.conditions.editTitle')"
      @close="condDrawer = false"
    >
      <form id="tc-form" class="space-y-4" @submit.prevent="saveCond">
        <div>
          <label class="pbx-label">{{ t('common.name') }}</label>
          <input v-model="condForm.name" type="text" class="pbx-input" required />
        </div>
        <div>
          <label class="pbx-label">{{ t('timeConditions.conditions.timeGroup') }}</label>
          <select v-model="condForm.timeGroupId" class="pbx-input">
            <option :value="null">{{ t('common.none') }}</option>
            <option v-for="g in groups" :key="g.id" :value="g.id">{{ g.name }}</option>
          </select>
        </div>
        <DestinationPicker v-model="condForm.matchDest" :label="t('timeConditions.conditions.matchDestination')" />
        <DestinationPicker v-model="condForm.noMatchDest" :label="t('timeConditions.conditions.noMatchDestination')" />
        <label class="flex items-center gap-2 text-sm text-ink">
          <input v-model="condForm.useHolidays" type="checkbox" class="h-4 w-4 accent-emerald-600" />
          {{ t('timeConditions.conditions.checkHolidays') }}
        </label>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="condDrawer = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="tc-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>

    <SlideOver
      :open="groupDrawer"
      :title="editingGroupId == null ? t('timeConditions.groups.createTitle') : t('timeConditions.groups.editTitle')"
      @close="groupDrawer = false"
    >
      <form id="tg-form" class="space-y-4" @submit.prevent="saveGroup">
        <div>
          <label class="pbx-label">{{ t('common.name') }}</label>
          <input v-model="groupForm.name" type="text" class="pbx-input" required />
        </div>
        <div class="space-y-2.5">
          <div class="flex items-center justify-between">
            <label class="pbx-label mb-0">{{ t('timeConditions.groups.rules') }}</label>
            <button
              type="button"
              class="pbx-btn pbx-btn-secondary h-7 px-2.5 text-xs"
              @click="groupForm.rules.push({ startTime: '09:00', endTime: '18:00', daysOfWeek: 'mon-fri' })"
            >
              <Plus class="h-3 w-3" />
              {{ t('timeConditions.groups.addRule') }}
            </button>
          </div>
          <div
            v-for="(rule, idx) in groupForm.rules"
            :key="idx"
            class="grid grid-cols-1 gap-2 rounded-lg border border-line bg-canvas p-3 sm:grid-cols-4"
          >
            <input v-model="rule.daysOfWeek" type="text" class="pbx-input font-mono text-xs" placeholder="mon-fri" />
            <input v-model="rule.startTime" type="time" class="pbx-input font-mono text-xs" :aria-label="t('timeConditions.groups.startTime')" />
            <input v-model="rule.endTime" type="time" class="pbx-input font-mono text-xs" :aria-label="t('timeConditions.groups.endTime')" />
            <button
              type="button"
              class="pbx-btn pbx-btn-ghost h-9 px-2 text-xs hover:text-rose-600"
              :disabled="groupForm.rules.length <= 1"
              @click="groupForm.rules.splice(idx, 1)"
            >
              <Trash2 class="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="groupDrawer = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="tg-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>

    <SlideOver :open="holidayDrawer" :title="t('timeConditions.holidays.createTitle')" @close="holidayDrawer = false">
      <form id="hol-form" class="space-y-4" @submit.prevent="saveHoliday">
        <div>
          <label class="pbx-label">{{ t('timeConditions.holidays.name') }}</label>
          <input v-model="holidayForm.name" type="text" class="pbx-input" required />
        </div>
        <div>
          <label class="pbx-label">{{ t('timeConditions.holidays.date') }}</label>
          <input v-model="holidayForm.date" type="date" class="pbx-input font-mono text-xs" required />
        </div>
        <label class="flex items-center gap-2 text-sm text-ink">
          <input v-model="holidayForm.recurring" type="checkbox" class="h-4 w-4 accent-emerald-600" />
          {{ t('timeConditions.holidays.recurring') }}
        </label>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="holidayDrawer = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="hol-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
