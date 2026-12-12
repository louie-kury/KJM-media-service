package com.louiekury.media.storage.adapter.out.client;

import com.adobe.testing.s3mock.junit5.S3MockExtension;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.upload.adapter.out.client.S3DirectUploadCleanupAdapter;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class S3MockStorageIntegrationTest {
    @RegisterExtension
    static final S3MockExtension S3 = S3MockExtension.builder().silent().withSecureConnection(false).build();
    @TempDir
    Path directory;

    @Test
    @DisplayName("지정한 미완료 객체만 삭제하고 같은 삭제 요청과 늦은 PUT도 처리한다")
    void cleansOnlyTheRequestedKeyAfterLatePut() {
        String bucket = "direct-upload-cleanup-test";
        String target = "direct-upload-objects/expired";
        String retained = "direct-upload-objects/retained";
        byte[] content = {1, 2, 3};
        try (S3Client client = S3.createS3ClientV2()) {
            client.createBucket(b -> b.bucket(bucket));
            client.putObject(b -> b.bucket(bucket).key(retained), RequestBody.fromBytes(content));
            var cleaner = new S3DirectUploadCleanupAdapter(client, bucket);

            cleaner.deleteIfPresent(target);
            client.putObject(b -> b.bucket(bucket).key(target), RequestBody.fromBytes(content));
            cleaner.deleteIfPresent(target);
            cleaner.deleteIfPresent(target);

            var missing = assertThrows(S3Exception.class, () -> client.headObject(b -> b.bucket(bucket).key(target)));
            assertEquals(404, missing.statusCode());
            assertArrayEquals(content, client.getObjectAsBytes(b -> b.bucket(bucket).key(retained)).asByteArray());
        }
    }

    @Test
    @DisplayName("지연된 쓰기가 완료된 뒤 다시 조회하면 객체를 확인할 수 있다")
    void observesObjectAfterDelayedWrite() throws Exception {
        Path file = directory.resolve("delayed.png");
        try (S3Client client = S3.createS3ClientV2();
            S3MediaObjectStorageAdapter storage = new S3MediaObjectStorageAdapter(
                S3Client
                    .builder()
                    .endpointOverride(URI.create(S3.getServiceEndpoint()))
                    .region(Region.US_EAST_1)
                    .forcePathStyle(true)
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"))),
                "observation-test-bucket"
            )) {
            client.createBucket(b -> b.bucket("observation-test-bucket"));
            assertTrue(storage.getMediaObjectMetadata("delayed.png").isEmpty());
            Files.write(file, new byte[]{1, 2, 3});
            storage.createMediaObject("delayed.png", file, MediaType.PNG, 3);
            var observed = storage.getMediaObjectMetadata("delayed.png").orElseThrow();
            assertEquals("delayed.png", observed.getKey());
            assertEquals(3, observed.getSizeBytes());
            assertEquals("image/png", observed.getContentType());
        }
    }

    @Test
    @DisplayName("같은 키에 조건부 PUT이 충돌하면 원래 객체와 요청 지문을 보존한다")
    void conditionalPutPreservesOriginalObjectOnConflict() throws Exception {
        byte[] original = {1, 2, 3};
        byte[] replacement = {4, 5, 6};
        Path file = directory.resolve("upload.png");
        try (S3Client client = S3.createS3ClientV2();
            S3MediaObjectStorageAdapter storage = new S3MediaObjectStorageAdapter(
                S3Client
                    .builder()
                    .endpointOverride(URI.create(S3.getServiceEndpoint()))
                    .region(Region.US_EAST_1)
                    .forcePathStyle(true)
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"))),
                "media-test-bucket"
            )) {
            client.createBucket(b -> b.bucket("media-test-bucket"));
            Files.write(file, original);
            var sha256 = MessageDigest.getInstance("SHA-256");
            String checksum = Base64.getEncoder().encodeToString(sha256.digest(original));
            String requestFingerprint = Base64.getEncoder().encodeToString(sha256.digest(replacement));
            storage
                .createMediaObject("test-file.png", file, MediaType.PNG, original.length, checksum, requestFingerprint);
            assertArrayEquals(
                original,
                client.getObjectAsBytes(b -> b.bucket("media-test-bucket").key("test-file.png")).asByteArray()
            );
            Files.write(file, replacement);
            var error = assertThrows(
                StorageException.class,
                () -> storage.createMediaObject("test-file.png", file, MediaType.PNG, replacement.length)
            );
            assertEquals(StorageFailure.KEY_CONFLICT, error.getFailure());
            var observed = storage.getMediaObjectMetadata("test-file.png").orElseThrow();
            assertEquals(requestFingerprint, observed.getPublicationRequestSha256());
            assertArrayEquals(
                original,
                client.getObjectAsBytes(b -> b.bucket("media-test-bucket").key("test-file.png")).asByteArray()
            );
        }
    }
}
