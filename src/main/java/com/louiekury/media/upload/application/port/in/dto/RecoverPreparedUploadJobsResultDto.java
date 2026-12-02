package com.louiekury.media.upload.application.port.in.dto;

import com.louiekury.media.upload.application.model.UploadJobCursor;
import java.util.List;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class RecoverPreparedUploadJobsResultDto {
    private final List<RecoverUploadJobResultDto> results;
    private final UploadJobCursor nextCursor;
}
