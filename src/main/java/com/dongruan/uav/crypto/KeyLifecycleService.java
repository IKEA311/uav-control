package com.dongruan.uav.crypto;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.device.KeyRegistry;
import com.dongruan.uav.device.KeyRegistryMapper;
import com.dongruan.uav.telemetry.PacketCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 密钥生命周期：轮换、吊销、历史数据重加密。
 *
 * <p>状态语义：
 * <ul>
 *   <li>ACTIVE —— 当前在用，负责新数据加密，也能解密。</li>
 *   <li>RETIRING —— 过渡期，只解密不再加密。轮换后旧版本进这个状态。</li>
 *   <li>REVOKED —— 已吊销，拒绝任何接入与解密，必须先把历史数据重加密走。</li>
 * </ul>
 *
 * <p>吊销当前在用版本是禁止的，必须先轮换。否则设备立刻失去通信能力，
 * 而且历史数据还没迁完，等于自断后路。
 */
@Service
public class KeyLifecycleService {

    private static final Logger log = LoggerFactory.getLogger(KeyLifecycleService.class);

    public static final String ACTIVE = "ACTIVE";
    public static final String RETIRING = "RETIRING";
    public static final String REVOKED = "REVOKED";

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final int BATCH = 200;

    private final KeyRegistryMapper keyMapper;
    private final KeyTaskMapper taskMapper;
    private final KeyService keys;
    private final JdbcTemplate jdbc;
    private final SecureRandom random = new SecureRandom();

    public KeyLifecycleService(KeyRegistryMapper keyMapper, KeyTaskMapper taskMapper,
                               KeyService keys, JdbcTemplate jdbc) {
        this.keyMapper = keyMapper;
        this.taskMapper = taskMapper;
        this.keys = keys;
        this.jdbc = jdbc;
    }

    // ---------------- 查询 ----------------

    public List<KeyRegistry> versions(String deviceId) {
        return keyMapper.selectList(new LambdaQueryWrapper<KeyRegistry>()
                .eq(KeyRegistry::getDeviceId, deviceId)
                .orderByDesc(KeyRegistry::getKeyVersion));
    }

    public int activeVersion(String deviceId) {
        KeyRegistry k = keyMapper.selectOne(new LambdaQueryWrapper<KeyRegistry>()
                .eq(KeyRegistry::getDeviceId, deviceId)
                .eq(KeyRegistry::getStatus, ACTIVE)
                .orderByDesc(KeyRegistry::getKeyVersion)
                .last("limit 1"));
        return k == null || k.getKeyVersion() == null ? 1 : k.getKeyVersion();
    }

    /**
     * 该版本是否还能用于接入与解密。
     * 未登记的版本一律拒绝：一机一密意味着每个版本都必须有档案，
     * 否则设备随便报一个版本号就能绕过吊销。
     */
    public boolean usable(String deviceId, int version) {
        KeyRegistry k = find(deviceId, version);
        if (k == null) {
            return false;
        }
        return ACTIVE.equals(k.getStatus()) || RETIRING.equals(k.getStatus());
    }

    /**
     * 不可用原因，用于给设备侧一个能看懂的错误。
     */
    public String rejectReason(String deviceId, int version) {
        KeyRegistry k = find(deviceId, version);
        if (k == null) {
            return "密钥版本 v" + version + " 未登记，拒绝接入";
        }
        return "密钥版本 v" + version + " 已吊销，拒绝接入";
    }

    public List<Integer> revokedVersions(String deviceId) {
        List<Integer> out = new ArrayList<>();
        for (KeyRegistry k : versions(deviceId)) {
            if (REVOKED.equals(k.getStatus())) {
                out.add(k.getKeyVersion());
            }
        }
        return out;
    }

    public long rowsOf(String deviceId, int version) {
        Long n = jdbc.queryForObject(
                "select count(*) from telemetry_log where device_id = ? and key_version = ?",
                Long.class, deviceId, version);
        return n == null ? 0 : n;
    }

    // ---------------- 轮换 ----------------

