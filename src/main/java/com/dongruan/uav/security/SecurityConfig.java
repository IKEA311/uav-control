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
 * 三类角色的接口级权限，规则集中在这里，方法上不再挂 @PreAuthorize，
 * 避免同一件事两处各写一遍、改一处漏一处。
 *
 * <pre>
 * 能力                             ADMIN  MANAGER  USER
 * 设备台账新增、密钥轮换             ✓      ✓       —
 * 飞手建档、空域维护                 ✓      ✓       —
 * 飞行计划新建与提交                 ✓      ✓       ✓
 * 计划审核、管制放行、驳回           ✓      ✓       —
 * 指令下发、告警处置                 ✓      ✓       ✓
 * 告警规则启停                       ✓      ✓       —
 * 审计日志                           ✓      ✓       —
 * 密钥生命周期、运行指标             ✓      —       —
 * </pre>
 *
 * <p>分档依据是「谁能改台账、谁能查岗、谁能动密钥」：
 * 员工负责干活（飞、发指令、确认告警），管理员负责维护台账与审批，
 * 超级管理员额外握着密钥与运行指标——这两样出事就是全局性的，不往下放。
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
                .requestMatchers(HttpMethod.POST, "/api/telemetry/ingest").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/commands/pending").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/commands/*/ack").permitAll()

                // 超管专属：密钥生命周期、运行指标
                .requestMatchers("/api/keys/**").hasRole("ADMIN")
                .requestMatchers("/api/metrics/**").hasRole("ADMIN")
                .requestMatchers("/actuator/**").hasRole("ADMIN")

                // 审计：超管与管理员可查（老板要查岗），员工看不到
                .requestMatchers("/api/audit/**").hasAnyRole("ADMIN", "MANAGER")

                // 台账维护：设备新增与密钥轮换、飞手建档、空域维护
                .requestMatchers(HttpMethod.POST, "/api/devices").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.POST, "/api/devices/*/rotate").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.POST, "/api/pilots").hasAnyRole("ADMIN", "MANAGER")
                .requestMatchers(HttpMethod.POST, "/api/airspaces").hasAnyRole("ADMIN", "MANAGER")

                // 告警规则启停属于策略调整，员工不动
                .requestMatchers(HttpMethod.POST, "/api/alerts/rules/*/toggle")
                        .hasAnyRole("ADMIN", "MANAGER")

                // 计划审批：员工只能提交自己的计划，不能审
                .requestMatchers(HttpMethod.POST,
                        "/api/plans/*/dept-approve",
                        "/api/plans/*/control-approve",
                        "/api/plans/*/reject").hasAnyRole("ADMIN", "MANAGER")

                // 其余业务接口：登录即可
                .anyRequest().authenticated())
            .headers(h -> h.frameOptions(f -> f.disable()))
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
