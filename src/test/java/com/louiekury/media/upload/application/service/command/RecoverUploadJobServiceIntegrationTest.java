package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.upload.application.port.in.command.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.service.command.RecoveryFixture.Jobs;
import com.louiekury.media.upload.domain.UploadJob;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

import static com.louiekury.media.upload.application.service.command.RecoveryFixture.COMPLETED_AT;
import static com.louiekury.media.upload.application.service.command.RecoveryFixture.OTHER_SHA256;
import static com.louiekury.media.upload.application.service.command.RecoveryFixture.RECOVERY_CLOCK;
import static com.louiekury.media.upload.application.service.command.RecoveryFixture.SHA256;
import static com.louiekury.media.upload.application.service.command.RecoveryFixture.job;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RecoverUploadJobServiceIntegrationTest {
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("실제 SDK HEAD의 전체 SHA-256이 일치할 때만 완료하고 쓰기 요청은 보내지 않는다")
    void usesFullObjectWireEvidenceWithoutS3Writes(boolean matches) throws Exception {
        UploadJob job = job("media/wire.png", SHA256);
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().set("Content-Length", "8");
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.getResponseHeaders().set("x-amz-checksum-sha256", matches ? SHA256 : OTHER_SHA256);
            exchange.getResponseHeaders().set("x-amz-checksum-type", "FULL_OBJECT");
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        var builder = S3Client
            .builder()
            .endpointOverride(URI.create("http://127.0.0.1:" + server.getAddress().getPort()))
            .region(Region.US_EAST_1)
            .forcePathStyle(true)
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")));
        List<UploadJob> completed = new ArrayList<>();
        try (var storage = new S3MediaObjectStorageAdapter(builder, "test-bucket")) {
            CompleteUploadJobUseCase completion = candidate -> {
                completed.add(candidate);
                return Optional.of(COMPLETED_AT);
            };
            var service = new RecoverUploadJobService(
                new Jobs(job),
                storage::getMediaObjectMetadata,
                completion,
                RECOVERY_CLOCK
            );

            var result = service.recoverUploadJob(job.getJobId());
            assertEquals(matches ? "COMPLETED" : "METADATA_MISMATCH", result.getStatus().name());
            assertEquals(matches ? List.of(job) : List.of(), completed);
            assertEquals(List.of("HEAD /test-bucket/media/wire.png"), requests);
        } finally {
            server.stop(0);
        }
    }
}
