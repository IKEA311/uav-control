<script setup>
import { ref, onMounted, onBeforeUnmount } from "vue";
import { api } from "../api";
import { can } from "../session";
import { toast, openModal } from "../ui";
import { dt } from "../format";
import StatusBadge from "../components/StatusBadge.vue";
import CommandDetailModal from "../components/CommandDetailModal.vue";

const canIssue = can.issue();
const devices = ref([]);
const commands = ref([]);
const err = ref("");
const deviceId = ref("");
const commandType = ref("TAKEOFF");
let timer = null;

const TYPES = ["TAKEOFF", "HOVER", "ROUTE_UPLOAD", "RETURN", "LAND", "LOCK", "UNLOCK", "PARAM_SET"];

async function loadDevices() {
  const res = await api("/api/devices?page=1&size=200");
  devices.value = (res.data && res.data.records) || [];
  if (devices.value.length) deviceId.value = devices.value[0].deviceId;
}

async function issue() {
  if (!deviceId.value) { toast("没有可用设备", "err"); return; }
  const res = await api("/api/commands", {
    method: "POST",
    body: JSON.stringify({
      deviceId: deviceId.value,
      commandType: commandType.value,
      payload: {},
      idemKey: deviceId.value + "-" + commandType.value + "-" + Date.now()
    })
  });
  if (res.code === 0) toast(`已下发 ${res.data.commandNo}`, "ok");
  else toast(res.msg || "下发失败", "err");
  loadCommands();
}

async function loadCommands() {
  const res = await api("/api/commands");
  if (res.code !== 0) { err.value = res.msg || "加载失败"; commands.value = []; return; }
  err.value = "";
  commands.value = res.data || [];
}

function showDetail(no) {
  openModal(`指令 ${no}`, CommandDetailModal, { commandNo: no });
}

onMounted(() => {
  if (canIssue) loadDevices();
  loadCommands();
  timer = setInterval(loadCommands, 4000);
});
onBeforeUnmount(() => { if (timer) clearInterval(timer); });
</script>

<template>
  <div v-if="canIssue" class="card" style="margin-bottom:12px">
    <h3>下发指令</h3>
    <div class="form-row">
      <div class="field">
        <label>目标设备</label>
        <select v-model="deviceId">
          <option v-for="d in devices" :key="d.deviceId" :value="d.deviceId">{{ d.deviceId }} · {{ d.status || "-" }}</option>
        </select>
      </div>
      <div class="field">
        <label>指令类型</label>
        <select v-model="commandType"><option v-for="t in TYPES" :key="t" :value="t">{{ t }}</option></select>
      </div>
      <button class="btn primary" @click="issue">下发</button>
    </div>
  </div>
  <div v-else class="card" style="margin-bottom:12px"><div class="empty">当前角色只能查看指令记录，不能下发</div></div>

  <div class="tbl-wrap">
    <table class="tbl">
      <thead>
        <tr><th>指令号</th><th>设备</th><th>类型</th><th>状态</th><th>下发人</th><th>回执</th><th>时间</th></tr>
      </thead>
      <tbody>
        <tr v-if="err"><td colspan="7" class="empty">{{ err }}</td></tr>
        <tr v-else-if="!commands.length"><td colspan="7" class="empty">还没有指令记录</td></tr>
        <tr v-for="c in commands" :key="c.commandNo" style="cursor:pointer" @click="showDetail(c.commandNo)">
          <td class="mono">{{ c.commandNo }}</td>
          <td>{{ c.deviceId }}</td>
          <td>{{ c.commandType }}</td>
          <td><StatusBadge :value="c.status" /></td>
          <td class="mono">{{ c.issuedBy || "-" }}</td>
          <td class="mono">{{ c.ackCode == null ? "—" : c.ackCode + " " + (c.ackMsg || "").slice(0, 16) }}</td>
          <td class="mono">{{ dt(c.issuedAt) }}</td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
