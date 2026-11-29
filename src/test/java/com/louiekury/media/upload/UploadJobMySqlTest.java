package com.louiekury.media.upload;

import com.louiekury.media.upload.adapter.out.JdbcUploadJobRepository;
import com.louiekury.media.upload.adapter.out.UploadJobPersistenceException;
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
