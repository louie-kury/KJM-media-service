package com.louiekury.media.storage.adapter.out.client;

import com.louiekury.media.shared.MediaType;
import com.louiekury.media.storage.application.StorageException;
import com.louiekury.media.storage.application.StorageFailure;
import com.louiekury.media.storage.application.model.ObservedObject;
import com.louiekury.media.storage.application.port.out.CreateMediaObjectPort;
import com.louiekury.media.storage.application.port.out.GetMediaObjectMetadataPort;
import com.louiekury.media.storage.application.port.out.GetMediaObjectPort;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

public class S3MediaObjectStorageAdapter
    implements
        CreateMediaObjectPort,
        GetMediaObjectPort,
        GetMediaObjectMetadataPort,
        AutoCloseable {
    private static final String PUBLICATION_REQUEST_SHA256 = "media-request-sha256";

    private final S3Client client;
    private final String bucket;

    public S3MediaObjectStorageAdapter(S3ClientBuilder builder, String bucket) {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalArgumentException("bucket is required");
        }
        this.bucket = bucket;
        this.client = Objects
            .requireNonNull(builder)
            .overrideConfiguration(c -> c.retryStrategy(r -> r.maxAttempts(1)))
            .build();
    }

    @Override
    public Optional<ObservedObject> getMediaObjectMetadata(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key is required");
        }
        try {
            var response = client
                .headObject(
                    HeadObjectRequest.builder().bucket(bucket).key(key).checksumMode(ChecksumMode.ENABLED).build()
                );
            return Optional
                .of(
                    observed(
                        key,
                        response.contentLength(),
                        response.contentType(),
                        response.checksumSHA256(),
                        response.checksumTypeAsString(),
                        response.metadata().get(PUBLICATION_REQUEST_SHA256)
                    )
                );
        } catch (S3Exception error) {
            if (error.statusCode() == 404) {
                return inspectWithGet(key);
            }
            throw new StorageException(StorageFailure.STORAGE_READ_ERROR, key, error);
        } catch (SdkClientException error) {
            throw new StorageException(StorageFailure.STORAGE_READ_ERROR, key, error);
        }
    }

    private Optional<ObservedObject> inspectWithGet(String key) {
        try {
            var stream = client
                .getObject(
                    GetObjectRequest.builder().bucket(bucket).key(key).checksumMode(ChecksumMode.ENABLED).build()
                );
            try {
                var response = stream.response();
                return Optional
                    .of(
                        observed(
                            key,
                            response.contentLength(),
                            response.contentType(),
                            response.checksumSHA256(),
                            response.checksumTypeAsString(),
                            response.metadata().get(PUBLICATION_REQUEST_SHA256)
                        )
                    );
            } finally {
                stream.abort();
            }
        } catch (S3Exception error) {
            String code = error.awsErrorDetails() == null ? null : error.awsErrorDetails().errorCode();
            if (error.statusCode() == 404 && "NoSuchKey".equals(code)) {
                return Optional.empty();
            }
            throw new StorageException(StorageFailure.STORAGE_READ_ERROR, key, error);
        } catch (SdkClientException error) {
            throw new StorageException(StorageFailure.STORAGE_READ_ERROR, key, error);
        }
    }

    private ObservedObject observed(
        String key,
        Long sizeBytes,
        String contentType,
        String checksum,
        String checksumType,
        String publicationRequestSha256
    ) {
        if (sizeBytes == null || sizeBytes < 0) {
            throw new StorageException(
                StorageFailure.STORAGE_READ_ERROR,
                key,
                new IllegalStateException("invalid object length")
            );
        }
        return ObservedObject
            .of(
                key,
                sizeBytes,
                contentType,
                "FULL_OBJECT".equals(checksumType) ? checksum : null,
                checksumType,
                publicationRequestSha256
            );
    }

    @Override
    public InputStream getMediaObject(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("key is required");
        }
        try {
            var response = client.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build());
            return new FilterInputStream(response) {
                private boolean complete;
                private boolean closed;

                @Override
                public int read() throws IOException {
                    int result = in.read();
                    if (result == -1) {
                        complete = true;
                    }
                    return result;
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    int result = in.read(bytes, offset, length);
                    if (result == -1) {
                        complete = true;
                    }
                    return result;
                }

                @Override
                public void close() throws IOException {
                    if (closed) {
                        return;
                    }
                    closed = true;
                    if (complete) {
                        response.close();
                    } else {
                        response.abort();
                    }
                }
            };
        } catch (S3Exception error) {
            String code = error.awsErrorDetails() == null ? null : error.awsErrorDetails().errorCode();
            StorageFailure failure = error.statusCode() == 404 && "NoSuchKey".equals(code)
                ? StorageFailure.OBJECT_NOT_FOUND
                : StorageFailure.STORAGE_READ_ERROR;
            throw new StorageException(failure, key, error);
        } catch (SdkClientException error) {
            throw new StorageException(StorageFailure.STORAGE_READ_ERROR, key, error);
        }
    }

    @Override
    public void createMediaObject(String key, Path file, MediaType type, long sizeBytes, String checksumSha256) {
        createMediaObject(key, file, type, sizeBytes, checksumSha256, null);
    }

    @Override
    public void createMediaObject(
        String key,
        Path file,
        MediaType type,
        long sizeBytes,
        String checksumSha256,
        String publicationRequestSha256
    ) {
        var request = PutObjectRequest
            .builder()
            .bucket(bucket)
            .key(key)
            .ifNoneMatch("*")
            .contentType(type.getMimeType())
            .contentLength(sizeBytes)
            .checksumSHA256(checksumSha256);
        if (publicationRequestSha256 != null) {
            request.metadata(Map.of(PUBLICATION_REQUEST_SHA256, publicationRequestSha256));
        }
        try {
            client.putObject(request.build(), RequestBody.fromFile(file));
        } catch (S3Exception error) {
            int status = error.statusCode();
            String code = error.awsErrorDetails() == null ? null : error.awsErrorDetails().errorCode();
            boolean requestTimedOut = status == 408 || "RequestTimeout".equals(code)
                || "RequestTimeoutException".equals(code);
            StorageFailure failure = status == 412
                ? StorageFailure.KEY_CONFLICT
                : status == 409
                    ? StorageFailure.STORAGE_CONCURRENT_CONFLICT
                    : (status >= 400 && status < 500 && !requestTimedOut)
                        ? StorageFailure.STORAGE_REJECTED
                        : StorageFailure.STORAGE_OUTCOME_UNKNOWN;
            throw new StorageException(failure, key, error);
        } catch (SdkClientException error) {
            throw new StorageException(StorageFailure.STORAGE_OUTCOME_UNKNOWN, key, error);
        }
    }

    @Override
    public void close() {
        client.close();
    }
}
