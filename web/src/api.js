import { session, clearSession } from "./session";
import { stopTelemetry } from "./telemetry";

/* 统一出口：带 JWT、解析 {code,msg,data}，401 时把会话清掉退回登录页。 */
export async function api(path, opts = {}) {
  const headers = Object.assign({}, opts.headers || {});
  if (session.token) headers["Authorization"] = "Bearer " + session.token;
  if (opts.body && !headers["Content-Type"]) headers["Content-Type"] = "application/json";
  const res = await fetch(path, Object.assign({}, opts, { headers }));
  if (res.status === 401) logout();
  const text = await res.text();
  let data;
  try { data = text ? JSON.parse(text) : {}; } catch { data = { code: -1, msg: text }; }
  if (!res.ok && data.code === undefined) data = { code: res.status, msg: "HTTP " + res.status };
  return data;
}

export function logout() {
  stopTelemetry();
  clearSession();
}

/* 文件下载（审计导出）：走 fetch 才能带 Authorization 头。 */
export async function download(path, filename) {
  const res = await fetch(path, { headers: { Authorization: "Bearer " + session.token } });
  if (!res.ok) throw new Error("HTTP " + res.status);
  const blob = await res.blob();
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = filename;
  a.click();
  URL.revokeObjectURL(a.href);
}
