<script setup>
import { ref, onMounted, onBeforeUnmount } from "vue";
import { api } from "../api";
import { can } from "../session";
import { toast, openModal } from "../ui";
import { dt } from "../format";
import StatusBadge from "../components/StatusBadge.vue";
import RulePublishModal from "../components/RulePublishModal.vue";

const canHandle = can.issue();
const canApprove = can.approve();
const status = ref("OPEN");
const alerts = ref([]);
const rules = ref([]);
const stats = ref({ open: 0, acked: 0, closed: 0, rtl: 0 });
const err = ref("");
const ruleErr = ref("");
let timer = null;

async function loadAlerts() {
  const res = await api("/api/alerts" + (status.value ? "?status=" + status.value + "&limit=50" : "?limit=50"));
  if (res.code !== 0) { err.value = res.msg || "加载失败"; alerts.value = []; }
  else { err.value = ""; alerts.value = res.data || []; }

  const s = await api("/api/alerts/stats");
  if (s.code === 0) {
    stats.value = {
      open: s.data.open,
      acked: s.data.acked ?? 0,
      closed: s.data.closed ?? 0,
      rtl: s.data.rtl ?? 0
    };
  }
}

async function loadRules() {
  const res = await api("/api/alerts/rules");
  if (res.code !== 0) { ruleErr.value = res.msg || "加载失败"; rules.value = []; return; }
  ruleErr.value = "";
  rules.value = res.data || [];
}

async function alertAct(id, act) {
  const res = await api(`/api/alerts/${id}/${act}`, {
    method: "POST",
    body: JSON.stringify({ comment: act === "ack" ? "调度已确认" : "处置完成，闭环归档" })
  });
  toast(res.code === 0 ? "操作成功" : (res.msg || "操作失败"), res.code === 0 ? "ok" : "err");
  loadAlerts();
}

async function toggleRule(rule, enabled) {
  const r = await api(`/api/alerts/rules/${encodeURIComponent(rule.ruleCode)}/toggle?enabled=${enabled}`, { method: "POST" });
  toast(r.code === 0 ? `规则 ${rule.ruleCode} 已${enabled ? "启用" : "停用"}` : (r.msg || "更新失败"),
    r.code === 0 ? "ok" : "err");
  if (r.code !== 0) loadRules();   // 失败就把开关拨回去
}

function publish(rule) {
  openModal(`发布新版本 · ${rule.name}`, RulePublishModal, { rule, onDone: loadRules });
}

onMounted(() => {
  loadAlerts();
  loadRules();
  timer = setInterval(loadAlerts, 6000);
});
onBeforeUnmount(() => { if (timer) clearInterval(timer); });
</script>

<template>
  <div class="kpis">
    <div class="kpi"><div class="k">未处置</div><div class="v">{{ stats.open }}<span class="u">条</span></div></div>
    <div class="kpi"><div class="k">已确认</div><div class="v">{{ stats.acked }}<span class="u">条</span></div></div>
    <div class="kpi"><div class="k">已归档</div><div class="v">{{ stats.closed }}<span class="u">条</span></div></div>
    <div class="kpi"><div class="k">自动返航</div><div class="v">{{ stats.rtl }}<span class="u">次</span></div></div>
  </div>

  <div class="card" style="margin-bottom:12px">
    <div class="form-row">
      <div class="field">
        <label>状态</label>
        <select v-model="status" @change="loadAlerts">
          <option value="OPEN">未处置</option>
          <option value="">全部</option>
          <option value="ACKED">已确认</option>
          <option value="CLOSED">已归档</option>
        </select>
      </div>
      <button class="btn" @click="loadAlerts">刷新</button>
    </div>
  </div>

  <div class="stack">
    <div v-if="err" class="empty">{{ err }}</div>
    <div v-else-if="!alerts.length" class="empty"><span class="big">✓</span>没有告警</div>
    <div v-for="a in alerts" :key="a.id" class="card" style="padding:12px 14px">
      <div style="display:flex;align-items:center;gap:8px;margin-bottom:6px">
        <StatusBadge :value="a.level" />
        <span class="mono" style="font-size:11.5px;color:var(--dim)">{{ a.alertNo }}</span>
        <span class="mono" style="font-size:11.5px">{{ a.deviceId }}</span>
        <span style="margin-left:auto"><StatusBadge :value="a.status" /></span>
      </div>
      <div style="font-size:12.5px;margin-bottom:6px">{{ a.message || "" }}</div>
      <div style="display:flex;align-items:center;gap:10px;font-size:11px;color:var(--dim-2)">
        <span>{{ a.ruleCode }}</span><span>{{ dt(a.triggeredAt) }}</span>
        <span v-if="a.autoAction" class="badge b-info">{{ a.autoAction }}</span>
        <span class="acts">
          <button v-if="canHandle && a.status === 'OPEN'" class="btn sm" @click="alertAct(a.id, 'ack')">确认</button>
          <button v-if="canHandle && a.status === 'ACKED'" class="btn sm" @click="alertAct(a.id, 'close')">归档</button>
        </span>
      </div>
    </div>
  </div>

  <div class="card" style="margin-top:12px">
    <h3>告警规则{{ canApprove ? "" : "（只读）" }}</h3>
    <div v-if="ruleErr" class="empty">{{ ruleErr }}</div>
    <div v-else-if="!rules.length" class="empty">没有配置规则</div>
    <div v-for="r in rules" :key="r.ruleCode" class="li">
      <div class="l">
        <div class="t">{{ r.ruleCode }} · {{ r.name }}</div>
        <div class="s">
          {{ r.current ? `v${r.current.ruleVersion} · 适用 ${r.current.applyTo} · ${r.current.conditionExpr}` : "已停用" }}
        </div>
        <div class="s">{{ r.alertType }} · 历史版本 {{ (r.history || []).length }} 个</div>
      </div>
      <div class="acts">
        <button v-if="canApprove" class="btn sm" @click="publish(r)">新版本</button>
        <label class="sw" :title="canApprove ? '启停该规则' : '仅调度员与管理员可调整'">
          <input type="checkbox" :checked="r.enabled" :disabled="!canApprove"
                 @change="toggleRule(r, $event.target.checked)"><i></i>
        </label>
      </div>
    </div>
    <div class="hint">关掉规则后该类告警不再产生；autoAction=RTL 的规则触发时会自动下发返航指令。</div>
  </div>
</template>
