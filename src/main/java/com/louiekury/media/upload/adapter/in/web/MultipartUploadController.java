package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.global.adapter.in.web.security.GatewayIdentityFilter;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.in.web.mapper.MediaVoMapper;
import com.louiekury.media.upload.adapter.in.web.response.ApiResponse;
import com.louiekury.media.upload.adapter.in.web.vo.MediaDetailResponseVo;
import com.louiekury.media.upload.application.port.in.command.UploadMediaUseCase;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController("uploadMediaController")
@RequestMapping(GatewayIdentityFilter.UPLOAD_PATH)
public class MultipartUploadController {
    private static final String EXTERNAL_COLLECTION = "/media-service/api/media";
    private static final String UPLOAD_TAG = "upload-media-controller";
    private static final String FORM = MediaType.MULTIPART_FORM_DATA_VALUE;
    private static final int MAX_USAGE_BYTES = Arrays
        .stream(MediaUsage.values())
        .mapToInt(usage -> usage.name().length())
        .max()
        .orElseThrow();

    private final UploadMediaUseCase uploadMedia;

    public MultipartUploadController(UploadMediaUseCase uploadMedia) {
        this.uploadMedia = uploadMedia;
    }

    @Operation(summary = "미디어 업로드", tags = UPLOAD_TAG, security = @SecurityRequirement(name = "bearerAuth"))
    @RequestBody(required = true, content = @Content(mediaType = FORM, schema = @Schema(implementation = Parts.class)))
    @PostMapping(consumes = FORM, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ApiResponse<MediaDetailResponseVo>> upload(
        @Parameter(hidden = true) @RequestPart("file") MultipartFile file,
        @Parameter(hidden = true) @RequestPart("usage") Part usage,
        @RequestHeader("Idempotency-Key") String idempotencyKey,
        HttpServletRequest request
    ) {
        UUID uploaderId = authenticatedUploader(request);
        requireSingleFileAndUsage(request);
        MediaUsage mediaUsage = parseUsage(usage);

        try (var input = file.getInputStream()) {
            var requestDto = MediaVoMapper
                .toUploadMediaRequestDto(
                    uploaderId,
                    mediaUsage,
                    file.getOriginalFilename(),
                    file.getContentType(),
                    input,
                    idempotencyKey
                );
            var uploaded = uploadMedia.uploadMedia(requestDto);
            URI location = URI.create(EXTERNAL_COLLECTION + "/" + uploaded.getMediaId());
            return ResponseEntity
                .created(location)
                .body(ApiResponse.of(MediaVoMapper.toMediaDetailResponseVo(uploaded, location)));
        } catch (IOException error) {
            throw new BusinessException(ErrorCode.VALIDATION_READ_ERROR, error);
        }
    }

    private static UUID authenticatedUploader(HttpServletRequest request) {
        if (request.getAttribute(GatewayIdentityFilter.ACCOUNT_ATTRIBUTE) instanceof UUID uploaderId) {
            return uploaderId;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private static void requireSingleFileAndUsage(HttpServletRequest request) {
        try {
            var parts = request.getParts();
            long files = parts.stream().filter(part -> "file".equals(part.getName())).count();
            long usages = parts.stream().filter(part -> "usage".equals(part.getName())).count();
            if (files != 1 || usages != 1 || parts.size() != 2) {
                throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
            }
        } catch (IOException | ServletException error) {
            throw new MultipartException("미디어 요청의 multipart 항목을 읽을 수 없습니다.", error);
        }
    }

    private static MediaUsage parseUsage(Part usage) {
        if (usage.getSubmittedFileName() != null || usage.getSize() > MAX_USAGE_BYTES) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        try (var input = usage.getInputStream()) {
            byte[] value = input.readNBytes(MAX_USAGE_BYTES + 1);
            if (value.length > MAX_USAGE_BYTES) {
                throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
            }
            return MediaUsage.valueOf(new String(value, StandardCharsets.US_ASCII));
        } catch (IllegalArgumentException invalidUsage) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_USAGE, invalidUsage);
        } catch (IOException error) {
            throw new BusinessException(ErrorCode.VALIDATION_READ_ERROR, error);
        }
    }

    @Schema(name = "MediaUploadParts", requiredProperties = {"file", "usage"})
    static class Parts {
        @Schema(type = "string", format = "binary")
        public String file;
        public MediaUsage usage;
    }
}
