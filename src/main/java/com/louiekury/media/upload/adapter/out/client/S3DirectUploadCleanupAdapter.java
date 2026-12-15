package com.louiekury.media.upload.adapter.out.client;

import com.louiekury.media.upload.application.port.out.DeleteDirectUploadObjectPort;
import java.util.Objects;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;

public class S3DirectUploadCleanupAdapter implements DeleteDirectUploadObjectPort {
    private final S3Client client;
    private final String bucket;

    public S3DirectUploadCleanupAdapter(S3Client client, String bucket) {
        this.client = Objects.requireNonNull(client);
        this.bucket = Objects.requireNonNull(bucket);
    }

    @Override
    public void deleteIfPresent(String key) {
        deleteIfPresent(key, true);
    }

    void deleteUnversionedIfPresent(String key) {
        deleteIfPresent(key, false);
    }

    private void deleteIfPresent(String key, boolean allowVersioned) {
        HeadObjectResponse object;
        try {
            object = client.headObject(request -> request.bucket(bucket).key(key));
        } catch (S3Exception error) {
            if (error.statusCode() == 404) {
                return;
            }
            throw error;
        }
        String entityTag = object.eTag();
        if (entityTag == null || entityTag.isBlank()) {
            throw new IllegalStateException("A matching ETag is required to delete a direct upload object");
        }
        if (!allowVersioned && object.versionId() != null) {
            throw new IllegalStateException("Versioned photo cleanup requires a separate deletion policy");
        }
        var deletion = DeleteObjectRequest.builder().bucket(bucket).key(key).ifMatch(entityTag);
        if (object.versionId() != null) {
            deletion.versionId(object.versionId());
        }
        client.deleteObject(deletion.build());
    }
}
