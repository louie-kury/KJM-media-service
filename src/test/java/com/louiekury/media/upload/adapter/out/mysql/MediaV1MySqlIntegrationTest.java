package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.MediaApplication;
import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.upload.application.port.in.command.DirectUploadUseCase;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.init.ScriptStatementFailedException;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaV1MySqlIntegrationTest {
    private static final Path SCRIPTS = Path.of("deploy/sql/media-v1");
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
    @DisplayName("동시 완료 이후 응답을 잃어도 같은 업로더는 기존 미디어를 읽고 다른 업로더는 거절된다")
    void completesOnlyOnceAndReplaysExistingIdForOwner() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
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

                storage.objects.put("direct-upload-candidates/" + uploadId, PNG);
                var entered = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                storage.beforeWrite = key -> {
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
                    storage.beforeWrite = key -> {
                        throw new AssertionError("이미 완료한 파일을 다시 쓰려고 했습니다");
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
    @DisplayName("미디어 등록이 실패하면 같은 트랜잭션의 세션 완료 갱신도 롤백한다")
    void rollsBackPublicationWhenCompletionCannotCommit() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            execute(db, """
                CREATE TRIGGER reject_publication BEFORE INSERT ON media
                FOR EACH ROW
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'isolated test failure'
                """);
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var direct = app.getBean(DirectUploadUseCase.class);
                var started = direct.start(request(OWNER, "rollback", "upload.png"));
                storage.objects.put("direct-upload-candidates/" + started.getUploadId(), PNG);

                assertThrows(DataAccessException.class, () -> direct.complete(OWNER, started.getUploadId()));

                assertEquals(0L, count(db, "SELECT COUNT(*) FROM media WHERE direct_upload_uuid IS NOT NULL"));
                assertEquals(
                    0L,
                    count(db, "SELECT COUNT(*) FROM direct_upload_session WHERE completed_at IS NOT NULL")
                );
            }
        });
    }

    @Test
    @DisplayName("네 테이블로 multipart의 멱등성과 기존 파일의 첨부·포기를 제공한다")
    void keepsMultipartAndLegacyAccessOnFourTables() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var uploads = app.getBean(UploadMediaUseCase.class);
                var media = app.getBean(MediaAccessStorePort.class);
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
                media.attachPost(OLD_MEDIA, OWNER, OLD_POST);
                assertEquals(
                    ErrorCode.MEDIA_IN_USE,
                    assertThrows(BusinessException.class, () -> media.attachPost(OLD_MEDIA, OWNER, UUID.randomUUID()))
                        .getErrorCode()
                );
                assertEquals(
                    ErrorCode.MEDIA_IN_USE,
                    assertThrows(BusinessException.class, () -> media.abandon(OLD_MEDIA, OWNER)).getErrorCode()
                );
                media.abandon(result.getMediaId(), OWNER);
                assertTrue(media.find(result.getMediaId()).isEmpty());
                assertEquals(1L, count(db, "SELECT COUNT(*) FROM media WHERE idempotency_key='multipart-idempotent'"));
                assertEquals(List.of("direct_upload_session", "media", "media_attachment", "outbox"), tables(db));
            }
        });
    }

    @Test
    @DisplayName("같은 파일의 동시 첨부와 포기는 하나의 유효한 상태로 결정된다")
    void keepsConcurrentAttachmentAndAbandonConsistent() throws Exception {
        withTeamSchema(db -> {
            run(db, "02-apply.sql");
            try (var storage = new MemoryStorage(); var app = openApplication(db.getCatalog(), storage)) {
                var uploads = app.getBean(UploadMediaUseCase.class);
                var media = app.getBean(MediaAccessStorePort.class);
                var pool = Executors.newFixedThreadPool(2);
                try {
                    for (boolean samePost : List.of(true, false)) {
                        UUID id = uploads.uploadMedia(multipart(PNG, "parallel-attach-" + samePost)).getMediaId();
                        UUID otherPost = samePost ? OLD_POST : UUID.randomUUID();
                        var start = new CyclicBarrier(2);
                        Runnable attachFirst = () -> media.attachPost(id, OWNER, OLD_POST);
                        Runnable attachSecond = () -> media.attachPost(id, OWNER, otherPost);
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
                    Runnable attachPost = () -> media.attachPost(id, OWNER, OLD_POST);
                    var attach = pool.submit(() -> mutateAfterBarrier(start, attachPost));
                    var abandon = pool.submit(() -> mutateAfterBarrier(start, () -> media.abandon(id, OWNER)));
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

    private static ErrorCode mutateAfterBarrier(CyclicBarrier start, Runnable mutation) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        try {
            mutation.run();
            return null;
        } catch (BusinessException error) {
            return error.getErrorCode();
        }
    }

    private static UploadMediaRequestDto multipart(byte[] contents, String key) {
        return UploadMediaRequestDto
            .of(OWNER, MediaUsage.POST_ATTACHMENT, "upload.png", "image/png", new ByteArrayInputStream(contents), key);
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

    private static ConfigurableApplicationContext openApplication(String schema, MemoryStorage storage) {
        return new SpringApplicationBuilder(MediaApplication.class).web(WebApplicationType.NONE).initializers(app -> {
            var context = (GenericApplicationContext) app;
            context.addBeanFactoryPostProcessor(beans -> beans.registerSingleton("s3MediaObjectStorage", storage));
            context
                .registerBean(
                    PresignDirectUploadPort.class,
                    () -> (key, size, lifetime) -> "https://fixture.invalid/" + key
                );
        })
            .run(
                "--spring.datasource.url=" + UploadJobMySqlIntegrationTest.withDatabase(testUrl(), schema),
                "--spring.datasource.username=" + required("MEDIA_TEST_DB_USER"),
                "--spring.datasource.password=" + required("MEDIA_TEST_DB_PASSWORD"),
                "--spring.jpa.hibernate.ddl-auto=none",
                "--media.s3.bucket=test-bucket",
                "--media.s3.region=us-east-1",
                "--media.s3.prefix=",
                "--media.direct-upload.enabled=true",
                "--eureka.client.enabled=false"
            );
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
        private Consumer<String> beforeWrite = key -> {
        };

        MemoryStorage() {
            super(S3Client.builder().region(Region.US_EAST_1), "fixture");
        }

        @Override
        public InputStream getMediaObject(String key) {
            byte[] found = objects.get(key);
            if (found == null) {
                throw new StorageException(StorageFailure.OBJECT_NOT_FOUND, key);
            }
            return new ByteArrayInputStream(found);
        }

        @Override
        public void createMediaObject(String key, Path file, MediaType mediaType, long size, String checksum) {
            beforeWrite.accept(key);
            try {
                byte[] contents = Files.readAllBytes(file);
                assertEquals(size, contents.length);
                if (objects.putIfAbsent(key, contents) != null) {
                    throw new StorageException(StorageFailure.KEY_CONFLICT, key);
                }
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        }
    }
}
