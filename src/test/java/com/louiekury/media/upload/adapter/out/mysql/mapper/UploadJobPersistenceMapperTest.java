package com.louiekury.media.upload.adapter.out.mysql.mapper;

import com.louiekury.media.upload.adapter.out.mysql.entity.UploadJobJpaEntity;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UploadJobPersistenceMapperTest {
    private final UploadJobPersistenceMapper mapper = new UploadJobPersistenceMapper();

    @Test
    @DisplayName("정상 다국어 키와 UTF-8로 저장한 대체 문자를 그대로 복원한다")
    void restoresValidUtf8() {
        String key = "미디어/東京/🐾/\uFFFD";
        assertEquals(key, mapper.toDomain(entity(key.getBytes(StandardCharsets.UTF_8))).getObjectKey());
    }

    @Test
    @DisplayName("잘못된 선두 바이트와 잘린 UTF-8 시퀀스는 디코딩 원인과 함께 복원에 실패한다")
    void rejectsMalformedUtf8() {
        for (byte[] invalid : new byte[][]{{(byte) 0xff}, {(byte) 0xe2, (byte) 0x82}}) {
            var error = assertThrows(IllegalStateException.class, () -> mapper.toDomain(entity(invalid)));
            assertInstanceOf(CharacterCodingException.class, error.getCause());
        }
    }

    private UploadJobJpaEntity entity(byte[] key) {
        var time = LocalDateTime.of(2026, 12, 1, 0, 0);
        return new UploadJobJpaEntity(
            new byte[16],
            key,
            new byte[16],
            "PET_PROFILE",
            "PREPARED",
            time,
            time,
            null,
            null,
            null
        );
    }
}
