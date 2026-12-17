package com.louiekury.media.upload.adapter.in.web.vo;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class SyncPostAttachmentsRequestVo {
    @NotBlank
    private String uploaderId;

    @NotNull
    private List<@NotNull String> mediaIds;
}
