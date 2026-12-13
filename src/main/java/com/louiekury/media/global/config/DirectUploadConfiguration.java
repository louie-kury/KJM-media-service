package com.louiekury.media.global.config;

import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.storage.application.port.in.query.GetMediaObjectUseCase;
import com.louiekury.media.upload.adapter.out.client.S3DirectUploadPresignAdapter;
import com.louiekury.media.upload.adapter.out.mysql.DirectUploadSessionJdbcAdapter;
import com.louiekury.media.upload.application.model.MediaKeyPrefix;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.upload.application.service.command.DirectUploadService;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationUseCase;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "media.direct-upload.enabled", havingValue = "true")
public class DirectUploadConfiguration {
    @Bean
    @ConditionalOnMissingBean(DirectUploadSessionPort.class)
    DirectUploadSessionPort directUploadSessionStore(DataSource dataSource) {
        return new DirectUploadSessionJdbcAdapter(dataSource);
    }

    @Bean(destroyMethod = "close")
    S3Presigner directUploadS3Presigner(@Value("${media.s3.region}") String region) {
        return S3Presigner.builder().region(Region.of(region)).build();
    }

    @Bean
    @ConditionalOnMissingBean(PresignDirectUploadPort.class)
    PresignDirectUploadPort directUploadPresignAdapter(S3Presigner signer, @Value("${media.s3.bucket}") String bucket) {
        return new S3DirectUploadPresignAdapter(signer, bucket);
    }

    @Bean
    DirectUploadService directUploadService(
        DirectUploadSessionPort sessions,
        PresignDirectUploadPort signer,
        GetMediaObjectUseCase objects,
        CreateMediaStorageUseCase storage,
        PublishDirectMediaPort media,
        Clock clock,
        MediaKeyPrefix keyPrefix,
        @Value("${media.direct-upload.url-lifetime:5m}") Duration urlLifetime,
        @Value("${media.direct-upload.session-lifetime:30m}") Duration sessionLifetime,
        @Value("${media.direct-upload.completion-lease:5m}") Duration completionLease,
        @Value("${media.direct-upload.result-lifetime:24h}") Duration resultLifetime,
        CreateMediaValidationUseCase validator,
        @Value("${media.direct-upload.single-write-enabled:false}") boolean singleWriteEnabled,
        @Value("${media.direct-upload.accept-new:true}") boolean acceptingNewUploads,
        @Value("${media.direct-upload.member-profile-enabled:false}") boolean memberProfileEnabled
    ) {
        return new DirectUploadService(
            sessions,
            signer,
            objects,
            storage,
            media,
            clock,
            keyPrefix,
            urlLifetime,
            sessionLifetime,
            completionLease,
            resultLifetime,
            validator,
            singleWriteEnabled,
            acceptingNewUploads,
            memberProfileEnabled
        );
    }
}
