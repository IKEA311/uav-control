/* 无人机管控平台 · 前端控制台
   纯静态，无构建步骤。所有数据走 /api，实时走 /ws/telemetry。 */

const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));
const esc = s => String(s ?? "").replace(/[&<>"']/g, c =>
  ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

const state = {
  token: localStorage.getItem("uav_token") || "",
  user: localStorage.getItem("uav_user") || "",
  role: localStorage.getItem("uav_role") || "",
  realName: localStorage.getItem("uav_name") || "",
  view: "dashboard",
  devices: new Map(),
  msg: 0,
  ws: null,
  map: null,
  markers: {},
  zoneLayer: null,
  charts: [],
  timer: null
};

/* ---------- 通用 ---------- */
function toast(msg, kind = "") {
  const box = $("#toast");
  const t = document.createElement("div");
  t.className = "t " + kind;
  t.textContent = msg;
  box.appendChild(t);
  setTimeout(() => t.remove(), 3200);
}

async function api(path, opts = {}) {
  const headers = Object.assign({}, opts.headers || {});
  if (state.token) headers["Authorization"] = "Bearer " + state.token;
  if (opts.body && !headers["Content-Type"]) headers["Content-Type"] = "application/json";
  const res = await fetch(path, Object.assign({}, opts, { headers }));
  if (res.status === 401 || res.status === 403) {
    if (res.status === 401) logout();
  }
  const text = await res.text();
  let data;
  try { data = text ? JSON.parse(text) : {}; } catch { data = { code: -1, msg: text }; }
  if (!res.ok && data.code === undefined) {
    data = { code: res.status, msg: "HTTP " + res.status };
  }
  return data;
}

const ROLE_NAME = { ADMIN: "超级管理员", MANAGER: "管理员", USER: "普通用户" };

/* 能力开关。前端只决定「按钮显不显示」，真正的准入在后端 SecurityConfig，
   两边对不上时以接口返回的 403 为准——前端放宽不会越权，收紧只是少个入口。 */
const can = {
  manage: () => state.role === "ADMIN" || state.role === "MANAGER",  // 台账维护、计划审批、规则启停
  audit:  () => state.role === "ADMIN" || state.role === "MANAGER",  // 查审计
  keys:   () => state.role === "ADMIN",                              // 密钥生命周期、运行指标
  issue:  () => true                                                 // 三类角色都能下发指令与处置告警
};
const isAdmin = () => state.role === "ADMIN";

/* ---------- 弹窗 ---------- */
function modal(title, html, onMount) {
  closeModal();
  const wrap = document.createElement("div");
  wrap.className = "modal-wrap";
  wrap.id = "modalWrap";
  wrap.innerHTML = `<div class="modal">
      <div class="modal-head"><h3>${esc(title)}</h3><button class="btn sm" id="modalClose">关闭</button></div>
      <div class="modal-body">${html}</div>
    </div>`;
  document.body.appendChild(wrap);
  wrap.addEventListener("click", e => { if (e.target === wrap) closeModal(); });
  $("#modalClose").addEventListener("click", closeModal);
  if (onMount) onMount(wrap);
}
function closeModal() {
  if (state.modalChart) { try { state.modalChart.dispose(); } catch { } state.modalChart = null; }
  const w = $("#modalWrap");
  if (w) w.remove();
}
document.addEventListener("keydown", e => { if (e.key === "Escape") closeModal(); });

/* 毫秒 → datetime-local 需要的 yyyy-MM-ddTHH:mm */
function toLocalInput(ms) {
  const d = new Date(ms);
  const p = n => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

const BADGE = {
  DRAFT: "b-mute", SUBMITTED: "b-info", DEPT_APPROVED: "b-info",
  RELEASED: "b-ok", REJECTED: "b-err",
  SENT: "b-warn", ACKED: "b-ok", FAILED: "b-err", TIMEOUT: "b-err",
  OPEN: "b-err", CLOSED: "b-mute",
  IN_STORE: "b-mute", READY: "b-info", FLYING: "b-ok", LOCKED: "b-warn", DISABLED: "b-err",
  SUCCESS: "b-ok", FAIL: "b-err",
  CRITICAL: "b-err", MAJOR: "b-warn", MINOR: "b-info", INFO: "b-mute"
};
const badge = v => `<span class="badge ${BADGE[v] || "b-mute"}">${esc(v || "-")}</span>`;

const dt = v => {
  if (!v) return "-";
  const d = new Date(v);
  if (isNaN(d)) return esc(v);
  const p = n => String(n).padStart(2, "0");
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
};
const hm = v => {
  const d = new Date(v);
  if (isNaN(d)) return "-";
  const p = n => String(n).padStart(2, "0");
  return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
};

/* ---------- 登录 ---------- */
$("#loginForm").addEventListener("submit", async e => {
  e.preventDefault();
  const err = $("#loginErr");
  err.textContent = "";
  const body = JSON.stringify({ username: $("#u").value.trim(), password: $("#p").value });
  const res = await api("/api/auth/login", { method: "POST", body });
  if (res.code !== 0) {
    err.textContent = res.msg || "登录失败";
    return;
  }
  const d = res.data;
  state.token = d.token; state.role = d.role; state.user = $("#u").value.trim();
  state.realName = d.realName || state.user;
  localStorage.setItem("uav_token", state.token);
  localStorage.setItem("uav_user", state.user);
  localStorage.setItem("uav_role", state.role);
  localStorage.setItem("uav_name", state.realName);
  boot();
});

function logout() {
  state.token = ""; state.role = ""; state.user = ""; state.realName = "";
  ["uav_token", "uav_user", "uav_role", "uav_name"].forEach(k => localStorage.removeItem(k));
  if (state.ws) { try { state.ws.close(); } catch { } state.ws = null; }
  $("#shell").hidden = true;
  $("#login").hidden = false;
}

$("#logoutBtn").addEventListener("click", logout);


/* ---------- 启动 ---------- */
function boot() {
  $("#login").hidden = true;
  $("#shell").hidden = false;
  $("#userName").textContent = state.user;
  $("#userRole").textContent = ROLE_NAME[state.role] || state.role;
  connectWs();
  loadFooter();
  // 按能力收导航：员工看不到审计，其余入口都在
  $$("#nav a[data-need]").forEach(a => { if (!can[a.dataset.need]()) a.remove(); });
  const hash = (location.hash || "#/dashboard").replace("#/", "");
  go(VIEWS[hash] ? hash : "dashboard");
}

function connectWs() {
  const proto = location.protocol === "https:" ? "wss" : "ws";
  try {
    state.ws = new WebSocket(proto + "://" + location.host + "/ws/telemetry");
  } catch { return; }
  state.ws.onopen = () => { $("#wsDot").classList.add("on"); $("#wsTxt").textContent = "实时连接"; };
  state.ws.onclose = () => {
    $("#wsDot").classList.remove("on"); $("#wsTxt").textContent = "已断开";
    setTimeout(connectWs, 3000);
  };
  state.ws.onmessage = ev => {
    let m; try { m = JSON.parse(ev.data); } catch { return; }
    state.devices.set(m.deviceId, m);
    state.msg++;
    $("#msgCount").textContent = state.msg;
    if (state.view === "dashboard") upsertMarker(m);
  };
}

async function loadFooter() {
  const m = await api("/api/metrics/summary");
  if (m.code === 0) $("#footReplay").textContent = m.data.replayBackend || "—";
  const h = await fetch("/actuator/health").then(r => r.json()).catch(() => null);
  $("#footHealth").textContent = h && h.status ? h.status : "—";
}

/* ---------- 路由 ---------- */
const TITLES = {
  dashboard: "监控大屏", plans: "飞行计划", commands: "指令中心",
  alerts: "告警中心", devices: "设备管理", pilots: "飞手管理",
  audit: "审计中心", stats: "统计分析"
};

/* 视图 → 所需能力。没列出的视图登录即可访问。 */
const NEED = { audit: "audit" };

function go(name) {
  // 直接改 hash 也要挡住，守卫放在路由函数里，不只放在启动逻辑里
  if (!VIEWS[name] || (NEED[name] && !can[NEED[name]]())) name = "dashboard";
  state.view = name;
  location.hash = "#/" + name;
  $("#pageTitle").textContent = TITLES[name] || name;
  $$("#nav a").forEach(a => a.classList.toggle("on", a.dataset.view === name));
  if (state.timer) { clearInterval(state.timer); state.timer = null; }
  destroyCharts();
  if (state.map) { state.map.remove(); state.map = null; state.markers = {}; }
  $("#view").innerHTML = "";
  VIEWS[name]();
}

$$("#nav a").forEach(a => a.addEventListener("click", () => go(a.dataset.view)));
window.addEventListener("hashchange", () => {
  const h = (location.hash || "#/dashboard").replace("#/", "");
  if (h !== state.view) go(h);
});

function destroyCharts() {
  state.charts.forEach(c => { try { c.dispose(); } catch { } });
  state.charts = [];
}

/* =====================================================================
   监控大屏
   ===================================================================== */
const VIEWS = {};

VIEWS.dashboard = async function () {
  $("#view").innerHTML = `
    <div class="kpis">
      <div class="kpi"><div class="k">在线设备</div><div class="v" id="kDev">0<span class="u">台</span></div><div class="d">最近 5 分钟有遥测</div></div>
      <div class="kpi"><div class="k">在飞设备</div><div class="v" id="kFly">0<span class="u">架</span></div><div class="d">设备状态为 FLYING</div></div>
      <div class="kpi"><div class="k">未处置告警</div><div class="v" id="kAlert">0<span class="u">条</span></div><div class="d">含自动返航记录</div></div>
      <div class="kpi"><div class="k">报文总数</div><div class="v" id="kMsg">0<span class="u">条</span></div><div class="d">本次会话累计</div></div>
    </div>
    <div class="dash">
      <div class="card map-card">
        <div class="map-wrap">
          <div id="map"></div>
          <div class="map-legend">
            <span><i style="background:#e5484d"></i>禁飞区</span>
            <span><i style="background:#e6a23c"></i>限飞区</span>
            <span><i style="background:#2ecc71"></i>适飞区</span>
          </div>
        </div>
      </div>
      <div class="side-col">
        <div class="card"><h3>在飞设备</h3><div id="devList"><div class="empty">等待遥测…</div></div></div>
        <div class="card grow"><h3>未处置告警</h3><div class="scroll" id="alertList"><div class="empty">暂无告警</div></div></div>
      </div>
    </div>`;

  initMap();
  const ov = await api("/api/stats/overview");
  if (ov.code === 0) {
    $("#kDev").innerHTML = `${ov.data.devices.active}<span class="u">/ ${ov.data.devices.total} 台</span>`;
    $("#kAlert").innerHTML = `${ov.data.alerts.open}<span class="u">条</span>`;
  }
  $("#kMsg").innerHTML = `${state.msg}<span class="u">条</span>`;

  refreshDevices();
  refreshDashAlerts();
  state.timer = setInterval(() => {
    if (state.view === "dashboard") { refreshDevices(); refreshDashAlerts(); }
  }, 8000);
};

/* ---------- 坐标纠偏：WGS-84 → GCJ-02 ----------
   后端存的经纬度是 WGS-84，高德瓦片是 GCJ-02，不转会让点位偏 300~600 米。 */
const X_PI = Math.PI * 3000.0 / 180.0;
const GCJ_A = 6378245.0, GCJ_EE = 0.00669342162296594323;

function outOfChina(lat, lng) {
  return !(lng > 73.66 && lng < 135.05 && lat > 3.86 && lat < 53.55);
}
function tLat(x, y) {
  let r = -100 + 2 * x + 3 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
  r += (20 * Math.sin(6 * x * Math.PI) + 20 * Math.sin(2 * x * Math.PI)) * 2 / 3;
  r += (20 * Math.sin(y * Math.PI) + 40 * Math.sin(y / 3 * Math.PI)) * 2 / 3;
  r += (160 * Math.sin(y / 12 * Math.PI) + 320 * Math.sin(y * Math.PI / 30)) * 2 / 3;
  return r;
}
function tLng(x, y) {
  let r = 300 + x + 2 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
  r += (20 * Math.sin(6 * x * Math.PI) + 20 * Math.sin(2 * x * Math.PI)) * 2 / 3;
  r += (20 * Math.sin(x * Math.PI) + 40 * Math.sin(x / 3 * Math.PI)) * 2 / 3;
  r += (150 * Math.sin(x / 12 * Math.PI) + 300 * Math.sin(x / 30 * Math.PI)) * 2 / 3;
  return r;
}
function wgs2gcj(lat, lng) {
  if (outOfChina(lat, lng)) return [lat, lng];
  let dLat = tLat(lng - 105.0, lat - 35.0);
  let dLng = tLng(lng - 105.0, lat - 35.0);
  const radLat = lat / 180.0 * Math.PI;
  let magic = Math.sin(radLat);
  magic = 1 - GCJ_EE * magic * magic;
  const sqrtMagic = Math.sqrt(magic);
  dLat = (dLat * 180.0) / ((GCJ_A * (1 - GCJ_EE)) / (magic * sqrtMagic) * Math.PI);
  dLng = (dLng * 180.0) / (GCJ_A / sqrtMagic * Math.cos(radLat) * Math.PI);
  return [lat + dLat, lng + dLng];
}

function initMap() {
  const box = $("#map");
  if (!box) return;
  state.map = L.map(box, { zoomControl: true, attributionControl: true })
    .setView(wgs2gcj(30.7505, 103.9325), 14);
  // OSM/CARTO 在部分网络下不可达，用高德路网瓦片；高德是 GCJ-02，绘点前要纠偏
  L.tileLayer("https://webrd0{s}.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x={x}&y={y}&z={z}", {
    subdomains: ["1", "2", "3", "4"], maxZoom: 18,
    attribution: "&copy; 高德地图"
  }).addTo(state.map);
  state.zoneLayer = L.layerGroup().addTo(state.map);
  // 容器尺寸在 initMap 之后才算稳，补一次重算，否则只铺几块瓦片
  setTimeout(() => { if (state.map) state.map.invalidateSize(); }, 250);
  setTimeout(() => { if (state.map) state.map.invalidateSize(); }, 800);
  loadZones();
  // 已有设备立即落点
  state.devices.forEach(d => upsertMarker(d));
}

async function loadZones() {
  const res = await api("/api/airspaces");
  if (res.code !== 0 || !state.map) return;
  const COLOR = { FORBIDDEN: "#e5484d", RESTRICTED: "#e6a23c", ALLOWED: "#2ecc71" };
  (res.data || []).forEach(z => {
    try {
      const g = typeof z.geojson === "string" ? JSON.parse(z.geojson) : z.geojson;
      const rings = g.type === "Polygon" ? [g.coordinates] : g.coordinates;
      const c = COLOR[z.zoneType] || "#8b95a5";
      rings.forEach(ring => {
        const latlngs = (ring[0] || []).map(p => wgs2gcj(p[1], p[0]));
        L.polygon(latlngs, {
          color: c, weight: 1.5, fillColor: c, fillOpacity: .07, dashArray: "4 3"
        }).bindTooltip(`${z.name} · ${z.zoneType}`, { sticky: true }).addTo(state.zoneLayer);
      });
    } catch { }
  });
}

function upsertMarker(m) {
  if (!state.map || m.lat == null) return;
  const flying = (m.alt || 0) > 0.5;
  const color = flying ? "#3b7bf6" : "#5f6a7a";
  const pt = wgs2gcj(m.lat, m.lng);
  let mk = state.markers[m.deviceId];
  if (!mk) {
    mk = L.circleMarker(pt, {
      radius: 5, color, weight: 2, fillColor: color, fillOpacity: .85
    }).addTo(state.map);
    state.markers[m.deviceId] = mk;
  } else {
    mk.setLatLng(pt);
    mk.setStyle({ color, fillColor: color });
  }
  mk.bindTooltip(
    `<b>${esc(m.deviceId)}</b><br>高度 ${(m.alt ?? 0).toFixed(0)} m · 电量 ${(m.batt ?? 0).toFixed(0)}%`,
    { direction: "top", offset: [0, -6] });
}

async function refreshDevices() {
  const box = $("#devList");
  if (!box) return;                       // 已经切走，别再碰 DOM
  const res = await api("/api/devices?page=1&size=200");
  if (res.code !== 0 || !$("#devList")) return;
  const rows = (res.data.records || []);
  const flying = rows.filter(d => d.status === "FLYING");
  const kf = $("#kFly");
  if (kf) kf.innerHTML = `${flying.length}<span class="u">架</span>`;   // 与设备状态一致
  if (!rows.length) { box.innerHTML = `<div class="empty">台账为空</div>`; return; }
  box.innerHTML = flying.length
    ? flying.slice(0, 8).map(d => {
      const t = state.devices.get(d.deviceId) || {};
      return `<div class="li"><div class="l"><div class="t">${esc(d.deviceId)}</div>
        <div class="s">${esc(d.model || "-")} · 高度 ${(t.alt ?? 0).toFixed(0)}m · 电量 ${(t.batt ?? 0).toFixed(0)}%</div></div>
        ${badge("FLYING")}</div>`;
    }).join("")
    : `<div class="empty">当前无在飞设备</div>`;
}

async function refreshDashAlerts() {
  const box = $("#alertList");
  if (!box) return;
  const res = await api("/api/alerts?status=OPEN&limit=6");
  if (res.code !== 0 || !$("#alertList")) return;
  const list = res.data || [];
  const ka = $("#kAlert");
  if (ka) ka.innerHTML = `${list.length}<span class="u">条</span>`;
  box.innerHTML = list.length ? list.map(a => `
    <div class="li">
      <div class="l">
        <div class="t">${esc(a.deviceId)} · ${esc(a.ruleCode)}</div>
        <div class="s">${esc((a.message || "").slice(0, 40))}</div>
      </div>
      <div style="text-align:right">${badge(a.level)}</div>
    </div>`).join("")
    : `<div class="empty">暂无未处置告警</div>`;
}

/* =====================================================================
   飞行计划
   ===================================================================== */
VIEWS.plans = async function () {
  $("#view").innerHTML = `
    <div class="card" style="margin-bottom:12px">
      <h3>新建飞行计划</h3>
      <div class="form-grid">
        <div class="field"><label>设备 *</label><select id="npDev"></select></div>
        <div class="field"><label>飞手 *</label><select id="npPilot"></select></div>
        <div class="field"><label>开始时间</label><input id="npStart" type="datetime-local"></div>
        <div class="field"><label>结束时间</label><input id="npEnd" type="datetime-local"></div>
        <div class="field"><label>最大高度 m</label><input id="npAlt" type="number" value="80" min="1" max="500"></div>
        <div class="field"><label>任务类型</label>
          <select id="npTask"><option>巡检</option><option>测绘</option><option>运输</option><option>应急</option></select></div>
        <div class="field wide"><label>航线（GeoJSON LineString）</label>
          <textarea id="npRoute" rows="3">{"type":"LineString","coordinates":[[103.9210,30.7420],[103.9240,30.7440],[103.9260,30.7460]]}</textarea></div>
        <div class="field act">
          <button class="btn" id="npCheck">预检</button>
          <button class="btn primary" id="npCreate">新建</button>
        </div>
      </div>
      <div class="hint" id="npMsg">预检会核对空域冲突、限高、设备状态与飞手执照，不落库。新建后为草稿，需提交后才进入审批。</div>
    </div>
    <div class="card" style="margin-bottom:12px">
      <div class="form-row">
        <div class="field"><label>状态过滤</label>
          <select id="planStatus">
            <option value="">全部</option>
            <option value="DRAFT">草稿</option>
            <option value="SUBMITTED">待部门审核</option>
            <option value="DEPT_APPROVED">待管制放行</option>
            <option value="RELEASED">已放行</option>
            <option value="REJECTED">已驳回</option>
          </select>
        </div>
        <button class="btn" id="planReload">刷新</button>
      </div>
    </div>
    <div class="tbl-wrap"><table class="tbl">
      <thead><tr>
        <th>计划号</th><th>设备</th><th>飞手</th><th>时间窗</th><th>最大高度</th><th>状态</th><th style="width:230px">操作</th>
      </tr></thead>
      <tbody id="planBody"><tr><td colspan="7" class="empty">加载中…</td></tr></tbody>
    </table></div>`;

  $("#planReload").addEventListener("click", loadPlans);
  $("#planStatus").addEventListener("change", loadPlans);
  initPlanForm();
  loadPlans();
};

let pilotCache = [];

/* 新建计划的下拉数据：只列可飞设备与在册飞手，避免选了就被预检拦。 */
async function initPlanForm() {
  if (!$("#npDev")) return;
  const now = Date.now();
  $("#npStart").value = toLocalInput(now + 3600_000);
  $("#npEnd").value = toLocalInput(now + 7200_000);

  const dev = await api("/api/devices?page=1&size=300");
  const devs = ((dev.data && dev.data.records) || [])
    .filter(d => ["IN_STORE", "READY", "FLYING"].includes(d.status));
  const devSel = $("#npDev");
  if (devSel) devSel.innerHTML = devs.length
    ? devs.map(d => `<option value="${esc(d.deviceId)}">${esc(d.deviceId)} · ${esc(d.status)}</option>`).join("")
    : `<option value="">没有可用设备</option>`;

  const pl = await api("/api/pilots");
  pilotCache = (pl.data || []).filter(p => p.status !== "DISABLED");
  const plSel = $("#npPilot");
  if (plSel) plSel.innerHTML = pilotCache.length
    ? pilotCache.map(p => `<option value="${esc(p.name)}">${esc(p.name)} · ${esc(p.licenseLevel || "-")}</option>`).join("")
    : `<option value="">没有在册飞手</option>`;

  const btnCheck = $("#npCheck");
  const btnCreate = $("#npCreate");
  if (btnCheck) btnCheck.addEventListener("click", () => checkPlan(false));
  if (btnCreate) btnCreate.addEventListener("click", () => checkPlan(true));
}

function planFormBody() {
  const start = $("#npStart").value ? new Date($("#npStart").value).getTime() : null;
  const end = $("#npEnd").value ? new Date($("#npEnd").value).getTime() : null;
  return {
    deviceId: $("#npDev").value,
    pilotName: $("#npPilot").value,
    startTime: start,
    endTime: end,
    maxAlt: Number($("#npAlt").value || 0),
    taskType: $("#npTask").value,
    routeGeojson: $("#npRoute").value.trim()
  };
}

/* 先预检再落库：校验不过直接停在预检，不产生脏草稿。 */
async function checkPlan(create) {
  const body = planFormBody();
  const msg = $("#npMsg");
  if (!msg) return;                    // 预检是异步的，用户可能已经切走
  if (!body.deviceId) { toast("没有可用设备", "err"); return; }
  if (!body.pilotName) { toast("没有在册飞手", "err"); return; }
  if (!body.routeGeojson) { toast("航线不能为空", "err"); return; }

  msg.textContent = "校验中…";
  const chk = await api("/api/plans/validate", { method: "POST", body: JSON.stringify(body) });
  if (chk.code !== 0) { msg.textContent = chk.msg || "校验失败"; toast(chk.msg || "校验失败", "err"); return; }

  const r = chk.data || {};
  const lines = [];
  if ((r.violations || []).length) lines.push("阻断：" + r.violations.join("；"));
  if ((r.warnings || []).length) lines.push("提示：" + r.warnings.join("；"));
  msg.textContent = lines.length ? lines.join("　") : "预检通过";
  if (!r.passed) { toast("预检未通过，不能提交", "err"); return; }
  if (!create) { toast("预检通过", "ok"); return; }

  const pilot = pilotCache.find(x => x.name === body.pilotName);
  if (pilot && pilot.licenseNo) body.pilotLicense = pilot.licenseNo;

  const res = await api("/api/plans", { method: "POST", body: JSON.stringify(body) });
  if (res.code === 0) {
    toast(`已新建 ${(res.data || {}).planNo || "计划"}（草稿）`, "ok");
    loadPlans();
  } else {
    toast(res.msg || "新建失败", "err");
  }
}

async function loadPlans() {
  const st = $("#planStatus") ? $("#planStatus").value : "";
  const res = await api("/api/plans" + (st ? "?status=" + st : ""));
  const body = $("#planBody");
  if (!body) return;
  if (res.code !== 0) { body.innerHTML = `<tr><td colspan="7" class="empty">${esc(res.msg)}</td></tr>`; return; }
  const list = res.data || [];
  if (!list.length) { body.innerHTML = `<tr><td colspan="7" class="empty">没有符合条件的计划</td></tr>`; return; }
  const canApprove = can.manage();   // 员工只能提交，不能审批
  body.innerHTML = list.map(p => {
    const acts = [];
    if (p.status === "DRAFT")
      acts.push(`<button class="btn sm" data-act="submit" data-id="${p.id}">提交</button>`);
    if (p.status === "SUBMITTED" && canApprove)
      acts.push(`<button class="btn sm primary" data-act="dept" data-id="${p.id}">部门审核</button>`);
    if (p.status === "DEPT_APPROVED" && canApprove)
      acts.push(`<button class="btn sm primary" data-act="control" data-id="${p.id}">管制放行</button>`);
    if ((p.status === "SUBMITTED" || p.status === "DEPT_APPROVED") && canApprove)
      acts.push(`<button class="btn sm danger" data-act="reject" data-id="${p.id}">驳回</button>`);
    return `<tr>
      <td class="mono">${esc(p.planNo || p.id)}</td>
      <td>${esc(p.deviceId || "-")}</td>
      <td>${esc(p.pilotName || "-")}</td>
      <td class="mono">${hm(p.startTime)} → ${hm(p.endTime)}</td>
      <td class="num">${p.maxAlt ?? "-"} m</td>
      <td>${badge(p.status)}</td>
      <td>${acts.join(" ") || `<span class="mono">—</span>`}</td>
    </tr>`;
  }).join("");

  $$("#planBody button").forEach(b => b.addEventListener("click", () => planAct(b.dataset.act, b.dataset.id)));
}

async function planAct(act, id) {
  const map = {
    submit: { path: `/api/plans/${id}/submit`, method: "POST" },
    dept: { path: `/api/plans/${id}/dept-approve`, method: "POST", body: { comment: "资料齐全，同意" } },
    control: { path: `/api/plans/${id}/control-approve`, method: "POST", body: { comment: "空域可用，放行" } },
    reject: { path: `/api/plans/${id}/reject`, method: "POST", body: { step: "CONTROL", comment: "不符合放行条件" } }
  }[act];
  if (!map) return;
  const res = await api(map.path, {
    method: map.method,
    body: map.body ? JSON.stringify(map.body) : undefined
  });
  toast(res.code === 0 ? "操作成功" : (res.msg || "操作失败"), res.code === 0 ? "ok" : "err");
  loadPlans();
}

/* =====================================================================
   指令中心
   ===================================================================== */
VIEWS.commands = async function () {
  const canIssue = true;
  $("#view").innerHTML = `
    ${canIssue ? `
    <div class="card" style="margin-bottom:12px">
      <h3>下发指令</h3>
      <div class="form-row">
        <div class="field"><label>目标设备</label><select id="cmdDev"></select></div>
        <div class="field"><label>指令类型</label>
          <select id="cmdType">
            <option value="TAKEOFF">起飞</option>
            <option value="HOVER">悬停</option>
            <option value="ROUTE_UPLOAD">航线上传</option>
            <option value="RETURN">返航</option>
            <option value="LAND">降落</option>
            <option value="LOCK">锁定</option>
            <option value="UNLOCK">解锁</option>
            <option value="PARAM_SET">参数下发</option>
          </select>
        </div>
        <button class="btn primary" id="cmdSend">下发</button>
      </div>
    </div>` : `<div class="card" style="margin-bottom:12px"><div class="empty">当前角色只能查看指令记录，不能下发</div></div>`}
    <div class="tbl-wrap"><table class="tbl">
      <thead><tr><th>指令号</th><th>设备</th><th>类型</th><th>状态</th><th>下发人</th><th>回执</th><th>时间</th></tr></thead>
      <tbody id="cmdBody"><tr><td colspan="7" class="empty">加载中…</td></tr></tbody>
    </table></div>`;

  if (canIssue) {
    const res = await api("/api/devices?page=1&size=200");
    const rows = (res.data && res.data.records) || [];
    $("#cmdDev").innerHTML = rows.map(d =>
      `<option value="${esc(d.deviceId)}">${esc(d.deviceId)} · ${esc(d.status || "-")}</option>`).join("");
    $("#cmdSend").addEventListener("click", issueCmd);
  }
  loadCommands();
  state.timer = setInterval(() => { if (state.view === "commands") loadCommands(); }, 4000);
};

async function issueCmd() {
  const deviceId = $("#cmdDev").value;
  const commandType = $("#cmdType").value;
  if (!deviceId) { toast("没有可用设备", "err"); return; }
  const res = await api("/api/commands", {
    method: "POST",
    body: JSON.stringify({
      deviceId, commandType, payload: {},
      idemKey: deviceId + "-" + commandType + "-" + Date.now()
    })
  });
  if (res.code === 0) toast(`已下发 ${res.data.commandNo}`, "ok");
  else toast(res.msg || "下发失败", "err");
  loadCommands();
}

async function loadCommands() {
  const res = await api("/api/commands");
  const body = $("#cmdBody");
  if (!body) return;
  if (res.code !== 0) { body.innerHTML = `<tr><td colspan="7" class="empty">${esc(res.msg)}</td></tr>`; return; }
  const list = res.data || [];
  if (!list.length) { body.innerHTML = `<tr><td colspan="7" class="empty">还没有指令记录</td></tr>`; return; }
  body.innerHTML = list.map(c => `<tr data-no="${esc(c.commandNo)}" style="cursor:pointer">
    <td class="mono">${esc(c.commandNo)}</td>
    <td>${esc(c.deviceId)}</td>
    <td>${esc(c.commandType)}</td>
    <td>${badge(c.status)}</td>
    <td class="mono">${esc(c.issuedBy || "-")}</td>
    <td class="mono">${c.ackCode == null ? "—" : esc(c.ackCode) + " " + esc((c.ackMsg || "").slice(0, 16))}</td>
    <td class="mono">${dt(c.issuedAt)}</td>
  </tr>`).join("");

  $$("#cmdBody tr[data-no]").forEach(tr =>
    tr.addEventListener("click", () => showCommandDetail(tr.dataset.no)));
}

/* 指令详情：明文不落库，这里看到的是状态与审计轨迹，不是报文内容。 */
async function showCommandDetail(no) {
  const res = await api(`/api/commands/${encodeURIComponent(no)}`);
  if (res.code !== 0) { toast(res.msg || "查询失败", "err"); return; }
  const c = res.data.command || {};
  const trail = res.data.trail || [];
  const actBadge = a => a === "ACK" ? "b-ok" : (a === "TIMEOUT" || a === "REJECT") ? "b-err"
    : a === "RETRY" ? "b-warn" : "b-info";
  modal(`指令 ${no}`, `
    <dl class="kv">
      <dt>设备</dt><dd class="mono">${esc(c.deviceId)}</dd>
      <dt>指令类型</dt><dd>${esc(c.commandType)}</dd>
      <dt>状态</dt><dd>${badge(c.status)}</dd>
      <dt>下发人</dt><dd class="mono">${esc(c.issuedBy || "-")}</dd>
      <dt>密钥版本</dt><dd class="mono">v${esc(c.keyVersion == null ? "-" : c.keyVersion)}</dd>
      <dt>下发时间</dt><dd class="mono">${dt(c.issuedAt)}</dd>
      <dt>回执</dt><dd class="mono">${c.ackCode == null ? "—" : esc(c.ackCode) + " " + esc(c.ackMsg || "")}</dd>
      <dt>重传次数</dt><dd>${esc(c.retryCount == null ? 0 : c.retryCount)}</dd>
    </dl>
    <h3 style="margin:18px 0 0;font-size:12px;color:var(--dim);letter-spacing:.6px">审计轨迹</h3>
    <div class="tbl-wrap"><table class="tbl">
      <thead><tr><th style="width:110px">动作</th><th style="width:130px">操作人</th><th>详情</th><th style="width:130px">时间</th></tr></thead>
      <tbody>${trail.length ? trail.map(a => `<tr>
        <td><span class="badge ${actBadge(a.action)}">${esc(a.action)}</span></td>
        <td class="mono">${esc(a.operator || "-")}</td>
        <td>${esc(a.detail || "")}</td>
        <td class="mono">${dt(a.createdAt)}</td>
      </tr>`).join("") : `<tr><td colspan="4" class="empty">没有轨迹记录</td></tr>`}</tbody>
    </table></div>
    <div class="hint">ISSUE 下发 · ACK 设备回执 · RETRY 超时重传 · TIMEOUT 判超时 · REJECT 状态机拒绝。
    密文报文只在 flight_command.cipher 里，接口不回显明文。</div>
  `);
}

/* =====================================================================
   告警中心
   ===================================================================== */
VIEWS.alerts = async function () {
  $("#view").innerHTML = `
    <div class="kpis">
      <div class="kpi"><div class="k">未处置</div><div class="v" id="aOpen">0<span class="u">条</span></div></div>
      <div class="kpi"><div class="k">已确认</div><div class="v" id="aAck">0<span class="u">条</span></div></div>
      <div class="kpi"><div class="k">已归档</div><div class="v" id="aClose">0<span class="u">条</span></div></div>
      <div class="kpi"><div class="k">自动返航</div><div class="v" id="aRtl">0<span class="u">次</span></div></div>
    </div>
    <div class="card" style="margin-bottom:12px">
      <div class="form-row">
        <div class="field"><label>状态</label>
          <select id="alStatus">
            <option value="OPEN">未处置</option>
            <option value="">全部</option>
            <option value="ACKED">已确认</option>
            <option value="CLOSED">已归档</option>
          </select>
        </div>
        <button class="btn" id="alReload">刷新</button>
      </div>
    </div>
    <div id="alList" class="stack"><div class="empty">加载中…</div></div>
    <div class="card" style="margin-top:12px">
      <h3>告警规则${can.manage() ? "" : "（只读）"}</h3>
      <div id="ruleList"><div class="empty">加载中…</div></div>
      <div class="hint">关掉规则后该类告警不再产生；autoAction=RTL 的规则触发时会自动下发返航指令。</div>
    </div>`;

  $("#alReload").addEventListener("click", loadAlerts);
  $("#alStatus").addEventListener("change", loadAlerts);
  loadAlerts();
  loadRules();
  state.timer = setInterval(() => { if (state.view === "alerts") loadAlerts(); }, 6000);
};

async function loadAlerts() {
  const st = $("#alStatus") ? $("#alStatus").value : "OPEN";
  const res = await api("/api/alerts" + (st ? "?status=" + st : "") + (st ? "&limit=50" : "?limit=50"));
  const box = $("#alList");
  if (!box) return;
  if (res.code !== 0) { box.innerHTML = `<div class="empty">${esc(res.msg)}</div>`; return; }
  const list = res.data || [];
  const canHandle = true;
  box.innerHTML = list.length ? list.map(a => `
    <div class="card" style="padding:12px 14px">
      <div style="display:flex;align-items:center;gap:8px;margin-bottom:6px">
        ${badge(a.level)}<span class="mono" style="font-size:11.5px;color:var(--dim)">${esc(a.alertNo)}</span>
        <span class="mono" style="font-size:11.5px">${esc(a.deviceId)}</span>
        <span style="margin-left:auto">${badge(a.status)}</span>
      </div>
      <div style="font-size:12.5px;margin-bottom:6px">${esc(a.message || "")}</div>
      <div style="display:flex;align-items:center;gap:10px;font-size:11px;color:var(--dim-2)">
        <span>${esc(a.ruleCode)}</span><span>${dt(a.triggeredAt)}</span>
        ${a.autoAction ? `<span class="badge b-info">${esc(a.autoAction)}</span>` : ""}
        <span class="acts">
          ${canHandle && a.status === "OPEN" ? `<button class="btn sm" data-ack="${a.id}">确认</button>` : ""}
          ${canHandle && a.status === "ACKED" ? `<button class="btn sm" data-close="${a.id}">归档</button>` : ""}
        </span>
      </div>
    </div>`).join("") : `<div class="empty"><span class="big">✓</span>没有告警</div>`;

  $$("[data-ack]").forEach(b => b.addEventListener("click", () => alertAct(b.dataset.ack, "ack")));
  $$("[data-close]").forEach(b => b.addEventListener("click", () => alertAct(b.dataset.close, "close")));

  const stats = await api("/api/alerts/stats");
  if (stats.code === 0) {
    const s = stats.data;
    $("#aOpen").innerHTML = `${s.open}<span class="u">条</span>`;
    $("#aAck").innerHTML = `${s.acked ?? 0}<span class="u">条</span>`;
    $("#aClose").innerHTML = `${s.closed ?? 0}<span class="u">条</span>`;
    $("#aRtl").innerHTML = `${s.rtl ?? 0}<span class="u">次</span>`;
  }
}

async function loadRules() {
  const box = $("#ruleList");
  if (!box) return;
  const res = await api("/api/alerts/rules");
  if (res.code !== 0) { box.innerHTML = `<div class="empty">${esc(res.msg)}</div>`; return; }
  const list = res.data || [];
  if (!list.length) { box.innerHTML = `<div class="empty">没有配置规则</div>`; return; }
  box.innerHTML = list.map(r => `
    <div class="li">
      <div class="l">
        <div class="t">${esc(r.ruleCode)} · ${esc(r.name)}</div>
        <div class="s">${esc(r.alertType)} · ${esc(r.level)} · 阈值 ${esc(r.threshold == null ? "-" : r.threshold)}${
          r.autoAction ? " · 自动 " + esc(r.autoAction) : ""}</div>
      </div>
      <label class="sw" title="${can.manage() ? "启停该规则" : "仅管理员可调整"}">
        <input type="checkbox" data-rule="${esc(r.ruleCode)}" ${r.enabled ? "checked" : ""}
               ${can.manage() ? "" : "disabled"}><i></i>
      </label>
    </div>`).join("");

  $$("[data-rule]").forEach(cb => cb.addEventListener("change", async () => {
    const r = await api(`/api/alerts/rules/${encodeURIComponent(cb.dataset.rule)}/toggle?enabled=${cb.checked}`,
      { method: "POST" });
    toast(r.code === 0 ? `规则 ${cb.dataset.rule} 已${cb.checked ? "启用" : "停用"}` : (r.msg || "更新失败"),
          r.code === 0 ? "ok" : "err");
    if (r.code !== 0) cb.checked = !cb.checked;
  }));
}

async function alertAct(id, act) {
  const res = await api(`/api/alerts/${id}/${act}`, {
    method: "POST",
    body: JSON.stringify({ comment: act === "ack" ? "调度已确认" : "处置完成，闭环归档" })
  });
  toast(res.code === 0 ? "操作成功" : (res.msg || "操作失败"), res.code === 0 ? "ok" : "err");
  loadAlerts();
}

/* =====================================================================
   审计中心
   ===================================================================== */
VIEWS.audit = async function () {
  $("#view").innerHTML = `
    <div class="kpis">
      <div class="kpi"><div class="k">审计总数</div><div class="v" id="auTotal">0</div></div>
      <div class="kpi"><div class="k">登录</div><div class="v" id="auLogin">0</div></div>
      <div class="kpi"><div class="k">指令</div><div class="v" id="auCmd">0</div></div>
      <div class="kpi"><div class="k">失败</div><div class="v" id="auFail">0</div></div>
    </div>
    <div class="card" style="margin-bottom:12px">
      <div class="form-row">
        <div class="field"><label>类别</label>
          <select id="auCat">
            <option value="">全部</option>
            <option value="LOGIN">登录</option>
            <option value="OPERATION">业务操作</option>
            <option value="COMMAND">指令</option>
            <option value="DECRYPT">解密授权</option>
            <option value="EXPORT">数据导出</option>
          </select>
        </div>
        <div class="field"><label>操作人</label><input id="auOp" placeholder="模糊匹配"></div>
        <button class="btn" id="auReload">查询</button>
        <button class="btn" id="auExport">导出 CSV</button>
        <button class="btn" id="chainBtn">校验飞行日志链</button>
      </div>
      <div id="chainMsg" style="margin-top:10px;font-size:12px;color:var(--dim)"></div>
    </div>
    <div class="tbl-wrap"><table class="tbl">
      <thead><tr><th>时间</th><th>类别</th><th>动作</th><th>操作人</th><th>对象</th><th>结果</th><th>耗时</th><th>详情</th></tr></thead>
      <tbody id="auBody"><tr><td colspan="8" class="empty">加载中…</td></tr></tbody>
    </table></div>`;

  $("#auReload").addEventListener("click", loadAudit);
  $("#auCat").addEventListener("change", loadAudit);
  $("#auExport").addEventListener("click", () => {
    const t = state.token;
    fetch("/api/audit/export", { headers: { Authorization: "Bearer " + t } })
      .then(r => r.blob())
      .then(b => {
        const a = document.createElement("a");
        a.href = URL.createObjectURL(b);
        a.download = "audit-log.csv";
        a.click();
        URL.revokeObjectURL(a.href);
        toast("已导出", "ok");
        loadAudit();
      }).catch(() => toast("导出失败", "err"));
  });
  $("#chainBtn").addEventListener("click", verifyChain);

  const sum = await api("/api/audit/summary");
  if (sum.code === 0) {
    const d = sum.data;
    $("#auTotal").textContent = d.total;
    $("#auLogin").textContent = d.byCategory.LOGIN || 0;
    $("#auCmd").textContent = d.byCategory.COMMAND || 0;
    $("#auFail").textContent = d.fail;
  }
  loadAudit();
};

async function loadAudit() {
  const cat = $("#auCat") ? $("#auCat").value : "";
  const op = $("#auOp") ? $("#auOp").value.trim() : "";
  const qs = new URLSearchParams({ page: "1", size: "50" });
  if (cat) qs.set("category", cat);
  if (op) qs.set("operator", op);
  const res = await api("/api/audit?" + qs);
  const body = $("#auBody");
  if (!body) return;
  if (res.code !== 0) { body.innerHTML = `<tr><td colspan="8" class="empty">${esc(res.msg)}</td></tr>`; return; }
  const rows = res.data.records || [];
  body.innerHTML = rows.length ? rows.map(r => `<tr>
    <td class="mono">${dt(r.createdAt)}</td>
    <td>${badge(r.category)}</td>
    <td>${esc(r.action)}</td>
    <td class="mono">${esc(r.operator || "-")}</td>
    <td class="mono">${esc(r.target || "-")}</td>
    <td>${badge(r.result)}</td>
    <td class="num">${r.costMs == null ? "-" : r.costMs + " ms"}</td>
    <td style="color:var(--dim)">${esc((r.detail || "").slice(0, 46))}</td>
  </tr>`).join("") : `<tr><td colspan="8" class="empty">没有审计记录</td></tr>`;
}

async function verifyChain() {
  const box = $("#chainMsg");
  box.textContent = "校验中…";
  const res = await api("/api/logs/verify");
  if (res.code !== 0) { box.textContent = res.msg; return; }
  const d = res.data;
  box.innerHTML = d.ok
    ? `<span class="badge b-ok">链完整</span> 共 ${d.total} 条，链头 ${esc((d.head || "").slice(0, 16))}…`
    : `<span class="badge b-err">链已损坏</span> ${esc(d.message)}`;
}

/* =====================================================================
   统计分析
   ===================================================================== */
VIEWS.stats = async function () {
  if (typeof echarts === "undefined") {
    $("#view").innerHTML = `<div class="card"><div class="empty">图表库加载失败（CDN 不可达），请检查网络后刷新</div></div>`;
    return;
  }
  $("#view").innerHTML = `
    <div class="kpis">
      <div class="kpi"><div class="k">设备总数</div><div class="v" id="sDev">0</div><div class="d">台账登记</div></div>
      <div class="kpi"><div class="k">已放行架次</div><div class="v" id="sSortie">0</div><div class="d">状态 RELEASED</div></div>
      <div class="kpi"><div class="k">累计飞行</div><div class="v" id="sMin">0<span class="u">分钟</span></div><div class="d">按计划时间窗累加</div></div>
      <div class="kpi"><div class="k">平均审批时长</div><div class="v" id="sAppr">0<span class="u">分钟</span></div><div class="d">提交到放行</div></div>
    </div>
    <div class="grid-2" style="margin-bottom:12px">
      <div class="card"><h3>告警类型分布</h3><div class="chart" id="c1"></div></div>
      <div class="card"><h3>近 7 天告警趋势</h3><div class="chart" id="c2"></div></div>
    </div>
    <div class="grid-2">
      <div class="card"><h3>空域热度（24 小时采样）</h3><div class="chart" id="c3"></div></div>
      <div class="card"><h3>设备状态分布</h3><div class="chart" id="c4"></div></div>
    </div>`;

  const res = await api("/api/stats/overview");
  if (res.code !== 0) { toast(res.msg || "统计加载失败", "err"); return; }
  const d = res.data;
  $("#sDev").textContent = d.devices.total;
  $("#sSortie").textContent = d.flights.sorties;
  $("#sMin").innerHTML = `${d.flights.totalMinutes}<span class="u">分钟</span>`;
  $("#sAppr").innerHTML = `${d.approval.avgMinutes}<span class="u">分钟</span>`;

  const dark = { textStyle: { color: "#8b95a5" }, grid: { left: 44, right: 18, top: 24, bottom: 28 } };
  const axis = {
    axisLine: { lineStyle: { color: "#232a34" } },
    axisLabel: { color: "#8b95a5", fontSize: 11 },
    splitLine: { lineStyle: { color: "#1b212a" } }
  };

  // 告警类型
  const byType = d.alerts.byType || {};
  const typeEntries = Object.entries(byType).sort((a, b) => a[1] - b[1]);
  const c1 = echarts.init($("#c1"));
  c1.setOption({
    textStyle: dark.textStyle,
    grid: { left: 92, right: 26, top: 14, bottom: 24 },
    tooltip: { trigger: "axis", axisPointer: { type: "shadow" } },
    xAxis: { type: "value", ...axis },
    yAxis: { type: "category", data: typeEntries.map(x => x[0]), ...axis },
    series: [{
      type: "bar", barWidth: 14, data: typeEntries.map(x => x[1]),
      itemStyle: { color: "#3b7bf6", borderRadius: [0, 3, 3, 0] },
      label: { show: true, position: "right", color: "#8b95a5", fontSize: 11 }
    }]
  });

  // 7 天趋势
  const daily = (d.dailyAlerts || []).slice().reverse();
  const c2 = echarts.init($("#c2"));
  c2.setOption({
    ...dark,
    tooltip: { trigger: "axis" },
    xAxis: { type: "category", data: daily.map(x => String(x.D || x.d || "").slice(5)), ...axis },
    yAxis: { type: "value", ...axis },
    series: [{
      type: "line", smooth: true, symbolSize: 6,
      data: daily.map(x => x.C ?? x.c ?? 0),
      itemStyle: { color: "#3b7bf6" },
      areaStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: "rgba(59,123,246,.35)" },
          { offset: 1, color: "rgba(59,123,246,0)" }])
      }
    }]
  });

  // 空域热度
  const heat = d.zoneHeat || {};
  const c3 = echarts.init($("#c3"));
  c3.setOption({
    ...dark,
    tooltip: {},
    xAxis: { type: "category", data: Object.keys(heat), ...axis },
    yAxis: { type: "value", ...axis },
    series: [{
      type: "bar", barWidth: 18, data: Object.values(heat),
      itemStyle: { color: "#3bb6c4", borderRadius: [3, 3, 0, 0] }
    }]
  });

  // 设备状态分布
  const dev = await api("/api/devices?page=1&size=300");
  const cnt = {};
  ((dev.data && dev.data.records) || []).forEach(x => { cnt[x.status || "-"] = (cnt[x.status || "-"] || 0) + 1; });
  const STATUS_COLOR = { IN_STORE: "#5f6a7a", READY: "#3b7bf6", FLYING: "#2ecc71",
                         LOCKED: "#e6a23c", DISABLED: "#e5484d" };
  const c4 = echarts.init($("#c4"));
  c4.setOption({
    ...dark,
    tooltip: { trigger: "item" },
    series: [{
      type: "pie", radius: ["42%", "70%"], center: ["50%", "52%"],
      itemStyle: { borderColor: "#111419", borderWidth: 2 },
      label: { color: "#8b95a5", fontSize: 11 },
      data: Object.entries(cnt).map(([k, v]) => ({
        name: k, value: v, itemStyle: { color: STATUS_COLOR[k] || "#8b95a5" }
      }))
    }]
  });

  state.charts = [c1, c2, c3, c4];
  window.addEventListener("resize", () => state.charts.forEach(c => c.resize()), { once: true });
};