    public KeyRegistry rotate(String deviceId) {
        int current = activeVersion(deviceId);
        List<KeyRegistry> actives = keyMapper.selectList(new LambdaQueryWrapper<KeyRegistry>()
                .eq(KeyRegistry::getDeviceId, deviceId)
                .eq(KeyRegistry::getStatus, ACTIVE));
        for (KeyRegistry k : actives) {
            k.setStatus(RETIRING);
            keyMapper.updateById(k);
        }
        KeyRegistry next = new KeyRegistry();
        next.setDeviceId(deviceId);
        next.setKeyVersion(current + 1);
        next.setStatus(ACTIVE);
        next.setRemark("轮换自 v" + current);
        next.setCreatedAt(LocalDateTime.now());
        keyMapper.insert(next);
        log.info("key rotated {} v{} -> v{}", deviceId, current, current + 1);
        return next;
    }

    // ---------------- 吊销 ----------------

    public KeyRegistry revoke(String deviceId, int version, String reason, String operator) {
        KeyRegistry k = find(deviceId, version);
        if (k == null) {
            throw new BizException(4004, "密钥版本不存在：" + deviceId + " v" + version);
        }
        if (REVOKED.equals(k.getStatus())) {
            return k;
        }
        if (version == activeVersion(deviceId)) {
            throw new BizException(4005,
                    "v" + version + " 是当前在用版本，不能直接吊销。请先轮换到新版本，再吊销旧版本");
        }
        k.setStatus(REVOKED);
        k.setRemark("吊销：" + (reason == null ? "-" : reason) + "（操作人 " + operator + "）");
        keyMapper.updateById(k);
        log.warn("key revoked {} v{} by {}", deviceId, version, operator);
        return k;
    }

    // ---------------- 重加密 ----------------

    /**
     * 把指定旧版本的历史遥测重加密到当前 ACTIVE 版本。后台分批跑，进度记在 key_task。
     */
    public KeyTask reencrypt(String deviceId, int fromVersion) {
        int to = activeVersion(deviceId);
        if (fromVersion == to) {
            throw new BizException(4005, "源版本与当前在用版本相同，无需重加密");
        }
        KeyRegistry src = find(deviceId, fromVersion);
        if (src == null) {
            throw new BizException(4004, "密钥版本不存在：" + deviceId + " v" + fromVersion);
        }
        if (ACTIVE.equals(src.getStatus())) {
            throw new BizException(4005, "源版本仍在用，不能重加密");
        }
        Long running = taskMapper.selectCount(new LambdaQueryWrapper<KeyTask>()
                .eq(KeyTask::getDeviceId, deviceId)
                .eq(KeyTask::getStatus, KeyTask.RUNNING));
        if (running != null && running > 0) {
            throw new BizException(4006, "该设备已有重加密任务在跑，等它跑完再来");
        }

        KeyTask task = new KeyTask();
        task.setTaskNo("KT" + LocalDateTime.now().format(NO_FMT) + "-" + deviceId);
        task.setDeviceId(deviceId);
        task.setFromVersion(fromVersion);
        task.setToVersion(to);
        task.setTotal(rowsOf(deviceId, fromVersion));
        task.setDone(0L);
        task.setStatus(KeyTask.RUNNING);
        task.setMessage("开始迁移 v" + fromVersion + " -> v" + to);
        task.setStartedAt(LocalDateTime.now());
        taskMapper.insert(task);

        Long taskId = task.getId();
        CompletableFuture.runAsync(() -> run(taskId));
        return task;
    }

    public List<KeyTask> tasks(String deviceId) {
        return taskMapper.selectList(new LambdaQueryWrapper<KeyTask>()
                .eq(KeyTask::getDeviceId, deviceId)
                .orderByDesc(KeyTask::getId)
                .last("limit 20"));
    }

    public KeyTask task(String taskNo) {
        return taskMapper.selectOne(new LambdaQueryWrapper<KeyTask>()
                .eq(KeyTask::getTaskNo, taskNo).last("limit 1"));
    }

