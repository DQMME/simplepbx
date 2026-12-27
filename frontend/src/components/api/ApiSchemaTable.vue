<script setup lang="ts">
import { computed, ref } from 'vue'
import { ChevronDown, ChevronRight } from 'lucide-vue-next'
import { isNullable, primaryType, resolveSchema, type OpenApiDocument, type OpenApiSchema } from '@/utils/openApi'

defineOptions({
  name: 'ApiSchemaTable',
})

const props = withDefaults(
  defineProps<{
    doc: OpenApiDocument
    schema: OpenApiSchema
    depth?: number
  }>(),
  { depth: 0 },
)

const expanded = ref<Record<string, boolean>>({})

const resolved = computed(() => resolveSchema(props.doc, props.schema))
const rootType = computed(() => primaryType(resolved.value))

const itemSchema = computed(() => {
  if (rootType.value !== 'array' || !resolved.value?.items) return null
  return resolveSchema(props.doc, resolved.value.items)
})

const activeObjectSchema = computed(() => {
  if (rootType.value === 'object' && resolved.value?.properties) return resolved.value
  if (itemSchema.value && primaryType(itemSchema.value) === 'object' && itemSchema.value.properties) {
    return itemSchema.value
  }
  return null
})

const requiredSet = computed(() => new Set(activeObjectSchema.value?.required ?? []))

const rows = computed(() => {
  const propsMap = activeObjectSchema.value?.properties
  if (!propsMap) return []
  return Object.entries(propsMap).map(([name, raw]) => {
    const field = resolveSchema(props.doc, raw) ?? raw
    const type = primaryType(field)
    const nestedObject =
      props.depth < 5 &&
      ((type === 'object' && Boolean(field.properties)) ||
        (type === 'array' && Boolean(field.items && resolveSchema(props.doc, field.items)?.properties)))
    return {
      name,
      raw,
      field,
      typeLabel:
        type === 'array' && field.items
          ? `array<${primaryType(resolveSchema(props.doc, field.items))}>`
          : field.format
            ? `${type} (${field.format})`
            : type,
      nullable: isNullable(field),
      required: requiredSet.value.has(name),
      enumValues: Array.isArray(field.enum) ? field.enum.map((v) => String(v)) : [],
      defaultValue: field.default !== undefined ? String(field.default) : null,
      description: field.description ?? '',
      nestedObject,
    }
  })
})

function toggleExpand(name: string): void {
  expanded.value = { ...expanded.value, [name]: !expanded.value[name] }
}
</script>

<template>
  <div v-if="rows.length > 0" class="overflow-hidden rounded-lg border border-line bg-surface">
    <div v-if="rootType === 'array'" class="border-b border-line bg-subtle px-3 py-1.5 font-mono text-[11px] text-ink-muted">
      array&lt;object&gt;
    </div>
    <ul class="divide-y divide-line">
      <li v-for="row in rows" :key="row.name" class="px-3.5 py-2.5">
        <div class="flex flex-wrap items-center gap-x-2 gap-y-1">
          <button
            v-if="row.nestedObject"
            type="button"
            class="inline-flex items-center gap-1 font-mono text-xs font-semibold text-ink hover:text-emerald-700 dark:hover:text-emerald-400"
            @click="toggleExpand(row.name)"
          >
            <ChevronDown v-if="expanded[row.name]" class="h-3.5 w-3.5 shrink-0" />
            <ChevronRight v-else class="h-3.5 w-3.5 shrink-0" />
            <span>{{ row.name }}</span>
          </button>
          <code v-else class="font-mono text-xs font-semibold text-ink">{{ row.name }}</code>

          <span class="font-mono text-[11px] text-ink-subtle">{{ row.typeLabel }}</span>
          <span v-if="row.nullable" class="font-mono text-[11px] text-ink-subtle">| null</span>
          <span
            v-if="row.required"
            class="rounded bg-rose-50 px-1.5 py-0.5 text-[10px] font-medium text-rose-700 dark:bg-rose-500/15 dark:text-rose-300"
          >
            required
          </span>
          <span v-if="row.defaultValue !== null" class="font-mono text-[11px] text-ink-subtle">
            default: {{ row.defaultValue }}
          </span>
        </div>

        <p v-if="row.description" class="mt-1 text-xs leading-relaxed text-ink-muted">{{ row.description }}</p>

        <div v-if="row.enumValues.length > 0" class="mt-1.5 flex flex-wrap gap-1">
          <code
            v-for="val in row.enumValues"
            :key="val"
            class="rounded border border-line bg-subtle px-1.5 py-0.5 font-mono text-[10px] text-ink-muted"
          >
            {{ val }}
          </code>
        </div>

        <div v-if="row.nestedObject && expanded[row.name]" class="mt-2.5">
          <ApiSchemaTable :doc="doc" :schema="row.raw" :depth="depth + 1" />
        </div>
      </li>
    </ul>
  </div>
  <div v-else class="rounded-lg border border-line bg-subtle/50 px-3.5 py-2.5 font-mono text-xs text-ink-muted">
    {{ rootType }}<span v-if="resolved?.format"> ({{ resolved.format }})</span>
    <span v-if="resolved?.description" class="ml-2 font-sans text-ink-subtle">{{ resolved.description }}</span>
  </div>
</template>
