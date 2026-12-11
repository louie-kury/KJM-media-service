package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.adapter.out.mysql.repository.PublishedMediaJpaRepository;
import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import com.louiekury.media.upload.application.port.out.FindPostAttachmentsPort;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class PostAttachmentQueryAdapter implements FindPostAttachmentsPort {
    private final PublishedMediaJpaRepository repository;

    public PostAttachmentQueryAdapter(PublishedMediaJpaRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<PostAttachmentResultDto> findPostAttachments(List<String> postIds) {
        return repository
            .findPostAttachments(postIds)
            .stream()
            .map(row -> new PostAttachmentResultDto(row.getTargetUuid(), row.getMediaId(), row.getSortOrder()))
            .toList();
    }
}
