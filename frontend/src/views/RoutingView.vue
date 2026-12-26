<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { useI18n } from 'vue-i18n'
import { Plus, Pencil, Trash2, GitFork, Workflow, ArrowUp, ArrowDown, X } from 'lucide-vue-next'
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
import type {
  DestinationType,
  InboundRoute,
  InboundRouteInput,
  OutboundRoute,
  OutboundRouteInput,
} from '@/types/pbx'

const { t } = useI18n()
const router = useRouter()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const tab = ref<'inbound' | 'outbound'>('inbound')
const inboundRoutes = ref<InboundRoute[]>([])
const outboundRoutes = ref<OutboundRoute[]>([])
const loading = ref(false)
const saving = ref(false)

const inboundDrawer = ref(false)
const editingInboundId = ref<number | null>(null)
const inboundForm = reactive<InboundRouteInput>({
  name: '',
  trunkId: null,
  didPattern: '',
  cidFilter: '',
  cidPrefix: '',
  priority: 10,
  destination: defaultDestination('EXTENSION'),
  flow: null,
  enabled: true,
})

const outboundDrawer = ref(false)
const editingOutboundId = ref<number | null>(null)
const selectedTrunkToAdd = ref<number | ''>('')
const outboundForm = reactive<OutboundRouteInput>({
  name: '',
  dialPattern: '_0.',
  stripDigits: 0,
  prependDigits: '',
  callerIdOverride: '',
  trunkIds: [],
  priority: 10,
  enabled: true,
})

function destinationLabel(route: InboundRoute): string {
  return formatDestinationSummary(route.destination, {
    typeLabel: (type: DestinationType) => t(`destinations.types.${type}`),
    resolveName: (type, id) => pbx.resolveDestinationName(type, id),
  })
}

function trunkName(id: number | null | undefined): string {
  if (id == null) return t('routing.inbound.anyTrunk')
  return pbx.trunks.find((tr) => tr.id === id)?.name ?? `#${id}`
}

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    await pbx.loadReferenceData()
    const [inb, outb] = await Promise.all([pbxApi.listInboundRoutes(), pbxApi.listOutboundRoutes()])
    inboundRoutes.value = inb
    outboundRoutes.value = outb
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function openInboundCreate(): void {
  editingInboundId.value = null
  Object.assign(inboundForm, {
    name: '',
    trunkId: null,
    didPattern: '',
    cidFilter: '',
    cidPrefix: '',
    priority: 10,
    destination: defaultDestination('EXTENSION'),
    flow: null,
    enabled: true,
  })
  inboundDrawer.value = true
}

function openInboundEdit(route: InboundRoute): void {
  if (route.flow && route.flow.nodes?.length) {
    void router.push({ name: 'inbound-flow-edit', params: { id: route.id } })
    return
  }
  editingInboundId.value = route.id
  Object.assign(inboundForm, {
    name: route.name,
    trunkId: route.trunkId ?? null,
    didPattern: route.didPattern,
    cidFilter: route.cidFilter,
    cidPrefix: route.cidPrefix,
    priority: route.priority,
    destination: { ...route.destination },
    flow: null,
    enabled: route.enabled,
  })
  inboundDrawer.value = true
}

