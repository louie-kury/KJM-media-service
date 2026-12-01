package com.louiekury.media.upload.application.model;

import com.louiekury.media.upload.application.UploadJobValidator;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class GetPreparedUploadJobsQuery {
    private final Instant cutoff;
    private final int limit;
    private final UploadJobCursor cursor;

    public static GetPreparedUploadJobsQuery of(Instant cutoff, int limit, UploadJobCursor cursor) {
        Objects.requireNonNull(cutoff, "cutoff");
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        Instant truncatedCutoff = cutoff.truncatedTo(ChronoUnit.MICROS);
        UploadJobValidator.validateTime(truncatedCutoff);
        return builder().cutoff(truncatedCutoff).limit(limit).cursor(cursor).build();
    }
}
