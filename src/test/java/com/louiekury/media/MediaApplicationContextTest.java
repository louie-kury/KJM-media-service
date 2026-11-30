package com.louiekury.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.louiekury.media.storage.adapter.out.S3MediaObjectStorage;
import com.louiekury.media.storage.application.MediaStorageService;
import com.louiekury.media.storage.application.port.out.MediaObjectReader;
import com.louiekury.media.storage.application.port.out.MediaObjectStorage;
import com.louiekury.media.upload.application.PreparedUploadService;
import com.louiekury.media.upload.application.port.out.UploadJobRepository;
import com.louiekury.media.validation.application.service.MediaValidationService;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

class MediaApplicationContextTest {
    @Test
    void startsWithConfiguredComponentsAndClosesDataSource() {
        HikariDataSource dataSource;
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MediaApplication.class)
                .web(WebApplicationType.NONE)
                .run("--spring.datasource.url=jdbc:mysql://127.0.0.1:3306/media_test",
                        "--spring.datasource.username=test",
                        "--spring.datasource.password=test",
                        "--media.s3.bucket=test-bucket",
                        "--media.s3.region=ap-northeast-2")) {
            assertNotNull(context.getBean(PreparedUploadService.class));
            assertNotNull(context.getBean(MediaStorageService.class));
            assertNotNull(context.getBean(MediaValidationService.class));
            assertNotNull(context.getBean(UploadJobRepository.class));
            S3MediaObjectStorage storage = context.getBean(S3MediaObjectStorage.class);
            assertSame(storage, context.getBean(MediaObjectReader.class));
            assertSame(storage, context.getBean(MediaObjectStorage.class));
            assertEquals("close", context.getBeanFactory()
                    .getBeanDefinition("s3MediaObjectStorage").getDestroyMethodName());
            dataSource = context.getBean(HikariDataSource.class);
        }
        assertTrue(dataSource.isClosed());
    }
}