/* =====================================================================
   设备管理
   ===================================================================== */
VIEWS.devices = async function () {
  const manage = can.manage();
  $("#view").innerHTML = `
    ${manage ? `
    <div class="card" style="margin-bottom:12px">
      <h3>新增设备</h3>
      <div class="form-grid">
        <div class="field"><label>设备识别码 *</label><input id="dvId" placeholder="UAV-0101"></div>
        <div class="field"><label>机型</label><input id="dvModel" placeholder="M30T"></div>
        <div class="field"><label>类别</label>
          <select id="dvCat"><option>小型</option><option>轻型</option><option>中型</option></select></div>
        <div class="field"><label>所有人</label><input id="dvOwner" placeholder="飞手1"></div>
        <div class="field"><label>身份证号</label><input id="dvCard" placeholder="18 位，入库前加密"></div>
        <div class="field"><label>手机号</label><input id="dvPhone" placeholder="11 位，入库前加密"></div>
        <div class="field act"><button class="btn primary" id="dvAdd">新增设备</button></div>
      </div>
      <div class="hint">入库同时建立 v1 密钥档案（一机一密）；身份证与手机号入库前加密存储，明文只在已登录会话内可见。</div>
    </div>` : ""}
    <div class="card" style="margin-bottom:12px">
      <div class="form-row">
        <div class="field"><label>搜索</label><input id="dvSearch" placeholder="设备号 / 机型 / 所有人"></div>
        <div class="field"><label>状态</label>
          <select id="dvStatus">
            <option value="">全部</option>
            <option>IN_STORE</option><option>READY</option>
            <option>FLYING</option><option>LOCKED</option><option>DISABLED</option>
          </select>
        </div>
        <button class="btn" id="dvReload">刷新</button>
        <span class="hint" style="margin-left:auto" id="dvCount"></span>
      </div>
    </div>
    <div class="tbl-wrap"><table class="tbl">
      <thead><tr>
        <th>设备号</th><th>机型</th><th>类别</th><th>所有人</th><th>手机号</th>
        <th>状态</th><th>登记时间</th><th style="width:200px">操作</th>
      </tr></thead>
      <tbody id="dvBody"><tr><td colspan="8" class="empty">加载中…</td></tr></tbody>
    </table></div>`;

  if (manage) $("#dvAdd").addEventListener("click", addDevice);
  $("#dvReload").addEventListener("click", loadDevices);
  $("#dvSearch").addEventListener("input", renderDevices);
  $("#dvStatus").addEventListener("change", renderDevices);
  loadDevices();
};

