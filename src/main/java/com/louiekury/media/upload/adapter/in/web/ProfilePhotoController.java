package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.global.adapter.in.web.security.GatewayProfilePhotoFilter;
import com.louiekury.media.upload.adapter.in.web.mapper.MediaVoMapper;
import com.louiekury.media.upload.adapter.in.web.response.ApiResponse;
import com.louiekury.media.upload.adapter.in.web.vo.ProfilePhotoAttachmentResponseVo;
import com.louiekury.media.upload.application.port.in.command.ManageProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.query.GetProfilePhotoAttachmentUseCase;
import io.swagger.v3.oas.annotations.Hidden;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import static com.louiekury.media.global.adapter.in.web.security.GatewayProfilePhotoFilter.AUTHENTICATED_ATTRIBUTE;

@Hidden
@RestController
@RequestMapping(GatewayProfilePhotoFilter.PATH + "/{accountId}/photos/{mediaId}")
public class ProfilePhotoController {
    private final ManageProfilePhotoUseCase photos;
    private final GetProfilePhotoAttachmentUseCase attachments;

    public ProfilePhotoController(ManageProfilePhotoUseCase photos, GetProfilePhotoAttachmentUseCase attachments) {
        this.photos = photos;
        this.attachments = attachments;
    }

    @PutMapping
    public ResponseEntity<ApiResponse<ProfilePhotoAttachmentResponseVo>> attach(
        @PathVariable UUID accountId,
        @PathVariable UUID mediaId,
        @RequestAttribute(value = AUTHENTICATED_ATTRIBUTE, required = false) Boolean authenticated
    ) {
        requireService(authenticated);
        return reference(photos.attach(accountId, mediaId));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<ProfilePhotoAttachmentResponseVo>> attachment(
        @PathVariable UUID accountId,
        @PathVariable UUID mediaId,
        @RequestAttribute(value = AUTHENTICATED_ATTRIBUTE, required = false) Boolean authenticated
    ) {
        requireService(authenticated);
        return reference(attachments.getAttachment(accountId, mediaId));
    }

    private static ResponseEntity<ApiResponse<ProfilePhotoAttachmentResponseVo>> reference(
        ProfilePhotoAttachmentResultDto result
    ) {
        URI location = URI.create("/media-service/api/media/" + result.getMediaId());
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(ApiResponse.of(MediaVoMapper.toProfilePhotoAttachmentResponseVo(result, location)));
    }

    private static void requireService(Boolean authenticated) {
        if (!Boolean.TRUE.equals(authenticated)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }
}
