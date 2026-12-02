package com.dongruan.uav.alert;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.airspace.AirspaceService;
import com.dongruan.uav.airspace.AirspaceZone;
import com.dongruan.uav.airspace.ZoneHit;
import com.dongruan.uav.command.CommandService;
import com.dongruan.uav.command.FlightCommand;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.flightlog.FlightLogService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 告警规则引擎。
 * 每条遥测进来跑一遍规则；同一设备同一规则有 60 秒冷却，避免刷屏。
 * 失联靠定时巡检，不依赖报文。
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);
    private static final long COOLDOWN_MS = 60_000L;
    private static final long LOST_LINK_MS = 30_000L;
    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final AlertRuleMapper ruleMapper;
    private final AlertRecordMapper recordMapper;
    private final AirspaceService airspaceService;
    private final FlightLogService flightLog;
    private final CommandService commandService;
    private final boolean autoReturnEnabled;

    private final Map<String, Long> lastSeen = new ConcurrentHashMap<>();
    private final Map<String, Long> cooldown = new ConcurrentHashMap<>();
    private final Set<String> lostReported = ConcurrentHashMap.newKeySet();

    public AlertService(AlertRuleMapper ruleMapper, AlertRecordMapper recordMapper,
                        AirspaceService airspaceService, FlightLogService flightLog,
                        CommandService commandService,
                        @org.springframework.beans.factory.annotation.Value("${uav.alert.auto-return:true}")
                        boolean autoReturnEnabled) {
        this.ruleMapper = ruleMapper;
        this.recordMapper = recordMapper;
        this.airspaceService = airspaceService;
        this.flightLog = flightLog;
        this.commandService = commandService;
        this.autoReturnEnabled = autoReturnEnabled;
    }

    // ---------------- 规则查询 ----------------

    public List<AlertRule> rules() {
        return ruleMapper.selectList(new LambdaQueryWrapper<AlertRule>()
                .orderByAsc(AlertRule::getId));
    }

    private AlertRule rule(String code) {
        List<AlertRule> list = ruleMapper.selectList(new LambdaQueryWrapper<AlertRule>()
                .eq(AlertRule::getRuleCode, code));
        return list.isEmpty() ? null : list.get(0);
    }

    private boolean enabled(String code) {
        AlertRule r = rule(code);
        return r != null && r.getEnabled() != null && r.getEnabled() == 1;
    }

    private double threshold(String code, double fallback) {
        AlertRule r = rule(code);
        return (r != null && r.getThreshold() != null) ? r.getThreshold() : fallback;
    }

    // ---------------- 评估 ----------------

    public void touch(String deviceId) {
        lastSeen.put(deviceId, System.currentTimeMillis());
        lostReported.remove(deviceId);
    }

    /**
     * 对一条解密后的遥测跑全部规则。任何异常都不能影响主链路。
     */
    public void evaluate(String deviceId, Map<String, Object> t) {
        try {
            double lat = num(t, "lat");
            double lng = num(t, "lng");
            double alt = num(t, "alt");
            double spd = num(t, "spd");
            double batt = num(t, "batt");

            if (enabled(AlertCodes.GEOFENCE)) {
                for (ZoneHit h : airspaceService.hitTest(lng, lat)) {
                    if (AirspaceZone.FORBIDDEN.equals(h.zoneType())) {
                        raise(deviceId, AlertCodes.GEOFENCE, "CRITICAL",
                                "闯入禁飞区：" + h.name() + "(" + h.zoneCode() + ")",
                                lat, lng, alt, "RTL");
                        break;
                    }
                }
            }

            if (enabled(AlertCodes.HIGH_ALT)) {
                double limit = threshold(AlertCodes.HIGH_ALT, 120);
                if (alt > limit) {
                    raise(deviceId, AlertCodes.HIGH_ALT, "MAJOR",
                            "超高飞行：当前 " + fmt(alt) + "m，限高 " + fmt(limit) + "m",
                            lat, lng, alt, null);
                }
            }

            if (enabled(AlertCodes.OVER_SPEED)) {
                double limit = threshold(AlertCodes.OVER_SPEED, 15);
                if (spd > limit) {
                    raise(deviceId, AlertCodes.OVER_SPEED, "MINOR",
                            "超速飞行：当前 " + fmt(spd) + "m/s，限速 " + fmt(limit) + "m/s",
                            lat, lng, alt, null);
                }
            }

            if (enabled(AlertCodes.LOW_BATTERY)) {
                double low = threshold(AlertCodes.LOW_BATTERY, 20);
                if (batt < 10) {
                    raise(deviceId, AlertCodes.LOW_BATTERY, "CRITICAL",
                            "电量严重不足：" + fmt(batt) + "%，建议立即返航",
                            lat, lng, alt, "RTL");
                } else if (batt < low) {
                    raise(deviceId, AlertCodes.LOW_BATTERY, "MAJOR",
                            "电量偏低：" + fmt(batt) + "%", lat, lng, alt, null);
                }
            }

            if (enabled(AlertCodes.ATTITUDE)) {
                double limit = threshold(AlertCodes.ATTITUDE, 35);
                double pitch = Math.abs(num(t, "pitch"));
                double roll = Math.abs(num(t, "roll"));
                if (pitch > limit || roll > limit) {
                    raise(deviceId, AlertCodes.ATTITUDE, "MINOR",
                            "姿态异常：俯仰 " + fmt(pitch) + "°、横滚 " + fmt(roll) + "°",
                            lat, lng, alt, null);
                }
            }
        } catch (Exception e) {
            log.warn("alert evaluate failed for {}: {}", deviceId, e.getMessage());
        }
    }

    /**
     * 链路层异常：解密失败、重放、报文格式错。这类不走遥测规则，直接由上报入口调用。
     */
    public void raiseCrypto(String deviceId, String message) {
        try {
            if (!enabled(AlertCodes.CRYPTO)) {
                return;
            }
            raise(deviceId, AlertCodes.CRYPTO, "CRITICAL", "链路异常：" + message,
                    null, null, null, null);
        } catch (Exception e) {
            log.warn("crypto alert failed: {}", e.getMessage());
        }
    }

    /**
     * 失联巡检：每 10 秒扫一遍，超过 30 秒没报文的设备报一次。
     */
    @Scheduled(fixedDelay = 10_000L)
    public void checkLostLink() {
        if (!enabled(AlertCodes.LOST_LINK)) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> e : lastSeen.entrySet()) {
            String dev = e.getKey();
            if (now - e.getValue() < LOST_LINK_MS || lostReported.contains(dev)) {
                continue;
            }
            lostReported.add(dev);
            raise(dev, AlertCodes.LOST_LINK, "MAJOR",
                    "设备失联：" + ((now - e.getValue()) / 1000) + " 秒未收到遥测",
                    null, null, null, null);
        }
    }

    // ---------------- 工单 ----------------

    public AlertRecord raise(String deviceId, String ruleCode, String level, String message,
                             Double lat, Double lng, Double alt, String autoAction) {
        String key = deviceId + "|" + ruleCode;
        long now = System.currentTimeMillis();
        Long last = cooldown.get(key);
        if (last != null && now - last < COOLDOWN_MS) {
            return null;
        }
        cooldown.put(key, now);

        AlertRecord r = new AlertRecord();
        r.setAlertNo("AL" + LocalDateTime.now().format(NO_FMT));
        r.setDeviceId(deviceId);
        r.setRuleCode(ruleCode);
        AlertRule rule = rule(ruleCode);
        r.setAlertType(rule == null ? ruleCode : rule.getAlertType());
        r.setLevel(level);
        r.setMessage(message);
        r.setLat(lat);
        r.setLng(lng);
        r.setAlt(alt);
        r.setStatus(AlertRecord.OPEN);
        r.setAutoAction(autoAction);
        r.setTriggeredAt(LocalDateTime.now());
        recordMapper.insert(r);
        log.info("[ALERT] {} {} {} {}", deviceId, level, ruleCode, message);

        // 告警写进飞行日志哈希链，事后可核
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("alertNo", r.getAlertNo());
        c.put("ruleCode", ruleCode);
        c.put("level", level);
        c.put("message", message);
        c.put("autoAction", autoAction);
        flightLog.append(deviceId, "ALERT", c);

        // 规则带 RTL 的，在这里真正下发返航指令，不再只是写个标记
        if ("RTL".equals(autoAction)) {
            applyAutoReturn(r);
        }
        return r;
    }

    public List<AlertRecord> list(String status, String level, int limit) {
        LambdaQueryWrapper<AlertRecord> qw = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            qw.eq(AlertRecord::getStatus, status);
        }
        if (level != null && !level.isBlank()) {
            qw.eq(AlertRecord::getLevel, level);
        }
        qw.orderByDesc(AlertRecord::getId).last("limit " + Math.min(limit, 500));
        return recordMapper.selectList(qw);
    }

    public AlertRecord ack(long id, String handler, String comment) {
        AlertRecord r = get(id);
        if (!AlertRecord.OPEN.equals(r.getStatus())) {
            throw new BizException(4004, "当前状态 " + r.getStatus() + " 不能确认，需要 OPEN");
        }
        r.setStatus(AlertRecord.ACKED);
        r.setHandler(handler);
        r.setHandleComment(comment);
        r.setHandledAt(LocalDateTime.now());
        recordMapper.updateById(r);
        return r;
    }

    public AlertRecord close(long id, String handler, String comment) {
        AlertRecord r = get(id);
        if (AlertRecord.CLOSED.equals(r.getStatus())) {
            throw new BizException(4004, "告警已归档");
        }
        r.setStatus(AlertRecord.CLOSED);
        r.setHandler(handler);
        r.setHandleComment(comment);
        r.setHandledAt(LocalDateTime.now());
        recordMapper.updateById(r);
        return r;
    }

    public AlertRecord get(long id) {
        AlertRecord r = recordMapper.selectById(id);
        if (r == null) {
            throw new BizException(404, "告警不存在：" + id);
        }
        return r;
    }

    /**
     * 按类型统计，给大屏用。
     */
    public Map<String, Object> stats() {
        List<AlertRecord> all = recordMapper.selectList(new LambdaQueryWrapper<>());
        Map<String, Integer> byType = new LinkedHashMap<>();
        Map<String, Integer> byLevel = new LinkedHashMap<>();
        int open = 0;
        int acked = 0;
        int closed = 0;
        int rtl = 0;
        for (AlertRecord r : all) {
            byType.merge(r.getAlertType(), 1, Integer::sum);
            byLevel.merge(r.getLevel(), 1, Integer::sum);
            if (AlertRecord.OPEN.equals(r.getStatus())) {
                open++;
            } else if (AlertRecord.ACKED.equals(r.getStatus())) {
                acked++;
            } else if (AlertRecord.CLOSED.equals(r.getStatus())) {
                closed++;
            }
            if (r.getAutoAction() != null && r.getAutoAction().startsWith("RTL_SENT")) {
                rtl++;
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", all.size());
        m.put("open", open);
        m.put("acked", acked);
        m.put("closed", closed);
        m.put("rtl", rtl);
        m.put("byType", byType);
        m.put("byLevel", byLevel);
        return m;
    }

    public void toggleRule(String code, boolean on) {
        AlertRule r = rule(code);
        if (r == null) {
            throw new BizException(404, "规则不存在：" + code);
        }
        r.setEnabled(on ? 1 : 0);
        ruleMapper.updateById(r);
    }

    private static double num(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return 0d;
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /**
     * 自动返航。
     *
     * <p>三条边界：
     * <ul>
     *   <li>设备不在飞行状态时，状态机会拒绝 RETURN，这属于正常情况（设备本来就在地上），
     *       记为 RTL_SKIPPED 而不是失败。</li>
     *   <li>用 alertNo 做幂等键，同一条告警只会下发一次返航指令，不会因为告警重复触发而连发。</li>
     *   <li>下发失败不吞掉：标记 RTL_FAILED 并写告警日志，交由人工处置，避免"以为自动处理了"。</li>
     * </ul>
     * 指令号可以通过 flight_command 里 idem_key = auto-rtl-{alertNo} 反查。
     */
    private void applyAutoReturn(AlertRecord r) {
        if (!autoReturnEnabled) {
            r.setAutoAction("RTL_DISABLED");
            recordMapper.updateById(r);
            return;
        }
        try {
            FlightCommand cmd = commandService.issue(
                    new CommandService.IssueReq(
                            r.getDeviceId(), "RETURN",
                            Map.of("reason", r.getRuleCode(),
                                    "alertNo", r.getAlertNo(),
                                    "auto", true),
                            "auto-rtl-" + r.getAlertNo()),
                    "system:auto-rtl");
            r.setAutoAction("RTL_SENT");
            log.info("[AUTO-RTL] {} alert {} -> command {}", r.getDeviceId(), r.getAlertNo(), cmd.getCommandNo());
        } catch (BizException e) {
            if (e.getCode() == 4002) {
                r.setAutoAction("RTL_SKIPPED");
                log.info("[AUTO-RTL] {} 未在飞行状态，跳过：{}", r.getDeviceId(), e.getMessage());
            } else {
                r.setAutoAction("RTL_FAILED");
                log.warn("[AUTO-RTL] {} 下发失败：{}", r.getDeviceId(), e.getMessage());
            }
        } catch (Exception e) {
            r.setAutoAction("RTL_FAILED");
            log.warn("[AUTO-RTL] {} 下发异常：{}", r.getDeviceId(), e.getMessage());
        }
        recordMapper.updateById(r);
    }
}