let devCache = [];

async function loadDevices() {
  const res = await api("/api/devices?page=1&size=300");
  const body = $("#dvBody");
  if (!body) return;
  if (res.code !== 0) { body.innerHTML = `<tr><td colspan="8" class="empty">${esc(res.msg)}</td></tr>`; return; }
  devCache = (res.data && res.data.records) || [];
  renderDevices();
}

function renderDevices() {
  const body = $("#dvBody");
  if (!body) return;
  const kw = ($("#dvSearch") ? $("#dvSearch").value : "").trim().toLowerCase();
  const st = $("#dvStatus") ? $("#dvStatus").value : "";
  let rows = devCache;
  if (st) rows = rows.filter(d => d.status === st);
  if (kw) rows = rows.filter(d =>
    [d.deviceId, d.model, d.ownerName].some(v => String(v || "").toLowerCase().includes(kw)));
  const cnt = $("#dvCount");
  if (cnt) cnt.textContent = `共 ${devCache.length} 台，筛出 ${rows.length} 台`;
  if (!rows.length) {
    body.innerHTML = `<tr><td colspan="8" class="empty">没有符合条件的设备</td></tr>`;
    return;
  }
  body.innerHTML = rows.map(d => {
    const acts = [
      `<button class="btn sm" data-keys="${esc(d.deviceId)}">密钥</button>`,
      `<button class="btn sm" data-track="${esc(d.deviceId)}">轨迹</button>`
    ];
    if (can.manage()) acts.push(`<button class="btn sm" data-rotate="${esc(d.deviceId)}">轮换</button>`);
    return `<tr>
      <td class="mono">${esc(d.deviceId)}</td>
      <td>${esc(d.model || "-")}</td>
      <td>${esc(d.category || "-")}</td>
      <td>${esc(d.ownerName || "-")}</td>
      <td class="mono">${esc(d.ownerPhone || "-")}</td>
      <td>${badge(d.status)}</td>
      <td class="mono">${dt(d.createdAt)}</td>
      <td>${acts.join(" ")}</td>
    </tr>`;
  }).join("");

  $$("[data-keys]").forEach(b => b.addEventListener("click", () => showKeys(b.dataset.keys)));
  $$("[data-track]").forEach(b => b.addEventListener("click", () => showTrack(b.dataset.track)));
  $$("[data-rotate]").forEach(b => b.addEventListener("click", () => rotateKey(b.dataset.rotate)));
}

