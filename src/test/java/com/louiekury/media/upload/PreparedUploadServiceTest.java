package com.louiekury.media.upload;

import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadCommand;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadService;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobCommand;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobUseCase;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.service.MediaValidationException;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.louiekury.media.shared.MediaUsage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class PreparedUploadServiceTest {
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    final UUID owner = UUID.randomUUID();
    final Jobs jobs = new Jobs();
    @TempDir Path directory;
    Path temporary;
    boolean failCleanup;
    int puts;

    @Test void commitsVerifiedMetadataBeforePuttingSameBytesWithAFreshKey() {
        String filename = "반려사진.png";
        var service = service((key, path, type, size) -> {
            var job = jobs.created.get(puts - 1);
            assertEquals(job.getObjectKey(), key);
            assertEquals(UUID.fromString(key).toString(), key);
            assertFalse(key.contains(filename));
            assertEquals(filename, job.getFileName());
            assertEquals(owner, job.getUploaderId());
            assertEquals(MediaUsage.PET_PROFILE, job.getUsage());
            assertEquals("PREPARED", job.getStatus());
            assertEquals("image/png", job.getContentType());
            assertEquals((long) PNG.length, job.getFileSize());
            assertEquals(job.getFileSize().longValue(), size);
            assertEquals(job.getContentType(), type.getMimeType());
            try { assertArrayEquals(PNG, Files.readAllBytes(path)); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        });
        for (int index = 0; index < 2; index++) {
            var input = new ByteArrayInputStream(PNG) {
                @Override public void close() { fail("caller owns input stream"); }
            };
            var result = service.upload(owner, MediaUsage.PET_PROFILE, filename, "IMAGE/PNG", input);
            assertEquals(index + 1, jobs.created.size());
            assertEquals(index + 1, puts);
            assertEquals(jobs.created.get(index).getJobId(), result.jobId());
            assertEquals(jobs.created.get(index).getObjectKey(), result.storedObject().getKey());
            assertFalse(Files.exists(temporary));
        }
        assertNotEquals(jobs.created.get(0).getJobId(), jobs.created.get(1).getJobId());
        assertNotEquals(jobs.created.get(0).getObjectKey(), jobs.created.get(1).getObjectKey());
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev/media", "dev/media/", "dev/media//"})
    void recordsAndPutsTheSamePrefixedKey(String prefix) {
        var media = storage((key, path, type, size) -> assertEquals(jobs.created.get(0).getObjectKey(), key));
        var service = new PreparedUploadService(media, jobs, prefix);
        var result = service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG));

        assertEquals(1, puts);
        String key = result.storedObject().getKey();
        assertEquals(key, jobs.findById(result.jobId()).orElseThrow().getObjectKey());
        assertTrue(key.startsWith("dev/media/"));
        String suffix = key.substring("dev/media/".length());
        assertEquals(UUID.fromString(suffix).toString(), suffix);
    }

    @Test void acceptsPrefixAtTheUtf8ObjectKeyLimit() {
        String prefix = "가".repeat(329);
        var service = new PreparedUploadService(storage((key, path, type, size) -> {}), jobs, prefix);
        var result = service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG));
        assertEquals(1024, result.storedObject().getKey().getBytes(StandardCharsets.UTF_8).length);
        assertEquals(result.storedObject().getKey(), jobs.created.get(0).getObjectKey());
    }

    @Test void rejectsInvalidPrefixesWhenServiceIsCreated() {
        var media = storage((key, path, type, size) -> fail("unexpected PUT"));
        for (String prefix : List.of("가".repeat(329) + "a", "dev/\nmedia", "dev/\uD800")) {
            assertThrows(IllegalArgumentException.class, () -> new PreparedUploadService(media, jobs, prefix));
        }
        assertTrue(jobs.created.isEmpty());
        assertEquals(0, puts);
    }

    @Test void rejectsInvalidInputsBeforeCreatingAJobOrPuttingAnObject() {
        var service = service((key, path, type, size) -> fail("unexpected PUT"));
        assertThrows(NullPointerException.class, () -> service.upload(null, MediaUsage.PET_PROFILE,
                "a.png", "image/png", new ByteArrayInputStream(PNG)));
        assertThrows(MediaValidationException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "a.png", "image/png", new ByteArrayInputStream(new byte[0])));
        assertThrows(MediaValidationException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "a.png", "image/jpeg", new ByteArrayInputStream(PNG)));
        assertThrows(MediaValidationException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "a.mp4", "video/mp4", new ByteArrayInputStream(PNG)));
        assertEquals(0, puts);
        assertTrue(jobs.created.isEmpty());
        try (var paths = Files.list(directory)) { assertEquals(0, paths.count()); }
        catch (IOException error) { throw new UncheckedIOException(error); }
    }

    @Test void enforcesFilenameAndSizeLimitsBeforeRecording() {
        var service = service((key, path, type, size) -> {});
        String maxName = "🐕".repeat(251) + ".png";
        byte[] maxBytes = Arrays.copyOf(PNG, 10_000_000);
        var result = service.upload(owner, MediaUsage.PET_PROFILE, maxName, "image/png", new ByteArrayInputStream(maxBytes));
        var job = jobs.findById(result.jobId()).orElseThrow();
        assertEquals(maxName, job.getFileName());
        assertEquals((long) maxBytes.length, job.getFileSize());
        assertThrows(IllegalArgumentException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "x" + maxName, "image/png", new ByteArrayInputStream(PNG)));
        assertThrows(MediaValidationException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                maxName, "image/png", new ByteArrayInputStream(Arrays.copyOf(maxBytes, maxBytes.length + 1))));
        assertEquals(1, puts);
        assertEquals(1, jobs.created.size());
        assertFalse(Files.exists(temporary));
    }

    @Test void rejectsTooLongFilenameBeforeReadingOrCreatingTemporaryFile() {
        assertFilenameRejectedBeforeReading("x".repeat(252) + ".png");
    }

    @Test void rejectsInvalidUtf8FilenameBeforeReadingOrCreatingTemporaryFile() {
        assertFilenameRejectedBeforeReading("\uD800.png");
    }

    private void assertFilenameRejectedBeforeReading(String filename) {
        var service = service((key, path, type, size) -> fail("unexpected PUT"));
        var input = new ByteArrayInputStream(PNG) {
            int reads;

            @Override public synchronized int read(byte[] buffer, int offset, int length) {
                reads++;
                return super.read(buffer, offset, length);
            }

            @Override public synchronized int read() {
                reads++;
                return super.read();
            }
        };
        assertThrows(IllegalArgumentException.class,
                () -> service.upload(owner, MediaUsage.PET_PROFILE, filename, "image/png", input));
        assertAll(
                () -> assertEquals(0, input.reads, "invalid filenames must be rejected before reading"),
                () -> assertNull(temporary, "invalid filenames must not create a temporary file"),
                () -> assertNull(jobs.attemptedId),
                () -> assertEquals(0, puts));
    }

    enum DbFailure { DUPLICATE, INSERT_FAILED, COMMIT_RESPONSE_LOST }

    @ParameterizedTest @EnumSource(DbFailure.class)
    void neverPutsAfterFailedOrUnconfirmedCommit(DbFailure failure) {
        var service = service((key, path, type, size) -> fail("unexpected PUT"));
        var error = new RuntimeException("simulated " + failure,
                new SQLException("write failed", failure == DbFailure.DUPLICATE ? "23000" : "08006"));
        jobs.onCreate = job -> {
            if (failure == DbFailure.COMMIT_RESPONSE_LOST) jobs.created.add(job);
            throw error;
        };
        var thrown = assertThrows(PreparedUploadException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "a.png", "image/png", new ByteArrayInputStream(PNG)));
        assertSame(error, thrown.getCause());
        assertEquals(jobs.attemptedId, thrown.getJobId());
        assertEquals(failure == DbFailure.COMMIT_RESPONSE_LOST, jobs.findById(thrown.getJobId()).isPresent());
        assertEquals(0, puts);
        assertFalse(Files.exists(temporary));
    }

    @ParameterizedTest
    @EnumSource(value = StorageFailure.class, names = {"KEY_CONFLICT", "STORAGE_REJECTED", "STORAGE_OUTCOME_UNKNOWN"})
    void failedPutLeavesOneTraceablePreparedRecord(StorageFailure failure) {
        var service = service((key, path, type, size) -> { throw new StorageException(failure, key); });
        var thrown = assertThrows(PreparedUploadException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "a.png", "image/png", new ByteArrayInputStream(PNG)));
        var cause = assertInstanceOf(StorageException.class, thrown.getCause());
        var job = jobs.findById(thrown.getJobId()).orElseThrow();
        assertEquals(job.getObjectKey(), cause.getKey());
        assertEquals(failure, cause.getFailure());
        assertEquals("PREPARED", job.getStatus());
        assertEquals(1, jobs.created.size());
        assertEquals(1, puts);
        assertFalse(Files.exists(temporary));
    }

    @Test void cleanupFailureRetainsBothTheStoredResultAndTheRecordedJob() {
        failCleanup = true;
        var service = service((key, path, type, size) -> {});
        var thrown = assertThrows(PreparedUploadException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "a.png", "image/png", new ByteArrayInputStream(PNG)));
        var cause = assertInstanceOf(StoredCleanupException.class, thrown.getCause());
        var job = jobs.findById(thrown.getJobId()).orElseThrow();
        assertEquals(job.getObjectKey(), cause.getStoredObject().getKey());
        assertEquals(PNG.length, cause.getStoredObject().getSize());
        assertEquals(1, puts);
    }

    private PreparedUploadService service(CreateMediaObjectPort storage) {
        return new PreparedUploadService(storage(storage), jobs);
    }

    private CreateMediaStorageService storage(CreateMediaObjectPort storage) {
        var temp = new LocalTemporaryMediaFileAdapter() {
            @Override public Path createTemporaryMediaFile() throws IOException {
                return temporary = Files.createTempFile(directory, "upload-", ".tmp");
            }
            @Override public void deleteTemporaryMediaFile(Path file) throws IOException {
                if (failCleanup) throw new IOException("simulated local cleanup failure");
                super.deleteTemporaryMediaFile(file);
            }
        };
        return new CreateMediaStorageService(new CreateMediaValidationService(new MediaContentSignatureAdapter()),
                (key, path, type, size) -> { puts++; storage.createMediaObject(key, path, type, size); }, temp, temp, temp);
    }

    static class Jobs implements CreateUploadJobUseCase {
        final List<UploadJob> created = new ArrayList<>();
        UUID attemptedId;
        java.util.function.Consumer<UploadJob> onCreate = created::add;
        public void createUploadJob(CreateUploadJobCommand command) {
            var job = new UploadJob(command.getJobId(), command.getObjectKey(), command.getUploaderId(),
                    command.getUsage(), command.getCreatedAt(), command.getUpdatedAt(), command.getFileName(),
                    command.getContentType(), command.getFileSize());
            attemptedId = job.getJobId();
            onCreate.accept(job);
        }
        public Optional<UploadJob> findById(UUID id) {
            return created.stream().filter(job -> job.getJobId().equals(id)).findFirst();
        }
    }

    private static class PreparedUploadService {
        private final CreatePreparedUploadService delegate;
        PreparedUploadService(CreateMediaStorageService storage, Jobs jobs) { this(storage, jobs, ""); }
        PreparedUploadService(CreateMediaStorageService storage, Jobs jobs, String prefix) {
            delegate = new CreatePreparedUploadService(storage, jobs, prefix, java.time.Clock.systemUTC());
        }
        Result upload(UUID uploader, MediaUsage usage, String filename, String type, java.io.InputStream input) {
            var result = delegate.createPreparedUpload(CreatePreparedUploadCommand.of(uploader, usage, filename, type, input));
            return new Result(result.getJobId(), result.getStoredObject());
        }
    }
    private record Result(UUID jobId, com.louiekury.media.storage.application.model.StoredObject storedObject) { }
}
