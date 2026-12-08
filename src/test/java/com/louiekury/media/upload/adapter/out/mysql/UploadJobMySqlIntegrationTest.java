package com.louiekury.media.upload.adapter.out.mysql;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptStatementFailedException;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private record PendingUpload(UUID id, LocalDateTime createdAt, LocalDateTime lastRecheckedAt, String reason) {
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
