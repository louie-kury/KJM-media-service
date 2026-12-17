package com.louiekury.media.upload.application.port.out;

import com.louiekury.media.upload.application.model.PostAttachmentState;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SyncPostAttachmentsPort {
    boolean lockAndCheckRetained(UUID postId);

    List<UUID> currentPostAttachments(UUID postId);

    Optional<PostAttachmentState> lockMedia(UUID mediaId);

    void appendPostPhoto(UUID postId, long id);

    void retirePostAttachment(UUID postId, long mediaId, boolean keyed);

    void addPostAttachment(UUID postId, long mediaId, long sortOrder);

    void reorderPostAttachment(UUID postId, long mediaId, long sortOrder);
}
