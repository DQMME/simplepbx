<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { Download, PhoneCall, Search, ChevronLeft, ChevronRight } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { useToastStore } from '@/stores/toast'
import StatusBadge, { type BadgeTone } from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatDateTime, formatDuration } from '@/utils/format'
import type { CdrRecord } from '@/types/pbx'

const { t, locale } = useI18n()
const live = useLiveStore()
const toast = useToastStore()

const records = ref<CdrRecord[]>([])
const total = ref(0)
const pageSize = 25
const page = ref(1)
const loading = ref(false)

const filters = reactive({
  search: '',
  direction: '',
  disposition: '',
  from: '',
  to: '',
})

async function exportCsv(): Promise<void> {
  try {
    await pbxApi.downloadCdrCsv({
      search: filters.search.trim() || undefined,
      direction: filters.direction || undefined,
      disposition: filters.disposition || undefined,
      from: filters.from || undefined,
      to: filters.to || undefined,
    })
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}

const rangeFrom = computed(() => (total.value === 0 ? 0 : (page.value - 1) * pageSize + 1))
const rangeTo = computed(() => Math.min(total.value, (page.value - 1) * pageSize + records.value.length))
const hasPrev = computed(() => page.value > 1)
const hasNext = computed(() => page.value * pageSize < total.value)

async function loadCdrs(): Promise<void> {
  loading.value = true
  try {
    const res = await pbxApi.listCdrs({
      search: filters.search.trim() || undefined,
      direction: filters.direction || undefined,
      disposition: filters.disposition || undefined,
      from: filters.from || undefined,
      to: filters.to || undefined,
      page: page.value,
      pageSize,
    })
    records.value = res.items ?? []
    total.value = res.total ?? records.value.length
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function applyFilters(): void {
  page.value = 1
  void loadCdrs()
}

function clearFilters(): void {
  filters.search = ''
  filters.direction = ''
  filters.disposition = ''
  filters.from = ''
  filters.to = ''
  page.value = 1
  void loadCdrs()
}

function prevPage(): void {
  if (!hasPrev.value) return
  page.value -= 1
  void loadCdrs()
}

function nextPage(): void {
  if (!hasNext.value) return
  page.value += 1
  void loadCdrs()
}

function dispositionTone(disposition: string): BadgeTone {
  const norm = disposition.toUpperCase()
  if (norm === 'ANSWERED') return 'emerald'
  if (norm === 'NO ANSWER' || norm === 'BUSY') return 'amber'
  if (norm === 'FAILED') return 'rose'
  return 'zinc'
}

function dispositionLabel(disposition: string): string {
  const norm = disposition.toUpperCase()
  if (norm === 'ANSWERED') return t('status.answered')
  if (norm === 'NO ANSWER') return t('status.noAnswer')
  if (norm === 'BUSY') return t('status.busy')
  if (norm === 'FAILED') return t('status.failed')
  return disposition
}

function directionLabel(direction: string): string {
  const norm = direction.toUpperCase()
  if (norm === 'INBOUND') return t('status.inbound')
  if (norm === 'OUTBOUND') return t('status.outbound')
  return t('status.internal')
}

let searchDebounce: ReturnType<typeof setTimeout> | null = null
watch(
  () => filters.search,
  () => {
    if (searchDebounce) clearTimeout(searchDebounce)
    searchDebounce = setTimeout(applyFilters, 300)
  },
)

watch(
  () => live.cdrRevision,
  () => {
    if (page.value === 1) {
      void loadCdrs()
    }
  },
)

onMounted(() => {
  void loadCdrs()
})

onBeforeUnmount(() => {
  if (searchDebounce) {
    clearTimeout(searchDebounce)
    searchDebounce = null
  }
})
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('callLog.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('callLog.subtitle') }}</p>
      </div>
      <button type="button" class="pbx-btn pbx-btn-secondary h-9" @click="exportCsv">
        <Download class="h-3.5 w-3.5" />
        {{ t('common.exportCsv') }}
      </button>
    </header>

    <section class="pbx-card grid grid-cols-1 gap-3 p-4 md:grid-cols-6">
      <div class="relative md:col-span-2">
        <Search class="pointer-events-none absolute top-1/2 left-3 h-4 w-4 -translate-y-1/2 text-ink-subtle" />
        <input
          v-model="filters.search"
          type="search"
          class="pbx-input pl-9"
          :placeholder="t('callLog.searchPlaceholder')"
        />
      </div>

      <select v-model="filters.direction" class="pbx-input" :aria-label="t('callLog.direction')" @change="applyFilters">
        <option value="">{{ t('callLog.direction') }}: {{ t('common.all') }}</option>
        <option value="INBOUND">{{ t('status.inbound') }}</option>
        <option value="OUTBOUND">{{ t('status.outbound') }}</option>
        <option value="INTERNAL">{{ t('status.internal') }}</option>
      </select>

      <select
        v-model="filters.disposition"
        class="pbx-input"
        :aria-label="t('callLog.disposition')"
        @change="applyFilters"
      >
        <option value="">{{ t('callLog.disposition') }}: {{ t('common.all') }}</option>
        <option value="ANSWERED">{{ t('status.answered') }}</option>
        <option value="NO ANSWER">{{ t('status.noAnswer') }}</option>
        <option value="BUSY">{{ t('status.busy') }}</option>
        <option value="FAILED">{{ t('status.failed') }}</option>
      </select>

      <input
        v-model="filters.from"
        type="date"
        class="pbx-input font-mono text-xs"
        :aria-label="t('callLog.fromDate')"
        @change="applyFilters"
      />
      <input
        v-model="filters.to"
        type="date"
        class="pbx-input font-mono text-xs"
        :aria-label="t('callLog.toDate')"
        @change="applyFilters"
      />
    </section>

    <EmptyState
      v-if="!loading && records.length === 0"
      :icon="PhoneCall"
      :title="t('callLog.emptyTitle')"
      :description="t('callLog.emptyBody')"
    >
      <template #action>
        <button
          v-if="filters.search || filters.direction || filters.disposition || filters.from || filters.to"
          type="button"
          class="pbx-btn pbx-btn-secondary"
          @click="clearFilters"
        >
          {{ t('common.clearFilters') }}
        </button>
      </template>
    </EmptyState>

    <section v-else class="pbx-card overflow-hidden">
      <div class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('callLog.columns.date') }}</th>
              <th>{{ t('callLog.columns.direction') }}</th>
              <th>{{ t('callLog.columns.from') }}</th>
              <th>{{ t('callLog.columns.to') }}</th>
              <th>{{ t('callLog.columns.duration') }}</th>
              <th>{{ t('callLog.columns.billsec') }}</th>
              <th>{{ t('callLog.columns.disposition') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="rec in records" :key="rec.id || rec.uniqueId">
              <td class="font-mono text-xs text-ink-muted tabular-nums whitespace-nowrap">
                {{ formatDateTime(rec.startTime, locale) }}
              </td>
              <td class="text-xs text-ink-muted">
                {{ directionLabel(rec.direction) }}
                <span v-if="rec.trunkName" class="ml-1 font-mono text-[11px] text-ink-subtle">({{ rec.trunkName }})</span>
              </td>
              <td class="font-mono text-xs font-medium text-ink tabular-nums">{{ rec.src }}</td>
              <td class="font-mono text-xs font-medium text-ink tabular-nums">{{ rec.dst }}</td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">{{ formatDuration(rec.durationSeconds) }}</td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">{{ formatDuration(rec.billsec) }}</td>
              <td>
                <StatusBadge
                  :label="dispositionLabel(rec.disposition)"
                  :tone="dispositionTone(rec.disposition)"
                />
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <footer class="flex items-center justify-between border-t border-line bg-canvas px-4 py-2.5 text-xs text-ink-muted">
        <span class="font-mono tabular-nums">
          {{ t('callLog.showingRange', { from: rangeFrom, to: rangeTo, total }) }}
        </span>
        <div class="flex items-center gap-1.5">
          <button type="button" class="pbx-btn pbx-btn-secondary h-7 px-2.5 text-xs" :disabled="!hasPrev" @click="prevPage">
            <ChevronLeft class="h-3.5 w-3.5" />
            {{ t('common.previous') }}
          </button>
          <button type="button" class="pbx-btn pbx-btn-secondary h-7 px-2.5 text-xs" :disabled="!hasNext" @click="nextPage">
            {{ t('common.next') }}
            <ChevronRight class="h-3.5 w-3.5" />
          </button>
        </div>
      </footer>
    </section>
  </div>
</template>
