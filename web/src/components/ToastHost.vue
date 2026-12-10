<script setup>
import { toasts } from "../ui";
</script>

<template>
  <div class="toast">
    <div v-for="t in toasts" :key="t.id" class="t" :class="t.kind">{{ t.msg }}</div>
  </div>
</template>
