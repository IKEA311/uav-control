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
import org.springframework.jdbc.core.JdbcTemplate;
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
 *
 * <p>规则本身不再硬编码：条件、级别与处置动作存在 {@code alert_rule_version} 表里，
 * 由 {@link RuleEngine} 按生效版本执行。遥测侧可用的变量：
 * <pre>
 *   lat lng alt spd batt hdg sats pitch roll pitch_abs roll_abs
 *   zone（FORBIDDEN / RESTRICTED / ALLOWED / NONE） in_forbidden（布尔）
 *   silent_sec  link_state
 * </pre>
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);
    private static final long COOLDOWN_MS = 60_000L;
    private static final long ATTR_CACHE_MS = 60_000L;
    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    /** 由遥测报文驱动的五类规则；失联与链路异常由各自的入口触发。 */
    private static final List<String> TELEMETRY_RULES = List.of(
            AlertCodes.GEOFENCE, AlertCodes.HIGH_ALT, AlertCodes.OVER_SPEED,
            AlertCodes.LOW_BATTERY, AlertCodes.ATTITUDE);

    private final AlertRuleMapper ruleMapper;
    private final AlertRecordMapper recordMapper;
    private final AirspaceService airspaceService;
    private final FlightLogService flightLog;
    private final CommandService commandService;
    private final RuleEngine engine;
    private final JdbcTemplate jdbc;
    private final boolean autoReturnEnabled;

    private final Map<String, Long> lastSeen = new ConcurrentHashMap<>();
    private final Map<String, Long> cooldown = new ConcurrentHashMap<>();
    private final Set<String> lostReported = ConcurrentHashMap.newKeySet();
    private final Map<String, Attrs> attrCache = new ConcurrentHashMap<>();

    private record Attrs(Map<String, String> attrs, long at) {
    }

    public AlertService(AlertRuleMapper ruleMapper, AlertRecordMapper recordMapper,
                        AirspaceService airspaceService, FlightLogService flightLog,
                        CommandService commandService, RuleEngine engine, JdbcTemplate jdbc,
                        @org.springframework.beans.factory.annotation.Value("${uav.alert.auto-return:true}")
                        boolean autoReturnEnabled) {
        this.ruleMapper = ruleMapper;
        this.recordMapper = recordMapper;
        this.airspaceService = airspaceService;
        this.flightLog = flightLog;
        this.commandService = commandService;
        this.engine = engine;
        this.jdbc = jdbc;
        this.autoReturnEnabled = autoReturnEnabled;
    }

    // ---------------- 规则查询 ----------------

    /**
     * 规则目录 + 当前生效版本。前端展示与启停都以此为准。
     */
    public List<Map<String, Object>> rules() {
        List<AlertRule> catalog = ruleMapper.selectList(new LambdaQueryWrapper<AlertRule>()
                .orderByAsc(AlertRule::getId));
        List<Map<String, Object>> out = new ArrayList<>();
        for (AlertRule r : catalog) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ruleCode", r.getRuleCode());
            m.put("name", r.getName());
            m.put("alertType", r.getAlertType());
            m.put("level", r.getLevel());
            AlertRuleVersion v = engine.effective(r.getRuleCode());
            m.put("enabled", v != null);
            m.put("current", v);
            m.put("history", engine.history(r.getRuleCode()));
            out.add(m);
        }
        return out;
    }

    private AlertRule rule(String code) {
        List<AlertRule> list = ruleMapper.selectList(new LambdaQueryWrapper<AlertRule>()
                .eq(AlertRule::getRuleCode, code));
        return list.isEmpty() ? null : list.get(0);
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

            Map<String, Object> vars = telemetryVars(t);
            Map<String, String> attrs = deviceAttrs(deviceId);

            for (String code : TELEMETRY_RULES) {
                AlertRuleVersion v = engine.effective(code);
                if (v == null || !engine.appliesTo(v, attrs)) {
                    continue;
                }
                engine.match(v, vars).ifPresent(m -> raise(deviceId, code, m.level(),
                        "命中规则「" + nameOf(code) + "」v" + v.getRuleVersion() + "：" + m.condition(),
                        lat, lng, alt, "RTL".equals(m.action()) ? "RTL" : null));
            }
        } catch (Exception e) {
            log.warn("alert evaluate failed for {}: {}", deviceId, e.getMessage());
        }
    }

    /**
     * 遥测变量表。空域命中在这里算一次，五类规则共用，避免每条规则各查一次库。
     */
    private Map<String, Object> telemetryVars(Map<String, Object> t) {
        Map<String, Object> vars = new LinkedHashMap<>();
        for (String k : List.of("lat", "lng", "alt", "spd", "batt", "hdg", "sats", "pitch", "roll")) {
            vars.put(k, num(t, k));
        }
        vars.put("pitch_abs", Math.abs(num(t, "pitch")));
        vars.put("roll_abs", Math.abs(num(t, "roll")));

        String zone = "NONE";
        boolean forbidden = false;
        double lng = num(t, "lng");
        double lat = num(t, "lat");
        for (ZoneHit h : airspaceService.hitTest(lng, lat)) {
            if (AirspaceZone.FORBIDDEN.equals(h.zoneType())) {
                zone = AirspaceZone.FORBIDDEN;
                forbidden = true;
                break;   // 禁飞优先
            }
            if ("NONE".equals(zone)) {
                zone = h.zoneType();
            }
        }
        vars.put("zone", zone);
        vars.put("in_forbidden", forbidden);
        return vars;
    }

    /**
     * 设备台账属性，供「适用对象」匹配。60 秒缓存，避免每条报文查一次库。
     */
    private Map<String, String> deviceAttrs(String deviceId) {
        Attrs c = attrCache.get(deviceId);
        long now = System.currentTimeMillis();
        if (c != null && now - c.at() < ATTR_CACHE_MS) {
            return c.attrs();
        }
        Map<String, String> attrs = new LinkedHashMap<>();
        try {
            jdbc.query("select model, category, status from uav_device where device_id = ?", rs -> {
                attrs.put("model", rs.getString("model"));
                attrs.put("category", rs.getString("category"));
                attrs.put("status", rs.getString("status"));
            }, deviceId);
        } catch (Exception e) {
            log.debug("device attrs lookup failed {}: {}", deviceId, e.getMessage());
        }
        attrCache.put(deviceId, new Attrs(attrs, now));
        return attrs;
    }

    private String nameOf(String code) {
        AlertRule r = rule(code);
        return r == null ? code : r.getName();
    }

    /**
     * 链路层异常：解密失败、重放、Nonce 复用、报文格式错。这类不走遥测规则，
     * 由上报入口直接调用，条件固定为 link_state == "CRYPTO_ERROR"。
     */
    public void raiseCrypto(String deviceId, String message) {
        try {
            AlertRuleVersion v = engine.effective(AlertCodes.CRYPTO);
            if (v == null || !engine.appliesTo(v, deviceAttrs(deviceId))) {
                return;
            }
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("link_state", "CRYPTO_ERROR");
            vars.put("silent_sec", 0d);
            engine.match(v, vars).ifPresent(m -> raise(deviceId, AlertCodes.CRYPTO, m.level(),
                    "链路异常：" + message, null, null, null, null));
        } catch (Exception e) {
            log.warn("crypto alert failed: {}", e.getMessage());
        }
    }

    /**
     * 失联巡检：每 10 秒扫一遍，静默时长与是否告警都由规则版本的条件决定。
     */
    @Scheduled(fixedDelay = 10_000L)
    public void checkLostLink() {
        AlertRuleVersion v = engine.effective(AlertCodes.LOST_LINK);
        if (v == null) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Long> e : lastSeen.entrySet()) {
            String dev = e.getKey();
            if (lostReported.contains(dev)) {
                continue;
            }
            double silentSec = (now - e.getValue()) / 1000.0;
            if (silentSec < 1) {
                continue;
            }
            try {
                if (!engine.appliesTo(v, deviceAttrs(dev))) {
                    continue;
                }
                Map<String, Object> vars = new LinkedHashMap<>();
                vars.put("silent_sec", silentSec);
                vars.put("link_state", "LOST");
                var match = engine.match(v, vars);
                if (match.isEmpty()) {
                    continue;
                }
                lostReported.add(dev);
                raise(dev, AlertCodes.LOST_LINK, match.get().level(),
                        "设备失联：" + (long) silentSec + " 秒未收到遥测", null, null, null, null);
            } catch (Exception ex) {
                log.warn("lost link check failed {}: {}", dev, ex.getMessage());
            }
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

    /**
     * 启停规则。停用的是当前生效版本，条件与历史版本都留着，重新启用即恢复。
     */
    public void toggleRule(String code, boolean on) {
        if (rule(code) == null) {
            throw new BizException(404, "规则不存在：" + code);
        }
        engine.toggle(code, on);
    }

    /**
     * 发布规则新版本。条件写错直接拒绝，不进库。
     */
    public AlertRuleVersion publishRule(String code, String applyTo, String conditionExpr,
                                        String remark, LocalDateTime effectiveFrom) {
        if (rule(code) == null) {
            throw new BizException(404, "规则不存在：" + code);
        }
        try {
            return engine.publish(code, applyTo, conditionExpr, remark, effectiveFrom);
        } catch (RuleExpression.RuleException e) {
            throw new BizException(4002, "规则条件不合法：" + e.getMessage());
        }
    }

    private static double num(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return 0d;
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
