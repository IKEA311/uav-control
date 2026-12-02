package com.dongruan.uav.pilot;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.dongruan.uav.common.BizException;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class PilotService {

    private final PilotMapper mapper;

    public PilotService(PilotMapper mapper) {
        this.mapper = mapper;
    }

    public List<Pilot> list() {
        return mapper.selectList(new LambdaQueryWrapper<Pilot>().orderByAsc(Pilot::getName));
    }

    public Pilot byName(String name) {
        List<Pilot> list = mapper.selectList(new LambdaQueryWrapper<Pilot>()
                .eq(Pilot::getName, name));
        return list.isEmpty() ? null : list.get(0);
    }

    public Pilot create(Pilot p) {
        if (p.getName() == null || p.getName().isBlank()) {
            throw new BizException("飞手姓名不能为空");
        }
        // 执照号在库里是 NOT NULL，不拦就会抛数据库异常、前端只能看到 500
        if (p.getLicenseNo() == null || p.getLicenseNo().isBlank()) {
            throw new BizException("执照号不能为空");
        }
        if (byName(p.getName()) != null) {
            throw new BizException("飞手已存在：" + p.getName());
        }
        if (p.getStatus() == null) {
            p.setStatus("ACTIVE");
        }
        mapper.insert(p);
        return p;
    }

    /**
     * 证照到期预警：90 天内到期或已过期的列出来。
     */
    public List<Map<String, Object>> expiring(int days) {
        LocalDate limit = LocalDate.now().plusDays(days);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Pilot p : list()) {
            if (p.getExpireDate() == null || p.getExpireDate().isAfter(limit)) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.getName());
            m.put("licenseNo", p.getLicenseNo());
            m.put("expireDate", p.getExpireDate().toString());
            m.put("expired", p.getExpireDate().isBefore(LocalDate.now()));
            m.put("daysLeft", java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), p.getExpireDate()));
            out.add(m);
        }
        return out;
    }
}
