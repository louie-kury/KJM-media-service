package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.storage.application.port.out.CreateTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.DeleteTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.GetTemporaryMediaFileOutputPort;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationCommand;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationResult;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationUseCase;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Objects;
import java.util.function.Consumer;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public class CreateMediaStorageService implements CreateMediaStorageUseCase {
    @NonNull
    private final CreateMediaValidationUseCase validator;
    @NonNull
    private final CreateMediaObjectPort storage;
    @NonNull
    private final CreateTemporaryMediaFilePort createTemporaryFile;
    @NonNull
    private final GetTemporaryMediaFileOutputPort getTemporaryFileOutput;
    @NonNull
    private final DeleteTemporaryMediaFilePort deleteTemporaryFile;

    /** 입력 스트림은 호출자가 닫습니다. */
    @Override
    public CreateMediaStorageResult createMediaStorage(CreateMediaStorageCommand command) {
        return createMediaStorage(command, validated -> {
        });
    }

    /** 검사가 끝난 임시 파일을 전송합니다. beforePut이 실패하면 PUT을 건너뛰고 임시 파일을 정리합니다. */
    @Override
    public CreateMediaStorageResult createMediaStorage(
        CreateMediaStorageCommand command,
        Consumer<CreateMediaStorageResult> beforePut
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
        CreateMediaStorageResult result = null;
        RuntimeException failure = null;
        try {
            CreateMediaValidationResult validated;
            try (OutputStream output = new DigestOutputStream(
                getTemporaryFileOutput.getTemporaryMediaFileOutput(file),
                digest
            )) {
                validated = validator
                    .createMediaValidation(
                        CreateMediaValidationCommand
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
            var prepared = CreateMediaStorageResult.of(key, validated.getType(), validated.getSizeBytes(), checksum);
            beforePut.accept(prepared);
            storage.createMediaObject(key, file, prepared.getType(), prepared.getSizeBytes(), checksum);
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

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("Missing required SHA-256 algorithm", error);
        }
    }
}
