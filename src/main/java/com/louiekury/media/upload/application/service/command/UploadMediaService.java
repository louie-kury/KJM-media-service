package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageRequestDto;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.model.MediaKeyPrefix;
import com.louiekury.media.upload.application.model.MultipartUploadResult;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class UploadMediaService implements UploadMediaUseCase {
    private final CreateMediaStorageUseCase storage;
    private final PublishMediaPort media;
    private final String keyPrefix;

    public UploadMediaService(CreateMediaStorageUseCase storage, PublishMediaPort media, MediaKeyPrefix keyPrefix) {
        this.storage = storage;
        this.media = media;
        this.keyPrefix = keyPrefix.getValue();
        UploadJobValidator.validateObjectKey(this.keyPrefix + "0".repeat(32));
    }

    @Override
    public UploadMediaResultDto uploadMedia(UploadMediaRequestDto request) {
        if (request == null || request.getUploaderId() == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        UploadJobValidator.validateIdempotencyKey(request.getIdempotencyKey());
        UploadJobValidator.validateFileName(request.getFileName());
        var storageRequest = CreateMediaStorageRequestDto
            .of(
                request.getUsage(),
                request.getFileName(),
                request.getContentType(),
                request.getInput(),
                keyPrefix + requestKey(request)
            );

        CreateMediaStorageResultDto stored;
        var transfer = new Transfer(request);
        try {
            stored = storage.createMultipartMediaStorageForPublication(storageRequest, transfer::beforePut);
        } catch (AlreadyPublished replay) {
            return replay.detail;
        } catch (BusinessException failure) {
            if (transfer.snapshot != null && isCompetingWrite(failure)) {
                return media
                    .findMultipartUpload(request.getUploaderId(), request.getIdempotencyKey())
                    .map(existing -> requireSameContent(request, transfer.snapshot, existing))
                    .orElseThrow(() -> failure);
            }
            throw failure;
        }
        return requireSameContent(request, stored, media.publishMultipartUpload(request, stored));
    }

    private static boolean isCompetingWrite(BusinessException failure) {
        return failure.getErrorCode() == ErrorCode.STORAGE_KEY_CONFLICT
            || failure.getErrorCode() == ErrorCode.STORAGE_CONCURRENT_CONFLICT;
    }

    private static UploadMediaResultDto requireSameContent(
        UploadMediaRequestDto request,
        CreateMediaStorageResultDto snapshot,
        MultipartUploadResult published
    ) {
        var detail = published.getDetail();
        if (request.getUsage() != detail.getUsage() || !request.getFileName().equals(detail.getFileName())
            || !snapshot.getType().getMimeType().equals(detail.getContentType())
            || snapshot.getSizeBytes() != detail.getFileSizeBytes()
            || !Objects.equals(snapshot.getChecksumSha256(), published.getChecksumSha256())) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
        }
        return detail;
    }

    private static String requestKey(UploadMediaRequestDto request) {
        String identity = request.getUploaderId() + ":" + request.getIdempotencyKey();
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(identity.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(hash, 0, 16);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("Missing required SHA-256 algorithm", error);
        }
    }

    private class Transfer {
        private final UploadMediaRequestDto request;
        private CreateMediaStorageResultDto snapshot;

        private Transfer(UploadMediaRequestDto request) {
            this.request = request;
        }

        private void beforePut(CreateMediaStorageResultDto validated) {
            snapshot = validated;
            if (validated.getChecksumSha256() == null) {
                throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "checksumSha256 is required");
            }
            media.findMultipartUpload(request.getUploaderId(), request.getIdempotencyKey()).ifPresent(existing -> {
                // Storage owns the temporary file and skips PUT when its validation callback stops.
                throw new AlreadyPublished(requireSameContent(request, validated, existing));
            });
        }
    }

    private static class AlreadyPublished extends RuntimeException {
        private final UploadMediaResultDto detail;

        private AlreadyPublished(UploadMediaResultDto detail) {
            this.detail = detail;
        }
    }
}
