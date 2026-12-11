package com.louiekury.media;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.storage.application.port.out.CreateTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.DeleteTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.GetMediaObjectMetadataPort;
import com.louiekury.media.storage.application.port.out.GetMediaObjectPort;
import com.louiekury.media.storage.application.port.out.GetTemporaryMediaFileOutputPort;
import com.louiekury.media.storage.application.service.query.GetMediaObjectService;
import com.louiekury.media.upload.adapter.in.web.DirectUploadController;
import com.louiekury.media.upload.adapter.out.board.BoardPostMediaAccessAdapter;
import com.louiekury.media.upload.adapter.out.mysql.PostAttachmentQueryAdapter;
import com.louiekury.media.upload.adapter.out.mysql.PublishedMediaAccessPersistenceAdapter;
import com.louiekury.media.upload.adapter.out.mysql.PublishedMediaPersistenceAdapter;
import com.louiekury.media.upload.application.model.MediaKeyPrefix;
import com.louiekury.media.upload.application.port.in.command.DirectUploadUseCase;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.query.GetPostAttachmentsUseCase;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import com.louiekury.media.upload.application.port.out.FindPostAttachmentsPort;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import com.louiekury.media.upload.application.service.command.AbandonMediaService;
import com.louiekury.media.upload.application.service.command.AttachPostMediaService;
import com.louiekury.media.upload.application.service.command.UploadMediaService;
import com.louiekury.media.upload.application.service.query.GetPostAttachmentsService;
import com.louiekury.media.upload.application.service.query.GetPublishedMediaService;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaApplicationContextIntegrationTest {
    @Test
    @DisplayName("일반 서비스와 어댑터는 각각 서비스와 컴포넌트로 등록한다")
    void registersOrdinaryComponentsByStereotype() {
        assertTrue(BoardPostMediaAccessAdapter.class.isAnnotationPresent(Component.class));
        assertTrue(PublishedMediaAccessPersistenceAdapter.class.isAnnotationPresent(Component.class));
        assertTrue(PostAttachmentQueryAdapter.class.isAnnotationPresent(Component.class));
        assertTrue(MediaContentSignatureAdapter.class.isAnnotationPresent(Component.class));
        assertTrue(LocalTemporaryMediaFileAdapter.class.isAnnotationPresent(Component.class));
        assertTrue(PublishedMediaPersistenceAdapter.class.isAnnotationPresent(Component.class));
        assertTrue(GetPostAttachmentsService.class.isAnnotationPresent(Service.class));
        assertTrue(GetPublishedMediaService.class.isAnnotationPresent(Service.class));
        assertTrue(AbandonMediaService.class.isAnnotationPresent(Service.class));
        assertTrue(AttachPostMediaService.class.isAnnotationPresent(Service.class));
        assertTrue(GetMediaObjectService.class.isAnnotationPresent(Service.class));
        assertTrue(CreateMediaValidationService.class.isAnnotationPresent(Service.class));
        assertTrue(CreateMediaStorageService.class.isAnnotationPresent(Service.class));
        assertTrue(UploadMediaService.class.isAnnotationPresent(Service.class));
    }

    @Test
    @DisplayName("컨텍스트를 시작하면 업로드 구성 요소가 연결되고 종료하면 데이터 소스가 닫힌다")
    void startsWithConfiguredComponentsAndClosesDataSource() {
        HikariDataSource dataSource;
        try (ConfigurableApplicationContext context = application("--media.s3.prefix=" + "p".repeat(960))) {
            assertNotNull(context.getBean(UploadMediaUseCase.class));
            assertDirectUploadDisabled(context);
            assertEquals(ZoneOffset.UTC, context.getBean(Clock.class).getZone());
            assertSame(context.getBean(PublishMediaPort.class), context.getBean(PublishDirectMediaPort.class));
            var temporary = context.getBean(CreateTemporaryMediaFilePort.class);
            assertSame(temporary, context.getBean(DeleteTemporaryMediaFilePort.class));
            assertSame(temporary, context.getBean(GetTemporaryMediaFileOutputPort.class));
            assertInstanceOf(BoardPostMediaAccessAdapter.class, context.getBean(GetPostMediaAccessPort.class));
            assertEquals(1, context.getBeansOfType(GetPostAttachmentsUseCase.class).size());
            assertFalse(context.containsBean("uploadJobJpaRepository"));
            assertFalse(context.containsBean("uploadRecoveryCheckpointRepository"));
            assertFalse(context.containsBean("uploadRecoveryScheduler"));
            assertNotNull(context.getBean(CreateMediaStorageService.class));
            assertNotNull(context.getBean(CreateMediaValidationService.class));
            assertFalse(context.containsBean("mediaObjectMetadataService"));
            S3MediaObjectStorageAdapter storage = context.getBean(S3MediaObjectStorageAdapter.class);
            assertSame(storage, context.getBean(GetMediaObjectPort.class));
            assertSame(storage, context.getBean(GetMediaObjectMetadataPort.class));
            assertSame(storage, context.getBean(CreateMediaObjectPort.class));
            assertEquals(
                "close",
                context.getBeanFactory().getBeanDefinition("s3MediaObjectStorage").getDestroyMethodName()
            );
            dataSource = context.getBean(HikariDataSource.class);
        }
        assertTrue(dataSource.isClosed());
    }

    @Test
    @DisplayName("직접 업로드를 켜면 기본 포트와 서명기를 한 번씩 등록하고 저장 경로를 정규화한다")
    void enablesDefaultDirectUploadComponents() {
        try (var context = application("--media.direct-upload.enabled=true", "--media.s3.prefix=qa/media///")) {
            assertEquals(1, context.getBeansOfType(DirectUploadSessionPort.class).size());
            assertEquals(1, context.getBeansOfType(PresignDirectUploadPort.class).size());
            assertEquals(1, context.getBeansOfType(DirectUploadUseCase.class).size());
            assertEquals(1, context.getBeansOfType(DirectUploadController.class).size());
            assertEquals(1, context.getBeansOfType(S3Presigner.class).size());
            assertEquals("qa/media/", context.getBean(MediaKeyPrefix.class).getValue());
        }
    }

    @Test
    @DisplayName("컨텍스트를 닫으면 진행 중인 게시판 조회가 중단되고 추가 조회도 거절된다")
    void stopsAttachmentChecksOnContextShutdown() throws Exception {
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var post = UUID.randomUUID().toString();
        var photo = new PostAttachmentResultDto(post, UUID.randomUUID().toString(), 1);
        FindPostAttachmentsPort attachments = ids -> List.of(photo);
        GetPostMediaAccessPort board = (target, media, viewer) -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException cancelled) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return null;
        };
        GetPostAttachmentsUseCase query;
        FutureTask<?> pending;
        try {
            try (var context = application(app -> {
                var registry = (GenericApplicationContext) app;
                registry.registerBean(FindPostAttachmentsPort.class, () -> attachments, bean -> bean.setPrimary(true));
                registry.registerBean(GetPostMediaAccessPort.class, () -> board, bean -> bean.setPrimary(true));
            }, "--media.direct-upload.enabled=false")) {
                assertDirectUploadDisabled(context);
                query = context.getBean(GetPostAttachmentsUseCase.class);
                pending = new FutureTask<>(() -> query.getPostAttachments(List.of(post)));
                new Thread(pending).start();
                assertTrue(started.await(2, TimeUnit.SECONDS));
            }
            assertTrue(interrupted.await(1, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
        var failure = assertThrows(ExecutionException.class, () -> pending.get(2, TimeUnit.SECONDS));
        var cause = assertInstanceOf(BusinessException.class, failure.getCause());
        assertEquals(ErrorCode.MEDIA_ACCESS_UNAVAILABLE, cause.getErrorCode());
        var rejected = assertThrows(BusinessException.class, () -> query.getPostAttachments(List.of(post)));
        assertEquals(ErrorCode.MEDIA_ACCESS_UNAVAILABLE, rejected.getErrorCode());
    }

    private static void assertDirectUploadDisabled(ConfigurableApplicationContext context) {
        assertTrue(context.getBeansOfType(DirectUploadUseCase.class).isEmpty());
        assertTrue(context.getBeansOfType(DirectUploadController.class).isEmpty());
        assertTrue(context.getBeansOfType(DirectUploadSessionPort.class).isEmpty());
        assertTrue(context.getBeansOfType(PresignDirectUploadPort.class).isEmpty());
        assertTrue(context.getBeansOfType(S3Presigner.class).isEmpty());
    }

    private static ConfigurableApplicationContext application(String... options) {
        return application(app -> {
            // 직접 업로드 설정을 생략한 경우 개발 PC의 환경변수와 무관하게 기본값을 확인한다.
            var sources = app.getEnvironment().getPropertySources();
            sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        }, options);
    }

    private static ConfigurableApplicationContext application(
        org.springframework.context.ApplicationContextInitializer<ConfigurableApplicationContext> initializer,
        String... options
    ) {
        var args = new java.util.ArrayList<>(
            List
                .of(
                    "--spring.datasource.url=jdbc:mysql://127.0.0.1:3306/media_test",
                    "--spring.datasource.username=test",
                    "--spring.datasource.password=test",
                    "--spring.jpa.database-platform=org.hibernate.dialect.MySQLDialect",
                    "--spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false",
                    "--spring.jpa.hibernate.ddl-auto=none",
                    "--media.s3.bucket=test-bucket",
                    "--media.s3.region=ap-northeast-2",
                    "--media.upload-recovery.enabled=true"
                )
        );
        args.addAll(List.of(options));
        return new SpringApplicationBuilder(MediaApplication.class)
            .web(WebApplicationType.NONE)
            .initializers(initializer)
            .run(args.toArray(String[]::new));
    }
}
