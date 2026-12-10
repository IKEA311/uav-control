package com.dongruan.uav.command;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.audit.AuditLog;
import com.dongruan.uav.audit.AuditService;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.crypto.AesGcm;
import com.dongruan.uav.crypto.KeyService;
import com.dongruan.uav.device.KeyRegistry;
import com.dongruan.uav.device.KeyRegistryMapper;
import com.dongruan.uav.device.UavDevice;
import com.dongruan.uav.device.UavDeviceMapper;
import com.dongruan.uav.flightlog.FlightLogService;
import com.dongruan.uav.metrics.MetricsService;
import com.dongruan.uav.telemetry.PacketCodec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.dongruan.uav.mqtt.MqttGateway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 指令下发与遥控。
 *
 * <p>四件事在服务端做死：状态机校验（非法转换直接拒）、幂等（同一 idemKey 只下发一次）、
 * 超时重传（到点没回执就重发，超次数判 TIMEOUT）、全链路审计。
 * 指令明文不落库，只有 AES-256-GCM 密文，AAD 绑定设备身份与序号。
 */
@Service
public class CommandService {

    private static final Logger log = LoggerFactory.getLogger(CommandService.class);

    /** 超过这个时间没回执就重传。 */
    private static final long ACK_TIMEOUT_MS = 15_000L;
    /** 最多重传次数，超过判超时。 */
    private static final int MAX_RETRY = 3;

    private final FlightCommandMapper cmdMapper;
    private final CommandAuditMapper auditMapper;
    private final UavDeviceMapper deviceMapper;
    private final KeyRegistryMapper keyMapper;
    private final KeyService keys;
    private final JdbcTemplate jdbc;
    private final FlightLogService flightLog;
    private final AuditService audit;
    private final MetricsService metrics;
    private final ObjectProvider<MqttGateway> mqtt;
    private final ObjectMapper json = new ObjectMapper();
    private final SecureRandom random = new SecureRandom();

    public CommandService(FlightCommandMapper cmdMapper, CommandAuditMapper auditMapper,
                          UavDeviceMapper deviceMapper, KeyRegistryMapper keyMapper,
                          KeyService keys, JdbcTemplate jdbc, FlightLogService flightLog,
                          AuditService audit, MetricsService metrics,
                          ObjectProvider<MqttGateway> mqtt) {
        this.cmdMapper = cmdMapper;
        this.auditMapper = auditMapper;
        this.deviceMapper = deviceMapper;
        this.keyMapper = keyMapper;
        this.keys = keys;
        this.jdbc = jdbc;
        this.flightLog = flightLog;
        this.audit = audit;
        this.metrics = metrics;
        this.mqtt = mqtt;
    }

    public record IssueReq(String deviceId, String commandType,
                           Map<String, Object> payload, String idemKey) {
    }

    /**
     * 下发指令。审计写在这一层，人工下发与告警自动返航都会留痕。
     */
    public FlightCommand issue(IssueReq req, String operator) {
        long t0 = System.currentTimeMillis();
        try {
            FlightCommand c = doIssue(req, operator);
            audit.record(AuditLog.COMMAND, "下发指令", operator,
                    req.deviceId() + " " + c.getCommandType(),
                    "指令号 " + c.getCommandNo() + "，状态 " + c.getStatus(),
                    null, AuditLog.SUCCESS, System.currentTimeMillis() - t0);
            return c;
        } catch (RuntimeException e) {
            audit.record(AuditLog.COMMAND, "下发指令", operator,
                    req.deviceId() + " " + req.commandType(),
                    "被拒绝：" + e.getMessage(), null, AuditLog.FAIL,
                    System.currentTimeMillis() - t0);
            throw e;
        }
    }

