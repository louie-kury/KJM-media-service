package com.louiekury.media.global.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("dev")
class MediaOpenApiConfiguration {
    @Bean
    OpenAPI mediaOpenApi(@Value("${media.web.gateway-base-url}") String gatewayBaseUrl) {
        var gateway = new Server().url(gatewayBaseUrl.replaceFirst("/+$", "") + "/media-service");
        var bearerAuth = new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT");
        return new OpenAPI()
            .info(new Info().title("Media API"))
            .servers(List.of(gateway))
            .components(new Components().addSecuritySchemes("bearerAuth", bearerAuth));
    }
}
