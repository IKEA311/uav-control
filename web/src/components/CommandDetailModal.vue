<script setup>
import { ref, onMounted } from "vue";
import { api } from "../api";
import { dt } from "../format";
import StatusBadge from "../components/StatusBadge.vue";

const props = defineProps({ commandNo: { type: String, required: true } });
const command = ref({});
const trail = ref([]);
const err = ref("");

/* 指令详情：明文不落库，这里看到的是状态与审计轨迹，不是报文内容。 */
const actBadge = a => a === "ACK" ? "b-ok" : (a === "TIMEOUT" || a === "REJECT") ? "b-err"
  : a === "RETRY" ? "b-warn" : "b-info";

onMounted(async () => {
  const res = await api(`/api/commands/${encodeURIComponent(props.commandNo)}`);
  if (res.code !== 0) { err.value = res.msg || "查询失败"; return; }
  command.value = res.data.command || {};
  trail.value = res.data.trail || [];
});
</script>

<template>
  <div v-if="err" class="empty">{{ err }}</div>
  <template v-else>
    <dl class="kv">
      <dt>设备</dt><dd class="mono">{{ command.deviceId }}</dd>
      <dt>指令类型</dt><dd>{{ command.commandType }}</dd>
      <dt>状态</dt><dd><StatusBadge :value="command.status" /></dd>
      <dt>下发人</dt><dd class="mono">{{ command.issuedBy || "-" }}</dd>
      <dt>密钥版本</dt><dd class="mono">v{{ command.keyVersion == null ? "-" : command.keyVersion }}</dd>
      <dt>下发时间</dt><dd class="mono">{{ dt(command.issuedAt) }}</dd>
      <dt>回执</dt><dd class="mono">{{ command.ackCode == null ? "—" : command.ackCode + " " + (command.ackMsg || "") }}</dd>
      <dt>重传次数</dt><dd>{{ command.retryCount == null ? 0 : command.retryCount }}</dd>
    </dl>
    <h3 style="margin:18px 0 0;font-size:12px;color:var(--dim);letter-spacing:.6px">审计轨迹</h3>
    <div class="tbl-wrap">
      <table class="tbl">
        <thead><tr><th style="width:110px">动作</th><th style="width:130px">操作人</th><th>详情</th><th style="width:130px">时间</th></tr></thead>
        <tbody>
          <tr v-if="!trail.length"><td colspan="4" class="empty">没有轨迹记录</td></tr>
          <tr v-for="(a, i) in trail" :key="i">
            <td><span class="badge" :class="actBadge(a.action)">{{ a.action }}</span></td>
            <td class="mono">{{ a.operator || "-" }}</td>
            <td>{{ a.detail || "" }}</td>
            <td class="mono">{{ dt(a.createdAt) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <div class="hint">ISSUE 下发 · ACK 设备回执 · RETRY 超时重传 · TIMEOUT 判超时 · REJECT 状态机拒绝。
      密文报文只在 flight_command.cipher 里，接口不回显明文。</div>
  </template>
</template>
