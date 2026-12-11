package com.louiekury.media.validation.application.createmediavalidation;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationRequestDto;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationResultDto;
import com.louiekury.media.validation.application.port.out.GetMediaContentTypePort;
import com.louiekury.media.validation.application.service.MediaValidationException;
import com.louiekury.media.validation.domain.ValidationFailure;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** 성공 전 출력은 임시 데이터이며 호출자가 실패 시 폐기하고 스트림을 닫습니다. */
@Service
public class CreateMediaValidationService implements CreateMediaValidationUseCase {
    private final GetMediaContentTypePort detector;

    public CreateMediaValidationService(GetMediaContentTypePort detector) {
        this.detector = Objects.requireNonNull(detector);
    }

    @Override
    public CreateMediaValidationResultDto createMediaValidation(CreateMediaValidationRequestDto command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT, "command is required");
        }
        MediaUsage usage = command.getUsage();
        if (usage == null) {
            throw new MediaValidationException(ValidationFailure.UNSUPPORTED_USAGE);
        }
        MediaType filenameType = MediaType.fromFilename(command.getFileName());
        MediaType declaredType = MediaType.fromContentType(command.getContentType());
        if (filenameType == null || declaredType == null) {
            throw new MediaValidationException(ValidationFailure.UNSUPPORTED_TYPE);
        }
        if (filenameType != declaredType) {
            throw new MediaValidationException(ValidationFailure.TYPE_MISMATCH);
        }
        if (!usage.allows(filenameType)) {
            throw new MediaValidationException(ValidationFailure.UNSUPPORTED_TYPE);
        }
        InputStream input = command.getInput();
        if (input == null) {
            throw new MediaValidationException(ValidationFailure.READ_ERROR);
        }
        OutputStream stagedOutput = command.getStagedOutput();
        if (stagedOutput == null) {
            throw new MediaValidationException(ValidationFailure.WRITE_ERROR);
        }

        byte[] prefix = new byte[4096];
        int length = 0;
        boolean eof = false;
        while (length < prefix.length) {
            int count = read(input, prefix, length, prefix.length - length);
            if (count < 0) {
                eof = true;
                break;
            }
            length += count;
        }
        if (length == 0) {
            throw new MediaValidationException(ValidationFailure.EMPTY_FILE);
        }
        Optional<MediaType> actualType = detector.getMediaContentType(prefix, length);
        if (actualType.isPresent() && actualType.get() != filenameType) {
            throw new MediaValidationException(ValidationFailure.TYPE_MISMATCH);
        }
        GetMediaContentTypePort.Mp4Scanner mp4 = filenameType == MediaType.MP4 ? detector.createMp4Scanner() : null;
        if (mp4 == null && actualType.isEmpty()) {
            throw new MediaValidationException(ValidationFailure.UNKNOWN_CONTENT);
        }
        if (mp4 != null) {
            mp4.accept(prefix, length);
            if (mp4.rejected()) {
                throw new MediaValidationException(ValidationFailure.UNKNOWN_CONTENT);
            }
        }

        long sizeBytes = length;
        write(stagedOutput, prefix, length);
        byte[] buffer = new byte[8192];
        while (!eof) {
            int readLimit = (int) Math.min(buffer.length, filenameType.getMaxBytes() + 1 - sizeBytes);
            int count = read(input, buffer, 0, readLimit);
            if (count < 0) {
                break;
            }
            sizeBytes += count;
            if (sizeBytes > filenameType.getMaxBytes()) {
                throw new MediaValidationException(ValidationFailure.FILE_TOO_LARGE);
            }
            if (mp4 != null) {
                mp4.accept(buffer, count);
                if (mp4.rejected()) {
                    throw new MediaValidationException(ValidationFailure.UNKNOWN_CONTENT);
                }
            }
            write(stagedOutput, buffer, count);
        }
        if (mp4 != null && mp4.result().isEmpty()) {
            throw new MediaValidationException(ValidationFailure.UNKNOWN_CONTENT);
        }
        return CreateMediaValidationResultDto.of(filenameType, sizeBytes);
    }

    private static int read(InputStream input, byte[] buffer, int offset, int length) {
        try {
            int count = input.read(buffer, offset, length);
            if (count == 0) {
                int one = input.read();
                if (one < 0) {
                    return -1;
                }
                buffer[offset] = (byte) one;
                return 1;
            }
            return count;
        } catch (IOException error) {
            throw new MediaValidationException(ValidationFailure.READ_ERROR, error);
        }
    }

    private static void write(OutputStream output, byte[] buffer, int count) {
        try {
            output.write(buffer, 0, count);
        } catch (IOException error) {
            throw new MediaValidationException(ValidationFailure.WRITE_ERROR, error);
        }
    }
}
