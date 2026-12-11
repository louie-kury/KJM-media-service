package com.louiekury.media.upload.application.port.in.query;

import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import java.util.List;

public interface GetPostAttachmentsUseCase {
    List<PostAttachmentResultDto> getPostAttachments(List<String> postIds);
}
