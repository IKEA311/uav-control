<script setup>
import { session } from "./session";
import IconSprite from "./components/IconSprite.vue";
import SkyDecor from "./components/SkyDecor.vue";
import LoginView from "./components/LoginView.vue";
import AppShell from "./components/AppShell.vue";
import ToastHost from "./components/ToastHost.vue";
import ModalHost from "./components/ModalHost.vue";
</script>

<template>
  <IconSprite />
  <SkyDecor />
  <AppShell v-if="session.token" />
  <LoginView v-else />
  <ToastHost />
  <ModalHost />
</template>
