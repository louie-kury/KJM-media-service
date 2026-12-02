package com.louiekury.media.upload.application.createuploadjob;

import com.louiekury.media.shared.MediaUsage;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class CreateUploadJobCommand {
    private final UUID jobId;
    private final String objectKey;
    private final UUID uploaderId;
    private final MediaUsage usage;
    private final Instant createdAt;
    private final Instant updatedAt;
    private final String fileName;
    private final String contentType;
    private final Long fileSizeBytes;
    private final String checksumSha256;
    private final String idempotencyKey;

    public static CreateUploadJobCommand of(
        UUID jobId,
        String objectKey,
        UUID uploaderId,
        MediaUsage usage,
        Instant createdAt,
        Instant updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes
    ) {
        return of(
            jobId,
            objectKey,
            uploaderId,
            usage,
            createdAt,
            updatedAt,
            fileName,
            contentType,
            fileSizeBytes,
            null
        );
    }

    public static CreateUploadJobCommand of(
        UUID jobId,
        String objectKey,
        UUID uploaderId,
        MediaUsage usage,
        Instant createdAt,
        Instant updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes,
        String checksumSha256
    ) {
        return of(
            jobId,
            objectKey,
            uploaderId,
            usage,
            createdAt,
            updatedAt,
            fileName,
            contentType,
            fileSizeBytes,
            checksumSha256,
            null
        );
    }

    public static CreateUploadJobCommand of(
        UUID jobId,
        String objectKey,
        UUID uploaderId,
        MediaUsage usage,
        Instant createdAt,
        Instant updatedAt,
        String fileName,
        String contentType,
        Long fileSizeBytes,
        String checksumSha256,
        String idempotencyKey
    ) {
        return builder()
            .jobId(jobId)
            .objectKey(objectKey)
            .uploaderId(uploaderId)
            .usage(usage)
            .createdAt(createdAt)
            .updatedAt(updatedAt)
            .fileName(fileName)
            .contentType(contentType)
            .fileSizeBytes(fileSizeBytes)
            .checksumSha256(checksumSha256)
            .idempotencyKey(idempotencyKey)
            .build();
    }
}
