package com.louiekury.media.upload.adapter.in.web.mapper;

import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.in.web.vo.DirectUploadStartRequestVo;
import com.louiekury.media.upload.adapter.in.web.vo.DirectUploadStartResponseVo;
import com.louiekury.media.upload.adapter.in.web.vo.MediaDetailResponseVo;
import com.louiekury.media.upload.adapter.in.web.vo.MediaRefResponseVo;
import com.louiekury.media.upload.adapter.in.web.vo.ProfilePhotoAttachmentResponseVo;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartRequestDto;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartResultDto;
import com.louiekury.media.upload.application.port.in.dto.GetPublishedMediaResultDto;
import com.louiekury.media.upload.application.port.in.dto.PetProfilePhotoRequestDto;
import com.louiekury.media.upload.application.port.in.dto.ProfilePhotoAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaRequestDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import java.io.InputStream;
import java.net.URI;
import java.util.Map;
import java.util.UUID;

public final class MediaVoMapper {
    private MediaVoMapper() {
    }

    public static DirectUploadStartRequestDto toDirectUploadStartRequestDto(
        UUID uploaderId,
        String idempotencyKey,
        DirectUploadStartRequestVo request
    ) {
        return new DirectUploadStartRequestDto(
            uploaderId,
            idempotencyKey,
            request.getUsage(),
            request.getFileName(),
            request.getContentType(),
            request.getFileSize()
        );
    }

    public static DirectUploadStartResponseVo toDirectUploadStartResponseVo(DirectUploadStartResultDto result) {
        String url = result.getUploadUrl();
        Map<String, String> headers = url == null ? Map.of() : Map.of("If-None-Match", "*");
        return new DirectUploadStartResponseVo(
            result.getUploadId(),
            "PUT",
            url,
            headers,
            result.getUploadUrlExpiresAt(),
            result.getSessionExpiresAt()
        );
    }

    public static UploadMediaRequestDto toUploadMediaRequestDto(
        UUID uploaderId,
        MediaUsage usage,
        String fileName,
        String contentType,
        InputStream input,
        String idempotencyKey
    ) {
        return UploadMediaRequestDto.of(uploaderId, usage, fileName, contentType, input, idempotencyKey);
    }

    public static PetProfilePhotoRequestDto toPetProfilePhotoRequestDto(UUID petId, UUID mediaId, UUID ownerId) {
        return new PetProfilePhotoRequestDto(petId, mediaId, ownerId);
    }

    public static MediaRefResponseVo toMediaRefResponseVo(UploadMediaResultDto detail, URI location) {
        return new MediaRefResponseVo(
            detail.getMediaId(),
            detail.getFileName(),
            detail.getContentType(),
            detail.getFileSizeBytes(),
            location + "/file"
        );
    }

    public static ProfilePhotoAttachmentResponseVo toProfilePhotoAttachmentResponseVo(
        ProfilePhotoAttachmentResultDto result,
        URI location
    ) {
        return new ProfilePhotoAttachmentResponseVo(
            toMediaRefResponseVo(result.getDetail(), location),
            result.getAttachmentId()
        );
    }

    public static MediaDetailResponseVo toMediaDetailResponseVo(GetPublishedMediaResultDto result, URI location) {
        return toMediaDetailResponseVo(result.getDetail(), location);
    }

    public static MediaDetailResponseVo toMediaDetailResponseVo(UploadMediaResultDto detail, URI location) {
        return new MediaDetailResponseVo(
            detail.getMediaId(),
            detail.getFileName(),
            detail.getContentType(),
            detail.getFileSizeBytes(),
            location + "/file",
            detail.getUsage(),
            "READY",
            detail.getCreatedAt()
        );
    }
}
