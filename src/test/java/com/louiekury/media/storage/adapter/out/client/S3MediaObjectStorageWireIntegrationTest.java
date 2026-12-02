package com.louiekury.media.storage.adapter.out.client;

import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class S3MediaObjectStorageWireIntegrationTest {
    @TempDir
    Path directory;

    @Test
    @DisplayName("조건부 PUT이 충돌하면 원래 객체를 덮어쓰지 않는다")
    void sdkSendsConditionalPutAndDoesNotOverwriteOnConflict() throws Exception {
        byte[] original = {1, 2, 3};
        byte[] replacement = {9, 8, 7};
        var current = new AtomicReference<byte[]>();
        var requests = new AtomicInteger();
        var condition = new AtomicReference<String>();
        var sentChecksum = new AtomicReference<String>();
        var method = new AtomicReference<String>();
        var path = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            condition.set(exchange.getRequestHeaders().getFirst("If-None-Match"));
            sentChecksum.set(exchange.getRequestHeaders().getFirst("x-amz-checksum-sha256"));
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            byte[] body = exchange.getRequestBody().readAllBytes();
            String encoding = exchange.getRequestHeaders().getFirst("Content-Encoding");
            if (encoding != null && encoding.contains("aws-chunked")) {
                body = decodeAwsChunks(body);
            }
            int status = current.compareAndSet(null, body) ? 200 : 412;
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
        try (var storage = storage(server)) {
            Path file = directory.resolve("upload");
            Files.write(file, original);
            String checksum = "A5BYxvLAy0ksUzsKTRTvd8wPeKvMztUofYShogEc+4E=";
            storage.createMediaObject("new-key", file, MediaType.PNG, original.length, checksum);
            assertEquals(1, requests.get());
            assertEquals("PUT", method.get());
            assertEquals("/test-bucket/new-key", path.get());
            assertEquals("*", condition.get());
            assertEquals(checksum, sentChecksum.get());
            assertArrayEquals(original, current.get());
            Files.write(file, replacement);
            var failure = assertThrows(
                StorageException.class,
                () -> storage.createMediaObject("new-key", file, MediaType.PNG, replacement.length)
            );
            assertEquals(StorageFailure.KEY_CONFLICT, failure.getFailure());
            assertEquals(ErrorCode.STORAGE_KEY_CONFLICT, failure.getErrorCode());
            assertEquals("*", condition.get());
            assertEquals(2, requests.get());
            assertArrayEquals(original, current.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("PUT 응답이 유실되면 결과 불명으로 처리하고 재시도하지 않는다")
    void lostResponseIsUnknownAndSdkDoesNotRetry() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.close();
        });
        server.start();
        try (var storage = storage(server)) {
            Path file = directory.resolve("upload");
            Files.write(file, new byte[]{1, 2, 3});
            var failure = assertThrows(
                StorageException.class,
                () -> storage.createMediaObject("unknown-key", file, MediaType.PNG, 3)
            );
            assertEquals(StorageFailure.STORAGE_OUTCOME_UNKNOWN, failure.getFailure());
            assertEquals(ErrorCode.STORAGE_OUTCOME_UNKNOWN, failure.getErrorCode());
            assertNotNull(failure.getCause());
            assertEquals("unknown-key", failure.getKey());
            assertEquals(1, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"RequestTimeout", "RequestTimeoutException"})
    @DisplayName("S3가 HTTP 400으로 요청 타임아웃을 알리면 PUT 결과는 미확정이며 재전송하지 않는다")
    void serviceTimeoutOnBadRequestKeepsOutcomeUnknown(String errorCode) throws Exception {
        var requests = new AtomicInteger();
        var method = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            method.set(exchange.getRequestMethod());
            exchange.getRequestBody().readAllBytes();
            byte[] response = ("<Error><Code>" + errorCode + "</Code><Message>Timed out</Message></Error>")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/xml");
            exchange.sendResponseHeaders(400, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try (var storage = storage(server)) {
            Path file = directory.resolve("upload");
            Files.write(file, new byte[]{1, 2, 3});
            var failure = assertThrows(
                StorageException.class,
                () -> storage.createMediaObject("timeout-key", file, MediaType.PNG, 3)
            );
            assertEquals(1, requests.get());
            assertEquals("PUT", method.get());
            var sdkFailure = assertInstanceOf(S3Exception.class, failure.getCause());
            assertEquals(400, sdkFailure.statusCode());
            assertEquals(errorCode, sdkFailure.awsErrorDetails().errorCode());
            assertEquals(StorageFailure.STORAGE_OUTCOME_UNKNOWN, failure.getFailure());
            assertEquals(ErrorCode.STORAGE_OUTCOME_UNKNOWN, failure.getErrorCode());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("조건부 PUT 응답에 따라 충돌과 거부 및 결과 불명을 구분한다")
    void distinguishesConditionalConflictRejectionAndUnknownOutcomes() throws Exception {
        for (Object[] sample : new Object[][]{{409, "STORAGE_CONCURRENT_CONFLICT"}, {412, "KEY_CONFLICT"},
                {403, "STORAGE_REJECTED"}, {408, "STORAGE_OUTCOME_UNKNOWN"}, {500, "STORAGE_OUTCOME_UNKNOWN"}}) {
            int status = (int) sample[0];
            var requests = new AtomicInteger();
            var path = new AtomicReference<String>();
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                path.set(exchange.getRequestURI().getPath());
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(status, -1);
                exchange.close();
            });
            server.start();
            try (var storage = storage(server)) {
                Path file = directory.resolve("upload-" + status);
                Files.write(file, new byte[]{1, 2, 3});
                var failure = assertThrows(
                    StorageException.class,
                    () -> storage.createMediaObject("original-key", file, MediaType.PNG, 3)
                );
                assertEquals(sample[1], failure.getFailure().name(), "HTTP " + status);
                assertEquals(status == 412 ? "STORAGE_KEY_CONFLICT" : sample[1], failure.getErrorCode().name());
                assertNotNull(failure.getCause());
                assertEquals("original-key", failure.getKey());
                assertEquals("/test-bucket/original-key", path.get());
                assertEquals(1, requests.get(), "HTTP " + status + " must not be retried");
            } finally {
                server.stop(0);
            }
        }
    }

    private static S3MediaObjectStorageAdapter storage(HttpServer server) {
        return new S3MediaObjectStorageAdapter(
            S3Client
                .builder()
                .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .forcePathStyle(true),
            "test-bucket"
        );
    }

    private static byte[] decodeAwsChunks(byte[] wire) throws IOException {
        var input = new ByteArrayInputStream(wire);
        var decoded = new ByteArrayOutputStream();
        while (true) {
            var line = new ByteArrayOutputStream();
            int previous = -1, current;
            while ((current = input.read()) != -1) {
                if (previous == '\r' && current == '\n') {
                    break;
                }
                if (previous != -1) {
                    line.write(previous);
                }
                previous = current;
            }
            if (current == -1) {
                throw new IOException("Incomplete AWS chunk header");
            }
            String header = line.toString(java.nio.charset.StandardCharsets.US_ASCII);
            int size = Integer.parseInt(header.split(";", 2)[0], 16);
            if (size == 0) {
                return decoded.toByteArray();
            }
            byte[] chunk = input.readNBytes(size);
            if (chunk.length != size || input.read() != '\r' || input.read() != '\n') {
                throw new IOException("Incomplete AWS chunk body");
            }
            decoded.write(chunk);
        }
    }
}
