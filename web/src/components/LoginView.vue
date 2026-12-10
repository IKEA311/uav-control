<script setup>
import { ref } from "vue";
import { api } from "../api";
import { saveSession } from "../session";
import { startTelemetry } from "../telemetry";
import Icon from "./Icon.vue";

const username = ref("admin");
const password = ref("admin123");
const err = ref("");
const loading = ref(false);

/* 演示角色快捷填入：只改表单，不绕过任何鉴权 */
const DEMO = [
  { u: "admin", p: "admin123", name: "系统管理员" },
  { u: "dispatcher", p: "dispatcher123", name: "调度员" },
  { u: "pilot", p: "pilot123", name: "飞手" },
  { u: "deviceadmin", p: "deviceadmin123", name: "设备管理员" },
  { u: "auditor", p: "auditor123", name: "审计员" }
];

function fill(d) {
  username.value = d.u;
  password.value = d.p;
  err.value = "";
}

async function submit() {
  err.value = "";
  loading.value = true;
  try {
    const u = username.value.trim();
    const res = await api("/api/auth/login", {
      method: "POST",
      body: JSON.stringify({ username: u, password: password.value })
    });
    if (res.code !== 0) {
      err.value = res.msg || "登录失败";
      return;
    }
    saveSession(res.data, u);
    startTelemetry();
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <div class="login-wrap">
    <div class="login-stage">
      <section class="login-hero">
        <div class="hero-kicker"><i></i> LOW-ALTITUDE AIRSPACE SECURITY</div>
        <h1>低空智航<span>无人机管控平台</span></h1>
        <p class="hero-sub">实名登记 · 空域围栏 · 计划审批 · 加密链路 · 密钥生命周期</p>
        <div class="hero-chips">
          <span>AES-256-GCM</span><span>HKDF 会话密钥</span><span>一机一密</span><span>HMAC 盲索引</span>
        </div>

        <div class="hero-blueprint" aria-hidden="true">
          <svg viewBox="0 0 560 400" class="bp-svg">
            <defs>
              <linearGradient id="bpLine" x1="0" y1="0" x2="1" y2="1">
                <stop offset="0" stop-color="#7cc4ff" stop-opacity=".9"/>
                <stop offset="1" stop-color="#22d3ee" stop-opacity=".3"/>
              </linearGradient>
              <radialGradient id="bpGlow" cx="50%" cy="50%" r="50%">
                <stop offset="0" stop-color="#22d3ee" stop-opacity=".16"/>
                <stop offset="1" stop-color="#22d3ee" stop-opacity="0"/>
              </radialGradient>
            </defs>

            <circle cx="280" cy="200" r="178" fill="url(#bpGlow)"/>
            <g fill="none" stroke="url(#bpLine)" stroke-width="1">
              <circle cx="280" cy="200" r="186" stroke-dasharray="2 10" opacity=".38"/>
              <circle cx="280" cy="200" r="150" opacity=".12"/>
              <path d="M280 8v16M280 376v16M90 200h16M454 200h16" opacity=".55"/>
              <path d="M280 62v276M166 200h228" stroke-dasharray="3 9" opacity=".16"/>
            </g>

            <g class="bp-drone">
              <g fill="none" stroke="#7cc4ff" stroke-width="2" stroke-opacity=".75">
                <path d="M280 200 120 110M280 200l160-90M280 200 120 290M280 200l160 90"/>
              </g>

              <g class="rotor r1" transform="translate(120 110)">
                <circle r="74" fill="none" stroke="#4d9dff" stroke-opacity=".32" stroke-dasharray="4 7"/>
                <circle r="56" fill="none" stroke="#22d3ee" stroke-opacity=".14"/>
                <g class="blades" fill="rgba(34,211,238,.10)" stroke="#22d3ee" stroke-opacity=".55" stroke-width="1">
                  <ellipse rx="62" ry="8"/><ellipse rx="8" ry="62"/>
                </g>
                <circle r="6" fill="#0b1526" stroke="#7cc4ff" stroke-width="1.5"/>
              </g>
              <g class="rotor r2" transform="translate(440 110)">
                <circle r="74" fill="none" stroke="#4d9dff" stroke-opacity=".32" stroke-dasharray="4 7"/>
                <circle r="56" fill="none" stroke="#22d3ee" stroke-opacity=".14"/>
                <g class="blades rev" fill="rgba(34,211,238,.10)" stroke="#22d3ee" stroke-opacity=".55" stroke-width="1">
                  <ellipse rx="62" ry="8"/><ellipse rx="8" ry="62"/>
                </g>
                <circle r="6" fill="#0b1526" stroke="#7cc4ff" stroke-width="1.5"/>
              </g>
              <g class="rotor r3" transform="translate(120 290)">
                <circle r="74" fill="none" stroke="#4d9dff" stroke-opacity=".32" stroke-dasharray="4 7"/>
                <circle r="56" fill="none" stroke="#22d3ee" stroke-opacity=".14"/>
                <g class="blades rev" fill="rgba(34,211,238,.10)" stroke="#22d3ee" stroke-opacity=".55" stroke-width="1">
                  <ellipse rx="62" ry="8"/><ellipse rx="8" ry="62"/>
                </g>
                <circle r="6" fill="#0b1526" stroke="#7cc4ff" stroke-width="1.5"/>
              </g>
              <g class="rotor r4" transform="translate(440 290)">
                <circle r="74" fill="none" stroke="#4d9dff" stroke-opacity=".32" stroke-dasharray="4 7"/>
                <circle r="56" fill="none" stroke="#22d3ee" stroke-opacity=".14"/>
                <g class="blades" fill="rgba(34,211,238,.10)" stroke="#22d3ee" stroke-opacity=".55" stroke-width="1">
                  <ellipse rx="62" ry="8"/><ellipse rx="8" ry="62"/>
                </g>
                <circle r="6" fill="#0b1526" stroke="#7cc4ff" stroke-width="1.5"/>
              </g>

              <g class="bp-body">
                <rect x="228" y="170" width="104" height="60" rx="18" fill="rgba(9,18,32,.92)" stroke="#7cc4ff" stroke-width="1.6"/>
                <rect x="242" y="182" width="76" height="36" rx="10" fill="none" stroke="#22d3ee" stroke-opacity=".42"/>
                <path d="M280 188v-9" stroke="#22d3ee" stroke-width="1.4"/>
                <circle cx="280" cy="176" r="2.4" fill="#4d9dff"/>
                <circle cx="280" cy="200" r="3" fill="#22d3ee"/>
                <circle cx="280" cy="246" r="18" fill="rgba(9,18,32,.95)" stroke="#7cc4ff" stroke-width="1.4"/>
                <circle cx="280" cy="246" r="8" fill="none" stroke="#22d3ee" stroke-opacity=".7"/>
              </g>
            </g>

            <g fill="#8fa3bf" font-family="Consolas, 'Cascadia Mono', monospace" font-size="9" letter-spacing="1.6">
              <text x="280" y="26" text-anchor="middle">WHEELBASE 640 mm</text>
              <text x="280" y="390" text-anchor="middle" opacity=".55">AIRFRAME / QUADCOPTER · M30T</text>
              <text x="14" y="20" opacity=".55">AES-256-GCM</text>
              <text x="14" y="34" opacity=".3">HKDF / 1-DEVICE-1-KEY</text>
            </g>
            <g stroke="#4d9dff" stroke-opacity=".32">
              <path d="M120 96v28M440 96v28M120 276v28M440 276v28"/>
              <path d="M106 110h28M426 110h28M106 290h28M426 290h28"/>
            </g>
          </svg>
          <span class="bp-tag t1">TELEMETRY · ENCRYPTED</span>
          <span class="bp-tag t2">ROTOR Ø 240 mm</span>
          <span class="bp-tag t3">GIMBAL / CAM</span>
        </div>

        <div class="hero-metrics">
          <div><b>100</b><span>并发设备</span></div>
          <div><b>1 Hz</b><span>遥测频率</span></div>
          <div><b>&lt; 20 ms</b><span>单报文加解密</span></div>
          <div><b>AES-256</b><span>认证加密链路</span></div>
        </div>
      </section>

      <form class="login-card" autocomplete="off" @submit.prevent="submit">
        <div class="login-brand">
          <div class="mark"><Icon name="i-drone" /></div>
          <div class="login-brand-txt">
            <h1>无人机管控平台</h1>
            <span>UAV CONTROL · SECURE FLIGHT</span>
          </div>
        </div>
        <p class="login-sub">设备 · 空域 · 飞行计划 · 遥测 · 密钥</p>

        <div class="field">
          <label for="u">账号</label>
          <input id="u" v-model="username" autocomplete="username">
        </div>
        <div class="field">
          <label for="p">口令</label>
          <input id="p" v-model="password" type="password" autocomplete="current-password">
        </div>
        <button class="btn primary block lg" type="submit" :disabled="loading">
          {{ loading ? "正在接入…" : "进入管控平台" }}
        </button>
        <div class="login-err">{{ err }}</div>

        <div class="role-row">
          <button v-for="d in DEMO" :key="d.u" type="button" class="role-chip" @click="fill(d)">
            <b>{{ d.name }}</b><span>{{ d.u }}</span>
          </button>
        </div>
        <div class="login-hint">演示账号，点击上方角色自动填入。生产环境请用环境变量覆盖默认密钥与口令。</div>
        <div class="login-secure"><Icon name="i-lock" /> TLS 1.3 · JWT · BCrypt · AES-256-GCM</div>
      </form>
    </div>
  </div>
</template>
