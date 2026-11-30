package com.louiekury.media.storage;

import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.http.ExecutableHttpRequest;
import software.amazon.awssdk.http.HttpExecuteRequest;
import software.amazon.awssdk.http.HttpExecuteResponse;
import software.amazon.awssdk.http.SdkHttpClient;
import software.amazon.awssdk.http.SdkHttpResponse;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static org.junit.jupiter.api.Assertions.assertEquals;

class S3InspectionStreamTest {
    @Test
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
        SdkHttpClient httpClient = new SdkHttpClient() {
            @Override
            public ExecutableHttpRequest prepareRequest(HttpExecuteRequest request) {
                return new ExecutableHttpRequest() {
                    @Override
                    public HttpExecuteResponse call() {
                        if (requests.getAndIncrement() == 0) {
                            return HttpExecuteResponse.builder()
                                    .response(SdkHttpResponse.builder().statusCode(404).build())
                                    .build();
                        }
                        return HttpExecuteResponse.builder()
                                .response(SdkHttpResponse.builder().statusCode(200)
                                        .putHeader("Content-Length", "3").build())
                                .responseBody(AbortableInputStream.create(body, aborts::incrementAndGet))
                                .build();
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
        try (var storage = new S3MediaObjectStorageAdapter(builder, "test-bucket")) {
            assertEquals(3, storage.getMediaObjectMetadata("key").orElseThrow().getSize());
            assertEquals(2, requests.get());
            assertEquals(0, reads.get());
            assertEquals(1, aborts.get());
        }
    }
}
