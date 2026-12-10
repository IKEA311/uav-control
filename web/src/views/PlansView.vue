<script setup>
import { ref, onMounted } from "vue";
import { api } from "../api";
import { can } from "../session";
import { toast } from "../ui";
import { hm, toLocalInput } from "../format";
import StatusBadge from "../components/StatusBadge.vue";

const devices = ref([]);
const pilots = ref([]);
const plans = ref([]);
const status = ref("");
const msg = ref("预检会核对空域冲突、限高、设备状态与飞手执照，不落库。新建后为草稿，需提交后才进入审批。");
const err = ref("");

const form = ref({
  deviceId: "",
  pilotName: "",
  startTime: toLocalInput(Date.now() + 3600_000),
  endTime: toLocalInput(Date.now() + 7200_000),
  maxAlt: 80,
  taskType: "巡检",
  routeGeojson: '{"type":"LineString","coordinates":[[103.9210,30.7420],[103.9240,30.7440],[103.9260,30.7460]]}'
});

const canApprove = () => can.approve();

/* 新建计划的下拉数据：只列可飞设备与在册飞手，避免选了就被预检拦。 */
async function initForm() {
  const dev = await api("/api/devices?page=1&size=300");
  devices.value = ((dev.data && dev.data.records) || [])
    .filter(d => ["IN_STORE", "READY", "FLYING"].includes(d.status));
  form.value.deviceId = devices.value.length ? devices.value[0].deviceId : "";

  const pl = await api("/api/pilots");
  pilots.value = (pl.data || []).filter(p => p.status !== "DISABLED");
  form.value.pilotName = pilots.value.length ? pilots.value[0].name : "";
}

function body() {
  const f = form.value;
  return {
    deviceId: f.deviceId,
    pilotName: f.pilotName,
    startTime: f.startTime ? new Date(f.startTime).getTime() : null,
    endTime: f.endTime ? new Date(f.endTime).getTime() : null,
    maxAlt: Number(f.maxAlt || 0),
    taskType: f.taskType,
    routeGeojson: (f.routeGeojson || "").trim()
  };
}

/* 先预检再落库：校验不过直接停在预检，不产生脏草稿。 */
async function checkPlan(create) {
  const b = body();
  if (!b.deviceId) { toast("没有可用设备", "err"); return; }
  if (!b.pilotName) { toast("没有在册飞手", "err"); return; }
  if (!b.routeGeojson) { toast("航线不能为空", "err"); return; }

  msg.value = "校验中…";
  const chk = await api("/api/plans/validate", { method: "POST", body: JSON.stringify(b) });
  if (chk.code !== 0) {
    msg.value = chk.msg || "校验失败";
    toast(chk.msg || "校验失败", "err");
    return;
  }

  const r = chk.data || {};
  const lines = [];
  if ((r.violations || []).length) lines.push("阻断：" + r.violations.join("；"));
  if ((r.warnings || []).length) lines.push("提示：" + r.warnings.join("；"));
  msg.value = lines.length ? lines.join("　") : "预检通过";
  if (!r.passed) { toast("预检未通过，不能提交", "err"); return; }
  if (!create) { toast("预检通过", "ok"); return; }

  const pilot = pilots.value.find(x => x.name === b.pilotName);
  if (pilot && pilot.licenseNo) b.pilotLicense = pilot.licenseNo;

  const res = await api("/api/plans", { method: "POST", body: JSON.stringify(b) });
  if (res.code === 0) {
    toast(`已新建 ${(res.data || {}).planNo || "计划"}（草稿）`, "ok");
    loadPlans();
  } else {
    toast(res.msg || "新建失败", "err");
  }
}

async function loadPlans() {
  const res = await api("/api/plans" + (status.value ? "?status=" + status.value : ""));
  if (res.code !== 0) { err.value = res.msg || "加载失败"; plans.value = []; return; }
  err.value = "";
  plans.value = res.data || [];
}

const ACTS = {
  submit: id => ({ path: `/api/plans/${id}/submit`, method: "POST" }),
  dept: id => ({ path: `/api/plans/${id}/dept-approve`, method: "POST", body: { comment: "资料齐全，同意" } }),
  control: id => ({ path: `/api/plans/${id}/control-approve`, method: "POST", body: { comment: "空域可用，放行" } }),
  reject: id => ({ path: `/api/plans/${id}/reject`, method: "POST", body: { step: "CONTROL", comment: "不符合放行条件" } })
};