    private FlightCommand doIssue(IssueReq req, String operator) {
        if (req.deviceId() == null || req.deviceId().isBlank()) {
            throw new BizException("设备不能为空");
        }
        CommandType type = CommandType.parse(req.commandType());

        // 幂等：同一个 idemKey 重复提交，原样返回上一次的结果，不再下发第二条
        if (req.idemKey() != null && !req.idemKey().isBlank()) {
            FlightCommand exist = cmdMapper.selectOne(new LambdaQueryWrapper<FlightCommand>()
                    .eq(FlightCommand::getIdemKey, req.idemKey()).last("limit 1"));
            if (exist != null) {
                return exist;
            }
        }

        UavDevice dev = deviceMapper.selectOne(new LambdaQueryWrapper<UavDevice>()
                .eq(UavDevice::getDeviceId, req.deviceId()).last("limit 1"));
        if (dev == null) {
            throw new BizException(4001, "设备未登记：" + req.deviceId());
        }

        String status = dev.getStatus();
        String reject = type.rejectReason(status);
        if (reject != null) {
            audit(null, req.deviceId(), "REJECT", operator, type.label() + " 被拒绝：" + reject);
            throw new BizException(4002, reject);
        }

        int keyVersion = activeKeyVersion(req.deviceId());
        long seq = System.currentTimeMillis();
        long ts = seq;
        long encStart = System.nanoTime();
        String cipher = encrypt(req.deviceId(), keyVersion, seq, ts, req.payload());
        metrics.recordEncrypt(System.nanoTime() - encStart);

        FlightCommand c = new FlightCommand();
        c.setCommandNo(nextCommandNo());
        c.setDeviceId(req.deviceId());
        c.setCommandType(type.name());
        c.setSeq(seq);
        c.setTs(ts);
        c.setKeyVersion(keyVersion);
        c.setCipher(cipher);
        c.setStatus(FlightCommand.SENT);
        c.setIssuedBy(operator);
        c.setIssuedAt(LocalDateTime.now());
        c.setSentAt(LocalDateTime.now());
        c.setRetryCount(0);
        c.setIdemKey(req.idemKey());
        cmdMapper.insert(c);

        audit(c.getCommandNo(), c.getDeviceId(), "ISSUE", operator,
                type.label() + " 已加密下发，seq=" + seq + "，密钥版本 v" + keyVersion);
        // 设备侧链路开着 MQTT 时同步推一份；没开或推送失败，设备仍可走 HTTP 拉取
        mqtt.ifAvailable(g -> g.publishCommand(c.getDeviceId(), c.getCommandNo(),
                c.getCommandType(), keyVersion, cipher));
        log.info("command issued {} {} -> {} by {}", c.getCommandNo(), type, req.deviceId(), operator);
        return c;
    }

