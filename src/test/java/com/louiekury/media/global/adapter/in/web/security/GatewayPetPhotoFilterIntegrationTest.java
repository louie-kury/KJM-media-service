package com.louiekury.media.global.adapter.in.web.security;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.upload.application.port.in.query.GetPetProfilePhotoAttachmentUseCase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

class GatewayPetPhotoFilterIntegrationTest {
    private static final UUID OWNER = UUID.randomUUID();
    private static ConfigurableApplicationContext context;
    private static URI attachment;

    @BeforeAll
    static void startServer() {
        var server = new SpringApplicationBuilder(MediaApplication.class).initializers(app -> {
            var registry = (BeanDefinitionRegistry) app.getBeanFactory();
            var definition = new RootBeanDefinition(
                GetPetProfilePhotoAttachmentUseCase.class,
                () -> (GetPetProfilePhotoAttachmentUseCase) input -> fail("거절 대상 토큰이 연결 조회에 도달했습니다.")
            );
            definition.setPrimary(true);
            registry.registerBeanDefinition("testPetPhotoAttachmentQuery", definition);
        });
        context = server
            .run(
                "--server.address=127.0.0.1",
                "--server.port=0",
                "--spring.cloud.discovery.enabled=false",
                "--eureka.client.enabled=false",
                "--spring.datasource.url=jdbc:mysql://127.0.0.1:3306/media_test",
                "--spring.datasource.username=test",
                "--spring.datasource.password=test",
                "--spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
                "--spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false",
                "--spring.jpa.hibernate.ddl-auto=none",
                "--media.s3.bucket=test-bucket",
                "--media.s3.region=ap-northeast-2",
                "--media.security.pet-profile-token-secret=" + GatewayTestToken.TEST_SECRET
            );
        String port = context.getEnvironment().getRequiredProperty("local.server.port");
        attachment = URI
            .create(
                "http://127.0.0.1:" + port + "/api/internal/pets/" + UUID.randomUUID() + "/photos/" + UUID.randomUUID()
            );
    }

    @AfterAll
    static void stopServer() {
        if (context != null) {
            context.close();
        }
    }

    @Test
    @DisplayName("Pet 내부 토큰의 대상이 Media가 아니면 401로 거절한다")
    void rejectsWrongAudience() throws Exception {
        assertEquals(401, get("pet-service", "pet-profile-photos:manage"));
    }

    @Test
    @DisplayName("Pet 내부 토큰에 사진 연결 권한이 없으면 403으로 거절한다")
    void rejectsWrongScope() throws Exception {
        assertEquals(403, get("media-service", "pet-profile-photos:read"));
    }

    private static int get(String audience, String scope) throws Exception {
        Instant now = Instant.now();
        String claims = """
            {"iss":"pet-service","sub":"pet-service","aud":["%s"],"scope":"%s","iat":%d,"exp":%d,"jti":"%s"}
            """
            .formatted(audience, scope, now.getEpochSecond(), now.plusSeconds(60).getEpochSecond(), UUID.randomUUID());
        var request = HttpRequest
            .newBuilder(attachment)
            .header("X-Internal-Token", GatewayTestToken.sign(claims, "HS256"))
            .header("X-Account-Id", OWNER.toString())
            .GET()
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }
}
