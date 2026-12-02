package com.louiekury.media.upload.application.recoveruploadjob;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.upload.application.model.UploadJobCursor;
import com.louiekury.media.upload.application.port.in.dto.GetPreparedUploadJobsRequestDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverPreparedUploadJobsResultDto.JobResultDto;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.domain.UploadJob;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RecoverUploadJobServiceTest {
    private static final Instant PREPARED_AT = Instant.parse("2026-12-01T09:00:00.123456Z");
    private static final Instant COMPLETED_AT = PREPARED_AT.plusSeconds(30);
    private static final Clock RECOVERY_CLOCK = Clock.fixed(PREPARED_AT, ZoneOffset.UTC);
    private static final String SHA256 = "TEtqO+ExSrhhOL70MU3eAi5gCWDYaJosj4YxgC0g2rY=";
    private static final String OTHER_SHA256 = "A5BYxvLAy0ksUzsKTRTvd8wPeKvMztUofYShogEc+4E=";

    @Test
    @DisplayName("객체가 없으면 보류하고 지연된 PUT이 관찰되면 같은 UUID를 완료한다")
    void completesSameJobAfterDelayedObjectAppears() {
        UploadJob job = job("media/a.png", SHA256);
        var observed = new AtomicReference<ObservedObject>();
        List<UploadJob> completed = new ArrayList<>();
        var service = new RecoverUploadJobService(new Jobs(job), key -> {
            assertEquals(job.getObjectKey(), key);
            return Optional.ofNullable(observed.get());
        }, candidate -> {
            completed.add(candidate);
            return Optional.of(COMPLETED_AT);
        }, RECOVERY_CLOCK);

        assertEquals("OBJECT_ABSENT", service.recoverUploadJob(job.getJobId()).getStatus().name());
        assertTrue(completed.isEmpty());

        observed.set(ObservedObject.of(job.getObjectKey(), 8, "image/png", SHA256, "FULL_OBJECT"));
        var result = service.recoverUploadJob(job.getJobId());
        assertEquals(job.getJobId(), result.getJobId());
        assertEquals("COMPLETED", result.getStatus().name());
        assertEquals(COMPLETED_AT, result.getCompletedAt());
        assertEquals(List.of(job), completed);
    }

    @ParameterizedTest
    @EnumSource(InvalidEvidence.class)
    @DisplayName("키·크기·유형·전체 체크섬 중 하나라도 확인되지 않으면 완료를 쓰지 않는다")
    void neverCompletesOnInsufficientEvidence(InvalidEvidence evidence) {
        UploadJob job = job("media/expected.png", SHA256);
        String key = evidence == InvalidEvidence.KEY ? "different" : job.getObjectKey();
        long size = evidence == InvalidEvidence.SIZE ? 9 : 8;
        String type = evidence == InvalidEvidence.TYPE ? "image/jpeg" : "image/png";
        String checksum = switch (evidence) {
            case CHECKSUM -> OTHER_SHA256;
            case MISSING_CHECKSUM -> null;
            case MALFORMED_CHECKSUM -> "invalid-checksum";
            default -> SHA256;
        };
        String checksumType = evidence == InvalidEvidence.COMPOSITE ? "COMPOSITE" : "FULL_OBJECT";
        var service = new RecoverUploadJobService(
            new Jobs(job),
            value -> Optional.of(ObservedObject.of(key, size, type, checksum, checksumType)),
            candidate -> fail("증거가 충분하지 않은 작업을 완료할 수 없습니다"),
            RECOVERY_CLOCK
        );
        var result = service.recoverUploadJob(job.getJobId());
        assertNotEquals("COMPLETED", result.getStatus().name());
        assertNull(result.getCompletedAt());
    }

    @Test
    @DisplayName("기존 체크섬 없는 행과 없는 작업은 S3 조회와 완료 없이 보류한다")
    void skipsLegacyAndMissingRows() {
        UploadJob legacy = job("media/legacy.png", null);
        var service = new RecoverUploadJobService(
            new Jobs(legacy),
            key -> fail("관찰에 필요한 준비 메타데이터가 없습니다"),
            job -> fail("완료할 작업이 없습니다"),
            RECOVERY_CLOCK
        );
        assertEquals("MISSING_EXPECTED_METADATA", service.recoverUploadJob(legacy.getJobId()).getStatus().name());
        assertEquals("JOB_NOT_FOUND", service.recoverUploadJob(UUID.randomUUID()).getStatus().name());
    }

    @Test
    @DisplayName("후보 한 페이지에서 첫 조회가 실패해도 다음 작업을 확인하고 원래 커서를 반환한다")
    void pageRetainsIndividualFailureAndOriginalCursor() {
        UploadJob first = job("media/denied.png", SHA256);
        UploadJob second = job("media/second.png", SHA256);
        var jobs = new Jobs(first, second);
        var denied = new StorageException(StorageFailure.STORAGE_READ_ERROR, first.getObjectKey());
        var service = new RecoverUploadJobService(jobs, key -> {
            if (key.equals(first.getObjectKey())) {
                throw denied;
            }
            assertEquals(second.getObjectKey(), key);
            return Optional.of(ObservedObject.of(key, 8, "image/png", SHA256, "FULL_OBJECT"));
        }, candidate -> {
            assertEquals(second, candidate);
            return Optional.of(COMPLETED_AT);
        }, RECOVERY_CLOCK);
        var query = GetPreparedUploadJobsRequestDto
            .of(PREPARED_AT, 2, UploadJobCursor.of(PREPARED_AT, UUID.randomUUID()));
        var page = service.recoverPreparedUploadJobs(query);
        assertEquals(List.of(query), jobs.queries);
        assertEquals(
            List.of("OBSERVATION_FAILED", "COMPLETED"),
            page.getResults().stream().map(JobResultDto::getResult).map(result -> result.getStatus().name()).toList()
        );
        assertSame(denied, page.getResults().get(0).getResult().getFailure());
        assertEquals(second.getJobId(), page.getNextCursor().getJobId());
        assertEquals(PREPARED_AT, page.getNextCursor().getUpdatedAt());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("실제 SDK HEAD의 전체 SHA-256이 일치할 때만 완료하고 쓰기 요청은 보내지 않는다")
    void usesFullObjectWireEvidenceWithoutS3Writes(boolean matches) throws Exception {
        UploadJob job = job("media/wire.png", SHA256);
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().set("Content-Length", "8");
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.getResponseHeaders().set("x-amz-checksum-sha256", matches ? SHA256 : OTHER_SHA256);
            exchange.getResponseHeaders().set("x-amz-checksum-type", "FULL_OBJECT");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        var builder = S3Client
            .builder()
            .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
            .region(Region.US_EAST_1)
            .forcePathStyle(true)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")));
        List<UploadJob> completed = new ArrayList<>();
        try (var storage = new S3MediaObjectStorageAdapter(builder, "test-bucket")) {
            var service = new RecoverUploadJobService(new Jobs(job), storage::getMediaObjectMetadata, candidate -> {
                completed.add(candidate);
                return Optional.of(COMPLETED_AT);
            }, RECOVERY_CLOCK);

            var result = service.recoverUploadJob(job.getJobId());
            assertEquals(matches ? "COMPLETED" : "METADATA_MISMATCH", result.getStatus().name());
            assertEquals(matches ? List.of(job) : List.of(), completed);
            assertEquals(List.of("HEAD /test-bucket/media/wire.png"), requests);
        } finally {
            server.stop(0);
        }
    }

    private static UploadJob job(String key, String checksum) {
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

    private enum InvalidEvidence {
        KEY,
        SIZE,
        TYPE,
        CHECKSUM,
        MISSING_CHECKSUM,
        MALFORMED_CHECKSUM,
        COMPOSITE
    }

    private static final class Jobs implements GetUploadJobPort {
        private final List<UploadJob> jobs;
        private final List<GetPreparedUploadJobsRequestDto> queries = new ArrayList<>();

        private Jobs(UploadJob... jobs) {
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
