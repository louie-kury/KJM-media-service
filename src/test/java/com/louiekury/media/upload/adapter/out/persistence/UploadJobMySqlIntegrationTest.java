package com.louiekury.media.upload.adapter.out.persistence;

import com.louiekury.media.upload.application.model.GetPreparedUploadJobsQuery;
import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadService;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadCommand;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobCommand;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.MediaApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.shared.MediaUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import jakarta.persistence.EntityManagerFactory;
import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

/** Run explicitly against an isolated, empty test database; never against application data. */
class UploadJobMySqlIntegrationTest {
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
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) { s.execute(sql); }
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) {
                assertThrows(SQLException.class, () -> s.execute(sql), "duplicate migration must fail");
            }
            UUID legacyId = UUID.randomUUID();
            try (Connection c = isolated.getConnection();
                 PreparedStatement insert = c.prepareStatement("""
                         INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status, created_at, updated_at)
                         VALUES (UUID_TO_BIN(?), 'legacy-key', UUID_TO_BIN(UUID()), 'PET_PROFILE', 'PREPARED',
                                 '2021-01-01 00:00:00.234567', '2021-01-01 00:00:00.345678')
                         """);
                 var migration = getClass().getResourceAsStream("/db/migration/V2__add_upload_job_metadata.sql");
                 Statement statement = c.createStatement()) {
                insert.setString(1, legacyId.toString());
                assertEquals(1, insert.executeUpdate());
                assertNotNull(migration);
                statement.execute(new String(migration.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                SQLException error = assertThrows(SQLException.class, () -> statement.executeUpdate(
                        "UPDATE upload_job SET file_name = 'partial.png' WHERE object_key = 'legacy-key'"));
                assertEquals(3819, error.getErrorCode(), "partial metadata must violate the CHECK constraint");
            }
            try (var migration = getClass().getResourceAsStream("/db/migration/V3__index_upload_job_candidates.sql");
                 Connection connection = isolated.getConnection(); Statement statement = connection.createStatement()) {
                assertNotNull(migration);
                statement.execute(new String(migration.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            String databaseUrl = withDatabase(url, schema);
            try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MediaApplication.class)
                    .initializers(UploadJobReadTransactionProbe::installMapper)
                    .web(WebApplicationType.NONE)
                    .run("--spring.datasource.url=" + databaseUrl, "--spring.datasource.username=" + user,
                            "--spring.datasource.password=" + password, "--spring.jpa.hibernate.ddl-auto=none",
                            "--spring.jpa.properties.hibernate.session_factory.statement_inspector="
                                    + UploadJobReadTransactionProbe.class.getName(),
                            "--media.s3.bucket=test-bucket", "--media.s3.region=us-east-1")) {
            var adapterDefinition = (AbstractBeanDefinition) context.getBeanFactory()
                    .getBeanDefinition("uploadJobPersistenceAdapter");
            assertNull(adapterDefinition.getInstanceSupplier(), "use the production adapter factory method");
            var repository = new JpaUploadJobAccess(context);
            var factory = context.getBean(EntityManagerFactory.class);
            verifyCandidatePagination(repository, factory);
            UploadJob legacy = UploadJobReadTransactionProbe.observe(factory, 1,
                    () -> repository.findById(legacyId).orElseThrow());
            assertEquals("legacy-key", legacy.getObjectKey());
            assertEquals(Instant.parse("2021-01-01T00:00:00.234567Z"), legacy.getCreatedAt());
            assertEquals(Instant.parse("2021-01-01T00:00:00.345678Z"), legacy.getUpdatedAt());
            assertNull(legacy.getFileName());
            assertNull(legacy.getContentType());
            assertNull(legacy.getFileSizeBytes());
            assertEquals(List.of(legacy), repository.findPreparedBefore(legacy.getUpdatedAt(), 1,
                    UploadJobCursor.of(Instant.parse("2021-01-01T00:00:00Z"), legacyId)));
            verifyPreparedUpload(context, isolated);
            var time = Instant.parse("2026-11-29T12:00:00.123456Z");
            var job = new UploadJob(UUID.randomUUID(), "파일/" + UUID.randomUUID(), UUID.randomUUID(), MediaUsage.PET_PROFILE, time, time);
            assertTrue(repository.findById(job.getJobId()).isEmpty());
            repository.create(job);
            assertEquals(job, repository.findById(job.getJobId()).orElseThrow());
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) {
                c.setAutoCommit(false);
                s.executeUpdate("""
                        INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status, created_at, updated_at)
                        SELECT UUID_TO_BIN(UUID()), _binary'rollback-probe', uploader_uuid, media_usage, status, created_at, updated_at
                        FROM upload_job LIMIT 1
                        """);
                c.rollback();
            }
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement();
                 ResultSet result = s.executeQuery("SELECT COUNT(*) FROM upload_job WHERE object_key = _binary'rollback-probe'")) {
                assertTrue(result.next());
                assertEquals(0, result.getInt(1));
            }
            var duplicateId = new UploadJob(job.getJobId(), "different-" + UUID.randomUUID(), job.getUploaderId(), job.getUsage(), time, time);
            assertDuplicate(() -> repository.create(duplicateId));
            var duplicateKey = new UploadJob(UUID.randomUUID(), job.getObjectKey(), job.getUploaderId(), job.getUsage(), time, time);
            assertDuplicate(() -> repository.create(duplicateKey));
            var first = new UploadJob(UUID.randomUUID(), "race", job.getUploaderId(), job.getUsage(), time, time);
            var second = new UploadJob(UUID.randomUUID(), "race", job.getUploaderId(), job.getUsage(), time, time);
            var start = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            try {
                Callable<SQLException> a = () -> { start.await(); try { repository.create(first); return null; } catch (RuntimeException e) { return sqlCause(e); } };
                Callable<SQLException> b = () -> { start.await(); try { repository.create(second); return null; } catch (RuntimeException e) { return sqlCause(e); } };
                var f1 = pool.submit(a); var f2 = pool.submit(b); start.countDown();
                SQLException result1 = f1.get(15, TimeUnit.SECONDS), result2 = f2.get(15, TimeUnit.SECONDS);
                assertTrue((result1 == null) ^ (result2 == null), "exactly one writer must succeed");
                assertEquals(1062, (result1 == null ? result2 : result1).getErrorCode());
                assertEquals(result1 == null, repository.findById(first.getJobId()).isPresent());
                assertEquals(result2 == null, repository.findById(second.getJobId()).isPresent());
                try (Connection c = isolated.getConnection(); PreparedStatement s = c.prepareStatement("SELECT COUNT(*) FROM upload_job WHERE object_key = ?")) {
                    s.setBytes(1, "race".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    try (ResultSet rows = s.executeQuery()) { assertTrue(rows.next()); assertEquals(1, rows.getInt(1)); }
                }
            } finally { pool.shutdownNow(); }
            verifyCorruptKey(isolated, repository);
            }
        } finally {
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) { s.execute("DROP DATABASE `" + schema + "`"); }
        }
    }

    private static void verifyCandidatePagination(JpaUploadJobAccess repository, EntityManagerFactory factory) {
        Instant cutoff = Instant.parse("2020-01-01T00:00:00.123456Z");
        UUID uploader = UUID.randomUUID();
        var first = new UploadJob(UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "미디어/東京/🐾", uploader, MediaUsage.PET_PROFILE, cutoff, cutoff);
        var second = new UploadJob(UUID.fromString("80000000-0000-0000-0000-000000000000"), "page-two", uploader, MediaUsage.PET_PROFILE, cutoff, cutoff);
        Instant nextTime = cutoff.plusNanos(1000);
        var next = new UploadJob(UUID.fromString("00000000-0000-0000-0000-000000000000"), "page-next", uploader, MediaUsage.PET_PROFILE, nextTime, nextTime);
        var later = new UploadJob(UUID.randomUUID(), "page-later", uploader, MediaUsage.PET_PROFILE, cutoff.plusSeconds(1), cutoff.plusSeconds(1));
        repository.create(second);
        repository.create(first);
        repository.create(next);
        repository.create(later);
        assertEquals(first, repository.findById(first.getJobId()).orElseThrow());
        assertEquals(List.of(first), repository.findPreparedBefore(cutoff, 1, null));
        assertEquals(List.of(second), UploadJobReadTransactionProbe.observe(factory, 1,
                () -> repository.findPreparedBefore(cutoff, 1, UploadJobCursor.of(cutoff, first.getJobId()))));
        assertEquals(List.of(), repository.findPreparedBefore(cutoff, 100, UploadJobCursor.of(cutoff, second.getJobId())));
        assertEquals(List.of(first, second), UploadJobReadTransactionProbe.observe(factory, 2,
                () -> repository.findPreparedBefore(cutoff, 100, null)));
        assertEquals(List.of(next), repository.findPreparedBefore(nextTime.plusNanos(999), 1,
                UploadJobCursor.of(cutoff, second.getJobId())));
        assertEquals(List.of(first, second), repository.findPreparedBefore(nextTime.minusNanos(1), 100, null));
        assertEquals(List.of(), repository.findPreparedBefore(cutoff.minusNanos(1000), 100, null));
        assertNull(repository.findPreparedBefore(cutoff, 100, null).get(0).getFileName());
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(null, 1, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 0, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 101, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 1, UploadJobCursor.of(null, first.getJobId())));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 1, UploadJobCursor.of(cutoff, null)));
    }

    private static void verifyCorruptKey(DataSource isolated, JpaUploadJobAccess repository) throws SQLException {
        UUID corrupt = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff");
        try (Connection connection = isolated.getConnection();
                PreparedStatement insert = connection.prepareStatement("""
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

    private static void verifyPreparedUpload(ConfigurableApplicationContext context, DataSource isolated) {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 1, 2};
        UUID uploader = UUID.randomUUID();
        var requests = new AtomicInteger();
        var putKey = new AtomicReference<String>();
        var getJobs = context.getBean(GetUploadJobPort.class);
        var temporary = new LocalTemporaryMediaFileAdapter();
        var service = new CreatePreparedUploadService(new CreateMediaStorageService(
                new CreateMediaValidationService(new MediaContentSignatureAdapter()),
                (key, path, type, size) -> {
                    requests.incrementAndGet();
                    assertPreparedRowCommitted(isolated, key);
                    putKey.set(key);
                    assertEquals("image/png", type.getMimeType());
                    assertEquals(png.length, size);
                    try { assertArrayEquals(png, Files.readAllBytes(path)); }
                    catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
                }, temporary, temporary, temporary),
                context.getBean(CreateUploadJobUseCase.class), "", java.time.Clock.systemUTC());
        var outerTransaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        var command = CreatePreparedUploadCommand.of(uploader, MediaUsage.PET_PROFILE,
                "사진.png", "image/png", new ByteArrayInputStream(png));
        var result = outerTransaction.execute(status -> service.createPreparedUpload(command));
        assertNotNull(result);
        var job = getJobs.getUploadJob(result.getJobId()).orElseThrow();
        assertEquals(1, requests.get());
        assertEquals(putKey.get(), job.getObjectKey());
        assertEquals(uploader, job.getUploaderId());
        assertEquals(MediaUsage.PET_PROFILE, job.getUsage());
        assertEquals("PREPARED", job.getStatus());
        assertEquals("사진.png", job.getFileName());
        assertEquals("image/png", job.getContentType());
        assertEquals((long) png.length, job.getFileSizeBytes());
        assertEquals(result.getStorageResult().getKey(), job.getObjectKey());
    }

    private static void assertPreparedRowCommitted(DataSource isolated, String key) {
        try (Connection connection = isolated.getConnection()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            try (PreparedStatement query = connection.prepareStatement(
                    "SELECT COUNT(*) FROM upload_job WHERE object_key = ? AND status = 'PREPARED'")) {
                query.setBytes(1, key.getBytes(StandardCharsets.UTF_8));
                try (ResultSet rows = query.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(1, rows.getInt(1), "PUT 직전 별도 연결에서 커밋된 준비 기록이 보여야 합니다");
                }
            }
        } catch (SQLException error) {
            throw new AssertionError("PUT 직전 준비 기록 조회 실패", error);
        }
    }

    private static void assertDuplicate(org.junit.jupiter.api.function.Executable action) {
        var exception = assertThrows(RuntimeException.class, action);
        assertEquals(1062, sqlCause(exception).getErrorCode());
    }
    private static SQLException sqlCause(Throwable exception) {
        Throwable cause = exception;
        while (cause != null && !(cause instanceof SQLException)) cause = cause.getCause();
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
            create.createUploadJob(CreateUploadJobCommand.of(job.getJobId(), job.getObjectKey(), job.getUploaderId(),
                    job.getUsage(), job.getCreatedAt(), job.getUpdatedAt(), job.getFileName(), job.getContentType(), job.getFileSizeBytes()));
        }
        java.util.Optional<UploadJob> findById(UUID id) { return get.getUploadJob(id); }
        List<UploadJob> findPreparedBefore(Instant cutoff, int limit, UploadJobCursor cursor) {
            return get.getPreparedUploadJobs(GetPreparedUploadJobsQuery.of(cutoff, limit, cursor));
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required for isolated MySQL test");
        return value;
    }
    static String withDatabase(String url, String database) {
        var matcher = java.util.regex.Pattern.compile("^(jdbc:mysql://[^/?]+)(?:/[^?]*)?(\\?.*)?$").matcher(url);
        if (!matcher.matches()) throw new IllegalArgumentException("Expected a MySQL JDBC URL");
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

        public Connection getConnection() throws SQLException { return getConnection(user, password); }
        public Connection getConnection(String u, String p) throws SQLException {
            Connection connection = DriverManager.getConnection(url, u, p);
            try {
                if (catalog != null) connection.setCatalog(catalog);
                return connection;
            } catch (SQLException | RuntimeException error) {
                try { connection.close(); } catch (SQLException closeError) { error.addSuppressed(closeError); }
                throw error;
            }
        }
        public PrintWriter getLogWriter() { return null; }
        public void setLogWriter(PrintWriter out) { }
        public void setLoginTimeout(int seconds) { }
        public int getLoginTimeout() { return 0; }
        public Logger getParentLogger() { return Logger.getGlobal(); }
        public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("unsupported"); }
        public boolean isWrapperFor(Class<?> iface) { return false; }
    }
}
