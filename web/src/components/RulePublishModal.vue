<script setup>
import { ref } from "vue";
import { api } from "../api";
import { toast } from "../ui";

/* 发布规则新版本：法规或阈值变了只改配置，不改代码（报告难点六） */
const props = defineProps({
  rule: { type: Object, required: true },
  onDone: { type: Function, default: null }
});
const emit = defineEmits(["close"]);

const current = props.rule.current || {};
const applyTo = ref(current.applyTo || "ALL");
const conditionExpr = ref(current.conditionExpr || "");
const remark = ref("");

async function submit() {
  const res = await api(`/api/alerts/rules/${encodeURIComponent(props.rule.ruleCode)}/versions`, {
    method: "POST",
    body: JSON.stringify({ applyTo: applyTo.value, conditionExpr: conditionExpr.value, remark: remark.value })
  });
  if (res.code === 0) {
    toast(`已发布 v${res.data.ruleVersion}`, "ok");
    if (props.onDone) props.onDone();
    emit("close");
  } else {
    toast(res.msg || "发布失败", "err");
  }
}
</script>

<template>
  <div class="form-grid">
    <div class="field">
      <label>适用对象</label>
      <input v-model="applyTo" placeholder="ALL 或 model=M30T,category=小型">
    </div>
    <div class="field">
      <label>备注</label>
      <input v-model="remark" placeholder="依据哪条法规或哪次调整">
    </div>
  </div>
  <div class="field">
    <label>判定条件（条件 =&gt; 级别:动作，多个分档用分号分隔）</label>
    <textarea v-model="conditionExpr" rows="3"></textarea>
  </div>
  <div class="hint">可用变量：lat lng alt spd batt hdg sats pitch roll pitch_abs roll_abs
    zone in_forbidden silent_sec link_state。动作 RTL 会自动下发返航指令。</div>
  <button class="btn primary" @click="submit">发布</button>
</template>
