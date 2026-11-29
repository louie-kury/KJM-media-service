package com.louiekury.media.upload.adapter.out;

import com.louiekury.media.upload.application.port.out.UploadJobRepository;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.domain.MediaUsage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class JdbcUploadJobRepository implements UploadJobRepository {
    private final DataSource dataSource;

    public JdbcUploadJobRepository(DataSource dataSource) { this.dataSource = Objects.requireNonNull(dataSource); }

    @Override
    public void create(UploadJob job) {
        Objects.requireNonNull(job);
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.prepareStatement("""
                        INSERT INTO upload_job (job_uuid, object_key, uploader_uuid, media_usage, status,
                                                created_at, updated_at, file_name, content_type, file_size)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                    statement.setBytes(1, uuidBytes(job.jobId()));
                    statement.setBytes(2, job.objectKey().getBytes(StandardCharsets.UTF_8));
                    statement.setBytes(3, uuidBytes(job.uploaderId()));
                    statement.setString(4, job.usage().name());
                    statement.setString(5, job.status());
                    statement.setObject(6, LocalDateTime.ofInstant(job.createdAt(), ZoneOffset.UTC));
                    statement.setObject(7, LocalDateTime.ofInstant(job.updatedAt(), ZoneOffset.UTC));
                    statement.setString(8, job.fileName());
                    statement.setString(9, job.contentType());
                    statement.setObject(10, job.fileSize(), java.sql.Types.BIGINT);
                    statement.executeUpdate();
                }
                connection.commit();
            } catch (SQLException e) {
                try { connection.rollback(); } catch (SQLException rollback) { e.addSuppressed(rollback); }
                throw e;
            }
        } catch (SQLException e) {
            throw new UploadJobPersistenceException("Failed to create upload job; commit outcome may be unknown", e);
        }
    }

    @Override
    public Optional<UploadJob> findById(UUID jobId) {
        Objects.requireNonNull(jobId);
        try (Connection connection = dataSource.getConnection();
             var statement = connection.prepareStatement("""
                     SELECT job_uuid, object_key, uploader_uuid, media_usage, status, created_at, updated_at,
                            file_name, content_type, file_size
                       FROM upload_job WHERE job_uuid = ?
                     """)) {
            statement.setBytes(1, uuidBytes(jobId));
            try (var result = statement.executeQuery()) {
                if (!result.next()) return Optional.empty();
                if (!"PREPARED".equals(result.getString("status"))) throw new SQLException("Unexpected upload job status");
                return Optional.of(new UploadJob(uuid(result.getBytes("job_uuid")),
                        new String(result.getBytes("object_key"), StandardCharsets.UTF_8),
                        uuid(result.getBytes("uploader_uuid")), MediaUsage.valueOf(result.getString("media_usage")),
                        result.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        result.getObject("updated_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                        result.getString("file_name"), result.getString("content_type"), result.getObject("file_size", Long.class)));
            }
        } catch (SQLException e) {
            throw new UploadJobPersistenceException("Failed to find upload job", e);
        }
    }

    private static byte[] uuidBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static UUID uuid(byte[] bytes) {
        var buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
