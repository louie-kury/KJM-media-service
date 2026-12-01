package com.louiekury.media.upload.adapter.out.persistence;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.HeuristicCompletionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.UnexpectedRollbackException;

final class UploadJobWriteFailure {
    // Connector/J includes the violated MySQL index at the end, after the duplicate value.
    private static final Pattern DUPLICATE = Pattern.compile(
            "Duplicate entry '.*' for key '(?:upload_job\\.)?(PRIMARY|uk_upload_job_object_key)'", Pattern.DOTALL);

    private UploadJobWriteFailure() {
    }

    static BusinessException atFlush(RuntimeException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException first) {
                for (SQLException sql = first; sql != null; sql = sql.getNextException()) {
                    if (sql.getErrorCode() == 1062 && sql.getMessage() != null) {
                        Matcher key = DUPLICATE.matcher(sql.getMessage());
                        if (key.matches()) {
                            ErrorCode code = "PRIMARY".equals(key.group(1))
                                    ? ErrorCode.UPLOAD_JOB_ID_CONFLICT : ErrorCode.UPLOAD_OBJECT_KEY_CONFLICT;
                            return new BusinessException(code, failure);
                        }
                    }
                }
            }
        }
        return new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, failure);
    }

    static RuntimeException atTransactionBoundary(RuntimeException failure) {
        if (failure instanceof CannotCreateTransactionException || failure instanceof UnexpectedRollbackException) {
            return new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, failure);
        }
        if (failure instanceof TransactionSystemException tx && tx.getApplicationException() != null) {
            // The write already failed and Spring subsequently failed to roll back.
            return new BusinessException(ErrorCode.UPLOAD_JOB_WRITE_FAILED, failure);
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
