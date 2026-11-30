package com.louiekury.media.global.config;

import com.louiekury.media.storage.adapter.out.LocalTemporaryMediaFiles;
import com.louiekury.media.storage.adapter.out.S3MediaObjectStorage;
import com.louiekury.media.storage.application.MediaStorageService;
import com.louiekury.media.upload.adapter.out.JdbcUploadJobRepository;
import com.louiekury.media.upload.application.PreparedUploadService;
import com.louiekury.media.validation.adapter.out.FileSignatureDetector;
import com.louiekury.media.validation.application.service.MediaValidationService;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration(proxyBeanMethods = false)
public class MediaConfiguration {
    @Bean
    FileSignatureDetector mediaContentDetector() {
        return new FileSignatureDetector();
    }

    @Bean
    MediaValidationService mediaValidationService(FileSignatureDetector detector) {
        return new MediaValidationService(detector);
    }

    @Bean
    LocalTemporaryMediaFiles temporaryMediaFiles() {
        return new LocalTemporaryMediaFiles();
    }

    @Bean(destroyMethod = "close")
    S3MediaObjectStorage s3MediaObjectStorage(
            @Value("${media.s3.bucket}") String bucket,
            @Value("${media.s3.region}") String region) {
        return new S3MediaObjectStorage(S3Client.builder().region(Region.of(region)), bucket);
    }

    @Bean
    MediaStorageService mediaStorageService(MediaValidationService validator,
            S3MediaObjectStorage storage, LocalTemporaryMediaFiles temporaryFiles) {
        return new MediaStorageService(validator, storage, temporaryFiles);
    }

    @Bean
    JdbcUploadJobRepository uploadJobRepository(DataSource dataSource) {
        return new JdbcUploadJobRepository(dataSource);
    }

    @Bean
    PreparedUploadService preparedUploadService(MediaStorageService storage, JdbcUploadJobRepository jobs,
            @Value("${media.s3.prefix:}") String keyPrefix) {
        return new PreparedUploadService(storage, jobs, keyPrefix);
    }
}
