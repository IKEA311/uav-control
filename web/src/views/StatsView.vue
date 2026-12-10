<script setup>
import { ref, onMounted, onBeforeUnmount } from "vue";
import * as echarts from "echarts";
import { api } from "../api";
import { toast } from "../ui";

const kpi = ref({ devices: 0, sorties: 0, minutes: 0, approval: 0 });
const c1 = ref(null), c2 = ref(null), c3 = ref(null), c4 = ref(null);
const charts = [];
let onResize = null;

const dark = { textStyle: { color: "#8fa3bf" }, grid: { left: 44, right: 18, top: 24, bottom: 28 } };
const axis = {
  axisLine: { lineStyle: { color: "rgba(124,170,255,.16)" } },
  axisLabel: { color: "#8fa3bf", fontSize: 11 },
  splitLine: { lineStyle: { color: "rgba(124,170,255,.08)" } }
};

function init(el) {
  const c = echarts.init(el);
  charts.push(c);
  return c;
}

async function load() {
  const res = await api("/api/stats/overview");
  if (res.code !== 0) { toast(res.msg || "统计加载失败", "err"); return; }
  const d = res.data;
  kpi.value = {
    devices: d.devices.total,
    sorties: d.flights.sorties,
    minutes: d.flights.totalMinutes,
    approval: d.approval.avgMinutes
  };

  // 告警类型
  const byType = d.alerts.byType || {};
  const typeEntries = Object.entries(byType).sort((a, b) => a[1] - b[1]);
  init(c1.value).setOption({
    textStyle: dark.textStyle,
    grid: { left: 92, right: 26, top: 14, bottom: 24 },
    tooltip: { trigger: "axis", axisPointer: { type: "shadow" } },
    xAxis: { type: "value", ...axis },
    yAxis: { type: "category", data: typeEntries.map(x => x[0]), ...axis },
    series: [{
      type: "bar", barWidth: 14, data: typeEntries.map(x => x[1]),
      itemStyle: { color: "#4d9dff", borderRadius: [0, 3, 3, 0] },
      label: { show: true, position: "right", color: "#8fa3bf", fontSize: 11 }
    }]
  });

  // 7 天趋势
  const daily = (d.dailyAlerts || []).slice().reverse();
  init(c2.value).setOption({
    ...dark,
    tooltip: { trigger: "axis" },
    xAxis: { type: "category", data: daily.map(x => String(x.D || x.d || "").slice(5)), ...axis },
    yAxis: { type: "value", ...axis },
    series: [{
      type: "line", smooth: true, symbolSize: 6,
      data: daily.map(x => x.C ?? x.c ?? 0),
      itemStyle: { color: "#4d9dff" },
      areaStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: "rgba(59,123,246,.35)" },
          { offset: 1, color: "rgba(59,123,246,0)" }])
      }
    }]
  });

  // 空域热度
  const heat = d.zoneHeat || {};
  init(c3.value).setOption({
    ...dark,
    tooltip: {},
    xAxis: { type: "category", data: Object.keys(heat), ...axis },
    yAxis: { type: "value", ...axis },
    series: [{
      type: "bar", barWidth: 18, data: Object.values(heat),
      itemStyle: { color: "#22d3ee", borderRadius: [3, 3, 0, 0] }
    }]
  });

  // 设备状态分布
  const dev = await api("/api/devices?page=1&size=300");
  const cnt = {};
  ((dev.data && dev.data.records) || []).forEach(x => { cnt[x.status || "-"] = (cnt[x.status || "-"] || 0) + 1; });
  const STATUS_COLOR = {
    IN_STORE: "#5b6c86", READY: "#4d9dff", FLYING: "#34d399",
    LOCKED: "#f5b64c", DISABLED: "#ff6b76"
  };
  init(c4.value).setOption({
    ...dark,
    tooltip: { trigger: "item" },
    series: [{
      type: "pie", radius: ["42%", "70%"], center: ["50%", "52%"],
      itemStyle: { borderColor: "#0b1322", borderWidth: 2 },
      label: { color: "#8fa3bf", fontSize: 11 },
      data: Object.entries(cnt).map(([k, v]) => ({
        name: k, value: v, itemStyle: { color: STATUS_COLOR[k] || "#8fa3bf" }
      }))
    }]
  });
}

onMounted(() => {
  load();
  onResize = () => charts.forEach(c => c.resize());
  window.addEventListener("resize", onResize);
});

onBeforeUnmount(() => {
  if (onResize) window.removeEventListener("resize", onResize);
  charts.forEach(c => { try { c.dispose(); } catch { /* 已销毁 */ } });
  charts.length = 0;
});
</script>

<template>
  <div class="kpis">
    <div class="kpi"><div class="k">设备总数</div><div class="v">{{ kpi.devices }}</div><div class="d">台账登记</div></div>
    <div class="kpi"><div class="k">已放行架次</div><div class="v">{{ kpi.sorties }}</div><div class="d">状态 RELEASED</div></div>
    <div class="kpi"><div class="k">累计飞行</div><div class="v">{{ kpi.minutes }}<span class="u">分钟</span></div><div class="d">按计划时间窗累加</div></div>
    <div class="kpi"><div class="k">平均审批时长</div><div class="v">{{ kpi.approval }}<span class="u">分钟</span></div><div class="d">提交到放行</div></div>
  </div>
  <div class="grid-2" style="margin-bottom:12px">
    <div class="card"><h3>告警类型分布</h3><div class="chart" ref="c1"></div></div>
    <div class="card"><h3>近 7 天告警趋势</h3><div class="chart" ref="c2"></div></div>
  </div>
  <div class="grid-2">
    <div class="card"><h3>空域热度（24 小时采样）</h3><div class="chart" ref="c3"></div></div>
    <div class="card"><h3>设备状态分布</h3><div class="chart" ref="c4"></div></div>
  </div>
</template>
