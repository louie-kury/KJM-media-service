package com.louiekury.media.upload;

import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.shared.MediaUsage;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class UploadJobTest {
    private final UUID jobId = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
    private final UUID uploader = UUID.fromString("11112233-4455-6677-8899-aabbccddeeff");
    private final Instant time = Instant.parse("2026-11-29T12:00:00.123456Z");

    @Test void retainsAllPreparedFields() {
        var job = new UploadJob(jobId, "images/photo.jpg", uploader, MediaUsage.PET_PROFILE, time, time);
        assertEquals(jobId, job.getJobId());
        assertEquals("images/photo.jpg", job.getObjectKey());
        assertEquals(uploader, job.getUploaderId());
        assertEquals(MediaUsage.PET_PROFILE, job.getUsage());
        assertEquals(time, job.getCreatedAt());
        assertEquals(time, job.getUpdatedAt());
        assertEquals("PREPARED", job.getStatus());
    }

    @Test void acceptsMaximumUtf8KeyAndRejectsOverflowOrInvalidKeys() {
        assertDoesNotThrow(() -> job("가".repeat(341) + "a"));
        assertThrows(IllegalArgumentException.class, () -> job("가".repeat(342)));
        for (String invalid : new String[]{"", "   ", "x\nkey", "x\u0000key"})
            assertThrows(IllegalArgumentException.class, () -> job(invalid));
        assertThrows(RuntimeException.class, () -> job(null));
    }

    @Test void rejectsMissingRequiredFieldsAndSubMicrosecondTime() {
        assertThrows(RuntimeException.class, () -> validated(new UploadJob(null, "key", uploader, MediaUsage.PET_PROFILE, time, time)));
        assertThrows(RuntimeException.class, () -> validated(new UploadJob(jobId, "key", null, MediaUsage.PET_PROFILE, time, time)));
        assertThrows(RuntimeException.class, () -> validated(new UploadJob(jobId, "key", uploader, null, time, time)));
        assertThrows(RuntimeException.class, () -> validated(new UploadJob(jobId, "key", uploader, MediaUsage.PET_PROFILE, null, time)));
        assertThrows(RuntimeException.class, () -> validated(new UploadJob(jobId, "key", uploader, MediaUsage.PET_PROFILE, time, null)));
        assertThrows(IllegalArgumentException.class, () -> validated(new UploadJob(jobId, "key", uploader, MediaUsage.PET_PROFILE, time.plusNanos(1), time)));
    }

    private UploadJob validated(UploadJob job) { UploadJobValidator.validate(job); return job; }

    private UploadJob job(String key) {
        return validated(new UploadJob(jobId, key, uploader, MediaUsage.PET_PROFILE, time, time));
    }
}