async function addDevice() {
  const deviceId = $("#dvId").value.trim();
  if (!deviceId) { toast("设备识别码不能为空", "err"); return; }
  const body = {
    deviceId,
    model: $("#dvModel").value.trim() || null,
    category: $("#dvCat").value,
    ownerName: $("#dvOwner").value.trim() || null,
    ownerIdCard: $("#dvCard").value.trim() || null,
    ownerPhone: $("#dvPhone").value.trim() || null
  };
  const res = await api("/api/devices", { method: "POST", body: JSON.stringify(body) });
  if (res.code === 0) {
    toast(`已新增 ${deviceId}，v1 密钥已建立`, "ok");
    ["#dvId", "#dvModel", "#dvOwner", "#dvCard", "#dvPhone"].forEach(sel => {
      const el = $(sel); if (el) el.value = "";
    });
    loadDevices();
  } else {
    toast(res.msg || "新增失败", "err");
  }
}

async function rotateKey(deviceId) {
  const res = await api(`/api/devices/${encodeURIComponent(deviceId)}/rotate`, { method: "POST" });
  toast(res.code === 0 ? `${deviceId} 已轮换到 v${(res.data || {}).keyVersion || ""}`
                       : (res.msg || "轮换失败"), res.code === 0 ? "ok" : "err");
  if (res.code === 0 && $("#modalWrap")) showKeys(deviceId);
}

