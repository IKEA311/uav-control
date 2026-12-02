package com.dongruan.uav.airspace;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.common.BizException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class AirspaceService {

    private static final Logger log = LoggerFactory.getLogger(AirspaceService.class);
    private static final long CACHE_TTL_MS = 60_000L;

    private final AirspaceZoneMapper mapper;

    /**
     * 空域多边形解析结果缓存。
     * 每条遥测都要做点面判定，如果每次都查库 + 重新解析 GeoJSON，100 msg/s 就把 CPU 吃满了。
     */
    private volatile List<ZoneView> cache;
    private volatile long cacheAt;

    public AirspaceService(AirspaceZoneMapper mapper) {
        this.mapper = mapper;
    }

    private record ZoneView(AirspaceZone zone, List<List<double[][]>> polys) {
    }

    private List<ZoneView> views() {
        List<ZoneView> c = cache;
        if (c != null && System.currentTimeMillis() - cacheAt < CACHE_TTL_MS) {
            return c;
        }
        synchronized (this) {
            if (cache != null && System.currentTimeMillis() - cacheAt < CACHE_TTL_MS) {
                return cache;
            }
            List<ZoneView> built = new ArrayList<>();
            for (AirspaceZone z : list()) {
                try {
                    built.add(new ZoneView(z, GeoJson.parsePolygons(z.getGeojson())));
                } catch (Exception e) {
                    log.warn("空域 {} 解析失败，跳过：{}", z.getZoneCode(), e.getMessage());
                }
            }
            cache = built;
            cacheAt = System.currentTimeMillis();
            return built;
        }
    }

    private void invalidate() {
        cache = null;
    }

    public List<AirspaceZone> list() {
        return mapper.selectList(new LambdaQueryWrapper<AirspaceZone>()
                .eq(AirspaceZone::getStatus, "ACTIVE")
                .orderByAsc(AirspaceZone::getZoneCode));
    }

    public AirspaceZone create(AirspaceZone zone) {
        if (zone.getZoneCode() == null || zone.getZoneCode().isBlank()) {
            throw new BizException("空域编号不能为空");
        }
        if (zone.getGeojson() == null || zone.getGeojson().isBlank()) {
            throw new BizException("空域范围（GeoJSON）不能为空");
        }
        // 先解析一遍，格式不对直接拒绝，别等到审批时才发现
        GeoJson.parsePolygons(zone.getGeojson());
        Long dup = mapper.selectCount(new LambdaQueryWrapper<AirspaceZone>()
                .eq(AirspaceZone::getZoneCode, zone.getZoneCode()));
        if (dup != null && dup > 0) {
            throw new BizException("空域编号已存在：" + zone.getZoneCode());
        }
        zone.setVersion(1);
        zone.setStatus("ACTIVE");
        zone.setCreatedAt(LocalDateTime.now());
        mapper.insert(zone);
        invalidate();
        return zone;
    }

    /**
     * 查询一个点命中的所有空域，禁飞区排在最前。
     */
    public List<ZoneHit> hitTest(double lng, double lat) {
        List<ZoneHit> hits = new ArrayList<>();
        for (ZoneView v : views()) {
            for (List<double[][]> poly : v.polys()) {
                if (GeoJson.contains(poly, lng, lat)) {
                    hits.add(new ZoneHit(v.zone().getZoneCode(), v.zone().getName(),
                            v.zone().getZoneType(), v.zone().getMaxAlt()));
                    break;
                }
            }
        }
        hits.sort((a, b) -> rank(a.zoneType()) - rank(b.zoneType()));
        return hits;
    }

    private int rank(String type) {
        return switch (type) {
            case AirspaceZone.FORBIDDEN -> 0;
            case AirspaceZone.RESTRICTED -> 1;
            default -> 2;
        };
    }

    public List<AirspaceZone> activeZones() {
        return list();
    }
}
