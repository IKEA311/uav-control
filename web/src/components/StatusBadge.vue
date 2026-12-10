<script setup>
import { badgeClass } from "../format";

defineProps({ value: { type: [String, Number], default: "" } });
</script>

<template>
  <span class="badge" :class="badgeClass(value)">{{ value || "-" }}</span>
</template>
