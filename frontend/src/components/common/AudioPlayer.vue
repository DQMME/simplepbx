<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useI18n } from 'vue-i18n'
import { Pause, Play } from 'lucide-vue-next'
import { formatDuration } from '@/utils/format'

const props = defineProps<{
  src: string
  durationHint?: number | null
}>()

const { t } = useI18n()
const audioRef = ref<HTMLAudioElement | null>(null)
const playing = ref(false)
const currentTime = ref(0)
const duration = ref(props.durationHint ?? 0)

watch(
  [() => props.src, () => props.durationHint],
  ([, nextHint]) => {
    if (audioRef.value) {
      audioRef.value.pause()
      audioRef.value.currentTime = 0
    }
    playing.value = false
    currentTime.value = 0
    duration.value = nextHint ?? 0
  },
)

const progressPercent = computed(() => {
  if (!duration.value || !Number.isFinite(duration.value)) return 0
  return Math.min(100, Math.max(0, (currentTime.value / duration.value) * 100))
})

async function togglePlay(): Promise<void> {
  const el = audioRef.value
  if (!el) return
  if (playing.value) {
    el.pause()
    playing.value = false
  } else {
    try {
      await el.play()
      playing.value = true
    } catch {
      playing.value = false
    }
  }
}

function onSeek(event: Event): void {
  const el = audioRef.value
  if (!el || !duration.value) return
  const pct = Number((event.target as HTMLInputElement).value)
  el.currentTime = (pct / 100) * duration.value
}

function onLoadedMetadata(): void {
  const el = audioRef.value
  if (el && Number.isFinite(el.duration) && el.duration > 0) {
    duration.value = el.duration
  }
}

function onTimeUpdate(): void {
  if (audioRef.value) {
    currentTime.value = audioRef.value.currentTime
  }
}

function onEnded(): void {
  playing.value = false
  currentTime.value = 0
}

onBeforeUnmount(() => {
  if (audioRef.value) {
    audioRef.value.pause()
  }
})
</script>

<template>
  <div class="inline-flex min-w-[190px] items-center gap-2 rounded-md border border-line bg-canvas px-2 py-1">
    <audio
      ref="audioRef"
      :src="src"
      preload="none"
      @loadedmetadata="onLoadedMetadata"
      @timeupdate="onTimeUpdate"
      @ended="onEnded"
      @pause="playing = false"
    />
    <button
      type="button"
      class="flex h-6 w-6 shrink-0 items-center justify-center rounded border border-line bg-surface text-ink hover:bg-subtle"
      :aria-label="playing ? t('audio.pause') : t('audio.play')"
      @click="togglePlay"
    >
      <Pause v-if="playing" class="h-3 w-3" />
      <Play v-else class="h-3 w-3 translate-x-[0.5px]" />
    </button>
    <input
      type="range"
      min="0"
      max="100"
      step="0.5"
      :value="progressPercent"
      class="h-1 flex-1 cursor-pointer accent-emerald-600"
      :aria-label="t('audio.seek')"
      @input="onSeek"
    />
    <span class="shrink-0 font-mono text-[11px] text-ink-muted tabular-nums">
      {{ formatDuration(playing ? currentTime : duration || props.durationHint || 0) }}
    </span>
  </div>
</template>
