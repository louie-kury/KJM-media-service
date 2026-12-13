package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.model.MultipartUploadResult;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class PublishedMediaPersistenceAdapter implements PublishMediaPort, PublishDirectMediaPort {
    private final JdbcClient database;
    private final Clock clock;

    public PublishedMediaPersistenceAdapter(DataSource dataSource, Clock clock) {
        this.database = JdbcClient.create(dataSource);
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<MultipartUploadResult> findMultipartUpload(UUID uploaderId, String idempotencyKey) {
        return database
            .sql("""
            SELECT uuid, file_name, content_type, file_size, media_usage, created_at, checksum_sha256
            FROM media WHERE uploader_uuid = :uploader AND idempotency_key = :key
            """)
            .param("uploader", uploaderId.toString())
            .param("key", idempotencyKey)
            .query((row, number) -> new MultipartUploadResult(toResult(row), checksum(row)))
            .optional();
    }

    @Override
    public MultipartUploadResult publishMultipartUpload(
        UploadMediaRequestDto request,
        CreateMediaStorageResultDto stored
    ) {
        Instant createdAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        try {
            var created = insert(
                request.getUploaderId(),
                request.getUsage(),
                request.getFileName(),
                stored,
                createdAt,
                null,
                request.getIdempotencyKey()
            );
            return new MultipartUploadResult(created, stored.getChecksumSha256());
        } catch (DuplicateKeyException conflict) {
            return findMultipartUpload(request.getUploaderId(), request.getIdempotencyKey())
                .orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, conflict));
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UploadMediaResultDto> findDirectUpload(UUID uploadId) {
        return database.sql("""
            SELECT m.uuid, m.file_name, m.content_type, m.file_size, m.media_usage, m.created_at
            FROM media m
            JOIN direct_upload_session s ON s.upload_uuid = m.direct_upload_uuid
                AND BIN_TO_UUID(s.uploader_uuid) = m.uploader_uuid
            WHERE m.direct_upload_uuid = UUID_TO_BIN(:id) AND s.completed_at IS NOT NULL
                AND CAST(m.media_usage AS BINARY) = CAST(s.media_usage AS BINARY)
            """).param("id", uploadId.toString()).query((row, number) -> toResult(row)).optional();
    }

    @Override
    @Transactional
    public Optional<UploadMediaResultDto> completeDirectUpload(
        DirectUploadSession session,
        UUID token,
        CreateMediaStorageResultDto stored,
        Instant completedAt
    ) {
        int claimed = database
            .sql("""
            UPDATE direct_upload_session SET completed_at = :completed, lease_token = NULL, lease_until = NULL
            WHERE upload_uuid = UUID_TO_BIN(:id) AND uploader_uuid = UUID_TO_BIN(:uploader)
                AND completed_at IS NULL AND rejection IS NULL AND cleanup_state IS NULL
                AND media_usage = :usage AND (object_key IS NULL OR object_key = :objectKey)
                AND lease_token = UUID_TO_BIN(:token) AND lease_until > :completed
            """)
            .param("id", session.getId().toString())
            .param("uploader", session.getUploaderId().toString())
            .param("token", token.toString())
            .param("usage", session.getUsage().name())
            .param("objectKey", stored.getKey().getBytes(StandardCharsets.UTF_8))
            .param("completed", utc(completedAt))
            .update();
        if (claimed != 1) {
            return Optional.empty();
        }
        return Optional
            .of(
                insert(
                    session.getUploaderId(),
                    session.getUsage(),
                    session.getFileName(),
                    stored,
                    completedAt,
                    session.getId(),
                    null
                )
            );
    }

    private UploadMediaResultDto insert(
        UUID uploader,
        MediaUsage usage,
        String fileName,
        CreateMediaStorageResultDto stored,
        Instant createdAt,
        UUID directUploadId,
        String idempotencyKey
    ) {
        UUID mediaId = UUID.randomUUID();
        String type = stored.getType().getMimeType();
        database
            .sql("""
            INSERT INTO media (
                uuid, uploader_uuid, object_key, media_usage, file_name, content_type, file_size,
                created_at, updated_at, direct_upload_uuid, idempotency_key, checksum_sha256
            ) VALUES (
                :id, :uploader, :objectKey, :usage, :name, :type, :size, :created, :created,
                UUID_TO_BIN(:directUpload), :idempotencyKey, :checksum
            )
            """)
            .param("id", mediaId.toString())
            .param("uploader", uploader.toString())
            .param("objectKey", stored.getKey().getBytes(StandardCharsets.UTF_8))
            .param("usage", usage.name())
            .param("name", fileName)
            .param("type", type)
            .param("size", stored.getSizeBytes())
            .param("created", utc(createdAt))
            .param("directUpload", directUploadId == null ? null : directUploadId.toString(), Types.VARCHAR)
            .param("idempotencyKey", idempotencyKey, Types.VARCHAR)
            .param("checksum", Base64.getDecoder().decode(stored.getChecksumSha256()))
            .update();
        return UploadMediaResultDto.of(mediaId, fileName, type, stored.getSizeBytes(), usage, createdAt);
    }

    private static UploadMediaResultDto toResult(ResultSet row) throws SQLException {
        return UploadMediaResultDto
            .of(
                UUID.fromString(row.getString("uuid")),
                row.getString("file_name"),
                row.getString("content_type"),
                row.getLong("file_size"),
                MediaUsage.valueOf(row.getString("media_usage")),
                row.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)
            );
    }

    private static String checksum(ResultSet row) throws SQLException {
        byte[] bytes = row.getBytes("checksum_sha256");
        return bytes == null ? null : Base64.getEncoder().encodeToString(bytes);
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