async function showKeys(deviceId) {
  const res = await api(`/api/devices/${encodeURIComponent(deviceId)}/keys`);
  if (res.code !== 0) { toast(res.msg || "查询失败", "err"); return; }
  const rows = res.data || [];
  const statusBadge = st => st === "ACTIVE" ? "b-ok" : st === "RETIRING" ? "b-warn" : "b-err";
  const body = rows.length ? `<div class="tbl-wrap"><table class="tbl">
      <thead><tr><th>版本</th><th>状态</th><th>备注</th><th>创建时间</th>
        ${can.keys() ? "<th style=\"width:150px\">操作</th>" : ""}</tr></thead>
      <tbody>${rows.map(k => `<tr>
        <td class="mono">v${esc(k.keyVersion)}</td>
        <td><span class="badge ${statusBadge(k.status)}">${esc(k.status)}</span></td>
        <td>${esc(k.remark || "-")}</td>
        <td class="mono">${dt(k.createdAt)}</td>
        ${can.keys() ? `<td>
          ${k.status !== "REVOKED" ? `<button class="btn sm danger" data-revoke="${k.keyVersion}">吊销</button>` : ""}
          ${k.status === "REVOKED" ? `<button class="btn sm" data-reenc="${k.keyVersion}">重加密</button>` : ""}
        </td>` : ""}
      </tr>`).join("")}</tbody>
    </table></div>`
    : `<div class="empty">该设备还没有密钥档案</div>`;

  modal(`密钥档案 · ${deviceId}`, body + `
    <div class="hint">ACTIVE 在用可加解密 · RETIRING 过渡期只解密 · REVOKED 已吊销，历史密文须重加密后才能回放。
    轮换后旧版本保留解密能力，设备继续用旧版本上报不会断链。</div>`, wrap => {
    $$("[data-revoke]", wrap).forEach(b => b.addEventListener("click", async () => {
      const v = b.dataset.revoke;
      const r = await api(`/api/keys/${encodeURIComponent(deviceId)}/revoke?version=${v}&reason=manual`,
        { method: "POST" });
      toast(r.code === 0 ? `v${v} 已吊销` : (r.msg || "吊销失败"), r.code === 0 ? "ok" : "err");
      if (r.code === 0) showKeys(deviceId);
    }));
    $$("[data-reenc]", wrap).forEach(b => b.addEventListener("click", async () => {
      const v = b.dataset.reenc;
      const r = await api(`/api/keys/${encodeURIComponent(deviceId)}/reencrypt?fromVersion=${v}`,
        { method: "POST" });
      toast(r.code === 0 ? `重加密任务已启动 ${(r.data || {}).taskNo || ""}`
                         : (r.msg || "启动失败"), r.code === 0 ? "ok" : "err");
    }));
  });
}

