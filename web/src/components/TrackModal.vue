<script setup>
import { ref, onMounted, onBeforeUnmount } from "vue";
import * as echarts from "echarts";
import { api } from "../api";
import { hm } from "../format";

const props = defineProps({ deviceId: { type: String, required: true } });
const minutes = ref("600");
const info = ref("");
const loading = ref(false);
const box = ref(null);
let chart = null;

async function load() {
  loading.value = true;
  info.value = "";
  const res = await api(`/api/telemetry/history?deviceId=${encodeURIComponent(props.deviceId)}&minutes=${minutes.value}&limit=2000`);
  loading.value = false;
  if (res.code !== 0) { info.value = res.msg || "查询失败"; return; }
  const pts = res.data || [];
  if (!pts.length) {
    info.value = "设备离线或尚未上报。跑一下模拟器即可产生数据。";
    if (chart) { chart.dispose(); chart = null; }
    return;
  }
  if (!chart) chart = echarts.init(box.value);
  const axis = {
    axisLine: { lineStyle: { color: "rgba(124,170,255,.16)" } },
    axisLabel: { color: "#8fa3bf", fontSize: 10 },
    splitLine: { lineStyle: { color: "rgba(124,170,255,.08)" } }
  };
  chart.setOption({
    textStyle: { fontFamily: "system-ui" },
    grid: { left: 46, right: 52, top: 32, bottom: 26 },
    tooltip: { trigger: "axis" },
    legend: {
      data: ["真高 m", "电量 %"], right: 12, top: 2, itemWidth: 14, itemHeight: 8,
      textStyle: { color: "#8fa3bf", fontSize: 11 }
    },
    xAxis: { type: "category", data: pts.map(p => hm(p.ts)), ...axis },
    yAxis: [
      { type: "value", name: "m", ...axis, nameTextStyle: { color: "#5b6c86" } },
      { type: "value", name: "%", min: 0, max: 100, ...axis, nameTextStyle: { color: "#5b6c86" } }
    ],
    series: [
      { name: "真高 m", type: "line", smooth: true, symbol: "none", data: pts.map(p => p.alt),
        lineStyle: { width: 1.6, color: "#4d9dff" }, areaStyle: { color: "rgba(77,157,255,.12)" } },
      { name: "电量 %", type: "line", smooth: true, symbol: "none", yAxisIndex: 1,
        data: pts.map(p => p.batt), lineStyle: { width: 1.4, color: "#34d399" } }
    ]
  }, true);
  const first = pts[0], last = pts[pts.length - 1];
  info.value = `共 ${pts.length} 个点，${hm(first.ts)} → ${hm(last.ts)}；最高 ${Math.max(...pts.map(p => Number(p.alt) || 0)).toFixed(1)} m`;
}

onMounted(load);
onBeforeUnmount(() => { if (chart) { chart.dispose(); chart = null; } });
</script>

<template>
  <div class="form-row" style="margin-bottom:10px">
    <div class="field">
      <label>回溯时长</label>
      <select v-model="minutes">
        <option value="30">30 分钟</option>
        <option value="120">2 小时</option>
        <option value="600">10 小时</option>
      </select>
    </div>
    <button class="btn" @click="load">重新加载</button>
  </div>
  <div ref="box" style="height:280px"></div>
  <div v-if="loading" class="empty">解密中…</div>
  <div class="hint">{{ info }}</div>
</template>
