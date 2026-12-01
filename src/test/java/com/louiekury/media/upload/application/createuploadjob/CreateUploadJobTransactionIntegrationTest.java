package com.louiekury.media.upload.application.createuploadjob;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobJpaRepository;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceAdapter;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceMapper;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionSystemException;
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
        var checkFailure = new SQLException("CHECK failed for input uk_upload_job_object_key", "23000", 3819);
        var insertFailure = new DataIntegrityViolationException("insert failed", checkFailure);
        var service = transactional(() -> { throw insertFailure; }, null, rollback);
        var error = assertThrows(BusinessException.class, () -> service.createUploadJob(command()));
        assertEquals(ErrorCode.UPLOAD_JOB_WRITE_FAILED, error.getErrorCode());
        assertSame(insertFailure, error.getCause());
        assertTrue(rollback.get());
    }

    @Test
    @DisplayName("알 수 없는 유일 제약은 데이터 값에 기존 키 이름이 있어도 업무 중복으로 바꾸지 않는다")
    void unrecognizedUniqueConstraintPreservesOriginalFailure() {
        var sql = new SQLException("Duplicate entry 'uk_upload_job_object_key' for key 'upload_job.uk_other'",
                "23000", 1062);
        var insertFailure = new DataIntegrityViolationException("insert failed", sql);
        var service = transactional(() -> { throw insertFailure; }, null, new AtomicBoolean());
        var error = assertThrows(BusinessException.class, () -> service.createUploadJob(command()));
        assertEquals(ErrorCode.UPLOAD_JOB_WRITE_FAILED, error.getErrorCode());
        assertSame(insertFailure, error.getCause());
    }

    @Test
    @DisplayName("커밋 응답이 유실되면 결과 불명 코드와 원래 트랜잭션 오류를 전달한다")
    void commitWithUnknownOutcomeNeverReturnsSuccess() {
        var inserted = new AtomicBoolean();
        var cause = new TransactionSystemException("commit failed", new SQLException("socket lost", "08S01"));
        var service = transactional(() -> inserted.set(true), cause, new AtomicBoolean());
        var error = assertThrows(BusinessException.class, () -> service.createUploadJob(command()));
        assertEquals(ErrorCode.UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN, error.getErrorCode());
        assertSame(cause, error.getCause());
        assertTrue(inserted.get());
    }

    private CreateUploadJobUseCase transactional(Runnable insert, TransactionSystemException commitFailure,
            AtomicBoolean rollback) {
        var manager = new AbstractPlatformTransactionManager() {
            @Override protected Object doGetTransaction() { return new Object(); }
            @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
                assertEquals(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW,
                        definition.getPropagationBehavior());
            }
            @Override protected void doCommit(DefaultTransactionStatus status) {
                if (commitFailure != null) throw commitFailure;
            }
            @Override protected void doRollback(DefaultTransactionStatus status) { rollback.set(true); }
        };
        var repository = (UploadJobJpaRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{UploadJobJpaRepository.class}, (proxy, method, args) -> {
                    if (method.isDefault()) return InvocationHandler.invokeDefault(proxy, method, args);
                    if (method.getName().equals("saveAndFlush")) {
                        insert.run();
                        return args[0];
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        var factory = new ProxyFactory(repository);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var transactional = (UploadJobJpaRepository) factory.getProxy();
        return new CreateUploadJobService(new UploadJobPersistenceAdapter(transactional, new UploadJobPersistenceMapper()));
    }

    private CreateUploadJobCommand command() {
        return CreateUploadJobCommand.of(UUID.randomUUID(), "key", UUID.randomUUID(), MediaUsage.PET_PROFILE,
                CUTOFF, CUTOFF, null, null, null);
    }
}
