package com.louiekury.media.upload.adapter.in.web;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import com.louiekury.media.upload.application.service.query.GetPostAttachmentsService;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class PostAttachmentQueryControllerTest {
    private final UUID deleted = UUID.randomUUID();
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    @Test
    void hidesAttachmentsOfDeletedPost() {
        try (var service = new GetPostAttachmentsService(
            ids -> List.of(photo(deleted, 1)),
            (post, media, viewer) -> PostMediaAccess.DENIED
        )) {
            var controller = new PostAttachmentQueryController(service);
            assertTrue(controller.list("POST", deleted.toString()).getData().isEmpty());
        }
    }

    @Test
    void checksEachPostOnceAndPreservesInterleavedOrderAndFields() {
        var calls = new ConcurrentLinkedQueue<UUID>();
        var hidden = UUID.randomUUID();
        var rows = List.of(photo(first, 2), photo(deleted, 4), photo(second, 5), photo(hidden, 6), photo(first, 9));
        try (var service = new GetPostAttachmentsService(ids -> rows, (post, media, viewer) -> {
            calls.add(post);
            if (post.equals(deleted)) {
                return PostMediaAccess.DENIED;
            }
            return post.equals(hidden) ? PostMediaAccess.PRIVATE : PostMediaAccess.PUBLIC;
        })) {
            var controller = new PostAttachmentQueryController(service);
            var request = first + "," + second + "," + hidden + "," + deleted + "," + first;
            var actual = controller.list("POST", request).getData();
            assertEquals(3, actual.size());
            var expected = List.of(rows.get(0), rows.get(2), rows.get(4));
            for (int i = 0; i < expected.size(); i++) {
                assertEquals(expected.get(i).getTargetUuid(), actual.get(i).getTargetUuid());
                assertEquals(expected.get(i).getMediaId(), actual.get(i).getMediaId());
                assertEquals(expected.get(i).getSortOrder(), actual.get(i).getSortOrder());
            }
            assertEquals(4, calls.size());
            assertTrue(calls.containsAll(List.of(first, second, hidden, deleted)));
        }
    }

    @Test
    void rejectsEntireResultWhenOneAccessCheckIsUnavailable() {
        var rows = List.of(photo(first, 1), photo(second, 2));
        try (var service = new GetPostAttachmentsService(
            ids -> rows,
            (post, media, viewer) -> post.equals(first) ? PostMediaAccess.PUBLIC : null
        )) {
            var controller = new PostAttachmentQueryController(service);
            var error = assertThrows(BusinessException.class, () -> controller.list("POST", first + "," + second));
            assertEquals(ErrorCode.MEDIA_ACCESS_UNAVAILABLE, error.getErrorCode());
        }
    }

    @Test
    void acceptsFiftyPostsAndChecksOnlyCandidates() {
        var rows = Stream.generate(UUID::randomUUID).limit(50).map(id -> photo(id, 1)).toList();
        var ids = rows.stream().map(PostAttachmentResultDto::getTargetUuid).toList();
        var calls = new ConcurrentLinkedQueue<UUID>();
        try (var service = new GetPostAttachmentsService(
            request -> request.size() == 1 ? List.of() : rows,
            (post, media, viewer) -> {
                calls.add(post);
                return PostMediaAccess.PUBLIC;
            }
        )) {
            var controller = new PostAttachmentQueryController(service);
            assertTrue(controller.list("POST", first.toString()).getData().isEmpty());
            assertTrue(calls.isEmpty());
            assertEquals(50, controller.list("POST", String.join(",", ids)).getData().size());
            assertEquals(50, calls.size());
            assertEquals(50, calls.stream().distinct().count());
        }
    }

    @Test
    void rejectsInvalidInputBeforeLookup() {
        try (var service = new GetPostAttachmentsService(ids -> fail(), (post, media, viewer) -> fail())) {
            var controller = new PostAttachmentQueryController(service);
            var tooMany = String.join(",", Collections.nCopies(51, first.toString()));
            for (String value : List.of("", "  ", "bad", first + ",bad", tooMany)) {
                var error = assertThrows(BusinessException.class, () -> controller.list("POST", value));
                assertEquals(ErrorCode.INVALID_UPLOAD_INPUT, error.getErrorCode());
            }
            var error = assertThrows(BusinessException.class, () -> controller.list("PET", first.toString()));
            assertEquals(ErrorCode.INVALID_UPLOAD_INPUT, error.getErrorCode());
        }
    }

    private static PostAttachmentResultDto photo(UUID post, long order) {
        return new PostAttachmentResultDto(post.toString(), UUID.randomUUID().toString(), order);
    }
}
