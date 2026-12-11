package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import java.util.List;

public interface FindPostAttachmentsPort {
    List<PostAttachmentResultDto> findPostAttachments(List<String> postIds);
}
