package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

final class RecoveryFixture {
    static final Instant PREPARED_AT = Instant.parse("2026-12-01T09:00:00.123456Z");
    static final Instant COMPLETED_AT = PREPARED_AT.plusSeconds(30);
    static final Clock RECOVERY_CLOCK = Clock.fixed(PREPARED_AT, ZoneOffset.UTC);
    static final String SHA256 = "TEtqO+ExSrhhOL70MU3eAi5gCWDYaJosj4YxgC0g2rY=";
    static final String OTHER_SHA256 = "A5BYxvLAy0ksUzsKTRTvd8wPeKvMztUofYShogEc+4E=";

    private RecoveryFixture() {
    }

    static UploadJob job(String key, String checksum) {
        return new UploadJob(
            UUID.randomUUID(),
            key,
            UUID.randomUUID(),
            MediaUsage.PET_PROFILE,
            PREPARED_AT,
            PREPARED_AT,
            "image.png",
            "image/png",
            8L,
            checksum
        );
    }

    static final class Jobs implements GetUploadJobPort {
        private final List<UploadJob> jobs;
        final List<GetPreparedUploadJobsRequestDto> queries = new ArrayList<>();

        Jobs(UploadJob... jobs) {
            this.jobs = List.of(jobs);
        }

        @Override
        public Optional<UploadJob> getUploadJob(UUID id) {
            return jobs.stream().filter(job -> job.getJobId().equals(id)).findFirst();
        }

        @Override
        public List<UploadJob> getPreparedUploadJobs(GetPreparedUploadJobsRequestDto query) {
            queries.add(query);
            return jobs;
        }
    }
}
