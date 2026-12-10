package com.dongruan.uav.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * 五类角色的接口级权限，规则集中在这里，方法上不再挂 @PreAuthorize，
 * 避免同一件事两处各写一遍、改一处漏一处。
 *
 * <pre>
 * 能力                        ADMIN  DISPATCHER  PILOT  DEVICE_ADMIN  AUDITOR
 * 密钥生命周期、运行指标        ✓        —         —         —           —
 * 设备台账、飞手建档、空域维护   ✓        —         —         ✓           —
 * 计划审核、管制放行、驳回       ✓        ✓         —         —           —
 * 告警规则启停                  ✓        ✓         —         —           —
 * 计划新建与提交                ✓        ✓         ✓         —           —
 * 指令下发、告警处置             ✓        ✓         ✓         —           —
 * 审计查询与导出、日志链校验     ✓        —         —         —           ✓
 * </pre>
 *
 * <p>分档依据是职责分离：设备管理员管台账，调度员管放行与策略，飞手管执行，
 * 审计员只读且能看到全部留痕，系统管理员握着密钥与运行指标。
 * 审计员不可写——审计日志本身要能作为证据，写权限只会削弱它的可信度。
 */
@Configuration
@EnableMethodSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;

    public SecurityConfig(JwtAuthFilter jwtAuthFilter) {
        this.jwtAuthFilter = jwtAuthFilter;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.csrf(csrf -> csrf.disable())
            .cors(cors -> {})
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // 静态资源与控制台
                .requestMatchers("/", "/index.html", "/stats.html", "/app.html", "/app.css", "/app.js",
                        "/favicon.ico", "/vendor/**", "/h2/**").permitAll()
                // OpenAPI 文档：接口清单与交互页不需要登录，便于对照报告核对接口
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .requestMatchers("/ws/**").permitAll()
                .requestMatchers("/api/auth/login").permitAll()
                .requestMatchers("/actuator/health").permitAll()

                // 设备侧通道：遥测上报、拉取指令、回执。不带 JWT，
                // 靠 X-Device-Id 头做设备身份校验，服务端再核对指令归属。
                .requestMatchers(HttpMethod.POST, "/api/telemetry/ingest",
                        "/api/telemetry/ingest-batch").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/commands/pending").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/commands/*/ack").permitAll()

                // 系统管理员专属：密钥生命周期、运行指标
                .requestMatchers("/api/keys/**").hasRole("ADMIN")
                .requestMatchers("/api/metrics/**").hasRole("ADMIN")
                .requestMatchers("/actuator/**").hasRole("ADMIN")

                // 审计：管理员与审计员可查，审计员只读
                .requestMatchers("/api/audit/**").hasAnyRole("ADMIN", "AUDITOR")
                .requestMatchers("/api/logs/**").hasAnyRole("ADMIN", "AUDITOR")

                // 台账维护：设备新增与密钥轮换、飞手建档、空域维护
                .requestMatchers(HttpMethod.POST, "/api/devices").hasAnyRole("ADMIN", "DEVICE_ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/devices/*/rotate").hasAnyRole("ADMIN", "DEVICE_ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/pilots").hasAnyRole("ADMIN", "DEVICE_ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/airspaces").hasAnyRole("ADMIN", "DEVICE_ADMIN")

                // 告警规则启停属于策略调整，由调度侧负责
                .requestMatchers(HttpMethod.POST, "/api/alerts/rules/**").hasAnyRole("ADMIN", "DISPATCHER")

                // 计划审批：飞手只能提交自己的计划，不能审
                .requestMatchers(HttpMethod.POST,
                        "/api/plans/*/dept-approve",
                        "/api/plans/*/control-approve",
                        "/api/plans/*/reject").hasAnyRole("ADMIN", "DISPATCHER")

                // 计划申报与执行动作：一线角色，设备管理员只管台账不碰飞行活动
                .requestMatchers(HttpMethod.POST, "/api/plans", "/api/plans/validate",
                        "/api/plans/*/submit").hasAnyRole("ADMIN", "DISPATCHER", "PILOT")
                .requestMatchers(HttpMethod.POST, "/api/commands").hasAnyRole("ADMIN", "DISPATCHER", "PILOT")
                .requestMatchers(HttpMethod.POST, "/api/alerts/*/ack", "/api/alerts/*/close")
                        .hasAnyRole("ADMIN", "DISPATCHER", "PILOT")

                // 其余写操作：审计员一律不可写
                .requestMatchers(HttpMethod.POST, "/api/**")
                        .hasAnyRole("ADMIN", "DISPATCHER", "PILOT", "DEVICE_ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/**")
                        .hasAnyRole("ADMIN", "DISPATCHER", "PILOT", "DEVICE_ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/**")
                        .hasAnyRole("ADMIN", "DISPATCHER", "PILOT", "DEVICE_ADMIN")

                // 其余读接口：登录即可
                .anyRequest().authenticated())
            .headers(h -> h.frameOptions(f -> f.disable()))
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
