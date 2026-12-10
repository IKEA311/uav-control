import { createRouter, createWebHashHistory } from "vue-router";
import { can } from "./session";

/* 视图 → 所需能力。没列出的视图登录即可访问。 */
const NEED = { audit: "audit" };

const routes = [
  { path: "/", redirect: "/dashboard" },
  { path: "/dashboard", name: "dashboard", component: () => import("./views/DashboardView.vue"), meta: { title: "监控大屏" } },
  { path: "/plans", name: "plans", component: () => import("./views/PlansView.vue"), meta: { title: "飞行计划" } },
  { path: "/commands", name: "commands", component: () => import("./views/CommandsView.vue"), meta: { title: "指令中心" } },
  { path: "/alerts", name: "alerts", component: () => import("./views/AlertsView.vue"), meta: { title: "告警中心" } },
  { path: "/devices", name: "devices", component: () => import("./views/DevicesView.vue"), meta: { title: "设备管理" } },
  { path: "/pilots", name: "pilots", component: () => import("./views/PilotsView.vue"), meta: { title: "飞手管理" } },
  { path: "/audit", name: "audit", component: () => import("./views/AuditView.vue"), meta: { title: "审计中心" } },
  { path: "/stats", name: "stats", component: () => import("./views/StatsView.vue"), meta: { title: "统计分析" } },
  { path: "/:pathMatch(.*)*", redirect: "/dashboard" }
];

export const router = createRouter({ history: createWebHashHistory(), routes });

/* 直接改 hash 也要挡住，守卫放在路由里，不只放在导航栏上。 */
router.beforeEach(to => {
  const need = NEED[to.name];
  if (need && !can[need]()) return { name: "dashboard" };
  return true;
});
