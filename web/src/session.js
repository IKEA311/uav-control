import { reactive, computed } from "vue";

/* 登录态。刷新页面靠 localStorage 续上，退出时整体清空。 */
export const session = reactive({
  token: localStorage.getItem("uav_token") || "",
  user: localStorage.getItem("uav_user") || "",
  role: localStorage.getItem("uav_role") || "",
  realName: localStorage.getItem("uav_name") || ""
});

export const loggedIn = computed(() => !!session.token);

export const ROLE_NAME = {
  ADMIN: "系统管理员",
  DISPATCHER: "调度员",
  PILOT: "飞手",
  DEVICE_ADMIN: "设备管理员",
  AUDITOR: "审计员"
};

/* 能力开关。前端只决定「按钮显不显示」，真正的准入在后端 SecurityConfig，
   两边对不上时以接口返回的 403 为准——前端放宽不会越权，收紧只是少个入口。 */
export const can = {
  manage: () => session.role === "ADMIN" || session.role === "DEVICE_ADMIN",
  approve: () => session.role === "ADMIN" || session.role === "DISPATCHER",
  audit: () => session.role === "ADMIN" || session.role === "AUDITOR",
  keys: () => session.role === "ADMIN",
  issue: () => ["ADMIN", "DISPATCHER", "PILOT"].includes(session.role)
};

export function saveSession(data, username) {
  session.token = data.token;
  session.role = data.role;
  session.user = username;
  session.realName = data.realName || username;
  localStorage.setItem("uav_token", session.token);
  localStorage.setItem("uav_user", session.user);
  localStorage.setItem("uav_role", session.role);
  localStorage.setItem("uav_name", session.realName);
}

export function clearSession() {
  session.token = "";
  session.role = "";
  session.user = "";
  session.realName = "";
  ["uav_token", "uav_user", "uav_role", "uav_name"].forEach(k => localStorage.removeItem(k));
}
