package com.louiekury.media.storage.adapter.out.client;

import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class S3ObjectInspectionIntegrationTest {
    @Test
    @DisplayName("HEAD가 성공하면 응답 본문을 읽지 않고 메타데이터를 반환한다")
    void headReturnsMetadataWithoutReadingBody() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            assertEquals("HEAD", exchange.getRequestMethod());
            exchange.getResponseHeaders().set("Content-Length", "3");
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try (var storage = storage(server)) {
            var object = storage.getMediaObjectMetadata("original-key").orElseThrow();
            assertEquals("original-key", object.getKey());
            assertEquals(3, object.getSizeBytes());
            assertEquals("image/png", object.getContentType());
            assertNull(object.getChecksumSha256());
            assertEquals(1, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("HEAD가 404이면 GET의 명시적인 NoSuchKey 응답으로 부재를 확인한다")
    void head404RequiresExplicitNoSuchKeyFromGet() throws Exception {
        for (String code : new String[]{"NoSuchKey", "NoSuchBucket", "Unknown"}) {
            var requests = new AtomicInteger();
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                if (exchange.getRequestMethod().equals("HEAD")) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    byte[] body = ("<Error><Code>" + code + "</Code></Error>").getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(404, body.length);
                    exchange.getResponseBody().write(body);
                }
                exchange.close();
            });
            server.start();
            try (var storage = storage(server)) {
                if (code.equals("NoSuchKey")) {
                    assertTrue(storage.getMediaObjectMetadata("key").isEmpty());
                } else {
                    assertEquals(
                        StorageFailure.STORAGE_READ_ERROR,
                        assertThrows(StorageException.class, () -> storage.getMediaObjectMetadata("key")).getFailure()
                    );
                }
                assertEquals(2, requests.get());
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    @DisplayName("객체 키가 유효하지 않으면 S3 호출 없이 거부한다")
    void rejectsInvalidKeyWithoutCallingS3() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.close();
        });
        server.start();
        try (var storage = storage(server)) {
            assertThrows(IllegalArgumentException.class, () -> storage.getMediaObjectMetadata(null));
            assertThrows(IllegalArgumentException.class, () -> storage.getMediaObjectMetadata("  "));
            assertEquals(0, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("객체 크기가 0이어도 길이와 체크섬 종류를 보존한다")
    void zeroLengthAndChecksumTypesArePreserved() throws Exception {
        for (String type : new String[]{"FULL_OBJECT", "COMPOSITE"}) {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                exchange.getResponseHeaders().set("Content-Length", "0");
                exchange.getResponseHeaders().set("x-amz-checksum-sha256", "YWJj");
                exchange.getResponseHeaders().set("x-amz-checksum-type", type);
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            try (var storage = storage(server)) {
                var object = storage.getMediaObjectMetadata("key").orElseThrow();
                assertEquals(0, object.getSizeBytes());
                assertEquals(type, object.getChecksumType());
                if (type.equals("FULL_OBJECT")) {
                    assertEquals("YWJj", object.getChecksumSha256());
                } else {
                    assertNull(object.getChecksumSha256());
                }
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    @DisplayName("HEAD가 권한 또는 서버 오류를 반환하면 조회 실패로 처리한다")
    void headErrorsRemainFailures() throws Exception {
        for (int status : new int[]{403, 500}) {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                exchange.sendResponseHeaders(status, -1);
                exchange.close();
            });
            server.start();
            try (var storage = storage(server)) {
                assertEquals(
                    StorageFailure.STORAGE_READ_ERROR,
                    assertThrows(StorageException.class, () -> storage.getMediaObjectMetadata("key")).getFailure()
                );
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    @DisplayName("HEAD가 404여도 GET이 성공하면 관찰한 메타데이터를 반환한다")
    void getSuccessAfterHead404ReturnsObservedMetadata() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            if (exchange.getRequestMethod().equals("HEAD")) {
                exchange.sendResponseHeaders(404, -1);
            } else {
                exchange.getResponseHeaders().set("Content-Type", "image/png");
                exchange.sendResponseHeaders(200, 3);
                exchange.getResponseBody().write(new byte[]{1, 2, 3});
            }
            exchange.close();
        });
        server.start();
        try (var storage = storage(server)) {
            var object = storage.getMediaObjectMetadata("key").orElseThrow();
            assertEquals(3, object.getSizeBytes());
            assertEquals("image/png", object.getContentType());
            assertEquals(2, requests.get());
        } finally {
            server.stop(0);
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
}
