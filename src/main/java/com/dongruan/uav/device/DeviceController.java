package com.dongruan.uav.device;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dongruan.uav.audit.Audited;
import com.dongruan.uav.common.R;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/devices")
public class DeviceController {

    private final DeviceService service;

    public DeviceController(DeviceService service) {
        this.service = service;
    }

    @GetMapping
    public R<Page<UavDevice>> page(@RequestParam(defaultValue = "1") long page,
                                   @RequestParam(defaultValue = "10") long size,
                                   @RequestParam(required = false) String keyword) {
        return R.ok(service.page(page, size, keyword));
    }

    @Audited(action = "设备新增")
    @PostMapping
    public R<UavDevice> create(@RequestBody UavDevice device) {
        return R.ok(service.save(device));
    }

    @GetMapping("/by-phone")
    public R<List<UavDevice>> byPhone(@RequestParam String phone) {
        return R.ok(service.byPhone(phone));
    }

    @GetMapping("/{deviceId}/keys")
    public R<List<KeyRegistry>> keys(@PathVariable String deviceId) {
        return R.ok(service.keyHistory(deviceId));
    }

    @Audited(action = "密钥轮换")
    @PostMapping("/{deviceId}/rotate")
    public R<KeyRegistry> rotate(@PathVariable String deviceId) {
        return R.ok(service.rotate(deviceId));
    }
}
