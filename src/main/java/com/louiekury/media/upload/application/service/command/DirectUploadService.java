package com.louiekury.media.upload.application.service.command;

import com.louiekury.media.domain.exception.BusinessException;
import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.shared.MediaType;
import com.louiekury.media.shared.MediaUsage;
import com.louiekury.media.storage.application.createmediastorage.CreateMediaStorageUseCase;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageRequestDto;
import com.louiekury.media.storage.application.port.in.dto.CreateMediaStorageResultDto;
import com.louiekury.media.storage.application.port.in.query.GetMediaObjectUseCase;
import com.louiekury.media.upload.application.UploadJobValidator;
import com.louiekury.media.upload.application.completeuploadjob.CompleteUploadJobUseCase;
import com.louiekury.media.upload.application.createuploadjob.CreateUploadJobUseCase;
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.port.in.command.DirectUploadUseCase;
import com.louiekury.media.upload.application.port.in.dto.CreateUploadJobRequestDto;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartRequestDto;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartResultDto;
import com.louiekury.media.upload.application.port.in.dto.RecoverUploadJobResultDto.Status;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import com.louiekury.media.upload.application.port.out.GetUploadJobPort;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.upload.application.recoveruploadjob.RecoverUploadJobUseCase;
import com.louiekury.media.upload.domain.UploadJob;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class DirectUploadService implements DirectUploadUseCase {
    private static final String CANDIDATES = "direct-upload-candidates/";
    private static final String FINAL_OBJECTS = "direct-upload-final/";
    private static final MediaUsage USAGE = MediaUsage.POST_ATTACHMENT;

    private final DirectUploadSessionPort sessions;
    private final PresignDirectUploadPort signer;
    private final GetMediaObjectUseCase objects;
    private final CreateMediaStorageUseCase storage;
    private final GetUploadJobPort jobs;
    private final CreateUploadJobUseCase prepareJob;
    private final CompleteUploadJobUseCase completeJob;
    private final RecoverUploadJobUseCase recovery;
    private final PublishDirectMediaPort media;
    private final Clock clock;
    private final String keyPrefix;
    private final Duration urlLifetime;
    private final Duration sessionLifetime;
    private final Duration completionLease;
    private final Duration resultLifetime;

    public DirectUploadService(
        DirectUploadSessionPort sessions,
        PresignDirectUploadPort signer,
        GetMediaObjectUseCase objects,
        CreateMediaStorageUseCase storage,
        GetUploadJobPort jobs,
        CreateUploadJobUseCase prepareJob,
        CompleteUploadJobUseCase completeJob,
        RecoverUploadJobUseCase recovery,
        PublishDirectMediaPort media,
        Clock clock,
        String keyPrefix,
        Duration urlLifetime,
        Duration sessionLifetime,
        Duration completionLease,
        Duration resultLifetime
    ) {
        this.sessions = sessions;
        this.signer = signer;
        this.objects = objects;
        this.storage = storage;
        this.jobs = jobs;
        this.prepareJob = prepareJob;
        this.completeJob = completeJob;
        this.recovery = recovery;
        this.media = media;
        this.clock = clock;
        this.keyPrefix = keyPrefix.isEmpty() ? "" : keyPrefix.replaceFirst("/+\\z", "") + "/";
        this.urlLifetime = positiveSeconds(urlLifetime);
        this.sessionLifetime = positiveSeconds(sessionLifetime);
        this.completionLease = positiveSeconds(completionLease);
        this.resultLifetime = positiveSeconds(resultLifetime);
        if (urlLifetime.compareTo(sessionLifetime) > 0 || urlLifetime.compareTo(Duration.ofDays(7)) > 0) {
            throw new IllegalArgumentException("direct upload URL lifetime exceeds the supported limit");
        }
        UUID example = new UUID(0, 0);
        UploadJobValidator.validateObjectKey(candidateKey(example));
        UploadJobValidator.validateObjectKey(finalKey(example));
    }

    @Override
    public DirectUploadStartResultDto start(DirectUploadStartRequestDto request) {
        MediaType type = validateStart(request);
        Instant now = now();
        var proposed = new DirectUploadSession(
            UUID.randomUUID(),
            request.getUploaderId(),
            request.getIdempotencyKey(),
            request.getFileName(),
            type.getMimeType(),
            request.getFileSize(),
            now,
            now.plus(sessionLifetime),
            null,
            null,
            null,
            null
        );
        boolean created = sessions.insert(proposed);
        DirectUploadSession session = created
            ? proposed
            : sessions
                .findByRequest(request.getUploaderId(), request.getIdempotencyKey())
                .orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_UNAVAILABLE));
        if (!session.getFileName().equals(proposed.getFileName()) || session.getSizeBytes() != proposed.getSizeBytes()
            || !session.getContentType().equals(proposed.getContentType())) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
        }
        Instant signingAt = now();
        boolean completed = publishedOrRejected(session, signingAt);
        if (completed || processing(session, signingAt)) {
            return startResult(session, null, null, created);
        }
        requireUnexpired(session, signingAt);

        Instant expiry = session.getCreatedAt().plus(urlLifetime);
        if (created) {
            expiry = signingAt.plus(urlLifetime);
        } else if (Duration.between(signingAt, expiry).getSeconds() < 1) {
            boolean uploaded = candidateExists(session);
            signingAt = now();
            requireUnexpired(session, signingAt);
            if (uploaded) {
                return startResult(session, null, null, false);
            }
            expiry = signingAt.plus(urlLifetime);
        }
        if (expiry.isAfter(session.getExpiresAt())) {
            expiry = session.getExpiresAt();
        }
        long seconds = Duration.between(signingAt, expiry).getSeconds();
        if (seconds < 1) {
            return startResult(session, null, null, created);
        }
        String url = signer
            .presignPut(candidateKey(session.getId()), session.getSizeBytes(), Duration.ofSeconds(seconds));
        return startResult(session, url, signingAt.plusSeconds(seconds), created);
    }

    private static void requireUnexpired(DirectUploadSession session, Instant now) {
        if (!now.isBefore(session.getExpiresAt())) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_EXPIRED);
        }
    }

    @Override
    public Optional<UploadMediaResultDto> complete(UUID uploaderId, UUID uploadId) {
        DirectUploadSession session = ownedSession(uploaderId, uploadId);
        Instant now = now();
        if (publishedOrRejected(session, now)) {
            return Optional.of(media.publishDirectUpload(uploadId));
        }
        if (processing(session, now)) {
            return Optional.empty();
        }
        boolean expired = !now.isBefore(session.getExpiresAt());
        UUID token = UUID.randomUUID();
        UploadJob expiredJob = expired ? loadExpiredJob(session, now) : null;
        boolean claimed = expired
            ? sessions.claimRecovery(uploadId, token, now, now.plus(completionLease), now.minus(resultLifetime))
            : sessions.claim(uploadId, token, now, now.plus(completionLease));
        if (!claimed) {
            return publishedOrRejected(ownedSession(uploaderId, uploadId), now())
                ? Optional.of(media.publishDirectUpload(uploadId))
                : Optional.empty();
        }
        try {
            if (expired) {
                if (!expiredJob.isCompleted() && !recoverOrAllowRestaging(uploadId)) {
                    throw new BusinessException(ErrorCode.DIRECT_UPLOAD_EXPIRED);
                }
            } else {
                prepareAndComplete(session, token);
            }
            if (!sessions.finish(uploadId, token, now())) {
                return Optional.empty();
            }
            return Optional.of(media.publishDirectUpload(uploadId));
        } catch (BusinessException error) {
            if (error.getErrorCode() == ErrorCode.DIRECT_UPLOAD_IN_PROGRESS) {
                return Optional.empty();
            }
            if (isFileRejection(error.getErrorCode())) {
                sessions.reject(uploadId, token, error.getErrorCode());
            }
            throw error;
        } finally {
            sessions.release(uploadId, token);
        }
    }

    private void prepareAndComplete(DirectUploadSession session, UUID token) {
        UUID uploadId = session.getId();
        UploadJob existing = jobs.getUploadJob(uploadId).orElse(null);
        if (existing != null) {
            checkJobIdentity(session, existing);
            if (existing.isCompleted() || recoverOrAllowRestaging(uploadId)) {
                return;
            }
        }
        try (InputStream input = candidate(session)) {
            var request = CreateMediaStorageRequestDto
                .of(USAGE, session.getFileName(), session.getContentType(), input, finalKey(uploadId));
            storage.createMediaStorage(request, snapshot -> recordPrepared(session, token, existing, snapshot));
        } catch (IOException failure) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        } catch (BusinessException failure) {
            if (shouldCheckStoredObject(failure) && jobs.getUploadJob(uploadId).isPresent()
                && recoverOrAllowRestaging(uploadId)) {
                return;
            }
            if (failure.getErrorCode() == ErrorCode.VALIDATION_READ_ERROR) {
                throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
            }
            throw failure;
        }
        UploadJob prepared = jobs
            .getUploadJob(uploadId)
            .orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_UNAVAILABLE));
        checkJobIdentity(session, prepared);
        if (completeJob.completeUploadJob(prepared).isEmpty() && !recoverOrAllowRestaging(uploadId)) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE);
        }
    }

    private UploadJob loadExpiredJob(DirectUploadSession session, Instant now) {
        if (!now.isBefore(session.getExpiresAt().plus(resultLifetime))) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_EXPIRED);
        }
        UploadJob job = jobs
            .getUploadJob(session.getId())
            .orElseThrow(() -> new BusinessException(ErrorCode.DIRECT_UPLOAD_EXPIRED));
        checkJobIdentity(session, job);
        return job;
    }

    private void recordPrepared(
        DirectUploadSession session,
        UUID token,
        UploadJob existing,
        CreateMediaStorageResultDto snapshot
    ) {
        if (snapshot.getSizeBytes() != session.getSizeBytes()) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_SIZE_MISMATCH);
        }
        Instant now = now();
        if (!sessions.refresh(session.getId(), token, now, now.plus(completionLease))) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_IN_PROGRESS);
        }
        if (existing != null) {
            if (!Objects.equals(existing.getChecksumSha256(), snapshot.getChecksumSha256())) {
                throw new BusinessException(ErrorCode.IDEMPOTENCY_CONFLICT);
            }
            return;
        }
        // 세션 키와 multipart의 멱등 키는 별개의 네임스페이스입니다.
        prepareJob
            .createUploadJob(
                CreateUploadJobRequestDto
                    .of(
                        session.getId(),
                        finalKey(session.getId()),
                        session.getUploaderId(),
                        USAGE,
                        now,
                        now,
                        session.getFileName(),
                        session.getContentType(),
                        snapshot.getSizeBytes(),
                        snapshot.getChecksumSha256()
                    )
            );
    }

    private boolean recoverOrAllowRestaging(UUID uploadId) {
        var result = recovery.recoverUploadJob(uploadId);
        if (result.getStatus() == Status.COMPLETED) {
            return true;
        }
        if (result.getStatus() == Status.OBJECT_ABSENT) {
            return false;
        }
        throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, result.getFailure());
    }

    private DirectUploadSession ownedSession(UUID uploaderId, UUID uploadId) {
        return sessions
            .findById(uploadId)
            .filter(session -> session.getUploaderId().equals(uploaderId))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private InputStream candidate(DirectUploadSession session) {
        try {
            return objects.getMediaObject(candidateKey(session.getId()));
        } catch (BusinessException error) {
            if (error.getErrorCode() == ErrorCode.NOT_FOUND) {
                throw new BusinessException(ErrorCode.DIRECT_UPLOAD_NOT_READY);
            }
            throw error;
        }
    }

    private boolean candidateExists(DirectUploadSession session) {
        try (InputStream ignored = candidate(session)) {
            return true;
        } catch (IOException failure) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        } catch (BusinessException failure) {
            if (failure.getErrorCode() == ErrorCode.DIRECT_UPLOAD_NOT_READY) {
                return false;
            }
            throw failure;
        }
    }

    private boolean publishedOrRejected(DirectUploadSession session, Instant now) {
        if (session.getCompletedAt() != null) {
            if (now.isBefore(session.getCompletedAt().plus(resultLifetime))) {
                return true;
            }
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_EXPIRED);
        }
        if (session.getRejection() != null) {
            throw new BusinessException(session.getRejection());
        }
        return false;
    }

    private void checkJobIdentity(DirectUploadSession session, UploadJob job) {
        if (!job.getUploaderId().equals(session.getUploaderId()) || job.getUsage() != USAGE
            || !finalKey(session.getId()).equals(job.getObjectKey()) || !session.getFileName().equals(job.getFileName())
            || !session.getContentType().equals(job.getContentType())
            || !Objects.equals(session.getSizeBytes(), job.getFileSizeBytes())) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE);
        }
    }

    private static boolean processing(DirectUploadSession session, Instant now) {
        return session.getLeaseUntil() != null && now.isBefore(session.getLeaseUntil());
    }

    private static boolean shouldCheckStoredObject(BusinessException error) {
        return switch (error.getErrorCode()) {
            case STORAGE_KEY_CONFLICT, STORAGE_CONCURRENT_CONFLICT, STORAGE_OUTCOME_UNKNOWN, STORED_CLEANUP_FAILED,
                UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN -> true;
            default -> false;
        };
    }

    private static boolean isFileRejection(ErrorCode error) {
        return switch (error) {
            case EMPTY_FILE, UNKNOWN_CONTENT, TYPE_MISMATCH, UNSUPPORTED_TYPE, FILE_TOO_LARGE,
                DIRECT_UPLOAD_SIZE_MISMATCH, IDEMPOTENCY_CONFLICT -> true;
            default -> false;
        };
    }

    private static MediaType validateStart(DirectUploadStartRequestDto request) {
        if (request == null || request.getUploaderId() == null || request.getFileSize() == null
            || request.getFileSize() <= 0) {
            throw new BusinessException(ErrorCode.INVALID_UPLOAD_INPUT);
        }
        UploadJobValidator.validateIdempotencyKey(request.getIdempotencyKey());
        UploadJobValidator.validateFileName(request.getFileName());
        if (request.getUsage() != USAGE) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_USAGE);
        }
        MediaType extension = MediaType.fromFilename(request.getFileName());
        MediaType declared = MediaType.fromContentType(request.getContentType());
        if (extension == null || declared == null || extension == MediaType.MP4 || declared == MediaType.MP4) {
            throw new BusinessException(ErrorCode.UNSUPPORTED_TYPE);
        }
        if (extension != declared) {
            throw new BusinessException(ErrorCode.TYPE_MISMATCH);
        }
        if (request.getFileSize() > extension.getMaxBytes()) {
            throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
        }
        return declared;
    }

    private static DirectUploadStartResultDto startResult(
        DirectUploadSession session,
        String url,
        Instant expiresAt,
        boolean created
    ) {
        return new DirectUploadStartResultDto(session.getId(), url, expiresAt, session.getExpiresAt(), created);
    }

    private static Duration positiveSeconds(Duration duration) {
        if (duration.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new IllegalArgumentException("direct upload durations must be at least one second");
        }
        return duration;
    }

    private String candidateKey(UUID id) {
        return keyPrefix + CANDIDATES + id;
    }

    private String finalKey(UUID id) {
        return keyPrefix + FINAL_OBJECTS + id;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
