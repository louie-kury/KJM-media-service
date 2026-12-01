package com.louiekury.media.upload.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class UploadJobValidatorTest {
    private final UUID jobId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
    private final UUID uploader = UUID.fromString("11112233-4455-6677-8899-aabbccddeeff");
    private final Instant time = Instant.parse("2026-11-29T12:00:00.123456Z");

    @Test
    @DisplayName("객체 키가 UTF-8 최대 길이면 허용하고 길이 초과나 잘못된 문자는 거부한다")
    void acceptsMaximumUtf8KeyAndRejectsOverflowOrInvalidKeys() {
        assertDoesNotThrow(() -> job("가".repeat(341) + "a"));
        assertInvalidInput(() -> job("가".repeat(342)));
        for (String invalid : new String[]{"", "   ", "x\nkey", "x\u0000key"}) {
            assertInvalidInput(() -> job(invalid));
        }
        assertInvalidInput(() -> job(null));
    }

    @Test
    @DisplayName("필수값이 없거나 시각에 마이크로초 미만 값이 있으면 거부한다")
    void rejectsMissingRequiredFieldsAndSubMicrosecondTime() {
        assertInvalidInput(() -> validated(new UploadJob(null, "key", uploader, MediaUsage.PET_PROFILE, time, time)));
        assertInvalidInput(() -> validated(new UploadJob(jobId, "key", null, MediaUsage.PET_PROFILE, time, time)));
        assertInvalidInput(() -> validated(new UploadJob(jobId, "key", uploader, null, time, time)));
        assertInvalidInput(() -> validated(new UploadJob(jobId, "key", uploader, MediaUsage.PET_PROFILE, null, time)));
        assertInvalidInput(() -> validated(new UploadJob(jobId, "key", uploader, MediaUsage.PET_PROFILE, time, null)));
        assertInvalidInput(
            () -> validated(new UploadJob(jobId, "key", uploader, MediaUsage.PET_PROFILE, time.plusNanos(1), time))
        );
    }

    private static void assertInvalidInput(Executable action) {
        assertEquals(ErrorCode.INVALID_UPLOAD_INPUT, assertThrows(BusinessException.class, action).getErrorCode());
    }

    private UploadJob validated(UploadJob job) {
        UploadJobValidator.validate(job);
        return job;
    }

    private UploadJob job(String key) {
        return validated(new UploadJob(jobId, key, uploader, MediaUsage.PET_PROFILE, time, time));
    }
}
