package com.louiekury.media.upload.application.uploadmedia;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadCommand;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadUseCase;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import com.louiekury.media.upload.application.port.out.UploadRequestPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobResult;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobUseCase;
import java.util.UUID;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class UploadMediaService implements UploadMediaUseCase {
    @NonNull
    private final CreatePreparedUploadUseCase preparedUpload;
    @NonNull
    private final RecoverUploadJobUseCase recovery;
    @NonNull
    private final UploadRequestPort requests;
    @NonNull
    private final PublishMediaPort media;

    @Override
    public UploadMediaResult uploadMedia(UploadMediaCommand command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "command is required");
        }
        UploadJobValidator.validateIdempotencyKey(command.getIdempotencyKey());
        UploadJobValidator.validateFileName(command.getFileName());
        UUID jobId;
        try {
            jobId = preparedUpload
                .createPreparedUpload(
                    CreatePreparedUploadCommand
                        .of(
                            command.getUploaderId(),
                            command.getUsage(),
                            command.getFileName(),
                            command.getContentType(),
                            command.getInput(),
                            command.getIdempotencyKey()
                        )
                )
                .getJobId();
        } catch (PreparedUploadException failure) {
            jobId = recoverUpload(failure);
        }
        return media.publishCompletedUpload(jobId);
    }

    private UUID recoverUpload(PreparedUploadException failure) {
        UUID jobId = failure.getJobId();
        if (failure.getErrorCode() == ErrorCode.STORAGE_REJECTED) {
            requests.recordStorageRejection(jobId);
        }
        RecoverUploadJobResult result;
        try {
            result = recovery.recoverUploadJob(jobId);
        } catch (RuntimeException recoveryFailure) {
            var unavailable = new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
            unavailable.addSuppressed(recoveryFailure);
            throw unavailable;
        }
        return switch (result.getStatus()) {
            case COMPLETED -> jobId;
            case STORAGE_REJECTED -> throw new BusinessException(ErrorCode.STORAGE_REJECTED, failure);
            default -> throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        };
    }
}
