package com.dongruan.uav.audit;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计日志读写。
 *
 * <p>写入口只有一个 {@link #record}，读只有分页查询与导出。
 * 没有更新和删除方法——审计日志一旦写进去就不该能被改。
 */
@Service
public class AuditService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final AuditLogMapper mapper;

    public AuditService(AuditLogMapper mapper) {
        this.mapper = mapper;
    }

    public void record(String category, String action, String operator, String target,
                       String detail, String ip, String result, Long costMs) {
        AuditLog l = new AuditLog();
        l.setLogNo("AU" + LocalDateTime.now().format(NO_FMT));
        l.setCategory(category);
        l.setAction(action);
        l.setOperator(operator);
        l.setTarget(trim(target, 120));
        l.setDetail(trim(detail, 500));
        l.setIp(ip);
        l.setResult(result);
        l.setCostMs(costMs);
        l.setCreatedAt(LocalDateTime.now());
        mapper.insert(l);
    }

    public Page<AuditLog> page(String category, String operator, String result,
                               long page, long size) {
        LambdaQueryWrapper<AuditLog> q = new LambdaQueryWrapper<>();
        if (category != null && !category.isBlank()) {
            q.eq(AuditLog::getCategory, category);
        }
        if (operator != null && !operator.isBlank()) {
            q.like(AuditLog::getOperator, operator);
        }
        if (result != null && !result.isBlank()) {
            q.eq(AuditLog::getResult, result);
        }
        q.orderByDesc(AuditLog::getId);
        return mapper.selectPage(new Page<>(page, Math.min(size, 200)), q);
    }

    /**
     * 按类别汇总条数，给审计页顶部的概览卡片用。
     */
    public Map<String, Object> summary() {
        Map<String, Object> m = new LinkedHashMap<>();
        long total = mapper.selectCount(null);
        m.put("total", total);
        Map<String, Long> byCategory = new LinkedHashMap<>();
        for (String c : List.of(AuditLog.LOGIN, AuditLog.OPERATION, AuditLog.COMMAND,
                AuditLog.DECRYPT, AuditLog.EXPORT)) {
            byCategory.put(c, mapper.selectCount(new LambdaQueryWrapper<AuditLog>()
                    .eq(AuditLog::getCategory, c)));
        }
        m.put("byCategory", byCategory);
        m.put("fail", mapper.selectCount(new LambdaQueryWrapper<AuditLog>()
                .eq(AuditLog::getResult, AuditLog.FAIL)));
        return m;
    }

    /**
     * 导出 CSV（带 BOM，Excel 直接打开不乱码）。导出条数上限 5000。
     */
    public String exportCsv(String category, String operator) {
        LambdaQueryWrapper<AuditLog> q = new LambdaQueryWrapper<>();
        if (category != null && !category.isBlank()) {
            q.eq(AuditLog::getCategory, category);
        }
        if (operator != null && !operator.isBlank()) {
            q.like(AuditLog::getOperator, operator);
        }
        q.orderByDesc(AuditLog::getId).last("limit 5000");
        List<AuditLog> list = mapper.selectList(q);

        StringBuilder sb = new StringBuilder("\uFEFF");
        sb.append("日志号,类别,动作,操作人,对象,详情,IP,结果,耗时ms,时间\n");
        for (AuditLog l : list) {
            sb.append(csv(l.getLogNo())).append(',')
              .append(csv(l.getCategory())).append(',')
              .append(csv(l.getAction())).append(',')
              .append(csv(l.getOperator())).append(',')
              .append(csv(l.getTarget())).append(',')
              .append(csv(l.getDetail())).append(',')
              .append(csv(l.getIp())).append(',')
              .append(csv(l.getResult())).append(',')
              .append(l.getCostMs() == null ? "" : l.getCostMs()).append(',')
              .append(l.getCreatedAt() == null ? "" : l.getCreatedAt()).append('\n');
        }
        return sb.toString();
    }

    private String csv(String v) {
        if (v == null) {
            return "";
        }
        String s = v.replace("\"", "\"\"");
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s + "\"";
        }
        return s;
    }

    private String trim(String v, int max) {
        if (v == null) {
            return null;
        }
        return v.length() <= max ? v : v.substring(0, max);
    }
}
