package com.louiekury.media.global.config;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.storage.application.port.out.GetMediaObjectPort;
import com.louiekury.media.storage.application.service.query.GetMediaObjectService;
import com.louiekury.media.upload.adapter.out.board.BoardPostMediaAccessAdapter;
import com.louiekury.media.upload.adapter.out.mysql.PostAttachmentQueryAdapter;
import com.louiekury.media.upload.adapter.out.mysql.PublishedMediaAccessPersistenceAdapter;
import com.louiekury.media.upload.adapter.out.pet.PetMediaAccessAdapter;
import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaJpaRepository;
import com.louiekury.media.upload.application.port.out.FindPostAttachmentsPort;
import com.louiekury.media.upload.application.port.out.GetPetMediaAccessPort;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.louiekury.media.upload.application.port.out.MemberProfilePhotoStorePort;
import com.louiekury.media.upload.application.service.command.AbandonMediaService;
import com.louiekury.media.upload.application.service.command.AttachPostMediaService;
import com.louiekury.media.upload.application.service.query.GetPostAttachmentsService;
import com.louiekury.media.upload.application.service.query.GetPublishedMediaService;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class PublishedMediaConfiguration {
    @Bean
    GetPostMediaAccessPort boardPostMediaAccess(
        @Value("${media.board-base-url:http://board-service:8080}") String boardBaseUrl
    ) {
        return new BoardPostMediaAccessAdapter(boardBaseUrl);
    }

    @Bean
    GetPetMediaAccessPort petMediaAccess(
        @Value("${media.pet-base-url:http://pet-service:8080}") String petBaseUrl,
        @Value("${media.security.pet-profile-token-secret:}") String secret
    ) {
        return new PetMediaAccessAdapter(petBaseUrl, secret, Clock.systemUTC());
    }

    @Bean
    PublishedMediaAccessPersistenceAdapter mediaAccessStore(PublishedMediaJpaRepository repository) {
        return new PublishedMediaAccessPersistenceAdapter(repository, Clock.systemUTC());
    }

    @Bean
    FindPostAttachmentsPort findPostAttachments(PublishedMediaJpaRepository repository) {
        return new PostAttachmentQueryAdapter(repository);
    }

    @Bean
    GetPostAttachmentsService getPostAttachments(FindPostAttachmentsPort media, GetPostMediaAccessPort posts) {
        return new GetPostAttachmentsService(media, posts);
    }

    @Bean
    GetPublishedMediaService getPublishedMediaService(
        MediaAccessStorePort media,
        ObjectProvider<GetPostMediaAccessPort> posts,
        MemberProfilePhotoStorePort profiles,
        GetPetMediaAccessPort pets
    ) {
        return new GetPublishedMediaService(media, posts.getIfAvailable(() -> (postId, mediaId, viewerId) -> {
            throw new BusinessException(ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
        }), profiles, pets);
    }

    @Bean
    AbandonMediaService abandonMediaService(MediaAccessStorePort media) {
        return new AbandonMediaService(media);
    }

    @Bean
    AttachPostMediaService attachPostMediaService(MediaAccessStorePort media) {
        return new AttachPostMediaService(media);
    }

    @Bean
    GetMediaObjectService getMediaObjectService(GetMediaObjectPort objects) {
        return new GetMediaObjectService(objects);
    }
}
