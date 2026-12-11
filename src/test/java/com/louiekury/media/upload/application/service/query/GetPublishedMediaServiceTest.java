package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.upload.adapter.out.board.BoardPostMediaAccessAdapter;
import com.louiekury.media.upload.application.model.MediaAccessEntry;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.MediaAccessStorePort;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

class GetPublishedMediaServiceTest {
    private final UUID mediaId = UUID.randomUUID();
    private final UUID postId = UUID.randomUUID();

    @Test
    void anonymousViewerCannotReadUnattachedOrRestrictedFiles() {
        assertHidden(entry(MediaUsage.POST_ATTACHMENT, null, null));
        assertHidden(entry(MediaUsage.HEALTH_ATTACHMENT, "HEALTH", postId));
        assertHidden(entry(MediaUsage.MEMBER_PROFILE, "POST", postId));
        assertHidden(entry(MediaUsage.CONSULTATION_ATTACHMENT, "CONSULTATION", postId));
    }

    @Test
    void board404HidesPreviouslyPublicFileAndServerFailureIsDistinct() throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var statuses = new ArrayDeque<>(List.of(200, 404, 500));
        server.createContext("/api/posts/" + postId, exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(statuses.remove(), -1);
            }
        });
        server.start();
        try {
            var posts = new BoardPostMediaAccessAdapter("http://127.0.0.1:" + server.getAddress().getPort());
            var service = new GetPublishedMediaService(store(entry(MediaUsage.POST_ATTACHMENT, "POST", postId)), posts);
            assertEquals("file-key", service.getPublishedMedia(mediaId, null).getObjectKey());
            assertDenied(service, ErrorCode.NOT_FOUND);
            assertDenied(service, ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
        } finally {
            server.stop(0);
        }
    }

    private void assertHidden(MediaAccessEntry entry) {
        assertDenied(new GetPublishedMediaService(store(entry), (post, media, viewer) -> fail()), ErrorCode.NOT_FOUND);
    }

    private void assertDenied(GetPublishedMediaService service, ErrorCode expected) {
        var error = assertThrows(BusinessException.class, () -> service.getPublishedMedia(mediaId, null));
        assertEquals(expected, error.getErrorCode());
    }

    private MediaAccessEntry entry(MediaUsage usage, String targetType, UUID targetId) {
        var detail = UploadMediaResultDto.of(mediaId, "file.jpg", "image/jpeg", 1, usage, Instant.EPOCH);
        return new MediaAccessEntry(detail, UUID.randomUUID(), "file-key", targetType, targetId);
    }

    private MediaAccessStorePort store(MediaAccessEntry entry) {
        return new MediaAccessStorePort() {
            @Override
            public Optional<MediaAccessEntry> find(UUID id) {
                return Optional.of(entry);
            }

            @Override
            public void abandon(UUID id, UUID uploaderId) {
                fail();
            }

            @Override
            public void attachPost(UUID id, UUID uploaderId, UUID targetId) {
                fail();
            }
        };
    }
}
