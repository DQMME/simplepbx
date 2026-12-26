<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Upload, Trash2, Music, Plus } from 'lucide-vue-next'
import { pbxApi } from '@/api/pbx'
import { useLiveStore } from '@/stores/live'
import { usePbxStore } from '@/stores/pbx'
import { useToastStore } from '@/stores/toast'
import { useConfirm } from '@/composables/useConfirm'
import AudioPlayer from '@/components/common/AudioPlayer.vue'
import StatusBadge from '@/components/common/StatusBadge.vue'
import EmptyState from '@/components/common/EmptyState.vue'
import { formatBytes } from '@/utils/format'
import type { AudioCategory, AudioFile, MohClass } from '@/types/pbx'

const { t } = useI18n()
const live = useLiveStore()
const pbx = usePbxStore()
const toast = useToastStore()
const { confirm } = useConfirm()

const audioFiles = ref<AudioFile[]>([])
const mohClasses = ref<MohClass[]>([])
const loading = ref(false)
const uploading = ref(false)
const dragging = ref(false)
const selectedFile = ref<File | null>(null)
const fileInputRef = ref<HTMLInputElement | null>(null)

const uploadForm = reactive<{
  name: string
  category: AudioCategory
  mohClass: string
}>({
  name: '',
  category: 'ANNOUNCEMENT',
  mohClass: '',
})

const newMohName = ref('')
const creatingMoh = ref(false)

async function loadAll(): Promise<void> {
  loading.value = true
  try {
    const [files, mohs] = await Promise.all([pbxApi.listAudio(), pbxApi.listMohClasses()])
    audioFiles.value = files
    mohClasses.value = mohs
    pbx.audioFiles = files
    pbx.mohClasses = mohs
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.loadFailed'))
  } finally {
    loading.value = false
  }
}

function handleFilePicked(file: File | null): void {
  if (!file) return
  selectedFile.value = file
  if (!uploadForm.name.trim()) {
    uploadForm.name = file.name.replace(/\.[^.]+$/, '')
  }
}

function onFileChange(event: Event): void {
  const input = event.target as HTMLInputElement
  handleFilePicked(input.files?.[0] ?? null)
}

function onDrop(event: DragEvent): void {
  dragging.value = false
  handleFilePicked(event.dataTransfer?.files?.[0] ?? null)
}

async function submitUpload(): Promise<void> {
  if (!selectedFile.value || !uploadForm.name.trim()) return
  uploading.value = true
  try {
    const formData = new FormData()
    formData.append('file', selectedFile.value)
    formData.append('name', uploadForm.name.trim())
    formData.append('category', uploadForm.category)
    if (uploadForm.category === 'MOH' && uploadForm.mohClass) {
      formData.append('mohClass', uploadForm.mohClass)
    }
    await pbxApi.uploadAudio(formData)
    toast.success(t('audio.uploadSuccess'))
    selectedFile.value = null
    uploadForm.name = ''
    if (fileInputRef.value) fileInputRef.value.value = ''
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('audio.uploadFailed'))
  } finally {
    uploading.value = false
  }
}

async function deleteAudio(file: AudioFile): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: file.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteAudio(file.id)
    toast.success(t('common.deleteSuccess'))
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.deleteFailed'))
  }
}

async function createMoh(): Promise<void> {
  const name = newMohName.value.trim()
  if (!name) return
  creatingMoh.value = true
  try {
    await pbxApi.createMohClass({ name, mode: 'files' })
    toast.success(t('common.saveSuccess'))
    newMohName.value = ''
    await loadAll()
    void live.refreshConfigStatus()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : t('common.saveFailed'))
  } finally {
    creatingMoh.value = false
  }
}

