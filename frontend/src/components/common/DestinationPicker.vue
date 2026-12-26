<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useI18n } from 'vue-i18n'
import { usePbxStore } from '@/stores/pbx'
import type { Destination, DestinationType } from '@/types/pbx'
import { destinationUsesId, destinationUsesValue } from '@/utils/destination'

const props = withDefaults(
  defineProps<{
    modelValue: Destination
    label?: string
    disabled?: boolean
    compact?: boolean
    allowHangup?: boolean
  }>(),
  {
    label: undefined,
    disabled: false,
    compact: false,
    allowHangup: true,
  },
)

const emit = defineEmits<{
  'update:modelValue': [value: Destination]
}>()

const { t } = useI18n()
const pbx = usePbxStore()

onMounted(() => {
  if (!pbx.loaded) {
    void pbx.loadReferenceData()
  }
})

interface TargetOption {
  id: number
  label: string
}

const hasVoicemailExtensions = computed(() => pbx.extensions.some((e) => e.voicemailEnabled))

const targetOptions = computed<TargetOption[]>(() => {
  switch (props.modelValue.type) {
    case 'EXTENSION':
      return pbx.extensions.map((e) => ({ id: e.id, label: `${e.number} — ${e.name}` }))
    case 'VOICEMAIL': {
      const enabled = pbx.extensions.filter((e) => e.voicemailEnabled)
      const list = enabled.length > 0 ? enabled : pbx.extensions
      return list.map((e) => ({ id: e.id, label: `${e.number} — ${e.name}` }))
    }
    case 'RING_GROUP':
      return pbx.ringGroups.map((g) => ({ id: g.id, label: `${g.number} — ${g.name}` }))
    case 'IVR':
      return pbx.ivrs.map((i) => ({ id: i.id, label: i.number ? `${i.number} — ${i.name}` : i.name }))
    case 'QUEUE':
      return pbx.queues.map((q) => ({ id: q.id, label: `${q.number} — ${q.name}` }))
    case 'CONFERENCE':
      return pbx.conferences.map((c) => ({ id: c.id, label: `${c.number} — ${c.name}` }))
    case 'TIME_CONDITION':
      return pbx.timeConditions.map((tc) => ({ id: tc.id, label: tc.name }))
    case 'ANNOUNCEMENT':
      return pbx.audioFiles
        .filter((a) => a.category === 'ANNOUNCEMENT')
        .map((a) => ({ id: a.id, label: a.name }))
    default:
      return []
  }
})

const needsId = computed(() => destinationUsesId(props.modelValue.type))
const needsValue = computed(() => destinationUsesValue(props.modelValue.type))

function onTypeChange(event: Event): void {
  const nextType = (event.target as HTMLSelectElement).value as DestinationType
  emit('update:modelValue', {
    type: nextType,
    id: null,
    value: null,
  })
}

function onTargetChange(event: Event): void {
  const raw = (event.target as HTMLSelectElement).value
  if (!raw) {
    emit('update:modelValue', { type: props.modelValue.type, id: null, value: null })
    return
  }
  const numId = Number(raw)
  emit('update:modelValue', {
    type: props.modelValue.type,
    id: Number.isFinite(numId) ? numId : null,
    value: null,
  })
}

function onValueInput(event: Event): void {
  const value = (event.target as HTMLInputElement).value
  emit('update:modelValue', {
    type: props.modelValue.type,
    id: null,
    value,
  })
}
</script>

<template>
  <div>
    <label v-if="label" class="pbx-label">{{ label }}</label>
    <div :class="compact ? 'flex flex-col gap-1.5 sm:flex-row' : 'grid grid-cols-1 gap-2 sm:grid-cols-2'">
      <select
        class="pbx-input"
        :value="modelValue.type"
        :disabled="disabled"
        :aria-label="label || t('destinations.selectTarget')"
        @change="onTypeChange"
      >
        <optgroup :label="t('destinations.groups.internal')">
          <option value="EXTENSION">{{ t('destinations.types.EXTENSION') }}</option>
          <option value="RING_GROUP">{{ t('destinations.types.RING_GROUP') }}</option>
          <option value="VOICEMAIL">{{ t('destinations.types.VOICEMAIL') }}</option>
          <option value="CONFERENCE">{{ t('destinations.types.CONFERENCE') }}</option>
        </optgroup>
        <optgroup :label="t('destinations.groups.services')">
          <option value="IVR">{{ t('destinations.types.IVR') }}</option>
          <option value="QUEUE">{{ t('destinations.types.QUEUE') }}</option>
          <option value="TIME_CONDITION">{{ t('destinations.types.TIME_CONDITION') }}</option>
          <option value="ANNOUNCEMENT">{{ t('destinations.types.ANNOUNCEMENT') }}</option>
        </optgroup>
        <optgroup :label="t('destinations.groups.termination')">
          <option value="EXTERNAL">{{ t('destinations.types.EXTERNAL') }}</option>
          <option v-if="allowHangup" value="HANGUP">{{ t('destinations.types.HANGUP') }}</option>
          <option v-if="allowHangup" value="BUSY">{{ t('destinations.types.BUSY') }}</option>
        </optgroup>
      </select>

      <select
        v-if="needsId"
        class="pbx-input"
        :value="modelValue.id ?? ''"
        :disabled="disabled"
        @change="onTargetChange"
      >
        <option value="">{{ targetOptions.length ? t('destinations.selectTarget') : t('destinations.noTargetsAvailable') }}</option>
        <option v-for="option in targetOptions" :key="option.id" :value="option.id">
          {{ option.label }}
        </option>
      </select>

      <input
        v-else-if="needsValue"
        type="text"
        class="pbx-input font-mono tabular-nums"
        :value="modelValue.value ?? ''"
        :disabled="disabled"
        :placeholder="t('destinations.externalPlaceholder')"
        @input="onValueInput"
      />
    </div>
    <p v-if="modelValue.type === 'EXTERNAL'" class="pbx-hint">
      {{ t('destinations.externalHint') }}
    </p>
    <p
      v-if="modelValue.type === 'VOICEMAIL' && pbx.extensions.length > 0 && !hasVoicemailExtensions"
      class="pbx-hint"
    >
      {{ t('destinations.voicemailNoEnabledHint') }}
    </p>
  </div>
</template>
