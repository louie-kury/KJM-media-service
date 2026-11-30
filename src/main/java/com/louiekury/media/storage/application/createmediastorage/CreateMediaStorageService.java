package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.model.StoredObject;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.storage.application.port.out.CreateTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.DeleteTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.GetTemporaryMediaFileOutputPort;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationUseCase;
import com.louiekury.media.validation.application.model.ValidatedMedia;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

public class CreateMediaStorageService implements CreateMediaStorageUseCase {
    private final CreateMediaValidationUseCase validator;
    private final CreateMediaObjectPort storage;
    private final CreateTemporaryMediaFilePort createTemporaryFile;
    private final GetTemporaryMediaFileOutputPort getTemporaryFileOutput;
    private final DeleteTemporaryMediaFilePort deleteTemporaryFile;

    public CreateMediaStorageService(CreateMediaValidationUseCase validator, CreateMediaObjectPort storage,
                                     CreateTemporaryMediaFilePort createTemporaryFile,
                                     GetTemporaryMediaFileOutputPort getTemporaryFileOutput,
                                     DeleteTemporaryMediaFilePort deleteTemporaryFile) {
        this.validator = Objects.requireNonNull(validator);
        this.storage = Objects.requireNonNull(storage);
        this.createTemporaryFile = Objects.requireNonNull(createTemporaryFile);
        this.getTemporaryFileOutput = Objects.requireNonNull(getTemporaryFileOutput);
        this.deleteTemporaryFile = Objects.requireNonNull(deleteTemporaryFile);
    }

    /** 입력 스트림은 호출자가 닫습니다. */
    public StoredObject createMediaStorage(MediaUsage usage, String filename, String contentType,
                                           InputStream input, String key) {
        return createMediaStorage(usage, filename, contentType, input, key, validated -> {});
    }

    /** 검사가 끝난 임시 파일을 전송합니다. beforePut이 실패하면 PUT을 건너뛰고 임시 파일을 정리합니다. */
    public StoredObject createMediaStorage(MediaUsage usage, String filename, String contentType,
                                           InputStream input, String key, Consumer<ValidatedMedia> beforePut) {
        Objects.requireNonNull(beforePut);
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key is required");
        }
        Path file;
        try {
            file = createTemporaryFile.createTemporaryMediaFile();
        } catch (IOException error) {
            throw new StorageException(StorageFailure.TEMPORARY_FILE_ERROR, key, error);
        }
        StoredObject result = null;
        RuntimeException failure = null;
        try {
            ValidatedMedia validated;
            try (OutputStream output = getTemporaryFileOutput.getTemporaryMediaFileOutput(file)) {
                validated = validator.createMediaValidation(usage, filename, contentType, input, output);
            } catch (IOException error) {
                throw new StorageException(StorageFailure.TEMPORARY_FILE_ERROR, key, error);
            }
            beforePut.accept(validated);
            storage.createMediaObject(key, file, validated.getType(), validated.getSize());
            result = StoredObject.of(key, validated.getType(), validated.getSize());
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
}
