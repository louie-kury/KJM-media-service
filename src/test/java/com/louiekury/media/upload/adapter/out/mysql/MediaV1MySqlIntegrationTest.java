package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.upload.application.model.DirectUploadCleanupClaim;
import com.louiekury.media.upload.application.port.in.command.AbandonMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.ApplyMemberProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.command.AttachPetProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.command.AttachPostMediaUseCase;
import com.louiekury.media.upload.application.port.in.command.CleanDirectUploadsUseCase;
import com.louiekury.media.upload.application.port.in.command.DirectUploadUseCase;
import com.louiekury.media.upload.application.port.in.command.ManageProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.command.PostAttachmentOperationUseCase;
import com.louiekury.media.upload.application.port.in.command.ReleaseMemberPhotoUseCase;
import com.louiekury.media.upload.application.port.in.command.RetainPostPhotosUseCase;
import com.louiekury.media.upload.application.port.in.command.SyncPostAttachmentsUseCase;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartRequestDto;
import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.query.GetPetProfilePhotoAttachmentUseCase;
import com.louiekury.media.upload.application.port.in.query.GetProfilePhotoAttachmentUseCase;
import com.louiekury.media.upload.application.port.in.query.GetPublishedMediaUseCase;
import com.louiekury.media.upload.application.port.out.DeleteDirectUploadObjectPort;
import com.louiekury.media.upload.application.port.out.FindPostAttachmentsPort;
import com.louiekury.media.upload.application.port.out.MemberProfilePhotoStorePort;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import com.louiekury.media.upload.application.service.MediaAccess;
import com.louiekury.media.upload.application.service.command.CleanDirectUploadsService;
import com.louiekury.media.upload.application.service.command.PhotoCleanupTransactions;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.datasource.init.ScriptStatementFailedException;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaV1MySqlIntegrationTest {
    private static final Path SCRIPTS = Path.of("deploy/sql/media-v1");
    private static final String PROFILE_WRITE = "--media.direct-upload.member-profile-enabled=true";
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000042");
    private static final UUID OLD_MEDIA = UUID.fromString("00000000-0000-0000-0000-000000000041");
    private static final UUID OLD_POST = UUID.fromString("00000000-0000-0000-0000-000000000052");
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 1, 2};

    @Test
    @DisplayName("팀 스키마에서 실행 SQL을 재적용해도 미디어 식별자·키·첨부·이벤트를 보존한다")
    void migratesTeamTablesAndPreservesRowsOnRerun() throws Exception {
        withTeamSchema(db -> {
            String oldKey = single(db, "SELECT HEX(object_key) FROM media WHERE id=41", String.class);
            var beforeMedia = rows(db, """
                SELECT id, uuid, uploader_uuid, HEX(object_key), file_name, content_type, file_size,
                       IFNULL(DATE_FORMAT(deleted_at, '%Y-%m-%d %H:%i:%s.%f'), ''),
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'),
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f')
                FROM media ORDER BY id
                """);
            var beforeAttachment = rows(db, """
                SELECT id, uuid, media_id, target_type, target_uuid,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f')
                FROM media_attachment ORDER BY id
                """);
            var beforeOutbox = rows(db, """
                SELECT id, event_id, event_type, aggregate_uuid, payload, occurred_at, published_at
                FROM outbox ORDER BY id
                """);
            run(db, "01-preflight.sql");
            run(db, "02-apply.sql");
            run(db, "03-verify.sql");
            run(db, "02-apply.sql");
            run(db, "03-verify.sql");

            assertEquals(List.of("direct_upload_session", "media", "media_attachment", "outbox"), tables(db));
            assertEquals(oldKey, single(db, "SELECT HEX(object_key) FROM media WHERE id=41", String.class));
            assertEquals(beforeMedia, rows(db, """
                SELECT id, uuid, uploader_uuid, HEX(object_key), file_name, content_type, file_size,
                       IFNULL(DATE_FORMAT(deleted_at, '%Y-%m-%d %H:%i:%s.%f'), ''),
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f'),
                       DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s.%f')
                FROM media ORDER BY id
                """));
            assertEquals(beforeAttachment, rows(db, """
                SELECT id, uuid, media_id, target_type, target_uuid,
                       DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f')
                FROM media_attachment ORDER BY id
                """));
            assertEquals(beforeOutbox, rows(db, """
                SELECT id, event_id, event_type, aggregate_uuid, payload, occurred_at, published_at
                FROM outbox ORDER BY id
                """));
            assertEquals("POST_ATTACHMENT", single(db, "SELECT media_usage FROM media WHERE id=41", String.class));
            assertNull(single(db, "SELECT media_usage FROM media WHERE id=42", String.class));
            assertEquals(4L, count(db, """
                SELECT COUNT(*) FROM information_schema.TABLE_CONSTRAINTS
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='direct_upload_session'
                  AND CONSTRAINT_TYPE='CHECK' AND ENFORCED='YES'
                """));
            assertEquals(List.of(List.of("upload_uuid")), rows(db, """
                SELECT COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='direct_upload_session' AND CONSTRAINT_NAME='PRIMARY'
                """));
            assertEquals(List.of(List.of("uploader_uuid,idempotency_key")), rows(db, """
                SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
                FROM information_schema.STATISTICS
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='direct_upload_session'
                  AND NON_UNIQUE=0 AND INDEX_NAME<>'PRIMARY'
                GROUP BY INDEX_NAME
                """));
            assertEquals(1L, count(db, """
                SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='media' AND COLUMN_NAME='direct_upload_uuid'
                  AND REFERENCED_TABLE_NAME='direct_upload_session' AND REFERENCED_COLUMN_NAME='upload_uuid'
                """));
        });
    }

    @Test
    @DisplayName("같은 기존 미디어의 첨부가 두 건이면 세 테이블을 변경하기 전에 적용을 멈춘다")
    void stopsBeforeChangingTablesWhenExistingAttachmentsConflict() throws Exception {
        withTeamSchema(db -> {
            execute(db, """
                INSERT INTO media_attachment (uuid, media_id, target_type, target_uuid, created_at)
                VALUES (UUID(), 41, 'POST', UUID(), UTC_TIMESTAMP())
                """);

            assertThrows(ScriptStatementFailedException.class, () -> run(db, "02-apply.sql"));

            assertEquals(List.of("media", "media_attachment", "outbox"), tables(db));
            assertEquals(2L, count(db, "SELECT COUNT(*) FROM media_attachment WHERE media_id=41"));
            assertEquals(0L, count(db, """
                SELECT COUNT(*) FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='media' AND COLUMN_NAME='direct_upload_uuid'
                """));
        });
    }

    @Test
    @DisplayName("기존 첨부 유형이 소문자이면 데이터를 바꾸기 전에 적용을 멈춘다")
    void stopsBeforeChangingTablesWhenExistingAttachmentTypeIsNotCanonical() throws Exception {
        withTeamSchema(db -> {
            execute(db, "UPDATE media_attachment SET target_type='post' WHERE id=51");

            assertThrows(ScriptStatementFailedException.class, () -> run(db, "02-apply.sql"));

            assertTeamSchemaUnchanged(db);
            assertEquals("post", single(db, "SELECT target_type FROM media_attachment WHERE id=51", String.class));
        });
    }

    @Test
    @DisplayName("Safe Updates가 켜져 있으면 DDL 전에 중단하고 정상 설정에서 재적용할 수 있다")
    void stopsBeforeChangingTablesWhenSafeUpdatesAreEnabled() throws Exception {
        withTeamSchema(db -> {
            execute(db, "SET SESSION SQL_SAFE_UPDATES=1");

            assertThrows(ScriptStatementFailedException.class, () -> run(db, "02-apply.sql"));

            assertTeamSchemaUnchanged(db);
            assertEquals(1L, count(db, "SELECT @@SESSION.SQL_SAFE_UPDATES"));
            execute(db, "SET SESSION SQL_SAFE_UPDATES=0");
            run(db, "02-apply.sql");
            run(db, "02-apply.sql");
            assertEquals("POST_ATTACHMENT", single(db, "SELECT media_usage FROM media WHERE id=41", String.class));
        });
    }

    @Test
    @DisplayName("동시 완료 이후 응답을 잃어도 같은 업로더는 기존 미디어를 읽고 다른 업로더는 거절된다")
    void completesOnlyOnceAndReplaysExistingIdForOwner() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var start = direct.start(request(OWNER, "direct-concurrent", "upload.png"));
                var uploadId = start.getUploadId();
                assertEquals(uploadId, direct.start(request(OWNER, "direct-concurrent", "upload.png")).getUploadId());
                var conflict = assertThrows(
                    BusinessException.class,
                    () -> direct.start(request(OWNER, "direct-concurrent", "changed.png"))
                );
                assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.getErrorCode());

                storage.objects.put(uploadKey(start.getUploadUrl()), PNG);
                var entered = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                storage.beforeRead = key -> {
                    entered.countDown();
                    await(release);
                };
                var pool = Executors.newSingleThreadExecutor();
                try {
                    var first = pool.submit(() -> direct.complete(OWNER, uploadId).orElseThrow().getMediaId());
                    await(entered);
                    assertTrue(direct.complete(OWNER, uploadId).isEmpty());
                    assertEquals(
                        ErrorCode.NOT_FOUND,
                        assertThrows(BusinessException.class, () -> direct.complete(UUID.randomUUID(), uploadId))
                            .getErrorCode()
                    );
                    release.countDown();

                    UUID result = first.get(10, TimeUnit.SECONDS);
                    storage.beforeRead = key -> {
                        throw new AssertionError("이미 완료한 파일을 다시 읽으려고 했습니다");
                    };
                    assertEquals(result, direct.complete(OWNER, uploadId).orElseThrow().getMediaId());
                    assertEquals(1L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                    assertEquals(
                        1L,
                        count(db, "SELECT COUNT(*) FROM direct_upload_session WHERE completed_at IS NOT NULL")
                    );
                } finally {
                    release.countDown();
                    pool.shutdownNow();
                }
            }
        });
    }

    @Test
    @DisplayName("구 완료 세션은 같은 미디어와 파일을 읽고 구 미완료 세션은 더 이상 쓰지 않는다")
    void keepsCompletedLegacyMediaReadableAndRejectsLegacyPendingSession() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            UUID pendingId = UUID.randomUUID();
            UUID completedId = UUID.randomUUID();
            UUID legacyMediaId = UUID.randomUUID();
            String legacyKey = "direct-upload-final/" + completedId;
            seedLegacyDirectSession(db, pendingId);
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            seedCompletedLegacyDirectUpload(db, completedId, legacyMediaId, legacyKey);

            try (var storage = new MemoryStorage();
                var app = openApplication(db.getCatalog(), storage, "--media.direct-upload.accept-new=false")) {
                var direct = app.getBean(DirectUploadUseCase.class);
                storage.objects.put(legacyKey, PNG);
                storage.beforeWrite = ignored -> {
                    throw new AssertionError("구 세션에서 서버 PUT이 호출됐습니다");
                };

                assertEquals(
                    ErrorCode.DIRECT_UPLOAD_EXPIRED,
                    assertThrows(
                        BusinessException.class,
                        () -> direct.start(request(OWNER, "legacy-before-single-write", "upload.png"))
                    ).getErrorCode()
                );
                assertEquals(
                    ErrorCode.DIRECT_UPLOAD_EXPIRED,
                    assertThrows(BusinessException.class, () -> direct.complete(OWNER, pendingId)).getErrorCode()
                );
                assertEquals(
                    ErrorCode.STORAGE_UNAVAILABLE,
                    assertThrows(
                        BusinessException.class,
                        () -> direct.start(request(OWNER, "paused-new-session", "upload.png"))
                    ).getErrorCode()
                );
                assertEquals(legacyMediaId, direct.complete(OWNER, completedId).orElseThrow().getMediaId());

                var found = app.getBean(GetPublishedMediaUseCase.class).getPublishedMedia(legacyMediaId, OWNER);
                assertEquals(legacyKey, found.getObjectKey());
                try (var file = storage.getMediaObject(found.getObjectKey())) {
                    assertArrayEquals(PNG, file.readAllBytes());
                }
                assertEquals(1, storage.objects.size());
            }
        });
    }

    @Test
    @DisplayName("회원 프로필 파일은 같은 S3 키로 완료하고 MySQL에 사용처를 보존한다")
    void v1PublishesProfileWithOriginalKeyAndUsage() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage();
                var app = openApplication(db.getCatalog(), storage, PROFILE_WRITE)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var started = direct
                    .start(
                        new DirectUploadStartRequestDto(
                            OWNER,
                            "profile-single-write",
                            MediaUsage.MEMBER_PROFILE,
                            "profile.png",
                            "image/png",
                            (long) PNG.length
                        )
                    );
                String key = uploadKey(started.getUploadUrl());
                storage.objects.put(key, PNG);
                storage.beforeWrite = ignored -> {
                    throw new AssertionError("회원 프로필 파일을 서버에서 다시 저장했습니다");
                };
                var completed = direct.complete(OWNER, started.getUploadId()).orElseThrow();

                assertEquals(MediaUsage.MEMBER_PROFILE, completed.getUsage());
                assertEquals(
                    completed.getMediaId(),
                    direct.complete(OWNER, started.getUploadId()).orElseThrow().getMediaId()
                );
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                assertEquals(
                    "MEMBER_PROFILE",
                    single(db, "SELECT media_usage FROM direct_upload_session", String.class)
                );
                assertEquals(key, single(db, """
                    SELECT CONVERT(object_key USING utf8mb4) FROM media WHERE direct_upload_uuid IS NOT NULL
                    """, String.class));
            }
        });
    }

    @Test
    @DisplayName("PET 업로드 사용처를 저장하고 연결 쓰기 실패 뒤 같은 요청으로 안전하게 다시 저장한다")
    void savesPetProfileUsageAndRetriesFailedAttachmentWrite() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            run(db, "06-member-profile-photo.sql");
            run(db, "08-pet-profile-upload-usage.sql");
            run(db, "08-pet-profile-upload-usage.sql");
            try (var storage = new MemoryStorage();
                var app = openApplication(db.getCatalog(), storage, "--media.direct-upload.pet-profile-enabled=true")) {
                var uploads = app.getBean(DirectUploadUseCase.class);
                var attach = app.getBean(AttachPetProfilePhotoUseCase.class);
                var lookup = app.getBean(GetPetProfilePhotoAttachmentUseCase.class);
                var started = uploads
                    .start(
                        new DirectUploadStartRequestDto(
                            OWNER,
                            "pet-attach-retry",
                            MediaUsage.PET_PROFILE,
                            "pet.png",
                            "image/png",
                            (long) PNG.length
                        )
                    );
                storage.objects.put(uploadKey(started.getUploadUrl()), PNG);
                var photo = uploads.complete(OWNER, started.getUploadId()).orElseThrow();
                assertEquals(MediaUsage.PET_PROFILE, photo.getUsage());
                assertEquals("PET_PROFILE", single(db, "SELECT media_usage FROM direct_upload_session", String.class));

                var request = new PetProfilePhotoRequestDto(UUID.randomUUID(), photo.getMediaId(), OWNER);
                execute(db, """
                    CREATE TRIGGER reject_pet_attachment_insert BEFORE INSERT ON media_attachment
                    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'isolated pet attachment failure'
                    """);
                assertThrows(DataAccessException.class, () -> attach.attach(request));
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> lookup.getAttachment(request)).getErrorCode()
                );
                execute(db, "DROP TRIGGER reject_pet_attachment_insert");

                var firstAttachment = attach.attach(request);
                var retriedAttachment = attach.attach(request);
                var queriedAttachment = lookup.getAttachment(request);
                assertEquals(photo.getMediaId(), firstAttachment.getMediaId());
                assertEquals(photo.getMediaId(), retriedAttachment.getMediaId());
                assertEquals(photo.getMediaId(), queriedAttachment.getMediaId());
                UUID persistedAttachmentId = UUID
                    .fromString(
                        single(db, "SELECT uuid FROM media_attachment WHERE target_type = 'PET'", String.class)
                    );
                assertEquals(persistedAttachmentId, firstAttachment.getAttachmentId());
                assertEquals(persistedAttachmentId, retriedAttachment.getAttachmentId());
                assertEquals(persistedAttachmentId, queriedAttachment.getAttachmentId());
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM media_attachment WHERE target_type = 'PET'"));
                var otherPet = new PetProfilePhotoRequestDto(UUID.randomUUID(), photo.getMediaId(), OWNER);
                assertEquals(
                    ErrorCode.MEDIA_IN_USE,
                    assertThrows(BusinessException.class, () -> attach.attach(otherPet)).getErrorCode()
                );
            }
        });
    }

    @Test
    @DisplayName("회원 사진은 상태 이벤트 순서와 중복을 처리하고 탈퇴 후에는 예전 사진을 공개하지 않는다")
    void currentProfilePhotoStateKeepsOrderAndWithdrawal() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage();
                var app = openApplication(db.getCatalog(), storage, PROFILE_WRITE)) {
                var uploads = app.getBean(DirectUploadUseCase.class);
                var profilePhotos = app.getBean(ManageProfilePhotoUseCase.class);
                var profileState = app.getBean(MemberProfilePhotoStorePort.class);
                var events = app.getBean(ApplyMemberProfilePhotoUseCase.class);
                UUID first = uploadProfile(uploads, storage, "current-profile-first");
                UUID second = uploadProfile(uploads, storage, "current-profile-second");
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> profilePhotos.attach(UUID.randomUUID(), first))
                        .getErrorCode()
                );
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> profilePhotos.attach(OWNER, OLD_MEDIA)).getErrorCode()
                );
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> profilePhotos.attach(OWNER, UUID.randomUUID()))
                        .getErrorCode()
                );
                UUID firstAttachmentId = profilePhotos.attach(OWNER, first).getAttachmentId();
                assertEquals(firstAttachmentId, profilePhotos.attach(OWNER, first).getAttachmentId());
                UUID secondAttachmentId = profilePhotos.attach(OWNER, second).getAttachmentId();
                assertNotNull(firstAttachmentId);
                assertNotNull(secondAttachmentId);
                assertFalse(firstAttachmentId.equals(secondAttachmentId));

                assertFalse(profileState.isCurrent(OWNER, first));
                UUID firstEvent = UUID.randomUUID();
                events.apply(OWNER, first, false, firstEvent, 0, 10, null);
                assertTrue(profileState.isCurrent(OWNER, first));

                events.apply(OWNER, second, false, UUID.randomUUID(), 0, 11, null);
                events.apply(OWNER, first, false, UUID.randomUUID(), 0, 9, null);
                events.apply(OWNER, first, false, firstEvent, 0, 12, null);
                assertFalse(profileState.isCurrent(OWNER, first));
                assertTrue(profileState.isCurrent(OWNER, second));

                events.apply(OWNER, null, true, UUID.randomUUID(), 0, 13, null);
                events.apply(OWNER, second, false, UUID.randomUUID(), 0, 14, null);
                assertFalse(profileState.isCurrent(OWNER, second));
            }
        });
    }

    @Test
    @DisplayName("교체 이벤트 대기 중 기존 사진을 다시 선택하면 마지막 선택이 공개된다")
    void exposesReselectedProfilePhotoAfterDelayedReplacement() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage();
                var app = openApplication(db.getCatalog(), storage, PROFILE_WRITE)) {
                var uploads = app.getBean(DirectUploadUseCase.class);
                var photos = app.getBean(ManageProfilePhotoUseCase.class);
                var attachments = app.getBean(GetProfilePhotoAttachmentUseCase.class);
                var files = app.getBean(GetPublishedMediaUseCase.class);
                var events = app.getBean(ApplyMemberProfilePhotoUseCase.class);
                UUID first = uploadProfile(uploads, storage, "reselected-profile-first");
                UUID second = uploadProfile(uploads, storage, "reselected-profile-second");
                photos.attach(OWNER, first);
                photos.attach(OWNER, second);
                events.apply(OWNER, first, false, UUID.randomUUID(), 0, 10, null);
                assertTrue(files.getPublishedMedia(first, null).isPublicFile());

                photos.attach(OWNER, first);
                events.apply(OWNER, second, false, UUID.randomUUID(), 0, 11, null);
                assertEquals(first, attachments.getAttachment(OWNER, first).getMediaId());
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(first, null)).getErrorCode()
                );
                assertTrue(files.getPublishedMedia(second, null).isPublicFile());

                events.apply(OWNER, first, false, UUID.randomUUID(), 0, 12, null);
                assertTrue(files.getPublishedMedia(first, null).isPublicFile());
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(second, null)).getErrorCode()
                );

                events.apply(OWNER, null, false, UUID.randomUUID(), 0, 13, null);
                assertEquals(first, attachments.getAttachment(OWNER, first).getMediaId());
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(first, null)).getErrorCode()
                );
                events.apply(OWNER, first, false, UUID.randomUUID(), 0, 14, null);
                assertTrue(files.getPublishedMedia(first, null).isPublicFile());

                events.apply(OWNER, null, true, UUID.randomUUID(), 0, 15, null);
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(first, null)).getErrorCode()
                );
            }
        });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "MEDIA_TEST_KAFKA_BOOTSTRAP", matches = ".+")
    @DisplayName("격리 Kafka에서 사진 변경과 탈퇴 이벤트를 소비해 공개 사진을 갱신한다")
    void readsProfileEventsFromKafkaAndUpdatesMySql() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            migratePhotoCleanup(db);
            String bootstrap = required("MEDIA_TEST_KAFKA_BOOTSTRAP");
            try (var storage = new MemoryStorage();
                var app = openApplication(
                    db.getCatalog(),
                    storage,
                    PROFILE_WRITE,
                    "--media.member-profile.consumer-enabled=true",
                    "--spring.kafka.bootstrap-servers=" + bootstrap
                );
                var producer = new KafkaProducer<String, String>(
                    Map.of("bootstrap.servers", bootstrap, "max.block.ms", 10_000),
                    new StringSerializer(),
                    new StringSerializer()
                )) {
                var uploads = app.getBean(DirectUploadUseCase.class);
                var profilePhotos = app.getBean(ManageProfilePhotoUseCase.class);
                var profileState = app.getBean(MemberProfilePhotoStorePort.class);
                assertEquals("true", app.getEnvironment().getProperty("media.member-profile.consumer-enabled"));
                var listener = app
                    .getBean(KafkaListenerEndpointRegistry.class)
                    .getListenerContainer("media-member-profile-v1");
                assertNotNull(listener, "Kafka 회원 사진 리스너가 등록되지 않았습니다");
                assertTrue(listener.isRunning(), "Kafka 회원 사진 리스너가 시작되지 않았습니다");
                awaitPhoto(
                    () -> listener.getAssignedPartitions() != null && !listener.getAssignedPartitions().isEmpty()
                );
                var releases = app
                    .getBean(KafkaListenerEndpointRegistry.class)
                    .getListenerContainer("media-member-photo-v1");
                assertNotNull(releases, "Kafka 회원 사진 해제 리스너가 등록되지 않았습니다");
                assertTrue(releases.isRunning(), "Kafka 회원 사진 해제 리스너가 시작되지 않았습니다");
                awaitPhoto(
                    () -> releases.getAssignedPartitions() != null && !releases.getAssignedPartitions().isEmpty()
                );
                UUID first = uploadProfile(uploads, storage, "broker-first");
                UUID second = uploadProfile(uploads, storage, "broker-second");
                UUID attachment = profilePhotos.attach(OWNER, first).getAttachmentId();
                profilePhotos.attach(OWNER, second);
                assertFalse(profileState.isCurrent(OWNER, first));

                sendProfileEvent(producer, "created", first);
                awaitPhoto(() -> profileState.isCurrent(OWNER, first));
                sendProfileEvent(producer, "updated", second);
                awaitPhoto(() -> profileState.isCurrent(OWNER, second));
                assertFalse(profileState.isCurrent(OWNER, first));
                var cleanup = app.getBean(PhotoCleanupTransactions.class);
                Instant releasedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
                String release = """
                    {"eventType":"member.photo.released","aggregateUuid":"%s","eventId":"%s",
                     "payload":{"attachmentId":"%s","releasedAt":"%s"}}
                    """.formatted(OWNER, UUID.randomUUID(), attachment, releasedAt);
                producer
                    .send(new ProducerRecord<>("member.photo.v1", OWNER.toString(), release))
                    .get(10, TimeUnit.SECONDS);
                Instant due = releasedAt.plus(Duration.ofDays(1));
                awaitPhoto(() -> cleanup.findDue(due).size() == 1);
                assertEquals(
                    single(db, "SELECT id FROM media WHERE uuid='" + first + "'", Long.class),
                    cleanup.findDue(due).get(0).getMediaId()
                );
                assertTrue(cleanup.findDue(due.minus(1, ChronoUnit.MICROS)).isEmpty());
                sendProfileEvent(producer, "withdrawn", null);
                awaitPhoto(() -> !profileState.isCurrent(OWNER, second));
            }
        });
    }

    private static void sendProfileEvent(KafkaProducer<String, String> producer, String type, UUID photo)
        throws Exception {
        String payload = photo == null ? "{}" : "{\"profileMediaId\":\"" + photo + "\"}";
        String event = """
            {"eventType":"member.profile.%s","aggregateUuid":"%s","eventId":"%s","payload":%s}
            """.formatted(type, OWNER, UUID.randomUUID(), payload);
        producer.send(new ProducerRecord<>("member.profile.v1", OWNER.toString(), event)).get(10, TimeUnit.SECONDS);
    }

    private static void awaitPhoto(BooleanSupplier state) throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            if (state.getAsBoolean()) {
                return;
            }
            TimeUnit.MILLISECONDS.sleep(100);
        }
        assertTrue(state.getAsBoolean(), "Kafka 회원 사진 이벤트가 MySQL에 반영되지 않았습니다");
    }

    private static UUID uploadProfile(DirectUploadUseCase uploads, MemoryStorage storage, String key) {
        var started = uploads
            .start(
                new DirectUploadStartRequestDto(
                    OWNER,
                    key,
                    MediaUsage.MEMBER_PROFILE,
                    "profile.png",
                    "image/png",
                    (long) PNG.length
                )
            );
        storage.objects.put(uploadKey(started.getUploadUrl()), PNG);
        return uploads.complete(OWNER, started.getUploadId()).orElseThrow().getMediaId();
    }

    @Test
    @DisplayName("정리를 켠 V1 서버가 정리 서비스를 등록한다")
    void startsWithDirectUploadCleanupEnabled() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage();
                var app = openApplication(
                    db.getCatalog(),
                    storage,
                    "--media.direct-upload.cleanup.enabled=true",
                    "--media.direct-upload.cleanup.transfer-grace=1m",
                    "--media.direct-upload.cleanup.recheck-delay=1m",
                    "--media.direct-upload.cleanup.fixed-delay=PT1H"
                )) {
                assertNotNull(app.getBean(CleanDirectUploadsUseCase.class));
            }
        });
    }

    @Test
    @DisplayName("V1 한 번 저장은 다시 쓰지 않고 완료 재호출에 같은 미디어를 반환한다")
    void v1SingleWritePublishesUploadedKeyOnceWithoutServerPut() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var uploadRequest = request(OWNER, "single-write-replay", "upload.png");
                var started = direct.start(uploadRequest);
                var uploadId = started.getUploadId();
                String key = uploadKey(started.getUploadUrl());
                assertEquals(key, uploadKey(direct.start(uploadRequest).getUploadUrl()));
                storage.objects.put(key, PNG);
                storage.beforeRead = reading -> assertEquals(key, reading);
                storage.beforeWrite = ignored -> {
                    throw new AssertionError("한 번 저장 경로에서 서버 PUT이 호출됐습니다");
                };

                rejectMediaInsert(db);
                assertThrows(DataAccessException.class, () -> direct.complete(OWNER, uploadId));
                assertEquals(
                    0L,
                    count(db, "SELECT COUNT(*) FROM direct_upload_session WHERE completed_at IS NOT NULL")
                );
                assertEquals(0L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                assertArrayEquals(PNG, storage.objects.get(key));
                execute(db, "DROP TRIGGER reject_publication");

                UUID mediaId = direct.complete(OWNER, uploadId).orElseThrow().getMediaId();

                run(db, "05-direct-upload-usage.sql");
                assertEquals(mediaId, direct.complete(OWNER, uploadId).orElseThrow().getMediaId());
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                assertEquals(key, single(db, """
                    SELECT CONVERT(object_key USING utf8mb4) FROM media WHERE direct_upload_uuid IS NOT NULL
                    """, String.class));
                assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(PNG), single(db, """
                    SELECT checksum_sha256 FROM media WHERE direct_upload_uuid IS NOT NULL
                    """, byte[].class));
                assertEquals(1, storage.objects.size());
                assertArrayEquals(PNG, storage.objects.get(key));
            }
        });
    }

    @Test
    @DisplayName("정리 대상 시각이 지나도 활성 완료 처리권과 완료 파일을 보호한다")
    void v1SingleWriteCleanupKeepsActiveAndCompletedObject() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage();
                var app = openApplication(
                    db.getCatalog(),
                    storage,
                    "--media.direct-upload.session-lifetime=2m",
                    "--media.direct-upload.url-lifetime=1m"
                )) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var started = direct.start(request(OWNER, "completion-wins", "upload.png"));
                UUID uploadId = started.getUploadId();
                String key = uploadKey(started.getUploadUrl());
                storage.objects.put(key, PNG);
                var entered = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                storage.beforeRead = ignored -> {
                    entered.countDown();
                    await(release);
                };
                var deleted = new ArrayList<String>();
                var cleaner = cleanupAt(app, started.getSessionExpiresAt().plusSeconds(2), deleted::add);
                var pool = Executors.newSingleThreadExecutor();
                try {
                    var completion = pool.submit(() -> direct.complete(OWNER, uploadId).orElseThrow().getMediaId());
                    await(entered);

                    cleaner.cleanDirectUploads();
                    assertTrue(deleted.isEmpty(), "완료 처리권이 유효한 중에는 객체를 삭제하면 안 됩니다");
                    release.countDown();
                    UUID mediaId = completion.get(10, TimeUnit.SECONDS);

                    cleaner.cleanDirectUploads();
                    assertTrue(deleted.isEmpty(), "등록된 미디어가 참조하는 객체를 삭제하면 안 됩니다");
                    assertEquals(mediaId, direct.complete(OWNER, uploadId).orElseThrow().getMediaId());
                    assertArrayEquals(PNG, storage.objects.get(key));
                } finally {
                    release.countDown();
                    pool.shutdownNow();
                }
            }
        });
    }

    @Test
    @DisplayName("정리가 먼저 권한을 얻으면 완료가 끼어들어 곧 삭제될 객체를 등록하지 않는다")
    void v1SingleWriteCleanupClaimFencesCompletionBeforeDeletion() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var started = direct.start(request(OWNER, "cleanup-wins", "upload.png"));
                UUID uploadId = started.getUploadId();
                String key = uploadKey(started.getUploadUrl());
                storage.objects.put(key, PNG);
                var cleaner = cleanupAt(app, started.getSessionExpiresAt().plusSeconds(2), deleting -> {
                    assertEquals(key, deleting);
                    var failure = assertThrows(BusinessException.class, () -> direct.complete(OWNER, uploadId));
                    assertEquals(ErrorCode.DIRECT_UPLOAD_EXPIRED, failure.getErrorCode());
                    storage.objects.remove(deleting);
                });

                cleaner.cleanDirectUploads();

                assertFalse(storage.objects.containsKey(key));
                assertEquals(0L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                assertEquals(
                    0L,
                    count(db, "SELECT COUNT(*) FROM direct_upload_session WHERE completed_at IS NOT NULL")
                );
            }
        });
    }

    @Test
    @DisplayName("전송 유예 중에는 삭제하지 않고 실패하면 10·30·60초 뒤에만 재시도한다")
    void v1SingleWriteRetriesAfterGraceAndQuarantinesFourthFailure() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var started = direct.start(request(OWNER, "delete-retry", "upload.png"));
                String key = uploadKey(started.getUploadUrl());
                var attempts = new ArrayList<String>();
                DeleteDirectUploadObjectPort failingDelete = deleting -> {
                    attempts.add(deleting);
                    throw new IllegalStateException("isolated deletion failure");
                };
                Instant first = started.getSessionExpiresAt().plusSeconds(1);
                cleanupAt(app, first.minusMillis(500), failingDelete).cleanDirectUploads();
                assertTrue(attempts.isEmpty());

                int expected = 0;
                for (int offset : List.of(0, 10, 40, 100)) {
                    Instant due = first.plusSeconds(offset);
                    cleanupAt(app, due.minusMillis(1), failingDelete).cleanDirectUploads();
                    assertEquals(expected, attempts.size());
                    cleanupAt(app, due, failingDelete).cleanDirectUploads();
                    assertEquals(++expected, attempts.size());
                }
                cleanupAt(app, first.plusSeconds(3600), failingDelete).cleanDirectUploads();
                assertEquals(List.of(key, key, key, key), attempts);
                assertEquals(1L, count(db, """
                    SELECT COUNT(*) FROM direct_upload_session
                    WHERE cleanup_state = 'FAILED' AND cleanup_failures = 4 AND cleanup_next_at IS NULL
                    """));
            }
        });
    }

    @Test
    @DisplayName("늦게 도착한 5개 객체는 정해진 재확인 시각부터 회당 2개씩 빠짐없이 정리한다")
    void v1SingleWriteRechecksLatePutsInBoundedBatches() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var keys = new ArrayList<String>();
                Instant afterGrace = Instant.EPOCH;
                for (int i = 0; i < 5; i++) {
                    var started = direct.start(request(OWNER, "late-put-" + i, "upload.png"));
                    keys.add(uploadKey(started.getUploadUrl()));
                    afterGrace = started.getSessionExpiresAt().plusSeconds(2);
                }
                var cleaner = cleanupAt(app, afterGrace, storage.objects::remove);
                String backlog = "SELECT COUNT(*) FROM direct_upload_session WHERE cleanup_state = 'RECHECK'";
                for (long expected : List.of(2L, 4L, 5L)) {
                    cleaner.cleanDirectUploads();
                    assertEquals(expected, count(db, backlog));
                }

                keys.forEach(key -> storage.objects.put(key, PNG));
                cleanupAt(app, afterGrace.plusSeconds(59), storage.objects::remove).cleanDirectUploads();
                assertEquals(5, storage.objects.size());
                var recheck = cleanupAt(app, afterGrace.plusSeconds(60), storage.objects::remove);
                for (int remaining : List.of(3, 1, 0)) {
                    recheck.cleanDirectUploads();
                    assertEquals(remaining, storage.objects.size());
                }
                assertEquals(5L, count(db, backlog));
            }
        });
    }

    @Test
    @DisplayName("정리 권한을 얻은 뒤 DB 재확인에 실패하면 객체를 삭제하지 않는다")
    void v1SingleWriteKeepsObjectIfFinalDatabaseCheckFails() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var started = direct.start(request(OWNER, "uncertain-delete", "upload.png"));
                String key = uploadKey(started.getUploadUrl());
                storage.objects.put(key, PNG);
                var sessions = new JdbcDirectUploadCleanupAdapter(app.getBean(DataSource.class)) {
                    @Override
                    public boolean mayDelete(DirectUploadCleanupClaim claim, Instant now) {
                        assertEquals(key, claim.getObjectKey());
                        throw new DataAccessResourceFailureException("isolated final DB check failure");
                    }
                };
                var cleaner = cleanupAt(
                    sessions,
                    started.getSessionExpiresAt().plusSeconds(2),
                    storage.objects::remove
                );

                assertThrows(DataAccessResourceFailureException.class, cleaner::cleanDirectUploads);

                assertArrayEquals(PNG, storage.objects.get(key));
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM direct_upload_session WHERE cleanup_state='CLAIMED'"));
            }
        });
    }

    @Test
    @DisplayName("직접 업로드는 DB 등록 실패 후 이미 저장한 객체로 같은 미디어를 한 번만 완료한다")
    void retriesDirectPublicationAfterDatabaseFailure() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            rejectMediaInsert(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var started = direct.start(request(OWNER, "rollback", "upload.png"));
                UUID uploadId = started.getUploadId();
                String objectKey = uploadKey(started.getUploadUrl());
                storage.objects.put(objectKey, PNG);
                storage.beforeWrite = ignored -> {
                    throw new AssertionError("DB 등록 재시도에서 서버 PUT이 호출됐습니다");
                };

                assertThrows(DataAccessException.class, () -> direct.complete(OWNER, uploadId));

                assertArrayEquals(PNG, storage.objects.get(objectKey));
                assertEquals(0L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                assertEquals(
                    0L,
                    count(db, "SELECT COUNT(*) FROM direct_upload_session WHERE completed_at IS NOT NULL")
                );
                execute(db, "DROP TRIGGER reject_publication");
                UUID mediaId = direct.complete(OWNER, uploadId).orElseThrow().getMediaId();
                assertEquals(mediaId, direct.complete(OWNER, uploadId).orElseThrow().getMediaId());
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                assertEquals(1, storage.objects.size());
                assertArrayEquals(PNG, storage.objects.get(objectKey));
            }
        });
    }

    @Test
    @DisplayName("multipart는 DB 등록 실패 후 같은 요청만 기존 객체로 등록한다")
    void retriesMultipartPublicationAfterDatabaseFailure() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            rejectMediaInsert(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var uploads = app.getBean(UploadMediaUseCase.class);
                String key = "multipart-db-retry";
                String rowsForRequest = "SELECT COUNT(*) FROM media WHERE idempotency_key='multipart-db-retry'";

                assertThrows(DataAccessException.class, () -> uploads.uploadMedia(multipart(PNG, key)));
                assertEquals(0L, count(db, rowsForRequest));
                assertEquals(1, storage.objects.size());
                String objectKey = storage.objects.keySet().iterator().next();
                assertArrayEquals(PNG, storage.objects.get(objectKey));
                execute(db, "DROP TRIGGER reject_publication");

                byte[] changedBytes = PNG.clone();
                changedBytes[changedBytes.length - 1]++;
                assertAll(
                    () -> assertMultipartConflict(uploads, multipart(changedBytes, key)),
                    () -> assertMultipartConflict(
                        uploads,
                        multipart(PNG, key, "changed.png", MediaUsage.POST_ATTACHMENT)
                    ),
                    () -> assertMultipartConflict(
                        uploads,
                        multipart(PNG, key, "upload.png", MediaUsage.MEMBER_PROFILE)
                    ),
                    () -> assertEquals(0L, count(db, rowsForRequest)),
                    () -> {
                        UUID mediaId = uploads.uploadMedia(multipart(PNG, key)).getMediaId();
                        assertEquals(mediaId, uploads.uploadMedia(multipart(PNG, key)).getMediaId());
                        assertEquals(1L, count(db, rowsForRequest));
                    }
                );
                assertEquals(1, storage.objects.size());
                assertArrayEquals(PNG, storage.objects.get(objectKey));
            }
        });
    }

    @Test
    @DisplayName("multipart의 멱등성과 정렬 스키마 적용 후 기존 파일의 첨부·포기를 제공한다")
    void keepsMultipartAndLegacyAccessAfterPostOrderMigration() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var uploads = app.getBean(UploadMediaUseCase.class);
                var postPhotos = app.getBean(AttachPostMediaUseCase.class);
                var abandonPhotos = app.getBean(AbandonMediaUseCase.class);
                var media = app.getBean(MediaAccess.class);
                var result = uploads.uploadMedia(multipart(PNG, "multipart-idempotent"));
                assertEquals(
                    result.getMediaId(),
                    uploads.uploadMedia(multipart(PNG, "multipart-idempotent")).getMediaId()
                );
                byte[] differentContents = PNG.clone();
                differentContents[differentContents.length - 1]++;
                assertEquals(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    assertThrows(
                        BusinessException.class,
                        () -> uploads.uploadMedia(multipart(differentContents, "multipart-idempotent"))
                    ).getErrorCode()
                );

                assertEquals(OLD_POST, media.find(OLD_MEDIA).orElseThrow().getTargetId());
                postPhotos.attachPostMedia(OLD_POST, OLD_MEDIA, OWNER);
                assertEquals(
                    ErrorCode.MEDIA_IN_USE,
                    assertThrows(
                        BusinessException.class,
                        () -> postPhotos.attachPostMedia(UUID.randomUUID(), OLD_MEDIA, OWNER)
                    ).getErrorCode()
                );
                assertEquals(
                    ErrorCode.MEDIA_IN_USE,
                    assertThrows(BusinessException.class, () -> abandonPhotos.abandonMedia(OLD_MEDIA, OWNER))
                        .getErrorCode()
                );
                abandonPhotos.abandonMedia(result.getMediaId(), OWNER);
                assertTrue(media.find(result.getMediaId()).isEmpty());
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM media WHERE idempotency_key='multipart-idempotent'"));
                String evidence = "SELECT source, released_attachment_uuid, released_at FROM media_photo_cleanup";
                List<List<String>> firstEvidence = rows(db, evidence);
                assertEquals(1, firstEvidence.size());
                assertEquals("EXPLICIT_ABANDON", firstEvidence.get(0).get(0));
                assertNull(firstEvidence.get(0).get(1));
                assertNotNull(firstEvidence.get(0).get(2));
                abandonPhotos.abandonMedia(result.getMediaId(), OWNER);
                assertEquals(firstEvidence, rows(db, evidence));

                UUID oldAbandonment = uploads.uploadMedia(multipart(PNG, "legacy-abandonment")).getMediaId();
                execute(db, "UPDATE media SET abandoned_at='2026-01-02' WHERE uuid='" + oldAbandonment + "'");
                abandonPhotos.abandonMedia(oldAbandonment, OWNER);
                assertEquals(firstEvidence, rows(db, evidence));
                assertEquals(
                    List
                        .of(
                            "direct_upload_session",
                            "media",
                            "media_attachment",
                            "media_photo_cleanup",
                            "member_profile_photo",
                            "outbox",
                            "post_attachment_lock",
                            "post_attachment_operation"
                        ),
                    tables(db)
                );
            }
        });
    }

    @Test
    @DisplayName("정리 근거 저장이 실패하면 사진 포기도 취소되고 같은 요청으로 다시 포기할 수 있다")
    void rollsBackAbandonmentWhenCleanupEvidenceFails() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var abandon = app.getBean(AbandonMediaUseCase.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var files = app.getBean(GetPublishedMediaUseCase.class);
                UUID photo = uploads.uploadMedia(multipart(PNG, "rollback-photo-abandon")).getMediaId();
                String abandoned = "SELECT COUNT(*) FROM media WHERE abandoned_at IS NOT NULL AND uuid='" + photo + "'";
                execute(db, """
                    CREATE TRIGGER reject_photo_cleanup BEFORE INSERT ON media_photo_cleanup
                    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'isolated photo cleanup failure'
                    """);

                assertThrows(DataAccessException.class, () -> abandon.abandonMedia(photo, OWNER));
                assertEquals(0L, count(db, abandoned));
                assertEquals(0L, count(db, "SELECT COUNT(*) FROM media_photo_cleanup"));
                assertEquals(photo, files.getPublishedMedia(photo, OWNER).getDetail().getMediaId());

                execute(db, "DROP TRIGGER reject_photo_cleanup");
                abandon.abandonMedia(photo, OWNER);
                assertEquals(1L, count(db, abandoned));
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM media_photo_cleanup"));
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(photo, OWNER)).getErrorCode()
                );
            }
        });
    }

    @Test
    @DisplayName("같은 파일의 동시 첨부와 포기는 하나의 유효한 상태로 결정된다")
    void keepsConcurrentAttachmentAndAbandonConsistent() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var uploads = app.getBean(UploadMediaUseCase.class);
                var postPhotos = app.getBean(AttachPostMediaUseCase.class);
                var abandonPhotos = app.getBean(AbandonMediaUseCase.class);
                var media = app.getBean(MediaAccess.class);
                var pool = Executors.newFixedThreadPool(2);
                try {
                    for (boolean samePost : List.of(true, false)) {
                        UUID id = uploads.uploadMedia(multipart(PNG, "parallel-attach-" + samePost)).getMediaId();
                        UUID otherPost = samePost ? OLD_POST : UUID.randomUUID();
                        var start = new CyclicBarrier(2);
                        Runnable attachFirst = () -> postPhotos.attachPostMedia(OLD_POST, id, OWNER);
                        Runnable attachSecond = () -> postPhotos.attachPostMedia(otherPost, id, OWNER);
                        var first = pool.submit(() -> mutateAfterBarrier(start, attachFirst));
                        var second = pool.submit(() -> mutateAfterBarrier(start, attachSecond));
                        var firstFailure = first.get(10, TimeUnit.SECONDS);
                        var secondFailure = second.get(10, TimeUnit.SECONDS);

                        assertTrue(firstFailure == null || secondFailure == null);
                        assertEquals(
                            samePost ? null : ErrorCode.MEDIA_IN_USE,
                            firstFailure == null ? secondFailure : firstFailure
                        );
                        UUID winner = firstFailure == null ? OLD_POST : otherPost;
                        assertEquals(winner, media.find(id).orElseThrow().getTargetId());
                    }

                    UUID id = uploads.uploadMedia(multipart(PNG, "parallel-abandon")).getMediaId();
                    var start = new CyclicBarrier(2);
                    Runnable attachPost = () -> postPhotos.attachPostMedia(OLD_POST, id, OWNER);
                    var attach = pool.submit(() -> mutateAfterBarrier(start, attachPost));
                    var abandon = pool
                        .submit(() -> mutateAfterBarrier(start, () -> abandonPhotos.abandonMedia(id, OWNER)));
                    var attachFailure = attach.get(10, TimeUnit.SECONDS);
                    var abandonFailure = abandon.get(10, TimeUnit.SECONDS);
                    if (attachFailure == null) {
                        assertEquals(ErrorCode.MEDIA_IN_USE, abandonFailure);
                        assertEquals(OLD_POST, media.find(id).orElseThrow().getTargetId());
                    } else {
                        assertEquals(ErrorCode.NOT_FOUND, attachFailure);
                        assertNull(abandonFailure);
                        assertTrue(media.find(id).isEmpty());
                    }
                } finally {
                    pool.shutdownNow();
                }
            }
        });
    }

    @Test
    @DisplayName("기존 첨부의 순서를 보존하고 최종 목록으로 재정렬하며 빈 목록 재시도는 아무 연결도 남기지 않는다")
    void replacesOrderedPostAttachmentsAndRetriesWithoutChangingRows() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var postPhotos = app.getBean(AttachPostMediaUseCase.class);
                var media = app.getBean(MediaAccess.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var query = app.getBean(FindPostAttachmentsPort.class);
                var sync = app.getBean(SyncPostAttachmentsUseCase.class);

                UUID second = uploads.uploadMedia(multipart(PNG, "ordered-second")).getMediaId();
                UUID third = uploads.uploadMedia(multipart(PNG, "ordered-third")).getMediaId();
                UUID fourth = uploads.uploadMedia(multipart(PNG, "ordered-fourth")).getMediaId();
                postPhotos.attachPostMedia(OLD_POST, second, OWNER);
                postPhotos.attachPostMedia(OLD_POST, third, OWNER);
                assertEquals(List.of(OLD_MEDIA, second, third), orderedMedia(query, OLD_POST));
                String removedAttachmentId = single(
                    db,
                    "SELECT a.uuid FROM media_attachment a JOIN media m ON m.id=a.media_id WHERE m.uuid='" + second
                        + "'",
                    String.class
                );

                List<UUID> finalOrder = List.of(third, OLD_MEDIA, fourth);
                var replacement = new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, finalOrder);
                sync.sync(replacement);
                assertEquals(finalOrder, orderedMedia(query, OLD_POST));
                assertEquals(
                    "51",
                    single(db, "SELECT CAST(id AS CHAR) FROM media_attachment WHERE media_id=41", String.class)
                );
                assertTrue(media.find(second).isEmpty());
                String evidence = "SELECT source, released_attachment_uuid, released_at FROM media_photo_cleanup";
                List<List<String>> firstEvidence = rows(db, evidence);
                assertEquals(1, firstEvidence.size());
                assertEquals("POST_RELEASE", firstEvidence.get(0).get(0));
                assertEquals(removedAttachmentId, firstEvidence.get(0).get(1));
                assertNotNull(firstEvidence.get(0).get(2));

                String attachments = "SELECT id, media_id, sort_order FROM media_attachment ORDER BY id";
                var beforeRetry = rows(db, attachments);
                sync.sync(replacement);
                assertEquals(beforeRetry, rows(db, attachments));
                assertEquals(firstEvidence, rows(db, evidence));

                var unauthorized = new SyncPostAttachmentsRequestDto(OLD_POST, UUID.randomUUID(), List.of());
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> sync.sync(unauthorized)).getErrorCode()
                );
                assertEquals(beforeRetry, rows(db, attachments));

                var empty = new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, List.of());
                sync.sync(empty);
                sync.sync(empty);
                assertTrue(orderedMedia(query, OLD_POST).isEmpty());
                assertEquals(
                    0L,
                    count(db, "SELECT COUNT(*) FROM media_attachment WHERE target_uuid='" + OLD_POST + "'")
                );
                assertTrue(media.find(OLD_MEDIA).isEmpty());
                Instant future = Instant.parse("2100-01-01T00:00:00Z");
                var cleanup = app.getBean(PhotoCleanupTransactions.class);
                assertTrue(cleanup.findDue(future).isEmpty());
            }
        });
    }

    @Test
    @DisplayName("잘못된 미디어나 저장 오류가 섞인 최종 목록은 기존 연결과 순서를 보존한다")
    void preservesEntirePostAttachmentListOnValidationAndWriteFailures() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var postPhotos = app.getBean(AttachPostMediaUseCase.class);
                var media = app.getBean(MediaAccess.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var query = app.getBean(FindPostAttachmentsPort.class);
                var sync = app.getBean(SyncPostAttachmentsUseCase.class);

                UUID second = uploads.uploadMedia(multipart(PNG, "rollback-second")).getMediaId();
                UUID candidate = uploads.uploadMedia(multipart(PNG, "rollback-candidate")).getMediaId();
                UUID wrongOwner = uploads.uploadMedia(multipart(PNG, "rollback-other-owner")).getMediaId();
                execute(
                    db,
                    "UPDATE media SET uploader_uuid='" + UUID.randomUUID() + "' WHERE uuid='" + wrongOwner + "'"
                );
                postPhotos.attachPostMedia(OLD_POST, second, OWNER);

                List<UUID> initialOrder = List.of(OLD_MEDIA, second);
                var duplicate = new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, List.of(second, candidate, second));
                assertEquals(
                    ErrorCode.INVALID_UPLOAD_INPUT,
                    assertThrows(BusinessException.class, () -> sync.sync(duplicate)).getErrorCode()
                );
                assertEquals(initialOrder, orderedMedia(query, OLD_POST));
                assertTrue(media.find(OLD_MEDIA).isPresent());
                assertNull(media.find(candidate).orElseThrow().getTargetId());
                for (UUID rejected : List.of(UUID.randomUUID(), wrongOwner)) {
                    var invalid = new SyncPostAttachmentsRequestDto(
                        OLD_POST,
                        OWNER,
                        List.of(second, candidate, rejected)
                    );
                    assertEquals(
                        ErrorCode.NOT_FOUND,
                        assertThrows(BusinessException.class, () -> sync.sync(invalid)).getErrorCode()
                    );
                    assertEquals(initialOrder, orderedMedia(query, OLD_POST));
                }

                execute(db, """
                    CREATE TRIGGER reject_post_attachment_insert BEFORE INSERT ON media_attachment
                    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'attachment storage failure'
                    """);
                var valid = new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, List.of(second, candidate));
                assertThrows(DataAccessException.class, () -> sync.sync(valid));
                assertEquals(initialOrder, orderedMedia(query, OLD_POST));
                assertTrue(media.find(OLD_MEDIA).isPresent());
                assertNull(media.find(candidate).orElseThrow().getTargetId());
            }
        });
    }

    @Test
    @DisplayName("빈 게시글에서 동시 PUT 두 건이 실행돼도 최종 목록은 입력 두 목록 중 하나다")
    void serializesConcurrentReplacementOfInitiallyEmptyPost() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var uploads = app.getBean(UploadMediaUseCase.class);
                var query = app.getBean(FindPostAttachmentsPort.class);
                var sync = app.getBean(SyncPostAttachmentsUseCase.class);
                UUID post = UUID.randomUUID();
                UUID left = uploads.uploadMedia(multipart(PNG, "parallel-replacement-left")).getMediaId();
                UUID right = uploads.uploadMedia(multipart(PNG, "parallel-replacement-right")).getMediaId();
                var first = new SyncPostAttachmentsRequestDto(post, OWNER, List.of(left));
                var second = new SyncPostAttachmentsRequestDto(post, OWNER, List.of(right));
                var barrier = new CyclicBarrier(2);
                var pool = Executors.newFixedThreadPool(2);
                try {
                    var firstResult = pool.submit(() -> mutateAfterBarrier(barrier, () -> sync.sync(first)));
                    var secondResult = pool.submit(() -> mutateAfterBarrier(barrier, () -> sync.sync(second)));
                    assertNull(firstResult.get(10, TimeUnit.SECONDS));
                    assertNull(secondResult.get(10, TimeUnit.SECONDS));
                    assertTrue(List.of(List.of(left), List.of(right)).contains(orderedMedia(query, post)));
                } finally {
                    pool.shutdownNow();
                }
            }
        });
    }

    @Test
    @DisplayName("이전 버전의 POST 뒤 새 POST가 붙고 증분 재실행 뒤에도 GET 순서와 연결 행을 유지한다")
    void keepsOrderAcrossLegacyAndCurrentAppendAndMigrationRerun() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var postPhotos = app.getBean(AttachPostMediaUseCase.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var query = app.getBean(FindPostAttachmentsPort.class);
                UUID olderAppend = uploads.uploadMedia(multipart(PNG, "append-from-old")).getMediaId();
                UUID newerAppend = uploads.uploadMedia(multipart(PNG, "append-from-new")).getMediaId();

                execute(db, """
                    INSERT INTO media_attachment (uuid, media_id, target_type, target_uuid, created_at)
                    SELECT UUID(), id, 'POST', '%s', CURRENT_TIMESTAMP FROM media WHERE uuid='%s'
                    """.formatted(OLD_POST, olderAppend));
                postPhotos.attachPostMedia(OLD_POST, newerAppend, OWNER);

                List<UUID> expected = List.of(OLD_MEDIA, olderAppend, newerAppend);
                assertEquals(expected, orderedMedia(query, OLD_POST));
                var items = query.findPostAttachments(List.of(OLD_POST.toString()));
                assertTrue(items.get(0).getSortOrder() < items.get(1).getSortOrder());
                assertTrue(items.get(1).getSortOrder() < items.get(2).getSortOrder());

                String attachments = "SELECT id, uuid, media_id FROM media_attachment ORDER BY id";
                var beforeRerun = rows(db, attachments);
                var ordersBeforeRerun = items.stream().map(attachment -> attachment.getSortOrder()).toList();
                run(db, "07-post-attachment-order.sql");
                assertEquals(beforeRerun, rows(db, attachments));
                assertEquals(expected, orderedMedia(query, OLD_POST));
                assertEquals(
                    ordersBeforeRerun,
                    query
                        .findPostAttachments(List.of(OLD_POST.toString()))
                        .stream()
                        .map(attachment -> attachment.getSortOrder())
                        .toList()
                );
            }
        });
    }

    @Test
    @DisplayName("게시글 원본 보관 확정 후 늦은 빈 목록과 사진 추가는 기존 연결을 건드리지 못한다")
    void retainsPostPhotosAgainstLateChanges() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var postPhotos = app.getBean(AttachPostMediaUseCase.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var query = app.getBean(FindPostAttachmentsPort.class);
                var sync = app.getBean(SyncPostAttachmentsUseCase.class);
                var retain = app.getBean(RetainPostPhotosUseCase.class);
                UUID newPhoto = uploads.uploadMedia(multipart(PNG, "after-post-retention")).getMediaId();

                retain.retain(OLD_POST);
                retain.retain(OLD_POST);
                var empty = new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, List.of());
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> sync.sync(empty)).getErrorCode()
                );
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> postPhotos.attachPostMedia(OLD_POST, newPhoto, OWNER))
                        .getErrorCode()
                );
                assertEquals(List.of(OLD_MEDIA), orderedMedia(query, OLD_POST));
                assertEquals(0L, count(db, "SELECT COUNT(*) FROM media_photo_cleanup"));
            }
        });
    }

    @Test
    @DisplayName("사진 포기는 24시간 경계부터 요청할 수 있고 만료된 실행권은 삭제 상태를 바꾸지 못한다")
    void claimsOnlyDuePhotosAndFencesStaleClaim() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var abandonPhotos = app.getBean(AbandonMediaUseCase.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var cleanup = app.getBean(PhotoCleanupTransactions.class);
                UUID photo = uploads.uploadMedia(multipart(PNG, "photo-cleanup-boundary")).getMediaId();
                abandonPhotos.abandonMedia(photo, OWNER);
                long photoId = single(db, "SELECT id FROM media WHERE uuid='" + photo + "'", Long.class);
                execute(db, """
                    UPDATE media m JOIN media_photo_cleanup c ON c.media_id = m.id
                    SET m.abandoned_at='2026-01-02 00:00:00.123456', c.released_at='2026-01-02 00:00:00.123456'
                    WHERE m.id=
                    """ + photoId);

                Instant released = Instant.parse("2026-01-02T00:00:00.123456Z");
                Instant exactlyDue = released.plus(Duration.ofHours(24));
                Instant beforeDue = exactlyDue.minus(1, ChronoUnit.MICROS);
                Instant firstExpiry = exactlyDue.plusSeconds(300);
                UUID firstToken = UUID.randomUUID();
                UUID secondToken = UUID.randomUUID();
                assertTrue(cleanup.findDue(beforeDue).isEmpty());
                assertFalse(cleanup.claim(photoId, beforeDue, beforeDue, firstToken));
                var candidates = cleanup.findDue(exactlyDue);
                assertEquals(1, candidates.size());
                assertEquals(photoId, candidates.get(0).getMediaId());
                assertEquals(
                    single(db, "SELECT CONVERT(object_key USING utf8mb4) FROM media WHERE id=" + photoId, String.class),
                    candidates.get(0).getObjectKey()
                );
                assertTrue(cleanup.claim(photoId, exactlyDue, exactlyDue, firstToken));
                assertTrue(cleanup.findDue(exactlyDue).isEmpty());
                assertFalse(cleanup.claim(photoId, exactlyDue, exactlyDue, secondToken));
                assertTrue(cleanup.claim(photoId, firstExpiry, firstExpiry, secondToken));

                String deletedAt = "SELECT CAST(deleted_at AS CHAR) FROM media WHERE id=" + photoId;
                cleanup.markDeleted(photoId, firstToken, firstExpiry);
                assertNull(single(db, deletedAt, String.class));
                cleanup.markDeleted(photoId, secondToken, firstExpiry);
                assertEquals("2026-01-03 00:05:00.123456", single(db, deletedAt, String.class));
                assertTrue(cleanup.findDue(firstExpiry.plusSeconds(300)).isEmpty());
            }
        });
    }

    @Test
    @DisplayName("게시글 작업 키를 동시에 재전송해도 한 번만 적용하고 보관 이후 최초 성공을 재현한다")
    void replaysPostOperationsWithoutReapplyingThemAfterRetention() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var ops = app.getBean(PostAttachmentOperationUseCase.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var query = app.getBean(FindPostAttachmentsPort.class);
                UUID photo = uploads.uploadMedia(multipart(PNG, "keyed-link")).getMediaId();
                var barrier = new CyclicBarrier(2);
                var pool = Executors.newFixedThreadPool(2);
                Runnable link = () -> ops.link("first", OLD_POST, photo, OWNER);
                try {
                    var one = pool.submit(() -> mutateAfterBarrier(barrier, link));
                    var two = pool.submit(() -> mutateAfterBarrier(barrier, link));
                    assertNull(one.get(10, TimeUnit.SECONDS));
                    assertNull(two.get(10, TimeUnit.SECONDS));
                } finally {
                    pool.shutdownNow();
                }
                assertEquals(List.of(OLD_MEDIA, photo), orderedMedia(query, OLD_POST));
                assertEquals(1, count(db, "SELECT COUNT(*) FROM post_attachment_operation"));
                expectPostError(ErrorCode.IDEMPOTENCY_CONFLICT, () -> ops.retain("first", OLD_POST));
                expectPostError(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    () -> ops.link("first", UUID.randomUUID(), photo, OWNER)
                );
                expectPostError(ErrorCode.IDEMPOTENCY_CONFLICT, () -> ops.link("first", OLD_POST, OLD_MEDIA, OWNER));
                var replace = new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, List.of(OLD_MEDIA));
                ops.replace("second", replace);
                String evidence = "SELECT source, released_attachment_uuid, released_at FROM media_photo_cleanup";
                var initial = rows(db, evidence);
                assertEquals("POST_RELEASE_KEYED", initial.get(0).get(0));
                ops.retain("third", OLD_POST);
                ops.retain("third", OLD_POST);
                link.run();
                ops.replace("second", replace);
                assertEquals(initial, rows(db, evidence));
                assertEquals(List.of(OLD_MEDIA), orderedMedia(query, OLD_POST));
                var empty = new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, List.of());
                expectPostError(ErrorCode.IDEMPOTENCY_CONFLICT, () -> ops.replace("second", empty));
                expectPostError(ErrorCode.NOT_FOUND, () -> ops.replace("late", empty));
                assertEquals(List.of(OLD_MEDIA), orderedMedia(query, OLD_POST));
                var cleanup = app.getBean(PhotoCleanupTransactions.class);
                long id = single(db, "SELECT id FROM media WHERE uuid='" + photo + "'", Long.class);
                Instant due = Instant.now().plus(Duration.ofDays(2));
                assertEquals(1, cleanup.findDue(due).size());
                assertEquals(id, cleanup.findDue(due).get(0).getMediaId());
                UUID token = UUID.randomUUID();
                assertTrue(cleanup.claim(id, due, due, token));
                cleanup.markDeleted(id, token, due);
                assertEquals(1, count(db, "SELECT COUNT(*) FROM media WHERE deleted_at IS NOT NULL AND id=" + id));
            }
        });
    }

    @Test
    @DisplayName("여섯 번째 연결의 확정 실패를 빈 목록 변경 뒤에도 재현하며 동영상은 정리에서 제외한다")
    void replaysRejectedSixthLinkAndProtectsReleasedVideo() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var ops = app.getBean(PostAttachmentOperationUseCase.class);
                var uploads = app.getBean(UploadMediaUseCase.class);
                var query = app.getBean(FindPostAttachmentsPort.class);
                for (int i = 1; i < 5; i++) {
                    UUID photo = uploads.uploadMedia(multipart(PNG, "photo-" + i)).getMediaId();
                    ops.link("link-" + i, OLD_POST, photo, OWNER);
                }
                UUID sixth = uploads.uploadMedia(multipart(PNG, "photo-6")).getMediaId();
                List<UUID> five = orderedMedia(query, OLD_POST);
                var tooMany = new ArrayList<>(five);
                tooMany.add(sixth);
                expectPostError(
                    ErrorCode.INVALID_UPLOAD_INPUT,
                    () -> ops.replace("oversize", new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, tooMany))
                );
                expectPostError(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    () -> ops.replace("oversize", new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, five))
                );
                Runnable retry = () -> ops.link("sixth", OLD_POST, sixth, OWNER);
                expectPostError(ErrorCode.INVALID_UPLOAD_INPUT, retry);
                assertEquals(5, orderedMedia(query, OLD_POST).size());
                execute(db, "UPDATE media SET content_type='video/mp4' WHERE uuid='" + OLD_MEDIA + "'");
                ops.replace("clear", new SyncPostAttachmentsRequestDto(OLD_POST, OWNER, List.of()));
                expectPostError(ErrorCode.INVALID_UPLOAD_INPUT, retry);
                assertTrue(orderedMedia(query, OLD_POST).isEmpty());
                ops.link("new", OLD_POST, sixth, OWNER);
                assertEquals(List.of(sixth), orderedMedia(query, OLD_POST));
                var cleanup = app.getBean(PhotoCleanupTransactions.class);
                Instant future = Instant.now().plus(Duration.ofDays(2));
                long video = single(db, "SELECT id FROM media WHERE uuid='" + OLD_MEDIA + "'", Long.class);
                assertEquals(4, cleanup.findDue(future).size());
                assertFalse(cleanup.claim(video, future, future, UUID.randomUUID()));
            }
        });
    }

    private static void expectPostError(ErrorCode code, Runnable action) {
        assertEquals(code, assertThrows(BusinessException.class, action::run).getErrorCode());
    }

    @Test
    @DisplayName("회원 해제는 소유자와 연결 ID를 검증하고 현재 사진과 재선택 사진을 보호한다")
    void protectsCurrentAndReselectedMemberPhotosOnLateAndRepeatedRelease() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage();
                var app = openApplication(db.getCatalog(), storage, PROFILE_WRITE)) {
                var uploads = app.getBean(DirectUploadUseCase.class);
                var photos = app.getBean(ManageProfilePhotoUseCase.class);
                var events = app.getBean(ApplyMemberProfilePhotoUseCase.class);
                var releases = app.getBean(ReleaseMemberPhotoUseCase.class);
                var cleanup = app.getBean(PhotoCleanupTransactions.class);
                UUID first = uploadProfile(uploads, storage, "member-release-a");
                UUID second = uploadProfile(uploads, storage, "member-release-b");
                UUID attachment = photos.attach(OWNER, first).getAttachmentId();
                UUID next = photos.attach(OWNER, second).getAttachmentId();
                Instant at = Instant.now().truncatedTo(ChronoUnit.MICROS);
                Instant due = at.plus(Duration.ofDays(1));
                long id = single(db, "SELECT id FROM media WHERE uuid='" + first + "'", Long.class);
                long secondId = single(db, "SELECT id FROM media WHERE uuid='" + second + "'", Long.class);
                releases.release(UUID.randomUUID(), attachment, at);
                releases.release(OWNER, UUID.randomUUID(), at);
                assertEquals(0, count(db, "SELECT COUNT(*) FROM media_photo_cleanup"));
                releases.release(OWNER, attachment, at);
                releases.release(OWNER, attachment, at.plusSeconds(60));
                assertEquals(1, count(db, "SELECT COUNT(*) FROM media_photo_cleanup"));
                assertTrue(cleanup.findDue(due).isEmpty());
                events.apply(OWNER, first, false, UUID.randomUUID(), 0, 1, null);
                assertFalse(cleanup.claim(id, due, due, UUID.randomUUID()));
                events.apply(OWNER, second, false, UUID.randomUUID(), 0, 2, null);
                assertTrue(cleanup.findDue(due.minus(1, ChronoUnit.MICROS)).isEmpty());
                assertEquals(id, cleanup.findDue(due).get(0).getMediaId());
                assertEquals(attachment, photos.attach(OWNER, first).getAttachmentId());
                assertFalse(cleanup.claim(id, due, due, UUID.randomUUID()));
                events.apply(OWNER, first, false, UUID.randomUUID(), 0, 3, null);
                releases.release(OWNER, attachment, at);
                assertTrue(cleanup.findDue(due).isEmpty());
                releases.release(OWNER, next, at);
                UUID token = UUID.randomUUID();
                assertTrue(cleanup.claim(secondId, due, due, token));
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> photos.attach(OWNER, second)).getErrorCode()
                );
                cleanup.markDeleted(secondId, token, due);
                events.apply(OWNER, null, true, UUID.randomUUID(), 0, 4, null);
                assertFalse(cleanup.claim(id, due, due, UUID.randomUUID()));
                assertEquals(
                    1,
                    count(db, "SELECT COUNT(*) FROM media WHERE deleted_at IS NOT NULL AND id=" + secondId)
                );
            }
        });
    }

    @Test
    @DisplayName("해제 수신 뒤 같은 사진의 연결을 다시 요청해도 새 회원 스냅샷이 확정될 때까지 접근을 차단한다")
    void keepsReleasedPhotoPrivateUntilReselectionIsConfirmed() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            run(db, "04-direct-upload-single-write.sql");
            run(db, "05-direct-upload-usage.sql");
            migratePhotoCleanup(db);
            try (var storage = new MemoryStorage();
                var app = openApplication(db.getCatalog(), storage, PROFILE_WRITE)) {
                var photos = app.getBean(ManageProfilePhotoUseCase.class);
                var events = app.getBean(ApplyMemberProfilePhotoUseCase.class);
                var releases = app.getBean(ReleaseMemberPhotoUseCase.class);
                var files = app.getBean(GetPublishedMediaUseCase.class);
                UUID photo = uploadProfile(app.getBean(DirectUploadUseCase.class), storage, "member-reselected");
                UUID attachment = photos.attach(OWNER, photo).getAttachmentId();
                UUID event = UUID.randomUUID();
                events.apply(OWNER, photo, false, event, 0, 1, null);
                assertTrue(files.getPublishedMedia(photo, null).isPublicFile());
                Instant releasedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
                releases.release(OWNER, attachment, releasedAt);
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(photo, null)).getErrorCode()
                );
                photos.attach(OWNER, photo);
                events.apply(OWNER, photo, false, event, 0, 2, null);
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(photo, null)).getErrorCode()
                );
                events.apply(OWNER, photo, false, UUID.randomUUID(), 0, 3, null);
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(photo, null)).getErrorCode()
                );
                events.apply(OWNER, photo, false, UUID.randomUUID(), 0, 4, releasedAt.minusSeconds(1));
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(photo, null)).getErrorCode()
                );
                events.apply(OWNER, photo, false, UUID.randomUUID(), 0, 5, releasedAt);
                assertEquals(
                    ErrorCode.NOT_FOUND,
                    assertThrows(BusinessException.class, () -> files.getPublishedMedia(photo, null)).getErrorCode()
                );
                events.apply(OWNER, photo, false, UUID.randomUUID(), 0, 6, releasedAt.plusSeconds(1));
                releases.release(OWNER, attachment, releasedAt);
                assertTrue(files.getPublishedMedia(photo, null).isPublicFile());
            }
        });
    }

    private static void migratePhotoCleanup(Connection db) throws IOException, SQLException {
        run(db, "06-member-profile-photo.sql");
        run(db, "07-post-attachment-order.sql");
        run(db, "09-post-photo-retention.sql");
        run(db, "10-photo-cleanup.sql");
        run(db, "11-post-attachment-operation.sql");
        run(db, "12-member-photo-release.sql");
        run(db, "12-member-photo-release.sql");
    }

    private static List<UUID> orderedMedia(FindPostAttachmentsPort query, UUID postId) {
        return query
            .findPostAttachments(List.of(postId.toString()))
            .stream()
            .map(attachment -> UUID.fromString(attachment.getMediaId()))
            .toList();
    }

    private static ErrorCode mutateAfterBarrier(CyclicBarrier start, Runnable mutation) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            mutation.run();
            return null;
        } catch (BusinessException error) {
            return error.getErrorCode();
        }
    }

    private static void assertTeamSchemaUnchanged(Connection db) throws SQLException {
        assertEquals(List.of("media", "media_attachment", "outbox"), tables(db));
        assertEquals(0L, count(db, """
            SELECT COUNT(*) FROM information_schema.COLUMNS
            WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='media' AND COLUMN_NAME='direct_upload_uuid'
            """));
    }

    private static void rejectMediaInsert(Connection db) throws SQLException {
        execute(db, """
            CREATE TRIGGER reject_publication BEFORE INSERT ON media
            FOR EACH ROW
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'isolated test failure'
            """);
    }

    private static void assertMultipartConflict(UploadMediaUseCase uploads, UploadMediaRequestDto request) {
        var conflict = assertThrows(BusinessException.class, () -> uploads.uploadMedia(request));
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.getErrorCode());
    }

    private static UploadMediaRequestDto multipart(byte[] contents, String key) {
        return multipart(contents, key, "upload.png", MediaUsage.POST_ATTACHMENT);
    }

    private static UploadMediaRequestDto multipart(byte[] contents, String key, String fileName, MediaUsage usage) {
        return UploadMediaRequestDto.of(OWNER, usage, fileName, "image/png", new ByteArrayInputStream(contents), key);
    }

    private static DirectUploadStartRequestDto request(UUID owner, String key, String fileName) {
        return new DirectUploadStartRequestDto(
            owner,
            key,
            MediaUsage.POST_ATTACHMENT,
            fileName,
            "image/png",
            (long) PNG.length
        );
    }

    private static String uploadKey(String fixtureUrl) {
        return URI.create(fixtureUrl).getPath().substring(1);
    }

    private static void seedLegacyDirectSession(Connection db, UUID uploadId) throws SQLException {
        try (var statement = db.prepareStatement("""
            INSERT INTO direct_upload_session (upload_uuid, uploader_uuid, idempotency_key, file_name, content_type,
                size_bytes, created_at, expires_at)
            VALUES (UUID_TO_BIN(?), UUID_TO_BIN(?), 'legacy-before-single-write', 'upload.png', 'image/png', ?,
                UTC_TIMESTAMP(6) - INTERVAL 10 MINUTE, UTC_TIMESTAMP(6) + INTERVAL 20 MINUTE)
            """)) {
            statement.setString(1, uploadId.toString());
            statement.setString(2, OWNER.toString());
            statement.setLong(3, PNG.length);
            statement.executeUpdate();
        }
    }

    private static void seedCompletedLegacyDirectUpload(Connection db, UUID uploadId, UUID mediaId, String objectKey)
        throws Exception {
        try (var session = db.prepareStatement("""
            INSERT INTO direct_upload_session (upload_uuid, uploader_uuid, idempotency_key, file_name, content_type,
                size_bytes, created_at, expires_at, completed_at)
            VALUES (UUID_TO_BIN(?), UUID_TO_BIN(?), 'legacy-completed', 'upload.png', 'image/png', ?,
                UTC_TIMESTAMP(6) - INTERVAL 30 MINUTE, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6) - INTERVAL 5 MINUTE)
            """); var media = db.prepareStatement("""
            INSERT INTO media (uuid, uploader_uuid, object_key, media_usage, file_name, content_type,
                file_size, created_at, updated_at, direct_upload_uuid, checksum_sha256)
            VALUES (?, ?, ?, 'POST_ATTACHMENT', 'upload.png', 'image/png', ?,
                UTC_TIMESTAMP(6) - INTERVAL 5 MINUTE, UTC_TIMESTAMP(6) - INTERVAL 5 MINUTE, UUID_TO_BIN(?), ?)
            """)) {
            session.setString(1, uploadId.toString());
            session.setString(2, OWNER.toString());
            session.setLong(3, PNG.length);
            session.executeUpdate();
            media.setString(1, mediaId.toString());
            media.setString(2, OWNER.toString());
            media.setBytes(3, objectKey.getBytes(StandardCharsets.UTF_8));
            media.setLong(4, PNG.length);
            media.setString(5, uploadId.toString());
            media.setBytes(6, MessageDigest.getInstance("SHA-256").digest(PNG));
            media.executeUpdate();
        }
    }

    private static CleanDirectUploadsService cleanupAt(
        ConfigurableApplicationContext app,
        Instant time,
        DeleteDirectUploadObjectPort objects
    ) {
        return cleanupAt(new JdbcDirectUploadCleanupAdapter(app.getBean(DataSource.class)), time, objects);
    }

    private static CleanDirectUploadsService cleanupAt(
        JdbcDirectUploadCleanupAdapter sessions,
        Instant time,
        DeleteDirectUploadObjectPort objects
    ) {
        return new CleanDirectUploadsService(
            sessions,
            objects,
            Clock.fixed(time, ZoneOffset.UTC),
            Duration.ofSeconds(1),
            Duration.ofMinutes(1),
            Duration.ofMinutes(1),
            2,
            2
        );
    }

    private static ConfigurableApplicationContext openApplication(
        String schema,
        MemoryStorage storage,
        String... options
    ) {
        var args = new ArrayList<>(
            List
                .of(
                    "--spring.datasource.url=" + UploadJobMySqlIntegrationTest.withDatabase(testUrl(), schema),
                    "--spring.datasource.username=" + required("MEDIA_TEST_DB_USER"),
                    "--spring.datasource.password=" + required("MEDIA_TEST_DB_PASSWORD"),
                    "--spring.jpa.hibernate.ddl-auto=none",
                    "--media.s3.bucket=test-bucket",
                    "--media.s3.region=us-east-1",
                    "--media.s3.prefix=",
                    "--media.direct-upload.enabled=true",
                    "--eureka.client.enabled=false"
                )
        );
        args.addAll(List.of(options));
        return new SpringApplicationBuilder(MediaApplication.class).web(WebApplicationType.NONE).initializers(app -> {
            var context = (GenericApplicationContext) app;
            context.addBeanFactoryPostProcessor(beans -> beans.registerSingleton("s3MediaObjectStorage", storage));
            context
                .registerBean(
                    PresignDirectUploadPort.class,
                    () -> (key, size, lifetime) -> "https://fixture.invalid/" + key
                );
        }).run(args.toArray(String[]::new));
    }

    private static void withTeamSchema(SqlTest test) throws Exception {
        String schema = "media_v1_" + UUID.randomUUID().toString().replace("-", "");
        String user = required("MEDIA_TEST_DB_USER");
        String password = required("MEDIA_TEST_DB_PASSWORD");
        try (var admin = DriverManager.getConnection(testUrl(), user, password)) {
            execute(admin, "CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
            try (var db = DriverManager
                .getConnection(UploadJobMySqlIntegrationTest.withDatabase(testUrl(), schema), user, password)) {
                ScriptUtils
                    .executeSqlScript(
                        db,
                        new EncodedResource(
                            new ClassPathResource("db/fixture/team_media_v1_base.sql"),
                            StandardCharsets.UTF_8
                        )
                    );
                execute(db, """
                    INSERT INTO media VALUES
                    (41, '00000000-0000-0000-0000-000000000041', '00000000-0000-0000-0000-000000000042',
                     '기존 🐶.png', 'image/png', '이전/파일 🐶.png', 11, NULL,
                     '2026-01-01', '2026-01-01'),
                    (42, '00000000-0000-0000-0000-000000000043', '00000000-0000-0000-0000-000000000042',
                     'unknown.png', 'image/png', 'old/unknown.png', 12, '2026-01-02',
                     '2026-01-01', '2026-01-02')
                    """);
                execute(db, """
                    INSERT INTO media_attachment VALUES
                    (51, '00000000-0000-0000-0000-000000000051', 41, 'POST',
                     '00000000-0000-0000-0000-000000000052', '2026-01-01')
                    """);
                execute(db, """
                    INSERT INTO outbox VALUES
                    (61, '00000000-0000-0000-0000-000000000061', 'MEDIA_TEST', '00000000-0000-0000-0000-000000000041',
                     '{"retained":true}', '2026-01-01 00:00:00.234567', NULL)
                    """);
                test.run(db);
            } finally {
                execute(admin, "DROP DATABASE " + schema);
            }
        }
    }

    private static void run(Connection db, String file) throws IOException, SQLException {
        String sql = Files.readString(SCRIPTS.resolve(file)).replace("'svc_media'", "'" + db.getCatalog() + "'");
        var resource = new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8), file);
        ScriptUtils.executeSqlScript(db, new EncodedResource(resource, StandardCharsets.UTF_8));
    }

    private static String testUrl() {
        String url = required("MEDIA_TEST_JDBC_URL");
        if (!url.matches("jdbc:mysql://(?:127\\.0\\.0\\.1|localhost|\\[::1\\])(?::[0-9]+)?(?:/[^?]*)?(?:\\?.*)?")) {
            throw new IllegalArgumentException("Expected the isolated MySQL loopback URL");
        }
        return url;
    }

    private static String required(String variable) {
        String value = System.getenv(variable);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(variable + " is required for isolated MySQL test");
        }
        return value;
    }

    private static List<String> tables(Connection db) throws SQLException {
        return rows(db, """
            SELECT TABLE_NAME FROM information_schema.TABLES
            WHERE TABLE_SCHEMA=DATABASE() ORDER BY TABLE_NAME
            """).stream().map(row -> row.get(0)).toList();
    }

    private static List<List<String>> rows(Connection db, String query) throws SQLException {
        try (var sql = db.createStatement(); var result = sql.executeQuery(query)) {
            var rows = new ArrayList<List<String>>();
            int columns = result.getMetaData().getColumnCount();
            while (result.next()) {
                var row = new ArrayList<String>();
                for (int column = 1; column <= columns; column++) {
                    row.add(result.getString(column));
                }
                rows.add(row);
            }
            return rows;
        }
    }

    private static long count(Connection db, String query) throws SQLException {
        return single(db, query, Long.class);
    }

    private static <T> T single(Connection db, String query, Class<T> type) throws SQLException {
        try (var sql = db.createStatement(); var row = sql.executeQuery(query)) {
            assertTrue(row.next());
            return row.getObject(1, type);
        }
    }

    private static void execute(Connection db, String query) throws SQLException {
        try (var sql = db.createStatement()) {
            sql.execute(query);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS), "expected concurrent request to arrive");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    @FunctionalInterface
    private interface SqlTest {
        void run(Connection db) throws Exception;
    }

    private static final class MemoryStorage extends S3MediaObjectStorageAdapter {
        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
        private final Map<String, ObservedObject> metadata = new ConcurrentHashMap<>();
        private Consumer<String> beforeRead = key -> {
        };
        private Consumer<String> beforeWrite = key -> {
        };

        MemoryStorage() {
            super(S3Client.builder().region(Region.US_EAST_1), "fixture");
        }

        @Override
        public InputStream getMediaObject(String key) {
            beforeRead.accept(key);
            byte[] found = objects.get(key);
            if (found == null) {
                throw new StorageException(StorageFailure.OBJECT_NOT_FOUND, key);
            }
            return new ByteArrayInputStream(found);
        }

        @Override
        public Optional<ObservedObject> getMediaObjectMetadata(String key) {
            return Optional.ofNullable(metadata.get(key));
        }

        @Override
        public void createMediaObject(String key, Path file, MediaType mediaType, long size, String checksum) {
            createMediaObject(key, file, mediaType, size, checksum, null);
        }

        @Override
        public void createMediaObject(
            String key,
            Path file,
            MediaType mediaType,
            long size,
            String checksum,
            String publicationRequestSha256
        ) {
            beforeWrite.accept(key);
            try {
                byte[] contents = Files.readAllBytes(file);
                assertEquals(size, contents.length);
                if (objects.putIfAbsent(key, contents) != null) {
                    throw new StorageException(StorageFailure.KEY_CONFLICT, key);
                }
                metadata
                    .put(
                        key,
                        ObservedObject
                            .of(key, size, mediaType.getMimeType(), checksum, "FULL_OBJECT", publicationRequestSha256)
                    );
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        }
    }
}
