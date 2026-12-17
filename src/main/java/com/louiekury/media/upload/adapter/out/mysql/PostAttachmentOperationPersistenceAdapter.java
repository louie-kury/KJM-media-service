package com.louiekury.media.upload.adapter.out.mysql;

import com.louiekury.media.upload.adapter.out.mysql.repository.PostAttachmentOperationJpaRepository;
import com.louiekury.media.upload.application.port.out.PostAttachmentOperationPort;
import org.springframework.stereotype.Component;

@Component
public class PostAttachmentOperationPersistenceAdapter implements PostAttachmentOperationPort {
    private final PostAttachmentOperationJpaRepository operations;

    public PostAttachmentOperationPersistenceAdapter(PostAttachmentOperationJpaRepository operations) {
        this.operations = operations;
    }

    @Override
    public Outcome lock(String key, String request) {
        operations.lockOperation(key, request);
        return Outcome.valueOf(operations.readOutcome(key, request));
    }

    @Override
    public void complete(String key, Outcome outcome) {
        if (operations.complete(key, outcome.name()) != 1) {
            throw new IllegalStateException("Missing post attachment operation");
        }
    }
}