async function showTrack(deviceId) {
  modal(`历史轨迹 · ${deviceId}`, `
    <div class="form-row" style="margin-bottom:10px">
      <div class="field"><label>回溯时长</label>
        <select id="tkMin">
          <option value="30">30 分钟</option>
          <option value="120">2 小时</option>
          <option value="600" selected>10 小时</option>
        </select>
      </div>
      <button class="btn" id="tkLoad">重新加载</button>
    </div>
    <div id="tkBox" style="height:280px"></div>
    <div class="hint" id="tkInfo"></div>`, wrap => {
    $("#tkLoad", wrap).addEventListener("click", () => loadTrack(deviceId));
    loadTrack(deviceId);
  });
}

async function loadTrack(deviceId) {
  const box = $("#tkBox");
  if (!box) return;
  const minutes = Number($("#tkMin").value || 30);
  box.innerHTML = `<div class="empty">解密中…</div>`;
  const res = await api(`/api/telemetry/history?deviceId=${encodeURIComponent(deviceId)}&minutes=${minutes}&limit=2000`);
  if (!$("#tkBox")) return;
  if (res.code !== 0) { box.innerHTML = `<div class="empty">${esc(res.msg)}</div>`; return; }
  const pts = res.data || [];
  if (!pts.length) {
    box.innerHTML = `<div class="empty">这段时间没有遥测记录</div>`;
    $("#tkInfo").textContent = "设备离线或尚未上报。跑一下模拟器即可产生数据。";
    return;
  }
  box.innerHTML = "";
  const chart = echarts.init(box);
  state.modalChart = chart;
  const axis = { axisLine: { lineStyle: { color: "#232a34" } }, axisLabel: { color: "#8b95a5", fontSize: 10 },
                 splitLine: { lineStyle: { color: "#1b212a" } } };
  chart.setOption({
    textStyle: { fontFamily: "system-ui" },
    grid: { left: 46, right: 52, top: 32, bottom: 26 },
    tooltip: { trigger: "axis" },
    legend: { data: ["真高 m", "电量 %"], right: 12, top: 2, itemWidth: 14, itemHeight: 8,
              textStyle: { color: "#8b95a5", fontSize: 11 } },
    xAxis: { type: "category", data: pts.map(p => hm(p.ts)), ...axis },
    yAxis: [
      { type: "value", name: "m", ...axis, nameTextStyle: { color: "#5f6a7a" } },
      { type: "value", name: "%", min: 0, max: 100, ...axis, nameTextStyle: { color: "#5f6a7a" } }
    ],
    series: [
      { name: "真高 m", type: "line", smooth: true, symbol: "none", data: pts.map(p => p.alt),
        lineStyle: { width: 1.6, color: "#3b7bf6" }, areaStyle: { color: "rgba(59,123,246,.12)" } },
      { name: "电量 %", type: "line", smooth: true, symbol: "none", yAxisIndex: 1,
        data: pts.map(p => p.batt), lineStyle: { width: 1.4, color: "#2ecc71" } }
    ]
  });
  const first = pts[0], last = pts[pts.length - 1];
  $("#tkInfo").textContent =
    `共 ${pts.length} 个点，${hm(first.ts)} → ${hm(last.ts)}；最高 ${Math.max(...pts.map(p => Number(p.alt) || 0)).toFixed(1)} m`;
}

