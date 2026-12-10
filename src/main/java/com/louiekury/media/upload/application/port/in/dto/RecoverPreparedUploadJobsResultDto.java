package com.louiekury.media.upload.application.port.in.dto;

import com.louiekury.media.upload.application.model.UploadJobCursor;
import java.time.Instant;
import java.util.List;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class RecoverPreparedUploadJobsResultDto {
    private final List<JobResultDto> results;
    private final UploadJobCursor nextCursor;

    @Getter
    @RequiredArgsConstructor
    public static final class JobResultDto {
        private final RecoverUploadJobResultDto result;
        private final Instant startedAt;
    }
}
