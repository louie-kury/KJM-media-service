package com.louiekury.media.upload.adapter.in.web.vo;

import com.louiekury.media.upload.adapter.in.web.validation.UniqueUuidStrings;
import com.louiekury.media.upload.application.port.in.dto.SyncPostAttachmentsRequestDto;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class SyncPostAttachmentsRequestVo {
    @NotBlank
    private String uploaderId;

    @NotNull
    @Size(max = SyncPostAttachmentsRequestDto.MAX_ATTACHMENTS)
    @UniqueUuidStrings
    private List<@NotNull String> mediaIds;
}
