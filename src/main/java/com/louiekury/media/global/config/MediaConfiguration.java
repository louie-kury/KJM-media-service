package com.louiekury.media.global.config;

import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.upload.adapter.out.mysql.PublishedMediaPersistenceAdapter;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import com.louiekury.media.upload.application.service.command.UploadMediaService;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration(proxyBeanMethods = false)
public class MediaConfiguration {
    @Bean
    MediaContentSignatureAdapter mediaContentDetector() {
        return new MediaContentSignatureAdapter();
    }

    @Bean
    CreateMediaValidationService mediaValidationService(MediaContentSignatureAdapter detector) {
        return new CreateMediaValidationService(detector);
    }

    @Bean
    LocalTemporaryMediaFileAdapter temporaryMediaFiles() {
        return new LocalTemporaryMediaFileAdapter();
    }

    @Bean(destroyMethod = "close")
    S3MediaObjectStorageAdapter s3MediaObjectStorage(
        @Value("${media.s3.bucket}") String bucket,
        @Value("${media.s3.region}") String region
    ) {
        return new S3MediaObjectStorageAdapter(S3Client.builder().region(Region.of(region)), bucket);
    }

    @Bean
    CreateMediaStorageService mediaStorageService(
        CreateMediaValidationService validator,
        S3MediaObjectStorageAdapter storage,
        LocalTemporaryMediaFileAdapter temporaryFiles
    ) {
        return new CreateMediaStorageService(
            validator,
            storage,
            storage,
            temporaryFiles,
            temporaryFiles,
            temporaryFiles
        );
    }

    @Bean
    PublishedMediaPersistenceAdapter publishedMediaPersistenceAdapter(DataSource dataSource) {
        return new PublishedMediaPersistenceAdapter(dataSource, Clock.systemUTC());
    }

    @Bean
    UploadMediaService uploadMediaService(
        CreateMediaStorageUseCase storage,
        PublishMediaPort media,
        @Value("${media.s3.prefix:}") String keyPrefix
    ) {
        return new UploadMediaService(storage, media, keyPrefix);
    }
}
