package com.dongruan.uav.audit;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.dongruan.uav.common.R;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 审计日志查询与导出。审计员只读，导出动作本身再记一条 EXPORT 审计。
 */
@RestController
@RequestMapping("/api/audit")
public class AuditController {

    private final AuditService service;

    public AuditController(AuditService service) {
        this.service = service;
    }

    @GetMapping
    public R<Page<AuditLog>> page(@RequestParam(required = false) String category,
                                  @RequestParam(required = false) String operator,
                                  @RequestParam(required = false) String result,
                                  @RequestParam(defaultValue = "1") long page,
                                  @RequestParam(defaultValue = "20") long size) {
        return R.ok(service.page(category, operator, result, page, size));
    }

    @GetMapping("/summary")
    public R<Map<String, Object>> summary() {
        return R.ok(service.summary());
    }

    /**
     * 导出 CSV。导出即"把审计数据带出系统"，本身必须留痕。
     */
    @GetMapping("/export")
    public void export(@RequestParam(required = false) String category,
                       @RequestParam(required = false) String operator,
                       HttpServletResponse resp) throws IOException {
        String csv = service.exportCsv(category, operator);
        service.record(AuditLog.EXPORT, "导出审计日志", currentUser(),
                category == null ? "全部类别" : category,
                "导出 " + csv.lines().count() + " 行（含表头）",
                null, AuditLog.SUCCESS, null);

        String name = URLEncoder.encode("audit-log.csv", StandardCharsets.UTF_8);
        resp.setContentType("text/csv; charset=UTF-8");
        resp.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + name);
        resp.getWriter().write(csv);
    }

    private String currentUser() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        return a == null ? "anonymous" : String.valueOf(a.getPrincipal());
    }
}
