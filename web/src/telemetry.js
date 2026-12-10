import { reactive } from "vue";
import { session } from "./session";

/* 实时遥测仓库：一条 WebSocket 供全局复用，视图只订阅「200 毫秒时间片」的结果。
   与开题报告「后端按 200 毫秒时间片聚合、前端标记节流更新」一致：
   100 台 1Hz 上报时，逐条渲染会被压成每秒 5 次。 */
export const tele = reactive({
  devices: new Map(),   // deviceId → 最近一条报文
  pending: new Map(),   // 本时间片内待渲染的报文
  msg: 0,
  rate: 0,              // 最近 5 秒折算的每秒报文数
  connected: false
});

let ws = null;
let flushTimer = null;
let retryTimer = null;
const window5s = [];
const listeners = new Set();

/* 订阅时间片刷新，返回取消函数。 */
export function onTelemetryFlush(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}

export function startTelemetry() {
  if (ws || !session.token) return;
  connect();
  if (!flushTimer) flushTimer = setInterval(flush, 200);
}

export function stopTelemetry() {
  if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
  if (flushTimer) { clearInterval(flushTimer); flushTimer = null; }
  if (ws) {
    ws.onclose = null;
    try { ws.close(); } catch { /* 已经断了 */ }
    ws = null;
  }
  tele.connected = false;
  tele.pending.clear();
}

function connect() {
  const proto = location.protocol === "https:" ? "wss" : "ws";
  try {
    ws = new WebSocket(proto + "://" + location.host + "/ws/telemetry");
  } catch {
    ws = null;
    return;
  }
  ws.onopen = () => { tele.connected = true; };
  ws.onclose = () => {
    tele.connected = false;
    ws = null;
    retryTimer = setTimeout(() => { if (session.token) startTelemetry(); }, 3000);
  };
  ws.onmessage = ev => {
    let m;
    try { m = JSON.parse(ev.data); } catch { return; }
    // 后端按 200ms 时间片聚合后按空域分组推送，一帧里可能有多台设备
    const items = m.type === "telemetry" ? (m.groups || []).flatMap(g => g.items || []) : [m];
    const now = Date.now();
    for (const it of items) {
      if (!it || !it.deviceId) continue;
      tele.devices.set(it.deviceId, it);
      tele.pending.set(it.deviceId, it);
      tele.msg++;
      window5s.push(now);
    }
  };
}

function flush() {
  if (tele.pending.size) {
    const batch = tele.pending;
    listeners.forEach(fn => fn(batch));
    tele.pending = new Map();
  }
  const now = Date.now();
  while (window5s.length && now - window5s[0] > 5000) window5s.shift();
  tele.rate = Math.round(window5s.length / 5);
}
