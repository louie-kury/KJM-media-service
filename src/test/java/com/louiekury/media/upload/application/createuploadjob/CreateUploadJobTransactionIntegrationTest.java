package com.louiekury.media.upload.application.createuploadjob;

import com.louiekury.media.shared.MediaUsage;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import static org.junit.jupiter.api.Assertions.*;

class CreateUploadJobTransactionIntegrationTest {
    private static final Instant CUTOFF = Instant.parse("2026-11-29T12:00:00Z");

    @Test
    @DisplayName("준비 기록 삽입에 실패하면 트랜잭션을 롤백하고 오류를 전달한다")
    void insertFailureRollsBackAndNeverReturnsSuccess() {
        var rollback = new AtomicBoolean();
        var service = transactional(command -> { throw new IllegalStateException("insert failed"); }, false, rollback);
        assertThrows(IllegalStateException.class, () -> service.createUploadJob(command()));
        assertTrue(rollback.get());
    }

    @Test
    @DisplayName("준비 기록의 커밋 결과가 불명확하면 트랜잭션 오류를 전달한다")
    void commitWithUnknownOutcomeNeverReturnsSuccess() {
        var commit = new AtomicBoolean();
        var service = transactional(command -> commit.set(true), true, new AtomicBoolean());
        assertThrows(TransactionException.class, () -> service.createUploadJob(command()));
        assertTrue(commit.get());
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
