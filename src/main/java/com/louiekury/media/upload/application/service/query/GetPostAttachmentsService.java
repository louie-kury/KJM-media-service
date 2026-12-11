package com.louiekury.media.upload.application.service.query;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.upload.application.model.PostMediaAccess;
import com.louiekury.media.upload.application.port.in.dto.PostAttachmentResultDto;
import com.louiekury.media.upload.application.port.in.query.GetPostAttachmentsUseCase;
import com.louiekury.media.upload.application.port.out.FindPostAttachmentsPort;
import com.louiekury.media.upload.application.port.out.GetPostMediaAccessPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Service;

@Service
public class GetPostAttachmentsService implements GetPostAttachmentsUseCase, AutoCloseable {
    private static final int PARALLEL_CHECKS = 10;
    private static final int MAX_QUEUED_CHECKS = 100;
    private static final int CHECK_TIMEOUT_SECONDS = 3;

    private final FindPostAttachmentsPort media;
    private final GetPostMediaAccessPort posts;
    private final ThreadPoolExecutor checks = new ThreadPoolExecutor(
        PARALLEL_CHECKS,
        PARALLEL_CHECKS,
        0,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(MAX_QUEUED_CHECKS)
    );

    public GetPostAttachmentsService(FindPostAttachmentsPort media, GetPostMediaAccessPort posts) {
        this.media = media;
        this.posts = posts;
    }

    @Override
    public List<PostAttachmentResultDto> getPostAttachments(List<String> postIds) {
        var candidates = media.findPostAttachments(postIds);
        Set<UUID> seen = new HashSet<>();
        List<Callable<Optional<UUID>>> tasks = new ArrayList<>();
        for (var item : candidates) {
            UUID postId = UUID.fromString(item.getTargetUuid());
            if (seen.add(postId)) {
                tasks.add(() -> publicPost(postId, item.getMediaId()));
            }
        }
        Set<UUID> visible = checkAccess(tasks);
        return candidates.stream().filter(item -> visible.contains(UUID.fromString(item.getTargetUuid()))).toList();
    }

    private Optional<UUID> publicPost(UUID postId, String mediaId) {
        var access = posts.getPostMediaAccess(postId, UUID.fromString(mediaId), null);
        if (access == null) {
            throw new BusinessException(ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
        }
        return access == PostMediaAccess.PUBLIC ? Optional.of(postId) : Optional.empty();
    }

    private Set<UUID> checkAccess(List<Callable<Optional<UUID>>> tasks) {
        Set<UUID> visible = new HashSet<>();
        try {
            for (var result : checks.invokeAll(tasks, CHECK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                result.get().ifPresent(visible::add);
            }
            return visible;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
        } catch (ExecutionException | CancellationException | RejectedExecutionException unavailable) {
            throw new BusinessException(ErrorCode.MEDIA_ACCESS_UNAVAILABLE);
        }
    }

    @Override
    public void close() {
        checks.shutdownNow();
    }
}
