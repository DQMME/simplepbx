<script setup lang="ts">
import { onBeforeUnmount, watch } from 'vue'
import { useRoute } from 'vue-router'
import { useI18n } from 'vue-i18n'
import {
  LayoutDashboard,
  PhoneCall,
  Users,
  Network,
  GitFork,
  Radio,
  Grid3x3,
  Clock,
  Layers,
  Headphones,
  Voicemail,
  Music,
  Settings,
  X,
} from 'lucide-vue-next'
import type { Component } from 'vue'

const props = defineProps<{
  mobileOpen: boolean
}>()

const emit = defineEmits<{
  closeMobile: []
}>()

const route = useRoute()
const { t } = useI18n()

interface NavItem {
  to: string
  name: string
  labelKey: string
  icon: Component
}

interface NavGroup {
  labelKey: string
  items: NavItem[]
}

const groups: NavGroup[] = [
  {
    labelKey: 'nav.groups.overview',
    items: [
      { to: '/', name: 'dashboard', labelKey: 'nav.dashboard', icon: LayoutDashboard },
      { to: '/call-log', name: 'call-log', labelKey: 'nav.callLog', icon: PhoneCall },
    ],
  },
  {
    labelKey: 'nav.groups.telephony',
    items: [
      { to: '/extensions', name: 'extensions', labelKey: 'nav.extensions', icon: Users },
      { to: '/trunks', name: 'trunks', labelKey: 'nav.trunks', icon: Network },
    ],
  },
  {
    labelKey: 'nav.groups.routing',
    items: [
      { to: '/routing', name: 'routing', labelKey: 'nav.routing', icon: GitFork },
      { to: '/ring-groups', name: 'ring-groups', labelKey: 'nav.ringGroups', icon: Radio },
      { to: '/ivr', name: 'ivr', labelKey: 'nav.ivr', icon: Grid3x3 },
      { to: '/time-conditions', name: 'time-conditions', labelKey: 'nav.timeConditions', icon: Clock },
      { to: '/queues', name: 'queues', labelKey: 'nav.queues', icon: Layers },
      { to: '/conferences', name: 'conferences', labelKey: 'nav.conferences', icon: Headphones },
      { to: '/voicemail', name: 'voicemail', labelKey: 'nav.voicemail', icon: Voicemail },
      { to: '/audio', name: 'audio', labelKey: 'nav.audio', icon: Music },
    ],
  },
  {
    labelKey: 'nav.groups.system',
    items: [
      { to: '/settings', name: 'settings', labelKey: 'nav.settings', icon: Settings },
    ],
  },
]

function isActive(name: string): boolean {
  return route.name === name
}

function onKeyDown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && props.mobileOpen) {
    emit('closeMobile')
  }
}

watch(
  () => props.mobileOpen,
  (open) => {
    if (open) window.addEventListener('keydown', onKeyDown)
    else window.removeEventListener('keydown', onKeyDown)
  },
)

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeyDown)
})
</script>

<template>
  <!-- Desktop sidebar -->
  <aside class="hidden lg:flex lg:w-60 lg:shrink-0 lg:flex-col lg:border-r lg:border-line lg:bg-surface">
    <div class="flex h-14 items-center gap-2.5 border-b border-line px-4">
      <div class="flex h-7 w-7 items-center justify-center rounded-md bg-zinc-900 dark:bg-zinc-800">
        <span class="h-2 w-2 rounded-full bg-emerald-500" />
      </div>
      <div class="min-w-0">
        <div class="truncate text-sm font-semibold tracking-tight text-ink">{{ t('app.name') }}</div>
        <div class="truncate text-[11px] leading-tight text-ink-subtle">{{ t('app.subtitle') }}</div>
      </div>
    </div>

    <nav class="flex-1 overflow-y-auto px-3 py-4" :aria-label="t('app.name')">
      <div v-for="(group, idx) in groups" :key="group.labelKey" :class="idx > 0 ? 'mt-5' : ''">
        <div class="px-2.5 pb-1.5 text-[11px] font-medium text-ink-subtle">
          {{ t(group.labelKey) }}
        </div>
        <ul class="space-y-0.5">
          <li v-for="item in group.items" :key="item.name">
            <router-link
              :to="item.to"
              class="flex items-center gap-2.5 rounded-md px-2.5 py-1.5 text-sm transition-colors"
              :class="
                isActive(item.name)
                  ? 'bg-subtle font-medium text-ink'
                  : 'text-ink-muted hover:bg-subtle hover:text-ink'
              "
            >
              <component
                :is="item.icon"
                class="h-4 w-4 shrink-0"
                :class="isActive(item.name) ? 'text-emerald-600 dark:text-emerald-400' : 'text-ink-subtle'"
              />
              <span class="truncate">{{ t(item.labelKey) }}</span>
            </router-link>
          </li>
        </ul>
      </div>
    </nav>
  </aside>

  <!-- Mobile drawer overlay -->
  <Teleport to="body">
    <Transition name="pbx-fade">
      <div
        v-if="mobileOpen"
        class="fixed inset-0 z-40 bg-zinc-950/40 dark:bg-black/65 lg:hidden"
        aria-hidden="true"
        @click="emit('closeMobile')"
      />
    </Transition>
    <Transition name="pbx-slide-left">
      <aside
        v-if="mobileOpen"
        class="fixed inset-y-0 left-0 z-50 flex w-64 flex-col border-r border-line bg-surface shadow-[0_24px_48px_-12px_rgba(0,0,0,0.28)] lg:hidden"
        :aria-label="t('app.name')"
      >
        <div class="flex h-14 items-center justify-between border-b border-line px-4">
          <div class="flex items-center gap-2.5">
            <div class="flex h-7 w-7 items-center justify-center rounded-md bg-zinc-900 dark:bg-zinc-800">
              <span class="h-2 w-2 rounded-full bg-emerald-500" />
            </div>
            <span class="text-sm font-semibold tracking-tight text-ink">{{ t('app.name') }}</span>
          </div>
          <button
            type="button"
            class="pbx-btn pbx-btn-ghost p-1.5"
            :aria-label="t('nav.closeMenu')"
            @click="emit('closeMobile')"
          >
            <X class="h-4 w-4" />
          </button>
        </div>

        <nav class="flex-1 overflow-y-auto px-3 py-4">
          <div v-for="(group, idx) in groups" :key="group.labelKey" :class="idx > 0 ? 'mt-5' : ''">
            <div class="px-2.5 pb-1.5 text-[11px] font-medium text-ink-subtle">
              {{ t(group.labelKey) }}
            </div>
            <ul class="space-y-0.5">
              <li v-for="item in group.items" :key="item.name">
                <router-link
                  :to="item.to"
                  class="flex items-center gap-2.5 rounded-md px-2.5 py-2 text-sm transition-colors"
                  :class="
                    isActive(item.name)
                      ? 'bg-subtle font-medium text-ink'
                      : 'text-ink-muted hover:bg-subtle hover:text-ink'
                  "
                  @click="emit('closeMobile')"
                >
                  <component
                    :is="item.icon"
                    class="h-4 w-4 shrink-0"
                    :class="isActive(item.name) ? 'text-emerald-600 dark:text-emerald-400' : 'text-ink-subtle'"
                  />
                  <span class="truncate">{{ t(item.labelKey) }}</span>
                </router-link>
              </li>
            </ul>
          </div>
        </nav>
      </aside>
    </Transition>
  </Teleport>
</template>
