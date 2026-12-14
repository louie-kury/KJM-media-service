package com.louiekury.media.upload.adapter.in.web.vo;

import jakarta.validation.Validation;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyncPostAttachmentsRequestVoTest {
    private static final String UPLOADER_ID = "11111111-1111-4111-8111-111111111111";
    private static final String MEDIA_ID = "aaaabbbb-cccc-4ddd-8eee-000000000001";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    @DisplayName("대소문자 표현이 달라도 같은 UUID는 요청 VO 검증에서 거절한다")
    void rejectsDuplicateMediaIdsIgnoringCase() {
        String mediaIds = "[\"%s\",\"%s\"]".formatted(MEDIA_ID, MEDIA_ID.toUpperCase(Locale.ROOT));

        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            assertFalse(validatorFactory.getValidator().validate(requestWith(mediaIds)).isEmpty());
        }
    }

    @Test
    @DisplayName("빈 목록과 서로 다른 UUID는 허용하고 null 목록과 원소는 거절한다")
    void distinguishesMissingAndValidMediaLists() {
        String distinctIds = "[\"%s\",\"aaaabbbb-cccc-4ddd-8eee-000000000002\"]".formatted(MEDIA_ID);

        try (var validatorFactory = Validation.buildDefaultValidatorFactory()) {
            var validator = validatorFactory.getValidator();
            assertTrue(validator.validate(requestWith("[]")).isEmpty());
            assertTrue(validator.validate(requestWith(distinctIds)).isEmpty());
            assertFalse(validator.validate(requestWith("null")).isEmpty());
            assertFalse(validator.validate(requestWith("[null]")).isEmpty());
        }
    }

    private static SyncPostAttachmentsRequestVo requestWith(String mediaIds) {
        return JSON
            .readValue(
                "{\"uploaderId\":\"%s\",\"mediaIds\":%s}".formatted(UPLOADER_ID, mediaIds),
                SyncPostAttachmentsRequestVo.class
            );
    }
}
