package com.dongruan.uav.flightlog;

import com.dongruan.uav.common.R;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 飞行日志查询与整链校验。日志只读，不提供修改与删除接口。
 */
@RestController
@RequestMapping("/api/logs")
public class FlightLogController {

    private final FlightLogService service;

    public FlightLogController(FlightLogService service) {
        this.service = service;
    }

    @GetMapping
    public R<List<FlightLog>> list(@RequestParam(required = false) String deviceId,
                                   @RequestParam(required = false) String eventType,
                                   @RequestParam(defaultValue = "100") int limit) {
        return R.ok(service.list(deviceId, eventType, limit));
    }

    /** 整链校验，返回第一处断点。 */
    @GetMapping("/verify")
    public R<Map<String, Object>> verify() {
        return R.ok(service.verify());
    }
}
