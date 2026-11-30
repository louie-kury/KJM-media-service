package com.louiekury.media.upload;

import com.louiekury.media.storage.adapter.out.LocalTemporaryMediaFiles;
import com.louiekury.media.storage.application.MediaStorageService;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.port.out.MediaObjectStorage;
import com.louiekury.media.upload.adapter.out.UploadJobPersistenceException;
import com.louiekury.media.upload.application.PreparedUploadException;
import com.louiekury.media.upload.application.PreparedUploadService;
import com.louiekury.media.upload.application.port.out.UploadJobRepository;
import com.louiekury.media.upload.domain.UploadJob;
import com.louiekury.media.validation.adapter.out.FileSignatureDetector;
import com.louiekury.media.validation.application.service.MediaValidationException;
import com.louiekury.media.validation.application.service.MediaValidationService;
import com.louiekury.media.validation.domain.MediaUsage;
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
            assertEquals(job.objectKey(), key);
            assertEquals(UUID.fromString(key).toString(), key);
            assertFalse(key.contains(filename));
            assertEquals(filename, job.fileName());
            assertEquals(owner, job.uploaderId());
            assertEquals(MediaUsage.PET_PROFILE, job.usage());
            assertEquals("PREPARED", job.status());
            assertEquals("image/png", job.contentType());
            assertEquals((long) PNG.length, job.fileSize());
            assertEquals(job.fileSize().longValue(), size);
            assertEquals(job.contentType(), type.getMimeType());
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
            assertEquals(jobs.created.get(index).jobId(), result.jobId());
            assertEquals(jobs.created.get(index).objectKey(), result.storedObject().key());
            assertFalse(Files.exists(temporary));
        }
        assertNotEquals(jobs.created.get(0).jobId(), jobs.created.get(1).jobId());
        assertNotEquals(jobs.created.get(0).objectKey(), jobs.created.get(1).objectKey());
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev/media", "dev/media/", "dev/media//"})
    void recordsAndPutsTheSamePrefixedKey(String prefix) {
        var media = storage((key, path, type, size) -> assertEquals(jobs.created.get(0).objectKey(), key));
        var service = new PreparedUploadService(media, jobs, prefix);
        var result = service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG));

        assertEquals(1, puts);
        String key = result.storedObject().key();
        assertEquals(key, jobs.findById(result.jobId()).orElseThrow().objectKey());
        assertTrue(key.startsWith("dev/media/"));
        String suffix = key.substring("dev/media/".length());
        assertEquals(UUID.fromString(suffix).toString(), suffix);
    }

    @Test void acceptsPrefixAtTheUtf8ObjectKeyLimit() {
        String prefix = "가".repeat(329);
        var service = new PreparedUploadService(storage((key, path, type, size) -> {}), jobs, prefix);
        var result = service.upload(owner, MediaUsage.PET_PROFILE, "a.png", "image/png", new ByteArrayInputStream(PNG));
        assertEquals(1024, result.storedObject().key().getBytes(StandardCharsets.UTF_8).length);
        assertEquals(result.storedObject().key(), jobs.created.get(0).objectKey());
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
        assertEquals(maxName, job.fileName());
        assertEquals((long) maxBytes.length, job.fileSize());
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
        var error = new UploadJobPersistenceException("simulated " + failure,
                new SQLException("write failed", failure == DbFailure.DUPLICATE ? "23000" : "08006"));
        jobs.onCreate = job -> {
            if (failure == DbFailure.COMMIT_RESPONSE_LOST) jobs.created.add(job);
            throw error;
        };
        var thrown = assertThrows(PreparedUploadException.class, () -> service.upload(owner, MediaUsage.PET_PROFILE,
                "a.png", "image/png", new ByteArrayInputStream(PNG)));
        assertSame(error, thrown.getCause());
        assertEquals(jobs.attemptedId, thrown.jobId());
        assertEquals(failure == DbFailure.COMMIT_RESPONSE_LOST, jobs.findById(thrown.jobId()).isPresent());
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
        var job = jobs.findById(thrown.jobId()).orElseThrow();
        assertEquals(job.objectKey(), cause.getKey());
        assertEquals(failure, cause.getFailure());
        assertEquals("PREPARED", job.status());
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
        var job = jobs.findById(thrown.jobId()).orElseThrow();
        assertEquals(job.objectKey(), cause.getStoredObject().key());
        assertEquals(PNG.length, cause.getStoredObject().size());
        assertEquals(1, puts);
    }

    private PreparedUploadService service(MediaObjectStorage storage) {
        return new PreparedUploadService(storage(storage), jobs);
    }

    private MediaStorageService storage(MediaObjectStorage storage) {
        var temp = new LocalTemporaryMediaFiles() {
            @Override public Path create() throws IOException {
                return temporary = Files.createTempFile(directory, "upload-", ".tmp");
            }
            @Override public void delete(Path file) throws IOException {
                if (failCleanup) throw new IOException("simulated local cleanup failure");
                super.delete(file);
            }
        };
        return new MediaStorageService(new MediaValidationService(new FileSignatureDetector()),
                (key, path, type, size) -> { puts++; storage.put(key, path, type, size); }, temp);
    }

    static class Jobs implements UploadJobRepository {
        final List<UploadJob> created = new ArrayList<>();
        UUID attemptedId;
        java.util.function.Consumer<UploadJob> onCreate = created::add;
        public void create(UploadJob job) {
            attemptedId = job.jobId();
            onCreate.accept(job);
        }
        public Optional<UploadJob> findById(UUID id) {
            return created.stream().filter(job -> job.jobId().equals(id)).findFirst();
        }
        public List<UploadJob> findPreparedBefore(java.time.Instant cutoff, int limit,
                com.louiekury.media.upload.application.port.out.UploadJobCursor cursor) {
            throw new UnsupportedOperationException("Candidate lookup is not used by this test");
        }
    }
}
