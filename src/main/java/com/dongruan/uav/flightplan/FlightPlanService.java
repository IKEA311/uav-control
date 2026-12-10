package com.dongruan.uav.flightplan;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.airspace.AirspaceService;
import com.dongruan.uav.airspace.AirspaceZone;
import com.dongruan.uav.airspace.GeoJson;
import com.dongruan.uav.airspace.ZoneHit;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.device.UavDevice;
import com.dongruan.uav.device.UavDeviceMapper;
import com.dongruan.uav.flightlog.FlightLogService;
import com.dongruan.uav.pilot.Pilot;
import com.dongruan.uav.pilot.PilotMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class FlightPlanService {

    private static final Logger log = LoggerFactory.getLogger(FlightPlanService.class);
    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final int MAX_ALT_LIMIT = 120;

    private final FlightPlanMapper planMapper;
    private final FlightPlanApprovalMapper approvalMapper;
    private final AirspaceService airspaceService;
    private final PilotMapper pilotMapper;
    private final UavDeviceMapper deviceMapper;
    private final FlightLogService flightLog;
    private final ObjectMapper json = new ObjectMapper();

    public FlightPlanService(FlightPlanMapper planMapper,
                             FlightPlanApprovalMapper approvalMapper,
                             AirspaceService airspaceService,
                             PilotMapper pilotMapper, UavDeviceMapper deviceMapper,
                             FlightLogService flightLog) {
        this.planMapper = planMapper;
        this.approvalMapper = approvalMapper;
        this.airspaceService = airspaceService;
        this.pilotMapper = pilotMapper;
        this.deviceMapper = deviceMapper;
        this.flightLog = flightLog;
    }

    // ---------------- 查询 ----------------

    public List<FlightPlan> list(String status) {
        LambdaQueryWrapper<FlightPlan> qw = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) {
            qw.eq(FlightPlan::getStatus, status);
        }
        qw.orderByDesc(FlightPlan::getId);
        return planMapper.selectList(qw);
    }

    public FlightPlan get(long id) {
        FlightPlan p = planMapper.selectById(id);
        if (p == null) {
            throw new BizException(404, "计划不存在：" + id);
        }
        return p;
    }

    public List<FlightPlanApproval> approvals(long planId) {
        return approvalMapper.selectList(new LambdaQueryWrapper<FlightPlanApproval>()
                .eq(FlightPlanApproval::getPlanId, planId)
                .orderByAsc(FlightPlanApproval::getId));
    }

    // ---------------- 创建 ----------------

    @Transactional
    public FlightPlan create(FlightPlan p, String operator) {
        if (p.getDeviceId() == null || p.getDeviceId().isBlank()) {
            throw new BizException("设备不能为空");
        }
        if (p.getPilotName() == null || p.getPilotName().isBlank()) {
            throw new BizException("飞手不能为空");
        }
        if (p.getRouteGeojson() == null || p.getRouteGeojson().isBlank()) {
            throw new BizException("航线不能为空");
        }
        GeoJson.parseLines(p.getRouteGeojson());
        p.setPlanNo("FP" + LocalDateTime.now().format(NO_FMT)
                + String.format("%03d", ThreadLocalRandom.current().nextInt(1000)));
        p.setStatus(FlightPlan.DRAFT);
        p.setCreatedBy(operator);
        p.setCreatedAt(LocalDateTime.now());
        p.setUpdatedAt(LocalDateTime.now());
        planMapper.insert(p);
        return p;
    }

    // ---------------- 校验 ----------------

    public CheckResult validate(FlightPlan p) {
        List<String> violations = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (p.getStartTime() == null || p.getEndTime() == null
                || p.getEndTime() <= p.getStartTime()) {
            violations.add("时间窗不合法：结束时间必须晚于开始时间");
        }
        if (p.getMaxAlt() == null || p.getMaxAlt() <= 0) {
            violations.add("申报高度必须大于 0");
        } else if (p.getMaxAlt() > MAX_ALT_LIMIT) {
            violations.add("申报高度 " + p.getMaxAlt() + "m 超过适飞空域真高 "
                    + MAX_ALT_LIMIT + "m 限制，需另行申请");
        }

        List<double[][]> lines;
        try {
            lines = GeoJson.parseLines(p.getRouteGeojson());
        } catch (BizException e) {
            violations.add("航线解析失败：" + e.getMessage());
            return new CheckResult(false, violations, warnings);
        }
        if (lines.isEmpty() || lines.get(0).length < 2) {
            violations.add("航线至少需要两个航点");
            return new CheckResult(false, violations, warnings);
        }

        Set<String> forbidden = new LinkedHashSet<>();
        Set<String> tooHigh = new LinkedHashSet<>();
        Set<String> timeBlocked = new LinkedHashSet<>();
        int outOfZone = 0;
        int sampled = 0;

        for (double[][] line : lines) {
            for (double[] pt : GeoJson.sampleLine(line, 12)) {
                sampled++;
                List<ZoneHit> hits = airspaceService.hitTest(pt[0], pt[1]);
                if (hits.isEmpty()) {
                    outOfZone++;
                    continue;
                }
                for (ZoneHit hit : hits) {
                    if (AirspaceZone.FORBIDDEN.equals(hit.zoneType())) {
                        forbidden.add(hit.name() + "(" + hit.zoneCode() + ")");
                    } else if (AirspaceZone.RESTRICTED.equals(hit.zoneType())) {
                        if (hit.maxAlt() != null && p.getMaxAlt() != null
                                && p.getMaxAlt() > hit.maxAlt()) {
                            tooHigh.add(hit.name() + " 限高 " + hit.maxAlt().intValue() + "m");
                        }
                        if (!timeWindowOk(p, hit.zoneCode())) {
                            timeBlocked.add(hit.name());
                        }
                    }
                }
            }
        }

        if (!forbidden.isEmpty()) {
            violations.add("航线穿越禁飞区：" + String.join("、", forbidden));
        }
        if (!tooHigh.isEmpty()) {
            violations.add("超出限飞区高度：" + String.join("、", tooHigh));
        }
        if (!timeBlocked.isEmpty()) {
            violations.add("飞行时段不在限飞区允许时段内：" + String.join("、", timeBlocked));
        }
        if (outOfZone > 0) {
            warnings.add("采样点中有 " + outOfZone + "/" + sampled
                    + " 个不在已登记的空域范围内，请确认是否属于适飞空域");
        }

        violations.addAll(checkPilotAndDevice(p));
        violations.addAll(checkConflict(p));
        return new CheckResult(violations.isEmpty(), violations, warnings);
    }

    /**
     * 人、机、证、空域四项匹配中的前三项。空域在采样点判定里已经查过。
     */
    private List<String> checkPilotAndDevice(FlightPlan p) {
        List<String> out = new ArrayList<>();

        List<Pilot> pilots = pilotMapper.selectList(new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Pilot>()
                .eq(Pilot::getName, p.getPilotName()));
        if (pilots.isEmpty()) {
            out.add("飞手未登记：" + p.getPilotName());
        } else {
            Pilot pilot = pilots.get(0);
            if (!"ACTIVE".equals(pilot.getStatus())) {
                out.add("飞手状态异常：" + pilot.getStatus());
            }
            if (pilot.getExpireDate() != null && pilot.getExpireDate().isBefore(LocalDate.now())) {
                out.add("飞手执照已过期：" + pilot.getLicenseNo()
                        + "（有效期至 " + pilot.getExpireDate() + "）");
            }
            if (p.getPilotLicense() != null && !p.getPilotLicense().isBlank()
                    && !p.getPilotLicense().equals(pilot.getLicenseNo())) {
                out.add("申报的执照号与登记不一致：" + p.getPilotLicense()
                        + " ≠ " + pilot.getLicenseNo());
            }
            if (pilot.getAllowedModels() != null && !pilot.getAllowedModels().isBlank()) {
                UavDevice dev = deviceMapper.selectOne(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<UavDevice>()
                                .eq(UavDevice::getDeviceId, p.getDeviceId()));
                if (dev != null && dev.getModel() != null) {
                    boolean allowed = Arrays.stream(pilot.getAllowedModels().split("[,，]"))
                            .map(String::trim)
                            .anyMatch(m -> m.equalsIgnoreCase(dev.getModel()));
                    if (!allowed) {
                        out.add("执照等级不允许驾驶该机型：" + dev.getModel()
                                + "（可飞 " + pilot.getAllowedModels() + "）");
                    }
                }
            }
        }

        UavDevice device = deviceMapper.selectOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<UavDevice>()
                        .eq(UavDevice::getDeviceId, p.getDeviceId()));
        if (device == null) {
            out.add("设备未登记：" + p.getDeviceId());
        } else if ("DISABLED".equals(device.getStatus())) {
            out.add("设备已停用：" + p.getDeviceId());
        }
        return out;
    }

    /**
     * 限飞区的每日时段限制，HHmm 表示。
     */
    private boolean timeWindowOk(FlightPlan p, String zoneCode) {
        for (AirspaceZone z : airspaceService.activeZones()) {
            if (!z.getZoneCode().equals(zoneCode) || z.getTimeStart() == null
                    || z.getTimeEnd() == null) {
                continue;
            }
            LocalTime s = toLocalTime(p.getStartTime());
            LocalTime e = toLocalTime(p.getEndTime());
            LocalTime zs = LocalTime.of(z.getTimeStart() / 100, z.getTimeStart() % 100);
            LocalTime ze = LocalTime.of(z.getTimeEnd() / 100, z.getTimeEnd() % 100);
            return !s.isBefore(zs) && !e.isAfter(ze);
        }
        return true;
    }

    private LocalTime toLocalTime(long epochMs) {
        return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalTime();
    }

    /**
     * 冲突检测：同设备时间重叠算硬冲突；不同设备航线包围盒相交且时间重叠算软冲突。
     */
    private List<String> checkConflict(FlightPlan p) {
        List<String> out = new ArrayList<>();
        List<FlightPlan> others = planMapper.selectList(new LambdaQueryWrapper<FlightPlan>()
                .in(FlightPlan::getStatus, List.of(FlightPlan.SUBMITTED,
                        FlightPlan.DEPT_APPROVED, FlightPlan.RELEASED))
                .ne(p.getId() != null, FlightPlan::getId, p.getId()));

        double[] myBox;
        try {
            myBox = GeoJson.bbox(GeoJson.parseLines(p.getRouteGeojson()));
        } catch (Exception e) {
            return out;
        }

        for (FlightPlan o : others) {
            boolean timeOverlap = p.getStartTime() < o.getEndTime()
                    && o.getStartTime() < p.getEndTime();
            if (!timeOverlap) {
                continue;
            }
            if (Objects.equals(o.getDeviceId(), p.getDeviceId())) {
                out.add("同一设备在重叠时段已有计划 " + o.getPlanNo()
                        + "（" + o.getStatus() + "）");
                continue;
            }
            try {
                double[] ob = GeoJson.bbox(GeoJson.parseLines(o.getRouteGeojson()));
                if (GeoJson.bboxIntersect(myBox, ob)) {
                    out.add("与计划 " + o.getPlanNo() + " 的航线区域和时间窗重叠，存在冲突风险");
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    // ---------------- 审批流 ----------------

    // 校验不通过时要把校验报告留在库里，前端才能看到为什么被拦；
    // 所以业务异常不回滚，否则这段 update 会被一起撤掉。
    @Transactional(noRollbackFor = BizException.class)
    public FlightPlan submit(long id, String operator) {
        FlightPlan p = get(id);
        requireStatus(p, FlightPlan.DRAFT, "提交");
        CheckResult r = validate(p);
        p.setCheckReport(toJson(r));
        if (!r.passed()) {
            p.setUpdatedAt(LocalDateTime.now());
            planMapper.updateById(p);
            throw new BizException(4001, "校验未通过：" + String.join("；", r.violations()));
        }
        p.setStatus(FlightPlan.SUBMITTED);
        p.setUpdatedAt(LocalDateTime.now());
        planMapper.updateById(p);
        record(id, "SUBMIT", "APPROVE", operator, "提交计划，自动校验通过");
        return p;
    }

    @Transactional
    public FlightPlan deptApprove(long id, String operator, String comment) {
        FlightPlan p = get(id);
        requireStatus(p, FlightPlan.SUBMITTED, "部门审核");
        p.setStatus(FlightPlan.DEPT_APPROVED);
        p.setUpdatedAt(LocalDateTime.now());
        planMapper.updateById(p);
        record(id, "DEPT", "APPROVE", operator, comment);
        return p;
    }

    @Transactional
    public FlightPlan controlApprove(long id, String operator, String comment) {
        FlightPlan p = get(id);
        requireStatus(p, FlightPlan.DEPT_APPROVED, "管制放行");
        p.setStatus(FlightPlan.RELEASED);
        p.setUpdatedAt(LocalDateTime.now());
        planMapper.updateById(p);
        record(id, "CONTROL", "APPROVE", operator, comment);

        Map<String, Object> c = new LinkedHashMap<>();
        c.put("planNo", p.getPlanNo());
        c.put("deviceId", p.getDeviceId());
        c.put("pilotName", p.getPilotName());
        c.put("operator", operator);
        c.put("comment", comment);
        flightLog.append(p.getDeviceId(), "PLAN_RELEASE", c);
        return p;
    }

    @Transactional
    public FlightPlan reject(long id, String operator, String step, String comment) {
        FlightPlan p = get(id);
        if (!FlightPlan.SUBMITTED.equals(p.getStatus())
                && !FlightPlan.DEPT_APPROVED.equals(p.getStatus())) {
            throw new BizException(4002, "当前状态 " + p.getStatus() + " 不能驳回");
        }
        p.setStatus(FlightPlan.REJECTED);
        p.setUpdatedAt(LocalDateTime.now());
        planMapper.updateById(p);
        record(id, step == null ? "DEPT" : step, "REJECT", operator, comment);
        return p;
    }

    private void requireStatus(FlightPlan p, String expect, String action) {
        if (!expect.equals(p.getStatus())) {
            throw new BizException(4003, "当前状态 " + p.getStatus()
                    + " 不允许" + action + "，需要 " + expect);
        }
    }

    private void record(long planId, String step, String action, String operator, String comment) {
        FlightPlanApproval a = new FlightPlanApproval();
        a.setPlanId(planId);
        a.setStep(step);
        a.setAction(action);
        a.setOperator(operator);
        a.setComment(comment);
        a.setCreatedAt(LocalDateTime.now());
        approvalMapper.insert(a);
    }

    private String toJson(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            return "{}";
        }
    }
}
