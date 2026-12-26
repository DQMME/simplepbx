<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { PhoneOff, RefreshCw, ArrowRight } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import StatusBadge, { type BadgeTone } from '@/components/common/StatusBadge.vue'
import { formatDateTime, formatDuration } from '@/utils/format'
import type { DashboardSummary, EndpointMode, LiveEndpoint } from '@/types/pbx'

const { t, locale } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const summary = ref<DashboardSummary | null>(null)
const loading = ref(false)

async function loadDashboard(): Promise<void> {
  loading.value = true
  try {
    const data = await pbxApi.dashboard()
    summary.value = data
    live.applyConfigStatus({ dirty: data.configDirty, lastAppliedAt: data.lastAppliedAt })
    if (!live.socketConnected) {
      live.amiConnected = data.amiConnected
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadDashboard()
})

watch(
  () => live.cdrRevision,
  () => {
    void loadDashboard()
  },
)

function isTrunkOnline(status: string): boolean {
  const s = status.toUpperCase()
  return s === 'REGISTERED' || s === 'REACHABLE' || s === 'OK' || s === 'ONLINE'
}

function endpointModeFor(ep: LiveEndpoint): EndpointMode {
  return ep.endpointType ?? pbx.extensions.find((ext) => ext.number === ep.number)?.endpointType ?? 'BOTH'
}

const activeCallCount = computed(() =>
  live.socketConnected ? live.calls.length : (summary.value?.activeCallCount ?? live.calls.length),
)

const kpiExtensions = computed(() => {
  if (live.endpoints.length > 0) {
    const reg = live.endpoints.filter((ep) => ep.sipOnline || ep.webrtcOnline).length
    return { value: reg, total: Math.max(summary.value?.extensionCount ?? 0, live.endpoints.length) }
  }
  return {
    value: summary.value?.onlineExtensions ?? 0,
    total: summary.value?.extensionCount ?? 0,
  }
})

const kpiTrunks = computed(() => {
  if (live.trunks.length > 0) {
    const reg = live.trunks.filter((tr) => isTrunkOnline(tr.status)).length
    return { value: reg, total: Math.max(summary.value?.trunkCount ?? 0, live.trunks.length) }
  }
  return {
    value: summary.value?.registeredTrunks ?? 0,
    total: summary.value?.trunkCount ?? 0,
  }
})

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

async function hangupCall(channel: string): Promise<void> {
  const ok = await confirm({
    title: t('dashboard.hangupConfirmTitle'),
    message: t('dashboard.hangupConfirmMessage', { channel }),
    confirmLabel: t('dashboard.hangup'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.hangupChannel(channel)
    toast.success(t('dashboard.hangupSuccess'))
    void live.refreshInitial()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.unknownError'))
  }
}
</script>

<template>
  <div class="space-y-6">
    <header class="flex flex-wrap items-end justify-between gap-4">
      <div>
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('dashboard.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('dashboard.subtitle') }}</p>
      </div>
      <button type="button" class="pbx-btn pbx-btn-secondary h-9" :disabled="loading" @click="loadDashboard">
        <RefreshCw class="h-3.5 w-3.5" :class="loading ? 'animate-spin' : ''" />
        {{ t('common.refresh') }}
      </button>
    </header>

    <!-- Single hairline-divided telemetry strip -->
    <section class="pbx-card grid grid-cols-2 md:grid-cols-4 md:divide-x md:divide-line">
      <div class="border-r border-b border-line px-5 py-4 md:border-r-0 md:border-b-0">
        <p class="text-xs font-medium text-ink-muted">{{ t('dashboard.kpi.extensions') }}</p>
        <p class="mt-1.5 font-mono text-2xl font-semibold tracking-tight text-ink tabular-nums">
          {{ kpiExtensions.value }}
          <span class="text-sm font-normal text-ink-subtle">/ {{ kpiExtensions.total }}</span>
        </p>
      </div>
      <div class="border-b border-line px-5 py-4 md:border-b-0">
        <p class="text-xs font-medium text-ink-muted">{{ t('dashboard.kpi.trunks') }}</p>
        <p class="mt-1.5 font-mono text-2xl font-semibold tracking-tight text-ink tabular-nums">
          {{ kpiTrunks.value }}
          <span class="text-sm font-normal text-ink-subtle">/ {{ kpiTrunks.total }}</span>
        </p>
      </div>
      <div class="border-r border-line px-5 py-4 md:border-r-0">
        <p class="text-xs font-medium text-ink-muted">{{ t('dashboard.kpi.activeCalls') }}</p>
        <p
          class="mt-1.5 font-mono text-2xl font-semibold tracking-tight tabular-nums"
          :class="activeCallCount > 0 ? 'text-emerald-600 dark:text-emerald-400' : 'text-ink'"
        >
          {{ activeCallCount }}
        </p>
      </div>
      <div class="px-5 py-4">
        <p class="text-xs font-medium text-ink-muted">{{ t('dashboard.kpi.callsToday') }}</p>
        <p class="mt-1.5 font-mono text-2xl font-semibold tracking-tight text-ink tabular-nums">
          {{ summary?.callsToday ?? 0 }}
        </p>
      </div>
    </section>

    <!-- Active calls -->
    <section class="pbx-card overflow-hidden">
      <div class="flex items-center justify-between border-b border-line px-5 py-3.5">
        <h2 class="text-sm font-semibold text-ink">{{ t('dashboard.activeCallsTitle') }}</h2>
        <StatusBadge
          :label="String(live.calls.length)"
          :tone="live.calls.length > 0 ? 'emerald' : 'zinc'"
          :dot="live.calls.length > 0"
          :pulse="live.calls.length > 0"
          mono
        />
      </div>

      <div v-if="live.calls.length === 0" class="px-5 py-8 text-center text-sm text-ink-muted">
        {{ t('dashboard.activeCallsEmpty') }}
      </div>
      <div v-else class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('dashboard.caller') }}</th>
              <th>{{ t('dashboard.callee') }}</th>
              <th>{{ t('dashboard.state') }}</th>
              <th>{{ t('dashboard.duration') }}</th>
              <th class="text-right">{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="call in live.calls" :key="call.channel">
              <td class="font-mono text-xs tabular-nums">
                <span class="font-medium text-ink">{{ call.callerIdNum || '—' }}</span>
                <span v-if="call.callerIdName" class="ml-1.5 font-sans text-ink-muted">{{ call.callerIdName }}</span>
              </td>
              <td class="font-mono text-xs tabular-nums">
                <span class="font-medium text-ink">{{ call.connectedLineNum || call.extension || '—' }}</span>
              </td>
              <td>
                <StatusBadge
                  :label="call.state || call.context"
                  :tone="call.state.toUpperCase().includes('RING') ? 'amber' : 'emerald'"
                  dot
                  :pulse="call.state.toUpperCase().includes('RING')"
                />
              </td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">
                {{ formatDuration(call.durationSeconds) }}
              </td>
              <td class="text-right">
                <button
                  type="button"
                  class="pbx-btn pbx-btn-danger h-7 px-2.5 text-xs"
                  @click="hangupCall(call.channel)"
                >
                  <PhoneOff class="h-3 w-3" />
                  {{ t('dashboard.hangup') }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- Endpoints + Trunks -->
    <div class="grid grid-cols-1 gap-6 lg:grid-cols-2">
      <section class="pbx-card overflow-hidden">
        <div class="flex items-center justify-between border-b border-line px-5 py-3.5">
          <h2 class="text-sm font-semibold text-ink">{{ t('dashboard.endpointsTitle') }}</h2>
          <router-link to="/extensions" class="text-xs font-medium text-ink-muted hover:text-ink">
            {{ t('nav.extensions') }}
          </router-link>
        </div>
        <div v-if="live.endpoints.length === 0" class="px-5 py-8 text-center text-sm text-ink-muted">
          {{ t('dashboard.endpointsEmpty') }}
        </div>
        <ul v-else class="divide-y divide-line">
          <li
            v-for="ep in live.endpoints"
            :key="ep.number"
            class="flex items-center justify-between gap-3 px-5 py-2.5"
          >
            <div class="flex min-w-0 items-center gap-3">
              <span class="font-mono text-sm font-medium text-ink tabular-nums">{{ ep.number }}</span>
              <span class="truncate text-xs text-ink-muted">{{ ep.deviceState }}</span>
            </div>
            <div class="flex shrink-0 items-center gap-2">
              <StatusBadge
                v-if="endpointModeFor(ep) === 'SIP' || endpointModeFor(ep) === 'BOTH'"
                :label="t('status.sip')"
                :tone="ep.sipOnline ? 'emerald' : 'zinc'"
                dot
              />
              <StatusBadge
                v-if="endpointModeFor(ep) === 'WEBRTC' || endpointModeFor(ep) === 'BOTH'"
                :label="t('status.webrtc')"
                :tone="ep.webrtcOnline ? 'emerald' : 'zinc'"
                dot
              />
            </div>
          </li>
        </ul>
      </section>

      <section class="pbx-card overflow-hidden">
        <div class="flex items-center justify-between border-b border-line px-5 py-3.5">
          <h2 class="text-sm font-semibold text-ink">{{ t('dashboard.trunksTitle') }}</h2>
          <router-link to="/trunks" class="text-xs font-medium text-ink-muted hover:text-ink">
            {{ t('nav.trunks') }}
          </router-link>
        </div>
        <div v-if="live.trunks.length === 0" class="px-5 py-8 text-center text-sm text-ink-muted">
          {{ t('dashboard.trunksEmpty') }}
        </div>
        <ul v-else class="divide-y divide-line">
          <li
            v-for="trunk in live.trunks"
            :key="trunk.trunkId"
            class="flex items-center justify-between gap-3 px-5 py-2.5"
          >
            <div class="min-w-0">
              <p class="truncate text-sm font-medium text-ink">{{ trunk.name }}</p>
              <p class="truncate font-mono text-[11px] text-ink-subtle">{{ trunk.authMode }}</p>
            </div>
            <StatusBadge
              :label="trunk.status"
              :tone="isTrunkOnline(trunk.status) ? 'emerald' : 'rose'"
              dot
            />
          </li>
        </ul>
      </section>
    </div>

    <!-- Recent calls -->
    <section class="pbx-card overflow-hidden">
      <div class="flex items-center justify-between border-b border-line px-5 py-3.5">
        <h2 class="text-sm font-semibold text-ink">{{ t('dashboard.recentCallsTitle') }}</h2>
        <router-link
          to="/call-log"
          class="inline-flex items-center gap-1 text-xs font-medium text-ink-muted hover:text-ink"
        >
          {{ t('dashboard.viewAllCalls') }}
          <ArrowRight class="h-3.5 w-3.5" />
        </router-link>
      </div>
      <div v-if="!summary?.recentCalls?.length" class="px-5 py-8 text-center text-sm text-ink-muted">
        {{ t('dashboard.recentCallsEmpty') }}
      </div>
      <div v-else class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('dashboard.time') }}</th>
              <th>{{ t('dashboard.direction') }}</th>
              <th>{{ t('dashboard.caller') }}</th>
              <th>{{ t('dashboard.callee') }}</th>
              <th>{{ t('dashboard.duration') }}</th>
              <th>{{ t('common.status') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="rec in summary.recentCalls" :key="rec.id || rec.uniqueId">
              <td class="font-mono text-xs text-ink-muted tabular-nums whitespace-nowrap">
                {{ formatDateTime(rec.startTime, locale) }}
              </td>
              <td class="text-xs text-ink-muted">{{ directionLabel(rec.direction) }}</td>
              <td class="font-mono text-xs tabular-nums">{{ rec.src }}</td>
              <td class="font-mono text-xs tabular-nums">{{ rec.dst }}</td>
              <td class="font-mono text-xs text-ink-muted tabular-nums">{{ formatDuration(rec.durationSeconds) }}</td>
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
    </section>
  </div>
</template>
