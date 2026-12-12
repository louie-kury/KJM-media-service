package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.global.adapter.in.web.security.GatewayIdentityFilter;
import com.louiekury.media.upload.adapter.in.web.mapper.MediaVoMapper;
import com.louiekury.media.upload.adapter.in.web.response.ApiResponse;
import com.louiekury.media.upload.adapter.in.web.vo.DirectUploadStartRequestVo;
import com.louiekury.media.upload.adapter.in.web.vo.DirectUploadStartResponseVo;
import com.louiekury.media.upload.adapter.in.web.vo.MediaDetailResponseVo;
import com.louiekury.media.upload.application.port.in.command.DirectUploadUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@ConditionalOnProperty(name = "media.direct-upload.enabled", havingValue = "true")
@RequestMapping(GatewayIdentityFilter.UPLOAD_PATH + "/uploads")
public class DirectUploadController {
    private static final String EXTERNAL_COLLECTION = "/media-service/api/media";
    private final DirectUploadUseCase uploads;
    private final boolean acceptingNewUploads;

    public DirectUploadController(
        DirectUploadUseCase uploads,
        @Value("${media.direct-upload.accept-new:true}") boolean acceptingNewUploads
    ) {
        this.uploads = uploads;
        this.acceptingNewUploads = acceptingNewUploads;
    }

    @Operation(summary = "미디어 직접 업로드 시작", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<DirectUploadStartResponseVo>> start(
        @RequestBody DirectUploadStartRequestVo body,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        HttpServletRequest request
    ) {
        UUID uploader = authenticatedUploader(request);
        if (!acceptingNewUploads && !uploads.hasSession(uploader, idempotencyKey)) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE);
        }
        var result = uploads.start(MediaVoMapper.toDirectUploadStartRequestDto(uploader, idempotencyKey, body));
        return ResponseEntity
            .status(result.isCreated() ? HttpStatus.CREATED : HttpStatus.OK)
            .cacheControl(CacheControl.noStore())
            .body(ApiResponse.of(MediaVoMapper.toDirectUploadStartResponseVo(result)));
    }

    @Operation(summary = "미디어 직접 업로드 완료", security = @SecurityRequirement(name = "bearerAuth"))
    @PostMapping(path = "/{uploadId}/complete", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<MediaDetailResponseVo>> complete(
        @PathVariable UUID uploadId,
        HttpServletRequest request
    ) {
        var result = uploads.complete(authenticatedUploader(request), uploadId);
        if (result.isEmpty()) {
            return ResponseEntity.accepted().cacheControl(CacheControl.noStore()).build();
        }
        var media = result.orElseThrow();
        URI location = URI.create(EXTERNAL_COLLECTION + "/" + media.getMediaId());
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(ApiResponse.of(MediaVoMapper.toMediaDetailResponseVo(media, location)));
    }

    private static UUID authenticatedUploader(HttpServletRequest request) {
        if (request.getAttribute(GatewayIdentityFilter.ACCOUNT_ATTRIBUTE) instanceof UUID uploaderId) {
            return uploaderId;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
}
