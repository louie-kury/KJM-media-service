package com.louiekury.media.upload.adapter.in.web.vo;

import com.louiekury.media.shared.MediaUsage;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class DirectUploadStartRequestVo {
    private MediaUsage usage;
    private String fileName;
    private String contentType;
    private Long fileSize;
}