async function planAct(act, id) {
  const a = ACTS[act](id);
  const res = await api(a.path, { method: a.method, body: a.body ? JSON.stringify(a.body) : undefined });
  toast(res.code === 0 ? "操作成功" : (res.msg || "操作失败"), res.code === 0 ? "ok" : "err");
  loadPlans();
}

onMounted(() => { initForm(); loadPlans(); });
</script>

<template>
  <div class="card" style="margin-bottom:12px">
    <h3>新建飞行计划</h3>
    <div class="form-grid">
      <div class="field">
        <label>设备 *</label>
        <select v-model="form.deviceId">
          <option v-if="!devices.length" value="">没有可用设备</option>
          <option v-for="d in devices" :key="d.deviceId" :value="d.deviceId">{{ d.deviceId }} · {{ d.status }}</option>
        </select>
      </div>
      <div class="field">
        <label>飞手 *</label>
        <select v-model="form.pilotName">
          <option v-if="!pilots.length" value="">没有在册飞手</option>
          <option v-for="p in pilots" :key="p.name" :value="p.name">{{ p.name }} · {{ p.licenseLevel || "-" }}</option>
        </select>
      </div>
      <div class="field"><label>开始时间</label><input v-model="form.startTime" type="datetime-local"></div>
      <div class="field"><label>结束时间</label><input v-model="form.endTime" type="datetime-local"></div>
      <div class="field"><label>最大高度 m</label><input v-model="form.maxAlt" type="number" min="1" max="500"></div>
      <div class="field">
        <label>任务类型</label>
        <select v-model="form.taskType"><option>巡检</option><option>测绘</option><option>运输</option><option>应急</option></select>
      </div>
      <div class="field wide">
        <label>航线（GeoJSON LineString）</label>
        <textarea v-model="form.routeGeojson" rows="3"></textarea>
      </div>
      <div class="field act">
        <button class="btn" @click="checkPlan(false)">预检</button>
        <button class="btn primary" @click="checkPlan(true)">新建</button>
      </div>
    </div>
    <div class="hint">{{ msg }}</div>
  </div>

  <div class="card" style="margin-bottom:12px">
    <div class="form-row">
      <div class="field">
        <label>状态过滤</label>
        <select v-model="status" @change="loadPlans">
          <option value="">全部</option>
          <option value="DRAFT">草稿</option>
          <option value="SUBMITTED">待部门审核</option>
          <option value="DEPT_APPROVED">待管制放行</option>
          <option value="RELEASED">已放行</option>
          <option value="REJECTED">已驳回</option>
        </select>
      </div>
      <button class="btn" @click="loadPlans">刷新</button>
    </div>
  </div>

  <div class="tbl-wrap">
    <table class="tbl">
      <thead>
        <tr>
          <th>计划号</th><th>设备</th><th>飞手</th><th>时间窗</th><th>最大高度</th><th>状态</th><th style="width:230px">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-if="err"><td colspan="7" class="empty">{{ err }}</td></tr>
        <tr v-else-if="!plans.length"><td colspan="7" class="empty">没有符合条件的计划</td></tr>
        <tr v-for="p in plans" :key="p.id">
          <td class="mono">{{ p.planNo || p.id }}</td>
          <td>{{ p.deviceId || "-" }}</td>
          <td>{{ p.pilotName || "-" }}</td>
          <td class="mono">{{ hm(p.startTime) }} → {{ hm(p.endTime) }}</td>
          <td class="num">{{ p.maxAlt ?? "-" }} m</td>
          <td><StatusBadge :value="p.status" /></td>
          <td>
            <button v-if="p.status === 'DRAFT'" class="btn sm" @click="planAct('submit', p.id)">提交</button>
            <button v-if="p.status === 'SUBMITTED' && canApprove()" class="btn sm primary" @click="planAct('dept', p.id)">部门审核</button>
            <button v-if="p.status === 'DEPT_APPROVED' && canApprove()" class="btn sm primary" @click="planAct('control', p.id)">管制放行</button>
            <button v-if="(p.status === 'SUBMITTED' || p.status === 'DEPT_APPROVED') && canApprove()" class="btn sm danger" @click="planAct('reject', p.id)">驳回</button>
            <span v-if="p.status !== 'DRAFT' && !canApprove()" class="mono">—</span>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
