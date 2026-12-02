package com.dongruan.uav.security;

import com.dongruan.uav.audit.AuditLog;
import com.dongruan.uav.audit.AuditService;
import com.dongruan.uav.common.BizException;
import com.dongruan.uav.common.R;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@Validated
public class AuthController {

    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    private final JwtUtil jwtUtil;
    private final AuditService audit;

    public AuthController(JdbcTemplate jdbc, PasswordEncoder encoder, JwtUtil jwtUtil,
                          AuditService audit) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.jwtUtil = jwtUtil;
        this.audit = audit;
    }

    public record LoginReq(@NotBlank String username, @NotBlank String password) {
    }

    @PostMapping("/login")
    public R<Map<String, Object>> login(@RequestBody @Valid LoginReq req) {
        var rows = jdbc.queryForList(
                "select username, password, role, real_name from sys_user where username = ?",
                req.username());
        if (rows.isEmpty()) {
            audit.record(AuditLog.LOGIN, "登录", req.username(), "-",
                    "用户不存在", null, AuditLog.FAIL, null);
            throw new BizException(401, "用户名或密码错误");
        }
        var row = rows.get(0);
        String hash = (String) row.get("PASSWORD");
        if (hash == null) {
            hash = (String) row.get("password");
        }
        if (!encoder.matches(req.password(), hash)) {
            audit.record(AuditLog.LOGIN, "登录", req.username(), "-",
                    "口令错误", null, AuditLog.FAIL, null);
            throw new BizException(401, "用户名或密码错误");
        }
        String role = (String) row.get("ROLE");
        if (role == null) {
            role = (String) row.get("role");
        }
        String realName = (String) row.get("REAL_NAME");
        if (realName == null) {
            realName = (String) row.get("real_name");
        }
        audit.record(AuditLog.LOGIN, "登录", req.username(), role,
                "登录成功", null, AuditLog.SUCCESS, null);
        String token = jwtUtil.issue(req.username(), role, realName);
        return R.ok(Map.of("token", token, "role", role, "realName", realName == null ? "" : realName));
    }
}
