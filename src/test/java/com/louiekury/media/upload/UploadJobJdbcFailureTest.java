package com.louiekury.media.upload;

import com.louiekury.media.upload.adapter.out.JdbcUploadJobRepository;
import com.louiekury.media.upload.adapter.out.UploadJobPersistenceException;
import com.louiekury.media.upload.application.port.out.UploadJobCursor;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.domain.MediaUsage;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.sql.*;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class UploadJobJdbcFailureTest {
    @Test void invalidCutoffIsRejectedBeforeConnecting() {
        var connected = new AtomicBoolean();
        DataSource ds = proxy(DataSource.class, name -> {
            if (name.equals("getConnection")) {
                connected.set(true);
                throw new SQLException("connection failed");
            }
            return null;
        });
        var repository = new JdbcUploadJobRepository(ds);
        for (Instant invalid : new Instant[]{Instant.MIN, Instant.MAX,
                Instant.parse("0999-12-31T23:59:59.999999Z"), Instant.parse("+10000-01-01T00:00:00Z")}) {
            connected.set(false);
            assertThrows(IllegalArgumentException.class, () -> repository.findPreparedBefore(invalid, 1, null));
            assertFalse(connected.get(), "invalid cutoff must not connect");
        }
        for (Instant valid : new Instant[]{Instant.parse("1000-01-01T00:00:00Z"),
                Instant.parse("9999-12-31T23:59:59.999999999Z")}) {
            connected.set(false);
            assertThrows(UploadJobPersistenceException.class, () -> repository.findPreparedBefore(valid, 1, null));
            assertTrue(connected.get(), "valid cutoff reaches the connection");
        }
    }

    @Test void invalidCursorTimeIsRejectedBeforeConnecting() {
        var connected = new AtomicBoolean();
        DataSource ds = proxy(DataSource.class, name -> {
            if (name.equals("getConnection")) {
                connected.set(true);
                throw new SQLException("connection failed");
            }
            return null;
        });
        var repository = new JdbcUploadJobRepository(ds);
        Instant cutoff = Instant.parse("2026-11-29T12:00:00Z");
        for (Instant invalid : new Instant[]{Instant.MIN, Instant.MAX.truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                Instant.parse("0999-12-31T23:59:59.999999Z"), Instant.parse("+10000-01-01T00:00:00Z")}) {
            connected.set(false);
            assertThrows(IllegalArgumentException.class, () -> repository.findPreparedBefore(cutoff, 1,
                    new UploadJobCursor(invalid, UUID.randomUUID())));
            assertFalse(connected.get(), "invalid cursor must not connect");
        }
        for (Instant valid : new Instant[]{Instant.parse("1000-01-01T00:00:00Z"),
                Instant.parse("9999-12-31T23:59:59.999999Z")}) {
            connected.set(false);
            assertThrows(UploadJobPersistenceException.class, () -> repository.findPreparedBefore(cutoff, 1,
                    new UploadJobCursor(valid, UUID.randomUUID())));
            assertTrue(connected.get(), "valid cursor reaches the connection");
        }
    }

    @Test void connectionFailureDoesNotReportSuccess() {
        DataSource ds = proxy(DataSource.class, (name) -> { if (name.equals("getConnection")) throw new SQLException("connection failed"); return null; });
        assertThrows(UploadJobPersistenceException.class, () -> new JdbcUploadJobRepository(ds).create(job()));
        assertThrows(UploadJobPersistenceException.class, () -> new JdbcUploadJobRepository(ds).findById(UUID.randomUUID()));
        assertThrows(UploadJobPersistenceException.class, () -> new JdbcUploadJobRepository(ds)
                .findPreparedBefore(Instant.parse("2026-11-29T12:00:00Z"), 1, null));
    }

    @Test void insertAndCommitFailuresAreReportedAndRollbackAttempted() {
        for (String failingOperation : new String[]{"executeUpdate", "commit"}) {
            var rolledBack = new AtomicBoolean();
            PreparedStatement statement = proxy(PreparedStatement.class, name -> {
                if (name.equals(failingOperation)) throw new SQLException(failingOperation);
                return name.equals("executeUpdate") ? 1 : null;
            });
            Connection connection = proxy(Connection.class, name -> {
                if (name.equals(failingOperation)) throw new SQLException(failingOperation);
                if (name.equals("rollback")) rolledBack.set(true);
                return name.equals("prepareStatement") ? statement : null;
            });
            DataSource ds = proxy(DataSource.class, name -> name.equals("getConnection") ? connection : null);
            var ex = assertThrows(UploadJobPersistenceException.class, () -> new JdbcUploadJobRepository(ds).create(job()));
            assertInstanceOf(SQLException.class, ex.getCause());
            assertTrue(rolledBack.get());
        }
    }

    @Test void commitWithUnknownOutcomeNeverReturnsSuccess() {
        var commitReached = new AtomicBoolean();
        PreparedStatement statement = proxy(PreparedStatement.class, name -> name.equals("executeUpdate") ? 1 : null);
        Connection connection = proxy(Connection.class, name -> {
            if (name.equals("commit")) {
                commitReached.set(true); // The server may already have committed before the connection fails.
                throw new SQLException("commit acknowledgement lost");
            }
            return name.equals("prepareStatement") ? statement : null;
        });
        DataSource ds = proxy(DataSource.class, name -> name.equals("getConnection") ? connection : null);
        assertThrows(UploadJobPersistenceException.class, () -> new JdbcUploadJobRepository(ds).create(job()));
        assertTrue(commitReached.get());
    }

    private static UploadJob job() {
        Instant now = Instant.parse("2026-11-29T12:00:00Z");
        return new UploadJob(UUID.randomUUID(), "key", UUID.randomUUID(), MediaUsage.PET_PROFILE, now, now);
    }
    private interface Action { Object call(String method) throws Throwable; }
    private static <T> T proxy(Class<T> type, Action action) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, args) -> action.call(m.getName())));
    }
}
