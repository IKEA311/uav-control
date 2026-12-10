<script setup>
import { ref, onMounted } from "vue";
import { api } from "../api";
import { can } from "../session";
import { toast } from "../ui";
import { dt } from "../format";

const props = defineProps({ deviceId: { type: String, required: true } });
const rows = ref([]);
const err = ref("");
const canKeys = can.keys();

const statusBadge = st => st === "ACTIVE" ? "b-ok" : st === "RETIRING" ? "b-warn" : "b-err";

async function load() {
  const res = await api(`/api/devices/${encodeURIComponent(props.deviceId)}/keys`);
  if (res.code !== 0) { err.value = res.msg || "查询失败"; rows.value = []; return; }
  err.value = "";
  rows.value = res.data || [];
}

async function revoke(version) {
  const r = await api(`/api/keys/${encodeURIComponent(props.deviceId)}/revoke?version=${version}&reason=manual`,
    { method: "POST" });
  toast(r.code === 0 ? `v${version} 已吊销` : (r.msg || "吊销失败"), r.code === 0 ? "ok" : "err");
  if (r.code === 0) load();
}

async function reencrypt(version) {
  const r = await api(`/api/keys/${encodeURIComponent(props.deviceId)}/reencrypt?fromVersion=${version}`,
    { method: "POST" });
  toast(r.code === 0 ? `重加密任务已启动 ${(r.data || {}).taskNo || ""}` : (r.msg || "启动失败"),
    r.code === 0 ? "ok" : "err");
}

onMounted(load);
</script>

<template>
  <div v-if="err" class="empty">{{ err }}</div>
  <div v-else-if="!rows.length" class="empty">该设备还没有密钥档案</div>
  <div v-else class="tbl-wrap">
    <table class="tbl">
      <thead>
        <tr>
          <th>版本</th><th>状态</th><th>备注</th><th>创建时间</th>
          <th v-if="canKeys" style="width:150px">操作</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="k in rows" :key="k.keyVersion">
          <td class="mono">v{{ k.keyVersion }}</td>
          <td><span class="badge" :class="statusBadge(k.status)">{{ k.status }}</span></td>
          <td>{{ k.remark || "-" }}</td>
          <td class="mono">{{ dt(k.createdAt) }}</td>
          <td v-if="canKeys">
            <button v-if="k.status !== 'REVOKED'" class="btn sm danger" @click="revoke(k.keyVersion)">吊销</button>
            <button v-else class="btn sm" @click="reencrypt(k.keyVersion)">重加密</button>
          </td>
        </tr>
      </tbody>
    </table>
  </div>
  <div class="hint">ACTIVE 在用可加解密 · RETIRING 过渡期只解密 · REVOKED 已吊销，历史密文须重加密后才能回放。
    轮换后旧版本保留解密能力，设备继续用旧版本上报不会断链。</div>
</template>