async function saveInbound(): Promise<void> {
  if (!inboundForm.name.trim()) {
    toast.warning(t('common.validationError'))
    return
  }
  saving.value = true
  const payload: InboundRouteInput = {
    ...inboundForm,
    name: inboundForm.name.trim(),
    didPattern: inboundForm.didPattern.trim(),
    cidFilter: inboundForm.cidFilter.trim(),
    cidPrefix: inboundForm.cidPrefix.trim(),
    destination: normalizeDestination(inboundForm.destination),
  }
  try {
    if (editingInboundId.value == null) await pbxApi.createInboundRoute(payload)
    else await pbxApi.updateInboundRoute(editingInboundId.value, payload)
    toast.success(t('common.saveSuccess'))
    inboundDrawer.value = false
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function deleteInbound(route: InboundRoute): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: route.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteInboundRoute(route.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

function openOutboundCreate(): void {
  editingOutboundId.value = null
  selectedTrunkToAdd.value = ''
  Object.assign(outboundForm, {
    name: '',
    dialPattern: '_0.',
    stripDigits: 0,
    prependDigits: '',
    callerIdOverride: '',
    trunkIds: pbx.trunks[0] ? [pbx.trunks[0].id] : [],
    priority: 10,
    enabled: true,
  })
  outboundDrawer.value = true
}

function openOutboundEdit(route: OutboundRoute): void {
  editingOutboundId.value = route.id
  selectedTrunkToAdd.value = ''
  Object.assign(outboundForm, {
    name: route.name,
    dialPattern: route.dialPattern,
    stripDigits: route.stripDigits,
    prependDigits: route.prependDigits,
    callerIdOverride: route.callerIdOverride,
    trunkIds: [...route.trunkIds],
    priority: route.priority,
    enabled: route.enabled,
  })
  outboundDrawer.value = true
}

function addOutboundTrunk(): void {
  if (typeof selectedTrunkToAdd.value !== 'number') return
  if (!outboundForm.trunkIds.includes(selectedTrunkToAdd.value)) {
    outboundForm.trunkIds.push(selectedTrunkToAdd.value)
  }
  selectedTrunkToAdd.value = ''
}

function moveTrunk(idx: number, delta: number): void {
  const target = idx + delta
  if (target < 0 || target >= outboundForm.trunkIds.length) return
  const next = [...outboundForm.trunkIds]
  const tmp = next[idx]!
  next[idx] = next[target]!
  next[target] = tmp
  outboundForm.trunkIds = next
}

function removeOutboundTrunk(idx: number): void {
  outboundForm.trunkIds.splice(idx, 1)
}

async function saveOutbound(): Promise<void> {
  if (!outboundForm.name.trim() || !outboundForm.dialPattern.trim()) {
    toast.warning(t('common.validationError'))
    return
  }
  saving.value = true
  const payload: OutboundRouteInput = {
    ...outboundForm,
    name: outboundForm.name.trim(),
    dialPattern: outboundForm.dialPattern.trim(),
    prependDigits: outboundForm.prependDigits.trim(),
    callerIdOverride: outboundForm.callerIdOverride.trim(),
  }
  try {
    if (editingOutboundId.value == null) await pbxApi.createOutboundRoute(payload)
    else await pbxApi.updateOutboundRoute(editingOutboundId.value, payload)
    toast.success(t('common.saveSuccess'))
    outboundDrawer.value = false
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    saving.value = false
  }
}

async function deleteOutbound(route: OutboundRoute): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: route.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteOutboundRoute(route.id)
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
        <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('routing.title') }}</h1>
        <p class="mt-1 text-sm text-ink-muted">{{ t('routing.subtitle') }}</p>
      </div>
      <div v-if="tab === 'inbound'" class="flex flex-wrap items-center gap-2">
        <button
          type="button"
          class="pbx-btn pbx-btn-secondary h-9"
          @click="openInboundCreate()"
        >
          <Plus class="h-4 w-4" />
          {{ t('routing.inbound.simpleRoute') }}
        </button>
        <router-link :to="{ name: 'inbound-flow-create' }" class="pbx-btn pbx-btn-primary h-9">
          <Workflow class="h-4 w-4" />
          {{ t('routing.inbound.flowCreator') }}
        </router-link>
      </div>
      <button
        v-else
        type="button"
        class="pbx-btn pbx-btn-primary h-9"
        @click="openOutboundCreate()"
      >
        <Plus class="h-4 w-4" />
        {{ t('routing.outbound.create') }}
      </button>
    </header>

    <div class="flex gap-1 border-b border-line pb-2">
      <button
        type="button"
        class="rounded-md px-3 py-1.5 text-sm font-medium transition-colors"
        :class="tab === 'inbound' ? 'bg-subtle text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink'"
        @click="tab = 'inbound'"
      >
        {{ t('routing.tabs.inbound') }}
      </button>
      <button
        type="button"
        class="rounded-md px-3 py-1.5 text-sm font-medium transition-colors"
        :class="tab === 'outbound' ? 'bg-subtle text-ink' : 'text-ink-muted hover:bg-subtle hover:text-ink'"
        @click="tab = 'outbound'"
      >
        {{ t('routing.tabs.outbound') }}
      </button>
    </div>

    <template v-if="tab === 'inbound'">
      <EmptyState
        v-if="!loading && inboundRoutes.length === 0"
        :icon="GitFork"
        :title="t('routing.inbound.emptyTitle')"
        :description="t('routing.inbound.emptyBody')"
      >
        <template #action>
          <div class="flex flex-wrap items-center justify-center gap-2">
            <button type="button" class="pbx-btn pbx-btn-secondary" @click="openInboundCreate">
              <Plus class="h-4 w-4" />
              {{ t('routing.inbound.simpleRoute') }}
            </button>
            <router-link :to="{ name: 'inbound-flow-create' }" class="pbx-btn pbx-btn-primary">
              <Workflow class="h-4 w-4" />
              {{ t('routing.inbound.flowCreator') }}
            </router-link>
          </div>
        </template>
      </EmptyState>
      <section v-else class="pbx-card overflow-hidden">
        <div class="overflow-x-auto">
          <table class="pbx-table">
            <thead>
              <tr>
                <th>{{ t('common.priority') }}</th>
                <th>{{ t('common.name') }}</th>
                <th>{{ t('routing.inbound.didPattern') }}</th>
                <th>{{ t('routing.inbound.trunk') }}</th>
                <th>{{ t('routing.inbound.destination') }}</th>
                <th class="text-right">{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="route in inboundRoutes" :key="route.id" :class="route.enabled ? '' : 'opacity-60'">
                <td class="font-mono text-xs text-ink-muted tabular-nums">{{ route.priority }}</td>
                <td class="font-medium text-ink">{{ route.name }}</td>
                <td class="font-mono text-xs tabular-nums">{{ route.didPattern || '—' }}</td>
                <td class="text-xs text-ink-muted">{{ trunkName(route.trunkId) }}</td>
                <td class="text-xs text-ink">
                  <StatusBadge
                    v-if="route.flow && route.flow.nodes?.length"
                    :label="t('routing.inbound.flowBadge', { count: route.flow.nodes.length })"
                    tone="emerald"
                    mono
                  />
                  <span v-else>{{ destinationLabel(route) }}</span>
                </td>
                <td class="text-right">
                  <div class="inline-flex items-center gap-1">
                    <router-link
                      :to="{ name: 'inbound-flow-edit', params: { id: route.id } }"
                      class="pbx-btn pbx-btn-ghost h-8 w-8 p-0"
                      :title="t('routing.inbound.openFlowEditor')"
                      :aria-label="t('routing.inbound.openFlowEditor')"
                    >
                      <Workflow class="h-3.5 w-3.5" />
                    </router-link>
                    <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openInboundEdit(route)">
                      <Pencil class="h-3.5 w-3.5" />
                    </button>
                    <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteInbound(route)">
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
        v-if="!loading && outboundRoutes.length === 0"
        :icon="GitFork"
        :title="t('routing.outbound.emptyTitle')"
        :description="t('routing.outbound.emptyBody')"
      >
        <template #action>
          <button type="button" class="pbx-btn pbx-btn-primary" @click="openOutboundCreate">
            <Plus class="h-4 w-4" />
            {{ t('routing.outbound.create') }}
          </button>
        </template>
      </EmptyState>
      <section v-else class="pbx-card overflow-hidden">
        <div class="overflow-x-auto">
          <table class="pbx-table">
            <thead>
              <tr>
                <th>{{ t('common.priority') }}</th>
                <th>{{ t('common.name') }}</th>
                <th>{{ t('routing.outbound.dialPattern') }}</th>
                <th>{{ t('routing.outbound.trunkOrder') }}</th>
                <th>{{ t('routing.outbound.callerIdOverride') }}</th>
                <th class="text-right">{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="route in outboundRoutes" :key="route.id" :class="route.enabled ? '' : 'opacity-60'">
                <td class="font-mono text-xs text-ink-muted tabular-nums">{{ route.priority }}</td>
                <td class="font-medium text-ink">{{ route.name }}</td>
                <td class="font-mono text-xs tabular-nums">
                  {{ route.dialPattern }}
                  <span v-if="route.stripDigits || route.prependDigits" class="ml-1.5 text-ink-subtle">
                    (-{{ route.stripDigits }} / {{ route.prependDigits ? `+${route.prependDigits}` : '—' }})
                  </span>
                </td>
                <td>
                  <div class="flex flex-wrap gap-1">
                    <StatusBadge
                      v-for="(tid, idx) in route.trunkIds"
                      :key="`${tid}-${idx}`"
                      :label="`${idx + 1}. ${trunkName(tid)}`"
                      tone="zinc"
                    />
                  </div>
                </td>
                <td class="font-mono text-xs text-ink-muted tabular-nums">{{ route.callerIdOverride || '—' }}</td>
                <td class="text-right">
                  <div class="inline-flex items-center gap-1">
                    <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0" :aria-label="t('common.edit')" @click="openOutboundEdit(route)">
                      <Pencil class="h-3.5 w-3.5" />
                    </button>
                    <button type="button" class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600" :aria-label="t('common.delete')" @click="deleteOutbound(route)">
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

    <SlideOver
      :open="inboundDrawer"
      :title="editingInboundId == null ? t('routing.inbound.createTitle') : t('routing.inbound.editTitle')"
      @close="inboundDrawer = false"
    >
      <form id="inbound-form" class="space-y-4" @submit.prevent="saveInbound">
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('common.name') }}</label>
            <input v-model="inboundForm.name" type="text" class="pbx-input" required />
          </div>
          <div>
            <label class="pbx-label">{{ t('common.priority') }}</label>
            <input v-model.number="inboundForm.priority" type="number" min="0" class="pbx-input font-mono tabular-nums" />
          </div>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('routing.inbound.didPattern') }}</label>
            <input
              v-model="inboundForm.didPattern"
              type="text"
              class="pbx-input font-mono text-xs"
              :placeholder="t('routing.inbound.didPlaceholder')"
            />
            <p class="pbx-hint">{{ t('routing.inbound.didHint') }}</p>
          </div>
          <div>
            <label class="pbx-label">{{ t('routing.inbound.trunk') }}</label>
            <select v-model="inboundForm.trunkId" class="pbx-input">
              <option :value="null">{{ t('routing.inbound.anyTrunk') }}</option>
              <option v-for="tr in pbx.trunks" :key="tr.id" :value="tr.id">{{ tr.name }}</option>
            </select>
          </div>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('routing.inbound.callerIdPattern') }}</label>
            <input
              v-model="inboundForm.cidFilter"
              type="text"
              class="pbx-input font-mono text-xs"
              :placeholder="t('routing.inbound.callerIdPatternPlaceholder')"
            />
            <p class="pbx-hint">{{ t('routing.inbound.callerIdPatternHint') }}</p>
          </div>
          <div>
            <label class="pbx-label">{{ t('routing.inbound.cidPrefix') }}</label>
            <input v-model="inboundForm.cidPrefix" type="text" class="pbx-input" />
          </div>
        </div>
        <DestinationPicker v-model="inboundForm.destination" :label="t('routing.inbound.destination')" />
        <label class="flex items-center gap-2.5 text-sm text-ink">
          <input v-model="inboundForm.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
          {{ t('common.enabled') }}
        </label>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="inboundDrawer = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="inbound-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>

    <SlideOver
      :open="outboundDrawer"
      :title="editingOutboundId == null ? t('routing.outbound.createTitle') : t('routing.outbound.editTitle')"
      @close="outboundDrawer = false"
    >
      <form id="outbound-form" class="space-y-4" @submit.prevent="saveOutbound">
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-3">
          <div class="sm:col-span-2">
            <label class="pbx-label">{{ t('common.name') }}</label>
            <input v-model="outboundForm.name" type="text" class="pbx-input" required />
          </div>
          <div>
            <label class="pbx-label">{{ t('common.priority') }}</label>
            <input v-model.number="outboundForm.priority" type="number" min="0" class="pbx-input font-mono tabular-nums" />
          </div>
        </div>
        <div>
          <label class="pbx-label">{{ t('routing.outbound.dialPattern') }}</label>
          <input
            v-model="outboundForm.dialPattern"
            type="text"
            class="pbx-input font-mono text-xs"
            :placeholder="t('routing.outbound.dialPatternPlaceholder')"
            required
          />
          <p class="pbx-hint">{{ t('routing.outbound.dialPatternHint') }}</p>
        </div>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <div>
            <label class="pbx-label">{{ t('routing.outbound.stripDigits') }}</label>
            <input v-model.number="outboundForm.stripDigits" type="number" min="0" max="20" class="pbx-input font-mono tabular-nums" />
            <p class="pbx-hint">{{ t('routing.outbound.stripDigitsHint') }}</p>
          </div>
          <div>
            <label class="pbx-label">{{ t('routing.outbound.prependDigits') }}</label>
            <input
              v-model="outboundForm.prependDigits"
              type="text"
              class="pbx-input font-mono tabular-nums"
              :placeholder="t('routing.outbound.prependDigitsPlaceholder')"
            />
            <p class="pbx-hint">{{ t('routing.outbound.prependDigitsHint') }}</p>
          </div>
        </div>
        <div>
          <label class="pbx-label">{{ t('routing.outbound.callerIdOverride') }}</label>
          <input
            v-model="outboundForm.callerIdOverride"
            type="text"
            class="pbx-input font-mono tabular-nums"
            :placeholder="t('routing.outbound.callerIdOverridePlaceholder')"
          />
          <p class="pbx-hint">{{ t('routing.outbound.callerIdOverrideHint') }}</p>
        </div>
        <div>
          <label class="pbx-label">{{ t('routing.outbound.trunkOrder') }}</label>
          <p class="mb-2 text-xs text-ink-subtle">{{ t('routing.outbound.trunkOrderHint') }}</p>
          <div v-if="pbx.trunks.length === 0" class="rounded-lg border border-line bg-subtle p-3 text-xs text-ink-muted">
            {{ t('routing.outbound.noTrunks') }}
          </div>
          <template v-else>
            <ul v-if="outboundForm.trunkIds.length" class="mb-2 divide-y divide-line rounded-lg border border-line bg-canvas">
              <li
                v-for="(tid, idx) in outboundForm.trunkIds"
                :key="`${tid}-${idx}`"
                class="flex items-center justify-between gap-2 px-3 py-2 text-sm"
              >
                <span class="font-mono text-xs text-ink-subtle">{{ idx + 1 }}.</span>
                <span class="flex-1 truncate font-medium text-ink">{{ trunkName(tid) }}</span>
                <div class="flex items-center gap-1">
                  <button type="button" class="rounded p-1 text-ink-subtle hover:bg-subtle hover:text-ink" :disabled="idx === 0" :aria-label="t('common.up')" @click="moveTrunk(idx, -1)">
                    <ArrowUp class="h-3.5 w-3.5" />
                  </button>
                  <button type="button" class="rounded p-1 text-ink-subtle hover:bg-subtle hover:text-ink" :disabled="idx === outboundForm.trunkIds.length - 1" :aria-label="t('common.down')" @click="moveTrunk(idx, 1)">
                    <ArrowDown class="h-3.5 w-3.5" />
                  </button>
                  <button type="button" class="rounded p-1 text-ink-subtle hover:bg-subtle hover:text-rose-600" :aria-label="t('common.remove')" @click="removeOutboundTrunk(idx)">
                    <X class="h-3.5 w-3.5" />
                  </button>
                </div>
              </li>
            </ul>
            <div class="flex gap-2">
              <select v-model="selectedTrunkToAdd" class="pbx-input flex-1">
                <option value="">{{ t('routing.outbound.addTrunk') }}</option>
                <option v-for="tr in pbx.trunks" :key="tr.id" :value="tr.id">{{ tr.name }}</option>
              </select>
              <button type="button" class="pbx-btn pbx-btn-secondary" @click="addOutboundTrunk">{{ t('common.add') }}</button>
            </div>
          </template>
        </div>
        <label class="flex items-center gap-2.5 text-sm text-ink">
          <input v-model="outboundForm.enabled" type="checkbox" class="h-4 w-4 accent-emerald-600" />
          {{ t('common.enabled') }}
        </label>
      </form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <button type="button" class="pbx-btn pbx-btn-secondary" @click="outboundDrawer = false">{{ t('common.cancel') }}</button>
          <button type="submit" form="outbound-form" class="pbx-btn pbx-btn-primary" :disabled="saving">{{ t('common.save') }}</button>
        </div>
      </template>
    </SlideOver>
  </div>
</template>
