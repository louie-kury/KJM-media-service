package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.port.in.command.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.command.CreatePreparedUploadUseCase;
import com.louiekury.media.upload.application.port.in.command.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadRequestDto;
import com.louiekury.media.upload.application.port.in.dto.CreatePreparedUploadResultDto;
import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.louiekury.media.validation.application.service.MediaValidationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.TransactionSystemException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class CreatePreparedUploadServiceIntegrationTest {
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    static final String PNG_SHA256 = "TEtqO+ExSrhhOL70MU3eAi5gCWDYaJosj4YxgC0g2rY=";
    static final Instant COMPLETED_AT = Instant.parse("2026-12-01T09:30:00.123456Z");
    final UUID owner = UUID.randomUUID();
    final Jobs jobs = new Jobs();
    @TempDir
    Path directory;
    Path temporary;
    boolean failCleanup;
    int puts;

    @Test
    @DisplayName("같은 파일을 다시 업로드하면 매번 새 키로 준비 기록을 만든 뒤 검증된 바이트를 저장한다")
    void commitsVerifiedMetadataBeforePuttingSameBytesWithAFreshKey() {
        String filename = "반려사진.png";
        var service = service((key, path, type, size, checksum) -> {
            var job = jobs.created.get(puts - 1);
            assertEquals(job.getObjectKey(), key);
            assertEquals(UUID.fromString(key).toString(), key);
            assertFalse(key.contains(filename));
            assertEquals(filename, job.getFileName());
            assertEquals(owner, job.getUploaderId());
            assertEquals(MediaUsage.PET_PROFILE, job.getUsage());
            assertEquals("PREPARED", job.getStatus());
            assertEquals("image/png", job.getContentType());
            assertEquals((long) PNG.length, job.getFileSizeBytes());
            assertEquals(job.getFileSizeBytes().longValue(), size);
            assertEquals(job.getContentType(), type.getMimeType());
            assertEquals(PNG_SHA256, job.getChecksumSha256());
            assertEquals(PNG_SHA256, checksum);
            assertFalse(jobs.completed.containsKey(job.getJobId()));
            try {
                assertArrayEquals(PNG, Files.readAllBytes(path));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
        for (int index = 0; index < 2; index++) {
            var input = new ByteArrayInputStream(PNG) {
                @Override
                public void close() {
                    fail("caller owns input stream");
                }
            };
            var result = service.upload(owner, MediaUsage.PET_PROFILE, filename, "IMAGE/PNG", input);
            assertEquals(index + 1, jobs.created.size());
            assertEquals(index + 1, puts);
            assertEquals(jobs.created.get(index).getJobId(), result.getJobId());
            assertEquals(jobs.created.get(index).getObjectKey(), result.getStorageResult().getKey());
            assertEquals(COMPLETED_AT, result.getCompletedAt());
            assertEquals(COMPLETED_AT, jobs.completed.get(result.getJobId()));
            assertFalse(Files.exists(temporary));
        }
        assertNotEquals(jobs.created.get(0).getJobId(), jobs.created.get(1).getJobId());
        assertNotEquals(jobs.created.get(0).getObjectKey(), jobs.created.get(1).getObjectKey());
    }

    @DisplayName("접두사 끝의 슬래시 수가 달라도 준비 기록과 객체 저장에 같은 키를 쓴다")
    @ParameterizedTest
    @ValueSource(strings = {"dev/media", "dev/media/", "dev/media//"})
    void recordsAndPutsTheSamePrefixedKey(String prefix) {
        var media = storage((key, path, type, size, checksum) -> assertEquals(jobs.created.get(0).getObjectKey(), key));
        var service = new PreparedUploadService(media, jobs, prefix);
        var result = service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG));

        assertEquals(1, puts);
        String key = result.getStorageResult().getKey();
        assertEquals(key, jobs.findById(result.getJobId()).orElseThrow().getObjectKey());
        assertTrue(key.startsWith("dev/media/"));
        String suffix = key.substring("dev/media/".length());
        assertEquals(UUID.fromString(suffix).toString(), suffix);
    }

    @Test
    @DisplayName("접두사를 포함한 키가 UTF-8 1024바이트이면 업로드한다")
    void acceptsPrefixAtTheUtf8ObjectKeyLimit() {
        String prefix = "가".repeat(329);
        var service = new PreparedUploadService(storage((key, path, type, size, checksum) -> {
        }), jobs, prefix);
        var result = service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG));
        assertEquals(1024, result.getStorageResult().getKey().getBytes(StandardCharsets.UTF_8).length);
        assertEquals(result.getStorageResult().getKey(), jobs.created.get(0).getObjectKey());
    }

    @Test
    @DisplayName("접두사가 너무 길거나 잘못된 문자를 포함하면 서비스 생성 시 거부한다")
    void rejectsInvalidPrefixesWhenServiceIsCreated() {
        var media = storage((key, path, type, size, checksum) -> fail("unexpected PUT"));
        for (String prefix : List.of("가".repeat(329) + "a", "dev/\nmedia", "dev/\uD800")) {
            assertThrows(IllegalArgumentException.class, () -> new PreparedUploadService(media, jobs, prefix));
        }
        assertTrue(jobs.created.isEmpty());
        assertEquals(0, puts);
    }

    @Test
    @DisplayName("업로더나 파일 정보가 유효하지 않으면 준비 기록과 객체를 생성하지 않는다")
    void rejectsInvalidInputsBeforeCreatingAJobOrPuttingAnObject() {
        var service = service((key, path, type, size, checksum) -> fail("unexpected PUT"));
        assertInvalidInput(
            () -> service.upload(null, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG))
        );
        assertThrows(
            MediaValidationException.class,
            () -> service
                .upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(new byte[0]))
        );
        assertThrows(
            MediaValidationException.class,
            () -> service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/jpeg", new ByteArrayInputStream(PNG))
        );
        assertThrows(
            MediaValidationException.class,
            () -> service.upload(owner, MediaUsage.PET_PROFILE, "a.mp4", "video/mp4", new ByteArrayInputStream(PNG))
        );
        assertEquals(0, puts);
        assertTrue(jobs.created.isEmpty());
        try (var paths = Files.list(directory)) {
            assertEquals(0, paths.count());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    @Test
    @DisplayName("파일명과 크기가 상한이면 기록하고 상한을 넘으면 저장 전에 거부한다")
    void enforcesFilenameAndSizeLimitsBeforeRecording() {
        var service = service((key, path, type, size, checksum) -> {
        });
        String maxName = "🐕".repeat(251) + ".png";
        byte[] maxBytes = Arrays.copyOf(PNG, 10_000_000);
        var result = service
            .upload(owner, MediaUsage.PET_PROFILE, maxName, "image/png", new ByteArrayInputStream(maxBytes));
        var job = jobs.findById(result.getJobId()).orElseThrow();
        assertEquals(maxName, job.getFileName());
        assertEquals((long) maxBytes.length, job.getFileSizeBytes());
        assertInvalidInput(
            () -> service
                .upload(owner, MediaUsage.PET_PROFILE, "x" + maxName, "image/png", new ByteArrayInputStream(PNG))
        );
        assertThrows(
            MediaValidationException.class,
            () -> service
                .upload(
                    owner,
                    MediaUsage.PET_PROFILE,
                    maxName,
                    "image/png",
                    new ByteArrayInputStream(Arrays.copyOf(maxBytes, maxBytes.length + 1))
                )
        );
        assertEquals(1, puts);
        assertEquals(1, jobs.created.size());
        assertFalse(Files.exists(temporary));
    }

    @Test
    @DisplayName("파일명이 너무 길면 입력을 읽거나 임시 파일을 만들기 전에 거부한다")
    void rejectsTooLongFilenameBeforeReadingOrCreatingTemporaryFile() {
        assertFilenameRejectedBeforeReading("x".repeat(252) + ".png");
    }

    @Test
    @DisplayName("파일명을 UTF-8로 인코딩할 수 없으면 입력을 읽거나 임시 파일을 만들기 전에 거부한다")
    void rejectsInvalidUtf8FilenameBeforeReadingOrCreatingTemporaryFile() {
        assertFilenameRejectedBeforeReading("\uD800.png");
    }

    private void assertFilenameRejectedBeforeReading(String filename) {
        var service = service((key, path, type, size, checksum) -> fail("unexpected PUT"));
        var input = new ByteArrayInputStream(PNG) {
            int reads;

            @Override
            public synchronized int read(byte[] buffer, int offset, int length) {
                reads++;
                return super.read(buffer, offset, length);
            }

            @Override
            public synchronized int read() {
                reads++;
                return super.read();
            }
        };
        assertInvalidInput(() -> service.upload(owner, MediaUsage.PET_PROFILE, filename, "image/png", input));
        assertAll(
            () -> assertEquals(0, input.reads, "invalid filenames must be rejected before reading"),
            () -> assertNull(temporary, "invalid filenames must not create a temporary file"),
            () -> assertNull(jobs.attemptedId),
            () -> assertEquals(0, puts)
        );
    }

    private static void assertInvalidInput(Executable action) {
        assertEquals(ErrorCode.INVALID_UPLOAD_INPUT, assertThrows(BusinessException.class, action).getErrorCode());
    }

    enum DbFailure {
        DUPLICATE,
        INSERT_FAILED,
        COMMIT_RESPONSE_LOST
    }

    @DisplayName("기록에 실패하거나 커밋 결과가 불명확하면 작업 ID를 전달하고 객체를 저장하지 않는다")
    @ParameterizedTest
    @EnumSource(DbFailure.class)
    void neverPutsAfterFailedOrUnconfirmedCommit(DbFailure failure) {
        var service = service((key, path, type, size, checksum) -> fail("unexpected PUT"));
        var error = new RuntimeException(
            "simulated " + failure,
            new SQLException("write failed", failure == DbFailure.DUPLICATE ? "23000" : "08006")
        );
        jobs.onCreate = job -> {
            if (failure == DbFailure.COMMIT_RESPONSE_LOST) {
                jobs.created.add(job);
            }
            throw error;
        };
        var thrown = assertThrows(
            PreparedUploadException.class,
            () -> service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG))
        );
        assertEquals(ErrorCode.PREPARED_UPLOAD_FAILED, thrown.getErrorCode());
        assertSame(error, thrown.getCause());
        assertEquals(jobs.attemptedId, thrown.getJobId());
        assertEquals(failure == DbFailure.COMMIT_RESPONSE_LOST, jobs.findById(thrown.getJobId()).isPresent());
        assertEquals(0, puts);
        assertTrue(jobs.completed.isEmpty());
        assertFalse(Files.exists(temporary));
    }

    @DisplayName("DB 충돌 뒤 롤백까지 실패해도 준비 업로드는 작업 ID와 오류를 전달하고 PUT을 건너뛴다")
    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"UPLOAD_JOB_ID_CONFLICT", "UPLOAD_OBJECT_KEY_CONFLICT"})
    void rollbackFailureKeepsConflictAndPreventsPut(ErrorCode code) {
        var service = service((key, path, type, size, checksum) -> fail("unexpected PUT"));
        var insertCause = new SQLException("duplicate", "23000", 1062);
        var rollbackCause = new SQLException("rollback connection lost", "08006");
        var rollback = new TransactionSystemException("rollback failed", rollbackCause);
        rollback.initApplicationException(new BusinessException(code, insertCause));
        var error = new BusinessException(code, rollback);
        jobs.onCreate = job -> {
            throw error;
        };

        var thrown = assertThrows(
            PreparedUploadException.class,
            () -> service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG))
        );
        assertEquals(code, thrown.getErrorCode());
        assertEquals(jobs.attemptedId, thrown.getJobId());
        assertSame(error, thrown.getCause());
        assertSame(rollback, error.getCause());
        assertSame(insertCause, rollback.getApplicationException().getCause());
        assertSame(rollbackCause, rollback.getCause());
        assertTrue(jobs.created.isEmpty());
        assertEquals(0, puts);
        assertFalse(Files.exists(temporary));
    }

    @DisplayName("객체 저장이 실패하면 작업 ID로 준비 기록 하나와 실패 원인을 확인할 수 있다")
    @ParameterizedTest
    @MethodSource("putFailures")
    void failedPutLeavesOneTraceablePreparedRecord(StorageFailure failure) {
        var sdkFailure = new RuntimeException("internal SDK details");
        var service = service((key, path, type, size, checksum) -> {
            throw new StorageException(failure, key, sdkFailure);
        });
        var thrown = assertThrows(
            PreparedUploadException.class,
            () -> service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG))
        );
        var cause = assertInstanceOf(StorageException.class, thrown.getCause());
        var job = jobs.findById(thrown.getJobId()).orElseThrow();
        assertEquals(job.getObjectKey(), cause.getKey());
        assertEquals(failure, cause.getFailure());
        assertEquals(
            failure == StorageFailure.KEY_CONFLICT ? "STORAGE_KEY_CONFLICT" : failure.name(),
            thrown.getErrorCode().name()
        );
        assertEquals(cause.getErrorCode(), thrown.getErrorCode());
        assertSame(sdkFailure, cause.getCause());
        assertFalse(thrown.getMessage().contains(sdkFailure.getMessage()));
        assertFalse(cause.getMessage().contains(cause.getKey()));
        assertEquals("PREPARED", job.getStatus());
        assertEquals(1, jobs.created.size());
        assertEquals(1, puts);
        assertTrue(jobs.completed.isEmpty());
        assertFalse(Files.exists(temporary));
    }

    private static List<StorageFailure> putFailures() {
        return List
            .of(
                StorageFailure.KEY_CONFLICT,
                StorageFailure.STORAGE_CONCURRENT_CONFLICT,
                StorageFailure.STORAGE_REJECTED,
                StorageFailure.STORAGE_OUTCOME_UNKNOWN
            );
    }

    @Test
    @DisplayName("객체 저장 후 임시 파일 정리가 실패하면 저장 결과와 준비 기록을 보존한다")
    void cleanupFailureRetainsBothTheStoredResultAndTheRecordedJob() {
        failCleanup = true;
        var service = service((key, path, type, size, checksum) -> {
        });
        var thrown = assertThrows(
            PreparedUploadException.class,
            () -> service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG))
        );
        var cause = assertInstanceOf(StoredCleanupException.class, thrown.getCause());
        var job = jobs.findById(thrown.getJobId()).orElseThrow();
        assertEquals(job.getObjectKey(), cause.getStorageResult().getKey());
        assertEquals(PNG.length, cause.getStorageResult().getSizeBytes());
        assertEquals(MediaType.PNG, cause.getStorageResult().getType());
        assertEquals(ErrorCode.STORED_CLEANUP_FAILED, thrown.getErrorCode());
        assertInstanceOf(IOException.class, cause.getCause());
        assertEquals(1, puts);
    }

    @Test
    @DisplayName("PUT과 임시 파일 삭제가 모두 실패하면 작업 UUID와 저장 원인에 삭제 오류가 남는다")
    void putAndCleanupFailuresPreserveBothCauses() {
        failCleanup = true;
        var sdkFailure = new RuntimeException("internal SDK details");
        var service = service((key, path, type, size, checksum) -> {
            throw new StorageException(StorageFailure.STORAGE_OUTCOME_UNKNOWN, key, sdkFailure);
        });
        var thrown = assertThrows(
            PreparedUploadException.class,
            () -> service.upload(owner, MediaUsage.PET_PROFILE, "photo.png", "image/png", new ByteArrayInputStream(PNG))
        );
        assertEquals(ErrorCode.STORAGE_OUTCOME_UNKNOWN, thrown.getErrorCode());
        var storageFailure = assertInstanceOf(StorageException.class, thrown.getCause());
        assertSame(sdkFailure, storageFailure.getCause());
        assertEquals(1, storageFailure.getSuppressed().length);
        assertInstanceOf(IOException.class, storageFailure.getSuppressed()[0]);
        assertEquals(jobs.findById(thrown.getJobId()).orElseThrow().getObjectKey(), storageFailure.getKey());
        assertEquals(1, puts);
    }

    private PreparedUploadService service(CreateMediaObjectPort storage) {
        return new PreparedUploadService(storage(storage), jobs);
    }

    private CreateMediaStorageService storage(CreateMediaObjectPort storage) {
        var temp = new LocalTemporaryMediaFileAdapter() {
            @Override
            public Path createTemporaryMediaFile() throws IOException {
                return temporary = Files.createTempFile(directory, "upload-", ".tmp");
            }

            @Override
            public void deleteTemporaryMediaFile(Path file) throws IOException {
                if (failCleanup) {
                    throw new IOException("simulated local cleanup failure");
                }
                super.deleteTemporaryMediaFile(file);
            }
        };
        return new CreateMediaStorageService(
            new CreateMediaValidationService(new MediaContentSignatureAdapter()),
            (key, path, type, size, checksum) -> {
                puts++;
                storage.createMediaObject(key, path, type, size, checksum);
            },
            ignored -> Optional.empty(),
            temp,
            temp,
            temp
        );
    }

    static class Jobs implements CreateUploadJobUseCase {
        final List<UploadJob> created = new ArrayList<>();
        final Map<UUID, Instant> completed = new HashMap<>();
        UUID attemptedId;
        java.util.function.Consumer<UploadJob> onCreate = created::add;

        public void createUploadJob(CreateUploadJobRequestDto command) {
            var job = new UploadJob(
                command.getJobId(),
                command.getObjectKey(),
                command.getUploaderId(),
                command.getUsage(),
                command.getCreatedAt(),
                command.getUpdatedAt(),
                command.getFileName(),
                command.getContentType(),
                command.getFileSizeBytes(),
                command.getChecksumSha256()
            );
            attemptedId = job.getJobId();
            onCreate.accept(job);
        }

        public Optional<UploadJob> findById(UUID id) {
            return created.stream().filter(job -> job.getJobId().equals(id)).findFirst();
        }
    }

    private static class PreparedUploadService {
        private final CreatePreparedUploadUseCase delegate;

        PreparedUploadService(CreateMediaStorageService storage, Jobs jobs) {
            this(storage, jobs, "");
        }

        PreparedUploadService(CreateMediaStorageService storage, Jobs jobs, String prefix) {
            CompleteUploadJobUseCase completion = job -> {
                assertEquals(jobs.findById(job.getJobId()).orElseThrow(), job);
                assertNull(jobs.completed.put(job.getJobId(), COMPLETED_AT));
                return Optional.of(COMPLETED_AT);
            };
            delegate = new CreatePreparedUploadService(storage, jobs, completion, prefix, java.time.Clock.systemUTC());
        }

        CreatePreparedUploadResultDto upload(
            UUID uploader,
            MediaUsage usage,
            String filename,
            String type,
            java.io.InputStream input
        ) {
            return delegate
                .createPreparedUpload(CreatePreparedUploadRequestDto.of(uploader, usage, filename, type, input));
        }
    }
}