/* =====================================================================
   飞手管理
   ===================================================================== */
VIEWS.pilots = async function () {
  const manage = can.manage();
  $("#view").innerHTML = `
    <div class="kpis">
      <div class="kpi"><div class="k">在册飞手</div><div class="v" id="pTotal">0<span class="u">人</span></div></div>
      <div class="kpi"><div class="k">执照有效</div><div class="v" id="pOk">0<span class="u">人</span></div></div>
      <div class="kpi"><div class="k">90 天内到期</div><div class="v" id="pSoon">0<span class="u">人</span></div></div>
      <div class="kpi"><div class="k">已过期</div><div class="v" id="pExp">0<span class="u">人</span></div></div>
    </div>
    ${manage ? `
    <div class="card" style="margin-bottom:12px">
      <h3>新增飞手</h3>
      <div class="form-grid">
        <div class="field"><label>姓名 *</label><input id="plName" placeholder="张三"></div>
        <div class="field"><label>执照号 *</label><input id="plNo" placeholder="5101-2024-0001"></div>
        <div class="field"><label>执照等级</label>
          <select id="plLevel"><option>视距内</option><option>超视距</option><option>教员</option></select></div>
        <div class="field"><label>到期日</label><input id="plExp" type="date"></div>
        <div class="field"><label>可飞机型</label><input id="plModels" placeholder="M30T,M350"></div>
        <div class="field"><label>联系电话</label><input id="plPhone" placeholder="11 位"></div>
        <div class="field act"><button class="btn primary" id="plAdd">新增飞手</button></div>
      </div>
      <div class="hint">执照到期前 90 天会在本页与统计里标红，飞行计划提交时也会核对飞手是否在册。</div>
    </div>` : ""}
    <div class="tbl-wrap"><table class="tbl">
      <thead><tr>
        <th>姓名</th><th>执照号</th><th>等级</th><th>到期日</th><th>剩余</th>
        <th>可飞机型</th><th>电话</th><th>状态</th>
      </tr></thead>
      <tbody id="plBody"><tr><td colspan="8" class="empty">加载中…</td></tr></tbody>
    </table></div>`;

  if (manage) $("#plAdd").addEventListener("click", addPilot);
  loadPilots();
};

