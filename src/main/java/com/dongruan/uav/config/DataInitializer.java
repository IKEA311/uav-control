package com.dongruan.uav.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.alert.AlertCodes;
import com.dongruan.uav.alert.AlertRule;
import com.dongruan.uav.alert.AlertRuleMapper;
import com.dongruan.uav.alert.AlertRuleVersion;
import com.dongruan.uav.alert.AlertRuleVersionMapper;
import com.dongruan.uav.alert.RuleEngine;
import com.dongruan.uav.airspace.AirspaceZone;
import com.dongruan.uav.airspace.AirspaceZoneMapper;
import com.dongruan.uav.device.KeyRegistry;
import com.dongruan.uav.device.KeyRegistryMapper;
import com.dongruan.uav.device.UavDevice;
import com.dongruan.uav.device.UavDeviceMapper;
import com.dongruan.uav.flightplan.FlightPlan;
import com.dongruan.uav.flightplan.FlightPlanMapper;
import com.dongruan.uav.pilot.Pilot;
import com.dongruan.uav.pilot.PilotMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

@Component
@ConditionalOnProperty(prefix = "sim", name = "enabled", havingValue = "false", matchIfMissing = true)
public class DataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final UavDeviceMapper deviceMapper;
    private final KeyRegistryMapper keyMapper;
    private final AirspaceZoneMapper zoneMapper;
    private final FlightPlanMapper planMapper;
    private final AlertRuleMapper ruleMapper;
    private final AlertRuleVersionMapper versionMapper;
    private final RuleEngine ruleEngine;
    private final PilotMapper pilotMapper;

    public DataInitializer(JdbcTemplate jdbc, PasswordEncoder encoder,
                           UavDeviceMapper deviceMapper, KeyRegistryMapper keyMapper,
                           AirspaceZoneMapper zoneMapper, FlightPlanMapper planMapper,
                           AlertRuleMapper ruleMapper, AlertRuleVersionMapper versionMapper,
                           RuleEngine ruleEngine, PilotMapper pilotMapper) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.deviceMapper = deviceMapper;
        this.keyMapper = keyMapper;
        this.zoneMapper = zoneMapper;
        this.planMapper = planMapper;
        this.ruleMapper = ruleMapper;
        this.versionMapper = versionMapper;
        this.ruleEngine = ruleEngine;
        this.pilotMapper = pilotMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedUsers();
        seedDevices();
        backfillKeys();
        seedAirspaces();
        seedPlans();
        seedAlertRules();
        seedRuleVersions();
        seedPilots();
    }

    /**
     * 五类角色：系统管理员、调度员、飞手、设备管理员、审计员。
     *
     * <p>老库里的 MANAGER / USER / OPERATOR 是早期三类角色划分的遗留，按职责映射到新角色：
     * MANAGER 管审批与台账，映射为调度员；USER 与 OPERATOR 在一线执行，映射为飞手。
     * 账号与口令都保留，避免升级后登不上。
     */
    private void seedUsers() {
        addUserIfAbsent("admin", "admin123", "ADMIN", "系统管理员");
        addUserIfAbsent("dispatcher", "dispatcher123", "DISPATCHER", "调度员");
        addUserIfAbsent("pilot", "pilot123", "PILOT", "飞手");
        addUserIfAbsent("deviceadmin", "deviceadmin123", "DEVICE_ADMIN", "设备管理员");
        addUserIfAbsent("auditor", "auditor123", "AUDITOR", "审计员");

        // 老库里管理员的显示名还叫「超级管理员」，统一成「系统管理员」
        jdbc.update("update sys_user set real_name = '系统管理员' "
                + "where username = 'admin' and role = 'ADMIN' and real_name = '超级管理员'");

        int migrated = jdbc.update("update sys_user set role = 'DISPATCHER' where role = 'MANAGER'");
        migrated += jdbc.update("update sys_user set role = 'PILOT' where role in ('USER', 'OPERATOR')");
        migrated += jdbc.update("update sys_user set role = 'PILOT' where role not in "
                + "('ADMIN', 'DISPATCHER', 'PILOT', 'DEVICE_ADMIN', 'AUDITOR')");
        if (migrated > 0) {
            log.info("migrated {} legacy roles", migrated);
        }
    }

    private void addUserIfAbsent(String username, String raw, String role, String name) {
        Integer n = jdbc.queryForObject(
                "select count(*) from sys_user where username = ?", Integer.class, username);
        if (n != null && n > 0) {
            return;
        }
        jdbc.update("insert into sys_user(username, password, role, real_name) values (?,?,?,?)",
                username, encoder.encode(raw), role, name);
        log.info("seeded user {} ({})", username, role);
    }

    /**
     * 演示台账按任务书的口径铺 100 台（NFR-01 要求不少于 100 台并发）。
     * 逐个判断，缺哪台补哪台，老库升级也能补齐。
     */
    private void seedDevices() {
        int added = 0;
        for (int i = 1; i <= 100; i++) {
            String deviceId = String.format("UAV-%04d", i);
            Long exists = deviceMapper.selectCount(
                    new LambdaQueryWrapper<UavDevice>().eq(UavDevice::getDeviceId, deviceId));
            if (exists != null && exists > 0) {
                continue;
            }
            UavDevice d = new UavDevice();
            d.setDeviceId(deviceId);
            d.setModel(i % 2 == 0 ? "M350 RTK" : "M30T");
            d.setCategory(i % 3 == 0 ? "轻型" : "小型");
            d.setOwnerName("飞手" + ((i - 1) % 10 + 1));
            d.setOwnerIdCard(String.format("5101%014d", i));
            d.setOwnerPhone(String.format("1380000%04d", i));
            d.setStatus("IN_STORE");
            d.setCreatedAt(LocalDateTime.now());
            deviceMapper.insert(d);

            KeyRegistry k = new KeyRegistry();
            k.setDeviceId(deviceId);
            k.setKeyVersion(1);
            k.setStatus("ACTIVE");
            k.setRemark("初始密钥");
            k.setCreatedAt(LocalDateTime.now());
            keyMapper.insert(k);
            added++;
        }
        if (added > 0) {
            log.info("seeded {} demo devices with v1 keys", added);
        }
    }

    /**
     * 给还没有密钥档案的设备补一条 v1 ACTIVE。
     * 接入侧已经收紧到「未登记版本一律拒绝」，老库升级时必须补齐，否则设备连不上。
     */
    private void backfillKeys() {
        List<UavDevice> devices = deviceMapper.selectList(null);
        int added = 0;
        for (UavDevice d : devices) {
            Long n = keyMapper.selectCount(new LambdaQueryWrapper<KeyRegistry>()
                    .eq(KeyRegistry::getDeviceId, d.getDeviceId()));
            if (n != null && n > 0) {
                continue;
            }
            KeyRegistry k = new KeyRegistry();
            k.setDeviceId(d.getDeviceId());
            k.setKeyVersion(1);
            k.setStatus("ACTIVE");
            k.setRemark("老库补建");
            k.setCreatedAt(LocalDateTime.now());
            keyMapper.insert(k);
            added++;
        }
        if (added > 0) {
            log.info("backfilled {} device key registries", added);
        }
    }

    /**
     * 三个示例空域：一个大的适飞区，里面套一个限飞区和一个禁飞区。
     */
    private void seedAirspaces() {
        Long n = zoneMapper.selectCount(null);
        if (n != null && n > 0) {
            return;
        }
        zoneMapper.insert(zone("ZONE-A01", "校区适飞空域", AirspaceZone.ALLOWED,
                "[[103.920,30.740],[103.945,30.740],[103.945,30.762],[103.920,30.762],[103.920,30.740]]",
                120.0, null, null, null));

        zoneMapper.insert(zone("ZONE-R01", "教学楼限飞区", AirspaceZone.RESTRICTED,
                "[[103.928,30.748],[103.938,30.748],[103.938,30.756],[103.928,30.756],[103.928,30.748]]",
                60.0, 8.0, 800, 1800));

        zoneMapper.insert(zone("ZONE-F01", "变电设施禁飞区", AirspaceZone.FORBIDDEN,
                "[[103.9355,30.7555],[103.9375,30.7555],[103.9375,30.7575],[103.9355,30.7575],[103.9355,30.7555]]",
                null, null, null, null));

        log.info("seeded 3 demo airspace zones");
    }

    private AirspaceZone zone(String code, String name, String type, String geojson,
                              Double maxAlt, Double speed, Integer ts, Integer te) {
        AirspaceZone z = new AirspaceZone();
        z.setZoneCode(code);
        z.setName(name);
        z.setZoneType(type);
        z.setGeojson("{\"type\":\"Polygon\",\"coordinates\":[" + geojson + "]}");
        z.setMaxAlt(maxAlt);
        z.setSpeedLimit(speed);
        z.setTimeStart(ts);
        z.setTimeEnd(te);
        z.setVersion(1);
        z.setStatus("ACTIVE");
        z.setCreatedAt(LocalDateTime.now());
        return z;
    }

    /**
     * 两条示例计划：一条合规，一条会穿越禁飞区，用来演示校验拦截。
     */
    private void seedPlans() {
        Long n = planMapper.selectCount(null);
        if (n != null && n > 0) {
            return;
        }
        long now = System.currentTimeMillis();
        planMapper.insert(plan("UAV-0001", "飞手1", "5101-2024-0001",
                "[[103.9210,30.7420],[103.9240,30.7440],[103.9260,30.7460]]",
                now + 3600_000L, now + 7200_000L, 80.0, "巡检", "示例：合规航线"));
        planMapper.insert(plan("UAV-0002", "飞手2", "5101-2024-0002",
                "[[103.9300,30.7500],[103.9365,30.7565],[103.9400,30.7580]]",
                now + 3600_000L, now + 7200_000L, 100.0, "巡检", "示例：穿越禁飞区"));
        log.info("seeded 2 demo flight plans (1 valid, 1 crossing forbidden zone)");
    }

    /**
     * 飞手与执照。飞手3 故意设成过期，用来演示证照校验拦截。
     */
    private void seedPilots() {
        Long n = pilotMapper.selectCount(null);
        if (n != null && n > 0) {
            return;
        }
        for (int i = 1; i <= 10; i++) {
            Pilot p = new Pilot();
            p.setName("飞手" + i);
            p.setLicenseNo(String.format("5101-2024-%04d", i));
            p.setLicenseLevel("多旋翼视距内");
            p.setExpireDate(i == 3 ? java.time.LocalDate.of(2025, 1, 1)
                    : java.time.LocalDate.of(2027, 12, 31));
            p.setAllowedModels("M30T,M350 RTK");
            p.setPhone(String.format("1380000%04d", i));
            p.setStatus("ACTIVE");
            p.setCreatedAt(LocalDateTime.now());
            pilotMapper.insert(p);
        }
        log.info("seeded 10 pilots (飞手3 license expired on purpose)");
    }

    /**
     * 七类告警规则的初始版本。阈值与处置动作都在条件表达式里，改规则只需发布新版本。
     */
    private void seedAlertRules() {
        Long n = ruleMapper.selectCount(null);
        if (n != null && n > 0) {
            return;
        }
        rule(AlertCodes.GEOFENCE, "闯入禁飞区", "GEOFENCE", "CRITICAL", null, "RTL");
        rule(AlertCodes.HIGH_ALT, "超高飞行", "HIGH_ALT", "MAJOR", 120.0, null);
        rule(AlertCodes.OVER_SPEED, "超速飞行", "OVER_SPEED", "MINOR", 15.0, null);
        rule(AlertCodes.LOW_BATTERY, "低电量", "LOW_BATTERY", "MAJOR", 20.0, null);
        rule(AlertCodes.LOST_LINK, "设备失联", "LOST_LINK", "MAJOR", 30.0, null);
        rule(AlertCodes.ATTITUDE, "姿态异常", "ATTITUDE", "MINOR", 35.0, null);
        rule(AlertCodes.CRYPTO, "链路与密钥异常", "CRYPTO", "CRITICAL", null, null);
        log.info("seeded 7 alert rules");
    }

    /**
     * 规则版本表按「适用对象、判定条件、处置动作」三段存，与目录表分开：
     * 目录表只描述规则是什么，版本表描述当前按什么判。
     * 老库升级时逐条补 v1，已有版本的规则不动。
     */
    private void seedRuleVersions() {
        version(AlertCodes.GEOFENCE, "ALL", "zone == \"FORBIDDEN\" => CRITICAL:RTL",
                "761号令：禁飞区一律劝返");
        version(AlertCodes.HIGH_ALT, "ALL", "alt > 120 => MAJOR:NOTIFY",
                "适飞空域真高不超过 120 米");
        version(AlertCodes.OVER_SPEED, "ALL", "spd > 15 => MINOR:NOTIFY",
                "限飞区速度上限 15 m/s");
        version(AlertCodes.LOW_BATTERY, "ALL",
                "batt < 10 => CRITICAL:RTL; batt < 20 => MAJOR:NOTIFY",
                "低于 10% 自动返航，低于 20% 只告警");
        version(AlertCodes.LOST_LINK, "ALL", "silent_sec > 30 => MAJOR:NOTIFY",
                "30 秒无报文判失联");
        version(AlertCodes.ATTITUDE, "ALL", "pitch_abs > 35 || roll_abs > 35 => MINOR:NOTIFY",
                "姿态角超过 35 度");
        version(AlertCodes.CRYPTO, "ALL", "link_state == \"CRYPTO_ERROR\" => CRITICAL:NOTIFY",
                "解密失败、重放、Nonce 复用、密钥异常");
    }

    private void version(String code, String applyTo, String expr, String remark) {
        Long n = versionMapper.selectCount(new LambdaQueryWrapper<AlertRuleVersion>()
                .eq(AlertRuleVersion::getRuleCode, code));
        if (n != null && n > 0) {
            return;
        }
        AlertRuleVersion v = new AlertRuleVersion();
        v.setRuleCode(code);
        v.setRuleVersion(1);
        v.setApplyTo(applyTo);
        v.setConditionExpr(expr);
        v.setEnabled(1);
        v.setEffectiveFrom(LocalDateTime.now());
        v.setRemark(remark);
        v.setCreatedAt(LocalDateTime.now());
        versionMapper.insert(v);
        // 定时任务可能在本类之前跑过并把「没有生效版本」缓存了下来，这里主动清一次
        ruleEngine.evict(code);
    }

    private void rule(String code, String name, String type, String level,
                      Double threshold, String autoAction) {
        AlertRule r = new AlertRule();
        r.setRuleCode(code);
        r.setName(name);
        r.setAlertType(type);
        r.setLevel(level);
        r.setThreshold(threshold);
        r.setEnabled(1);
        r.setAutoAction(autoAction);
        r.setCreatedAt(LocalDateTime.now());
        ruleMapper.insert(r);
    }

    private FlightPlan plan(String device, String pilot, String license, String route,
                            long start, long end, double alt, String task, String payload) {
        FlightPlan p = new FlightPlan();
        p.setPlanNo("FP" + System.currentTimeMillis() + (int) (Math.random() * 900 + 100));
        p.setDeviceId(device);
        p.setPilotName(pilot);
        p.setPilotLicense(license);
        p.setRouteGeojson("{\"type\":\"LineString\",\"coordinates\":" + route + "}");
        p.setStartTime(start);
        p.setEndTime(end);
        p.setMaxAlt(alt);
        p.setTaskType(task);
        p.setPayload(payload);
        p.setStatus(FlightPlan.DRAFT);
        p.setCreatedBy("admin");
        p.setCreatedAt(LocalDateTime.now());
        p.setUpdatedAt(LocalDateTime.now());
        return p;
    }
}
