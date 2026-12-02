package com.louiekury.media.upload.application.recoveruploadjob;

import com.louiekury.media.upload.application.model.UploadJobCursor;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RecoverPreparedUploadJobsResult {
    private final List<RecoverUploadJobResult> results;
    private final UploadJobCursor nextCursor;
}
