<script setup>
import { ref, onMounted } from "vue";
import { api, download } from "../api";
import { toast } from "../ui";
import { dt } from "../format";
import StatusBadge from "../components/StatusBadge.vue";

const summary = ref({ total: 0, login: 0, command: 0, fail: 0 });
const rows = ref([]);
const err = ref("");
const category = ref("");
const operator = ref("");
const chain = ref(null);

async function loadSummary() {
  const sum = await api("/api/audit/summary");
  if (sum.code !== 0) return;
  const d = sum.data;
  summary.value = {
    total: d.total,
    login: d.byCategory.LOGIN || 0,
    command: d.byCategory.COMMAND || 0,
    fail: d.fail
  };
}

async function loadAudit() {
  const qs = new URLSearchParams({ page: "1", size: "50" });
  if (category.value) qs.set("category", category.value);
  if (operator.value.trim()) qs.set("operator", operator.value.trim());
  const res = await api("/api/audit?" + qs);
  if (res.code !== 0) { err.value = res.msg || "加载失败"; rows.value = []; return; }
  err.value = "";
  rows.value = res.data.records || [];
}

async function exportCsv() {
  try {
    await download("/api/audit/export", "audit-log.csv");
    toast("已导出", "ok");
    loadAudit();
  } catch {
    toast("导出失败", "err");
  }
}

async function verifyChain() {
  chain.value = { pending: true };
  const res = await api("/api/logs/verify");
  if (res.code !== 0) { chain.value = { ok: false, message: res.msg }; return; }
  chain.value = res.data;
}

onMounted(() => { loadSummary(); loadAudit(); });
</script>

<template>
  <div class="kpis">
    <div class="kpi"><div class="k">审计总数</div><div class="v">{{ summary.total }}</div></div>
    <div class="kpi"><div class="k">登录</div><div class="v">{{ summary.login }}</div></div>
    <div class="kpi"><div class="k">指令</div><div class="v">{{ summary.command }}</div></div>
    <div class="kpi"><div class="k">失败</div><div class="v">{{ summary.fail }}</div></div>
  </div>

  <div class="card" style="margin-bottom:12px">
    <div class="form-row">
      <div class="field">
        <label>类别</label>
        <select v-model="category" @change="loadAudit">
          <option value="">全部</option>
          <option value="LOGIN">登录</option>
          <option value="OPERATION">业务操作</option>
          <option value="COMMAND">指令</option>
          <option value="DECRYPT">解密授权</option>
          <option value="EXPORT">数据导出</option>
        </select>
      </div>
      <div class="field"><label>操作人</label><input v-model="operator" placeholder="模糊匹配"></div>
      <button class="btn" @click="loadAudit">查询</button>
      <button class="btn" @click="exportCsv">导出 CSV</button>
      <button class="btn" @click="verifyChain">校验飞行日志链</button>
    </div>
    <div style="margin-top:10px;font-size:12px;color:var(--dim)">
      <span v-if="chain && chain.pending">校验中…</span>
      <template v-else-if="chain">
        <span v-if="chain.ok" class="badge b-ok">链完整</span>
        <span v-else class="badge b-err">链已损坏</span>
        <span v-if="chain.ok"> 共 {{ chain.total }} 条，链头 {{ (chain.head || "").slice(0, 16) }}…</span>
        <span v-else> {{ chain.message }}</span>
      </template>
    </div>
  </div>

  <div class="tbl-wrap">
    <table class="tbl">
      <thead>
        <tr><th>时间</th><th>类别</th><th>动作</th><th>操作人</th><th>对象</th><th>结果</th><th>耗时</th><th>详情</th></tr>
      </thead>
      <tbody>
        <tr v-if="err"><td colspan="8" class="empty">{{ err }}</td></tr>
        <tr v-else-if="!rows.length"><td colspan="8" class="empty">没有审计记录</td></tr>
        <tr v-for="(r, i) in rows" :key="r.id ?? i">
          <td class="mono">{{ dt(r.createdAt) }}</td>
          <td><StatusBadge :value="r.category" /></td>
          <td>{{ r.action }}</td>
          <td class="mono">{{ r.operator || "-" }}</td>
          <td class="mono">{{ r.target || "-" }}</td>
          <td><StatusBadge :value="r.result" /></td>
          <td class="num">{{ r.costMs == null ? "-" : r.costMs + " ms" }}</td>
          <td style="color:var(--dim)">{{ (r.detail || "").slice(0, 46) }}</td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
