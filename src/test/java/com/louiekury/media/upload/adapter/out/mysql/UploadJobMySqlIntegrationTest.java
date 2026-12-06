package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.upload.adapter.in.scheduler.UploadRecoverySchedulerAdapter;
import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadJobPersistenceMapper;
import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadRecoveryCheckpointMapper;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadJobJpaRepository;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadRecoveryCheckpointRepository;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.model.UploadRecoveryCheckpoint;
import com.louiekury.media.upload.application.port.in.command.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.command.CreatePreparedUploadUseCase;
import com.louiekury.media.upload.application.port.in.command.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.command.RecoverUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadRequestDto;
import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import com.louiekury.media.upload.application.port.out.RecordUploadRecoveryObservationPort;
import com.louiekury.media.upload.application.port.out.UploadRecoveryCheckpointPort;
import com.louiekury.media.upload.application.service.command.CreatePreparedUploadService;
import com.louiekury.media.upload.application.service.command.RecheckUploadJobsService;
import com.louiekury.media.upload.application.service.command.RecoverUploadJobService;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.sun.net.httpserver.HttpServer;
import jakarta.persistence.EntityManagerFactory;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptStatementFailedException;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Run explicitly against an isolated, empty test database; never against application data. */
class UploadJobMySqlIntegrationTest {
    private static final String COMPLETION_MIGRATION = "V4__complete_upload_job.sql";
    private static final String PUBLICATION_MIGRATION = "V5__publish_media.sql";
    private static final String ACCESS_MIGRATION = "V6__media_access.sql";
    private static final String CHECKPOINT_MIGRATION = "V7__upload_recovery_checkpoint.sql";
    private static final String OBSERVATION_MIGRATION = "V8__long_pending_upload_observation.sql";
    private static final String DIRECT_UPLOAD_MIGRATION = "V9__create_direct_upload_session.sql";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 1, 2};

    @Test
    @DisplayName("V5는 기존 미디어와 첨부를 보존하고 중간 적용 상태와 재실행을 처리한다")
    void migratesLegacyMediaWithAttachments() throws Exception {
        for (boolean partiallyApplied : List.of(false, true)) {
            withLegacyMedia(connection -> {
                if (partiallyApplied) {
                    applyFixture(connection, "partial_v5_upload_job.sql");
                }
                applyMigrations(connection, PUBLICATION_MIGRATION);
                assertMigratedLegacyMedia(connection);
                assertStoresFourByteFileName(connection);
                applyMigrations(connection, PUBLICATION_MIGRATION);
                assertMigratedLegacyMedia(connection);
            });
        }
    }

    private static void assertStoresFourByteFileName(Connection connection) throws SQLException {
        assertEquals(1, insertUploadJobWithStatus(connection, "COMPLETED"));
        String fileName = "🐕.png";
        String mediaUuid = UUID.randomUUID().toString();
        try (var insert = connection.prepareStatement("""
                INSERT INTO media (uuid, uploader_uuid, upload_job_uuid, object_key, media_usage, file_name,
                                   content_type, file_size, created_at, updated_at)
                SELECT ?, BIN_TO_UUID(uploader_uuid), job_uuid, object_key, media_usage, ?,
                       content_type, file_size, created_at, updated_at
                FROM upload_job WHERE object_key = 'COMPLETED'
                """)) {
            insert.setString(1, mediaUuid);
            insert.setString(2, fileName);
            assertEquals(1, insert.executeUpdate());
        }
        try (var select = connection.prepareStatement("SELECT file_name FROM media WHERE uuid = ?")) {
            select.setString(1, mediaUuid);
            try (var rows = select.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(fileName, rows.getString("file_name"));
            }
        }
    }

    @Test
    @DisplayName("V6는 기존 중복 연결을 보존한 채 거절하고 기존 단일 연결은 유지한다")
    void guardsV6MigrationOfLegacyAttachments() throws Exception {
        withLegacyMedia(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION);
            try (var sql = db.createStatement()) {
                String extra = """
                    INSERT INTO media_attachment (uuid,media_id,target_type,target_uuid,created_at)
                    VALUES (UUID(),41,'POST',UUID(),UTC_TIMESTAMP())
                    """;
                sql.executeUpdate(extra);
                assertThrows(ScriptStatementFailedException.class, () -> applyMigrations(db, ACCESS_MIGRATION));
                try (var rows = sql.executeQuery("SELECT COUNT(*) FROM media_attachment WHERE media_id=41")) {
                    assertTrue(rows.next());
                    assertEquals(2, rows.getInt(1));
                }
                sql.executeUpdate("DELETE FROM media_attachment WHERE media_id=41 AND id<>51");
                applyMigrations(db, ACCESS_MIGRATION);
                assertThrows(SQLException.class, () -> sql.executeUpdate(extra));
                try (var rows = sql.executeQuery("""
                    SELECT m.media_usage, m.upload_job_uuid, m.abandoned_at, a.target_uuid
                    FROM media m JOIN media_attachment a ON a.media_id=m.id WHERE m.id=41
                    """)) {
                    assertTrue(rows.next());
                    assertNull(rows.getString(1));
                    assertNull(rows.getString(2));
                    assertNull(rows.getTimestamp(3));
                    assertEquals("00000000-0000-0000-0000-000000000052", rows.getString(4));
                }
            }
        });
    }

    @Test
    @DisplayName("새 미디어 스키마에 V6를 적용하면 첨부 대상 네 종류만 허용한다")
    void checksAttachmentTargetsOnFreshSchema() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION);
            verifyAttachmentTargetCheck(db);
        });
    }

    @Test
    @DisplayName("기존 테이블에 대상 CHECK가 없으면 V6가 추가하고 재실행해도 보존한다")
    void checksAttachmentTargetsOnLegacySchema() throws Exception {
        withLegacyMedia(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, ACCESS_MIGRATION);
            verifyAttachmentTargetCheck(db);
        });
    }

    @Test
    @DisplayName("기존 체크 제약이 있는 테이블을 V6가 재실행해도 허용 대상은 유지된다")
    void checksAttachmentTargetsWithExistingConstraint() throws Exception {
        withLegacyMedia(db -> {
            try (var sql = db.createStatement()) {
                sql.execute("""
                    ALTER TABLE media_attachment ADD CONSTRAINT chk_attachment_target
                    CHECK (target_type IN ('PROFILE','POST','PET','CONSULTATION'))
                    """);
            }
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, ACCESS_MIGRATION);
            verifyAttachmentTargetCheck(db);
        });
    }

    @Test
    @DisplayName("기존 파일에 잘못된 연결 유형이 있으면 V6의 첫 DDL 전 중단하고 행을 보존한다")
    void checksAttachmentTargetsBeforeAnyV6Ddl() throws Exception {
        withLegacyMedia(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION);
            try (var sql = db.createStatement()) {
                assertEquals(1, sql.executeUpdate("UPDATE media_attachment SET target_type='POSTS' WHERE id=51"));
                verifyRejectedV6(db, "POSTS", false);
                assertEquals(1, sql.executeUpdate("UPDATE media_attachment SET target_type='post' WHERE id=51"));
                verifyRejectedV6(db, "post", false);
            }
        });
    }

    @Test
    @DisplayName("기존 CHECK가 같은 이름이어도 다른 대상 집합을 허용하면 변경 전에 중단한다")
    void checksAttachmentTargetsRejectsDifferentConstraintDefinition() throws Exception {
        withLegacyMedia(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION);
            try (var sql = db.createStatement()) {
                sql.execute("""
                    ALTER TABLE media_attachment ADD CONSTRAINT chk_attachment_target
                    CHECK (target_type IN ('PROFILE','POST','PET','CONSULTATION','POSTS'))
                    """);
                verifyRejectedV6(db, "POST", true);
                assertEquals(1, sql.executeUpdate("UPDATE media_attachment SET target_type='POSTS' WHERE id=51"));
            }
        });
    }

    private static void verifyRejectedV6(Connection db, String expectedTarget, boolean existingCheck)
        throws SQLException {
        assertThrows(ScriptStatementFailedException.class, () -> applyMigrations(db, ACCESS_MIGRATION));
        try (var sql = db.createStatement(); var rows = sql.executeQuery("""
                    SELECT a.target_type,
                      EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
                             AND TABLE_NAME='media' AND COLUMN_NAME='abandoned_at'),
                      EXISTS(SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
                             AND TABLE_NAME='media_attachment' AND INDEX_NAME='uk_attachment_media'),
                      EXISTS(SELECT 1 FROM information_schema.TABLE_CONSTRAINTS WHERE CONSTRAINT_SCHEMA=DATABASE()
                             AND TABLE_NAME='media_attachment' AND CONSTRAINT_NAME='chk_attachment_target')
                    FROM media_attachment a WHERE id=51 AND media_id=41
                    """)) {
            assertTrue(rows.next());
            assertEquals(expectedTarget, rows.getString(1));
            assertFalse(rows.getBoolean(2));
            assertFalse(rows.getBoolean(3));
            assertEquals(existingCheck, rows.getBoolean(4));
        }
    }

    private static void verifyAttachmentTargetCheck(Connection db) throws SQLException {
        try (var insert = db.prepareStatement("""
            INSERT INTO media_attachment (uuid,media_id,target_type,target_uuid,created_at)
            SELECT UUID(), id, ?, UUID(), UTC_TIMESTAMP() FROM media WHERE uuid=?
            """)) {
            for (String type : List.of("PROFILE", "POST", "PET", "CONSULTATION")) {
                insert.setString(1, type);
                insert.setString(2, createPostMedia(db, UUID.randomUUID()).toString());
                assertEquals(1, insert.executeUpdate(), type);
            }
            insert.setString(2, createPostMedia(db, UUID.randomUUID()).toString());
            for (String invalid : List.of("POSTS", "post", "Post")) {
                insert.setString(1, invalid);
                var failure = assertThrows(SQLException.class, insert::executeUpdate, invalid);
                assertEquals(3819, failure.getErrorCode(), invalid);
                assertTrue(failure.getMessage().contains("chk_attachment_target"), failure.getMessage());
            }
        }
    }

    private static UUID createPostMedia(Connection db, UUID owner) throws SQLException {
        UUID id = UUID.randomUUID();
        try (var job = db.prepareStatement("""
            INSERT INTO upload_job (job_uuid,object_key,uploader_uuid,media_usage,status,created_at,updated_at,
                                    file_name,content_type,file_size,checksum_sha256)
            VALUES (UUID_TO_BIN(UUID()),?,UUID_TO_BIN(?),'POST_ATTACHMENT','COMPLETED',UTC_TIMESTAMP(6),
                    UTC_TIMESTAMP(6),?,'image/png',11,UNHEX(REPEAT('00',32)))
            """); var published = db.prepareStatement("""
                INSERT INTO media (uuid,uploader_uuid,upload_job_uuid,object_key,media_usage,file_name,
                                   content_type,file_size,created_at,updated_at)
                SELECT ?,BIN_TO_UUID(uploader_uuid),job_uuid,object_key,media_usage,file_name,content_type,
                       file_size,created_at,updated_at FROM upload_job WHERE object_key=?
                """)) {
            job.setString(1, id.toString());
            job.setString(2, owner.toString());
            job.setString(3, id + ".png");
            assertEquals(1, job.executeUpdate());
            published.setString(1, id.toString());
            published.setString(2, id.toString());
            assertEquals(1, published.executeUpdate());
        }
        return id;
    }

    private static void verifyPostAccessTransitions(MediaAccessStorePort store, DataSource source) throws Exception {
        UUID owner = UUID.randomUUID();
        UUID post = UUID.randomUUID();
        try (var db = source.getConnection()) {
            UUID removed = createPostMedia(db, owner);
            assertEquals(
                ErrorCode.NOT_FOUND,
                assertThrows(BusinessException.class, () -> store.abandon(removed, UUID.randomUUID())).getErrorCode()
            );
            store.abandon(removed, owner);
            try (var state = db.prepareStatement("SELECT abandoned_at, deleted_at FROM media WHERE uuid=?")) {
                state.setString(1, removed.toString());
                Instant at;
                try (var rows = state.executeQuery()) {
                    assertTrue(rows.next());
                    at = rows.getTimestamp(1).toInstant();
                    assertNull(rows.getTimestamp(2));
                }
                store.abandon(removed, owner);
                try (var rows = state.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(at, rows.getTimestamp(1).toInstant());
                }
            }
            assertTrue(store.find(removed).isEmpty());
            assertEquals(
                ErrorCode.NOT_FOUND,
                assertThrows(BusinessException.class, () -> store.attachPost(removed, owner, post)).getErrorCode()
            );

            UUID linked = createPostMedia(db, owner);
            store.attachPost(linked, owner, post);
            store.attachPost(linked, owner, post);
            assertEquals(post, store.find(linked).orElseThrow().getTargetId());
            assertEquals(
                ErrorCode.NOT_FOUND,
                assertThrows(BusinessException.class, () -> store.abandon(linked, UUID.randomUUID())).getErrorCode()
            );
            assertEquals(
                ErrorCode.MEDIA_IN_USE,
                assertThrows(BusinessException.class, () -> store.abandon(linked, owner)).getErrorCode()
            );

            verifyConcurrentPostAttachments(store, db, owner, post);

            UUID racing = createPostMedia(db, owner);
            var start = new CyclicBarrier(2);
            var pool = Executors.newFixedThreadPool(2);
            try {
                var attach = pool.submit(() -> mutationResult(start, () -> store.attachPost(racing, owner, post)));
                var abandon = pool.submit(() -> mutationResult(start, () -> store.abandon(racing, owner)));
                String attachResult = attach.get(10, TimeUnit.SECONDS);
                String abandonResult = abandon.get(10, TimeUnit.SECONDS);
                if ("success".equals(attachResult)) {
                    assertEquals("MEDIA_IN_USE", abandonResult);
                    assertEquals(post, store.find(racing).orElseThrow().getTargetId());
                } else {
                    assertEquals("NOT_FOUND", attachResult);
                    assertEquals("success", abandonResult);
                    assertTrue(store.find(racing).isEmpty());
                }
            } finally {
                pool.shutdownNow();
            }
        }
    }

    private static void verifyConcurrentPostAttachments(
        MediaAccessStorePort store,
        Connection db,
        UUID owner,
        UUID post
    ) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try (var attachments = db.prepareStatement("""
            SELECT a.target_uuid FROM media_attachment a JOIN media m ON m.id = a.media_id WHERE m.uuid = ?
            """)) {
            for (UUID otherPost : List.of(post, UUID.randomUUID())) {
                UUID mediaId = createPostMedia(db, owner);
                var start = new CyclicBarrier(2);
                var first = pool.submit(() -> mutationResult(start, () -> store.attachPost(mediaId, owner, post)));
                var second = pool
                    .submit(() -> mutationResult(start, () -> store.attachPost(mediaId, owner, otherPost)));
                String firstResult = first.get(10, TimeUnit.SECONDS);
                String secondResult = second.get(10, TimeUnit.SECONDS);
                List<String> expected = post.equals(otherPost)
                    ? List.of("success", "success")
                    : List.of("MEDIA_IN_USE", "success");
                assertEquals(expected, List.of(firstResult, secondResult).stream().sorted().toList());

                attachments.setString(1, mediaId.toString());
                try (var rows = attachments.executeQuery()) {
                    assertTrue(rows.next());
                    UUID expectedPost = "success".equals(firstResult) ? post : otherPost;
                    assertEquals(expectedPost.toString(), rows.getString(1));
                    assertFalse(rows.next());
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static String mutationResult(CyclicBarrier start, Runnable action) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            action.run();
            return "success";
        } catch (BusinessException expected) {
            return expected.getErrorCode().name();
        }
    }

    @Test
    @DisplayName("바이트 수나 크기 제약에 맞지 않는 과거 행은 V5가 기존 데이터를 바꾸기 전에 거부한다")
    void rejectsIncompatibleLegacyMediaBeforeAlteringEitherTable() throws Exception {
        withLegacyMedia(connection -> {
            try (var sql = connection.createStatement()) {
                sql
                    .executeUpdate(
                        "UPDATE media SET object_key = REPEAT(CONVERT(0xF09F9095 USING utf8mb4), 300) WHERE id = 41"
                    );
                assertLegacyInputRemainsAfterRejectedMigration(connection, "🐕".repeat(300), 11);
                sql.executeUpdate("UPDATE media SET object_key = '이전/파일.png', file_size = 0 WHERE id = 41");
                assertLegacyInputRemainsAfterRejectedMigration(connection, "이전/파일.png", 0);
            }
        });
    }

    private static void assertLegacyInputRemainsAfterRejectedMigration(
        Connection connection,
        String expectedKey,
        long expectedSize
    ) throws SQLException {
        assertThrows(ScriptStatementFailedException.class, () -> applyMigrations(connection, PUBLICATION_MIGRATION));
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                SELECT m.object_key, m.file_size, a.media_id
                FROM media m JOIN media_attachment a ON a.media_id = m.id
                WHERE m.id = 41
                """)) {
            assertTrue(rows.next());
            assertEquals(expectedKey, rows.getString("object_key"));
            assertEquals(expectedSize, rows.getLong("file_size"));
            assertEquals(41L, rows.getLong("media_id"));
        }
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                SELECT COUNT(*)
                FROM information_schema.columns
                WHERE table_schema = DATABASE() AND (
                    (table_name = 'upload_job' AND column_name IN ('idempotency_key', 'storage_rejected'))
                    OR (table_name = 'media' AND column_name IN ('upload_job_uuid', 'media_usage'))
                )
                """)) {
            assertTrue(rows.next());
            assertEquals(0, rows.getInt(1));
        }
    }

    private static void withLegacyMedia(LegacyMediaCheck check) throws Exception {
        withUploadSchema(db -> {
            applyFixture(db, "legacy_media.sql");
            check.verify(db);
        });
    }

    private static void withUploadSchema(LegacyMediaCheck check) throws Exception {
        String url = required("MEDIA_TEST_JDBC_URL");
        String user = required("MEDIA_TEST_DB_USER");
        String password = required("MEDIA_TEST_DB_PASSWORD");
        var server = new TestDataSource(url, user, password, null);
        String schema = "media_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = server.getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        try {
            var isolated = new TestDataSource(url, user, password, schema);
            applyMigrations(
                isolated,
                "V1__create_upload_job.sql",
                "V2__add_upload_job_metadata.sql",
                "V3__index_upload_job_candidates.sql",
                COMPLETION_MIGRATION
            );
            try (var connection = isolated.getConnection()) {
                check.verify(connection);
            }
        } finally {
            try (var connection = server.getConnection(); var sql = connection.createStatement()) {
                sql.execute("DROP DATABASE `" + schema + "`");
            }
        }
    }

    private static void applyFixture(Connection connection, String file) {
        var resource = new EncodedResource(new ClassPathResource("db/fixture/" + file), StandardCharsets.UTF_8);
        ScriptUtils.executeSqlScript(connection, resource);
    }

    @FunctionalInterface
    private interface LegacyMediaCheck {
        void verify(Connection connection) throws Exception;
    }

    private static void assertMigratedLegacyMedia(Connection connection) throws SQLException {
        try (var sql = connection.createStatement(); var rows = sql.executeQuery("""
                SELECT m.id, m.uuid, m.file_name, m.object_key, m.upload_job_uuid, m.media_usage,
                       a.id AS attachment_id, a.media_id
                FROM media m JOIN media_attachment a ON a.media_id = m.id
                """)) {
            assertTrue(rows.next());
            assertEquals(41L, rows.getLong("id"));
            assertEquals("00000000-0000-0000-0000-000000000041", rows.getString("uuid"));
            assertEquals("이전.png", rows.getString("file_name"));
            assertArrayEquals("이전/파일.png".getBytes(StandardCharsets.UTF_8), rows.getBytes("object_key"));
            assertNull(rows.getBytes("upload_job_uuid"));
            assertNull(rows.getString("media_usage"));
            assertEquals(51L, rows.getLong("attachment_id"));
            assertEquals(41L, rows.getLong("media_id"));
            assertFalse(rows.next());
        }
        try (var sql = connection.createStatement()) {
            SQLException failure = assertThrows(
                SQLException.class,
                () -> sql.executeUpdate("DELETE FROM media WHERE id = 41")
            );
            assertEquals(1451, failure.getErrorCode());
        }
    }

    @Test
    @DisplayName("대소문자를 구분하지 않는 MySQL에서도 대문자 작업 상태만 저장한다")
    void acceptsOnlyCanonicalStatusValues() throws Exception {
        String url = required("MEDIA_TEST_JDBC_URL");
        String user = required("MEDIA_TEST_DB_USER");
        String password = required("MEDIA_TEST_DB_PASSWORD");
        var server = new TestDataSource(url, user, password, null);
        String schema = "media_test_" + UUID.randomUUID().toString().replace("-", "");
        try (var connection = server.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        }
        try {
            var isolated = new TestDataSource(url, user, password, schema);
            applyMigrations(
                isolated,
                "V1__create_upload_job.sql",
                "V2__add_upload_job_metadata.sql",
                "V3__index_upload_job_candidates.sql",
                COMPLETION_MIGRATION
            );
            try (var connection = isolated.getConnection()) {
                assertEquals(1, insertUploadJobWithStatus(connection, "PREPARED"));
                assertEquals(1, insertUploadJobWithStatus(connection, "COMPLETED"));
                assertAll(
                    () -> assertStatusRejected(connection, "prepared"),
                    () -> assertStatusRejected(connection, "completed")
                );
            }
        } finally {
            try (var connection = server.getConnection(); var statement = connection.createStatement()) {
                statement.execute("DROP DATABASE `" + schema + "`");
            }
        }
    }

    private static void assertStatusRejected(Connection connection, String status) {
        var error = assertThrows(SQLException.class, () -> insertUploadJobWithStatus(connection, status), status);
        assertEquals(3819, error.getErrorCode());
        assertTrue(error.getMessage().contains("chk_upload_job_status"));
    }

    private static int insertUploadJobWithStatus(Connection connection, String status) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status,
                                        created_at, updated_at, file_name, content_type, file_size, checksum_sha256)
                VALUES (UUID_TO_BIN(UUID()), ?, UUID_TO_BIN(UUID()), 'PET_PROFILE', ?,
                        UTC_TIMESTAMP(6), UTC_TIMESTAMP(6), 'test.png', 'image/png', 11, UNHEX(REPEAT('00', 32)))
                """)) {
            statement.setString(1, status);
            statement.setString(2, status);
            return statement.executeUpdate();
        }
    }

    @Test
    @DisplayName("스케줄러는 UTC 마이크로초 경계와 UUID 바이트 순서로 한 페이지씩 읽고 재접속 후 이어 간다")
    void resumesScheduledRecoveryInUtcAndBinaryUuidOrder() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION);
            Instant boundary = Instant.parse("2026-12-01T08:00:00.123456Z");
            UUID first = new UUID(0, 1);
            UUID second = new UUID(Long.MIN_VALUE, 0);
            List<String> observedKeys = new ArrayList<>();
            String schema = db.getCatalog();
            try (var context = openRecoveryContext(schema)) {
                var jobs = new JpaUploadJobAccess(context);
                String checksum = sha256(PNG);
                jobs.create(scheduledCandidate(second, "second.png", boundary, checksum));
                jobs.create(scheduledCandidate(first, "first.png", boundary, checksum));
                var checkpoints = context.getBean(UploadRecoveryCheckpointPort.class);
                assertRecoveryCheckpoint(checkpoints.load(), 0, null, null);

                recoveryScheduler(context, boundary.minusNanos(1), observedKeys).recheckUploadJobs();
                assertEquals(List.of(), observedKeys);
                assertRecoveryCheckpoint(checkpoints.load(), 2, null, null);

                recoveryScheduler(context, boundary.plusNanos(999), observedKeys).recheckUploadJobs();
                assertEquals(List.of("first.png"), observedKeys);
                assertRecoveryCheckpoint(checkpoints.load(), 4, boundary, first);
            }

            try (var freshConnection = openRecoveryContext(schema)) {
                var checkpoints = freshConnection.getBean(UploadRecoveryCheckpointPort.class);
                assertRecoveryCheckpoint(checkpoints.load(), 4, boundary, first);
                var scheduler = recoveryScheduler(freshConnection, boundary.plusSeconds(1), observedKeys);
                scheduler.recheckUploadJobs();
                assertEquals(List.of("first.png", "second.png"), observedKeys);
                assertRecoveryCheckpoint(checkpoints.load(), 5, boundary, second);
                scheduler.recheckUploadJobs();
                assertEquals(List.of("first.png", "second.png"), observedKeys);
                assertRecoveryCheckpoint(checkpoints.load(), 6, null, null);
            }
        });
    }

    @Test
    @DisplayName("V7은 체크포인트 제약을 적용하고 경쟁하는 두 저장 중 한 버전만 반영한다")
    void enforcesV7CheckpointConstraintsAndCompareAndSet() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION);
            try (var sql = db.createStatement()) {
                for (String invalid : List
                    .of(
                        "id = 2",
                        "version = -1",
                        "cursor_updated_at = '2026-12-01 08:00:00.123456'",
                        "cursor_job_uuid = UUID_TO_BIN(UUID())",
                        "cursor_updated_at = '2026-12-01 08:00:00.123456', cursor_job_uuid = UUID_TO_BIN(UUID())",
                        "cutoff_at = '2026-12-01 08:00:00.123455', "
                            + "cursor_updated_at = '2026-12-01 08:00:00.123456', cursor_job_uuid = UUID_TO_BIN(UUID())"
                    )) {
                    var failure = assertThrows(
                        SQLException.class,
                        () -> sql.executeUpdate("UPDATE upload_recovery_checkpoint SET " + invalid + " WHERE id = 1"),
                        invalid
                    );
                    assertEquals(3819, failure.getErrorCode(), invalid);
                }
            }
            try (var context = openRecoveryContext(db.getCatalog())) {
                var checkpoints = context.getBean(UploadRecoveryCheckpointPort.class);
                var initial = checkpoints.load();
                assertRecoveryCheckpoint(initial, 0, null, null);
                Instant cutoff = Instant.parse("2026-12-01T08:00:00.123456Z");
                var first = UploadJobCursor.of(cutoff, new UUID(0, 1));
                var second = UploadJobCursor.of(cutoff, new UUID(Long.MIN_VALUE, 0));
                var start = new CyclicBarrier(2);
                var executor = Executors.newFixedThreadPool(2);
                try {
                    var firstWrite = executor.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return checkpoints.save(initial, cutoff, first);
                    });
                    var secondWrite = executor.submit(() -> {
                        start.await(10, TimeUnit.SECONDS);
                        return checkpoints.save(initial, cutoff, second);
                    });
                    boolean firstWon = firstWrite.get(15, TimeUnit.SECONDS);
                    assertEquals(!firstWon, secondWrite.get(15, TimeUnit.SECONDS));
                    var winner = firstWon ? first : second;
                    assertFalse(checkpoints.save(initial, null, null));
                    assertRecoveryCheckpoint(checkpoints.load(), 1, cutoff, winner.getJobId());
                    applyMigrations(db, CHECKPOINT_MIGRATION);
                    assertRecoveryCheckpoint(checkpoints.load(), 1, cutoff, winner.getJobId());
                    try (var sql = db.createStatement(); var row = sql.executeQuery("""
                            SELECT CAST(cutoff_at AS CHAR), CAST(cursor_updated_at AS CHAR), HEX(cursor_job_uuid)
                            FROM upload_recovery_checkpoint
                            """)) {
                        assertTrue(row.next());
                        assertEquals("2026-12-01 08:00:00.123456", row.getString(1));
                        assertEquals("2026-12-01 08:00:00.123456", row.getString(2));
                        assertEquals(
                            firstWon ? "00000000000000000000000000000001" : "80000000000000000000000000000000",
                            row.getString(3)
                        );
                        assertFalse(row.next());
                    }
                } finally {
                    executor.shutdownNow();
                }
            }
        });
    }

    @Test
    @DisplayName("운영 뷰는 UTC 마이크로초의 24시간 경계와 기존 작업 사유를 올바르게 표시한다")
    void listsLongPendingJobsAtUtcMicrosecondBoundary() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION);
            var before = new UUID(0, 1);
            var exact = new UUID(0, 2);
            var after = new UUID(0, 3);
            var rejected = new UUID(0, 4);
            var cutoff = LocalDateTime.parse("2000-01-01T12:00:00.123456");
            String schema = db.getCatalog();
            try (var context = openRecoveryContext(schema)) {
                var jobs = new JpaUploadJobAccess(context);
                String checksum = sha256(PNG);
                jobs
                    .create(
                        scheduledCandidate(
                            before,
                            "older.png",
                            cutoff.minusNanos(1000).toInstant(ZoneOffset.UTC),
                            checksum
                        )
                    );
                jobs.create(scheduledCandidate(exact, "exact.png", cutoff.toInstant(ZoneOffset.UTC), checksum));
                jobs
                    .create(
                        scheduledCandidate(
                            after,
                            "younger.png",
                            cutoff.plusNanos(1000).toInstant(ZoneOffset.UTC),
                            checksum
                        )
                    );
                insertRejectedUpload(db, rejected, cutoff, checksum);
                applyMigrations(db, OBSERVATION_MIGRATION);
                try (var sql = db.createStatement()) {
                    sql.execute("SET time_zone = '+09:00'");
                    sql.execute("SET timestamp = 946814400.123455");
                    assertEquals(
                        List.of(new PendingUpload(before, cutoff.minusNanos(1000), null, "NOT_OBSERVED")),
                        pendingUploads(db)
                    );

                    sql.execute("SET timestamp = 946814400.123456");
                    assertEquals(
                        List
                            .of(
                                new PendingUpload(before, cutoff.minusNanos(1000), null, "NOT_OBSERVED"),
                                new PendingUpload(exact, cutoff, null, "NOT_OBSERVED"),
                                new PendingUpload(rejected, cutoff, null, "STORAGE_REJECTED")
                            ),
                        pendingUploads(db)
                    );
                    verifyPendingIndexAndConstraints(sql, exact);

                    sql.execute("SET timestamp = 946814400.123457");
                    assertTrue(
                        pendingUploads(db)
                            .contains(new PendingUpload(after, cutoff.plusNanos(1000), null, "NOT_OBSERVED"))
                    );
                    sql.execute("SET timestamp = 946814399.000000");
                    assertEquals(List.of(), pendingUploads(db));
                }
                assertEquals(cutoff.toInstant(ZoneOffset.UTC), jobs.findById(exact).orElseThrow().getCreatedAt());
            }
        });
    }

    @Test
    @DisplayName("V8에서 V9로 업그레이드하면 기존 미디어·첨부와 미완료 업로드 조회를 보존한다")
    void preservesExistingMediaAndRecoveryWhenMigratingDirectUploadSessions() throws Exception {
        withLegacyMedia(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION, OBSERVATION_MIGRATION);
            try (var sql = db.createStatement()) {
                sql.execute("SET time_zone = '+00:00'");
            }
            UUID existingJob = UUID.randomUUID();
            LocalDateTime createdAt = LocalDateTime.parse("2000-01-01T12:00:00.123456");
            insertRejectedUpload(db, existingJob, createdAt, sha256(PNG));
            var expectedPending = List.of(new PendingUpload(existingJob, createdAt, null, "STORAGE_REJECTED"));
            assertEquals(expectedPending, pendingUploads(db));

            applyMigrations(db, DIRECT_UPLOAD_MIGRATION);

            assertMigratedLegacyMedia(db);
            assertEquals(expectedPending, pendingUploads(db));
        });
    }

    @Test
    @DisplayName("직접 업로드 세션은 업로더별 요청을 중복 저장하지 않고 현재 처리권 소유자의 완료만 보존한다")
    void persistsDirectUploadIdempotencyLeaseAndCompletedReplay() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(
                db,
                PUBLICATION_MIGRATION,
                ACCESS_MIGRATION,
                CHECKPOINT_MIGRATION,
                OBSERVATION_MIGRATION,
                DIRECT_UPLOAD_MIGRATION
            );
            var source = new TestDataSource(
                required("MEDIA_TEST_JDBC_URL"),
                required("MEDIA_TEST_DB_USER"),
                required("MEDIA_TEST_DB_PASSWORD"),
                db.getCatalog()
            );
            DirectUploadSessionPort sessions = new DirectUploadSessionJdbcAdapter(source);
            UUID uploadId = UUID.randomUUID();
            UUID uploader = UUID.randomUUID();
            Instant started = Instant.parse("2026-12-03T08:00:00.123456Z");

            assertTrue(sessions.insert(directSession(uploadId, uploader, started)));
            assertFalse(sessions.insert(directSession(UUID.randomUUID(), uploader, started)));
            assertTrue(sessions.insert(directSession(UUID.randomUUID(), UUID.randomUUID(), started)));
            assertEquals(uploadId, sessions.findByRequest(uploader, "request-key").orElseThrow().getId());

            Instant leaseEnd = started.plusSeconds(30);
            UUID oldToken = raceDirectUploadClaim(sessions, uploadId, started, leaseEnd);
            UUID newToken = UUID.randomUUID();
            assertFalse(sessions.claim(uploadId, newToken, leaseEnd.minusNanos(1000), leaseEnd.plusSeconds(30)));
            Instant takeover = leaseEnd.plusNanos(1000);
            Instant renewedLease = takeover.plusSeconds(30);
            assertTrue(sessions.claim(uploadId, newToken, takeover, renewedLease));
            assertFalse(sessions.refresh(uploadId, oldToken, takeover, renewedLease));
            assertFalse(sessions.finish(uploadId, oldToken, takeover));
            sessions.release(uploadId, oldToken);
            assertEquals(newToken, sessions.findById(uploadId).orElseThrow().getLeaseToken());

            Instant completedAt = takeover.plusSeconds(2);
            assertTrue(sessions.finish(uploadId, newToken, completedAt));
            assertFalse(sessions.finish(uploadId, newToken, completedAt.plusSeconds(1)));
            assertFalse(sessions.claim(uploadId, UUID.randomUUID(), completedAt, completedAt.plusSeconds(30)));

            DirectUploadSessionPort restartedSessions = new DirectUploadSessionJdbcAdapter(source);
            var replay = restartedSessions.findByRequest(uploader, "request-key").orElseThrow();
            assertAll(
                () -> assertEquals(uploadId, replay.getId()),
                () -> assertEquals("검증.png", replay.getFileName()),
                () -> assertEquals(started, replay.getCreatedAt()),
                () -> assertEquals(completedAt, replay.getCompletedAt()),
                () -> assertNull(replay.getLeaseToken()),
                () -> assertNull(replay.getLeaseUntil())
            );
            assertEquals(List.of(), pendingUploads(db));
        });
    }

    @Test
    @DisplayName("완료 세션과 확인된 직접 업로드 작업만 발행하고 재시도는 같은 미디어 ID를 반환한다")
    void publishesOnlyCompletedDirectSessionsWithoutPublishingLegacyJobs() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(
                db,
                PUBLICATION_MIGRATION,
                ACCESS_MIGRATION,
                CHECKPOINT_MIGRATION,
                OBSERVATION_MIGRATION,
                DIRECT_UPLOAD_MIGRATION
            );
            var source = new TestDataSource(
                required("MEDIA_TEST_JDBC_URL"),
                required("MEDIA_TEST_DB_USER"),
                required("MEDIA_TEST_DB_PASSWORD"),
                db.getCatalog()
            );
            var sessions = new DirectUploadSessionJdbcAdapter(source);
            Instant started = Instant.parse("2026-12-03T08:00:00.123456Z");
            Instant completedAt = started.plusSeconds(2);
            UUID uploadId = UUID.randomUUID();
            UUID legacyId = UUID.randomUUID();
            UUID uploader = UUID.randomUUID();
            UUID lease = UUID.randomUUID();
            String checksum = sha256(PNG);
            UploadJob direct = directPublicationJob(uploadId, uploader, started, checksum);
            UploadJob legacy = directPublicationJob(legacyId, uploader, started, checksum);
            assertTrue(sessions.insert(directSession(uploadId, uploader, started)));
            assertTrue(sessions.claim(uploadId, lease, started, started.plusSeconds(30)));

            try (var context = openRecoveryContext(db.getCatalog())) {
                var jobs = context.getBean(UploadJobPersistenceAdapter.class);
                var directPublish = context.getBean(PublishDirectMediaPort.class);
                var legacyPublish = context.getBean(PublishMediaPort.class);
                jobs.createUploadJob(direct);
                assertThrows(BusinessException.class, () -> directPublish.publishDirectUpload(uploadId));
                assertTrue(jobs.completeUploadJob(direct, completedAt));
                assertThrows(BusinessException.class, () -> directPublish.publishDirectUpload(uploadId));

                jobs.createUploadJob(legacy);
                assertTrue(jobs.completeUploadJob(legacy, completedAt));
                assertThrows(BusinessException.class, () -> directPublish.publishDirectUpload(legacyId));
                assertThrows(BusinessException.class, () -> legacyPublish.publishCompletedUpload(legacyId));
                assertPublishedRowCount(db, 0);

                assertTrue(sessions.finish(uploadId, lease, completedAt));
                var result = directPublish.publishDirectUpload(uploadId);
                var repeated = directPublish.publishDirectUpload(uploadId);
                assertAll(
                    () -> assertNotNull(result.getMediaId()),
                    () -> assertEquals(result.getMediaId(), repeated.getMediaId()),
                    () -> assertEquals("검증.png", result.getFileName()),
                    () -> assertEquals(MediaUsage.POST_ATTACHMENT, result.getUsage())
                );
                assertPublishedRowCount(db, 1);
            }
        });
    }

    private static UploadJob directPublicationJob(UUID id, UUID owner, Instant started, String checksum) {
        return new UploadJob(
            id,
            "direct-upload-final/" + id,
            owner,
            MediaUsage.POST_ATTACHMENT,
            started,
            started,
            "검증.png",
            "image/png",
            (long) PNG.length,
            checksum,
            UploadJob.PREPARED
        );
    }

    private static UUID raceDirectUploadClaim(
        DirectUploadSessionPort sessions,
        UUID uploadId,
        Instant now,
        Instant leaseEnd
    ) throws Exception {
        UUID firstToken = UUID.randomUUID();
        UUID secondToken = UUID.randomUUID();
        var start = new CyclicBarrier(2);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return sessions.claim(uploadId, firstToken, now, leaseEnd);
            });
            var second = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return sessions.claim(uploadId, secondToken, now, leaseEnd);
            });
            boolean firstWon = first.get(15, TimeUnit.SECONDS);
            assertEquals(!firstWon, second.get(15, TimeUnit.SECONDS));
            return firstWon ? firstToken : secondToken;
        } finally {
            executor.shutdownNow();
        }
    }

    private static DirectUploadSession directSession(UUID id, UUID uploader, Instant started) {
        return new DirectUploadSession(
            id,
            uploader,
            "request-key",
            "검증.png",
            "image/png",
            PNG.length,
            started,
            started.plusSeconds(300),
            null,
            null,
            null,
            null
        );
    }

    private static void insertRejectedUpload(Connection db, UUID id, LocalDateTime createdAt, String checksum)
        throws SQLException {
        var binaryChecksum = Base64.getDecoder().decode(checksum);
        try (var insert = db.prepareStatement("""
                INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status, created_at,
                    updated_at, file_name, content_type, file_size, checksum_sha256, idempotency_key, storage_rejected)
                VALUES (UUID_TO_BIN(?), 'rejected.png', UUID_TO_BIN(UUID()), 'PET_PROFILE', 'PREPARED',
                    ?, ?, 'rejected.png', 'image/png', 1, ?, 'rejected-key', TRUE)
                """)) {
            insert.setString(1, id.toString());
            insert.setObject(2, createdAt);
            insert.setObject(3, createdAt);
            insert.setBytes(4, binaryChecksum);
            assertEquals(1, insert.executeUpdate());
        }
    }

    private static void verifyPendingIndexAndConstraints(Statement sql, UUID id) throws SQLException {
        try (var rows = sql.executeQuery("EXPLAIN SELECT * FROM long_pending_upload_job")) {
            var possibleKeys = new ArrayList<String>();
            while (rows.next()) {
                if ("upload_job".equals(rows.getString("table"))) {
                    possibleKeys.add(rows.getString("possible_keys"));
                }
            }
            assertTrue(
                possibleKeys.stream().anyMatch(keys -> keys != null && keys.contains("idx_upload_job_long_pending")),
                possibleKeys.toString()
            );
        }
        for (String invalid : List
            .of(
                "last_recheck_reason = 'OBJECT_ABSENT'",
                "last_rechecked_at = UTC_TIMESTAMP(6)",
                "last_rechecked_at = UTC_TIMESTAMP(6), last_recheck_reason = 'object_absent'"
            )) {
            var failure = assertThrows(
                SQLException.class,
                () -> sql
                    .executeUpdate("UPDATE upload_job SET " + invalid + " WHERE job_uuid = UUID_TO_BIN('" + id + "')")
            );
            assertEquals(3819, failure.getErrorCode(), invalid);
        }
    }

    @Test
    @DisplayName("나중에 끝난 과거 관찰과 완료와 경합한 관찰은 최신 기록을 바꾸지 않는다")
    void rejectsStaleAndPostCompletionObservations() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION, OBSERVATION_MIGRATION);
            try (var sql = db.createStatement()) {
                sql.execute("SET time_zone = '+00:00'");
            }
            var id = new UUID(Long.MIN_VALUE, 1);
            var preparedAt = Instant.parse("2000-01-01T12:00:00.123456Z");
            var earlierCheck = preparedAt.plus(Duration.ofHours(24)).plusNanos(1000);
            var laterCheck = earlierCheck.plusNanos(1000);
            try (var context = openRecoveryContext(db.getCatalog())) {
                var jobs = new JpaUploadJobAccess(context);
                jobs.create(scheduledCandidate(id, "held.png", preparedAt, sha256(PNG)));
                var observations = context.getBean(RecordUploadRecoveryObservationPort.class);
                observations.record(id, Status.OBJECT_ABSENT, earlierCheck);
                assertEquals(
                    List.of(new PendingUpload(id, utc(preparedAt), utc(earlierCheck), "OBJECT_ABSENT")),
                    pendingUploads(db)
                );
                assertEquals(preparedAt, jobs.findById(id).orElseThrow().getUpdatedAt());

                applyMigrations(db, OBSERVATION_MIGRATION);
                try (var sql = db.createStatement()) {
                    sql.execute("DROP VIEW long_pending_upload_job");
                }
                applyMigrations(db, OBSERVATION_MIGRATION);
                assertEquals(
                    List.of(new PendingUpload(id, utc(preparedAt), utc(earlierCheck), "OBJECT_ABSENT")),
                    pendingUploads(db)
                );

                raceObservationWithCommittedRow(db, id, """
                    last_rechecked_at = '2000-01-02 12:00:00.123458', last_recheck_reason = 'METADATA_MISMATCH'
                    """, () -> observations.record(id, Status.OBSERVATION_FAILED, earlierCheck));
                assertEquals(
                    List.of(new PendingUpload(id, utc(preparedAt), utc(laterCheck), "METADATA_MISMATCH")),
                    pendingUploads(db)
                );
                assertEquals(preparedAt, jobs.findById(id).orElseThrow().getUpdatedAt());

                raceObservationWithCommittedRow(db, id, """
                    status = 'COMPLETED', updated_at = '2000-01-02 12:00:00.123459'
                    """, () -> observations.record(id, Status.COMPLETION_CONFLICT, laterCheck.plusNanos(2000)));
                assertEquals(List.of(), pendingUploads(db));
                try (var sql = db.createStatement();
                    var rows = sql.executeQuery("SELECT last_recheck_reason, last_rechecked_at FROM upload_job")) {
                    assertTrue(rows.next());
                    assertEquals("METADATA_MISMATCH", rows.getString(1));
                    assertEquals(utc(laterCheck), rows.getObject(2, LocalDateTime.class));
                }
            }
        });
    }

    @Test
    @DisplayName("페이지 뒤 작업의 실제 시작 시각이 더 최근이면 MySQL에 최신 사유를 기록한다")
    void updatesLaterJobObservationUsingItsOwnStartTime() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION, OBSERVATION_MIGRATION);
            try (var sql = db.createStatement()) {
                sql.execute("SET time_zone = '+00:00'");
            }
            var first = new UUID(0, 1);
            var second = new UUID(0, 2);
            Instant startedAt = Instant.parse("2000-01-02T10:00:00.123456Z");
            Instant preparedAt = startedAt.minus(Duration.ofHours(25));
            Instant interveningCheck = startedAt.plus(Duration.ofMinutes(3));
            Instant secondStartedAt = startedAt.plus(Duration.ofMinutes(5));
            var clockTime = new AtomicReference<>(startedAt.plusNanos(999));
            InstantSource timeSource = clockTime::get;
            Clock clock = timeSource.withZone(ZoneOffset.UTC);
            try (var context = openRecoveryContext(db.getCatalog())) {
                var jobs = new JpaUploadJobAccess(context);
                String checksum = sha256(PNG);
                jobs.create(scheduledCandidate(first, "first.png", preparedAt, checksum));
                jobs.create(scheduledCandidate(second, "second.png", preparedAt, checksum));
                var observations = context.getBean(RecordUploadRecoveryObservationPort.class);
                observations.record(second, Status.OBSERVATION_FAILED, interveningCheck);

                var recovery = new RecoverUploadJobService(context.getBean(GetUploadJobPort.class), key -> {
                    if ("first.png".equals(key)) {
                        clockTime.set(secondStartedAt.plusNanos(999));
                    }
                    return Optional.empty();
                }, context.getBean(CompleteUploadJobUseCase.class), clock);
                var recheck = new RecheckUploadJobsService(
                    recovery,
                    context.getBean(UploadRecoveryCheckpointPort.class),
                    observations,
                    clock,
                    Duration.ofMinutes(1),
                    2
                );
                new UploadRecoverySchedulerAdapter(recheck).recheckUploadJobs();

                assertEquals(
                    List
                        .of(
                            new PendingUpload(first, utc(preparedAt), utc(startedAt), "OBJECT_ABSENT"),
                            new PendingUpload(second, utc(preparedAt), utc(secondStartedAt), "OBJECT_ABSENT")
                        ),
                    pendingUploads(db)
                );
            }
        });
    }

    private static void raceObservationWithCommittedRow(Connection db, UUID id, String update, Runnable observe)
        throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        db.setAutoCommit(false);
        try (var write = db.prepareStatement("UPDATE upload_job SET " + update + " WHERE job_uuid = UUID_TO_BIN(?)")) {
            write.setString(1, id.toString());
            assertEquals(1, write.executeUpdate());
            var started = new CountDownLatch(1);
            var pendingWrite = executor.submit(() -> {
                started.countDown();
                observe.run();
            });
            assertTrue(started.await(10, TimeUnit.SECONDS));
            assertThrows(TimeoutException.class, () -> pendingWrite.get(250, TimeUnit.MILLISECONDS));
            db.commit();
            pendingWrite.get(10, TimeUnit.SECONDS);
        } finally {
            db.rollback();
            db.setAutoCommit(true);
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("운영 계정은 오래된 작업의 네 컬럼만 읽으며 원본 조회와 뷰 쓰기를 거절당한다")
    void limitsOperatorToReadingViewColumns() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION, OBSERVATION_MIGRATION);
            String user = "media_r_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            String password = UUID.randomUUID().toString();
            String account = "'" + user + "'@'%'";
            String schema = db.getCatalog();
            try (var admin = db.createStatement()) {
                admin.execute("CREATE USER " + account + " IDENTIFIED BY '" + password + "'");
                try {
                    admin.execute("GRANT SELECT ON `" + schema + "`.long_pending_upload_job TO " + account);
                    var source = new TestDataSource(required("MEDIA_TEST_JDBC_URL"), user, password, schema);
                    try (var reader = source.getConnection(); var sql = reader.createStatement()) {
                        sql.execute("SET time_zone = '+00:00'");
                        verifyOperatorCannotAdvanceAgeCutoff(admin, sql);
                        try (var rows = sql.executeQuery("SELECT * FROM long_pending_upload_job")) {
                            var columns = rows.getMetaData();
                            assertEquals(4, columns.getColumnCount());
                            assertEquals("job_uuid", columns.getColumnLabel(1));
                            assertEquals("created_at", columns.getColumnLabel(2));
                            assertEquals("last_rechecked_at", columns.getColumnLabel(3));
                            assertEquals("reason", columns.getColumnLabel(4));
                        }
                        assertEquals(
                            1142,
                            assertThrows(SQLException.class, () -> sql.executeQuery("SELECT job_uuid FROM upload_job"))
                                .getErrorCode()
                        );
                        assertEquals(
                            1142,
                            assertThrows(
                                SQLException.class,
                                () -> sql
                                    .executeUpdate("UPDATE long_pending_upload_job SET created_at = NULL WHERE 1=0")
                            ).getErrorCode()
                        );
                    }
                } finally {
                    admin.execute("DROP USER " + account);
                }
            }
        });
    }

    private static void verifyOperatorCannotAdvanceAgeCutoff(Statement admin, Statement reader) throws SQLException {
        String olderId = new UUID(0, 1).toString();
        String newerId = new UUID(0, 2).toString();
        try (var insert = admin.getConnection().prepareStatement("""
                INSERT INTO upload_job
                    (job_uuid, object_key, uploader_uuid, media_usage, status, created_at, updated_at)
                VALUES
                    (UUID_TO_BIN(?), 'older.png', UUID_TO_BIN(UUID()), 'PET_PROFILE', 'PREPARED',
                        UTC_TIMESTAMP(6) - INTERVAL 2 DAY, UTC_TIMESTAMP(6) - INTERVAL 2 DAY),
                    (UUID_TO_BIN(?), 'newer.png', UUID_TO_BIN(UUID()), 'PET_PROFILE', 'PREPARED',
                        UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))
                """)) {
            insert.setString(1, olderId);
            insert.setString(2, newerId);
            assertEquals(2, insert.executeUpdate());
        }
        try (var row = admin.executeQuery("SELECT UNIX_TIMESTAMP() + 172800")) {
            assertTrue(row.next());
            reader.execute("SET timestamp = " + row.getLong(1));
        }
        try (var rows = reader.executeQuery("SELECT job_uuid FROM long_pending_upload_job")) {
            assertTrue(rows.next());
            assertEquals(olderId, rows.getString(1));
            assertFalse(rows.next());
        }
    }

    private static List<PendingUpload> pendingUploads(Connection db) throws SQLException {
        try (var sql = db.createStatement(); var rows = sql.executeQuery("""
                SELECT job_uuid, created_at, last_rechecked_at, reason
                FROM long_pending_upload_job ORDER BY created_at, job_uuid
                """)) {
            var result = new ArrayList<PendingUpload>();
            while (rows.next()) {
                result
                    .add(
                        new PendingUpload(
                            UUID.fromString(rows.getString(1)),
                            rows.getObject(2, LocalDateTime.class),
                            rows.getObject(3, LocalDateTime.class),
                            rows.getString(4)
                        )
                    );
            }
            return result;
        }
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private record PendingUpload(UUID id, LocalDateTime createdAt, LocalDateTime lastRecheckedAt, String reason) {
    }

    @Test
    @DisplayName("관찰 기록이 실패해도 지연 객체가 완료되고 같은 키의 재시도는 같은 공개 ID로 발행한다")
    void completesDelayedObjectForPublicationOnIdempotentRetry() throws Exception {
        withUploadSchema(db -> {
            applyMigrations(db, PUBLICATION_MIGRATION, ACCESS_MIGRATION, CHECKPOINT_MIGRATION);
            String checksum = sha256(PNG);
            var visible = new AtomicBoolean();
            List<String> requests = new CopyOnWriteArrayList<>();
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String method = exchange.getRequestMethod();
                requests.add(method);
                try (exchange) {
                    if (!"/test-bucket/delayed.png".equals(exchange.getRequestURI().getPath())) {
                        exchange.sendResponseHeaders(404, -1);
                    } else if ("HEAD".equals(method)) {
                        if (visible.get()) {
                            var headers = exchange.getResponseHeaders();
                            headers.set("Content-Length", Integer.toString(PNG.length));
                            headers.set("Content-Type", "image/png");
                            headers.set("x-amz-checksum-sha256", checksum);
                            headers.set("x-amz-checksum-type", "FULL_OBJECT");
                            exchange.sendResponseHeaders(200, -1);
                        } else {
                            exchange.sendResponseHeaders(404, -1);
                        }
                    } else if ("GET".equals(method)) {
                        byte[] missing = "<Error><Code>NoSuchKey</Code></Error>".getBytes(StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(404, missing.length);
                        exchange.getResponseBody().write(missing);
                    } else {
                        exchange.sendResponseHeaders(405, -1);
                    }
                }
            });
            server.start();
            try (
                var storage = new S3MediaObjectStorageAdapter(
                    S3Client
                        .builder()
                        .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                        .region(Region.US_EAST_1)
                        .credentialsProvider(
                            StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"))
                        )
                        .forcePathStyle(true),
                    "test-bucket"
                );
                var context = openRecoveryContext(db.getCatalog(), Optional.of(storage))) {
                verifyScheduledPublication(db, context, checksum, visible, requests);
            } finally {
                server.stop(0);
            }
        });
    }

    private static void verifyScheduledPublication(
        Connection db,
        ConfigurableApplicationContext context,
        String checksum,
        AtomicBoolean visible,
        List<String> requests
    ) throws SQLException {
        Instant preparedAt = Instant.parse("2026-12-01T08:00:00.123456Z");
        String key = "delayed.png";
        String requestKey = "retry-after-scheduler";
        UUID jobId = UUID.randomUUID();
        UUID uploader = UUID.randomUUID();
        context
            .getBean(CreateUploadJobUseCase.class)
            .createUploadJob(
                CreateUploadJobRequestDto
                    .of(
                        jobId,
                        key,
                        uploader,
                        MediaUsage.PET_PROFILE,
                        preparedAt,
                        preparedAt,
                        key,
                        "image/png",
                        (long) PNG.length,
                        checksum,
                        requestKey
                    )
            );
        var jobs = new JpaUploadJobAccess(context);
        var scheduler = recoveryScheduler(
            context,
            preparedAt,
            context.getBean(RecoverUploadJobUseCase.class),
            (job, reason, time) -> {
                throw new IllegalStateException("observation write unavailable");
            }
        );

        scheduler.recheckUploadJobs();
        assertEquals(List.of("HEAD", "GET"), requests);
        assertEquals("PREPARED", jobs.findById(jobId).orElseThrow().getStatus());
        assertPublishedRowCount(db, 0);

        visible.set(true);
        scheduler.recheckUploadJobs();
        assertEquals(List.of("HEAD", "GET"), requests, "현재 순회의 끝에서 초기화해야 합니다");
        scheduler.recheckUploadJobs();

        var completed = jobs.findById(jobId).orElseThrow();
        assertEquals("COMPLETED", completed.getStatus());
        assertTrue(completed.getUpdatedAt().isAfter(preparedAt));
        assertEquals(List.of("HEAD", "GET", "HEAD"), requests);
        assertPublishedRowCount(db, 0);

        var upload = context.getBean(UploadMediaUseCase.class);
        var first = upload.uploadMedia(publicUpload(uploader, key, requestKey));
        var replay = upload.uploadMedia(publicUpload(uploader, key, requestKey));
        assertNotNull(first.getMediaId());
        assertEquals(first.getMediaId(), replay.getMediaId());
        assertEquals(
            key,
            context.getBean(MediaAccessStorePort.class).find(first.getMediaId()).orElseThrow().getObjectKey()
        );
        assertEquals(completed.getUpdatedAt(), jobs.findById(jobId).orElseThrow().getUpdatedAt());
        assertEquals(List.of("HEAD", "GET", "HEAD"), requests);
        assertPublishedRowCount(db, 1);
    }

    private static void assertPublishedRowCount(Connection db, int expected) throws SQLException {
        try (var query = db.createStatement(); var rows = query.executeQuery("SELECT COUNT(*) FROM media")) {
            assertTrue(rows.next());
            assertEquals(expected, rows.getInt(1));
        }
    }

    private static ConfigurableApplicationContext openRecoveryContext(String schema) {
        return openRecoveryContext(schema, Optional.empty());
    }

    private static ConfigurableApplicationContext openRecoveryContext(
        String schema,
        Optional<S3MediaObjectStorageAdapter> storage
    ) {
        return new SpringApplicationBuilder(MediaApplication.class)
            .web(WebApplicationType.NONE)
            .initializers(application -> {
                var context = (GenericApplicationContext) application;
                storage
                    .ifPresent(
                        adapter -> context
                            .addBeanFactoryPostProcessor(
                                beans -> beans.registerSingleton("s3MediaObjectStorage", adapter)
                            )
                    );
                context
                    .registerBean(
                        UploadRecoveryCheckpointPort.class,
                        () -> new UploadRecoveryCheckpointAdapter(
                            context.getBean(UploadRecoveryCheckpointRepository.class),
                            new UploadRecoveryCheckpointMapper(context.getBean(UploadJobPersistenceMapper.class))
                        )
                    );
                context
                    .registerBean(
                        RecordUploadRecoveryObservationPort.class,
                        () -> new UploadRecoveryObservationAdapter(
                            context.getBean(UploadJobJpaRepository.class),
                            context.getBean(UploadJobPersistenceMapper.class)
                        )
                    );
            })
            .run(
                "--spring.datasource.url=" + withDatabase(required("MEDIA_TEST_JDBC_URL"), schema),
                "--spring.datasource.username=" + required("MEDIA_TEST_DB_USER"),
                "--spring.datasource.password=" + required("MEDIA_TEST_DB_PASSWORD"),
                "--spring.jpa.hibernate.ddl-auto=none",
                "--media.s3.bucket=test-bucket",
                "--media.s3.region=us-east-1",
                "--media.upload-recovery.enabled=false"
            );
    }

    private static UploadRecoverySchedulerAdapter recoveryScheduler(
        ConfigurableApplicationContext context,
        Instant cutoff,
        List<String> observedKeys
    ) {
        var recovery = new RecoverUploadJobService(context.getBean(GetUploadJobPort.class), key -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            observedKeys.add(key);
            return Optional.empty();
        }, context.getBean(CompleteUploadJobUseCase.class), Clock.fixed(cutoff.plusSeconds(60), ZoneOffset.UTC));
        return recoveryScheduler(context, cutoff, recovery);
    }

    private static UploadRecoverySchedulerAdapter recoveryScheduler(
        ConfigurableApplicationContext context,
        Instant cutoff,
        RecoverUploadJobUseCase recovery
    ) {
        return recoveryScheduler(context, cutoff, recovery, (job, reason, time) -> {
        });
    }

    private static UploadRecoverySchedulerAdapter recoveryScheduler(
        ConfigurableApplicationContext context,
        Instant cutoff,
        RecoverUploadJobUseCase recovery,
        RecordUploadRecoveryObservationPort observations
    ) {
        return new UploadRecoverySchedulerAdapter(
            new RecheckUploadJobsService(
                recovery,
                context.getBean(UploadRecoveryCheckpointPort.class),
                observations,
                Clock.fixed(cutoff.plusSeconds(60), ZoneOffset.ofHours(9)),
                Duration.ofMinutes(1),
                1
            )
        );
    }

    private static UploadJob scheduledCandidate(UUID id, String key, Instant timestamp, String checksum) {
        return new UploadJob(
            id,
            key,
            UUID.randomUUID(),
            MediaUsage.PET_PROFILE,
            timestamp,
            timestamp,
            key,
            "image/png",
            (long) PNG.length,
            checksum
        );
    }

    private static void assertRecoveryCheckpoint(
        UploadRecoveryCheckpoint checkpoint,
        long version,
        Instant cutoff,
        UUID jobId
    ) {
        assertEquals(version, checkpoint.getVersion());
        assertEquals(cutoff, checkpoint.getCutoff());
        if (jobId == null) {
            assertNull(checkpoint.getCursor());
        } else {
            assertNotNull(checkpoint.getCursor());
            assertEquals(cutoff, checkpoint.getCursor().getUpdatedAt());
            assertEquals(jobId, checkpoint.getCursor().getJobId());
        }
    }

    @Test
    @DisplayName("기존 행을 마이그레이션하면 메타데이터와 조회 순서를 보존하고 동시 생성 시 중복을 거부한다")
    void migrationPersistenceUniquenessAndConcurrency() throws Exception {
        String url = required("MEDIA_TEST_JDBC_URL");
        String user = required("MEDIA_TEST_DB_USER");
        String password = required("MEDIA_TEST_DB_PASSWORD");
        var ds = new TestDataSource(url, user, password, null);
        String schema = "media_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE `" + schema + "`");
        }
        try {
            var isolated = new TestDataSource(url, user, password, schema);
            String sql;
            try (var in = getClass().getResourceAsStream("/db/migration/V1__create_upload_job.sql")) {
                assertNotNull(in);
                sql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) {
                s.execute(sql);
            }
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) {
                assertThrows(SQLException.class, () -> s.execute(sql), "duplicate migration must fail");
            }
            UUID legacyId = UUID.randomUUID();
            try (Connection c = isolated.getConnection();
                PreparedStatement insert = c.prepareStatement("""
                         INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status,\s\
                         created_at, updated_at)
                         VALUES (UUID_TO_BIN(?), 'legacy-key', UUID_TO_BIN(UUID()), 'PET_PROFILE', 'PREPARED',
                                 '2021-01-01 00:00:00.234567', '2021-01-01 00:00:00.345678')
                         """);
                var migration = getClass().getResourceAsStream("/db/migration/V2__add_upload_job_metadata.sql");
                Statement statement = c.createStatement()) {
                insert.setString(1, legacyId.toString());
                assertEquals(1, insert.executeUpdate());
                assertNotNull(migration);
                statement.execute(new String(migration.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                SQLException error = assertThrows(
                    SQLException.class,
                    () -> statement
                        .executeUpdate(
                            "UPDATE upload_job SET file_name = 'partial.png' WHERE object_key = 'legacy-key'"
                        )
                );
                assertEquals(3819, error.getErrorCode(), "partial metadata must violate the CHECK constraint");
            }
            try (var migration = getClass().getResourceAsStream("/db/migration/V3__index_upload_job_candidates.sql");
                Connection connection = isolated.getConnection();
                Statement statement = connection.createStatement()) {
                assertNotNull(migration);
                statement.execute(new String(migration.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            applyMigrations(isolated, COMPLETION_MIGRATION, PUBLICATION_MIGRATION);
            applyMigrations(isolated, PUBLICATION_MIGRATION);
            applyMigrations(isolated, ACCESS_MIGRATION);
            try (var connection = isolated.getConnection(); var statement = connection.createStatement()) {
                var invalid = assertThrows(
                    SQLException.class,
                    () -> statement
                        .executeUpdate("UPDATE upload_job SET status = 'COMPLETED' WHERE object_key = 'legacy-key'")
                );
                assertEquals(3819, invalid.getErrorCode(), "완료 행에 증거가 필요합니다");
            }
            String databaseUrl = withDatabase(url, schema);
            var writeProbe = new UploadJobMySqlWriteProbe(isolated);
            try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MediaApplication.class)
                .initializers(
                    UploadJobReadTransactionProbe::installMapper,
                    ctx -> ctx.getBeanFactory().registerSingleton("dataSource", writeProbe)
                )
                .web(WebApplicationType.NONE)
                .run(
                    "--spring.datasource.url=" + databaseUrl,
                    "--spring.datasource.username=" + user,
                    "--spring.datasource.password=" + password,
                    "--spring.jpa.hibernate.ddl-auto=none",
                    "--spring.jpa.properties.hibernate.session_factory.statement_inspector="
                        + UploadJobReadTransactionProbe.class.getName(),
                    "--media.s3.bucket=test-bucket",
                    "--media.s3.region=us-east-1"
                )) {
                var adapterDefinition = (AbstractBeanDefinition) context
                    .getBeanFactory()
                    .getBeanDefinition("uploadJobPersistenceAdapter");
                assertNull(adapterDefinition.getInstanceSupplier(), "use the production adapter factory method");
                var repository = new JpaUploadJobAccess(context);
                var factory = context.getBean(EntityManagerFactory.class);
                verifyCandidatePagination(repository, factory);
                UploadJob legacy = UploadJobReadTransactionProbe
                    .observe(factory, 1, () -> repository.findById(legacyId).orElseThrow());
                assertEquals("legacy-key", legacy.getObjectKey());
                assertEquals(Instant.parse("2021-01-01T00:00:00.234567Z"), legacy.getCreatedAt());
                assertEquals(Instant.parse("2021-01-01T00:00:00.345678Z"), legacy.getUpdatedAt());
                assertNull(legacy.getFileName());
                assertNull(legacy.getContentType());
                assertNull(legacy.getFileSizeBytes());
                assertNull(legacy.getChecksumSha256());
                assertEquals(
                    List.of(legacy),
                    repository
                        .findPreparedBefore(
                            legacy.getUpdatedAt(),
                            1,
                            UploadJobCursor.of(Instant.parse("2021-01-01T00:00:00Z"), legacyId)
                        )
                );
                verifyPreparedUpload(context, isolated, writeProbe);
                verifyCompletionRecovery(context, isolated, writeProbe, repository);
                verifyPostAccessTransitions(context.getBean(MediaAccessStorePort.class), isolated);
                var time = Instant.parse("2026-11-29T12:00:00.123456Z");
                var job = new UploadJob(
                    UUID.randomUUID(),
                    "파일/" + UUID.randomUUID(),
                    UUID.randomUUID(),
                    MediaUsage.PET_PROFILE,
                    time,
                    time
                );
                assertTrue(repository.findById(job.getJobId()).isEmpty());
                repository.create(job);
                assertEquals(job, repository.findById(job.getJobId()).orElseThrow());
                try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) {
                    c.setAutoCommit(false);
                    s.executeUpdate("""
                        INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status,\s\
                        created_at, updated_at)
                        SELECT UUID_TO_BIN(UUID()), _binary'rollback-probe', uploader_uuid, media_usage, status,\s\
                        created_at, updated_at
                        FROM upload_job LIMIT 1
                        """);
                    c.rollback();
                }
                try (Connection c = isolated.getConnection();
                    Statement s = c.createStatement();
                    ResultSet result = s
                        .executeQuery("SELECT COUNT(*) FROM upload_job WHERE object_key = _binary'rollback-probe'")) {
                    assertTrue(result.next());
                    assertEquals(0, result.getInt(1));
                }
                var duplicateId = new UploadJob(
                    job.getJobId(),
                    "different-" + UUID.randomUUID(),
                    job.getUploaderId(),
                    job.getUsage(),
                    time,
                    time
                );
                verifyDeferredFlush(context, duplicateId, writeProbe);
                assertConflict(() -> repository.create(duplicateId), "UPLOAD_JOB_ID_CONFLICT", "PRIMARY", writeProbe);
                var duplicateKey = new UploadJob(
                    UUID.randomUUID(),
                    job.getObjectKey(),
                    job.getUploaderId(),
                    job.getUsage(),
                    time,
                    time
                );
                assertConflict(
                    () -> repository.create(duplicateKey),
                    "UPLOAD_OBJECT_KEY_CONFLICT",
                    "uk_upload_job_object_key",
                    writeProbe
                );
                assertConflictWhenRollbackAlsoFails(
                    repository,
                    duplicateId,
                    ErrorCode.UPLOAD_JOB_ID_CONFLICT,
                    writeProbe
                );
                assertConflictWhenRollbackAlsoFails(
                    repository,
                    duplicateKey,
                    ErrorCode.UPLOAD_OBJECT_KEY_CONFLICT,
                    writeProbe
                );
                assertEquals(job, repository.findById(job.getJobId()).orElseThrow());
                assertTrue(repository.findById(duplicateKey.getJobId()).isEmpty());
                var first = new UploadJob(UUID.randomUUID(), "race", job.getUploaderId(), job.getUsage(), time, time);
                var second = new UploadJob(UUID.randomUUID(), "race", job.getUploaderId(), job.getUsage(), time, time);
                verifyRace(repository, first, second, "UPLOAD_OBJECT_KEY_CONFLICT", writeProbe);
                var pkRace = new UploadJob(
                    UUID.randomUUID(),
                    "pk-race-a",
                    job.getUploaderId(),
                    job.getUsage(),
                    time,
                    time
                );
                var pkRaceOther = new UploadJob(
                    pkRace.getJobId(),
                    "pk-race-b",
                    job.getUploaderId(),
                    job.getUsage(),
                    time,
                    time
                );
                verifyRace(repository, pkRace, pkRaceOther, "UPLOAD_JOB_ID_CONFLICT", writeProbe);
                verifyUnknownUniqueConstraint(isolated, repository, job);
                verifyCorruptKey(isolated, repository);
            }
        } finally {
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
                s.execute("DROP DATABASE `" + schema + "`");
            }
        }
    }

    @Test
    @DisplayName("MySQL 연결 언어가 한국어이고 JDBC 오류에 SQL을 붙여도 운영 풀이 고유 제약을 구별한다")
    void classifiesDuplicatesWithKoreanConnectionLocaleAndQueryDiagnostics() throws Exception {
        String url = required("MEDIA_TEST_JDBC_URL");
        String user = required("MEDIA_TEST_DB_USER");
        String password = required("MEDIA_TEST_DB_PASSWORD");
        var server = new TestDataSource(url, user, password, null);
        String schema = "media_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = server.getConnection(); Statement sql = connection.createStatement()) {
            sql.execute("CREATE DATABASE `" + schema + "`");
        }
        try {
            String schemaUrl = withDatabase(url, schema);
            String koreanUrl = schemaUrl + (schemaUrl.contains("?") ? "&" : "?")
                + "sessionVariables=lc_messages%3D%27ko_KR%27&dumpQueriesOnException=true";
            try (Connection connection = DriverManager.getConnection(koreanUrl, user, password);
                Statement sql = connection.createStatement()) {
                assertEquals("ko_KR", sessionLocale(sql));
                applyMigrations(
                    connection,
                    "V1__create_upload_job.sql",
                    "V2__add_upload_job_metadata.sql",
                    "V3__index_upload_job_candidates.sql",
                    COMPLETION_MIGRATION,
                    PUBLICATION_MIGRATION
                );
            }
            try (var context = new SpringApplicationBuilder(MediaApplication.class)
                .web(WebApplicationType.NONE)
                .run(
                    "--spring.datasource.url=" + koreanUrl,
                    "--spring.datasource.username=" + user,
                    "--spring.datasource.password=" + password,
                    "--spring.jpa.hibernate.ddl-auto=none",
                    "--media.s3.bucket=test-bucket",
                    "--media.s3.region=us-east-1"
                )) {
                try (var connection = context.getBean(DataSource.class).getConnection();
                    var sql = connection.createStatement()) {
                    assertEquals("en_US", sessionLocale(sql));
                }
                var access = new JpaUploadJobAccess(context);
                var time = Instant.parse("2026-12-01T00:00:00Z");
                var job = new UploadJob(
                    UUID.randomUUID(),
                    "locale-test",
                    UUID.randomUUID(),
                    MediaUsage.PET_PROFILE,
                    time,
                    time
                );
                access.create(job);
                var sameId = new UploadJob(
                    job.getJobId(),
                    "locale-test-2",
                    job.getUploaderId(),
                    job.getUsage(),
                    time,
                    time
                );
                var sameKey = new UploadJob(
                    UUID.randomUUID(),
                    job.getObjectKey(),
                    job.getUploaderId(),
                    job.getUsage(),
                    time,
                    time
                );
                var pkError = assertThrows(BusinessException.class, () -> access.create(sameId));
                var keyError = assertThrows(BusinessException.class, () -> access.create(sameKey));
                assertEquals(ErrorCode.UPLOAD_JOB_ID_CONFLICT, pkError.getErrorCode());
                assertEquals(ErrorCode.UPLOAD_OBJECT_KEY_CONFLICT, keyError.getErrorCode());
                for (var cause : List
                    .of(
                        sqlCause(pkError),
                        sqlCause(keyError),
                        verifyUnknownUniqueConstraint(context.getBean(DataSource.class), access, job)
                    )) {
                    assertEquals(1062, cause.getErrorCode());
                    assertTrue(cause.getMessage().contains("Query being executed when exception was thrown:"));
                }
            }
        } finally {
            try (Connection connection = server.getConnection(); Statement sql = connection.createStatement()) {
                sql.execute("DROP DATABASE `" + schema + "`");
            }
        }
    }

    private static String sessionLocale(Statement sql) throws SQLException {
        try (ResultSet rows = sql.executeQuery("SELECT @@session.lc_messages")) {
            assertTrue(rows.next());
            return rows.getString(1);
        }
    }

    @Test
    @DisplayName("Spring 내부 업로드에 격리 MySQL과 외부 루프백 S3Mock을 연결해 완료와 복구를 확인한다")
    void completesAndRecoversWithMySqlAndS3Mock(@TempDir Path directory) throws Exception {
        String address = System.getenv("MEDIA_TEST_S3_ENDPOINT");
        assumeTrue(address != null && !address.isBlank(), "MEDIA_TEST_S3_ENDPOINT가 지정된 경우에 실행합니다");
        URI endpoint = URI.create(address);
        assertTrue(
            "http".equals(endpoint.getScheme()) && "127.0.0.1".equals(endpoint.getHost()) && endpoint.getPort() > 0
                && endpoint.getUserInfo() == null && endpoint.getRawQuery() == null && endpoint.getRawFragment() == null
                && endpoint.getRawPath().isEmpty(),
            "루프백 S3Mock 주소를 사용합니다"
        );

        String url = required("MEDIA_TEST_JDBC_URL");
        String user = required("MEDIA_TEST_DB_USER");
        String password = required("MEDIA_TEST_DB_PASSWORD");
        var server = new TestDataSource(url, user, password, null);
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String schema = "media_test_" + suffix;
        String bucket = "media-combined-" + suffix;
        var builder = S3Client
            .builder()
            .endpointOverride(endpoint)
            .region(Region.US_EAST_1)
            .forcePathStyle(true)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")));
        try (var client = builder.build(); var storage = new ObservedPublicationStorage(builder, bucket)) {
            client.createBucket(req -> req.bucket(bucket));
            try {
                try (var connection = server.getConnection(); var sql = connection.createStatement()) {
                    sql.execute("CREATE DATABASE `" + schema + "`");
                }
                try {
                    var isolated = new TestDataSource(url, user, password, schema);
                    var probe = new UploadJobMySqlWriteProbe(isolated);
                    applyMigrations(
                        isolated,
                        "V1__create_upload_job.sql",
                        "V2__add_upload_job_metadata.sql",
                        "V3__index_upload_job_candidates.sql",
                        COMPLETION_MIGRATION,
                        PUBLICATION_MIGRATION,
                        ACCESS_MIGRATION
                    );
                    try (var context = new SpringApplicationBuilder(MediaApplication.class)
                        .initializers(
                            ctx -> ctx
                                .addBeanFactoryPostProcessor(
                                    beans -> beans.registerSingleton("s3MediaObjectStorage", storage)
                                ),
                            ctx -> ctx.getBeanFactory().registerSingleton("dataSource", probe)
                        )
                        .web(WebApplicationType.NONE)
                        .run(
                            "--spring.datasource.url=" + withDatabase(url, schema),
                            "--spring.datasource.username=" + user,
                            "--spring.datasource.password=" + password,
                            "--spring.jpa.hibernate.ddl-auto=none",
                            "--media.s3.bucket=" + bucket,
                            "--media.s3.region=us-east-1"
                        )) {
                        verifyCombinedUpload(context, storage, client, bucket, directory);
                        verifyPublishedUpload(context, storage, client, bucket);
                        verifyPublicationRetryAfterStorageFailure(context, storage);
                        verifyPublicationCommitReplyLoss(context, storage, probe);
                    }
                } finally {
                    try (var connection = server.getConnection(); var sql = connection.createStatement()) {
                        sql.execute("DROP DATABASE `" + schema + "`");
                    }
                }
            } finally {
                for (var object : client.listObjectsV2(req -> req.bucket(bucket)).contents()) {
                    client.deleteObject(req -> req.bucket(bucket).key(object.key()));
                }
                client.deleteBucket(req -> req.bucket(bucket));
            }
        }
    }

    private static void verifyCombinedUpload(
        ConfigurableApplicationContext context,
        S3MediaObjectStorageAdapter storage,
        S3Client client,
        String bucket,
        Path directory
    ) throws Exception {
        assertTrue(context.getBean(S3MediaObjectStorageAdapter.class) == storage);
        String checksum = sha256(PNG);
        var jobs = new JpaUploadJobAccess(context);
        var upload = context.getBean(CreatePreparedUploadUseCase.class);
        var created = upload
            .createPreparedUpload(
                CreatePreparedUploadRequestDto
                    .of(
                        UUID.randomUUID(),
                        MediaUsage.PET_PROFILE,
                        "combined.png",
                        "image/png",
                        new ByteArrayInputStream(PNG)
                    )
            );
        var completed = jobs.findById(created.getJobId()).orElseThrow();
        assertEquals("COMPLETED", completed.getStatus());
        assertEquals(created.getCompletedAt(), completed.getUpdatedAt());
        assertEquals(created.getStorageResult().getKey(), completed.getObjectKey());
        assertEquals(checksum, completed.getChecksumSha256());
        assertEquals((long) PNG.length, completed.getFileSizeBytes());
        assertEquals("image/png", completed.getContentType());
        var stored = client.getObjectAsBytes(req -> req.bucket(bucket).key(completed.getObjectKey()));
        assertArrayEquals(PNG, stored.asByteArray());
        assertEquals("image/png", stored.response().contentType());

        UploadJob pending = recoveryCandidate("delayed-combined.png", checksum);
        jobs.create(pending);
        var recover = context.getBean(RecoverUploadJobUseCase.class);
        assertEquals("OBJECT_ABSENT", recover.recoverUploadJob(pending.getJobId()).getStatus().name());
        Path file = Files.write(directory.resolve("delayed.png"), PNG);
        storage.createMediaObject(pending.getObjectKey(), file, MediaType.PNG, PNG.length, checksum);
        var observed = storage.getMediaObjectMetadata(pending.getObjectKey()).orElseThrow();
        assertEquals(PNG.length, observed.getSizeBytes());
        assertEquals("image/png", observed.getContentType());
        var recovered = recover.recoverUploadJob(pending.getJobId());
        if (observed.getChecksumSha256() != null && "FULL_OBJECT".equals(observed.getChecksumType())) {
            assertEquals(checksum, observed.getChecksumSha256());
            assertEquals("COMPLETED", recovered.getStatus().name());
            assertEquals(recovered.getCompletedAt(), jobs.findById(pending.getJobId()).orElseThrow().getUpdatedAt());
        } else {
            assertEquals("MISSING_OBJECT_METADATA", recovered.getStatus().name());
            assertEquals("PREPARED", jobs.findById(pending.getJobId()).orElseThrow().getStatus());
        }
        System.out.println("Combined MySQL/S3Mock checksum evidence: " + recovered.getStatus());
    }

    private static void verifyPublishedUpload(
        ConfigurableApplicationContext context,
        ObservedPublicationStorage storage,
        S3Client client,
        String bucket
    ) throws Exception {
        var upload = context.getBean(UploadMediaUseCase.class);
        UUID uploader = UUID.randomUUID();
        int before = client.listObjectsV2(request -> request.bucket(bucket)).contents().size();
        int beforeAttempts = storage.putAttempts.get();
        var first = upload.uploadMedia(publicUpload(uploader, "receipt.png", "repeatable-request"));
        var repeated = upload.uploadMedia(publicUpload(uploader, "receipt.png", "repeatable-request"));
        assertEquals(first.getMediaId(), repeated.getMediaId());
        assertEquals("receipt.png", repeated.getFileName());
        assertEquals("image/png", repeated.getContentType());
        assertEquals(PNG.length, repeated.getFileSizeBytes());
        assertEquals(MediaUsage.PET_PROFILE, repeated.getUsage());
        assertEquals(first.getCreatedAt(), repeated.getCreatedAt());
        var conflict = assertThrows(
            BusinessException.class,
            () -> upload.uploadMedia(publicUpload(uploader, "other.png", "repeatable-request"))
        );
        assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, conflict.getErrorCode());
        assertEquals(beforeAttempts + 1, storage.putAttempts.get());
        assertEquals(before + 1, client.listObjectsV2(request -> request.bucket(bucket)).contents().size());
        try (Connection db = context.getBean(DataSource.class).getConnection();
            Statement query = db.createStatement();
            ResultSet rows = query.executeQuery("SELECT COUNT(*) FROM media")) {
            assertTrue(rows.next());
            assertEquals(1, rows.getInt(1));
        }

        var distinctKey = upload.uploadMedia(publicUpload(uploader, "receipt.png", "REPEATABLE-REQUEST"));
        var distinctOwner = upload.uploadMedia(publicUpload(UUID.randomUUID(), "receipt.png", "repeatable-request"));
        assertFalse(first.getMediaId().equals(distinctKey.getMediaId()));
        assertFalse(first.getMediaId().equals(distinctOwner.getMediaId()));
        assertEquals(before + 3, client.listObjectsV2(request -> request.bucket(bucket)).contents().size());

        var barrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> attemptConcurrentPublication(upload, uploader, barrier));
            var two = pool.submit(() -> attemptConcurrentPublication(upload, uploader, barrier));
            UUID oneId = one.get(10, TimeUnit.SECONDS);
            UUID twoId = two.get(10, TimeUnit.SECONDS);
            UUID replayId = upload.uploadMedia(publicUpload(uploader, "receipt.png", "shared-retry")).getMediaId();
            assertTrue(oneId != null || twoId != null);
            if (oneId != null) {
                assertEquals(replayId, oneId);
            }
            if (twoId != null) {
                assertEquals(replayId, twoId);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(before + 4, client.listObjectsV2(request -> request.bucket(bucket)).contents().size());
        assertEquals(beforeAttempts + 4, storage.putAttempts.get());
        var access = context.getBean(MediaAccessStorePort.class);
        String key = access.find(first.getMediaId()).orElseThrow().getObjectKey();
        access.abandon(first.getMediaId(), uploader);
        var replay = upload.uploadMedia(publicUpload(uploader, "receipt.png", "repeatable-request"));
        assertEquals(first.getMediaId(), replay.getMediaId());
        assertTrue(access.find(first.getMediaId()).isEmpty());
        assertEquals(beforeAttempts + 4, storage.putAttempts.get());
        assertArrayEquals(PNG, client.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray());
    }

    private static UUID attemptConcurrentPublication(UploadMediaUseCase upload, UUID uploader, CyclicBarrier barrier)
        throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try {
            return upload.uploadMedia(publicUpload(uploader, "receipt.png", "shared-retry")).getMediaId();
        } catch (BusinessException pending) {
            assertEquals(ErrorCode.STORAGE_UNAVAILABLE, pending.getErrorCode());
            return null;
        }
    }

    private static void verifyPublicationRetryAfterStorageFailure(
        ConfigurableApplicationContext context,
        ObservedPublicationStorage storage
    ) {
        assertStorageFailureDoesNotRepeatPut(
            context.getBean(UploadMediaUseCase.class),
            storage,
            StorageFailure.STORAGE_REJECTED,
            ErrorCode.STORAGE_REJECTED
        );
        assertStorageFailureDoesNotRepeatPut(
            context.getBean(UploadMediaUseCase.class),
            storage,
            StorageFailure.STORAGE_OUTCOME_UNKNOWN,
            ErrorCode.STORAGE_UNAVAILABLE
        );
    }

    private static void verifyPublicationCommitReplyLoss(
        ConfigurableApplicationContext context,
        ObservedPublicationStorage storage,
        UploadJobMySqlWriteProbe probe
    ) {
        var upload = context.getBean(UploadMediaUseCase.class);
        UUID uploader = UUID.randomUUID();
        int before = storage.putAttempts.get();
        probe.losePublicationCommitReply.set(true);
        try {
            UUID published = upload.uploadMedia(publicUpload(uploader, "commit.png", "commit-reply-lost")).getMediaId();
            assertFalse(probe.losePublicationCommitReply.get(), "공개 행 커밋 응답 유실을 실행해야 합니다");
            assertEquals(
                published,
                upload.uploadMedia(publicUpload(uploader, "commit.png", "commit-reply-lost")).getMediaId()
            );
            assertEquals(before + 1, storage.putAttempts.get());
        } finally {
            probe.losePublicationCommitReply.set(false);
        }
    }

    private static void assertStorageFailureDoesNotRepeatPut(
        UploadMediaUseCase upload,
        ObservedPublicationStorage storage,
        StorageFailure injection,
        ErrorCode expected
    ) {
        UUID uploader = UUID.randomUUID();
        int attemptsBefore = storage.putAttempts.get();
        storage.nextFailure.set(injection);
        assertEquals(
            expected,
            assertThrows(BusinessException.class, () -> upload.uploadMedia(publicUpload(uploader, "file.png", "key")))
                .getErrorCode()
        );
        assertEquals(
            expected,
            assertThrows(BusinessException.class, () -> upload.uploadMedia(publicUpload(uploader, "file.png", "key")))
                .getErrorCode()
        );
        assertEquals(attemptsBefore + 1, storage.putAttempts.get());
    }

    private static final class ObservedPublicationStorage extends S3MediaObjectStorageAdapter {
        private final AtomicInteger putAttempts = new AtomicInteger();
        private final AtomicReference<StorageFailure> nextFailure = new AtomicReference<>();

        ObservedPublicationStorage(S3ClientBuilder builder, String bucket) {
            super(builder, bucket);
        }

        @Override
        public void createMediaObject(String key, Path file, MediaType type, long size, String checksum) {
            putAttempts.incrementAndGet();
            StorageFailure failure = nextFailure.getAndSet(null);
            if (failure != null) {
                throw new StorageException(failure, key);
            }
            super.createMediaObject(key, file, type, size, checksum);
        }
    }

    private static UploadMediaRequestDto publicUpload(UUID uploader, String fileName, String idempotencyKey) {
        return UploadMediaRequestDto
            .of(uploader, MediaUsage.PET_PROFILE, fileName, "image/png", new ByteArrayInputStream(PNG), idempotencyKey);
    }

    private static void assertConflictWhenRollbackAlsoFails(
        JpaUploadJobAccess repository,
        UploadJob duplicate,
        ErrorCode expected,
        UploadJobMySqlWriteProbe probe
    ) {
        probe.events.clear();
        probe.observe = true;
        probe.loseRollbackReply = true;
        try {
            var failure = assertThrows(BusinessException.class, () -> repository.create(duplicate));
            assertEquals(expected, failure.getErrorCode());
            assertEquals("08006", sqlCause(failure).getSQLState());
            assertEquals("test rollback reply lost", sqlCause(failure).getMessage());
            assertEquals(1, failure.getSuppressed().length);
            var insertFailure = assertInstanceOf(BusinessException.class, failure.getSuppressed()[0]);
            assertEquals(expected, insertFailure.getErrorCode());
            assertEquals(1062, sqlCause(insertFailure).getErrorCode());
            assertEquals(List.of("INSERT before JDBC commit", "INSERT failed 1062", "JDBC rollback"), probe.events);
        } finally {
            probe.observe = false;
            probe.loseRollbackReply = false;
        }
    }

    private static SQLException verifyUnknownUniqueConstraint(
        DataSource isolated,
        JpaUploadJobAccess repository,
        UploadJob sample
    ) throws SQLException {
        try (Connection connection = isolated.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE upload_job ADD UNIQUE KEY uk_test_filename (file_name)");
        }
        String fileName = "uk_upload_job_object_key.png";
        var first = new UploadJob(
            UUID.randomUUID(),
            "extra-unique-a",
            sample.getUploaderId(),
            sample.getUsage(),
            sample.getCreatedAt(),
            sample.getUpdatedAt(),
            fileName,
            "image/png",
            42L
        );
        var second = new UploadJob(
            UUID.randomUUID(),
            "extra-unique-b",
            sample.getUploaderId(),
            sample.getUsage(),
            sample.getCreatedAt(),
            sample.getUpdatedAt(),
            fileName,
            "image/png",
            42L
        );
        repository.create(first);
        var failure = assertThrows(RuntimeException.class, () -> repository.create(second));
        assertCode("UPLOAD_JOB_WRITE_FAILED", failure);
        var cause = sqlCause(failure);
        assertEquals(1062, cause.getErrorCode());
        assertTrue(cause.getMessage().contains("uk_test_filename"));
        assertTrue(cause.getMessage().contains("uk_upload_job_object_key"));
        assertEquals(first, repository.findById(first.getJobId()).orElseThrow());
        assertTrue(repository.findById(second.getJobId()).isEmpty());
        return cause;
    }

    private static void verifyCandidatePagination(JpaUploadJobAccess repository, EntityManagerFactory factory) {
        Instant cutoff = Instant.parse("2020-01-01T00:00:00.123456Z");
        UUID uploader = UUID.randomUUID();
        var first = new UploadJob(
            UUID.fromString("00000000-0000-0000-0000-000000000001"),
            "미디어/東京/🐾",
            uploader,
            MediaUsage.PET_PROFILE,
            cutoff,
            cutoff
        );
        var second = new UploadJob(
            UUID.fromString("80000000-0000-0000-0000-000000000000"),
            "page-two",
            uploader,
            MediaUsage.PET_PROFILE,
            cutoff,
            cutoff
        );
        Instant nextTime = cutoff.plusNanos(1000);
        var next = new UploadJob(
            UUID.fromString("00000000-0000-0000-0000-000000000000"),
            "page-next",
            uploader,
            MediaUsage.PET_PROFILE,
            nextTime,
            nextTime
        );
        var later = new UploadJob(
            UUID.randomUUID(),
            "page-later",
            uploader,
            MediaUsage.PET_PROFILE,
            cutoff.plusSeconds(1),
            cutoff.plusSeconds(1)
        );
        repository.create(second);
        repository.create(first);
        repository.create(next);
        repository.create(later);
        assertEquals(first, repository.findById(first.getJobId()).orElseThrow());
        assertEquals(List.of(first), repository.findPreparedBefore(cutoff, 1, null));
        assertEquals(
            List.of(second),
            UploadJobReadTransactionProbe
                .observe(
                    factory,
                    1,
                    () -> repository.findPreparedBefore(cutoff, 1, UploadJobCursor.of(cutoff, first.getJobId()))
                )
        );
        assertEquals(
            List.of(),
            repository.findPreparedBefore(cutoff, 100, UploadJobCursor.of(cutoff, second.getJobId()))
        );
        assertEquals(
            List.of(first, second),
            UploadJobReadTransactionProbe.observe(factory, 2, () -> repository.findPreparedBefore(cutoff, 100, null))
        );
        assertEquals(
            List.of(next),
            repository.findPreparedBefore(nextTime.plusNanos(999), 1, UploadJobCursor.of(cutoff, second.getJobId()))
        );
        assertEquals(List.of(first, second), repository.findPreparedBefore(nextTime.minusNanos(1), 100, null));
        assertEquals(List.of(), repository.findPreparedBefore(cutoff.minusNanos(1000), 100, null));
        assertNull(repository.findPreparedBefore(cutoff, 100, null).get(0).getFileName());
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(null, 1, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 0, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 101, null));
        assertThrows(
            RuntimeException.class,
            () -> repository.findPreparedBefore(cutoff, 1, UploadJobCursor.of(null, first.getJobId()))
        );
        assertThrows(
            RuntimeException.class,
            () -> repository.findPreparedBefore(cutoff, 1, UploadJobCursor.of(cutoff, null))
        );
    }

    private static void verifyCorruptKey(DataSource isolated, JpaUploadJobAccess repository) throws SQLException {
        UUID corrupt = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        try (Connection db = isolated.getConnection(); PreparedStatement insert = db.prepareStatement("""
                        INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status,
                                                created_at, updated_at)
                        VALUES (UUID_TO_BIN(?), X'FF', UUID_TO_BIN(UUID()), 'PET_PROFILE', 'PREPARED',
                                '2020-01-01 00:00:00.123456', '2020-01-01 00:00:00.123456')
                        """)) {
            insert.setString(1, corrupt.toString());
            assertEquals(1, insert.executeUpdate());
        }
        Instant cutoff = Instant.parse("2020-01-01T00:00:00.123456Z");
        var cursor = UploadJobCursor.of(cutoff, UUID.fromString("00000000-0000-0000-0000-000000000001"));
        assertCorruptKey(() -> repository.findById(corrupt));
        assertCorruptKey(() -> repository.findPreparedBefore(cutoff, 3, null));
        assertCorruptKey(() -> repository.findPreparedBefore(cutoff, 2, cursor));
    }

    private static void assertCorruptKey(org.junit.jupiter.api.function.Executable query) {
        var error = assertThrows(IllegalStateException.class, query);
        assertInstanceOf(CharacterCodingException.class, error.getCause());
    }

    private static void verifyPreparedUpload(
        ConfigurableApplicationContext context,
        DataSource isolated,
        UploadJobMySqlWriteProbe probe
    ) throws Exception {
        byte[] png = PNG;
        String expectedChecksum = sha256(png);
        UUID uploader = UUID.randomUUID();
        var requests = new AtomicInteger();
        var putKey = new AtomicReference<String>();
        var observedId = new AtomicReference<UUID>();
        var getJobs = context.getBean(GetUploadJobPort.class);
        var temporary = new LocalTemporaryMediaFileAdapter();
        var service = new CreatePreparedUploadService(
            new CreateMediaStorageService(
                new CreateMediaValidationService(new MediaContentSignatureAdapter()),
                (key, path, type, size, checksum) -> {
                    requests.incrementAndGet();
                    assertEquals(expectedChecksum, checksum);
                    observedId.set(assertPreparedRowCommitted(isolated, key, png.length, checksum));
                    putKey.set(key);
                    assertEquals("image/png", type.getMimeType());
                    assertEquals(png.length, size);
                    try {
                        assertArrayEquals(png, Files.readAllBytes(path));
                    } catch (java.io.IOException error) {
                        throw new java.io.UncheckedIOException(error);
                    }
                },
                temporary,
                temporary,
                temporary
            ),
            context.getBean(CreateUploadJobUseCase.class),
            context.getBean(CompleteUploadJobUseCase.class),
            "",
            java.time.Clock.systemUTC()
        );
        var outerTransaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        var command = CreatePreparedUploadRequestDto
            .of(uploader, MediaUsage.PET_PROFILE, "사진.png", "image/png", new ByteArrayInputStream(png));
        var result = outerTransaction.execute(status -> service.createPreparedUpload(command));
        assertNotNull(result);
        var job = getJobs.getUploadJob(result.getJobId()).orElseThrow();
        assertEquals(1, requests.get());
        assertEquals(result.getJobId(), observedId.get());
        assertEquals(putKey.get(), job.getObjectKey());
        assertEquals(uploader, job.getUploaderId());
        assertEquals(MediaUsage.PET_PROFILE, job.getUsage());
        assertEquals("COMPLETED", job.getStatus());
        assertEquals(result.getCompletedAt(), job.getUpdatedAt());
        assertEquals(expectedChecksum, job.getChecksumSha256());
        assertEquals("사진.png", job.getFileName());
        assertEquals("image/png", job.getContentType());
        assertEquals((long) png.length, job.getFileSizeBytes());
        assertEquals(result.getStorageResult().getKey(), job.getObjectKey());

        try (Connection connection = isolated.getConnection(); Statement statement = connection.createStatement()) {
            statement
                .execute(
                    "ALTER TABLE upload_job ADD CONSTRAINT chk_test_filename " + "CHECK (file_name <> 'reject.png')"
                );
        }
        var rejected = CreatePreparedUploadRequestDto
            .of(uploader, MediaUsage.PET_PROFILE, "reject.png", "image/png", new ByteArrayInputStream(png));
        var dbFailure = assertThrows(PreparedUploadException.class, () -> service.createPreparedUpload(rejected));
        assertCode("UPLOAD_JOB_WRITE_FAILED", dbFailure);
        assertEquals(3819, sqlCause(dbFailure).getErrorCode());
        assertTrue(getJobs.getUploadJob(dbFailure.getJobId()).isEmpty());
        assertEquals(1, requests.get(), "failed INSERT must not PUT");

        var uncertain = CreatePreparedUploadRequestDto
            .of(uploader, MediaUsage.PET_PROFILE, "unknown.png", "image/png", new ByteArrayInputStream(png));
        probe.events.clear();
        probe.observe = true;
        probe.loseCommitReply = true;
        PreparedUploadException unknown;
        try {
            unknown = assertThrows(PreparedUploadException.class, () -> service.createPreparedUpload(uncertain));
            assertEquals(List.of("INSERT before JDBC commit", "JDBC commit"), probe.events);
        } finally {
            probe.observe = false;
            probe.loseCommitReply = false;
        }
        assertCode("UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN", unknown);
        assertEquals("08007", sqlCause(unknown).getSQLState());
        assertEquals("unknown.png", getJobs.getUploadJob(unknown.getJobId()).orElseThrow().getFileName());
        assertEquals(1, requests.get(), "lost commit reply must not PUT");
    }

    private static UUID assertPreparedRowCommitted(DataSource isolated, String key, long sizeBytes, String checksum) {
        try (Connection connection = isolated.getConnection()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            try (PreparedStatement query = connection
                .prepareStatement(
                    "SELECT BIN_TO_UUID(job_uuid), file_name, content_type, file_size, checksum_sha256 FROM upload_job "
                        + "WHERE object_key = ? AND status = 'PREPARED'"
                )) {
                query.setBytes(1, key.getBytes(StandardCharsets.UTF_8));
                try (ResultSet rows = query.executeQuery()) {
                    assertTrue(rows.next());
                    UUID jobId = UUID.fromString(rows.getString(1));
                    assertEquals("사진.png", rows.getString(2));
                    assertEquals("image/png", rows.getString(3));
                    assertEquals(sizeBytes, rows.getLong(4));
                    assertArrayEquals(Base64.getDecoder().decode(checksum), rows.getBytes(5));
                    assertFalse(rows.next());
                    return jobId;
                }
            }
        } catch (SQLException error) {
            throw new AssertionError("PUT 직전 준비 기록 조회 실패", error);
        }
    }

    private static void applyMigrations(DataSource dataSource, String... files) throws SQLException {
        try (var connection = dataSource.getConnection()) {
            applyMigrations(connection, files);
        }
    }

    private static void applyMigrations(Connection connection, String... files) {
        for (String file : files) {
            var resource = new EncodedResource(new ClassPathResource("db/migration/" + file), StandardCharsets.UTF_8);
            ScriptUtils.executeSqlScript(connection, resource);
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void verifyCompletionRecovery(
        ConfigurableApplicationContext context,
        DataSource isolated,
        UploadJobMySqlWriteProbe probe,
        JpaUploadJobAccess repository
    ) throws Exception {
        String checksum = sha256(PNG);
        var get = context.getBean(GetUploadJobPort.class);
        var complete = context.getBean(CompleteUploadJobUseCase.class);

        UploadJob rolledBack = recoveryCandidate("completion-rollback.png", checksum);
        repository.create(rolledBack);
        try (var connection = isolated.getConnection(); var sql = connection.createStatement()) {
            sql
                .execute(
                    "ALTER TABLE upload_job ADD CONSTRAINT chk_test_complete CHECK ("
                        + "status = 'PREPARED' OR file_name <> 'completion-rollback.png')"
                );
        }
        var retry = new RecoverUploadJobService(
            get,
            key -> Optional.of(fullEvidence(rolledBack, key)),
            complete,
            Clock.systemUTC()
        );
        var rejected = retry.recoverUploadJob(rolledBack.getJobId());
        assertEquals("COMPLETION_FAILED", rejected.getStatus().name());
        assertEquals(3819, sqlCause(rejected.getFailure()).getErrorCode());
        assertEquals("PREPARED", repository.findById(rolledBack.getJobId()).orElseThrow().getStatus());
        try (var connection = isolated.getConnection(); var sql = connection.createStatement()) {
            sql.execute("ALTER TABLE upload_job DROP CHECK chk_test_complete");
        }
        var recovered = retry.recoverUploadJob(rolledBack.getJobId());
        assertEquals("COMPLETED", recovered.getStatus().name());
        assertEquals(
            recovered.getCompletedAt(),
            repository.findById(rolledBack.getJobId()).orElseThrow().getUpdatedAt()
        );

        UploadJob lostReply = recoveryCandidate("completion-unknown.png", checksum);
        repository.create(lostReply);
        probe.loseCompletionCommitReply.set(true);
        Instant storedAt;
        try {
            storedAt = complete.completeUploadJob(lostReply).orElseThrow();
            assertFalse(probe.loseCompletionCommitReply.get(), "실제 UPDATE의 JDBC 커밋 응답을 유실시킵니다");
        } finally {
            probe.loseCompletionCommitReply.set(false);
        }
        var withoutObservation = new RecoverUploadJobService(get, key -> {
            throw new AssertionError("완료가 커밋된 작업은 이미 기록된 시각을 반환합니다");
        }, complete, Clock.systemUTC());
        var alreadyCompleted = withoutObservation.recoverUploadJob(lostReply.getJobId());
        assertEquals("COMPLETED", alreadyCompleted.getStatus().name());
        assertEquals(storedAt, alreadyCompleted.getCompletedAt());
        assertEquals(storedAt, repository.findById(lostReply.getJobId()).orElseThrow().getUpdatedAt());
        assertEquals(0, storedAt.getNano() % 1000);

        UploadJob racing = recoveryCandidate("completion-race.png", checksum);
        repository.create(racing);
        var updateBeforeCommit = new CountDownLatch(1);
        var allowCommit = new CountDownLatch(1);
        var observed = new CountDownLatch(1);
        probe.beforeCompletionCommit = () -> {
            updateBeforeCommit.countDown();
            await(allowCommit);
        };
        var recovering = new RecoverUploadJobService(get, key -> {
            observed.countDown();
            return Optional.of(fullEvidence(racing, key));
        }, complete, Clock.systemUTC());
        var executor = Executors.newFixedThreadPool(2);
        try {
            var normal = executor.submit(() -> complete.completeUploadJob(racing).orElseThrow());
            await(updateBeforeCommit);
            assertFalse(normal.isDone());
            assertEquals("PREPARED", repository.findById(racing.getJobId()).orElseThrow().getStatus());
            var recovery = executor.submit(() -> recovering.recoverUploadJob(racing.getJobId()));
            await(observed);
            assertFalse(recovery.isDone());
            allowCommit.countDown();
            Instant winner = normal.get(15, TimeUnit.SECONDS);
            var secondResult = recovery.get(15, TimeUnit.SECONDS);
            assertEquals("COMPLETED", secondResult.getStatus().name());
            assertEquals(winner, secondResult.getCompletedAt());
            assertEquals(winner, repository.findById(racing.getJobId()).orElseThrow().getUpdatedAt());
            assertFalse(
                repository
                    .findPreparedBefore(winner, 100, null)
                    .stream()
                    .anyMatch(job -> racing.getJobId().equals(job.getJobId()))
            );
        } finally {
            allowCommit.countDown();
            probe.beforeCompletionCommit = null;
            executor.shutdownNow();
        }
    }

    private static UploadJob recoveryCandidate(String name, String checksum) {
        Instant preparedAt = Instant.parse("2026-12-01T08:00:00.123456Z");
        return new UploadJob(
            UUID.randomUUID(),
            name,
            UUID.randomUUID(),
            MediaUsage.PET_PROFILE,
            preparedAt,
            preparedAt,
            name,
            "image/png",
            (long) PNG.length,
            checksum
        );
    }

    private static ObservedObject fullEvidence(UploadJob job, String key) {
        assertEquals(job.getObjectKey(), key);
        return ObservedObject.of(key, PNG.length, "image/png", job.getChecksumSha256(), "FULL_OBJECT");
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(15, TimeUnit.SECONDS), "실제 MySQL 커밋 동기화가 완료되지 않았습니다");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private static void verifyDeferredFlush(
        ConfigurableApplicationContext context,
        UploadJob duplicate,
        UploadJobMySqlWriteProbe probe
    ) {
        var transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        var jpa = context.getBean(UploadJobJpaRepository.class);
        var mapper = context.getBean(UploadJobPersistenceMapper.class);
        probe.events.clear();
        probe.observe = true;
        try {
            var failure = assertThrows(RuntimeException.class, () -> transaction.executeWithoutResult(status -> {
                jpa.save(mapper.toEntity(duplicate));
                probe.events.add("save and callback returned");
            }));
            assertEquals(1062, sqlCause(failure).getErrorCode());
            assertEquals(
                List.of("save and callback returned", "INSERT during commit flush", "INSERT failed 1062"),
                probe.events
            );
        } finally {
            probe.observe = false;
        }
    }

    private static void assertConflict(
        org.junit.jupiter.api.function.Executable action,
        String code,
        String constraint,
        UploadJobMySqlWriteProbe probe
    ) {
        probe.events.clear();
        probe.observe = true;
        try {
            var failure = assertThrows(RuntimeException.class, action);
            var sql = sqlCause(failure);
            assertEquals(1062, sql.getErrorCode());
            assertTrue(sql.getMessage().contains(constraint));
            assertEquals(List.of("INSERT before JDBC commit", "INSERT failed 1062"), probe.events);
            assertCode(code, failure);
        } finally {
            probe.observe = false;
        }
    }

    private static void verifyRace(
        JpaUploadJobAccess access,
        UploadJob first,
        UploadJob second,
        String code,
        UploadJobMySqlWriteProbe probe
    ) throws Exception {
        probe.insertBarrier = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> createAndCapture(access, first));
            var b = pool.submit(() -> createAndCapture(access, second));
            var aFailure = a.get(15, TimeUnit.SECONDS);
            var bFailure = b.get(15, TimeUnit.SECONDS);
            assertTrue((aFailure == null) ^ (bFailure == null), "one winner");
            var failure = aFailure == null ? bFailure : aFailure;
            var winner = aFailure == null ? first : second;
            var loser = aFailure == null ? second : first;
            assertCode(code, failure);
            assertEquals(1062, sqlCause(failure).getErrorCode());
            assertEquals(winner, access.findById(winner.getJobId()).orElseThrow());
            if (!winner.getJobId().equals(loser.getJobId())) {
                assertTrue(access.findById(loser.getJobId()).isEmpty());
            }
        } finally {
            pool.shutdownNow();
            probe.insertBarrier = null;
        }
    }

    private static RuntimeException createAndCapture(JpaUploadJobAccess access, UploadJob job) {
        try {
            access.create(job);
            return null;
        } catch (RuntimeException failure) {
            return failure;
        }
    }

    private static void assertCode(String expected, RuntimeException failure) {
        assertEquals(ErrorCode.valueOf(expected), assertInstanceOf(BusinessException.class, failure).getErrorCode());
    }

    private static SQLException sqlCause(Throwable exception) {
        Throwable cause = exception;
        while (cause != null && !(cause instanceof SQLException)) {
            cause = cause.getCause();
        }
        return assertInstanceOf(SQLException.class, cause);
    }

    private static class JpaUploadJobAccess {
        private final CreateUploadJobUseCase create;
        private final GetUploadJobPort get;

        JpaUploadJobAccess(ConfigurableApplicationContext context) {
            create = context.getBean(CreateUploadJobUseCase.class);
            get = context.getBean(GetUploadJobPort.class);
        }

        void create(UploadJob job) {
            create
                .createUploadJob(
                    CreateUploadJobRequestDto
                        .of(
                            job.getJobId(),
                            job.getObjectKey(),
                            job.getUploaderId(),
                            job.getUsage(),
                            job.getCreatedAt(),
                            job.getUpdatedAt(),
                            job.getFileName(),
                            job.getContentType(),
                            job.getFileSizeBytes(),
                            job.getChecksumSha256()
                        )
                );
        }

        java.util.Optional<UploadJob> findById(UUID id) {
            return get.getUploadJob(id);
        }

        List<UploadJob> findPreparedBefore(Instant cutoff, int limit, UploadJobCursor cursor) {
            return get.getPreparedUploadJobs(GetPreparedUploadJobsRequestDto.of(cutoff, limit, cursor));
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " is required for isolated MySQL test");
        }
        return value;
    }

    static String withDatabase(String url, String database) {
        var matcher = java.util.regex.Pattern.compile("^(jdbc:mysql://[^/?]+)(?:/[^?]*)?(\\?.*)?$").matcher(url);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Expected a MySQL JDBC URL");
        }
        String query = matcher.group(2) == null ? "" : matcher.group(2);
        return matcher.group(1) + "/" + database + query;
    }

    static final class TestDataSource implements DataSource {
        private final String url;
        private final String user;
        private final String password;
        private final String catalog;

        TestDataSource(String url, String user, String password, String catalog) {
            this.url = url;
            this.user = user;
            this.password = password;
            this.catalog = catalog;
        }

        public Connection getConnection() throws SQLException {
            return getConnection(user, password);
        }

        public Connection getConnection(String u, String p) throws SQLException {
            Connection connection = DriverManager.getConnection(url, u, p);
            try {
                if (catalog != null) {
                    connection.setCatalog(catalog);
                }
                return connection;
            } catch (SQLException | RuntimeException error) {
                try {
                    connection.close();
                } catch (SQLException closeError) {
                    error.addSuppressed(closeError);
                }
                throw error;
            }
        }

        public PrintWriter getLogWriter() {
            return null;
        }

        public void setLogWriter(PrintWriter out) {
        }

        public void setLoginTimeout(int seconds) {
        }

        public int getLoginTimeout() {
            return 0;
        }

        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("unsupported");
        }

        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
