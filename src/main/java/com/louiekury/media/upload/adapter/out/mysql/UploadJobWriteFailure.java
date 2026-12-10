package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.HeuristicCompletionException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.UnexpectedRollbackException;

public final class UploadJobWriteFailure {
    // Connector/J 9.7 appends the query between this marker and two final newlines.
    private static final String QUERY_DIAGNOSTIC = "\n\nQuery being executed when exception was thrown:\n";
    private static final Pattern DUPLICATE = Pattern
        .compile("Duplicate entry '.*' for key '(?:upload_job\\.)?(PRIMARY|uk_upload_job_object_key)'", Pattern.DOTALL);

    private UploadJobWriteFailure() {
    }

    public static BusinessException atFlush(RuntimeException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException first) {
                for (SQLException sql = first; sql != null; sql = sql.getNextException()) {
                    if (sql.getErrorCode() == 1062 && sql.getMessage() != null) {
                        Matcher key = serverDuplicateDiagnostic(sql.getMessage());
                        if (key.matches()) {
                            ErrorCode code = "PRIMARY".equals(key.group(1))
                                ? ErrorCode.UPLOAD_JOB_ID_CONFLICT
                                : ErrorCode.UPLOAD_OBJECT_KEY_CONFLICT;
                            return new BusinessException(code, failure);
                        }
                    }
                }
            }
        }
        return new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, failure);
    }

    private static Matcher serverDuplicateDiagnostic(String message) {
        Matcher key = DUPLICATE.matcher(message);
        int queryStart = message.indexOf(QUERY_DIAGNOSTIC);
        if (queryStart >= 0 && message.endsWith("\n\n")) {
            // If the marker also occurs in the value or query, the boundary is ambiguous.
            int diagnosticEnd = queryStart == message.lastIndexOf(QUERY_DIAGNOSTIC) ? queryStart : 0;
            key.region(0, diagnosticEnd);
        }
        return key;
    }

    static RuntimeException atTransactionBoundary(RuntimeException failure, BusinessException insertFailure) {
        if (insertFailure != null) {
            if (failure == insertFailure) {
                return failure;
            }
            var result = new BusinessException(insertFailure.getErrorCode(), failure);
            if (!(failure instanceof TransactionSystemException tx) || tx.getApplicationException() != insertFailure) {
                result.addSuppressed(insertFailure);
            }
            return result;
        }
        if (!(failure instanceof TransactionException || failure instanceof DataAccessException)) {
            return failure;
        }
        if (failure instanceof CannotCreateTransactionException || failure instanceof UnexpectedRollbackException) {
            return new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, failure);
        }
        if (failure instanceof TransactionSystemException tx && tx.getApplicationException() != null) {
            return new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, tx);
        }
        if (failure instanceof HeuristicCompletionException heuristic) {
            return switch (heuristic.getOutcomeState()) {
                case HeuristicCompletionException.STATE_ROLLED_BACK ->
                    new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, failure);
                case HeuristicCompletionException.STATE_UNKNOWN, HeuristicCompletionException.STATE_MIXED ->
                    new BusinessException(ErrorCode.UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN, failure);
                default -> failure;
            };
        }
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                String state = sql.getSQLState();
                if (sql instanceof SQLRecoverableException || sql instanceof SQLTimeoutException
                    || (state != null && state.startsWith("08"))) {
                    return new BusinessException(ErrorCode.UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN, failure);
                }
                if ("40001".equals(state)) {
                    return new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, failure);
                }
            }
        }
        return failure;
    }
}
