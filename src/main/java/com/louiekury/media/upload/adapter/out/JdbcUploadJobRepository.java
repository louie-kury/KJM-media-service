package com.louiekury.media.upload.adapter.out;

import com.louiekury.media.upload.application.port.out.UploadJobRepository;
import com.louiekury.media.upload.application.port.out.UploadJobCursor;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.domain.MediaUsage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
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
                return Optional.of(readJob(result));
            }
        } catch (SQLException e) {
            throw new UploadJobPersistenceException("Failed to find upload job", e);
        }
    }

    @Override
    public List<UploadJob> findPreparedBefore(Instant cutoff, int limit, UploadJobCursor cursor) {
        Objects.requireNonNull(cutoff, "cutoff");
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("limit must be between 1 and 100");
        Instant truncatedCutoff = cutoff.truncatedTo(ChronoUnit.MICROS);
        UploadJob.validateTime(truncatedCutoff);
        String cursorCondition = cursor == null ? "" : " AND (updated_at > ? OR (updated_at = ? AND job_uuid > ?))";
        String sql = """
                SELECT job_uuid, object_key, uploader_uuid, media_usage, status, created_at, updated_at,
                       file_name, content_type, file_size
                  FROM upload_job WHERE status = 'PREPARED' AND updated_at <= ?
                """ + cursorCondition + " ORDER BY updated_at, job_uuid LIMIT ?";
        try (Connection connection = dataSource.getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, LocalDateTime.ofInstant(truncatedCutoff, ZoneOffset.UTC));
            int position = 2;
            if (cursor != null) {
                LocalDateTime cursorTime = LocalDateTime.ofInstant(cursor.updatedAt(), ZoneOffset.UTC);
                statement.setObject(position++, cursorTime);
                statement.setObject(position++, cursorTime);
                statement.setBytes(position++, uuidBytes(cursor.jobId()));
            }
            statement.setInt(position, limit);
            try (var result = statement.executeQuery()) {
                List<UploadJob> jobs = new ArrayList<>();
                while (result.next()) jobs.add(readJob(result));
                return List.copyOf(jobs);
            }
        } catch (SQLException e) {
            throw new UploadJobPersistenceException("Failed to find upload job candidates", e);
        }
    }

    private static UploadJob readJob(ResultSet result) throws SQLException {
        if (!"PREPARED".equals(result.getString("status"))) throw new SQLException("Unexpected upload job status");
        return new UploadJob(uuid(result.getBytes("job_uuid")),
                new String(result.getBytes("object_key"), StandardCharsets.UTF_8),
                uuid(result.getBytes("uploader_uuid")), MediaUsage.valueOf(result.getString("media_usage")),
                result.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                result.getObject("updated_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
                result.getString("file_name"), result.getString("content_type"), result.getObject("file_size", Long.class));
    }

    private static byte[] uuidBytes(UUID id) {
        return ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
    }

    private static UUID uuid(byte[] bytes) {
        var buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }
}
