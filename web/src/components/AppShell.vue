<script setup>
import { ref, computed, onMounted, onBeforeUnmount, watch } from "vue";
import { useRoute } from "vue-router";
import { api, logout } from "../api";
import { session, can, ROLE_NAME } from "../session";
import { tele, startTelemetry } from "../telemetry";
import { clockText } from "../format";
import Icon from "./Icon.vue";

const route = useRoute();
const clock = ref(clockText());
const replay = ref("—");
const health = ref("—");
let clockTimer = null;

const NAV = [
  { to: "/dashboard", name: "监控大屏", icon: "i-radar", live: true },
  { to: "/plans", name: "飞行计划", icon: "i-plan" },
  { to: "/commands", name: "指令中心", icon: "i-command" },
  { to: "/alerts", name: "告警中心", icon: "i-alert" },
  { to: "/devices", name: "设备管理", icon: "i-drone" },
  { to: "/pilots", name: "飞手管理", icon: "i-pilot" },
  { to: "/audit", name: "审计中心", icon: "i-audit", need: "audit" },
  { to: "/stats", name: "统计分析", icon: "i-stats" }
];

const navItems = computed(() => NAV.filter(n => !n.need || can[n.need]()));
const roleName = computed(() => ROLE_NAME[session.role] || session.role);

async function loadFooter() {
  // 运行指标只有系统管理员能看，其余角色不去碰这个接口，免得侧栏常年挂一个 403
  if (can.keys()) {
    const m = await api("/api/metrics/summary");
    if (m.code === 0) replay.value = m.data.replayBackend || "—";
  }
  const h = await fetch("/actuator/health").then(r => r.json()).catch(() => null);
  health.value = h && h.status ? h.status : "—";
}

watch(() => route.meta.title, t => { document.title = `${t || ""} · 低空智航`; }, { immediate: true });

onMounted(() => {
  startTelemetry();
  loadFooter();
  clockTimer = setInterval(() => { clock.value = clockText(); }, 1000);
});
onBeforeUnmount(() => { if (clockTimer) clearInterval(clockTimer); });
</script>

<template>
  <div class="shell">
    <aside class="side">
      <div class="brand">
        <div class="mark"><Icon name="i-drone" /></div>
        <div class="brand-txt"><span>UAV CONTROL</span><small>低空智航</small></div>
      </div>
      <nav class="nav">
        <router-link v-for="n in navItems" :key="n.to" :to="n.to" active-class="on">
          <Icon :name="n.icon" /><span>{{ n.name }}</span>
          <em v-if="n.live" class="nav-live" :class="{ on: tele.connected }"></em>
        </router-link>
      </nav>
      <div class="side-foot">
        <div class="foot-title">LINK STATUS</div>
        <div class="row"><span>防重放</span><span>{{ replay }}</span></div>
        <div class="row"><span>服务</span><span>{{ health }}</span></div>
        <div class="row"><span>加密链路</span><span class="ok">AES-256-GCM</span></div>
        <div class="foot-note">ROOT → HKDF → SESSION KEY</div>
      </div>
    </aside>

    <div class="main">
      <header class="topbar">
        <div class="page-head">
          <span class="crumb">UAV /</span>
          <h2>{{ route.meta.title }}</h2>
        </div>
        <span class="pill live"><i class="dot" :class="{ on: tele.connected }"></i><span>{{ tele.connected ? "实时连接" : "已断开" }}</span></span>
        <span class="pill crypto-pill"><Icon name="i-lock" /><span>AES-256-GCM</span></span>
        <span class="pill telemetry-pill"><Icon name="i-wifi" /><span>报文 <b>{{ tele.msg }}</b></span><em>{{ tele.rate }} /s</em></span>
        <div class="spacer"></div>
        <span class="clock">{{ clock }}</span>
        <span class="user"><b>{{ session.user }}</b><span>{{ roleName }}</span></span>
        <button class="btn sm ghost" @click="logout">退出</button>
      </header>
      <section class="view">
        <router-view />
      </section>
    </div>
  </div>
</template>
