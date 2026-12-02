package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.adapter.out.mysql.mapper.UploadRecoveryCheckpointMapper;
import com.louiekury.media.upload.adapter.out.mysql.repository.UploadRecoveryCheckpointRepository;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.model.UploadRecoveryCheckpoint;
import com.louiekury.media.upload.application.port.out.UploadRecoveryCheckpointPort;
import java.time.Instant;
import org.springframework.transaction.annotation.Transactional;

public class UploadRecoveryCheckpointAdapter implements UploadRecoveryCheckpointPort {
    private static final int CHECKPOINT_ID = 1;

    private final UploadRecoveryCheckpointRepository repository;
    private final UploadRecoveryCheckpointMapper mapper;

    public UploadRecoveryCheckpointAdapter(
        UploadRecoveryCheckpointRepository repository,
        UploadRecoveryCheckpointMapper mapper
    ) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    @Transactional(readOnly = true)
    public UploadRecoveryCheckpoint load() {
        return repository
            .findById(CHECKPOINT_ID)
            .map(mapper::toModel)
            .orElseThrow(() -> new IllegalStateException("Upload recovery checkpoint is missing"));
    }

    @Override
    @Transactional
    public boolean save(UploadRecoveryCheckpoint expected, Instant cutoff, UploadJobCursor cursor) {
        return repository
            .updatePosition(
                CHECKPOINT_ID,
                expected.getVersion(),
                mapper.toUtcDateTime(cutoff),
                mapper.toCursorDateTime(cursor),
                mapper.toCursorJobId(cursor)
            ) == 1;
    }
}
