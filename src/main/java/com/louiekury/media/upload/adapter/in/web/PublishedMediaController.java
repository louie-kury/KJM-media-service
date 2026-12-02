package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.global.adapter.in.web.security.GatewayIdentityFilter;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.storage.application.port.in.query.GetMediaObjectUseCase;
import com.louiekury.media.upload.adapter.in.web.mapper.MediaVoMapper;
import com.louiekury.media.upload.adapter.in.web.response.ApiResponse;
import com.louiekury.media.upload.adapter.in.web.vo.MediaDetailResponseVo;
import com.louiekury.media.upload.application.port.in.command.AbandonMediaUseCase;
import com.louiekury.media.upload.application.port.in.query.GetPublishedMediaUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping(GatewayIdentityFilter.UPLOAD_PATH)
public class PublishedMediaController {
    private static final Logger LOG = LoggerFactory.getLogger(PublishedMediaController.class);
    private final GetPublishedMediaUseCase getMedia;
    private final GetMediaObjectUseCase objects;
    private final AbandonMediaUseCase abandonMedia;

    public PublishedMediaController(
        GetPublishedMediaUseCase getMedia,
        GetMediaObjectUseCase objects,
        AbandonMediaUseCase abandonMedia
    ) {
        this.getMedia = getMedia;
        this.objects = objects;
        this.abandonMedia = abandonMedia;
    }

    @Operation(summary = "미디어 상세 조회")
    @GetMapping("/{mediaId}")
    public ResponseEntity<ApiResponse<MediaDetailResponseVo>> detail(
        @PathVariable UUID mediaId,
        HttpServletRequest request
    ) {
        var result = getMedia.getPublishedMedia(mediaId, viewer(request));
        URI location = URI.create("/media-service/api/media/" + mediaId);
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(ApiResponse.of(MediaVoMapper.toMediaDetailResponseVo(result, location)));
    }

    @Operation(summary = "미디어 파일 조회")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "파일", content = {
            @Content(mediaType = "image/jpeg", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "image/webp", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "video/mp4", schema = @Schema(type = "string", format = "binary"))})
    @GetMapping("/{mediaId}/file")
    public void file(@PathVariable UUID mediaId, HttpServletRequest request, HttpServletResponse response)
        throws IOException {
        var result = getMedia.getPublishedMedia(mediaId, viewer(request));
        var detail = result.getDetail();
        var type = MediaType.fromContentType(detail.getContentType());
        if (type == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        String cache = result.isPublicFile() ? "no-cache" : "private, no-cache";
        String etag = "\"" + mediaId + "\"";
        try (var input = objects.getMediaObject(result.getObjectKey())) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, cache);
            if (new ServletWebRequest(request, response).checkNotModified(etag)) {
                return;
            }
            String filename = detail.getFileName().replaceAll("[\\p{Cntrl}/\\\\\":;]", "_");
            response
                .setHeader(
                    HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.inline().filename(filename, StandardCharsets.UTF_8).build().toString()
                );
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setContentType(type.getMimeType());
            response.setContentLengthLong(detail.getFileSizeBytes());
            if (!"HEAD".equals(request.getMethod())
                && input.transferTo(response.getOutputStream()) != detail.getFileSizeBytes()) {
                throw new IOException("Unexpected media length");
            }
        } catch (IOException error) {
            if (!response.isCommitted()) {
                response.reset();
                throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, error);
            }
            LOG.warn("미디어 파일 전송이 응답 시작 후 중단되었습니다. mediaId={}", mediaId);
            throw error;
        }
    }

    @Operation(summary = "미연결 미디어 포기", security = @SecurityRequirement(name = "bearerAuth"))
    @DeleteMapping("/{mediaId}")
    public ResponseEntity<Void> abandon(@PathVariable UUID mediaId, HttpServletRequest request) {
        UUID viewerId = viewer(request);
        if (viewerId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        abandonMedia.abandonMedia(mediaId, viewerId);
        return ResponseEntity.noContent().build();
    }

    private static UUID viewer(HttpServletRequest request) {
        return (UUID) request.getAttribute(GatewayIdentityFilter.ACCOUNT_ATTRIBUTE);
    }
}
