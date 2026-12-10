package com.dongruan.uav.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenAPI 3 文档。接口清单以 /v3/api-docs 为准，交互页在 /swagger-ui.html。
 *
 * <p>管理接口统一走 Bearer JWT；设备侧三个接口（遥测上报、拉取指令、指令回执）
 * 不带 JWT，靠 X-Device-Id 声明设备身份，在文档里单独标注。
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class OpenApiConfig {

    private static final String SCHEME = "bearerAuth";

    @Bean
    public OpenAPI uavOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("无人机管控系统 API")
                        .version("0.1.0")
                        .description("""
                                基于 Spring Boot 3 与 AES-256-GCM 的无人机管控系统。

                                链路约定：遥测与指令报文布局为 seq(8) | ts(8) | nonce(12) | ciphertext+tag，
                                AAD = deviceId || seq || ts，密钥由根密钥经 HKDF 按设备派生（一机一密）。

                                设备侧接口（/api/telemetry/ingest、/api/commands/pending、/api/commands/{no}/ack）
                                不使用 JWT，需带 X-Device-Id 与 X-Key-Version 请求头。""")
                        .contact(new Contact().name("毕业设计：基于 Spring Boot 和 AES 的无人机管控系统"))
                        .license(new License().name("毕业设计演示用途")))
                .addSecurityItem(new SecurityRequirement().addList(SCHEME))
                .components(new Components().addSecuritySchemes(SCHEME,
                        new SecurityScheme()
                                .name(SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")));
    }
}
