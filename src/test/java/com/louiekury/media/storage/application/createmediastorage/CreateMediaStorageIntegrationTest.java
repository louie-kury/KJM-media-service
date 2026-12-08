package com.louiekury.media.storage.application.createmediastorage;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.StoredCleanupException;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageRequestDto;
import com.louiekury.media.storage.application.port.out.CreateTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.DeleteTemporaryMediaFilePort;
import com.louiekury.media.storage.application.port.out.GetTemporaryMediaFileOutputPort;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import com.louiekury.media.validation.application.service.MediaValidationException;
import com.louiekury.media.validation.domain.ValidationFailure;
import java.io.ByteArrayInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class CreateMediaStorageIntegrationTest {
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    @TempDir
    Path directory;

    @Test
    @DisplayName("저장 키가 비어 있으면 임시 파일을 만들기 전에 입력 오류를 반환한다")
    void rejectsMissingStorageKeyBeforeStaging() {
        var temp = new TemporaryFiles();
        var service = new CreateMediaStorageService(
            validator(),
            (k, p, t, n, checksum) -> fail("unexpected PUT"),
            temp,
            temp,
            temp
        );
        var failure = assertThrows(
            BusinessException.class,
            () -> service
                .createMediaStorage(
                    CreateMediaStorageRequestDto.of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), " ")
                )
        );
        assertEquals(ErrorCode.INVALID_UPLOAD_INPUT, failure.getErrorCode());
        assertNull(temp.path);
    }

    @Test
    @DisplayName("검증된 파일만 저장하고 임시 파일을 삭제한다")
    void storesOnlyAfterValidationAndCleansTemporaryFile() {
        var temp = new TemporaryFiles();
        var service = new CreateMediaStorageService(validator(), (key, path, type, size, checksum) -> {
            assertTrue(temp.outputClosed);
            assertEquals("fresh-key", key);
            assertEquals(MediaType.PNG, type);
            assertEquals(PNG.length, size);
            try {
                assertArrayEquals(PNG, Files.readAllBytes(path));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, temp, temp, temp);
        var command = CreateMediaStorageRequestDto
            .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), "fresh-key");
        var result = service.createMediaStorage(command, validated -> {
            assertTrue(temp.outputClosed);
            assertEquals(MediaType.PNG, validated.getType());
            assertEquals(PNG.length, validated.getSizeBytes());
        });
        assertEquals("fresh-key", result.getKey());
        assertEquals(MediaType.PNG, result.getType());
        assertEquals(PNG.length, result.getSizeBytes());
        assertFalse(Files.exists(temp.path));
    }

    @Test
    @DisplayName("빈 파일과 유형이 다른 파일은 저장 요청 없이 거부한다")
    void rejectsEmptyAndMismatchedFilesWithoutStorageRequest() {
        for (byte[] bytes : new byte[][]{new byte[0], {1, 2, 3}}) {
            var temp = new TemporaryFiles();
            var calls = new AtomicInteger();
            var service = new CreateMediaStorageService(
                validator(),
                (k, p, t, s, checksum) -> calls.incrementAndGet(),
                temp,
                temp,
                temp
            );
            assertThrows(
                MediaValidationException.class,
                () -> service
                    .createMediaStorage(
                        CreateMediaStorageRequestDto
                            .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(bytes), "key")
                    )
            );
            assertEquals(0, calls.get());
            assertFalse(Files.exists(temp.path));
        }
    }

    @Test
    @DisplayName("입력 읽기가 실패하면 임시 출력을 닫고 파일을 삭제하며 호출자의 입력은 열어 둔다")
    void readFailureClosesStagedOutputAndDeletesFile() {
        var temp = new TemporaryFiles();
        var service = new CreateMediaStorageService(
            validator(),
            (k, p, t, s, checksum) -> fail("unexpected PUT"),
            temp,
            temp,
            temp
        );
        var input = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read");
            }

            @Override
            public void close() {
                fail("호출자가 입력을 닫습니다");
            }
        };
        var command = CreateMediaStorageRequestDto.of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input, "key");

        var error = assertThrows(
            MediaValidationException.class,
            () -> service.createMediaStorage(command, result -> fail("준비 기록을 생성하면 안 됩니다"))
        );

        assertEquals(ValidationFailure.READ_ERROR, error.getReason());
        assertTrue(temp.outputClosed);
        assertFalse(Files.exists(temp.path));
    }

    @Test
    @DisplayName("저장에 실패하면 임시 파일을 삭제하고 원래 실패를 전달한다")
    void storageFailureStillCleansUpAndPreservesFailure() {
        for (StorageFailure failure : new StorageFailure[]{StorageFailure.KEY_CONFLICT, StorageFailure.STORAGE_REJECTED,
                StorageFailure.STORAGE_OUTCOME_UNKNOWN}) {
            var temp = new TemporaryFiles();
            var calls = new AtomicInteger();
            var service = new CreateMediaStorageService(validator(), (k, p, t, s, checksum) -> {
                calls.incrementAndGet();
                throw new StorageException(failure, k);
            }, temp, temp, temp);
            var error = assertThrows(
                StorageException.class,
                () -> service
                    .createMediaStorage(
                        CreateMediaStorageRequestDto
                            .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), "key")
                    )
            );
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
        var service = new CreateMediaStorageService(validator(), (k, p, t, s, checksum) -> {
        }, temp, temp, temp);
        var error = assertThrows(
            StoredCleanupException.class,
            () -> service
                .createMediaStorage(
                    CreateMediaStorageRequestDto.of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), "key")
                )
        );
        assertEquals("key", error.getStorageResult().getKey());
        assertEquals(PNG.length, error.getStorageResult().getSizeBytes());
    }

    @Test
    @DisplayName("저장이 완료되고 임시 파일 삭제만 실패하면 발행에 사용할 저장 결과를 반환한다")
    void returnsConfirmedStorageResultForPublicationWhenTemporaryCleanupFails() {
        var temp = new TemporaryFiles();
        temp.failDelete = true;
        var writes = new AtomicInteger();
        var service = new CreateMediaStorageService(
            validator(),
            (key, path, type, size, checksum) -> writes.incrementAndGet(),
            temp,
            temp,
            temp
        );
        var command = CreateMediaStorageRequestDto
            .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), "key");

        var stored = service.createMediaStorageForPublication(command, validated -> {
            assertEquals(PNG.length, validated.getSizeBytes());
        });

        assertEquals("key", stored.getKey());
        assertEquals(PNG.length, stored.getSizeBytes());
        assertEquals(1, writes.get());
    }

    @Test
    @DisplayName("검증과 정리가 함께 실패하면 검증 실패를 보존한다")
    void preservesValidationFailureWhenCleanupAlsoFails() {
        var temp = new TemporaryFiles();
        temp.failDelete = true;
        var service = new CreateMediaStorageService(
            validator(),
            (k, p, t, s, checksum) -> fail("unexpected PUT"),
            temp,
            temp,
            temp
        );
        var error = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaStorage(
                    CreateMediaStorageRequestDto
                        .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(new byte[0]), "key")
                )
        );
        assertTrue(error.getSuppressed().length > 0);
    }

    @Test
    @DisplayName("임시 출력 닫기에 실패하면 저장 요청 없이 임시 파일을 삭제한다")
    void closeFailurePreventsStorageAndStillCleansUp() {
        var temp = new TemporaryFiles();
        temp.failClose = true;
        var service = new CreateMediaStorageService(
            validator(),
            (k, p, t, s, checksum) -> fail("unexpected PUT"),
            temp,
            temp,
            temp
        );
        var error = assertThrows(
            BusinessException.class,
            () -> service
                .createMediaStorage(
                    CreateMediaStorageRequestDto.of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), "key")
                )
        );
        assertEquals(ErrorCode.TEMPORARY_FILE_ERROR, error.getErrorCode());
        assertInstanceOf(IOException.class, error.getCause());
        assertFalse(Files.exists(temp.path));
    }

    @Test
    @DisplayName("임시 파일 생성이나 쓰기에 실패하면 저장 요청을 보내지 않는다")
    void temporaryCreateAndWriteFailuresPreventStorage() {
        for (String phase : new String[]{"create", "open", "write"}) {
            var temp = new TemporaryFiles();
            temp.failPhase = phase;
            var service = new CreateMediaStorageService(
                validator(),
                (k, p, t, s, checksum) -> fail("unexpected PUT"),
                temp,
                temp,
                temp
            );
            var error = assertThrows(
                BusinessException.class,
                () -> service
                    .createMediaStorage(
                        CreateMediaStorageRequestDto
                            .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(PNG), "key")
                    )
            );
            assertEquals(
                phase.equals("write") ? ErrorCode.VALIDATION_WRITE_ERROR : ErrorCode.TEMPORARY_FILE_ERROR,
                error.getErrorCode()
            );
            assertInstanceOf(IOException.class, error.getCause());
            if (temp.path != null) {
                assertFalse(Files.exists(temp.path));
            }
        }
    }

    @Test
    @DisplayName("이미지 크기가 상한이면 저장하고 한 바이트 초과하면 거부한다")
    void exactImageLimitIsStoredButOneByteOverIsRejected() {
        for (int extra : new int[]{0, 1}) {
            var temp = new TemporaryFiles();
            var calls = new AtomicInteger();
            var service = new CreateMediaStorageService(validator(), (k, p, t, s, checksum) -> {
                calls.incrementAndGet();
                assertEquals(10_000_000, s);
            }, temp, temp, temp);
            byte[] image = new byte[10_000_000 + extra];
            System.arraycopy(PNG, 0, image, 0, PNG.length);
            if (extra == 0) {
                service
                    .createMediaStorage(
                        CreateMediaStorageRequestDto
                            .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(image), "key")
                    );
            } else {
                assertThrows(
                    MediaValidationException.class,
                    () -> service
                        .createMediaStorage(
                            CreateMediaStorageRequestDto
                                .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input(image), "key")
                        )
                );
            }
            assertEquals(1 - extra, calls.get());
            assertFalse(Files.exists(temp.path));
        }
    }

    private static CreateMediaValidationService validator() {
        return new CreateMediaValidationService(new MediaContentSignatureAdapter());
    }

    private static InputStream input(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }

    private class TemporaryFiles
        implements
            CreateTemporaryMediaFilePort,
            GetTemporaryMediaFileOutputPort,
            DeleteTemporaryMediaFilePort {
        Path path;
        boolean failDelete;
        boolean failClose;
        boolean outputClosed;
        String failPhase;

        public Path createTemporaryMediaFile() throws IOException {
            if ("create".equals(failPhase)) {
                throw new IOException("create failed");
            }
            return path = Files.createTempFile(directory, "media-", ".tmp");
        }

        public OutputStream getTemporaryMediaFileOutput(Path value) throws IOException {
            if ("open".equals(failPhase)) {
                throw new IOException("open failed");
            }
            return new FilterOutputStream(Files.newOutputStream(value)) {
                @Override
                public void write(byte[] bytes, int offset, int length) throws IOException {
                    if ("write".equals(failPhase)) {
                        throw new IOException("write failed");
                    }
                    out.write(bytes, offset, length);
                }

                @Override
                public void close() throws IOException {
                    super.close();
                    outputClosed = true;
                    if (failClose) {
                        throw new IOException("close failed");
                    }
                }
            };
        }

        public void deleteTemporaryMediaFile(Path value) throws IOException {
            if (failDelete) {
                throw new IOException("delete failed");
            }
            Files.deleteIfExists(value);
        }
    }
}
