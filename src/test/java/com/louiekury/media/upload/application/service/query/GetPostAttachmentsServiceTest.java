package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GetPostAttachmentsServiceTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final UUID deleted = UUID.randomUUID();

    @Test
    @DisplayName("모든 글이 삭제되면 첨부 목록이 비어 있다")
    void hidesAttachmentsOfDeletedPost() {
        var rows = List.of(photo(deleted, 1));
        GetPostMediaAccessPort denied = (post, media, viewer) -> PostMediaAccess.DENIED;
        try (var service = new GetPostAttachmentsService(ids -> rows, denied)) {
            assertTrue(service.getPostAttachments(ids(rows)).isEmpty());
        }
    }

    @Test
    @DisplayName("첨부 후보가 없으면 게시판을 호출하지 않고 빈 목록을 반환한다")
    void skipsBoardWhenNoAttachmentsExist() {
        GetPostMediaAccessPort unexpected = (post, media, viewer) -> fail();
        try (var service = new GetPostAttachmentsService(ids -> List.of(), unexpected)) {
            assertTrue(service.getPostAttachments(List.of(first.toString())).isEmpty());
        }
    }

    @Test
    @DisplayName("글이 중복되면 한 번씩만 확인하고 공개 글의 첨부 필드와 순서를 유지한다")
    void checksEachPostOnceAndPreservesInterleavedOrderAndFields() {
        var calls = new ConcurrentLinkedQueue<UUID>();
        var hidden = UUID.randomUUID();
        var rows = List.of(photo(first, 2), photo(deleted, 4), photo(second, 5), photo(hidden, 6), photo(first, 9));
        GetPostMediaAccessPort posts = (post, media, viewer) -> {
            calls.add(post);
            if (post.equals(deleted)) {
                return PostMediaAccess.DENIED;
            }
            return post.equals(hidden) ? PostMediaAccess.PRIVATE : PostMediaAccess.PUBLIC;
        };

        try (var service = new GetPostAttachmentsService(ids -> rows, posts)) {
            var actual = service.getPostAttachments(ids(rows));
            var expected = List.of(rows.get(0), rows.get(2), rows.get(4));
            assertEquals(3, actual.size());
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
    @DisplayName("일부 글의 접근 여부를 확인하지 못하면 목록 전체를 거절한다")
    void rejectsEntireResultWhenOneAccessCheckIsUnavailable() {
        var rows = List.of(photo(first, 1), photo(second, 2));
        GetPostMediaAccessPort posts = (post, media, viewer) -> post.equals(first) ? PostMediaAccess.PUBLIC : null;
        try (var service = new GetPostAttachmentsService(ids -> rows, posts)) {
            var error = assertThrows(BusinessException.class, () -> service.getPostAttachments(ids(rows)));
            assertEquals(ErrorCode.MEDIA_ACCESS_UNAVAILABLE, error.getErrorCode());
        }
    }

    @Test
    @DisplayName("사진이 있는 글 50개를 조회하면 각 글을 한 번씩 확인한다")
    void checksFiftyPostsOnceEach() {
        var rows = photos(50);
        var calls = new ConcurrentLinkedQueue<UUID>();
        GetPostMediaAccessPort posts = (post, media, viewer) -> {
            calls.add(post);
            return PostMediaAccess.PUBLIC;
        };
        try (var service = new GetPostAttachmentsService(ids -> rows, posts)) {
            assertEquals(50, service.getPostAttachments(ids(rows)).size());
            assertEquals(50, calls.size());
            assertEquals(50, calls.stream().distinct().count());
        }
    }

    @Test
    @DisplayName("10개 확인이 진행 중이어도 50개씩 두 요청은 대기한 뒤 모두 성공한다")
    void acceptsOneHundredQueuedChecksWhileTenChecksAreRunning() throws Exception {
        var board = new BlockingBoard(10);
        var caller = Executors.newSingleThreadExecutor();
        try (var service = new GetPostAttachmentsService(GetPostAttachmentsServiceTest::candidates, board)) {
            var running = caller.submit(() -> service.getPostAttachments(ids(photos(10))));
            assertTrue(board.started.await(2, TimeUnit.SECONDS));
            var firstBatch = new FutureTask<>(() -> service.getPostAttachments(ids(photos(50))));
            var secondBatch = new FutureTask<>(() -> service.getPostAttachments(ids(photos(50))));
            var firstCaller = new Thread(firstBatch);
            var secondCaller = new Thread(secondBatch);
            firstCaller.start();
            secondCaller.start();
            try {
                awaitQueued(firstCaller);
                awaitQueued(secondCaller);
                assertFalse(firstBatch.isDone());
                assertFalse(secondBatch.isDone());
                assertEquals(10, board.active.get());
            } finally {
                board.release.countDown();
            }
            assertEquals(10, running.get(2, TimeUnit.SECONDS).size());
            assertEquals(50, firstBatch.get(2, TimeUnit.SECONDS).size());
            assertEquals(50, secondBatch.get(2, TimeUnit.SECONDS).size());
            assertEquals(10, board.peak.get());
        } finally {
            board.release.countDown();
            caller.shutdownNow();
        }
    }

    private static void awaitQueued(Thread caller) throws InterruptedException {
        // 전용 호출 스레드가 일괄 제출을 마치고 결과 대기에 진입한 뒤에만 게시판 응답을 허용한다.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (caller.getState() != Thread.State.TIMED_WAITING) {
            if (!caller.isAlive() || System.nanoTime() >= deadline) {
                fail("50개 요청이 결과 대기에 진입하지 못했습니다.");
            }
            Thread.sleep(1);
        }
    }

    @Test
    @DisplayName("10개가 실행 중이고 대기 요청이 100개를 넘으면 초과 요청을 거절한다")
    void rejectsOverflowWhileTenChecksAreRunning() throws Exception {
        var board = new BlockingBoard(10);
        var callers = Executors.newFixedThreadPool(4);
        var pending = new ExecutorCompletionService<Integer>(callers);
        try (var service = new GetPostAttachmentsService(GetPostAttachmentsServiceTest::candidates, board)) {
            var running = callers.submit(() -> service.getPostAttachments(ids(photos(10))));
            try {
                assertTrue(board.started.await(2, TimeUnit.SECONDS));
                for (int count : List.of(50, 50, 1)) {
                    var request = ids(photos(count));
                    pending.submit(() -> service.getPostAttachments(request).size());
                }
                var rejected = pending.poll(2, TimeUnit.SECONDS);
                assertNotNull(rejected);
                assertUnavailable(rejected);
                assertEquals(10, board.active.get());
            } finally {
                board.release.countDown();
            }
            assertEquals(10, running.get(2, TimeUnit.SECONDS).size());
            for (int i = 0; i < 2; i++) {
                var accepted = pending.poll(2, TimeUnit.SECONDS);
                assertNotNull(accepted);
                assertTrue(List.of(1, 50).contains(accepted.get()));
            }
            assertEquals(10, board.peak.get());
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    @DisplayName("게시판 확인이 전체 제한 시간을 넘으면 미완료 작업을 취소하고 조회를 거절한다")
    void cancelsUnfinishedCheckAtDeadline() throws Exception {
        var board = new BlockingBoard(1);
        var caller = Executors.newSingleThreadExecutor();
        try (var service = new GetPostAttachmentsService(GetPostAttachmentsServiceTest::candidates, board)) {
            var result = caller.submit(() -> service.getPostAttachments(List.of(first.toString())));
            assertTrue(board.started.await(2, TimeUnit.SECONDS));
            assertFalse(result.isDone());
            assertUnavailable(result);
            assertTrue(board.interrupted.await(2, TimeUnit.SECONDS));
            assertTrue(board.finished.await(2, TimeUnit.SECONDS));
            assertEquals(0, board.active.get());
        } finally {
            board.release.countDown();
            caller.shutdownNow();
        }
    }

    @Test
    @DisplayName("서비스가 종료되면 진행 중인 확인을 중단하고 새 요청을 거절한다")
    void interruptsRunningChecksAndRejectsNewRequestsOnClose() throws Exception {
        var board = new BlockingBoard(1);
        var caller = Executors.newSingleThreadExecutor();
        var service = new GetPostAttachmentsService(GetPostAttachmentsServiceTest::candidates, board);
        var request = List.of(first.toString());
        try {
            var result = caller.submit(() -> service.getPostAttachments(request));
            assertTrue(board.started.await(2, TimeUnit.SECONDS));
            service.close();
            assertTrue(board.interrupted.await(2, TimeUnit.SECONDS));
            assertTrue(board.finished.await(2, TimeUnit.SECONDS));
            assertUnavailable(result);
            assertEquals(0, board.active.get());
            var error = assertThrows(BusinessException.class, () -> service.getPostAttachments(request));
            assertEquals(ErrorCode.MEDIA_ACCESS_UNAVAILABLE, error.getErrorCode());
        } finally {
            board.release.countDown();
            service.close();
            caller.shutdownNow();
        }
    }

    private static void assertUnavailable(Future<?> result) {
        var error = assertThrows(ExecutionException.class, () -> result.get(5, TimeUnit.SECONDS));
        var failure = assertInstanceOf(BusinessException.class, error.getCause());
        assertEquals(ErrorCode.MEDIA_ACCESS_UNAVAILABLE, failure.getErrorCode());
    }

    private static List<PostAttachmentResultDto> candidates(List<String> request) {
        return request.stream().map(id -> photo(UUID.fromString(id), 1)).toList();
    }

    private static List<String> ids(List<PostAttachmentResultDto> rows) {
        return rows.stream().map(PostAttachmentResultDto::getTargetUuid).toList();
    }

    private static List<PostAttachmentResultDto> photos(int count) {
        return IntStream.rangeClosed(1, count).mapToObj(order -> photo(UUID.randomUUID(), order)).toList();
    }

    private static PostAttachmentResultDto photo(UUID post, long order) {
        return new PostAttachmentResultDto(post.toString(), UUID.randomUUID().toString(), order);
    }

    private static final class BlockingBoard implements GetPostMediaAccessPort {
        private final CountDownLatch started;
        private final CountDownLatch release = new CountDownLatch(1);
        private final CountDownLatch interrupted = new CountDownLatch(1);
        private final CountDownLatch finished = new CountDownLatch(1);
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger peak = new AtomicInteger();

        private BlockingBoard(int expectedCalls) {
            started = new CountDownLatch(expectedCalls);
        }

        @Override
        public PostMediaAccess getPostMediaAccess(UUID postId, UUID mediaId, UUID viewerId) {
            peak.accumulateAndGet(active.incrementAndGet(), Math::max);
            started.countDown();
            try {
                return release.await(10, TimeUnit.SECONDS) ? PostMediaAccess.PUBLIC : null;
            } catch (InterruptedException stop) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
                return null;
            } finally {
                active.decrementAndGet();
                finished.countDown();
            }
        }
    }
}
