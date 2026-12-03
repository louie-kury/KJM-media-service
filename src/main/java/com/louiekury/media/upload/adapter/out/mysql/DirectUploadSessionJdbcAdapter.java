package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

public class DirectUploadSessionJdbcAdapter implements DirectUploadSessionPort {
    private static final String SELECT_SESSION = """
        SELECT BIN_TO_UUID(upload_uuid) AS upload_id, BIN_TO_UUID(uploader_uuid) AS uploader_id,
            idempotency_key, file_name, content_type, size_bytes, created_at, expires_at,
            BIN_TO_UUID(lease_token) AS token, lease_until, completed_at, rejection
        FROM direct_upload_session
        """;

    private final JdbcClient database;

    public DirectUploadSessionJdbcAdapter(DataSource dataSource) {
        this.database = JdbcClient.create(dataSource);
    }

    @Override
    public boolean insert(DirectUploadSession session) {
        try {
            database
                .sql("""
                INSERT INTO direct_upload_session
                    (upload_uuid, uploader_uuid, idempotency_key, file_name, content_type, size_bytes,
                        created_at, expires_at)
                VALUES (UUID_TO_BIN(:id), UUID_TO_BIN(:uploader), :key, :name, :type, :size, :created, :expires)
                """)
                .param("id", session.getId().toString())
                .param("uploader", session.getUploaderId().toString())
                .param("key", session.getIdempotencyKey())
                .param("name", session.getFileName())
                .param("type", session.getContentType())
                .param("size", session.getSizeBytes())
                .param("created", utc(session.getCreatedAt()))
                .param("expires", utc(session.getExpiresAt()))
                .update();
            return true;
        } catch (DuplicateKeyException duplicate) {
            return false;
        }
    }

    @Override
    public Optional<DirectUploadSession> findByRequest(UUID uploaderId, String idempotencyKey) {
        return database
            .sql(SELECT_SESSION + "WHERE uploader_uuid = UUID_TO_BIN(:uploader) AND idempotency_key = :key")
            .param("uploader", uploaderId.toString())
            .param("key", idempotencyKey)
            .query((row, number) -> map(row))
            .optional();
    }

    @Override
    public Optional<DirectUploadSession> findById(UUID uploadId) {
        return database
            .sql(SELECT_SESSION + "WHERE upload_uuid = UUID_TO_BIN(:id)")
            .param("id", uploadId.toString())
            .query((row, number) -> map(row))
            .optional();
    }

    @Override
    public boolean claim(UUID uploadId, UUID token, Instant now, Instant until) {
        return database
            .sql("""
            UPDATE direct_upload_session SET lease_token = UUID_TO_BIN(:token), lease_until = :until
            WHERE upload_uuid = UUID_TO_BIN(:id) AND completed_at IS NULL AND rejection IS NULL
                AND expires_at > :now AND (lease_until IS NULL OR lease_until <= :now)
            """)
            .param("id", uploadId.toString())
            .param("token", token.toString())
            .param("now", utc(now))
            .param("until", utc(until))
            .update() == 1;
    }

    @Override
    public boolean refresh(UUID uploadId, UUID token, Instant now, Instant until) {
        return ownedUpdate("""
            UPDATE direct_upload_session SET lease_until = :until
            WHERE upload_uuid = UUID_TO_BIN(:id) AND lease_token = UUID_TO_BIN(:token) AND lease_until > :now
            """, uploadId, token).param("now", utc(now)).param("until", utc(until)).update() == 1;
    }

    @Override
    public boolean claimRecovery(UUID uploadId, UUID token, Instant now, Instant until, Instant minimumExpiry) {
        return ownedUpdate("""
            UPDATE direct_upload_session SET lease_token = UUID_TO_BIN(:token), lease_until = :until
            WHERE upload_uuid = UUID_TO_BIN(:id) AND completed_at IS NULL AND rejection IS NULL
                AND expires_at <= :now AND expires_at > :minimumExpiry AND (lease_until IS NULL OR lease_until <= :now)
            """, uploadId, token)
            .param("now", utc(now))
            .param("until", utc(until))
            .param("minimumExpiry", utc(minimumExpiry))
            .update() == 1;
    }

    @Override
    public void release(UUID uploadId, UUID token) {
        ownedUpdate("""
            UPDATE direct_upload_session SET lease_token = NULL, lease_until = NULL
            WHERE upload_uuid = UUID_TO_BIN(:id) AND lease_token = UUID_TO_BIN(:token)
            """, uploadId, token).update();
    }

    @Override
    public boolean finish(UUID uploadId, UUID token, Instant completedAt) {
        return ownedUpdate("""
            UPDATE direct_upload_session SET completed_at = :completed, lease_token = NULL, lease_until = NULL
            WHERE upload_uuid = UUID_TO_BIN(:id) AND lease_token = UUID_TO_BIN(:token) AND lease_until > :completed
            """, uploadId, token).param("completed", utc(completedAt)).update() == 1;
    }

    @Override
    public void reject(UUID uploadId, UUID token, ErrorCode reason) {
        ownedUpdate("""
            UPDATE direct_upload_session SET rejection = :reason, lease_token = NULL, lease_until = NULL
            WHERE upload_uuid = UUID_TO_BIN(:id) AND lease_token = UUID_TO_BIN(:token)
            """, uploadId, token).param("reason", reason.name()).update();
    }

    private JdbcClient.StatementSpec ownedUpdate(String sql, UUID uploadId, UUID token) {
        return database.sql(sql).param("id", uploadId.toString()).param("token", token.toString());
    }

    private static DirectUploadSession map(ResultSet row) throws SQLException {
        String token = row.getString("token");
        String rejection = row.getString("rejection");
        return new DirectUploadSession(
            UUID.fromString(row.getString("upload_id")),
            UUID.fromString(row.getString("uploader_id")),
            row.getString("idempotency_key"),
            row.getString("file_name"),
            row.getString("content_type"),
            row.getLong("size_bytes"),
            instant(row, "created_at"),
            instant(row, "expires_at"),
            token == null ? null : UUID.fromString(token),
            instant(row, "lease_until"),
            instant(row, "completed_at"),
            rejection == null ? null : ErrorCode.valueOf(rejection)
        );
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        LocalDateTime value = row.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }
}
