package com.dongruan.uav.flightlog;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.common.BizException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 飞行日志哈希链。
 *
 * <p>全局单链，seq 从 1 连续递增。每条记录的 curr_hash 把「本条内容 + 上一条哈希」一起算进去，
 * 所以改动任意一条、删除任意一条、插入任意一条，都会让后面所有记录的 prev_hash 对不上。
 * 校验时从头重算一遍，第一处不一致的位置直接报出来。
 *
 * <p>写入用进程内锁串行化：seq 必须严格连续，并发写入靠锁保证。
 * 单机部署足够；集群部署需要换成数据库行锁或分布式锁。
 */
@Service
public class FlightLogService {

    private static final Logger log = LoggerFactory.getLogger(FlightLogService.class);

    /** 创世哈希：链首的 prev_hash。 */
    public static final String GENESIS = "0".repeat(64);

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final FlightLogMapper mapper;
    private final ObjectMapper json = new ObjectMapper();
    private final Object lock = new Object();

    public FlightLogService(FlightLogMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * 追加一条日志。返回落库后的记录（含哈希）。
     */
    public FlightLog append(String deviceId, String eventType, Map<String, Object> content) {
        if (eventType == null || eventType.isBlank()) {
            throw new BizException("日志事件类型不能为空");
        }
        String body = toJson(content);
        String dev = deviceId == null || deviceId.isBlank() ? "-" : deviceId;

        synchronized (lock) {
            FlightLog last = mapper.selectOne(new LambdaQueryWrapper<FlightLog>()
                    .orderByDesc(FlightLog::getSeq).last("limit 1"));
            long seq = last == null ? 1L : last.getSeq() + 1;
            String prev = last == null ? GENESIS : last.getCurrHash();
            long ts = System.currentTimeMillis();
            String hash = sha256(seq, ts, dev, eventType, body, prev);

            FlightLog l = new FlightLog();
            l.setLogNo("FL" + LocalDateTime.now().format(NO_FMT) + "-" + seq);
            l.setSeq(seq);
            l.setTs(ts);
            l.setDeviceId(dev);
            l.setEventType(eventType);
            l.setContent(body);
            l.setPrevHash(prev);
            l.setCurrHash(hash);
            l.setCreatedAt(LocalDateTime.now());
            mapper.insert(l);
            return l;
        }
    }

    public List<FlightLog> list(String deviceId, String eventType, int limit) {
        LambdaQueryWrapper<FlightLog> q = new LambdaQueryWrapper<>();
        if (deviceId != null && !deviceId.isBlank()) {
            q.eq(FlightLog::getDeviceId, deviceId);
        }
        if (eventType != null && !eventType.isBlank()) {
            q.eq(FlightLog::getEventType, eventType);
        }
        q.orderByDesc(FlightLog::getSeq).last("limit " + Math.min(Math.max(limit, 1), 500));
        return mapper.selectList(q);
    }

    /**
     * 整链校验。返回 ok / 总数 / 链头哈希；不通过时给出第一处断点的序号、日志号与原因。
     */
    public Map<String, Object> verify() {
        List<FlightLog> all = mapper.selectList(new LambdaQueryWrapper<FlightLog>()
                .orderByAsc(FlightLog::getSeq));

        String expectPrev = GENESIS;
        long expectSeq = 1L;
        for (FlightLog l : all) {
            if (!Objects.equals(l.getSeq(), expectSeq)) {
                return broken(l, "序号不连续：期望 " + expectSeq + "，实际 " + l.getSeq()
                        + "（中间有记录被删除或插入）");
            }
            if (!expectPrev.equals(l.getPrevHash())) {
                return broken(l, "prev_hash 与上一条的 curr_hash 不一致（链被截断或替换）");
            }
            String recomputed = sha256(l.getSeq(), l.getTs(), l.getDeviceId(),
                    l.getEventType(), l.getContent(), l.getPrevHash());
            if (!recomputed.equals(l.getCurrHash())) {
                return broken(l, "本条内容与哈希不匹配（记录被篡改）");
            }
            expectPrev = l.getCurrHash();
            expectSeq++;
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("total", all.size());
        m.put("head", expectPrev);
        m.put("message", all.isEmpty() ? "链为空" : "全链校验通过");
        return m;
    }

    private Map<String, Object> broken(FlightLog l, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("total", mapper.selectCount(null));
        m.put("brokenSeq", l.getSeq());
        m.put("brokenLogNo", l.getLogNo());
        m.put("brokenDevice", l.getDeviceId());
        m.put("message", "第 " + l.getSeq() + " 条（" + l.getLogNo() + "）校验失败：" + reason);
        log.warn("[flight-log] chain broken at seq={} : {}", l.getSeq(), reason);
        return m;
    }

    private String toJson(Map<String, Object> content) {
        try {
            return json.writeValueAsString(content == null ? Map.of() : content);
        } catch (Exception e) {
            return "{\"error\":\"content serialize failed\"}";
        }
    }

    /**
     * 哈希口径：seq|ts|deviceId|eventType|content|prevHash。
     * 参与计算的字段与落库字段一一对应，校验时才能原样重算。
     */
    private String sha256(long seq, long ts, String deviceId, String eventType,
                          String content, String prevHash) {
        String raw = seq + "|" + ts + "|" + deviceId + "|" + eventType + "|" + content + "|" + prevHash;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new BizException("哈希计算失败：" + e.getMessage());
        }
    }
}
