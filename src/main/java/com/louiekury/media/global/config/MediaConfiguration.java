package com.louiekury.media.global.config;

import com.louiekury.media.storage.adapter.out.client.S3MediaObjectStorageAdapter;
import com.louiekury.media.storage.adapter.out.file.LocalTemporaryMediaFileAdapter;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageService;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.storage.application.getmediaobjectmetadata.GetMediaObjectMetadataService;
import com.louiekury.media.storage.application.getmediaobjectmetadata.GetMediaObjectMetadataUseCase;
import com.louiekury.media.upload.adapter.out.persistence.PublishedMediaJpaRepository;
import com.louiekury.media.upload.adapter.out.persistence.PublishedMediaPersistenceAdapter;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobJpaRepository;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceAdapter;
import com.louiekury.media.upload.adapter.out.persistence.UploadJobPersistenceMapper;
import com.louiekury.media.upload.application.completeuploadjob.CompleteUploadJobService;
import com.louiekury.media.upload.application.completeuploadjob.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadService;
import com.louiekury.media.upload.application.createpreparedupload.CreatePreparedUploadUseCase;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobService;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.port.out.PublishMediaPort;
import com.louiekury.media.upload.application.port.out.UploadRequestPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobService;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobUseCase;
import com.louiekury.media.upload.application.uploadmedia.UploadMediaService;
import com.louiekury.media.validation.adapter.out.file.MediaContentSignatureAdapter;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationService;
import java.time.Clock;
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
        return new CreateMediaStorageService(validator, storage, temporaryFiles, temporaryFiles, temporaryFiles);
    }

    @Bean
    GetMediaObjectMetadataService mediaObjectMetadataService(S3MediaObjectStorageAdapter storage) {
        return new GetMediaObjectMetadataService(storage);
    }

    @Bean
    UploadJobPersistenceMapper uploadJobPersistenceMapper() {
        return new UploadJobPersistenceMapper();
    }

    @Bean
    UploadJobPersistenceAdapter uploadJobPersistenceAdapter(
        UploadJobJpaRepository repository,
        UploadJobPersistenceMapper mapper
    ) {
        return new UploadJobPersistenceAdapter(repository, mapper);
    }

    @Bean
    CreateUploadJobService createUploadJobService(UploadJobPersistenceAdapter jobs) {
        return new CreateUploadJobService(jobs);
    }

    @Bean
    CompleteUploadJobService completeUploadJobService(UploadJobPersistenceAdapter jobs) {
        return new CompleteUploadJobService(jobs, jobs, Clock.systemUTC());
    }

    @Bean
    CreatePreparedUploadService preparedUploadService(
        CreateMediaStorageUseCase storage,
        CreateUploadJobUseCase jobs,
        CompleteUploadJobUseCase completion,
        UploadRequestPort requests,
        @Value("${media.s3.prefix:}") String keyPrefix
    ) {
        return new CreatePreparedUploadService(storage, jobs, completion, keyPrefix, Clock.systemUTC(), requests);
    }

    @Bean
    RecoverUploadJobService recoverUploadJobService(
        UploadJobPersistenceAdapter jobs,
        GetMediaObjectMetadataUseCase metadata,
        CompleteUploadJobUseCase completion
    ) {
        return new RecoverUploadJobService(jobs, metadata, completion, Clock.systemUTC());
    }

    @Bean
    PublishedMediaPersistenceAdapter publishedMediaPersistenceAdapter(
        PublishedMediaJpaRepository repository,
        UploadJobPersistenceMapper mapper
    ) {
        return new PublishedMediaPersistenceAdapter(repository, mapper, Clock.systemUTC());
    }

    @Bean
    UploadMediaService uploadMediaService(
        CreatePreparedUploadUseCase preparedUpload,
        RecoverUploadJobUseCase recovery,
        UploadRequestPort requests,
        PublishMediaPort media
    ) {
        return new UploadMediaService(preparedUpload, recovery, requests, media);
    }
}
