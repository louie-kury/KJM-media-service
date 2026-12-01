package com.louiekury.media.storage.adapter.out.client;

import com.adobe.testing.s3mock.junit5.S3MockExtension;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class S3MediaObjectReadIntegrationTest {
    @RegisterExtension
    static final S3MockExtension S3 = S3MockExtension.builder().silent().withSecureConnection(false).build();

    @Test
    @DisplayName("서로 다른 키와 빈 객체를 조회하면 각 객체의 바이트를 읽는다")
    void readsDistinctObjectsAndEmptyObject() throws Exception {
        try (var client = S3.createS3ClientV2();
            var storage = storage(URI.create(S3.getServiceEndpoint()), "read-test-bucket")) {
            client.createBucket(b -> b.bucket("read-test-bucket"));
            for (byte[] bytes : new byte[][]{{1, 2, 3}, {9, 8}, {}}) {
                String key = "key-" + bytes.length;
                client
                    .putObject(
                        b -> b.bucket("read-test-bucket").key(key),
                        software.amazon.awssdk.core.sync.RequestBody.fromBytes(bytes)
                    );
                try (var stream = storage.getMediaObject(key)) {
                    assertArrayEquals(bytes, stream.readAllBytes());
                }
            }
            var missing = assertThrows(StorageException.class, () -> storage.getMediaObject("absent"));
            assertEquals(StorageFailure.OBJECT_NOT_FOUND, missing.getFailure());
            assertEquals(ErrorCode.OBJECT_NOT_FOUND, missing.getErrorCode());
        }
    }

    @Test
    @DisplayName("객체 키가 없거나 공백이면 조회를 거부한다")
    void rejectsInvalidKeys() {
        try (var storage = storage(URI.create("http://127.0.0.1:1"), "bucket")) {
            assertThrows(IllegalArgumentException.class, () -> storage.getMediaObject(null));
            assertThrows(IllegalArgumentException.class, () -> storage.getMediaObject("  "));
        }
    }

    @Test
    @DisplayName("조회 오류 중 명시적인 NoSuchKey만 객체 부재로 처리한다")
    void distinguishesExplicitNoSuchKeyFromOtherErrors() throws Exception {
        for (String[] sample : new String[][]{{"404", "NoSuchKey", "OBJECT_NOT_FOUND"},
                {"404", "NoSuchBucket", "STORAGE_READ_ERROR"}, {"404", "", "STORAGE_READ_ERROR"},
                {"403", "AccessDenied", "STORAGE_READ_ERROR"}, {"408", "RequestTimeout", "STORAGE_READ_ERROR"},
                {"500", "InternalError", "STORAGE_READ_ERROR"}}) {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                byte[] body = ("<Error><Code>" + sample[1] + "</Code></Error>").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/xml");
                exchange.sendResponseHeaders(Integer.parseInt(sample[0]), body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            try (var storage = storage(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "bucket")) {
                var error = assertThrows(StorageException.class, () -> storage.getMediaObject("key"));
                assertEquals(sample[2], error.getFailure().name(), sample[0] + " " + sample[1]);
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    @DisplayName("연결에 실패하면 객체 부재 대신 읽기 오류를 반환한다")
    void connectionFailureIsNotReportedAsMissing() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.stop(0);
        try (var storage = storage(URI.create("http://127.0.0.1:" + port), "bucket")) {
            var error = assertThrows(StorageException.class, () -> storage.getMediaObject("key"));
            assertEquals(StorageFailure.STORAGE_READ_ERROR, error.getFailure());
            assertEquals(ErrorCode.STORAGE_READ_ERROR, error.getErrorCode());
        }
    }

    @Test
    @DisplayName("응답 본문이 중간에 끊기면 스트림을 읽을 때 실패한다")
    void incompleteBodyFailsDuringRead() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 100);
            exchange.getResponseBody().write(new byte[]{1, 2, 3});
            try {
                exchange.close();
            } catch (Exception ignored) {
            }
        });
        server.start();
        try (var storage = storage(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "bucket");
            var stream = storage.getMediaObject("key")) {
            assertThrows(IOException.class, stream::readAllBytes);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("큰 응답이 끝나기 전에 스트림을 반환하고 호출자가 중단할 수 있다")
    void returnsStreamBeforeLargeResponseCompletesAndCallerCanCloseEarly() throws Exception {
        var releaseBody = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                exchange.sendResponseHeaders(200, 1024 * 1024);
                exchange.getResponseBody().write(42);
                exchange.getResponseBody().flush();
                releaseBody.await(5, TimeUnit.SECONDS);
                exchange.getResponseBody().write(new byte[1024 * 1024 - 1]);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        var executor = Executors.newSingleThreadExecutor();
        try (var storage = new S3MediaObjectStorageAdapter(
            S3Client
                .builder()
                .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .httpClientBuilder(software.amazon.awssdk.http.apache.ApacheHttpClient.builder().maxConnections(1)),
            "bucket"
        )) {
            var pending = executor.submit(() -> storage.getMediaObject("large"));
            var stream = pending.get(3, TimeUnit.SECONDS);
            try (stream) {
                assertEquals(42, stream.read());
                releaseBody.countDown();
            }
            try (var second = storage.getMediaObject("another")) {
                assertEquals(42, second.read());
                second.readAllBytes();
            }
        } finally {
            releaseBody.countDown();
            executor.shutdownNow();
            server.stop(0);
        }
    }

    @Test
    @DisplayName("응답이 시간 안에 오지 않으면 저장소 읽기 오류를 전달한다")
    void delayedResponseTimesOutAsStorageError() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var release = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try (var storage = new S3MediaObjectStorageAdapter(
            S3Client
                .builder()
                .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .overrideConfiguration(c -> c.apiCallAttemptTimeout(Duration.ofMillis(300))),
            "bucket"
        )) {
            var error = assertThrows(StorageException.class, () -> storage.getMediaObject("key"));
            assertEquals(StorageFailure.STORAGE_READ_ERROR, error.getFailure());
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    @Test
    @DisplayName("응답 본문이 멈춰도 스트림을 닫으면 연결을 해제한다")
    void closeDoesNotWaitForStalledBodyAndReleasesConnection() throws Exception {
        var release = new CountDownLatch(1);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var serverThreads = Executors.newCachedThreadPool();
        var caller = Executors.newSingleThreadExecutor();
        server.setExecutor(serverThreads);
        server.createContext("/", exchange -> {
            try {
                if (exchange.getRequestURI().getPath().endsWith("/stalled")) {
                    exchange.sendResponseHeaders(200, 1024 * 1024);
                    exchange.getResponseBody().write(42);
                    exchange.getResponseBody().flush();
                    release.await(10, TimeUnit.SECONDS);
                } else {
                    exchange.sendResponseHeaders(200, 1);
                    exchange.getResponseBody().write(7);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        var storage = new S3MediaObjectStorageAdapter(
            S3Client
                .builder()
                .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .httpClientBuilder(
                    software.amazon.awssdk.http.apache.ApacheHttpClient
                        .builder()
                        .maxConnections(1)
                        .connectionAcquisitionTimeout(Duration.ofSeconds(2))
                ),
            "bucket"
        );
        try {
            var stream = storage.getMediaObject("stalled");
            assertEquals(42, stream.read());
            var close = caller.submit(() -> {
                stream.close();
                return null;
            });
            close.get(2, TimeUnit.SECONDS);
            assertEquals(1, release.getCount(), "server must still be stalled while closing");
            try (var second = storage.getMediaObject("next")) {
                assertEquals(7, second.read());
            }
        } finally {
            release.countDown();
            caller.shutdownNow();
            server.stop(0);
            storage.close();
            serverThreads.shutdownNow();
        }
    }

    private static S3MediaObjectStorageAdapter storage(URI endpoint, String bucket) {
        return new S3MediaObjectStorageAdapter(
            S3Client
                .builder()
                .endpointOverride(endpoint)
                .region(Region.US_EAST_1)
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"))),
            bucket
        );
    }
}
