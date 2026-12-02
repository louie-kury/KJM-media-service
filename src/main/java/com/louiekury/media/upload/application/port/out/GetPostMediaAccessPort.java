package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.PostMediaAccess;
import java.util.UUID;

public interface GetPostMediaAccessPort {
    PostMediaAccess getPostMediaAccess(UUID postId, UUID mediaId, UUID viewerId);
}
