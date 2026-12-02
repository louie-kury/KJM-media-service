package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.model.UploadRecoveryCheckpoint;
import com.louiekury.media.upload.application.port.in.command.RecheckUploadJobsUseCase;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import com.louiekury.media.upload.application.port.out.UploadRecoveryCheckpointPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobUseCase;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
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

    private static RecheckUploadJobsUseCase service(
        Checkpoints checkpoints,
        Instant now,
        Function<GetPreparedUploadJobsRequestDto, RecoverPreparedUploadJobsResultDto> page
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
        return new RecheckUploadJobsService(recovery, checkpoints, Clock.fixed(now, ZoneOffset.ofHours(9)), GRACE, 1);
    }

    private static RecoverPreparedUploadJobsResultDto pendingPage(UploadJobCursor cursor, Status status) {
        return new RecoverPreparedUploadJobsResultDto(
            List.of(RecoverUploadJobResultDto.pending(cursor.getJobId(), status)),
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
