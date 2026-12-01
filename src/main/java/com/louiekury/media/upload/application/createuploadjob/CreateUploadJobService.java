package com.louiekury.media.upload.application.createuploadjob;

import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.port.out.CreateUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.util.Objects;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RequiredArgsConstructor
public class CreateUploadJobService implements CreateUploadJobUseCase {
    @NonNull
    private final CreateUploadJobPort port;

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void createUploadJob(CreateUploadJobCommand command) {
        Objects.requireNonNull(command, "command");
        UploadJob job = new UploadJob(command.getJobId(), command.getObjectKey(), command.getUploaderId(),
                command.getUsage(), command.getCreatedAt(), command.getUpdatedAt(), command.getFileName(),
                command.getContentType(), command.getFileSizeBytes());
        UploadJobValidator.validate(job);
        port.createUploadJob(job);
    }
}
