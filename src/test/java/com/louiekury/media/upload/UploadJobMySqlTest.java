package com.louiekury.media.upload;

import com.adobe.testing.s3mock.junit5.S3MockExtension;
import com.louiekury.media.storage.adapter.out.LocalTemporaryMediaFiles;
import com.louiekury.media.storage.adapter.out.S3MediaObjectStorage;
import com.louiekury.media.storage.application.MediaStorageService;
import com.louiekury.media.upload.application.PreparedUploadService;
import com.louiekury.media.validation.adapter.out.FileSignatureDetector;
import com.louiekury.media.validation.application.service.MediaValidationService;
import com.louiekury.media.upload.adapter.out.JdbcUploadJobRepository;
import com.louiekury.media.upload.adapter.out.UploadJobPersistenceException;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.upload.application.port.out.UploadJobCursor;
import com.louiekury.media.validation.domain.MediaUsage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.net.URI;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.*;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

/** Run explicitly against an isolated, empty test database; never against application data. */
class UploadJobMySqlTest {
    @RegisterExtension
    static final S3MockExtension S3 = S3MockExtension.builder().silent().withSecureConnection(false).build();

    @Test void migrationPersistenceUniquenessAndConcurrency() throws Exception {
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
                         VALUES (UUID_TO_BIN(?), 'legacy-key', UUID_TO_BIN(UUID()), 'PET_PROFILE', 'PREPARED', NOW(6), NOW(6))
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
            var repository = new JdbcUploadJobRepository(isolated);
            try (var migration = getClass().getResourceAsStream("/db/migration/V3__index_upload_job_candidates.sql");
                 Connection connection = isolated.getConnection(); Statement statement = connection.createStatement()) {
                assertNotNull(migration);
                statement.execute(new String(migration.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            verifyCandidatePagination(repository);
            UploadJob legacy = repository.findById(legacyId).orElseThrow();
            assertEquals("legacy-key", legacy.objectKey());
            assertNull(legacy.fileName());
            assertNull(legacy.contentType());
            assertNull(legacy.fileSize());
            verifyPreparedUpload(isolated);
            var time = Instant.parse("2026-11-29T12:00:00.123456Z");
            var job = new UploadJob(UUID.randomUUID(), "파일/" + UUID.randomUUID(), UUID.randomUUID(), MediaUsage.PET_PROFILE, time, time);
            assertTrue(repository.findById(job.jobId()).isEmpty());
            repository.create(job);
            assertEquals(job, new JdbcUploadJobRepository(isolated).findById(job.jobId()).orElseThrow());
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
            var duplicateId = new UploadJob(job.jobId(), "different-" + UUID.randomUUID(), job.uploaderId(), job.usage(), time, time);
            assertDuplicate(() -> repository.create(duplicateId));
            var duplicateKey = new UploadJob(UUID.randomUUID(), job.objectKey(), job.uploaderId(), job.usage(), time, time);
            assertDuplicate(() -> repository.create(duplicateKey));
            var first = new UploadJob(UUID.randomUUID(), "race", job.uploaderId(), job.usage(), time, time);
            var second = new UploadJob(UUID.randomUUID(), "race", job.uploaderId(), job.usage(), time, time);
            var start = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            try {
                Callable<SQLException> a = () -> { start.await(); try { repository.create(first); return null; } catch (UploadJobPersistenceException e) { return sqlCause(e); } };
                Callable<SQLException> b = () -> { start.await(); try { repository.create(second); return null; } catch (UploadJobPersistenceException e) { return sqlCause(e); } };
                var f1 = pool.submit(a); var f2 = pool.submit(b); start.countDown();
                SQLException result1 = f1.get(15, TimeUnit.SECONDS), result2 = f2.get(15, TimeUnit.SECONDS);
                assertTrue((result1 == null) ^ (result2 == null), "exactly one writer must succeed");
                assertEquals(1062, (result1 == null ? result2 : result1).getErrorCode());
                assertEquals(result1 == null, repository.findById(first.jobId()).isPresent());
                assertEquals(result2 == null, repository.findById(second.jobId()).isPresent());
                try (Connection c = isolated.getConnection(); PreparedStatement s = c.prepareStatement("SELECT COUNT(*) FROM upload_job WHERE object_key = ?")) {
                    s.setBytes(1, "race".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    try (ResultSet rows = s.executeQuery()) { assertTrue(rows.next()); assertEquals(1, rows.getInt(1)); }
                }
            } finally { pool.shutdownNow(); }
        } finally {
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) { s.execute("DROP DATABASE `" + schema + "`"); }
        }
    }

    private static void verifyCandidatePagination(JdbcUploadJobRepository repository) {
        Instant cutoff = Instant.parse("2020-01-01T00:00:00.123456Z");
        UUID uploader = UUID.randomUUID();
        var first = new UploadJob(UUID.fromString("00000000-0000-0000-0000-000000000001"), "page-one", uploader, MediaUsage.PET_PROFILE, cutoff, cutoff);
        var second = new UploadJob(UUID.fromString("80000000-0000-0000-0000-000000000000"), "page-two", uploader, MediaUsage.PET_PROFILE, cutoff, cutoff);
        Instant nextTime = cutoff.plusNanos(1000);
        var next = new UploadJob(UUID.fromString("00000000-0000-0000-0000-000000000000"), "page-next", uploader, MediaUsage.PET_PROFILE, nextTime, nextTime);
        var later = new UploadJob(UUID.randomUUID(), "page-later", uploader, MediaUsage.PET_PROFILE, cutoff.plusSeconds(1), cutoff.plusSeconds(1));
        repository.create(second);
        repository.create(first);
        repository.create(next);
        repository.create(later);
        assertEquals(List.of(first), repository.findPreparedBefore(cutoff, 1, null));
        assertEquals(List.of(second), repository.findPreparedBefore(cutoff, 1, new UploadJobCursor(cutoff, first.jobId())));
        assertEquals(List.of(), repository.findPreparedBefore(cutoff, 100, new UploadJobCursor(cutoff, second.jobId())));
        assertEquals(List.of(first, second), repository.findPreparedBefore(cutoff, 100, null));
        assertEquals(List.of(next), repository.findPreparedBefore(nextTime.plusNanos(999), 1,
                new UploadJobCursor(cutoff, second.jobId())));
        assertEquals(List.of(first, second), repository.findPreparedBefore(nextTime.minusNanos(1), 100, null));
        assertEquals(List.of(), repository.findPreparedBefore(cutoff.minusNanos(1000), 100, null));
        assertNull(repository.findPreparedBefore(cutoff, 100, null).get(0).fileName());
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(null, 1, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 0, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 101, null));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 1, new UploadJobCursor(null, first.jobId())));
        assertThrows(RuntimeException.class, () -> repository.findPreparedBefore(cutoff, 1, new UploadJobCursor(cutoff, null)));
    }

    private static void verifyPreparedUpload(DataSource database) {
        String bucket = "prepared-media";
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 1, 2};
        UUID uploader = UUID.randomUUID();
        try (var client = S3.createS3ClientV2();
             var storage = new S3MediaObjectStorage(S3Client.builder()
                     .endpointOverride(URI.create(S3.getServiceEndpoint())).region(Region.US_EAST_1)
                     .forcePathStyle(true).credentialsProvider(StaticCredentialsProvider.create(
                             AwsBasicCredentials.create("test", "test"))), bucket)) {
            client.createBucket(b -> b.bucket(bucket));
            var service = new PreparedUploadService(new MediaStorageService(
                    new MediaValidationService(new FileSignatureDetector()), storage, new LocalTemporaryMediaFiles()),
                    new JdbcUploadJobRepository(database));
            var result = service.upload(uploader, MediaUsage.PET_PROFILE, "사진.png", "image/png", new ByteArrayInputStream(png));
            var job = new JdbcUploadJobRepository(database).findById(result.jobId()).orElseThrow();
            assertEquals(uploader, job.uploaderId());
            assertEquals(MediaUsage.PET_PROFILE, job.usage());
            assertEquals("PREPARED", job.status());
            assertEquals("사진.png", job.fileName());
            assertEquals("image/png", job.contentType());
            assertEquals((long) png.length, job.fileSize());
            assertEquals(result.storedObject().key(), job.objectKey());
            var object = client.getObjectAsBytes(b -> b.bucket(bucket).key(job.objectKey()));
            assertArrayEquals(png, object.asByteArray());
            assertEquals(job.contentType(), object.response().contentType());
        }
    }

    private static void assertDuplicate(org.junit.jupiter.api.function.Executable action) {
        var exception = assertThrows(UploadJobPersistenceException.class, action);
        assertEquals(1062, sqlCause(exception).getErrorCode());
    }
    private static SQLException sqlCause(UploadJobPersistenceException exception) {
        return assertInstanceOf(SQLException.class, exception.getCause());
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required for isolated MySQL test");
        return value;
    }
    record TestDataSource(String url, String user, String password, String catalog) implements DataSource {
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
