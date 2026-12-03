package com.louiekury.media.upload.adapter.out.client;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import java.time.Duration;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

public class S3DirectUploadPresignAdapter implements PresignDirectUploadPort {
    private final S3Presigner presigner;
    private final String bucket;

    public S3DirectUploadPresignAdapter(S3Presigner presigner, String bucket) {
        this.presigner = presigner;
        this.bucket = bucket;
    }

    @Override
    public String presignPut(String objectKey, long sizeBytes, Duration validity) {
        var put = PutObjectRequest
            .builder()
            .bucket(bucket)
            .key(objectKey)
            .contentLength(sizeBytes)
            .ifNoneMatch("*")
            .build();
        var request = PutObjectPresignRequest.builder().signatureDuration(validity).putObjectRequest(put).build();
        try {
            return presigner.presignPutObject(request).url().toExternalForm();
        } catch (SdkException failure) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        }
    }
}
