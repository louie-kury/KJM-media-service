package com.louiekury.media.storage;

import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.http.ExecutableHttpRequest;
import software.amazon.awssdk.http.HttpExecuteRequest;
import software.amazon.awssdk.http.HttpExecuteResponse;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.SdkHttpResponse;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class S3InspectionStreamTest {
    @Test
    @DisplayName("객체 확인용 GET은 본문을 읽지 않고 응답을 중단한다")
    void abortsGetResponseWithoutReadingItsBody() {
        var reads = new AtomicInteger();
        var aborts = new AtomicInteger();
        var requests = new AtomicInteger();
        InputStream body = new InputStream() {
            @Override
            public int read() {
                reads.incrementAndGet();
                return -1;
            }
        };
        try (var storage = createStorage(() -> {
            if (requests.getAndIncrement() == 0) {
                return notFound();
            }
            return HttpExecuteResponse.builder()
                    .response(SdkHttpResponse.builder().statusCode(200).putHeader("Content-Length", "3").build())
                    .responseBody(AbortableInputStream.create(body, aborts::incrementAndGet))
                    .build();
        })) {
            assertEquals(3, storage.getMediaObjectMetadata("key").orElseThrow().getSize());
            assertEquals(2, requests.get());
            assertEquals(0, reads.get());
            assertEquals(1, aborts.get());
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "-1")
    @DisplayName("HEAD의 객체 길이가 누락되거나 음수이면 조회 실패로 처리한다")
    void rejectsInvalidObjectLength(String contentLength) {
        var response = SdkHttpResponse.builder().statusCode(200);
        if (contentLength != null) {
            response.putHeader("Content-Length", contentLength);
        }

        try (var storage = createStorage(() -> HttpExecuteResponse.builder().response(response.build()).build())) {
            var failure = assertThrows(StorageException.class, () -> storage.getMediaObjectMetadata("key"));
            assertEquals(StorageFailure.STORAGE_READ_ERROR, failure.getFailure());
            assertEquals("key", failure.getKey());
            assertInstanceOf(IllegalStateException.class, failure.getCause());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("HEAD 또는 확인용 GET이 시간 초과되면 조회 실패로 처리하고 원인을 보존한다")
    void preservesTransportFailure(boolean fallbackToGet) {
        var requests = new AtomicInteger();
        var transportFailure = new SocketTimeoutException("S3 request timed out");

        try (var storage = createStorage(() -> {
            if (requests.getAndIncrement() == 0 && fallbackToGet) {
                return notFound();
            }
            throw transportFailure;
        })) {
            var failure = assertThrows(StorageException.class, () -> storage.getMediaObjectMetadata("key"));
            assertEquals(StorageFailure.STORAGE_READ_ERROR, failure.getFailure());
            assertEquals("key", failure.getKey());
            var sdkFailure = assertInstanceOf(SdkClientException.class, failure.getCause());
            assertSame(transportFailure, sdkFailure.getCause());
            assertEquals(fallbackToGet ? 2 : 1, requests.get());
        }
    }

    private static HttpExecuteResponse notFound() {
        return HttpExecuteResponse.builder()
                .response(SdkHttpResponse.builder().statusCode(404).build())
                .build();
    }

    private static S3MediaObjectStorageAdapter createStorage(HttpCall httpCall) {
        SdkHttpClient httpClient = new SdkHttpClient() {
            @Override
            public ExecutableHttpRequest prepareRequest(HttpExecuteRequest request) {
                return new ExecutableHttpRequest() {
                    @Override
                    public HttpExecuteResponse call() throws IOException {
                        return httpCall.execute();
                    }

                    @Override
                    public void abort() { }
                };
            }

            @Override
            public void close() { }
        };
        var builder = S3Client.builder().httpClient(httpClient).region(Region.US_EAST_1)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .forcePathStyle(true);
        return new S3MediaObjectStorageAdapter(builder, "test-bucket");
    }

    @FunctionalInterface
    private interface HttpCall {
        HttpExecuteResponse execute() throws IOException;
    }
}
