package com.dongruan.uav.telemetry;

import com.dongruan.uav.airspace.AirspaceService;
import com.dongruan.uav.airspace.ZoneHit;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * 实时推送的批量聚合（报告难点五：多机并发下的实时推送）。
 *
 * <p>100 台设备以 1 Hz 上报即每秒 100 条报文，逐条推送会让浏览器每秒渲染 100 次。
 * 这里按 200 毫秒时间片把报文攒成一批，按所在空域分组后一次推出去：
 * 前端一个时间片只收一帧、只渲染一次，标记按节流更新。
 *
 * <p>分组按空域而不是按设备，是因为管制侧关心的是「这片空域里现在有谁」。
 */
@Component
public class TelemetryPushAggregator {

    private static final Logger log = LoggerFactory.getLogger(TelemetryPushAggregator.class);
    private static final String NO_ZONE = "NONE";

    private final TelemetryWebSocketHandler ws;
    private final AirspaceService airspace;
    private final ObjectMapper json = new ObjectMapper();
    private final Queue<Map<String, Object>> buffer = new ConcurrentLinkedQueue<>();

    public TelemetryPushAggregator(TelemetryWebSocketHandler ws, AirspaceService airspace) {
        this.ws = ws;
        this.airspace = airspace;
    }

    /** 上报入口把一条已解密的报文交给聚合器，不直接推。 */
    public void offer(Map<String, Object> push) {
        buffer.add(push);
    }

    @Scheduled(fixedDelay = 200L)
    public void flush() {
        if (buffer.isEmpty()) {
            return;
        }
        Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
        Map<String, Object> item;
        while ((item = buffer.poll()) != null) {
            groups.computeIfAbsent(zoneOf(item), k -> new ArrayList<>()).add(item);
        }

        List<Map<String, Object>> out = new ArrayList<>(groups.size());
        int count = 0;
        for (Map.Entry<String, List<Map<String, Object>>> e : groups.entrySet()) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("zone", e.getKey());
            g.put("items", e.getValue());
            out.add(g);
            count += e.getValue().size();
        }
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "telemetry");
        frame.put("ts", System.currentTimeMillis());
        frame.put("count", count);
        frame.put("groups", out);
        try {
            ws.broadcast(json.writeValueAsString(frame));
        } catch (Exception e) {
            log.warn("push frame failed: {}", e.getMessage());
        }
    }

    private String zoneOf(Map<String, Object> item) {
        Object lng = item.get("lng");
        Object lat = item.get("lat");
        if (!(lng instanceof Number n1) || !(lat instanceof Number n2)) {
            return NO_ZONE;
        }
        List<ZoneHit> hits = airspace.hitTest(n1.doubleValue(), n2.doubleValue());
        return hits.isEmpty() ? NO_ZONE : hits.get(0).zoneCode();
    }
}
