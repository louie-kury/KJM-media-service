package com.louiekury.media.upload;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobJpaRepository;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceAdapter;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceMapper;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobCommand;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobService;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import static org.junit.jupiter.api.Assertions.*;

class UploadJobJdbcFailureTest {
    private static final Instant CUTOFF = Instant.parse("2026-11-29T12:00:00Z");

    @Test void invalidCutoffIsRejectedBeforeRepositoryAccess() {
        var called = new AtomicBoolean();
        var adapter = adapter(called);
        for (Instant invalid : new Instant[]{Instant.MIN, Instant.MAX,
                Instant.parse("0999-12-31T23:59:59.999999Z"), Instant.parse("+10000-01-01T00:00:00Z")}) {
            called.set(false);
            assertThrows(IllegalArgumentException.class, () -> adapter.getPreparedUploadJobs(invalid, 1, null));
            assertFalse(called.get());
        }
        for (Instant valid : new Instant[]{Instant.parse("1000-01-01T00:00:00Z"),
                Instant.parse("9999-12-31T23:59:59.999999999Z")}) {
            called.set(false);
            assertThrows(IllegalStateException.class, () -> adapter.getPreparedUploadJobs(valid, 1, null));
            assertTrue(called.get());
        }
    }

    @Test void invalidCursorTimeIsRejectedBeforeRepositoryAccess() {
        var called = new AtomicBoolean();
        var adapter = adapter(called);
        for (Instant invalid : new Instant[]{Instant.MIN, Instant.MAX.truncatedTo(java.time.temporal.ChronoUnit.MICROS),
                Instant.parse("0999-12-31T23:59:59.999999Z"), Instant.parse("+10000-01-01T00:00:00Z")}) {
            called.set(false);
            assertThrows(IllegalArgumentException.class, () -> adapter.getPreparedUploadJobs(CUTOFF, 1,
                    UploadJobCursor.of(invalid, UUID.randomUUID())));
            assertFalse(called.get());
        }
        for (Instant valid : new Instant[]{Instant.parse("1000-01-01T00:00:00Z"),
                Instant.parse("9999-12-31T23:59:59.999999Z")}) {
            called.set(false);
            assertThrows(IllegalStateException.class, () -> adapter.getPreparedUploadJobs(CUTOFF, 1,
                    UploadJobCursor.of(valid, UUID.randomUUID())));
            assertTrue(called.get());
        }
    }

    @Test void repositoryFailureDoesNotReportSuccess() {
        var called = new AtomicBoolean();
        var adapter = adapter(called);
        assertThrows(IllegalStateException.class, () -> adapter.getUploadJob(UUID.randomUUID()));
        assertThrows(IllegalStateException.class, () -> adapter.getPreparedUploadJobs(CUTOFF, 1, null));
        assertTrue(called.get());
    }

    @Test void insertFailureRollsBackAndNeverReturnsSuccess() {
        var rollback = new AtomicBoolean();
        var service = transactional(command -> { throw new IllegalStateException("insert failed"); }, false, rollback);
        assertThrows(IllegalStateException.class, () -> service.createUploadJob(command()));
        assertTrue(rollback.get());
    }

    @Test void commitWithUnknownOutcomeNeverReturnsSuccess() {
        var commit = new AtomicBoolean();
        var service = transactional(command -> commit.set(true), true, new AtomicBoolean());
        assertThrows(TransactionException.class, () -> service.createUploadJob(command()));
        assertTrue(commit.get());
    }

    private UploadJobPersistenceAdapter adapter(AtomicBoolean called) {
        var repository = (UploadJobJpaRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{UploadJobJpaRepository.class}, (proxy, method, args) -> {
                    called.set(true);
                    throw new IllegalStateException("repository unavailable");
                });
        return new UploadJobPersistenceAdapter(repository, new UploadJobPersistenceMapper());
    }

    private CreateUploadJobUseCase transactional(com.louiekury.media.upload.application.port.out.CreateUploadJobPort port,
            boolean failCommit, AtomicBoolean rollback) {
        var manager = new AbstractPlatformTransactionManager() {
            @Override protected Object doGetTransaction() { return new Object(); }
            @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) { }
            @Override protected void doCommit(DefaultTransactionStatus status) {
                if (failCommit) throw new org.springframework.transaction.TransactionSystemException("commit acknowledgement lost");
            }
            @Override protected void doRollback(DefaultTransactionStatus status) { rollback.set(true); }
        };
        var factory = new ProxyFactory(new CreateUploadJobService(port));
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (CreateUploadJobUseCase) factory.getProxy();
    }

    private CreateUploadJobCommand command() {
        return CreateUploadJobCommand.of(UUID.randomUUID(), "key", UUID.randomUUID(), MediaUsage.PET_PROFILE,
                CUTOFF, CUTOFF, null, null, null);
    }
}
