package com.louiekury.media.validation.application.createmediavalidation;

import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationRequestDto;
import com.louiekury.media.validation.application.service.MediaValidationException;
import com.louiekury.media.validation.domain.ValidationFailure;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class CreateMediaValidationIntegrationTest {
    private final CreateMediaValidationService service = new CreateMediaValidationService(
        new MediaContentSignatureAdapter()
    );
    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0};
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
    private static final byte[] WEBP = {'R', 'I', 'F', 'F', 8, 0, 0, 0, 'W', 'E', 'B', 'P'};
    private static final byte[] MP4 = {0, 0, 0, 20, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0, 'i', 's', 'o',
            'm'};

    @Test
    @DisplayName("이미지는 모든 용도에서 허용하고 MP4는 게시글 첨부에서만 허용한다")
    void acceptsImagesForEveryUsageAndMp4ForPost() {
        for (MediaUsage usage : MediaUsage.values()) {
            valid(usage, "a.jpg", "image/jpeg", JPEG, MediaType.JPEG);
            valid(usage, "a.png", "image/png", PNG, MediaType.PNG);
            valid(usage, "a.webp", "image/webp", WEBP, MediaType.WEBP);
        }
        valid(MediaUsage.POST_ATTACHMENT, "a.mp4", "video/mp4", MP4, MediaType.MP4);
        for (MediaUsage usage : MediaUsage.values()) {
            if (usage != MediaUsage.POST_ATTACHMENT) {
                failure(ValidationFailure.UNSUPPORTED_TYPE, usage, "a.mp4", "video/mp4", MP4);
            }
        }
    }

    @Test
    @DisplayName("유형별 상한보다 한 바이트 작거나 같으면 허용하고 한 바이트 초과하면 거부한다")
    void acceptsExactLimitsAndRejectsOneExtraByte() {
        for (Object[] sample : new Object[][]{{"a.jpg", "image/jpeg", JPEG, 10_000_000L},
                {"a.png", "image/png", PNG, 10_000_000L}, {"a.webp", "image/webp", WEBP, 10_000_000L},
                {"a.mp4", "video/mp4", MP4, 100_000_000L}}) {
            String name = (String) sample[0], mime = (String) sample[1];
            byte[] prefix = (byte[]) sample[2];
            long limit = (long) sample[3];
            for (long acceptedBytes : new long[]{limit - 1, limit}) {
                var command = CreateMediaValidationRequestDto
                    .of(
                        MediaUsage.POST_ATTACHMENT,
                        name,
                        mime,
                        sized(prefix, acceptedBytes),
                        OutputStream.nullOutputStream()
                    );
                assertEquals(acceptedBytes, service.createMediaValidation(command).getSizeBytes());
            }
            var ex = assertThrows(
                MediaValidationException.class,
                () -> service
                    .createMediaValidation(
                        CreateMediaValidationRequestDto
                            .of(
                                MediaUsage.POST_ATTACHMENT,
                                name,
                                mime,
                                sized(prefix, limit + 1),
                                OutputStream.nullOutputStream()
                            )
                    )
            );
            assertEquals(ValidationFailure.FILE_TOO_LARGE, ex.getReason());
            assertEquals(ErrorCode.FILE_TOO_LARGE, ex.getErrorCode());
        }
    }

    @Test
    @DisplayName("용도와 유형이 유효하지 않거나 내용이 비었거나 불일치하면 해당 검증 오류를 전달한다")
    void rejectsEmptyTruncatedUnknownAndConflictingInputs() {
        failure(ValidationFailure.UNSUPPORTED_USAGE, null, "a.jpg", "image/jpeg", JPEG);
        failure(ValidationFailure.UNSUPPORTED_TYPE, MediaUsage.POST_ATTACHMENT, "a.gif", "image/gif", JPEG);
        failure(ValidationFailure.UNSUPPORTED_TYPE, MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg; invalid", JPEG);
        failure(ValidationFailure.TYPE_MISMATCH, MediaUsage.POST_ATTACHMENT, "a.jpg", "image/png", JPEG);
        failure(ValidationFailure.TYPE_MISMATCH, MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg", PNG);
        failure(ValidationFailure.EMPTY_FILE, MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg", new byte[0]);
        failure(
            ValidationFailure.UNKNOWN_CONTENT,
            MediaUsage.POST_ATTACHMENT,
            "a.png",
            "image/png",
            Arrays.copyOf(PNG, 7)
        );
        failure(
            ValidationFailure.UNKNOWN_CONTENT,
            MediaUsage.POST_ATTACHMENT,
            "a.mp4",
            "video/mp4",
            Arrays.copyOf(MP4, 16)
        );
    }

    @Test
    @DisplayName("입력이 조각나거나 한 번에 읽은 바이트가 없어도 전체 파일을 검증한다")
    void handlesFragmentedAndZeroLengthReads() {
        InputStream in = new ByteArrayInputStream(PNG) {
            private boolean first = true;

            @Override
            public synchronized int read(byte[] b, int off, int len) {
                if (first) {
                    first = false;
                    return 0;
                }
                return super.read(b, off, Math.min(len, 1));
            }
        };
        var out = new ByteArrayOutputStream();
        var result = service
            .createMediaValidation(
                CreateMediaValidationRequestDto.of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", in, out)
            );
        assertEquals(PNG.length, result.getSizeBytes());
        assertArrayEquals(PNG, out.toByteArray());
    }

    @Test
    @DisplayName("입력 읽기 실패와 임시 출력 쓰기 실패를 구분한다")
    void distinguishesReadAndWriteFailures() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read");
            }
        };
        var read = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg", broken, OutputStream.nullOutputStream())
                )
        );
        assertEquals(ValidationFailure.READ_ERROR, read.getReason());
        assertEquals(ErrorCode.VALIDATION_READ_ERROR, read.getErrorCode());
        OutputStream brokenOutput = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write");
            }
        };
        var write = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(
                            MediaUsage.POST_ATTACHMENT,
                            "a.jpg",
                            "image/jpeg",
                            new ByteArrayInputStream(JPEG),
                            brokenOutput
                        )
                )
        );
        assertEquals(ValidationFailure.WRITE_ERROR, write.getReason());
        assertEquals(ErrorCode.VALIDATION_WRITE_ERROR, write.getErrorCode());
    }

    @Test
    @DisplayName("MP4 파일 유형 박스가 읽기 버퍼보다 커도 검증에 성공한다")
    void acceptsMp4WithFileTypeBoxLargerThanReadBuffer() {
        byte[] box = new byte[4100];
        System.arraycopy(MP4, 0, box, 0, MP4.length);
        box[0] = 0;
        box[1] = 0;
        box[2] = 16;
        box[3] = 4;
        valid(MediaUsage.POST_ATTACHMENT, "large-ftyp.mp4", "video/mp4", box, MediaType.MP4);
    }

    private static final byte[] AUDIO_MP4 = {0, 0, 0, 20, 'f', 't', 'y', 'p', 'M', '4', 'A', ' ', 0, 0, 0, 0, 'm', 'p',
            '4', '2'};

    @Test
    @DisplayName("첫 4096바이트에서 식별되지 않아도 뒤에서 MP4 브랜드를 확인하면 허용한다")
    void recognizesCompatibleBrandAfterPrefix() {
        byte[] box = new byte[4100];
        ByteBuffer.wrap(box).putInt(box.length).put(new byte[]{'f', 't', 'y', 'p'});
        System.arraycopy(new byte[]{'m', 'p', '4', '2'}, 0, box, 4096, 4);

        assertTrue(new MediaContentSignatureAdapter().getMediaContentType(box, 4096).isEmpty());
        valid(MediaUsage.POST_ATTACHMENT, "late.mp4", "video/mp4", box, MediaType.MP4);
    }

    @Test
    @DisplayName("검증 성공과 실패 모두 호출자가 입력과 출력을 닫는다")
    void leavesBothStreamsOpen() {
        for (byte[] payload : new byte[][]{PNG, new byte[]{0}}) {
            var input = new ByteArrayInputStream(payload) {
                @Override
                public void close() {
                    fail("검증 서비스가 입력을 닫았습니다");
                }
            };
            var output = new ByteArrayOutputStream() {
                @Override
                public void close() {
                    fail("검증 서비스가 출력을 닫았습니다");
                }
            };
            var command = CreateMediaValidationRequestDto
                .of(MediaUsage.POST_ATTACHMENT, "a.png", "image/png", input, output);
            if (payload.length == PNG.length) {
                assertEquals(MediaType.PNG, service.createMediaValidation(command).getType());
            } else {
                assertEquals(
                    ValidationFailure.UNKNOWN_CONTENT,
                    assertThrows(MediaValidationException.class, () -> service.createMediaValidation(command))
                        .getReason()
                );
            }
        }
    }

    @Test
    @DisplayName("오디오 주 브랜드는 직접 판별할 때 MP4로 인식하지 않는다")
    void rejectsAudioMajorBrandInDirectDetection() {
        var detector = new MediaContentSignatureAdapter();
        assertTrue(detector.getMediaContentType(AUDIO_MP4, AUDIO_MP4.length).isEmpty());
    }

    @Test
    @DisplayName("오디오 주 브랜드를 나누어 전달해도 MP4로 인식하지 않는다")
    void rejectsAudioMajorBrandInFragmentedScanner() {
        var scanner = new MediaContentSignatureAdapter().createMp4Scanner();
        for (byte value : AUDIO_MP4) {
            scanner.accept(new byte[]{value}, 1);
        }
        assertTrue(scanner.result().isEmpty());
    }

    @Test
    @DisplayName("오디오 주 브랜드를 가진 파일은 동영상 업로드로 허용하지 않는다")
    void rejectsAudioMajorBrandInService() {
        failure(ValidationFailure.UNKNOWN_CONTENT, MediaUsage.POST_ATTACHMENT, "audio.mp4", "video/mp4", AUDIO_MP4);
    }

    @Test
    @DisplayName("파일 유형 박스가 잘못되면 전체 파일을 읽거나 쓰기 전에 거부한다")
    void rejectsInvalidFileTypeBoxWithoutReadingOrWritingWholeFile() {
        for (byte[] invalid : new byte[][]{{0, 0, 0, 12, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0},
                {0, 0, 0, 20, 'n', 'o', 'p', 'e', 'i', 's', 'o', 'm', 0, 0, 0, 0}}) {
            rejectsInvalidFileTypeBoxWithoutReadingOrWritingWholeFile(invalid);
        }
    }

    private void rejectsInvalidFileTypeBoxWithoutReadingOrWritingWholeFile(byte[] invalid) {
        InputStream source = sized(invalid, 10_000_000);
        long[] read = {0}, written = {0};
        InputStream counted = new FilterInputStream(source) {
            @Override
            public int read() throws IOException {
                int value = in.read();
                if (value >= 0) {
                    read[0]++;
                }
                return value;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = in.read(b, off, len);
                if (n > 0) {
                    read[0] += n;
                }
                return n;
            }
        };
        OutputStream output = new OutputStream() {
            @Override
            public void write(int b) {
                written[0]++;
            }

            @Override
            public void write(byte[] b, int off, int len) {
                written[0] += len;
            }
        };
        var error = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(MediaUsage.POST_ATTACHMENT, "invalid.mp4", "video/mp4", counted, output)
                )
        );
        assertEquals(ValidationFailure.UNKNOWN_CONTENT, error.getReason());
        assertTrue(read[0] <= 4096, "확실히 잘못된 헤더를 확인한 후 파일 전체를 읽으면 안 됩니다");
        assertTrue(written[0] <= 4096, "잘못된 파일 전체를 임시 출력에 기록하면 안 됩니다");
    }

    @Test
    @DisplayName("큰 파일 유형 박스가 잘렸거나 버퍼 이후에 이미지 브랜드가 있으면 거부한다")
    void rejectsTruncatedLargeFileTypeBoxAndImageBrandBeyondReadBuffer() {
        byte[] box = new byte[4100];
        System.arraycopy(MP4, 0, box, 0, MP4.length);
        box[2] = 16;
        box[3] = 4;
        failure(
            ValidationFailure.UNKNOWN_CONTENT,
            MediaUsage.POST_ATTACHMENT,
            "a.mp4",
            "video/mp4",
            Arrays.copyOf(box, 4096)
        );
        System.arraycopy(new byte[]{'h', 'e', 'i', 'c'}, 0, box, 4096, 4);
        failure(ValidationFailure.UNKNOWN_CONTENT, MediaUsage.POST_ATTACHMENT, "a.mp4", "video/mp4", box);
    }

    @Test
    @DisplayName("일반 파일 유형 박스의 선언 크기가 상한을 초과하면 일찍 거부한다")
    void rejectsOversizeDeclaredNormalFileTypeBoxEarly() {
        assertOversizeFileTypeBoxRejectedEarly(false);
    }

    @Test
    @DisplayName("확장 헤더를 나누어 읽어도 선언 크기가 상한을 초과하면 일찍 거부한다")
    void rejectsOversizeDeclaredExtendedFileTypeBoxEarlyWithFragmentedHeader() {
        assertOversizeFileTypeBoxRejectedEarly(true);
    }

    @Test
    @DisplayName("파일 유형 박스가 동영상 크기 상한과 같으면 허용한다")
    void acceptsFileTypeBoxAtVideoSizeLimit() {
        for (boolean extended : new boolean[]{false, true}) {
            var result = service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(
                            MediaUsage.POST_ATTACHMENT,
                            "a.mp4",
                            "video/mp4",
                            sized(fileTypeBox(100_000_000L, extended), 100_000_000L),
                            OutputStream.nullOutputStream()
                        )
                );
            assertEquals(100_000_000L, result.getSizeBytes());
        }
    }

    private void assertOversizeFileTypeBoxRejectedEarly(boolean extended) {
        InputStream source = sized(fileTypeBox(100_000_004L, extended), 100_000_004L);
        long[] read = {0}, written = {0};
        InputStream counted = new FilterInputStream(source) {
            @Override
            public int read() throws IOException {
                int value = in.read();
                if (value >= 0) {
                    read[0]++;
                }
                return value;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int n = in.read(b, off, extended ? Math.min(len, 3) : len);
                if (n > 0) {
                    read[0] += n;
                }
                return n;
            }
        };
        OutputStream output = new OutputStream() {
            @Override
            public void write(int b) {
                written[0]++;
            }

            @Override
            public void write(byte[] b, int off, int len) {
                written[0] += len;
            }
        };
        assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(MediaUsage.POST_ATTACHMENT, "a.mp4", "video/mp4", counted, output)
                )
        );
        assertTrue(read[0] <= 4096, "파일 제한을 초과하는 ftyp 크기 확인 후 추가로 읽으면 안 됩니다");
        assertEquals(0, written[0], "파일 제한을 초과하는 ftyp는 임시 출력에 쓰면 안 됩니다");
    }

    private byte[] fileTypeBox(long size, boolean extended) {
        var bytes = java.nio.ByteBuffer.allocate(extended ? 24 : 16);
        bytes.putInt(extended ? 1 : (int) size).put(new byte[]{'f', 't', 'y', 'p'});
        if (extended) {
            bytes.putLong(size);
        }
        bytes.put(new byte[]{'i', 's', 'o', 'm'}).putInt(0);
        return bytes.array();
    }

    @Test
    @DisplayName("일부 바이트를 임시 출력한 뒤 크기를 초과하면 크기 오류를 전달한다")
    void rejectsOversizeAfterWritingPartialTemporaryOutput() {
        var out = new ByteArrayOutputStream();
        var ex = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg", sized(JPEG, 10_000_001), out)
                )
        );
        assertEquals(ValidationFailure.FILE_TOO_LARGE, ex.getReason());
        assertTrue(out.size() > 0, "실패해도 임시 출력이 존재하므로 호출자가 폐기해야 합니다");
    }

    @Test
    @DisplayName("일부 바이트를 임시 출력한 뒤 입력이 끊기면 읽기 오류를 전달한다")
    void rejectsReadFailureAfterWritingPartialTemporaryOutput() {
        InputStream broken = new InputStream() {
            private final InputStream first = sized(JPEG, 4096);

            @Override
            public int read() throws IOException {
                int value = first.read();
                if (value < 0) {
                    throw new IOException("read");
                }
                return value;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int count = first.read(b, off, len);
                if (count < 0) {
                    throw new IOException("read");
                }
                return count;
            }
        };
        var out = new ByteArrayOutputStream();
        var ex = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto.of(MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg", broken, out)
                )
        );
        assertEquals(ValidationFailure.READ_ERROR, ex.getReason());
        assertTrue(out.size() > 0, "실패해도 임시 출력이 존재하므로 호출자가 폐기해야 합니다");
    }

    @Test
    @DisplayName("일부 바이트를 임시 출력한 뒤 출력이 실패하면 쓰기 오류를 전달한다")
    void rejectsWriteFailureAfterWritingPartialTemporaryOutput() {
        var out = new ByteArrayOutputStream();
        OutputStream broken = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("write");
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                if (out.size() != 0) {
                    throw new IOException("write");
                }
                out.write(b, off, len);
            }
        };
        var ex = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg", sized(JPEG, 8192), broken)
                )
        );
        assertEquals(ValidationFailure.WRITE_ERROR, ex.getReason());
        assertTrue(out.size() > 0, "실패해도 임시 출력이 존재하므로 호출자가 폐기해야 합니다");
    }

    @Test
    @DisplayName("검증 실패 시 호출자가 임시 파일을 폐기하고 성공한 파일만 완료 처리한다")
    void exampleCallerDiscardsFailureAndPromotesOnlySuccess(@TempDir Path directory) throws IOException {
        Path temporary = directory.resolve("upload.tmp");
        Path completed = directory.resolve("upload.jpg");
        assertThrows(
            MediaValidationException.class,
            () -> exampleCaller(temporary, completed, sized(JPEG, 10_000_001))
        );
        assertFalse(Files.exists(temporary));
        assertFalse(Files.exists(completed));

        exampleCaller(temporary, completed, new ByteArrayInputStream(JPEG));
        assertFalse(Files.exists(temporary));
        assertArrayEquals(JPEG, Files.readAllBytes(completed));
    }

    // 테스트 전용 호출자: 실제 서비스의 임시 파일 폐기 구현 여부를 뜻하지 않습니다.
    private void exampleCaller(Path temporary, Path completed, InputStream input) throws IOException {
        try {
            try (var output = Files.newOutputStream(temporary)) {
                service
                    .createMediaValidation(
                        CreateMediaValidationRequestDto
                            .of(MediaUsage.POST_ATTACHMENT, "a.jpg", "image/jpeg", input, output)
                    );
            }
            Files.move(temporary, completed);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void valid(MediaUsage usage, String name, String mime, byte[] bytes, MediaType type) {
        var out = new ByteArrayOutputStream();
        var result = service
            .createMediaValidation(
                CreateMediaValidationRequestDto.of(usage, name, mime, new ByteArrayInputStream(bytes), out)
            );
        assertEquals(type, result.getType());
        assertEquals(bytes.length, result.getSizeBytes());
        assertArrayEquals(bytes, out.toByteArray());
    }

    private void failure(ValidationFailure expected, MediaUsage usage, String name, String mime, byte[] bytes) {
        var ex = assertThrows(
            MediaValidationException.class,
            () -> service
                .createMediaValidation(
                    CreateMediaValidationRequestDto
                        .of(usage, name, mime, new ByteArrayInputStream(bytes), OutputStream.nullOutputStream())
                )
        );
        assertEquals(expected, ex.getReason());
        assertEquals(expected.name(), ex.getErrorCode().name());
    }

    private InputStream sized(byte[] prefix, long size) {
        return new InputStream() {
            long offset;

            @Override
            public int read() {
                return offset >= size ? -1 : offset < prefix.length ? prefix[(int) offset++] & 255 : advance();
            }

            private int advance() {
                offset++;
                return 0;
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (offset >= size) {
                    return -1;
                }
                int count = (int) Math.min(len, size - offset);
                int copied = (int) Math.min(count, Math.max(0, prefix.length - offset));
                if (copied > 0) {
                    System.arraycopy(prefix, (int) offset, b, off, copied);
                }
                Arrays.fill(b, off + copied, off + count, (byte) 0);
                offset += count;
                return count;
            }
        };
    }
}
