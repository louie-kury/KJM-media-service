package com.louiekury.media.global.config;

import com.louiekury.media.global.adapter.in.web.security.GatewayIdentityFilter;
import com.louiekury.media.global.adapter.in.web.security.GatewayIdentityVerifier;
import com.louiekury.media.global.adapter.in.web.security.GatewayPetPhotoFilter;
import com.louiekury.media.global.adapter.in.web.security.GatewayPostAttachmentFilter;
import com.louiekury.media.global.adapter.in.web.security.GatewayProfilePhotoFilter;
import jakarta.servlet.DispatcherType;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class GatewayIdentityConfiguration {
    @Bean
    FilterRegistrationBean<GatewayIdentityFilter> gatewayIdentityFilter(
        @Value("${media.security.internal-token-secret:}") String secret
    ) {
        var verifier = new GatewayIdentityVerifier(secret, Clock.systemUTC());
        var registration = new FilterRegistrationBean<>(new GatewayIdentityFilter(verifier));
        registration.addUrlPatterns(GatewayIdentityFilter.UPLOAD_PATH, GatewayIdentityFilter.UPLOAD_PATH + "/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return registration;
    }

    @Bean
    FilterRegistrationBean<GatewayProfilePhotoFilter> gatewayProfilePhotoFilter(
        @Value("${media.security.member-profile-token-secret:}") String secret
    ) {
        var registration = new FilterRegistrationBean<>(new GatewayProfilePhotoFilter(secret, Clock.systemUTC()));
        registration.addUrlPatterns(GatewayProfilePhotoFilter.PATH + "/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return registration;
    }

    @Bean
    FilterRegistrationBean<GatewayPetPhotoFilter> gatewayPetPhotoFilter(
        @Value("${media.security.pet-profile-token-secret:}") String secret
    ) {
        var registration = new FilterRegistrationBean<>(new GatewayPetPhotoFilter(secret, Clock.systemUTC()));
        registration.addUrlPatterns(GatewayPetPhotoFilter.PATH + "/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return registration;
    }

    @Bean
    FilterRegistrationBean<GatewayPostAttachmentFilter> gatewayPostAttachmentFilter(
        @Value("${media.security.internal-token-secret:}") String secret
    ) {
        var registration = new FilterRegistrationBean<>(new GatewayPostAttachmentFilter(secret, Clock.systemUTC()));
        registration.addUrlPatterns(GatewayPostAttachmentFilter.POSTS_PATH + "/*");
        registration.setDispatcherTypes(DispatcherType.REQUEST);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 20);
        return registration;
    }
}