    /**
     * 设备拉取待执行指令。只返回 SENT 状态的，且必须与请求头里的设备身份一致。
     */
    public List<Map<String, Object>> pending(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) {
            throw new BizException("缺少设备身份");
        }
        List<FlightCommand> list = cmdMapper.selectList(new LambdaQueryWrapper<FlightCommand>()
                .eq(FlightCommand::getDeviceId, deviceId)
                .eq(FlightCommand::getStatus, FlightCommand.SENT)
                .orderByAsc(FlightCommand::getId)
                .last("limit 20"));
        List<Map<String, Object>> out = new ArrayList<>();
        for (FlightCommand c : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("commandNo", c.getCommandNo());
            m.put("commandType", c.getCommandType());
            m.put("seq", c.getSeq());
            m.put("ts", c.getTs());
            m.put("keyVersion", c.getKeyVersion());
            m.put("cipher", c.getCipher());
            out.add(m);
        }
        return out;
    }

    /**
     * 设备回执。code=0 视为执行成功，此时才真正迁移设备状态。
     */
    public FlightCommand ack(String commandNo, String deviceId, int code, String msg) {
        FlightCommand c = cmdMapper.selectOne(new LambdaQueryWrapper<FlightCommand>()
                .eq(FlightCommand::getCommandNo, commandNo).last("limit 1"));
        if (c == null) {
            throw new BizException(4004, "指令不存在：" + commandNo);
        }
        if (deviceId == null || !deviceId.equals(c.getDeviceId())) {
            throw new BizException(4005, "设备身份与指令不匹配，拒绝回执");
        }
        // 重复回执按幂等处理，不报错也不重复改状态
        if (FlightCommand.ACKED.equals(c.getStatus()) || FlightCommand.FAILED.equals(c.getStatus())) {
            return c;
        }

        c.setStatus(code == 0 ? FlightCommand.ACKED : FlightCommand.FAILED);
        c.setAckCode(code);
        c.setAckMsg(msg == null ? "" : msg);
        c.setAckAt(LocalDateTime.now());
        cmdMapper.updateById(c);

        audit(c.getCommandNo(), c.getDeviceId(), "ACK", "device:" + deviceId,
                (code == 0 ? "执行成功" : "执行失败(code=" + code + ")") + (msg == null ? "" : "：" + msg));

        if (code == 0) {
            applyDeviceStatus(c);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("commandNo", c.getCommandNo());
        payload.put("commandType", c.getCommandType());
        payload.put("result", code == 0 ? "ACKED" : "FAILED");
        payload.put("ackCode", code);
        payload.put("operator", c.getIssuedBy());
        flightLog.append(c.getDeviceId(), "COMMAND", payload);
        return c;
    }

    /**
     * 超时巡检：15 秒没回执就重传，重传 3 次仍无回执判 TIMEOUT。
     * 重传只是把 sent_at 往后推，设备下次拉取会再拿到同一条密文（指令本身不变，靠幂等去重）。
     */
    @Scheduled(fixedDelay = 5_000L)
    public void sweepTimeout() {
        List<FlightCommand> sent = cmdMapper.selectList(new LambdaQueryWrapper<FlightCommand>()
                .eq(FlightCommand::getStatus, FlightCommand.SENT));
        LocalDateTime now = LocalDateTime.now();
        for (FlightCommand c : sent) {
            if (c.getSentAt() == null) {
                continue;
            }
            long age = Duration.between(c.getSentAt(), now).toMillis();
            if (age < ACK_TIMEOUT_MS) {
                continue;
            }
            int retry = c.getRetryCount() == null ? 0 : c.getRetryCount();
            if (retry < MAX_RETRY) {
                c.setRetryCount(retry + 1);
                c.setSentAt(now);
                cmdMapper.updateById(c);
                audit(c.getCommandNo(), c.getDeviceId(), "RETRY", "system",
                        "超过 " + ACK_TIMEOUT_MS / 1000 + " 秒未收到回执，第 " + (retry + 1) + " 次重传");
            } else {
                c.setStatus(FlightCommand.TIMEOUT);
                cmdMapper.updateById(c);
                audit(c.getCommandNo(), c.getDeviceId(), "TIMEOUT", "system",
                        "重传 " + MAX_RETRY + " 次仍无回执，判定超时");
            }
        }
    }

    /**
     * 指令列表。
     *
     * <p>三类角色下不再按设备所有者做数据隔离：员工账号与设备所有者不是一一对应
     * （台账里是「飞手1」这类名字，账号是 user），硬套过滤只会让员工看到空列表。
     * 需要按设备看时用 {@code deviceId} 参数显式筛。
     */
    public List<FlightCommand> list(String deviceId, String status) {
        LambdaQueryWrapper<FlightCommand> q = new LambdaQueryWrapper<>();
        if (deviceId != null && !deviceId.isBlank()) {
            q.eq(FlightCommand::getDeviceId, deviceId);
        }
        if (status != null && !status.isBlank()) {
            q.eq(FlightCommand::getStatus, status);
        }
        q.orderByDesc(FlightCommand::getId).last("limit 50");
        return cmdMapper.selectList(q);
    }

    public Map<String, Object> detail(String commandNo) {
        FlightCommand c = cmdMapper.selectOne(new LambdaQueryWrapper<FlightCommand>()
                .eq(FlightCommand::getCommandNo, commandNo).last("limit 1"));
        if (c == null) {
            throw new BizException(4004, "指令不存在：" + commandNo);
        }
        List<CommandAudit> trail = auditMapper.selectList(new LambdaQueryWrapper<CommandAudit>()
                .eq(CommandAudit::getCommandNo, commandNo)
                .orderByAsc(CommandAudit::getId));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("command", c);
        m.put("trail", trail);
        return m;
    }

    // ---------- 内部 ----------

    private void applyDeviceStatus(FlightCommand c) {
        CommandType type = CommandType.parse(c.getCommandType());
        String next = type.nextStatus();
        if (next == null) {
            return;
        }
        UavDevice dev = deviceMapper.selectOne(new LambdaQueryWrapper<UavDevice>()
                .eq(UavDevice::getDeviceId, c.getDeviceId()).last("limit 1"));
        if (dev != null && !next.equals(dev.getStatus())) {
            dev.setStatus(next);
            deviceMapper.updateById(dev);
        }
    }

    private int activeKeyVersion(String deviceId) {
        KeyRegistry k = keyMapper.selectOne(new LambdaQueryWrapper<KeyRegistry>()
                .eq(KeyRegistry::getDeviceId, deviceId)
                .eq(KeyRegistry::getStatus, "ACTIVE")
                .orderByDesc(KeyRegistry::getKeyVersion)
                .last("limit 1"));
        return k == null || k.getKeyVersion() == null ? 1 : k.getKeyVersion();
    }

    private String encrypt(String deviceId, int keyVersion, long seq, long ts, Map<String, Object> payload) {
        try {
            byte[] plain = json.writeValueAsBytes(payload == null ? Map.of() : payload);
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            byte[] aad = PacketCodec.aad(deviceId, seq, ts);
            byte[] ct = AesGcm.encrypt(keys.sessionKey(deviceId, keyVersion), nonce, aad, plain);
            return Base64.getEncoder().encodeToString(PacketCodec.encode(seq, ts, nonce, ct));
        } catch (Exception e) {
            throw new BizException("指令加密失败：" + e.getMessage());
        }
    }

    private String nextCommandNo() {
        return "CMD" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + "-" + String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
    }

    private void audit(String commandNo, String deviceId, String action, String operator, String detail) {
        CommandAudit a = new CommandAudit();
        a.setCommandNo(commandNo);
        a.setDeviceId(deviceId);
        a.setAction(action);
        a.setOperator(operator);
        a.setDetail(detail);
        a.setCreatedAt(LocalDateTime.now());
        auditMapper.insert(a);
    }

}
