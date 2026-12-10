package com.louiekury.media.upload.adapter.out.mysql.mapper;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.out.mysql.entity.UploadJobJpaEntity;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.domain.UploadJob;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

public class UploadJobPersistenceMapper {
    public UploadJobJpaEntity toEntity(UploadJob job) {
        String checksum = job.getChecksumSha256();
        String idempotencyKey = job.getIdempotencyKey();
        return new UploadJobJpaEntity(
            toBytes(job.getJobId()),
            job.getObjectKey().getBytes(StandardCharsets.UTF_8),
            toBytes(job.getUploaderId()),
            job.getUsage().name(),
            job.getStatus(),
            LocalDateTime.ofInstant(job.getCreatedAt(), ZoneOffset.UTC),
            LocalDateTime.ofInstant(job.getUpdatedAt(), ZoneOffset.UTC),
            job.getFileName(),
            job.getContentType(),
            job.getFileSizeBytes(),
            checksum == null ? null : Base64.getDecoder().decode(checksum),
            idempotencyKey == null ? null : idempotencyKey.getBytes(StandardCharsets.US_ASCII),
            job.isStorageRejected()
        );
    }

    public UploadJob toDomain(UploadJobJpaEntity entity) {
        if (!UploadJob.PREPARED.equals(entity.getStatus()) && !UploadJob.COMPLETED.equals(entity.getStatus())) {
            throw new IllegalStateException("Unexpected upload job status");
        }
        byte[] checksum = entity.getChecksumSha256();
        byte[] idempotencyKey = entity.getIdempotencyKey();
        UploadJob job = new UploadJob(
            toUuid(entity.getId()),
            decodeObjectKey(entity.getObjectKey()),
            toUuid(entity.getUploaderId()),
            MediaUsage.valueOf(entity.getUsage()),
            entity.getCreatedAt().toInstant(ZoneOffset.UTC),
            entity.getUpdatedAt().toInstant(ZoneOffset.UTC),
            entity.getFileName(),
            entity.getContentType(),
            entity.getFileSizeBytes(),
            checksum == null ? null : Base64.getEncoder().encodeToString(checksum),
            entity.getStatus(),
            idempotencyKey == null ? null : new String(idempotencyKey, StandardCharsets.US_ASCII),
            entity.isStorageRejected()
        );
        try {
            UploadJobValidator.validate(job);
        } catch (BusinessException failure) {
            throw new IllegalStateException("Invalid stored upload job", failure);
        }
        return job;
    }

    public byte[] toBytes(UUID id) {
        return ByteBuffer
            .allocate(16)
            .putLong(id.getMostSignificantBits())
            .putLong(id.getLeastSignificantBits())
            .array();
    }

    public UUID toUuid(byte[] bytes) {
        var buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private String decodeObjectKey(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException ex) {
            throw new IllegalStateException("Invalid UTF-8 in stored upload job object key", ex);
        }
    }
}
