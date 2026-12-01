package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.port.out.CreateTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.GetTemporaryMediaFileOutputPort;
import com.louiekury.media.storage.application.port.out.DeleteTemporaryMediaFilePort;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.service.MediaValidationException;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class CreateMediaStorageIntegrationTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    @TempDir Path directory;

    @Test
    @DisplayName("검증된 파일만 저장하고 임시 파일을 삭제한다")
    void storesOnlyAfterValidationAndCleansTemporaryFile() {
        var temp = new TemporaryFiles();
        var service = new CreateMediaStorageService(validator(), (key, path, type, size) -> {
            assertEquals("fresh-key", key);
            assertEquals(MediaType.PNG, type);
            assertEquals(PNG.length, size);
            try { assertArrayEquals(PNG, Files.readAllBytes(path)); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        }, temp, temp, temp);
        var result = service.createMediaStorage(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), "fresh-key");
        assertEquals("fresh-key", result.getKey());
        assertEquals(MediaType.PNG, result.getType());
        assertEquals(PNG.length, result.getSize());
        assertFalse(Files.exists(temp.path));
    }

    @Test
    @DisplayName("빈 파일과 유형이 다른 파일은 저장 요청 없이 거부한다")
    void rejectsEmptyAndMismatchedFilesWithoutStorageRequest() {
        for (byte[] bytes : new byte[][] {new byte[0], {1, 2, 3}}) {
            var temp = new TemporaryFiles();
            var calls = new AtomicInteger();
            var service = new CreateMediaStorageService(validator(), (k, p, t, s) -> calls.incrementAndGet(), temp, temp, temp);
            assertThrows(MediaValidationException.class, () -> service.createMediaStorage(MediaUsage.POST_ATTACHMENT,
                    "a.png", "image/png", input(bytes), "key"));
            assertEquals(0, calls.get());
            assertFalse(Files.exists(temp.path));
        }
    }

    @Test
    @DisplayName("저장에 실패하면 임시 파일을 삭제하고 원래 실패를 전달한다")
    void storageFailureStillCleansUpAndPreservesFailure() {
        for (StorageFailure failure : new StorageFailure[] {StorageFailure.KEY_CONFLICT,
                StorageFailure.STORAGE_REJECTED, StorageFailure.STORAGE_OUTCOME_UNKNOWN}) {
            var temp = new TemporaryFiles();
            var calls = new AtomicInteger();
            var service = new CreateMediaStorageService(validator(), (k, p, t, s) -> {
                calls.incrementAndGet();
                throw new StorageException(failure, k);
            }, temp, temp, temp);
            var error = assertThrows(StorageException.class, () -> service.createMediaStorage(MediaUsage.POST_ATTACHMENT,
                    "a.png", "image/png", input(PNG), "key"));
            assertEquals(failure, error.getFailure());
            assertEquals("key", error.getKey());
            assertEquals(1, calls.get());
            assertFalse(Files.exists(temp.path));
        }
    }

    @Test
    @DisplayName("저장 후 임시 파일 삭제에 실패하면 저장 결과를 전달한다")
    void reportsStoredResultWhenCleanupFails() {
        var temp = new TemporaryFiles();
        temp.failDelete = true;
        var service = new CreateMediaStorageService(validator(), (k, p, t, s) -> {}, temp, temp, temp);
        var error = assertThrows(StoredCleanupException.class, () -> service.createMediaStorage(MediaUsage.POST_ATTACHMENT,
                "a.png", "image/png", input(PNG), "key"));
        assertEquals("key", error.getStoredObject().getKey());
        assertEquals(PNG.length, error.getStoredObject().getSize());
    }

    @Test
    @DisplayName("검증과 정리가 함께 실패하면 검증 실패를 보존한다")
    void preservesValidationFailureWhenCleanupAlsoFails() {
        var temp = new TemporaryFiles();
        temp.failDelete = true;
        var service = new CreateMediaStorageService(validator(), (k, p, t, s) -> fail("unexpected PUT"), temp, temp, temp);
        var error = assertThrows(MediaValidationException.class, () -> service.createMediaStorage(MediaUsage.POST_ATTACHMENT,
                "a.png", "image/png", input(new byte[0]), "key"));
        assertTrue(error.getSuppressed().length > 0);
    }

    @Test
    @DisplayName("임시 출력 닫기에 실패하면 저장 요청 없이 임시 파일을 삭제한다")
    void closeFailurePreventsStorageAndStillCleansUp() {
        var temp = new TemporaryFiles();
        temp.failClose = true;
        var service = new CreateMediaStorageService(validator(), (k, p, t, s) -> fail("unexpected PUT"), temp, temp, temp);
        assertThrows(RuntimeException.class, () -> service.createMediaStorage(MediaUsage.POST_ATTACHMENT,
                "a.png", "image/png", input(PNG), "key"));
        assertFalse(Files.exists(temp.path));
    }

    @Test
    @DisplayName("임시 파일 생성이나 쓰기에 실패하면 저장 요청을 보내지 않는다")
    void temporaryCreateAndWriteFailuresPreventStorage() {
        for (String phase : new String[] {"create", "open", "write"}) {
            var temp = new TemporaryFiles();
            temp.failPhase = phase;
            var service = new CreateMediaStorageService(validator(), (k, p, t, s) -> fail("unexpected PUT"), temp, temp, temp);
            assertThrows(RuntimeException.class, () -> service.createMediaStorage(MediaUsage.POST_ATTACHMENT,
                    "a.png", "image/png", input(PNG), "key"));
            if (temp.path != null) assertFalse(Files.exists(temp.path));
        }
    }

    @Test
    @DisplayName("이미지 크기가 상한이면 저장하고 한 바이트 초과하면 거부한다")
    void exactImageLimitIsStoredButOneByteOverIsRejected() {
        for (int extra : new int[] {0, 1}) {
            var temp = new TemporaryFiles();
            var calls = new AtomicInteger();
            var service = new CreateMediaStorageService(validator(), (k, p, t, s) -> {
                calls.incrementAndGet();
                assertEquals(10_000_000, s);
            }, temp, temp, temp);
            byte[] image = new byte[10_000_000 + extra];
            System.arraycopy(PNG, 0, image, 0, PNG.length);
            if (extra == 0) service.createMediaStorage(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(image), "key");
            else assertThrows(MediaValidationException.class, () -> service.createMediaStorage(MediaUsage.POST_ATTACHMENT,
                    "a.png", "image/png", input(image), "key"));
            assertEquals(1 - extra, calls.get());
            assertFalse(Files.exists(temp.path));
        }
    }

    private static CreateMediaValidationService validator() { return new CreateMediaValidationService(new MediaContentSignatureAdapter()); }
    private static InputStream input(byte[] bytes) { return new ByteArrayInputStream(bytes); }

    private class TemporaryFiles implements CreateTemporaryMediaFilePort, GetTemporaryMediaFileOutputPort, DeleteTemporaryMediaFilePort {
        Path path;
        boolean failDelete;
        boolean failClose;
        String failPhase;
        public Path createTemporaryMediaFile() throws IOException {
            if ("create".equals(failPhase)) throw new IOException("create failed");
            return path = Files.createTempFile(directory, "media-", ".tmp");
        }
        public OutputStream getTemporaryMediaFileOutput(Path value) throws IOException {
            if ("open".equals(failPhase)) throw new IOException("open failed");
            return new FilterOutputStream(Files.newOutputStream(value)) {
                @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                    if ("write".equals(failPhase)) throw new IOException("write failed");
                    out.write(bytes, offset, length);
                }
                @Override public void close() throws IOException {
                    super.close();
                    if (failClose) throw new IOException("close failed");
                }
            };
        }
        public void deleteTemporaryMediaFile(Path value) throws IOException {
            if (failDelete) throw new IOException("delete failed");
            Files.deleteIfExists(value);
        }
    }
}
