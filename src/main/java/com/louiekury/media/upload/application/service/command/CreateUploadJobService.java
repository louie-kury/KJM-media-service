package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.port.in.command.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;
import com.louiekury.media.upload.application.port.out.CreateUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CreateUploadJobService implements CreateUploadJobUseCase {
    @NonNull
    private final CreateUploadJobPort port;

    @Override
    public void createUploadJob(CreateUploadJobRequestDto command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "command is required");
        }
        UploadJob job = new UploadJob(
            command.getJobId(),
            command.getObjectKey(),
            command.getUploaderId(),
            command.getUsage(),
            command.getCreatedAt(),
            command.getUpdatedAt(),
            command.getFileName(),
            command.getContentType(),
            command.getFileSizeBytes(),
            command.getChecksumSha256(),
            UploadJob.PREPARED,
            command.getIdempotencyKey(),
            false
        );
        UploadJobValidator.validate(job);
        port.createUploadJob(job);
    }
}
