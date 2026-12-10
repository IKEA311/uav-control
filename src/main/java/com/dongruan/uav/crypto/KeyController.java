package com.dongruan.uav.crypto;

import com.dongruan.uav.audit.Audited;
import com.dongruan.uav.common.R;
import com.dongruan.uav.device.KeyRegistry;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 密钥生命周期接口。只有系统管理员能动（SecurityConfig 里 /api/keys/** 限 ADMIN）。
 */
@RestController
@RequestMapping("/api/keys")
public class KeyController {

    private final KeyLifecycleService service;
    private final KeyStoreService keyStore;

    public KeyController(KeyLifecycleService service, KeyStoreService keyStore) {
        this.service = service;
        this.keyStore = keyStore;
    }

    /** 密钥托管载体：KeyStore 类型、文件路径、条目数与别名清单。 */
    @GetMapping("/keystore")
    public R<Map<String, Object>> keystore() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", keyStore.type());
        m.put("path", keyStore.path());
        m.put("entries", keyStore.size());
        m.put("aliases", keyStore.aliases());
        return R.ok(m);
    }

    /** 密钥现状：版本、状态、各版本下的密文条数、重加密任务。 */
    @GetMapping("/{deviceId}")
    public R<Map<String, Object>> status(@PathVariable String deviceId) {
        return R.ok(service.status(deviceId));
    }

    @Audited(action = "密钥轮换")
    @PostMapping("/{deviceId}/rotate")
    public R<KeyRegistry> rotate(@PathVariable String deviceId) {
        return R.ok(service.rotate(deviceId));
    }

    /** 吊销指定版本。当前在用版本不允许直接吊销，先轮换。 */
    @Audited(action = "密钥吊销")
    @PostMapping("/{deviceId}/revoke")
    public R<KeyRegistry> revoke(@PathVariable String deviceId,
                                 @RequestParam int version,
                                 @RequestParam(required = false) String reason) {
        return R.ok(service.revoke(deviceId, version, reason, currentUser()));
    }

    /** 把旧版本的历史遥测重加密到当前在用版本，后台分批执行。 */
    @Audited(action = "历史数据重加密")
    @PostMapping("/{deviceId}/reencrypt")
    public R<KeyTask> reencrypt(@PathVariable String deviceId,
                                @RequestParam int fromVersion) {
        return R.ok(service.reencrypt(deviceId, fromVersion));
    }

    @GetMapping("/{deviceId}/tasks")
    public R<List<KeyTask>> tasks(@PathVariable String deviceId) {
        return R.ok(service.tasks(deviceId));
    }

    private String currentUser() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? "anonymous" : String.valueOf(a.getPrincipal());
    }
}
