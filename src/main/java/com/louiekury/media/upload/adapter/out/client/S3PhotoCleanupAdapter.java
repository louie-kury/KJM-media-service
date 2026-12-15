package com.louiekury.media.upload.adapter.out.client;

import com.louiekury.media.upload.application.port.out.DeletePhotoObjectPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;

@Component
@ConditionalOnProperty(name = "media.photo-cleanup.enabled", havingValue = "true")
public class S3PhotoCleanupAdapter implements DeletePhotoObjectPort {
    private final S3Client client;
    private final String bucket;
    private final S3DirectUploadCleanupAdapter deletion;

    public S3PhotoCleanupAdapter(
        @Qualifier("photoCleanupS3Client") S3Client client,
        @Value("${media.s3.bucket}") String bucket
    ) {
        this.client = client;
        this.bucket = bucket;
        this.deletion = new S3DirectUploadCleanupAdapter(client, bucket);
    }

    @Override
    public void deleteIfPresent(String objectKey) {
        if (client.getBucketVersioning(request -> request.bucket(bucket)).statusAsString() != null) {
            throw new IllegalStateException("Versioned photo cleanup requires a separate deletion policy");
        }
        deletion.deleteUnversionedIfPresent(objectKey);
    }
}
