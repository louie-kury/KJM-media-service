package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.in.scheduler.UploadRecoverySchedulerAdapter;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.model.UploadRecoveryCheckpoint;
import com.louiekury.media.upload.application.port.in.command.RecheckUploadJobsUseCase;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto.JobResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.application.port.out.RecordUploadRecoveryObservationPort;
import com.louiekury.media.upload.application.port.out.UploadRecoveryCheckpointPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobService;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobUseCase;
import com.louiekury.media.upload.domain.UploadJob;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.fail;

class RecheckUploadJobsServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-02T12:01:00.123456999Z");
    private static final Instant CUTOFF = Instant.parse("2026-12-02T12:00:00.123456Z");
    private static final Duration GRACE = Duration.ofMinutes(1);
    private static final UploadJobCursor FIRST = UploadJobCursor.of(CUTOFF.minusSeconds(1), new UUID(0, 1));
    private static final UploadJobCursor SECOND = UploadJobCursor.of(CUTOFF, new UUID(0, 2));
    private static final RecoverPreparedUploadJobsResultDto EMPTY = new RecoverPreparedUploadJobsResultDto(
        List.of(),
        null
    );

    @Test
    @DisplayName("새 순회는 조회 전에 UTC 마이크로초 기준을 저장하고 빈 페이지에서 초기화한다")
    void persistsMicrosecondCutoffBeforeReadingAndResetsEmptySweep() {
        var checkpoints = new Checkpoints();
        RecheckUploadJobsUseCase service = service(checkpoints, NOW, query -> {
            assertCheckpoint(checkpoints.load(), 1, CUTOFF, null);
            assertEquals(CUTOFF, query.getCutoff());
            assertEquals(1, query.getLimit());
            assertNull(query.getCursor());
            return EMPTY;
        });

        service.recheckUploadJobs();

        assertCheckpoint(checkpoints.load(), 2, null, null);
    }

    @Test
    @DisplayName("보류 행 다음 커서를 저장하고 새 서비스에서도 같은 기준으로 뒤쪽 행을 조회한다")
    void resumesAfterPendingPageWithSameCutoff() {
        var checkpoints = new Checkpoints();
        service(checkpoints, NOW, query -> {
            assertNull(query.getCursor());
            return pendingPage(FIRST, Status.OBJECT_ABSENT);
        }).recheckUploadJobs();
        assertCheckpoint(checkpoints.load(), 2, CUTOFF, FIRST);

        service(checkpoints, NOW.plusSeconds(120), query -> {
            assertEquals(CUTOFF, query.getCutoff());
            assertCursor(FIRST, query.getCursor());
            return pendingPage(SECOND, Status.COMPLETION_FAILED);
        }).recheckUploadJobs();
        assertCheckpoint(checkpoints.load(), 3, CUTOFF, SECOND);

        service(checkpoints, NOW.plusSeconds(120), query -> {
            assertEquals(CUTOFF, query.getCutoff());
            assertCursor(SECOND, query.getCursor());
            return EMPTY;
        }).recheckUploadJobs();
        assertCheckpoint(checkpoints.load(), 4, null, null);

        service(checkpoints, NOW.plusSeconds(120), query -> {
            assertEquals(CUTOFF.plusSeconds(120), query.getCutoff());
            assertNull(query.getCursor());
            return pendingPage(FIRST, Status.METADATA_MISMATCH);
        }).recheckUploadJobs();
        assertCheckpoint(checkpoints.load(), 6, CUTOFF.plusSeconds(120), FIRST);
    }

    @Test
    @DisplayName("후보 조회 실패 후 재시작하면 최초에 저장한 기준에서 다시 조회한다")
    void retriesFailedQueryWithPersistedCutoff() {
        var checkpoints = new Checkpoints();
        var failure = new IllegalStateException("query unavailable");

        invokeWithFailure(service(checkpoints, NOW, query -> {
            throw failure;
        }), failure);
        assertCheckpoint(checkpoints.load(), 1, CUTOFF, null);

        service(checkpoints, NOW.plusSeconds(120), query -> {
            assertEquals(CUTOFF, query.getCutoff());
            assertNull(query.getCursor());
            return pendingPage(FIRST, Status.OBSERVATION_FAILED);
        }).recheckUploadJobs();
        assertCheckpoint(checkpoints.load(), 2, CUTOFF, FIRST);
    }

    @Test
    @DisplayName("체크포인트 쓰기 실패 후 기존 위치에서 다시 조회한다")
    void retriesFromLastSavedCursorAfterWriteFailure() {
        var checkpoints = new Checkpoints();
        checkpoints.save(checkpoints.load(), CUTOFF, FIRST);
        var failure = new IllegalStateException("checkpoint write unavailable");
        checkpoints.writeFailure = failure;

        invokeWithFailure(service(checkpoints, NOW, query -> {
            assertCursor(FIRST, query.getCursor());
            return pendingPage(SECOND, Status.COMPLETION_CONFLICT);
        }), failure);
        assertCheckpoint(checkpoints.load(), 1, CUTOFF, FIRST);

        checkpoints.writeFailure = null;
        service(checkpoints, NOW, query -> {
            assertCursor(FIRST, query.getCursor());
            return pendingPage(SECOND, Status.COMPLETION_CONFLICT);
        }).recheckUploadJobs();
        assertCheckpoint(checkpoints.load(), 2, CUTOFF, SECOND);
    }

    @Test
    @DisplayName("후보를 읽는 동안 다른 실행이 순회를 끝내면 이전 실행은 커서를 되돌리지 않는다")
    void stalePageCannotRestoreCursorAfterAnotherSweepFinishes() {
        var checkpoints = new Checkpoints();
        checkpoints.save(checkpoints.load(), CUTOFF, FIRST);

        service(checkpoints, NOW, query -> {
            service(checkpoints, NOW, concurrentQuery -> EMPTY).recheckUploadJobs();
            assertCheckpoint(checkpoints.load(), 2, null, null);
            return pendingPage(SECOND, Status.OBJECT_ABSENT);
        }).recheckUploadJobs();

        assertCheckpoint(checkpoints.load(), 2, null, null);
    }

    @Test
    @DisplayName("앞 작업의 조회가 오래 걸리면 뒤 작업은 자기 조회가 시작된 시각을 기록한다")
    void recordsEachJobAtItsOwnRecoveryStart() {
        var first = recoveryCandidate(FIRST, "first.png");
        var second = recoveryCandidate(SECOND, "second.png");
        Instant startedAt = Instant.parse("2026-12-02T10:00:00.123456Z");
        var currentTime = new AtomicReference<>(startedAt.plusNanos(999));
        InstantSource timeSource = currentTime::get;
        Clock clock = timeSource.withZone(ZoneOffset.UTC);
        var jobs = new GetUploadJobPort() {
            @Override
            public Optional<UploadJob> getUploadJob(UUID jobId) {
                return fail("예약된 재검사는 한 페이지를 읽어야 합니다");
            }

            @Override
            public List<UploadJob> getPreparedUploadJobs(GetPreparedUploadJobsRequestDto query) {
                return List.of(first, second);
            }
        };
        var recovery = new RecoverUploadJobService(jobs, key -> {
            long elapsedSeconds = first.getObjectKey().equals(key) ? 300 : 60;
            currentTime.updateAndGet(time -> time.plusSeconds(elapsedSeconds));
            return Optional.empty();
        }, job -> fail("객체가 없는 작업은 완료할 수 없습니다"), clock);
        var recorded = new ArrayList<Observation>();
        var service = new RecheckUploadJobsService(
            recovery,
            new Checkpoints(),
            (job, reason, time) -> recorded.add(new Observation(job, reason, time)),
            clock,
            GRACE,
            2
        );

        new UploadRecoverySchedulerAdapter(service).recheckUploadJobs();

        assertEquals(
            List
                .of(
                    new Observation(first.getJobId(), Status.OBJECT_ABSENT, startedAt),
                    new Observation(second.getJobId(), Status.OBJECT_ABSENT, startedAt.plusSeconds(300))
                ),
            recorded
        );
    }

    private static UploadJob recoveryCandidate(UploadJobCursor candidate, String key) {
        return new UploadJob(
            candidate.getJobId(),
            key,
            new UUID(0, 10),
            MediaUsage.PET_PROFILE,
            candidate.getUpdatedAt(),
            candidate.getUpdatedAt(),
            key,
            "image/png",
            8L,
            "TEtqO+ExSrhhOL70MU3eAi5gCWDYaJosj4YxgC0g2rY="
        );
    }

    @Test
    @DisplayName("작업별 재검사 결과 중 보류 사유만 해당 작업의 관찰로 기록한다")
    void recordsOnlyPendingReasons() {
        var checkpoints = new Checkpoints();
        var recorded = new ArrayList<Observation>();
        var candidates = List
            .of(
                RecoverUploadJobResultDto.pending(new UUID(0, 1), Status.OBJECT_ABSENT),
                RecoverUploadJobResultDto.pending(new UUID(0, 2), Status.MISSING_EXPECTED_METADATA),
                RecoverUploadJobResultDto.pending(new UUID(0, 3), Status.MISSING_OBJECT_METADATA),
                RecoverUploadJobResultDto.pending(new UUID(0, 4), Status.METADATA_MISMATCH),
                RecoverUploadJobResultDto.observationFailed(new UUID(0, 5), new IllegalStateException("unavailable")),
                RecoverUploadJobResultDto.pending(new UUID(0, 6), Status.COMPLETION_CONFLICT),
                RecoverUploadJobResultDto.completionFailed(new UUID(0, 7), new IllegalStateException("write failed")),
                RecoverUploadJobResultDto.completed(new UUID(0, 8), NOW),
                RecoverUploadJobResultDto.pending(new UUID(0, 9), Status.JOB_NOT_FOUND),
                RecoverUploadJobResultDto.pending(new UUID(0, 10), Status.STORAGE_REJECTED)
            );
        var last = UploadJobCursor.of(CUTOFF, new UUID(0, 10));
        Instant startedAt = Instant.parse("2026-12-02T12:01:00.123456Z");
        service(
            checkpoints,
            NOW,
            query -> new RecoverPreparedUploadJobsResultDto(
                candidates.stream().map(result -> new JobResultDto(result, startedAt)).toList(),
                last
            ),
            (job, reason, time) -> recorded.add(new Observation(job, reason, time)),
            candidates.size()
        ).recheckUploadJobs();

        assertEquals(
            List
                .of(
                    new Observation(new UUID(0, 1), Status.OBJECT_ABSENT, startedAt),
                    new Observation(new UUID(0, 2), Status.MISSING_EXPECTED_METADATA, startedAt),
                    new Observation(new UUID(0, 3), Status.MISSING_OBJECT_METADATA, startedAt),
                    new Observation(new UUID(0, 4), Status.METADATA_MISMATCH, startedAt),
                    new Observation(new UUID(0, 5), Status.OBSERVATION_FAILED, startedAt),
                    new Observation(new UUID(0, 6), Status.COMPLETION_CONFLICT, startedAt),
                    new Observation(new UUID(0, 7), Status.COMPLETION_FAILED, startedAt)
                ),
            recorded
        );
        assertCheckpoint(checkpoints.load(), 2, CUTOFF, last);
    }

    @Test
    @DisplayName("관찰 쓰기 실패 뒤에도 나머지 작업을 기록하고 체크포인트는 전진한다")
    void continuesPageAfterObservationWriteFailure() {
        var checkpoints = new Checkpoints();
        var successfulWrites = new ArrayList<UUID>();
        service(
            checkpoints,
            NOW,
            query -> new RecoverPreparedUploadJobsResultDto(
                List
                    .of(
                        new JobResultDto(
                            RecoverUploadJobResultDto.pending(FIRST.getJobId(), Status.OBJECT_ABSENT),
                            NOW
                        ),
                        new JobResultDto(
                            RecoverUploadJobResultDto.pending(SECOND.getJobId(), Status.METADATA_MISMATCH),
                            NOW
                        )
                    ),
                SECOND
            ),
            (job, reason, time) -> {
                if (job.equals(FIRST.getJobId())) {
                    throw new IllegalStateException("observation write unavailable");
                }
                successfulWrites.add(job);
            },
            2
        ).recheckUploadJobs();

        assertEquals(List.of(SECOND.getJobId()), successfulWrites);
        assertCheckpoint(checkpoints.load(), 2, CUTOFF, SECOND);
    }

    private static RecheckUploadJobsUseCase service(
        Checkpoints checkpoints,
        Instant now,
        Function<GetPreparedUploadJobsRequestDto, RecoverPreparedUploadJobsResultDto> page
    ) {
        return service(checkpoints, now, page, (job, reason, time) -> {
        }, 1);
    }

    private static RecheckUploadJobsUseCase service(
        Checkpoints checkpoints,
        Instant now,
        Function<GetPreparedUploadJobsRequestDto, RecoverPreparedUploadJobsResultDto> page,
        RecordUploadRecoveryObservationPort observations,
        int pageSize
    ) {
        var recovery = new RecoverUploadJobUseCase() {
            @Override
            public RecoverUploadJobResultDto recoverUploadJob(UUID jobId) {
                return fail("한 페이지를 복구해야 합니다");
            }

            @Override
            public RecoverPreparedUploadJobsResultDto recoverPreparedUploadJobs(GetPreparedUploadJobsRequestDto query) {
                return page.apply(query);
            }
        };
        return new RecheckUploadJobsService(
            recovery,
            checkpoints,
            observations,
            Clock.fixed(now, ZoneOffset.ofHours(9)),
            GRACE,
            pageSize
        );
    }

    private static RecoverPreparedUploadJobsResultDto pendingPage(UploadJobCursor cursor, Status status) {
        return new RecoverPreparedUploadJobsResultDto(
            List.of(new JobResultDto(RecoverUploadJobResultDto.pending(cursor.getJobId(), status), NOW)),
            cursor
        );
    }

    private static void invokeWithFailure(RecheckUploadJobsUseCase service, IllegalStateException failure) {
        try {
            service.recheckUploadJobs();
        } catch (IllegalStateException thrown) {
            assertSame(failure, thrown);
        }
    }

    private static void assertCheckpoint(
        UploadRecoveryCheckpoint checkpoint,
        long version,
        Instant cutoff,
        UploadJobCursor cursor
    ) {
        assertEquals(version, checkpoint.getVersion());
        assertEquals(cutoff, checkpoint.getCutoff());
        if (cursor == null) {
            assertNull(checkpoint.getCursor());
        } else {
            assertCursor(cursor, checkpoint.getCursor());
        }
    }

    private static void assertCursor(UploadJobCursor expected, UploadJobCursor actual) {
        assertEquals(expected.getUpdatedAt(), actual.getUpdatedAt());
        assertEquals(expected.getJobId(), actual.getJobId());
    }

    private record Observation(UUID job, Status reason, Instant time) {
    }

    private static final class Checkpoints implements UploadRecoveryCheckpointPort {
        private UploadRecoveryCheckpoint current = new UploadRecoveryCheckpoint(0, null, null);
        private IllegalStateException writeFailure;

        @Override
        public UploadRecoveryCheckpoint load() {
            return current;
        }

        @Override
        public boolean save(UploadRecoveryCheckpoint expected, Instant cutoff, UploadJobCursor cursor) {
            if (writeFailure != null) {
                throw writeFailure;
            }
            if (expected.getVersion() != current.getVersion()) {
                return false;
            }
            current = new UploadRecoveryCheckpoint(expected.getVersion() + 1, cutoff, cursor);
            return true;
        }
    }
}
