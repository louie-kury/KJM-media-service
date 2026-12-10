package com.louiekury.media.upload.adapter.in.web.vo;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class DirectUploadStartResponseVo {
    private final UUID uploadId;
    private final String method;
    private final String uploadUrl;
    private final Map<String, String> headers;
    private final Instant uploadUrlExpiresAt;
    private final Instant sessionExpiresAt;
}
