<script setup>
import { ref, computed, onMounted } from "vue";
import { api } from "../api";
import { can } from "../session";
import { toast } from "../ui";
import StatusBadge from "../components/StatusBadge.vue";

const manage = can.manage();
const list = ref([]);
const err = ref("");
const form = ref({ name: "", licenseNo: "", licenseLevel: "视距内", expireDate: "", allowedModels: "", phone: "" });

const today = new Date();
today.setHours(0, 0, 0, 0);

function daysLeft(p) {
  if (!p.expireDate) return null;
  return Math.round((new Date(p.expireDate + "T00:00:00") - today) / 86400000);
}

const stats = computed(() => {
  const expired = list.value.filter(p => { const d = daysLeft(p); return d != null && d < 0; }).length;
  const soon = list.value.filter(p => { const d = daysLeft(p); return d != null && d >= 0 && d <= 90; }).length;
  return { total: list.value.length, ok: list.value.length - expired, soon, expired };
});

async function loadPilots() {
  const res = await api("/api/pilots");
  if (res.code !== 0) { err.value = res.msg || "加载失败"; list.value = []; return; }
  err.value = "";
  list.value = res.data || [];
}

async function addPilot() {
  const f = form.value;
  const name = f.name.trim();
  const licenseNo = f.licenseNo.trim();
  if (!name) { toast("飞手姓名不能为空", "err"); return; }
  if (!licenseNo) { toast("执照号不能为空", "err"); return; }
  const res = await api("/api/pilots", {
    method: "POST",
    body: JSON.stringify({
      name,
      licenseNo,
      licenseLevel: f.licenseLevel,
      expireDate: f.expireDate || null,
      allowedModels: f.allowedModels.trim() || null,
      phone: f.phone.trim() || null
    })
  });
  if (res.code === 0) {
    toast(`已新增飞手 ${name}`, "ok");
    form.value = { name: "", licenseNo: "", licenseLevel: "视距内", expireDate: "", allowedModels: "", phone: "" };
    loadPilots();
  } else {
    toast(res.msg || "新增失败", "err");
  }
}

onMounted(loadPilots);
</script>

<template>
  <div class="kpis">
    <div class="kpi"><div class="k">在册飞手</div><div class="v">{{ stats.total }}<span class="u">人</span></div></div>
    <div class="kpi"><div class="k">执照有效</div><div class="v">{{ stats.ok }}<span class="u">人</span></div></div>
    <div class="kpi"><div class="k">90 天内到期</div><div class="v">{{ stats.soon }}<span class="u">人</span></div></div>
    <div class="kpi"><div class="k">已过期</div><div class="v">{{ stats.expired }}<span class="u">人</span></div></div>
  </div>

  <div v-if="manage" class="card" style="margin-bottom:12px">
    <h3>新增飞手</h3>
    <div class="form-grid">
      <div class="field"><label>姓名 *</label><input v-model="form.name" placeholder="张三"></div>
      <div class="field"><label>执照号 *</label><input v-model="form.licenseNo" placeholder="5101-2024-0001"></div>
      <div class="field">
        <label>执照等级</label>
        <select v-model="form.licenseLevel"><option>视距内</option><option>超视距</option><option>教员</option></select>
      </div>
      <div class="field"><label>到期日</label><input v-model="form.expireDate" type="date"></div>
      <div class="field"><label>可飞机型</label><input v-model="form.allowedModels" placeholder="M30T,M350"></div>
      <div class="field"><label>联系电话</label><input v-model="form.phone" placeholder="11 位"></div>
      <div class="field act"><button class="btn primary" @click="addPilot">新增飞手</button></div>
    </div>
    <div class="hint">执照到期前 90 天会在本页与统计里标红，飞行计划提交时也会核对飞手是否在册。</div>
  </div>

  <div class="tbl-wrap">
    <table class="tbl">
      <thead>
        <tr>
          <th>姓名</th><th>执照号</th><th>等级</th><th>到期日</th><th>剩余</th>
          <th>可飞机型</th><th>电话</th><th>状态</th>
        </tr>
      </thead>
      <tbody>
        <tr v-if="err"><td colspan="8" class="empty">{{ err }}</td></tr>
        <tr v-else-if="!list.length"><td colspan="8" class="empty">还没有飞手档案</td></tr>
        <tr v-for="p in list" :key="p.id ?? p.licenseNo">
          <td>{{ p.name }}</td>
          <td class="mono">{{ p.licenseNo || "-" }}</td>
          <td>{{ p.licenseLevel || "-" }}</td>
          <td class="mono">{{ p.expireDate || "-" }}</td>
          <td>
            <span v-if="daysLeft(p) == null" class="mono">—</span>
            <span v-else-if="daysLeft(p) < 0" style="color:var(--err)">已过期 {{ -daysLeft(p) }} 天</span>
            <span v-else-if="daysLeft(p) <= 90" style="color:var(--warn)">{{ daysLeft(p) }} 天</span>
            <span v-else class="mono">{{ daysLeft(p) }} 天</span>
          </td>
          <td>{{ p.allowedModels || "-" }}</td>
          <td class="mono">{{ p.phone || "-" }}</td>
          <td><StatusBadge :value="p.status === 'ACTIVE' ? 'READY' : 'DISABLED'" /></td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