    /**
     * 分批迁移。每批取 200 条，解密 → 用新密钥重新加密（新 Nonce，AAD 不变）→ 原地更新。
     * seq 与 ts 保持不变，所以 AAD 不变，设备侧与回放侧都无感。
     */
    private void run(Long taskId) {
        KeyTask task = taskMapper.selectById(taskId);
        if (task == null) {
            return;
        }
        String deviceId = task.getDeviceId();
        int from = task.getFromVersion();
        int to = task.getToVersion();
        long done = 0;
        try {
            byte[] oldKey = keys.sessionKey(deviceId, from);
            byte[] newKey = keys.sessionKey(deviceId, to);
            while (true) {
                List<Object[]> rows = jdbc.query(
                        "select seq, ts, raw_cipher from telemetry_log "
                                + "where device_id = ? and key_version = ? order by ts limit " + BATCH,
                        (rs, i) -> new Object[]{rs.getLong("seq"), rs.getLong("ts"), rs.getString("raw_cipher")},
                        deviceId, from);
                if (rows.isEmpty()) {
                    break;
                }
                int ok = 0;
                for (Object[] row : rows) {
                    long seq = (Long) row[0];
                    long ts = (Long) row[1];
                    String b64 = (String) row[2];
                    PacketCodec.Parsed p = PacketCodec.decode(Base64.getDecoder().decode(b64));
                    byte[] aad = PacketCodec.aad(deviceId, seq, ts);
                    byte[] plain = AesGcm.decrypt(oldKey, p.nonce(), aad, p.cipherText());

                    byte[] nonce = new byte[12];
                    random.nextBytes(nonce);
                    byte[] ct = AesGcm.encrypt(newKey, nonce, aad, plain);
                    String newB64 = Base64.getEncoder().encodeToString(PacketCodec.encode(seq, ts, nonce, ct));

                    jdbc.update("update telemetry_log set key_version = ?, raw_cipher = ? "
                                    + "where device_id = ? and ts = ?",
                            to, newB64, deviceId, ts);
                    ok++;
                }
                done += ok;
                task.setDone(done);
                taskMapper.updateById(task);
                if (ok == 0) {
                    throw new IllegalStateException("本批全部解密失败，旧密钥可能已不可用");
                }
                if (rows.size() < BATCH) {
                    break;
                }
            }
            task.setStatus(KeyTask.DONE);
            task.setDone(done);
            task.setMessage("迁移完成，共 " + done + " 条");
        } catch (Exception e) {
            task.setStatus(KeyTask.FAILED);
            task.setDone(done);
            task.setMessage("迁移失败：" + e.getMessage());
            log.error("reencrypt failed {} v{}->v{}: {}", deviceId, from, to, e.getMessage());
        } finally {
            task.setFinishedAt(LocalDateTime.now());
            taskMapper.updateById(task);
        }
    }

    private KeyRegistry find(String deviceId, int version) {
        return keyMapper.selectOne(new LambdaQueryWrapper<KeyRegistry>()
                .eq(KeyRegistry::getDeviceId, deviceId)
                .eq(KeyRegistry::getKeyVersion, version)
                .last("limit 1"));
    }

    /**
     * 吊销与重加密都会改变设备可用性，给调用方一个可读的现状快照。
     */
    public Map<String, Object> status(String deviceId) {
        Map<String, Object> m = new LinkedHashMap<>();
        List<KeyRegistry> list = versions(deviceId);
        m.put("deviceId", deviceId);
        m.put("activeVersion", activeVersion(deviceId));
        m.put("versions", list);
        List<Map<String, Object>> detail = new ArrayList<>();
        for (KeyRegistry k : list) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("version", k.getKeyVersion());
            d.put("status", k.getStatus());
            d.put("rows", rowsOf(deviceId, k.getKeyVersion()));
            detail.add(d);
        }
        m.put("cipherRows", detail);
        m.put("tasks", tasks(deviceId));
        return m;
    }
}
