package com.dongruan.uav.command;

import com.dongruan.uav.common.BizException;
import com.dongruan.uav.common.R;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 指令下发与遥控接口。
 *
 * <p>管理侧（下发/查询）走 JWT；设备侧（拉取/回执）不带 JWT，
 * 改用 X-Device-Id 头做设备身份校验，服务端会核对它与指令的 device_id 是否一致。
 */
@RestController
@RequestMapping("/api/commands")
public class CommandController {

    private final CommandService service;

    public CommandController(CommandService service) {
        this.service = service;
    }

    /** 下发指令。 */
    @PostMapping
    public R<FlightCommand> issue(@RequestBody CommandService.IssueReq req) {
        // 审计已下沉到 CommandService，人工下发与自动返航走同一条留痕路径
        return R.ok(service.issue(req, currentUser()));
    }

    /** 指令列表。 */
    @GetMapping
    public R<List<FlightCommand>> list(@RequestParam(required = false) String deviceId,
                                       @RequestParam(required = false) String status) {
        return R.ok(service.list(deviceId, status));
    }

    /** 指令详情 + 审计轨迹。 */
    @GetMapping("/{commandNo}")
    public R<Map<String, Object>> detail(@PathVariable String commandNo) {
        return R.ok(service.detail(commandNo));
    }

    /** 设备拉取待执行指令。 */
    @GetMapping("/pending")
    public R<List<Map<String, Object>>> pending(@RequestHeader(value = "X-Device-Id", required = false) String deviceId) {
        return R.ok(service.pending(deviceId));
    }

    public record AckReq(Integer code, String msg) {
    }

    /** 设备回执。 */
    @PostMapping("/{commandNo}/ack")
    public R<FlightCommand> ack(@PathVariable String commandNo,
                                @RequestHeader(value = "X-Device-Id", required = false) String deviceId,
                                @RequestBody(required = false) AckReq req) {
        if (deviceId == null || deviceId.isBlank()) {
            throw new BizException(4005, "缺少 X-Device-Id 请求头，无法确认设备身份");
        }
        int code = req == null || req.code() == null ? 0 : req.code();
        String msg = req == null ? "" : req.msg();
        return R.ok(service.ack(commandNo, deviceId, code, msg));
    }

    private String currentUser() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? "anonymous" : String.valueOf(a.getPrincipal());
    }
}
