<script setup>
import { ref, computed, onMounted } from "vue";
import { api } from "../api";
import { can } from "../session";
import { toast, openModal } from "../ui";
import { dt } from "../format";
import StatusBadge from "../components/StatusBadge.vue";
import KeyArchiveModal from "../components/KeyArchiveModal.vue";
import TrackModal from "../components/TrackModal.vue";

const manage = can.manage();
const all = ref([]);
const err = ref("");
const kw = ref("");
const statusFilter = ref("");
const form = ref({ deviceId: "", model: "", category: "小型", ownerName: "", ownerIdCard: "", ownerPhone: "" });

const rows = computed(() => {
  let list = all.value;
  if (statusFilter.value) list = list.filter(d => d.status === statusFilter.value);
  const k = kw.value.trim().toLowerCase();
  if (k) list = list.filter(d => [d.deviceId, d.model, d.ownerName].some(v => String(v || "").toLowerCase().includes(k)));
  return list;
});

async function loadDevices() {
  const res = await api("/api/devices?page=1&size=300");
  if (res.code !== 0) { err.value = res.msg || "加载失败"; all.value = []; return; }
  err.value = "";
  all.value = (res.data && res.data.records) || [];
}

async function addDevice() {
  const f = form.value;
  const deviceId = f.deviceId.trim();
  if (!deviceId) { toast("设备识别码不能为空", "err"); return; }
  const res = await api("/api/devices", {
    method: "POST",
    body: JSON.stringify({
      deviceId,
      model: f.model.trim() || null,
      category: f.category,
      ownerName: f.ownerName.trim() || null,
      ownerIdCard: f.ownerIdCard.trim() || null,
      ownerPhone: f.ownerPhone.trim() || null
    })
  });
  if (res.code === 0) {
    toast(`已新增 ${deviceId}，v1 密钥已建立`, "ok");
    form.value = { deviceId: "", model: "", category: "小型", ownerName: "", ownerIdCard: "", ownerPhone: "" };
    loadDevices();
  } else {
    toast(res.msg || "新增失败", "err");
  }
}

async function rotateKey(deviceId) {
  const res = await api(`/api/devices/${encodeURIComponent(deviceId)}/rotate`, { method: "POST" });
  toast(res.code === 0 ? `${deviceId} 已轮换到 v${(res.data || {}).keyVersion || ""}`
    : (res.msg || "轮换失败"), res.code === 0 ? "ok" : "err");
  if (res.code === 0) showKeys(deviceId);
}

function showKeys(deviceId) {
  openModal(`密钥档案 · ${deviceId}`, KeyArchiveModal, { deviceId });
}

function showTrack(deviceId) {
  openModal(`历史轨迹 · ${deviceId}`, TrackModal, { deviceId });
}

onMounted(loadDevices);
</script>

<template>
  <div v-if="manage" class="card" style="margin-bottom:12px">
    <h3>新增设备</h3>
    <div class="form-grid">
      <div class="field"><label>设备识别码 *</label><input v-model="form.deviceId" placeholder="UAV-0101"></div>
      <div class="field"><label>机型</label><input v-model="form.model" placeholder="M30T"></div>
      <div class="field">
        <label>类别</label>
        <select v-model="form.category"><option>小型</option><option>轻型</option><option>中型</option></select>
      </div>
      <div class="field"><label>所有人</label><input v-model="form.ownerName" placeholder="飞手1"></div>
      <div class="field"><label>身份证号</label><input v-model="form.ownerIdCard" placeholder="18 位，入库前加密"></div>
      <div class="field"><label>手机号</label><input v-model="form.ownerPhone" placeholder="11 位，入库前加密"></div>
      <div class="field act"><button class="btn primary" @click="addDevice">新增设备</button></div>
    </div>
    <div class="hint">入库同时建立 v1 密钥档案（一机一密）；身份证与手机号入库前加密存储，明文只在已登录会话内可见。</div>
  </div>

  <div class="card" style="margin-bottom:12px">
    <div class="form-row">
      <div class="field"><label>搜索</label><input v-model="kw" placeholder="设备号 / 机型 / 所有人"></div>
      <div class="field">
        <label>状态</label>
        <select v-model="statusFilter">
          <option value="">全部</option>
          <option>IN_STORE</option><option>READY</option>
          <option>FLYING</option><option>LOCKED</option><option>DISABLED</option>
        </select>
      </div>
      <button class="btn" @click="loadDevices">刷新</button>
      <span class="hint" style="margin-left:auto">共 {{ all.length }} 台，筛出 {{ rows.length }} 台</span>
    </div>
  </div>

  <div class="tbl-wrap">
    <table class="tbl">
      <thead>
        <tr>
          <th>设备号</th><th>机型</th><th>类别</th><th>所有人</th><th>手机号</th>
          <th>状态</th><th>登记时间</th><th style="width:200px">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-if="err"><td colspan="8" class="empty">{{ err }}</td></tr>
        <tr v-else-if="!rows.length"><td colspan="8" class="empty">没有符合条件的设备</td></tr>
        <tr v-for="d in rows" :key="d.deviceId">
          <td class="mono">{{ d.deviceId }}</td>
          <td>{{ d.model || "-" }}</td>
          <td>{{ d.category || "-" }}</td>
          <td>{{ d.ownerName || "-" }}</td>
          <td class="mono">{{ d.ownerPhone || "-" }}</td>
          <td><StatusBadge :value="d.status" /></td>
          <td class="mono">{{ dt(d.createdAt) }}</td>
          <td>
            <button class="btn sm" @click="showKeys(d.deviceId)">密钥</button>
            <button class="btn sm" @click="showTrack(d.deviceId)">轨迹</button>
            <button v-if="manage" class="btn sm" @click="rotateKey(d.deviceId)">轮换</button>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
