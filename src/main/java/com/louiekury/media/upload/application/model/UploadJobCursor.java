package com.louiekury.media.upload.application.model;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.UploadJobValidator;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class UploadJobCursor {
    private final Instant updatedAt;
    private final UUID jobId;

    public static UploadJobCursor of(Instant updatedAt, UUID jobId) {
        if (jobId == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_QUERY, "jobId is required");
        }
        UploadJobValidator.validateTime(updatedAt, ErrorCode.INVALID_UPLOAD_QUERY);
        return builder().updatedAt(updatedAt).jobId(jobId).build();
    }
}
