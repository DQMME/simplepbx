<script setup lang="ts">
withDefaults(
  defineProps<{
    size?: number
  }>(),
  {
    size: 28,
  },
)
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 64 64"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    class="shrink-0"
    aria-hidden="true"
  >
    <rect
      x="0.75"
      y="0.75"
      width="62.5"
      height="62.5"
      rx="14.5"
      fill="#18181B"
      stroke="#27272A"
      stroke-width="1.5"
    />
    <rect x="15" y="20" width="21" height="8" rx="4" fill="#FAFAFA" />
    <circle cx="44.75" cy="24" r="4.25" fill="#10B981" />
    <circle cx="19.25" cy="40" r="4.25" fill="#FAFAFA" />
    <rect x="28" y="36" width="21" height="8" rx="4" fill="#FAFAFA" />
  </svg>
</template>