async function deleteMoh(moh: MohClass): Promise<void> {
  const ok = await confirm({
    title: t('common.confirmDeleteTitle'),
    message: t('common.confirmDeleteMessage', { name: moh.name }),
    confirmLabel: t('common.delete'),
    danger: true,
  })
  if (!ok) return
  try {
    await pbxApi.deleteMohClass(moh.id)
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
    <header>
      <h1 class="text-2xl font-semibold tracking-tight text-ink">{{ t('audio.title') }}</h1>
      <p class="mt-1 text-sm text-ink-muted">{{ t('audio.subtitle') }}</p>
    </header>

    <div class="grid grid-cols-1 gap-6 lg:grid-cols-3">
      <!-- Upload card -->
      <section class="pbx-card p-5 lg:col-span-2">
        <h2 class="text-sm font-semibold text-ink">{{ t('audio.uploadTitle') }}</h2>
        <form class="mt-4 space-y-4" @submit.prevent="submitUpload">
          <div
            class="flex cursor-pointer flex-col items-center justify-center rounded-lg border border-dashed px-4 py-7 text-center transition-colors"
            :class="
              dragging
                ? 'border-emerald-500 bg-emerald-50 dark:bg-emerald-500/10'
                : 'border-line-strong bg-canvas hover:bg-subtle'
            "
            @dragover.prevent="dragging = true"
            @dragleave.prevent="dragging = false"
            @drop.prevent="onDrop"
            @click="fileInputRef?.click()"
          >
            <input
              ref="fileInputRef"
              type="file"
              accept="audio/*,.wav,.mp3,.ogg,.flac"
              class="hidden"
              @change="onFileChange"
            />
            <Upload class="h-5 w-5 text-ink-subtle" />
            <p class="mt-2 text-sm font-medium text-ink">
              {{ selectedFile ? selectedFile.name : t('audio.dropHint') }}
            </p>
            <p class="mt-1 text-xs text-ink-subtle">{{ t('audio.convertHint') }}</p>
          </div>

          <div class="grid grid-cols-1 gap-3 sm:grid-cols-3">
            <div>
              <label class="pbx-label">{{ t('audio.nameLabel') }}</label>
              <input v-model="uploadForm.name" type="text" class="pbx-input" required />
            </div>
            <div>
              <label class="pbx-label">{{ t('audio.categoryLabel') }}</label>
              <select v-model="uploadForm.category" class="pbx-input">
                <option value="ANNOUNCEMENT">{{ t('audio.categories.ANNOUNCEMENT') }}</option>
                <option value="MOH">{{ t('audio.categories.MOH') }}</option>
              </select>
            </div>
            <div v-if="uploadForm.category === 'MOH'">
              <label class="pbx-label">{{ t('audio.mohClassLabel') }}</label>
              <select v-model="uploadForm.mohClass" class="pbx-input">
                <option value="">default</option>
                <option
                  v-for="moh in mohClasses.filter((m) => m.name !== 'default')"
                  :key="moh.id"
                  :value="moh.name"
                >
                  {{ moh.name }}
                </option>
              </select>
            </div>
          </div>

          <div class="flex justify-end">
            <button
              type="submit"
              class="pbx-btn pbx-btn-primary"
              :disabled="!selectedFile || !uploadForm.name.trim() || uploading"
            >
              <Upload class="h-4 w-4" />
              {{ t('common.upload') }}
            </button>
          </div>
        </form>
      </section>

      <!-- MoH Classes -->
      <section class="pbx-card flex flex-col p-5">
        <h2 class="text-sm font-semibold text-ink">{{ t('audio.mohTitle') }}</h2>
        <form class="mt-4 flex gap-2" @submit.prevent="createMoh">
          <input
            v-model="newMohName"
            type="text"
            class="pbx-input flex-1 font-mono text-xs"
            :placeholder="t('audio.mohNamePlaceholder')"
          />
          <button type="submit" class="pbx-btn pbx-btn-secondary shrink-0 px-3" :disabled="creatingMoh || !newMohName.trim()">
            <Plus class="h-4 w-4" />
          </button>
        </form>

        <div v-if="mohClasses.length === 0" class="mt-4 text-xs text-ink-muted">
          {{ t('audio.mohEmpty') }}
        </div>
        <ul v-else class="mt-4 divide-y divide-line rounded-lg border border-line bg-canvas">
          <li v-for="moh in mohClasses" :key="moh.id" class="flex items-center justify-between gap-2 px-3 py-2">
            <div class="min-w-0">
              <p class="truncate font-mono text-xs font-medium text-ink">{{ moh.name }}</p>
              <p class="text-[11px] text-ink-subtle font-mono">{{ moh.mode }}</p>
            </div>
            <button
              v-if="moh.name !== 'default'"
              type="button"
              class="rounded p-1 text-ink-subtle hover:bg-subtle hover:text-rose-600"
              :aria-label="t('common.delete')"
              @click="deleteMoh(moh)"
            >
              <Trash2 class="h-3.5 w-3.5" />
            </button>
            <span v-else class="text-[11px] text-ink-subtle">{{ t('audio.defaultMohProtected') }}</span>
          </li>
        </ul>
      </section>
    </div>

    <!-- Uploaded audio files -->
    <EmptyState
      v-if="!loading && audioFiles.length === 0"
      :icon="Music"
      :title="t('audio.emptyTitle')"
      :description="t('audio.emptyBody')"
    />
    <section v-else class="pbx-card overflow-hidden">
      <div class="border-b border-line px-5 py-3.5">
        <h2 class="text-sm font-semibold text-ink">{{ t('audio.announcementsTitle') }}</h2>
      </div>
      <div class="overflow-x-auto">
        <table class="pbx-table">
          <thead>
            <tr>
              <th>{{ t('common.name') }}</th>
              <th>{{ t('audio.categoryLabel') }}</th>
              <th>{{ t('audio.mohClassLabel') }}</th>
              <th>{{ t('audio.audioColumn') }}</th>
              <th class="text-right">{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="file in audioFiles" :key="file.id">
              <td>
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="font-medium text-ink">{{ file.name }}</span>
                  <StatusBadge v-if="file.highRes" label="HD 48 kHz" tone="emerald" mono />
                </div>
                <div v-if="file.sizeBytes" class="font-mono text-[11px] text-ink-subtle tabular-nums">
                  {{ formatBytes(file.sizeBytes) }}
                </div>
              </td>
              <td>
                <StatusBadge :label="t(`audio.categories.${file.category}`)" tone="zinc" />
              </td>
              <td class="font-mono text-xs text-ink-muted">{{ file.mohClass || '—' }}</td>
              <td>
                <AudioPlayer :src="pbxApi.audioStreamUrl(file.id)" :duration-hint="file.durationSeconds" />
              </td>
              <td class="text-right">
                <button
                  type="button"
                  class="pbx-btn pbx-btn-ghost h-8 w-8 p-0 hover:text-rose-600"
                  :aria-label="t('common.delete')"
                  @click="deleteAudio(file)"
                >
                  <Trash2 class="h-3.5 w-3.5" />
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>
