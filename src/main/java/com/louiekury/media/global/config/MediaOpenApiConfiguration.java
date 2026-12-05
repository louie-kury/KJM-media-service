package com.louiekury.media.global.config;

import com.louiekury.media.upload.adapter.in.web.PublishedMediaController;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.GetMapping;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true")
class MediaOpenApiConfiguration {
    @Bean
    OperationCustomizer mediaReadSecurity() {
        return (operation, handler) -> {
            if (PublishedMediaController.class.equals(handler.getBeanType())
                && handler.hasMethodAnnotation(GetMapping.class)) {
                var bearer = new SecurityRequirement().addList("bearerAuth");
                operation.setSecurity(List.of(bearer, new SecurityRequirement()));
            }
            return operation;
        };
    }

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
