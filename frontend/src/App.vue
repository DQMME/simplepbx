<script setup lang="ts">
import ToastHost from '@/components/common/ToastHost.vue'
import ConfirmDialog from '@/components/common/ConfirmDialog.vue'
import PwaBanner from '@/components/layout/PwaBanner.vue'
</script>

<template>
  <router-view />
  <ConfirmDialog />
  <PwaBanner />
  <ToastHost />
</template>
