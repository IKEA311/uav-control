<script setup>
import { onMounted, onBeforeUnmount } from "vue";
import { modal, closeModal } from "../ui";

const onKey = e => { if (e.key === "Escape" && modal.open) closeModal(); };
onMounted(() => document.addEventListener("keydown", onKey));
onBeforeUnmount(() => document.removeEventListener("keydown", onKey));
</script>

<template>
  <div v-if="modal.open" class="modal-wrap" @click.self="closeModal">
    <div class="modal">
      <div class="modal-head">
        <h3>{{ modal.title }}</h3>
        <button class="btn sm" @click="closeModal">关闭</button>
      </div>
      <div class="modal-body">
        <component :is="modal.component" v-bind="modal.props" @close="closeModal" />
      </div>
    </div>
  </div>
</template>
