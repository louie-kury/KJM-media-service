package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.port.in.command.CreatePreparedUploadUseCase;
import com.louiekury.media.upload.application.port.in.command.RecoverUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import com.louiekury.media.upload.application.port.out.UploadRequestPort;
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
    public UploadMediaResultDto uploadMedia(UploadMediaRequestDto command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "command is required");
        }
        UploadJobValidator.validateIdempotencyKey(command.getIdempotencyKey());
        UploadJobValidator.validateFileName(command.getFileName());
        UUID jobId;
        try {
            jobId = preparedUpload
                .createPreparedUpload(
                    CreatePreparedUploadRequestDto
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
        RecoverUploadJobResultDto result;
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
