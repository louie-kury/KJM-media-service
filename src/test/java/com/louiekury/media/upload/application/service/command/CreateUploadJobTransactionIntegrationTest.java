package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.out.mysql.UploadJobPersistenceAdapter;
import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadJobPersistenceMapper;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadJobJpaRepository;
import com.louiekury.media.upload.application.port.in.command.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CreateUploadJobTransactionIntegrationTest {
    private static final Instant CUTOFF = Instant.parse("2026-11-29T12:00:00Z");
    private static final String QUERY_DIAGNOSTIC = "\n\nQuery being executed when exception was thrown:\n";

    @Test
    @DisplayName("준비 기록 삽입에 실패하면 트랜잭션을 롤백하고 오류를 전달한다")
    void insertFailureRollsBackAndNeverReturnsSuccess() {
        var rollback = new AtomicBoolean();
        var checkFailure = new SQLException("CHECK failed for input uk_upload_job_object_key", "23000", 3819);
        var insertFailure = new DataIntegrityViolationException("insert failed", checkFailure);
        var service = transactional(() -> {
            throw insertFailure;
        }, null, rollback);
        var error = assertThrows(BusinessException.class, () -> service.createUploadJob(command()));
        assertEquals(ErrorCode.UPLOAD_JOB_WRITE_FAILED, error.getErrorCode());
        assertSame(insertFailure, error.getCause());
        assertTrue(rollback.get());
    }

    @Test
    @DisplayName("알 수 없는 유일 제약은 데이터 값에 기존 키 이름이 있어도 업무 중복으로 바꾸지 않는다")
    void unrecognizedUniqueConstraintPreservesOriginalFailure() {
        var sql = new SQLException(
            "Duplicate entry 'uk_upload_job_object_key' for key 'upload_job.uk_other'" + QUERY_DIAGNOSTIC
                + "SELECT \"for key 'upload_job.PRIMARY'\"\n\n",
            "23000",
            1062
        );
        var insertFailure = new DataIntegrityViolationException("insert failed", sql);
        var service = transactional(() -> {
            throw insertFailure;
        }, null, new AtomicBoolean());
        var error = assertThrows(BusinessException.class, () -> service.createUploadJob(command()));
        assertEquals(ErrorCode.UPLOAD_JOB_WRITE_FAILED, error.getErrorCode());
        assertSame(insertFailure, error.getCause());
    }

    @ParameterizedTest
    @CsvSource({"PRIMARY, UPLOAD_JOB_ID_CONFLICT", "uk_upload_job_object_key, UPLOAD_OBJECT_KEY_CONFLICT"})
    @DisplayName("SQL 진단을 붙여도 실제로 위반한 고유 제약을 분류한다")
    void diagnosticQueryPreservesDuplicateCode(String key, ErrorCode expected) {
        var sql = new SQLException(
            "Duplicate entry 'value' for key 'upload_job." + key + "'" + QUERY_DIAGNOSTIC
                + "INSERT INTO upload_job VALUES (...)\n\n",
            "23000",
            1062
        );
        var insertFailure = new DataIntegrityViolationException("insert failed", sql);
        var service = transactional(() -> {
            throw insertFailure;
        }, null, new AtomicBoolean());
        var error = assertThrows(BusinessException.class, () -> service.createUploadJob(command()));
        assertEquals(expected, error.getErrorCode());
        assertSame(insertFailure, error.getCause());
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
        PRIMARY, UPLOAD_JOB_ID_CONFLICT
        uk_upload_job_object_key, UPLOAD_OBJECT_KEY_CONFLICT
        uk_other, UPLOAD_JOB_WRITE_FAILED
        """)
    @DisplayName("롤백도 실패하면 삽입 실패 코드와 두 원인을 보존한다")
    void rollbackFailurePreservesInsertCodeAndBothCauses(String key, ErrorCode expected) {
        var sql = new SQLException("Duplicate entry 'value' for key 'upload_job." + key + "'", "23000", 1062);
        var insertFailure = new DataIntegrityViolationException("insert failed", sql);
        var rollbackCause = new SQLException("rollback connection lost", "08006");
        var rollbackFailure = new TransactionSystemException("rollback failed", rollbackCause);
        var rolledBack = new AtomicBoolean();
        var service = transactional(() -> {
            throw insertFailure;
        }, null, rolledBack, rollbackFailure);
        var error = assertThrows(BusinessException.class, () -> service.createUploadJob(command()));
        assertEquals(expected, error.getErrorCode());
        assertSame(rollbackFailure, error.getCause());
        assertSame(rollbackCause, rollbackFailure.getCause());
        var applicationFailure = assertInstanceOf(BusinessException.class, rollbackFailure.getApplicationException());
        assertEquals(expected, applicationFailure.getErrorCode());
        assertSame(insertFailure, applicationFailure.getCause());
        assertSame(sql, insertFailure.getCause());
        assertTrue(rolledBack.get());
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

    private CreateUploadJobUseCase transactional(
        Runnable insert,
        TransactionSystemException commitFailure,
        AtomicBoolean rollback
    ) {
        return transactional(insert, commitFailure, rollback, null);
    }

    private CreateUploadJobUseCase transactional(
        Runnable insert,
        TransactionSystemException commitFailure,
        AtomicBoolean rollback,
        TransactionSystemException rollbackFailure
    ) {
        var manager = new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(
                Object transaction,
                org.springframework.transaction.TransactionDefinition definition
            ) {
                assertEquals(
                    org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW,
                    definition.getPropagationBehavior()
                );
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                if (commitFailure != null) {
                    throw commitFailure;
                }
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
                rollback.set(true);
                if (rollbackFailure != null) {
                    throw rollbackFailure;
                }
            }
        };
        var repository = (UploadJobJpaRepository) Proxy
            .newProxyInstance(
                getClass().getClassLoader(),
                new Class<?>[]{UploadJobJpaRepository.class},
                (proxy, method, args) -> {
                    if (method.isDefault()) {
                        return InvocationHandler.invokeDefault(proxy, method, args);
                    }
                    if (method.getName().equals("saveAndFlush")) {
                        insert.run();
                        return args[0];
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
            );
        var factory = new ProxyFactory(repository);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        var transactional = (UploadJobJpaRepository) factory.getProxy();
        return new CreateUploadJobService(
            new UploadJobPersistenceAdapter(transactional, new UploadJobPersistenceMapper())
        );
    }

    private CreateUploadJobRequestDto command() {
        return CreateUploadJobRequestDto
            .of(UUID.randomUUID(), "key", UUID.randomUUID(), MediaUsage.PET_PROFILE, CUTOFF, CUTOFF, null, null, null);
    }
}
