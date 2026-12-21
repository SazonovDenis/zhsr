<template>
  <router-view />
  <DialogHost />
</template>

<script setup lang="ts">
import DialogHost from '@/shared/components/dialog/DialogHost.vue'
import { installDialogDrag } from '@/shared/components/dialog/dialogDrag'

installDialogDrag()
</script>
