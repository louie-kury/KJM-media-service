package com.louiekury.media.upload.adapter.out.mysql.mapper;

import com.louiekury.media.upload.adapter.out.mysql.entity.UploadRecoveryCheckpointEntity;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceMapper;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.model.UploadRecoveryCheckpoint;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

public class UploadRecoveryCheckpointMapper {
    private final UploadJobPersistenceMapper jobs;

    public UploadRecoveryCheckpointMapper(UploadJobPersistenceMapper jobs) {
        this.jobs = jobs;
    }

    public UploadRecoveryCheckpoint toModel(UploadRecoveryCheckpointEntity entity) {
        LocalDateTime cursorTime = entity.getCursorUpdatedAt();
        byte[] cursorJobId = entity.getCursorJobId();
        if ((cursorTime == null) != (cursorJobId == null)) {
            throw new IllegalStateException("Recovery checkpoint has an incomplete cursor");
        }
        UploadJobCursor cursor = cursorTime == null
            ? null
            : UploadJobCursor.of(cursorTime.toInstant(ZoneOffset.UTC), jobs.toUuid(cursorJobId));
        Instant cutoff = entity.getCutoffAt() == null ? null : entity.getCutoffAt().toInstant(ZoneOffset.UTC);
        return new UploadRecoveryCheckpoint(entity.getVersion(), cutoff, cursor);
    }

    public LocalDateTime toUtcDateTime(Instant time) {
        return time == null ? null : LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }

    public LocalDateTime toCursorDateTime(UploadJobCursor cursor) {
        return cursor == null ? null : toUtcDateTime(cursor.getUpdatedAt());
    }

    public byte[] toCursorJobId(UploadJobCursor cursor) {
        return cursor == null ? null : jobs.toBytes(cursor.getJobId());
    }
}