async function loadPilots() {
  const body = $("#plBody");
  if (!body) return;
  const res = await api("/api/pilots");
  if (res.code !== 0) { body.innerHTML = `<tr><td colspan="8" class="empty">${esc(res.msg)}</td></tr>`; return; }
  const list = res.data || [];
  if (!list.length) {
    body.innerHTML = `<tr><td colspan="8" class="empty">还没有飞手档案</td></tr>`;
    ["pTotal", "pOk", "pSoon", "pExp"].forEach(id => { const el = $("#" + id); if (el) el.innerHTML = `0<span class="u">人</span>`; });
    return;
  }
  const today = new Date(); today.setHours(0, 0, 0, 0);
  const rows = list.map(p => {
    let days = null;
    if (p.expireDate) {
      const d = new Date(p.expireDate + "T00:00:00");
      days = Math.round((d - today) / 86400000);
    }
    const left = days == null ? `<span class="mono">—</span>`
      : days < 0 ? `<span style="color:var(--err)">已过期 ${-days} 天</span>`
      : days <= 90 ? `<span style="color:var(--warn)">${days} 天</span>`
      : `<span class="mono">${days} 天</span>`;
    return `<tr>
      <td>${esc(p.name)}</td>
      <td class="mono">${esc(p.licenseNo || "-")}</td>
      <td>${esc(p.licenseLevel || "-")}</td>
      <td class="mono">${esc(p.expireDate || "-")}</td>
      <td>${left}</td>
      <td>${esc(p.allowedModels || "-")}</td>
      <td class="mono">${esc(p.phone || "-")}</td>
      <td>${badge(p.status === "ACTIVE" ? "READY" : "DISABLED")}</td>
    </tr>`;
  }).join("");
  body.innerHTML = rows;

  const expired = list.filter(p => p.expireDate && new Date(p.expireDate + "T00:00:00") < today).length;
  const soon = list.filter(p => {
    if (!p.expireDate) return false;
    const d = new Date(p.expireDate + "T00:00:00");
    const diff = (d - today) / 86400000;
    return diff >= 0 && diff <= 90;
  }).length;
  const set = (id, v) => { const el = $("#" + id); if (el) el.innerHTML = `${v}<span class="u">人</span>`; };
  set("pTotal", list.length);
  set("pOk", list.length - expired);
  set("pSoon", soon);
  set("pExp", expired);
}

async function addPilot() {
  const name = $("#plName").value.trim();
  const licenseNo = $("#plNo").value.trim();
  if (!name) { toast("飞手姓名不能为空", "err"); return; }
  if (!licenseNo) { toast("执照号不能为空", "err"); return; }
  const body = {
    name,
    licenseNo,
    licenseLevel: $("#plLevel").value,
    expireDate: $("#plExp").value || null,
    allowedModels: $("#plModels").value.trim() || null,
    phone: $("#plPhone").value.trim() || null
  };
  const res = await api("/api/pilots", { method: "POST", body: JSON.stringify(body) });
  if (res.code === 0) {
    toast(`已新增飞手 ${name}`, "ok");
    ["#plName", "#plNo", "#plExp", "#plModels", "#plPhone"].forEach(sel => {
      const el = $(sel); if (el) el.value = "";
    });
    loadPilots();
  } else {
    toast(res.msg || "新增失败", "err");
  }
}

/* ---------- 启动 ---------- */
if (state.token) boot(); else $("#login").hidden = false;
