const BADGE = {
  DRAFT: "b-mute", SUBMITTED: "b-info", DEPT_APPROVED: "b-info",
  RELEASED: "b-ok", REJECTED: "b-err",
  SENT: "b-warn", ACKED: "b-ok", FAILED: "b-err", TIMEOUT: "b-err",
  OPEN: "b-err", CLOSED: "b-mute",
  IN_STORE: "b-mute", READY: "b-info", FLYING: "b-ok", LOCKED: "b-warn", DISABLED: "b-err",
  SUCCESS: "b-ok", FAIL: "b-err",
  CRITICAL: "b-err", MAJOR: "b-warn", MINOR: "b-info", INFO: "b-mute"
};

export const badgeClass = v => BADGE[v] || "b-mute";

const p2 = n => String(n).padStart(2, "0");

/* 后端时间戳 → "MM-dd HH:mm:ss" */
export function dt(v) {
  if (!v) return "-";
  const d = new Date(v);
  if (isNaN(d)) return String(v);
  return `${p2(d.getMonth() + 1)}-${p2(d.getDate())} ${p2(d.getHours())}:${p2(d.getMinutes())}:${p2(d.getSeconds())}`;
}

export function hm(v) {
  const d = new Date(v);
  if (isNaN(d)) return "-";
  return `${p2(d.getHours())}:${p2(d.getMinutes())}:${p2(d.getSeconds())}`;
}

/* 毫秒 → datetime-local 需要的 yyyy-MM-ddTHH:mm */
export function toLocalInput(ms) {
  const d = new Date(ms);
  return `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}T${p2(d.getHours())}:${p2(d.getMinutes())}`;
}

export function clockText(d = new Date()) {
  return `${p2(d.getHours())}:${p2(d.getMinutes())}:${p2(d.getSeconds())}`;
}
