package com.louiekury.media.upload.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.louiekury.media.shared.MediaUsage;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UploadJobTest {
    private final UUID jobId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
    private final UUID uploader = UUID.fromString("11112233-4455-6677-8899-aabbccddeeff");
    private final Instant time = Instant.parse("2026-11-29T12:00:00.123456Z");

    @Test
    @DisplayName("준비 기록을 생성하면 작업 ID와 입력값 및 준비 상태가 유지된다")
    void retainsAllPreparedFields() {
        var job = new UploadJob(jobId, "images/photo.jpg", uploader, MediaUsage.PET_PROFILE, time, time);
        assertEquals(jobId, job.getJobId());
        assertEquals("images/photo.jpg", job.getObjectKey());
        assertEquals(uploader, job.getUploaderId());
        assertEquals(MediaUsage.PET_PROFILE, job.getUsage());
        assertEquals(time, job.getCreatedAt());
        assertEquals(time, job.getUpdatedAt());
        assertEquals("PREPARED", job.getStatus());
    }
}
