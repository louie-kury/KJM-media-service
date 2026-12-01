package com.louiekury.media.upload.adapter.out.persistence;

import com.louiekury.media.upload.application.model.GetPreparedUploadJobsQuery;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UploadJobPersistenceAdapterTest {
    private static final Instant CUTOFF = Instant.parse("2026-11-29T12:00:00Z");

    @Test
    @DisplayName("후보 조회 기준 시각이 MySQL 범위를 벗어나면 저장소 호출 전에 거부한다")
    void invalidCutoffIsRejectedBeforeRepositoryAccess() {
        var called = new AtomicBoolean();
        var adapter = adapter(called);
        for (Instant invalid : new Instant[]{Instant.MIN, Instant.MAX,
                Instant.parse("0999-12-31T23:59:59.999999Z"), Instant.parse("+10000-01-01T00:00:00Z")}) {
            called.set(false);
            assertThrows(IllegalArgumentException.class,
                    () -> adapter.getPreparedUploadJobs(GetPreparedUploadJobsQuery.of(invalid, 1, null)));
            assertFalse(called.get());
        }
        for (Instant valid : new Instant[]{Instant.parse("1000-01-01T00:00:00Z"),
                Instant.parse("9999-12-31T23:59:59.999999999Z")}) {
            called.set(false);
            assertThrows(IllegalStateException.class,
                    () -> adapter.getPreparedUploadJobs(GetPreparedUploadJobsQuery.of(valid, 1, null)));
            assertTrue(called.get());
        }
    }

    @Test
    @DisplayName("커서 시각이 MySQL 범위를 벗어나면 저장소 호출 전에 거부한다")
    void invalidCursorTimeIsRejectedBeforeRepositoryAccess() {
        var called = new AtomicBoolean();
        var adapter = adapter(called);
        for (Instant invalid : new Instant[]{Instant.MIN, Instant.MAX.truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                Instant.parse("0999-12-31T23:59:59.999999Z"), Instant.parse("+10000-01-01T00:00:00Z")}) {
            called.set(false);
            assertThrows(IllegalArgumentException.class,
                    () -> adapter.getPreparedUploadJobs(GetPreparedUploadJobsQuery.of(
                            CUTOFF, 1, UploadJobCursor.of(invalid, UUID.randomUUID()))));
            assertFalse(called.get());
        }
        for (Instant valid : new Instant[]{Instant.parse("1000-01-01T00:00:00Z"),
                Instant.parse("9999-12-31T23:59:59.999999Z")}) {
            called.set(false);
            assertThrows(IllegalStateException.class,
                    () -> adapter.getPreparedUploadJobs(GetPreparedUploadJobsQuery.of(
                            CUTOFF, 1, UploadJobCursor.of(valid, UUID.randomUUID()))));
            assertTrue(called.get());
        }
    }

    @Test
    @DisplayName("준비 기록이나 후보 조회에 실패하면 저장소 오류를 전달한다")
    void repositoryFailureDoesNotReportSuccess() {
        var called = new AtomicBoolean();
        var adapter = adapter(called);
        assertThrows(IllegalStateException.class, () -> adapter.getUploadJob(UUID.randomUUID()));
        assertThrows(IllegalStateException.class,
                () -> adapter.getPreparedUploadJobs(GetPreparedUploadJobsQuery.of(CUTOFF, 1, null)));
        assertTrue(called.get());
    }

    private UploadJobPersistenceAdapter adapter(AtomicBoolean called) {
        var repository = (UploadJobJpaRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{UploadJobJpaRepository.class}, (proxy, method, args) -> {
                    called.set(true);
                    throw new IllegalStateException("repository unavailable");
                });
        return new UploadJobPersistenceAdapter(repository, new UploadJobPersistenceMapper());
    }

}
