package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.global.adapter.in.web.security.GatewayPetPhotoFilter;
import com.louiekury.media.upload.adapter.in.web.mapper.MediaVoMapper;
import com.louiekury.media.upload.adapter.in.web.response.ApiResponse;
import com.louiekury.media.upload.adapter.in.web.vo.ProfilePhotoAttachmentResponseVo;
import com.louiekury.media.upload.application.port.in.command.AttachPetProfilePhotoUseCase;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.query.GetPetProfilePhotoAttachmentUseCase;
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

@Hidden
@RestController
@RequestMapping(GatewayPetPhotoFilter.PATH + "/{petId}/photos/{mediaId}")
public class PetProfilePhotoController {
    private final AttachPetProfilePhotoUseCase attachPhoto;
    private final GetPetProfilePhotoAttachmentUseCase getAttachment;

    public PetProfilePhotoController(
        AttachPetProfilePhotoUseCase attachPhoto,
        GetPetProfilePhotoAttachmentUseCase getAttachment
    ) {
        this.attachPhoto = attachPhoto;
        this.getAttachment = getAttachment;
    }

    @PutMapping
    public ResponseEntity<ApiResponse<ProfilePhotoAttachmentResponseVo>> attach(
        @PathVariable UUID petId,
        @PathVariable UUID mediaId,
        @RequestAttribute(value = GatewayPetPhotoFilter.OWNER_ATTRIBUTE, required = false) UUID ownerId
    ) {
        requireService(ownerId);
        return reference(attachPhoto.attach(MediaVoMapper.toPetProfilePhotoRequestDto(petId, mediaId, ownerId)));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<ProfilePhotoAttachmentResponseVo>> getAttachment(
        @PathVariable UUID petId,
        @PathVariable UUID mediaId,
        @RequestAttribute(value = GatewayPetPhotoFilter.OWNER_ATTRIBUTE, required = false) UUID ownerId
    ) {
        requireService(ownerId);
        return reference(
            getAttachment.getAttachment(MediaVoMapper.toPetProfilePhotoRequestDto(petId, mediaId, ownerId))
        );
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

    private static void requireService(UUID ownerId) {
        if (ownerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
    }
}
