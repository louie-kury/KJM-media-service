package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.application.model.DirectUploadCleanupClaim;
import com.louiekury.media.upload.application.model.DirectUploadCleanupQueue;
import com.louiekury.media.upload.application.port.out.CleanupDirectUploadPort;
import java.nio.charset.StandardCharsets;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

public class JdbcDirectUploadCleanupAdapter implements CleanupDirectUploadPort {
    private final JdbcClient database;
    private final TransactionTemplate claimTransaction;

    public JdbcDirectUploadCleanupAdapter(DataSource source) {
        database = JdbcClient.create(source);
        claimTransaction = new TransactionTemplate(new JdbcTransactionManager(source));
        claimTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        claimTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public void recoverExpiredClaims(Instant now, int limit) {
        claimTransaction.executeWithoutResult(transaction -> {
            var expired = database
                .sql("""
                    SELECT BIN_TO_UUID(upload_uuid) AS id, BIN_TO_UUID(cleanup_token) AS token,
                        CONVERT(object_key USING utf8mb4) AS object_key, cleanup_failures
                    FROM direct_upload_session
                    WHERE cleanup_state = 'CLAIMED' AND cleanup_due_at <= :now
                    ORDER BY cleanup_due_at, upload_uuid
                    LIMIT :limit FOR UPDATE SKIP LOCKED
                    """)
                .param("now", utc(now))
                .param("limit", limit)
                .query(
                    (row, number) -> new DirectUploadCleanupClaim(
                        UUID.fromString(row.getString("id")),
                        UUID.fromString(row.getString("token")),
                        row.getString("object_key"),
                        row.getInt("cleanup_failures")
                    )
                )
                .list();
            // A crashed worker may have sent its S3 request before losing the response.
            expired.forEach(claim -> recordFailure(claim, now));
        });
    }

    @Override
    public Optional<DirectUploadCleanupClaim> claimNext(
        DirectUploadCleanupQueue queue,
        Instant now,
        Instant expiredBefore,
        Instant leaseUntil
    ) {
        return claimTransaction.execute(transaction -> {
            UUID token = UUID.randomUUID();
            var candidate = database
                .sql("""
                    SELECT BIN_TO_UUID(s.upload_uuid) AS id, CONVERT(s.object_key USING utf8mb4) AS object_key,
                           s.cleanup_failures
                    FROM direct_upload_session s
                    WHERE s.object_key IS NOT NULL AND s.completed_at IS NULL
                      AND s.expires_at <= :cutoff AND (s.lease_until IS NULL OR s.lease_until <= :now)
                      AND s.cleanup_state <=> :state AND s.cleanup_due_at <= :now
                      AND NOT EXISTS (SELECT 1 FROM media m WHERE m.direct_upload_uuid = s.upload_uuid)
                      AND NOT EXISTS (SELECT 1 FROM media m WHERE m.object_key = s.object_key)
                    ORDER BY s.cleanup_due_at, s.upload_uuid
                    LIMIT 1 FOR UPDATE SKIP LOCKED
                    """)
                .param("cutoff", utc(expiredBefore))
                .param("now", utc(now))
                .param("state", queue == DirectUploadCleanupQueue.NEW ? null : queue.name(), Types.VARCHAR)
                .query(
                    (row, number) -> new DirectUploadCleanupClaim(
                        UUID.fromString(row.getString("id")),
                        token,
                        row.getString("object_key"),
                        row.getInt("cleanup_failures")
                    )
                )
                .optional();
            candidate
                .ifPresent(
                    claim -> database
                        .sql("""
                    UPDATE direct_upload_session
                    SET cleanup_state = 'CLAIMED', cleanup_token = UUID_TO_BIN(:token), cleanup_next_at = :until,
                        lease_token = NULL, lease_until = NULL
                    WHERE upload_uuid = UUID_TO_BIN(:id)
                    """)
                        .param("token", token.toString())
                        .param("until", utc(leaseUntil))
                        .param("id", claim.getUploadId().toString())
                        .update()
                );
            return candidate;
        });
    }

    @Override
    public boolean mayDelete(DirectUploadCleanupClaim claim, Instant now) {
        return database
            .sql("""
                SELECT EXISTS (
                    SELECT 1 FROM direct_upload_session s
                    WHERE s.upload_uuid = UUID_TO_BIN(:id) AND s.object_key = :objectKey
                        AND s.cleanup_state = 'CLAIMED' AND s.cleanup_token = UUID_TO_BIN(:token)
                        AND s.cleanup_next_at > :now AND s.completed_at IS NULL AND s.lease_token IS NULL
                        AND NOT EXISTS (SELECT 1 FROM media m WHERE m.direct_upload_uuid = s.upload_uuid)
                        AND NOT EXISTS (SELECT 1 FROM media m WHERE m.object_key = s.object_key)
                )
                """)
            .param("id", claim.getUploadId().toString())
            .param("objectKey", claim.getObjectKey().getBytes(StandardCharsets.UTF_8))
            .param("token", claim.getToken().toString())
            .param("now", utc(now))
            .query(Boolean.class)
            .single();
    }

    @Override
    public void scheduleRecheck(DirectUploadCleanupClaim claim, Instant now, Instant nextAt) {
        database
            .sql("""
            UPDATE direct_upload_session
            SET cleanup_state = 'RECHECK', cleanup_failures = 0, cleanup_next_at = :next, cleanup_token = NULL
            WHERE upload_uuid = UUID_TO_BIN(:id) AND cleanup_token = UUID_TO_BIN(:token) AND cleanup_next_at > :now
            """)
            .param("next", utc(nextAt))
            .param("now", utc(now))
            .param("id", claim.getUploadId().toString())
            .param("token", claim.getToken().toString())
            .update();
    }

    @Override
    public void recordFailure(DirectUploadCleanupClaim claim, Instant now) {
        Instant retryAt = claim.nextRetryAt(now);
        database
            .sql("""
            UPDATE direct_upload_session
            SET cleanup_state = :state, cleanup_failures = cleanup_failures + 1, cleanup_next_at = :next,
                cleanup_token = NULL
            WHERE upload_uuid = UUID_TO_BIN(:id) AND cleanup_token = UUID_TO_BIN(:token)
            """)
            .param("state", retryAt == null ? "FAILED" : "RETRY")
            .param("next", retryAt == null ? null : utc(retryAt), Types.TIMESTAMP)
            .param("id", claim.getUploadId().toString())
            .param("token", claim.getToken().toString())
            .update();
    }

    private static LocalDateTime utc(Instant instant) {
        return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
