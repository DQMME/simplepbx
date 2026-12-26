<script setup lang="ts">
import type { Component } from 'vue'

defineProps<{
  icon?: Component
  title: string
  description?: string
}>()
</script>

<template>
  <div class="flex flex-col items-center justify-center rounded-lg border border-dashed border-line-strong bg-surface px-6 py-12 text-center">
    <div
      v-if="icon"
      class="mb-3 flex h-10 w-10 items-center justify-center rounded-lg border border-line bg-subtle text-ink-muted"
    >
      <component :is="icon" class="h-5 w-5" />
    </div>
    <p class="text-sm font-medium text-ink">{{ title }}</p>
    <p v-if="description" class="mt-1 max-w-md text-sm text-ink-muted">{{ description }}</p>
    <div v-if="$slots.action" class="mt-4">
      <slot name="action" />
    </div>
  </div>
</template>
