package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageRequestDto;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.storage.application.port.out.CreateTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.DeleteTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.GetMediaObjectMetadataPort;
import com.louiekury.media.storage.application.port.out.GetTemporaryMediaFileOutputPort;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationUseCase;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationRequestDto;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationResultDto;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class CreateMediaStorageService implements CreateMediaStorageUseCase {
    private static final Logger LOG = LoggerFactory.getLogger(CreateMediaStorageService.class);

    private final CreateMediaValidationUseCase validator;
    private final CreateMediaObjectPort storage;
    private final GetMediaObjectMetadataPort metadata;
    private final CreateTemporaryMediaFilePort createTemporaryFile;
    private final GetTemporaryMediaFileOutputPort getTemporaryFileOutput;
    private final DeleteTemporaryMediaFilePort deleteTemporaryFile;

    public CreateMediaStorageService(
        CreateMediaValidationUseCase validator,
        CreateMediaObjectPort storage,
        GetMediaObjectMetadataPort metadata,
        CreateTemporaryMediaFilePort createTemporaryFile,
        GetTemporaryMediaFileOutputPort getTemporaryFileOutput,
        DeleteTemporaryMediaFilePort deleteTemporaryFile
    ) {
        this.validator = Objects.requireNonNull(validator);
        this.storage = Objects.requireNonNull(storage);
        this.metadata = Objects.requireNonNull(metadata);
        this.createTemporaryFile = Objects.requireNonNull(createTemporaryFile);
        this.getTemporaryFileOutput = Objects.requireNonNull(getTemporaryFileOutput);
        this.deleteTemporaryFile = Objects.requireNonNull(deleteTemporaryFile);
    }

    /** 입력 스트림은 호출자가 닫습니다. */
    @Override
    public CreateMediaStorageResultDto createMediaStorage(CreateMediaStorageRequestDto command) {
        return createMediaStorage(command, validated -> {
        });
    }

    @Override
    public CreateMediaStorageResultDto createMediaStorageForPublication(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut
    ) {
        return createForPublication(command, beforePut, Publication.DIRECT);
    }

    @Override
    public CreateMediaStorageResultDto createMultipartMediaStorageForPublication(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut
    ) {
        return createForPublication(command, beforePut, Publication.MULTIPART);
    }

    private CreateMediaStorageResultDto createForPublication(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut,
        Publication publication
    ) {
        try {
            return createMediaStorage(command, beforePut, publication);
        } catch (StoredCleanupException failure) {
            LOG.warn("Temporary upload file cleanup failed after storage was confirmed", failure);
            return failure.getStorageResult();
        }
    }

    /** 검사가 끝난 임시 파일을 전송합니다. beforePut이 실패하면 PUT을 건너뛰고 임시 파일을 정리합니다. */
    @Override
    public CreateMediaStorageResultDto createMediaStorage(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut
    ) {
        return createMediaStorage(command, beforePut, Publication.NONE);
    }

    private CreateMediaStorageResultDto createMediaStorage(
        CreateMediaStorageRequestDto command,
        Consumer<CreateMediaStorageResultDto> beforePut,
        Publication publication
    ) {
        Objects.requireNonNull(beforePut);
        if (command == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "command is required");
        }
        String key = command.getKey();
        if (key == null || key.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "key is required");
        }
        MessageDigest digest = sha256();
        Path file;
        try {
            file = createTemporaryFile.createTemporaryMediaFile();
        } catch (IOException error) {
            throw new StorageException(StorageFailure.TEMPORARY_FILE_ERROR, key, error);
        }
        CreateMediaStorageResultDto result = null;
        RuntimeException failure = null;
        try {
            CreateMediaValidationResultDto validated;
            try (OutputStream output = new DigestOutputStream(
                getTemporaryFileOutput.getTemporaryMediaFileOutput(file),
                digest
            )) {
                validated = validator
                    .createMediaValidation(
                        CreateMediaValidationRequestDto
                            .of(
                                command.getUsage(),
                                command.getFileName(),
                                command.getContentType(),
                                command.getInput(),
                                output
                            )
                    );
            } catch (IOException error) {
                throw new StorageException(StorageFailure.TEMPORARY_FILE_ERROR, key, error);
            }
            String checksum = Base64.getEncoder().encodeToString(digest.digest());
            var prepared = CreateMediaStorageResultDto.of(key, validated.getType(), validated.getSizeBytes(), checksum);
            beforePut.accept(prepared);
            storeForPublication(command, file, prepared, publication);
            result = prepared;
        } catch (RuntimeException error) {
            failure = error;
        }
        try {
            deleteTemporaryFile.deleteTemporaryMediaFile(file);
        } catch (IOException error) {
            if (failure != null) {
                failure.addSuppressed(error);
            } else {
                throw new StoredCleanupException(result, error);
            }
        }
        if (failure != null) {
            throw failure;
        }
        return result;
    }

    private void storeForPublication(
        CreateMediaStorageRequestDto command,
        Path file,
        CreateMediaStorageResultDto prepared,
        Publication publication
    ) {
        String requestSha256 = publication == Publication.MULTIPART
            ? publicationRequestSha256(command, prepared)
            : null;
        String key = prepared.getKey();
        String checksum = prepared.getChecksumSha256();
        try {
            if (requestSha256 == null) {
                storage.createMediaObject(key, file, prepared.getType(), prepared.getSizeBytes(), checksum);
            } else {
                storage
                    .createMediaObject(key, file, prepared.getType(), prepared.getSizeBytes(), checksum, requestSha256);
            }
        } catch (StorageException conflict) {
            if (publication == Publication.NONE || (conflict.getFailure() != StorageFailure.KEY_CONFLICT
                && conflict.getFailure() != StorageFailure.STORAGE_CONCURRENT_CONFLICT)) {
                throw conflict;
            }
            confirmExistingPublication(prepared, requestSha256, conflict);
        }
    }

    private void confirmExistingPublication(
        CreateMediaStorageResultDto expected,
        String requestSha256,
        StorageException conflict
    ) {
        ObservedObject existing;
        try {
            existing = metadata.getMediaObjectMetadata(expected.getKey()).orElse(null);
        } catch (StorageException readFailure) {
            if (readFailure != conflict) {
                conflict.addSuppressed(readFailure);
            }
            throw conflict;
        }
        if (existing == null || !expected.getKey().equals(existing.getKey())
            || !"FULL_OBJECT".equals(existing.getChecksumType()) || !isSha256(existing.getChecksumSha256())
            || existing.getSizeBytes() <= 0 || existing.getContentType() == null
            || existing.getContentType().isBlank()) {
            throw conflict;
        }
        if (requestSha256 != null) {
            String existingRequest = existing.getPublicationRequestSha256();
            if (!isSha256(existingRequest)) {
                throw conflict;
            }
            if (!requestSha256.equals(existingRequest)) {
                throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT, conflict);
            }
        }
        if (existing.getSizeBytes() != expected.getSizeBytes()
            || !expected.getType().getMimeType().equals(existing.getContentType())
            || !expected.getChecksumSha256().equals(existing.getChecksumSha256())) {
            throw conflict;
        }
    }

    private static String publicationRequestSha256(
        CreateMediaStorageRequestDto command,
        CreateMediaStorageResultDto validated
    ) {
        // The filename is last so its contents cannot change the framing of the fixed fields.
        String request = String
            .join(
                "\0",
                command.getUsage().name(),
                validated.getType().getMimeType(),
                Long.toString(validated.getSizeBytes()),
                validated.getChecksumSha256(),
                command.getFileName()
            );
        return Base64.getEncoder().encodeToString(sha256().digest(request.getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean isSha256(String value) {
        if (value == null || value.length() != 44) {
            return false;
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(value);
            return bytes.length == 32 && Base64.getEncoder().encodeToString(bytes).equals(value);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private enum Publication {
        NONE,
        DIRECT,
        MULTIPART
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("Missing required SHA-256 algorithm", error);
        }
    }
}
