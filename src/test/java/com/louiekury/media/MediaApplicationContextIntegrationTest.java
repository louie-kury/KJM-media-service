package com.louiekury.media;

import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.getmediaobjectmetadata.GetMediaObjectMetadataUseCase;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.storage.application.port.out.GetMediaObjectPort;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadService;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobUseCase;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaApplicationContextIntegrationTest {
    @Test
    @DisplayName("컨텍스트를 시작하면 업로드 구성 요소가 연결되고 종료하면 데이터 소스가 닫힌다")
    void startsWithConfiguredComponentsAndClosesDataSource() {
        HikariDataSource dataSource;
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MediaApplication.class)
            .web(WebApplicationType.NONE)
            .run(
                "--spring.datasource.url=jdbc:mysql://127.0.0.1:3306/media_test",
                "--spring.datasource.username=test",
                "--spring.datasource.password=test",
                "--spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
                "--spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false",
                "--spring.jpa.hibernate.ddl-auto=none",
                "--media.s3.bucket=test-bucket",
                "--media.s3.region=ap-northeast-2"
            )) {
            assertNotNull(context.getBean(CreatePreparedUploadService.class));
            assertNotNull(context.getBean(CreateMediaStorageService.class));
            assertNotNull(context.getBean(CreateMediaValidationService.class));
            assertNotNull(context.getBean(GetUploadJobPort.class));
            assertNotNull(context.getBean(RecoverUploadJobUseCase.class));
            assertNotNull(context.getBean(GetMediaObjectMetadataUseCase.class));
            S3MediaObjectStorageAdapter storage = context.getBean(S3MediaObjectStorageAdapter.class);
            assertSame(storage, context.getBean(GetMediaObjectPort.class));
            assertSame(storage, context.getBean(CreateMediaObjectPort.class));
            assertEquals(
                "close",
                context.getBeanFactory().getBeanDefinition("s3MediaObjectStorage").getDestroyMethodName()
            );
            dataSource = context.getBean(HikariDataSource.class);
        }
        assertTrue(dataSource.isClosed());
    }
}
