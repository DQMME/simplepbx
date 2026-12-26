<script setup lang="ts">
import { onBeforeUnmount, watch } from 'vue'
import { X } from 'lucide-vue-next'
import { useI18n } from 'vue-i18n'

const props = withDefaults(
  defineProps<{
    open: boolean
    title: string
    subtitle?: string
    widthClass?: string
  }>(),
  {
    subtitle: undefined,
    widthClass: 'max-w-xl',
  },
)

const emit = defineEmits<{
  close: []
}>()

const { t } = useI18n()

function onKeyDown(event: KeyboardEvent): void {
  if (event.key === 'Escape' && props.open) {
    event.stopPropagation()
    emit('close')
  }
}

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      window.addEventListener('keydown', onKeyDown)
      document.body.style.overflow = 'hidden'
    } else {
      window.removeEventListener('keydown', onKeyDown)
      document.body.style.overflow = ''
    }
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeyDown)
  document.body.style.overflow = ''
})
</script>

<template>
  <Teleport to="body">
    <Transition name="pbx-fade">
      <div
        v-if="open"
        class="fixed inset-0 z-40 bg-zinc-950/35 dark:bg-black/60 backdrop-blur-[1px]"
        aria-hidden="true"
        @click="emit('close')"
      />
    </Transition>
    <Transition name="pbx-slide">
      <aside
        v-if="open"
        role="dialog"
        aria-modal="true"
        :aria-label="title"
        class="fixed inset-y-0 right-0 z-50 flex w-full flex-col border-l border-line bg-surface shadow-[0_24px_48px_-12px_rgba(0,0,0,0.22)]"
        :class="widthClass"
      >
        <header class="flex items-start justify-between gap-4 border-b border-line px-6 py-4">
          <div class="min-w-0">
            <h2 class="truncate text-base font-semibold text-ink">{{ title }}</h2>
            <p v-if="subtitle" class="mt-0.5 text-xs text-ink-muted">{{ subtitle }}</p>
          </div>
          <button
            type="button"
            class="pbx-btn pbx-btn-ghost -mr-2 -mt-1 p-1.5"
            :aria-label="t('common.close')"
            @click="emit('close')"
          >
            <X class="h-4 w-4" />
          </button>
        </header>

        <div class="flex-1 overflow-y-auto px-6 py-5">
          <slot />
        </div>

        <footer v-if="$slots.footer" class="border-t border-line bg-canvas px-6 py-3.5">
          <slot name="footer" />
        </footer>
      </aside>
    </Transition>
  </Teleport>
</template>
