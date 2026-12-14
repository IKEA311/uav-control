<script setup>
import { ref, onMounted, onBeforeUnmount } from "vue";
import L from "leaflet";
import { api } from "../api";
import { can } from "../session";
import { tele, onTelemetryFlush } from "../telemetry";
import { wgs2gcj } from "../utils/geo";
import Icon from "../components/Icon.vue";
import StatusBadge from "../components/StatusBadge.vue";

const esc = s => String(s ?? "").replace(/[&<>"']/g, c =>
  ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

const activeDevices = ref({ active: 0, total: 0 });
const flyingCount = ref(0);
const openAlerts = ref(0);
const flying = ref([]);
const alerts = ref([]);
const coord = ref("30.7505°N / 103.9325°E");
const hudOff = ref(localStorage.getItem("uav_hud_off") === "1");
const metrics = ref({ decrypt: null, cmd: null, e2e: null, count: 0 });

let map = null;
let zoneLayer = null;
let timer = null;
let offFlush = null;
const markers = {};
const trails = {};

/* 链路密码学指标：直接读 /api/metrics/summary，把解密、指令加密与端到端
   P95 叠在地图上，阈值分别对应报告里的 20ms / 20ms / 1s 验收线。 */
function metricP95(o) {
  // windowEmpty：分位窗口（约两分钟）里没有样本，分位数是 0 而不是"耗时为零"，
  // 这时按待采样显示，不能把 0.00 ms 当成实测值摆在大屏上。
  if (!o || !o.count || o.windowEmpty) return null;
  const v = o.p95 ?? o.p50 ?? o.meanMs;
  return Number.isFinite(Number(v)) ? Number(v) : null;
}

function fmtMs(v) {
  if (v == null) return "待采样";
  return (v < 10 ? v.toFixed(2) : v.toFixed(1)) + " ms";
}
const barWidth = (v, budget) => (v == null ? "0%" : Math.min(100, v / budget * 100).toFixed(1) + "%");

async function loadCryptoStats() {
  if (hudOff.value || !can.keys()) return;   // 收起了、或当前角色看不了运行指标，就别白打接口
  const res = await api("/api/metrics/summary");
  if (res.code !== 0) return;
  const d = res.data || {};
  metrics.value = {
    decrypt: metricP95(d.decrypt),
    cmd: metricP95(d.commandEncrypt),
    e2e: metricP95(d.e2e),
    count: (d.decrypt && d.decrypt.count) || 0
  };
}

function toggleHud(off) {
  hudOff.value = off;
  localStorage.setItem("uav_hud_off", off ? "1" : "0");
  if (!off) loadCryptoStats();
}

function updateCoord() {
  if (!map) return;
  const c = map.getCenter();
  coord.value = `${c.lat.toFixed(4)}°N / ${c.lng.toFixed(4)}°E`;
}

async function loadZones() {
  const res = await api("/api/airspaces");
  if (res.code !== 0 || !map) return;
  const COLOR = { FORBIDDEN: "#ff6b76", RESTRICTED: "#f5b64c", ALLOWED: "#34d399" };
  (res.data || []).forEach(z => {
    try {
      const g = typeof z.geojson === "string" ? JSON.parse(z.geojson) : z.geojson;
      const rings = g.type === "Polygon" ? [g.coordinates] : g.coordinates;
      const c = COLOR[z.zoneType] || "#8fa3bf";
      rings.forEach(ring => {
        const latlngs = (ring[0] || []).map(p => wgs2gcj(p[1], p[0]));
        L.polygon(latlngs, {
          color: c, weight: 1.5, fillColor: c, fillOpacity: .07, dashArray: "4 3"
        }).bindTooltip(`${esc(z.name)} · ${esc(z.zoneType)}`, { sticky: true }).addTo(zoneLayer);
      });
    } catch { /* 脏 geojson 直接跳过，不影响其余空域 */ }
  });
}

/* 四旋翼俯视图标记：机头随 hdg 旋转，低电量变红，飞行中带脉冲光环 */
function droneGlyph(hdg) {
  return `<svg viewBox="0 0 32 32" class="glyph" style="transform:rotate(${Number(hdg) || 0}deg)" aria-hidden="true">
    <g fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
      <rect x="12.4" y="12.4" width="7.2" height="7.2" rx="2.2"/>
      <path d="M12.4 12.4 8 8M19.6 12.4 24 8M12.4 19.6 8 24M19.6 19.6 24 24"/>
      <circle cx="6.1" cy="6.1" r="2.7"/><circle cx="25.9" cy="6.1" r="2.7"/>
      <circle cx="6.1" cy="25.9" r="2.7"/><circle cx="25.9" cy="25.9" r="2.7"/>
      <circle cx="16" cy="16" r="1.3"/>
    </g></svg>`;
}

function droneIcon(m) {
  const fly = (Number(m.alt) || 0) > 0.5;
  const low = (m.batt ?? 100) < 20;
  return L.divIcon({
    className: "uav-icon-wrap",
    iconSize: [34, 34],
    iconAnchor: [17, 17],
    html: `<div class="uav-marker ${fly ? "flying" : "idle"} ${low ? "low-batt" : ""}">
      <span class="halo"></span>${droneGlyph(m.hdg)}</div>`
  });
}

function upsertMarker(m) {
  if (!map || m.lat == null) return;
  const fly = (Number(m.alt) || 0) > 0.5;
  const low = (m.batt ?? 100) < 20;
  const pt = wgs2gcj(Number(m.lat), Number(m.lng));
  let mk = markers[m.deviceId];
  if (!mk) {
    mk = L.marker(pt, { icon: droneIcon(m), keyboard: false, riseOnHover: true }).addTo(map);
    mk.bindTooltip("", { direction: "top", offset: [0, -14] });
    markers[m.deviceId] = mk;
  } else {
    mk.setLatLng(pt);
    // 直接改 DOM，避免每帧重建 divIcon；100 台 × 5Hz 也不会积压
    const el = mk.getElement();
    if (el) {
      const box = el.querySelector(".uav-marker");
      const g = el.querySelector(".glyph");
      if (box) {
        box.classList.toggle("flying", fly);
        box.classList.toggle("idle", !fly);
        box.classList.toggle("low-batt", low);
      }
      if (g) g.style.transform = `rotate(${Number(m.hdg) || 0}deg)`;
    }
  }
  mk.setTooltipContent(
    `<div class="tip"><b>${esc(m.deviceId)}</b>
      <span>高度 <em>${(Number(m.alt) || 0).toFixed(0)} m</em> · 电量 <em>${(Number(m.batt) || 0).toFixed(0)}%</em></span>
      <span>速度 ${(Number(m.spd) || 0).toFixed(1)} m/s · 航向 ${(Number(m.hdg) || 0).toFixed(0)}°</span></div>`,
    { direction: "top", offset: [0, -14] });
  updateTrail(m, pt, fly);
}

/* 短轨迹尾迹：每台机保留最近 12 个点，只用于态势感知，不作为审计依据 */
function updateTrail(m, pt, fly) {
  if (!map || !fly) return;
  let t = trails[m.deviceId];
  if (!t) {
    const line = L.polyline([], {
      color: "#22d3ee", weight: 1.2, opacity: .32, dashArray: "3 4", interactive: false
    }).addTo(map);
    t = { line, pts: [] };
    trails[m.deviceId] = t;
  }
  const last = t.pts[t.pts.length - 1];
  if (!last || last[0] !== pt[0] || last[1] !== pt[1]) {
    t.pts.push(pt);
    if (t.pts.length > 12) t.pts.shift();
    t.line.setLatLngs(t.pts);
  }
}

function initMap() {
  map = L.map(document.getElementById("map"), { zoomControl: true, attributionControl: true })
    .setView(wgs2gcj(30.7505, 103.9325), 14);
  // OSM/CARTO 在部分网络下不可达，用高德路网瓦片；高德是 GCJ-02，绘点前要纠偏
  L.tileLayer("https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x={x}&y={y}&z={z}", {
    subdomains: ["1", "2", "3", "4"], maxZoom: 18,
    attribution: "&copy; 高德地图"
  }).addTo(map);
  zoneLayer = L.layerGroup().addTo(map);
  map.on("move", updateCoord);
  // 容器尺寸在 initMap 之后才算稳，补两次重算，否则只铺几块瓦片
  setTimeout(() => { if (map) map.invalidateSize(); }, 250);
  setTimeout(() => { if (map) map.invalidateSize(); }, 800);
  loadZones();
  updateCoord();
  tele.devices.forEach(d => upsertMarker(d));
}

async function refreshDevices() {
  const res = await api("/api/devices?page=1&size=200");
  if (res.code !== 0) return;
  const rows = res.data.records || [];
  flying.value = rows.filter(d => d.status === "FLYING").slice(0, 8);
  flyingCount.value = rows.filter(d => d.status === "FLYING").length;   // 与设备状态一致
}

async function refreshAlerts() {
  const res = await api("/api/alerts?status=OPEN&limit=6");
  if (res.code !== 0) return;
  alerts.value = res.data || [];
  openAlerts.value = alerts.value.length;
}

async function refreshOverview() {
  const ov = await api("/api/stats/overview");
  if (ov.code === 0) activeDevices.value = { active: ov.data.devices.active, total: ov.data.devices.total };
}

const latestOf = id => tele.devices.get(id) || {};

onMounted(() => {
  initMap();
  offFlush = onTelemetryFlush(batch => batch.forEach(m => upsertMarker(m)));
  refreshOverview();
  refreshDevices();
  refreshAlerts();
  loadCryptoStats();
  timer = setInterval(() => {
    refreshDevices();
    refreshAlerts();
    loadCryptoStats();
  }, 8000);
});

onBeforeUnmount(() => {
  if (timer) clearInterval(timer);
  if (offFlush) offFlush();
  if (map) { map.remove(); map = null; }
});
</script>

<template>
  <div class="kpis">
    <div class="kpi">
      <div class="k"><Icon name="i-drone" class="k-ico" />在线设备</div>
      <div class="v">{{ activeDevices.active }}<span class="u">/ {{ activeDevices.total }} 台</span></div>
      <div class="d">最近 5 分钟有遥测</div>
    </div>
    <div class="kpi">
      <div class="k"><Icon name="i-radar" class="k-ico" />在飞设备</div>
      <div class="v">{{ flyingCount }}<span class="u">架</span></div>
      <div class="d">设备状态为 FLYING</div>
    </div>
    <div class="kpi">
      <div class="k"><Icon name="i-alert" class="k-ico" />未处置告警</div>
      <div class="v">{{ openAlerts }}<span class="u">条</span></div>
      <div class="d">含自动返航记录</div>
    </div>
    <div class="kpi">
      <div class="k"><Icon name="i-wifi" class="k-ico" />报文总数</div>
      <div class="v">{{ tele.msg }}<span class="u">条</span></div>
      <div class="d">本次会话累计 · 200ms 聚合刷新</div>
    </div>
  </div>

  <div class="dash">
    <div class="card map-card">
      <div class="map-wrap">
        <div id="map"></div>
        <div class="map-hud"><span class="live-dot"></span>LIVE AIRSPACE <b>{{ coord }}</b></div>
        <div class="crypto-hud" :class="{ off: hudOff }">
          <div class="ch-head">
            <span class="ch-dot"></span>ENCRYPTED LINK<b>AES-256-GCM</b>
            <button class="ch-x" type="button" title="收起链路指标" aria-label="收起链路指标" @click="toggleHud(true)">×</button>
          </div>
          <div class="ch-grid">
            <div><span>遥测解密 P95</span><b>{{ fmtMs(metrics.decrypt) }}</b><i><em :style="{ width: barWidth(metrics.decrypt, 20) }"></em></i></div>
            <div><span>指令加密 P95</span><b>{{ fmtMs(metrics.cmd) }}</b><i><em :style="{ width: barWidth(metrics.cmd, 20) }"></em></i></div>
            <div><span>端到端 P95</span><b>{{ fmtMs(metrics.e2e) }}</b><i><em :style="{ width: barWidth(metrics.e2e, 1000) }"></em></i></div>
          </div>
          <div class="ch-foot"><b>{{ metrics.count }}</b> 条报文已解密 · HKDF 派生 · 一机一密</div>
        </div>
        <button v-if="hudOff" class="ch-open" type="button" @click="toggleHud(false)">链路指标</button>
        <div class="map-legend">
          <span><i style="background:#ff6b76"></i>禁飞区</span>
          <span><i style="background:#f5b64c"></i>限飞区</span>
          <span><i style="background:#34d399"></i>适飞区</span>
        </div>
      </div>
    </div>

    <div class="side-col">
      <div class="card">
        <h3>在飞设备</h3>
        <div v-if="!flying.length" class="empty">当前无在飞设备</div>
        <div v-for="d in flying" :key="d.deviceId" class="li">
          <div class="l">
            <div class="t">{{ d.deviceId }}</div>
            <div class="s">
              {{ d.model || "-" }} · 高度 {{ (latestOf(d.deviceId).alt ?? 0).toFixed(0) }}m ·
              电量 {{ (latestOf(d.deviceId).batt ?? 0).toFixed(0) }}%
            </div>
          </div>
          <StatusBadge value="FLYING" />
        </div>
      </div>
      <div class="card grow">
        <h3>未处置告警</h3>
        <div class="scroll">
          <div v-if="!alerts.length" class="empty">暂无未处置告警</div>
          <div v-for="a in alerts" :key="a.id" class="li">
            <div class="l">
              <div class="t">{{ a.deviceId }} · {{ a.ruleCode }}</div>
              <div class="s">{{ (a.message || "").slice(0, 40) }}</div>
            </div>
            <div style="text-align:right"><StatusBadge :value="a.level" /></div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
