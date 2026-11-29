package com.louiekury.media.upload;

import com.louiekury.media.upload.adapter.out.JdbcUploadJobRepository;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.domain.MediaUsage;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.logging.Logger;
import static org.junit.jupiter.api.Assertions.*;

/** Run explicitly against an isolated, empty test database; never against application data. */
class UploadJobMySqlTest {
    @Test void migrationPersistenceUniquenessAndConcurrency() throws Exception {
        String url = required("MEDIA_TEST_JDBC_URL");
        String user = required("MEDIA_TEST_DB_USER");
        String password = required("MEDIA_TEST_DB_PASSWORD");
        var ds = new TestDataSource(url, user, password);
        String schema = "media_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE `" + schema + "`");
        }
        try {
            String schemaUrl = url.replaceFirst("(/[^/?]*)(\\?.*)?$", "/" + schema + "$2");
            var isolated = new TestDataSource(schemaUrl, user, password);
            String sql;
            try (var in = getClass().getResourceAsStream("/db/migration/V1__create_upload_job.sql")) {
                assertNotNull(in);
                sql = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) { s.execute(sql); }
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) {
                assertThrows(SQLException.class, () -> s.execute(sql), "duplicate migration must fail");
            }
            var repository = new JdbcUploadJobRepository(isolated);
            var time = Instant.parse("2026-11-29T12:00:00.123456Z");
            var job = new UploadJob(UUID.randomUUID(), "파일/" + UUID.randomUUID(), UUID.randomUUID(), MediaUsage.PET_PROFILE, time, time);
            assertTrue(repository.findById(job.jobId()).isEmpty());
            repository.create(job);
            assertEquals(job, new JdbcUploadJobRepository(isolated).findById(job.jobId()).orElseThrow());
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement()) {
                c.setAutoCommit(false);
                s.executeUpdate("INSERT INTO upload_job SELECT UUID_TO_BIN(UUID()), _binary'rollback-probe', uploader_uuid, media_usage, status, created_at, updated_at FROM upload_job LIMIT 1");
                c.rollback();
            }
            try (Connection c = isolated.getConnection(); Statement s = c.createStatement();
                 ResultSet result = s.executeQuery("SELECT COUNT(*) FROM upload_job WHERE object_key = _binary'rollback-probe'")) {
                assertTrue(result.next());
                assertEquals(0, result.getInt(1));
            }
            assertThrows(RuntimeException.class, () -> repository.create(job));
            var duplicateKey = new UploadJob(UUID.randomUUID(), job.objectKey(), job.uploaderId(), job.usage(), time, time);
            assertThrows(RuntimeException.class, () -> repository.create(duplicateKey));
            var first = new UploadJob(UUID.randomUUID(), "race", job.uploaderId(), job.usage(), time, time);
            var second = new UploadJob(UUID.randomUUID(), "race", job.uploaderId(), job.usage(), time, time);
            var start = new CountDownLatch(1);
            var pool = Executors.newFixedThreadPool(2);
            try {
                Callable<Boolean> a = () -> { start.await(); try { repository.create(first); return true; } catch (RuntimeException e) { return false; } };
                Callable<Boolean> b = () -> { start.await(); try { repository.create(second); return true; } catch (RuntimeException e) { return false; } };
                var f1 = pool.submit(a); var f2 = pool.submit(b); start.countDown();
                assertNotEquals(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
            } finally { pool.shutdownNow(); }
        } finally {
            try (Connection c = ds.getConnection(); Statement s = c.createStatement()) { s.execute("DROP DATABASE `" + schema + "`"); }
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException(name + " is required for isolated MySQL test");
        return value;
    }
    private record TestDataSource(String url, String user, String password) implements DataSource {
        public Connection getConnection() throws SQLException { return DriverManager.getConnection(url, user, password); }
        public Connection getConnection(String u, String p) throws SQLException { return DriverManager.getConnection(url, u, p); }
        public PrintWriter getLogWriter() { return null; }
        public void setLogWriter(PrintWriter out) { }
        public void setLoginTimeout(int seconds) { }
        public int getLoginTimeout() { return 0; }
        public Logger getParentLogger() { return Logger.getGlobal(); }
        public <T> T unwrap(Class<T> iface) throws SQLException { throw new SQLException("unsupported"); }
        public boolean isWrapperFor(Class<?> iface) { return false; }
    }
}
