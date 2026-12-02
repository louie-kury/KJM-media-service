package com.louiekury.media.validation.application.createmediavalidation;

import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationRequestDto;
import com.louiekury.media.validation.application.port.out.GetMediaContentTypePort;
import com.louiekury.media.validation.application.service.MediaValidationException;
import com.louiekury.media.validation.domain.ValidationFailure;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CreateMediaValidationServiceTest {
    private static final int PNG_LIMIT_BYTES = 10_000_000;

    @Test
    @DisplayName("판별된 PNG가 선언 유형과 일치하면 원본 바이트를 출력하고 실제 크기를 반환한다")
    void stagesBytesWhenDetectedTypeMatches() {
        CreateMediaValidationUseCase validation = withDetectedType(MediaType.PNG);
        byte[] bytes = {1, 2, 3};
        var output = new ByteArrayOutputStream();

        var result = validation
            .createMediaValidation(
                CreateMediaValidationRequestDto
                    .of(MediaUsage.POST_ATTACHMENT, "sample.png", "image/png", new ByteArrayInputStream(bytes), output)
            );

        assertEquals(MediaType.PNG, result.getType());
        assertEquals(bytes.length, result.getSizeBytes());
        assertArrayEquals(bytes, output.toByteArray());
    }

    @Test
    @DisplayName("PNG 크기가 상한과 같으면 허용하고 한 바이트 초과하면 크기 오류를 반환한다")
    void enforcesImageSizeBoundary() {
        CreateMediaValidationUseCase validation = withDetectedType(MediaType.PNG);
        byte[] bytes = new byte[PNG_LIMIT_BYTES + 1];

        var result = validation
            .createMediaValidation(
                CreateMediaValidationRequestDto
                    .of(
                        MediaUsage.POST_ATTACHMENT,
                        "sample.png",
                        "image/png",
                        new ByteArrayInputStream(bytes, 0, PNG_LIMIT_BYTES),
                        OutputStream.nullOutputStream()
                    )
            );
        assertEquals(PNG_LIMIT_BYTES, result.getSizeBytes());

        var error = assertThrows(
            MediaValidationException.class,
            () -> validation
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(
                            MediaUsage.POST_ATTACHMENT,
                            "sample.png",
                            "image/png",
                            new ByteArrayInputStream(bytes),
                            OutputStream.nullOutputStream()
                        )
                )
        );
        assertEquals(ValidationFailure.FILE_TOO_LARGE, error.getReason());
    }

    @Test
    @DisplayName("PNG로 선언한 파일이 JPEG로 판별되면 출력 없이 유형 불일치로 거부한다")
    void rejectsMismatchedTypeBeforeStaging() {
        CreateMediaValidationUseCase validation = withDetectedType(MediaType.JPEG);
        var output = new ByteArrayOutputStream();

        var error = assertThrows(
            MediaValidationException.class,
            () -> validation
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(
                            MediaUsage.POST_ATTACHMENT,
                            "sample.png",
                            "image/png",
                            new ByteArrayInputStream(new byte[]{1}),
                            output
                        )
                )
        );

        assertEquals(ValidationFailure.TYPE_MISMATCH, error.getReason());
        assertEquals(0, output.size());
    }

    private static CreateMediaValidationUseCase withDetectedType(MediaType type) {
        return new CreateMediaValidationService(new GetMediaContentTypePort() {
            @Override
            public Optional<MediaType> getMediaContentType(byte[] prefix, int length) {
                return Optional.of(type);
            }

            @Override
            public Mp4Scanner createMp4Scanner() {
                throw new AssertionError("이미지 검증에서는 MP4 스캐너를 사용하지 않습니다");
            }
        });
    }
}
