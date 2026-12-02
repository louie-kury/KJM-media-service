package com.louiekury.media.upload.application.port.in.dto;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class GetPreparedUploadJobsRequestDto {
    private final Instant cutoff;
    private final int limit;
    private final UploadJobCursor cursor;

    public static GetPreparedUploadJobsRequestDto of(Instant cutoff, int limit, UploadJobCursor cursor) {
        if (cutoff == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_QUERY, "cutoff is required");
        }
        if (limit < 1 || limit > 100) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_QUERY, "limit must be between 1 and 100");
        }
        Instant truncatedCutoff = cutoff.truncatedTo(ChronoUnit.MICROS);
        UploadJobValidator.validateTime(truncatedCutoff, ErrorCode.INVALID_UPLOAD_QUERY);
        return builder().cutoff(truncatedCutoff).limit(limit).cursor(cursor).build();
    }
}
