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
import com.louiekury.media.upload.application.model.DirectUploadSession;
import com.louiekury.media.upload.application.model.MediaKeyPrefix;
import com.louiekury.media.upload.application.port.in.command.DirectUploadUseCase;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartRequestDto;
import com.louiekury.media.upload.application.port.in.dto.DirectUploadStartResultDto;
import com.louiekury.media.upload.application.port.in.dto.UploadMediaResultDto;
import com.louiekury.media.upload.application.port.out.DirectUploadSessionPort;
import com.louiekury.media.upload.application.port.out.PresignDirectUploadPort;
import com.louiekury.media.upload.application.port.out.PublishDirectMediaPort;
import com.louiekury.media.validation.application.createmediavalidation.CreateMediaValidationUseCase;
import com.louiekury.media.validation.application.port.in.dto.CreateMediaValidationRequestDto;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class DirectUploadService implements DirectUploadUseCase {
    private static final String CANDIDATES = "direct-upload-candidates/";
    private static final String FINAL_OBJECTS = "direct-upload-final/";
    private static final String SINGLE_WRITE_OBJECTS = "direct-upload-objects/";

    private final DirectUploadSessionPort sessions;
    private final PresignDirectUploadPort signer;
    private final GetMediaObjectUseCase objects;
    private final CreateMediaStorageUseCase storage;
    private final PublishDirectMediaPort media;
    private final Clock clock;
    private final String keyPrefix;
    private final Duration urlLifetime;
    private final Duration sessionLifetime;
    private final Duration completionLease;
    private final Duration resultLifetime;
    private final CreateMediaValidationUseCase validator;
    private final boolean singleWriteEnabled;
    private final boolean acceptingNewUploads;
    private final boolean memberProfileEnabled;

    public DirectUploadService(
        DirectUploadSessionPort sessions,
        PresignDirectUploadPort signer,
        GetMediaObjectUseCase objects,
        CreateMediaStorageUseCase storage,
        PublishDirectMediaPort media,
        Clock clock,
        MediaKeyPrefix keyPrefix,
        Duration urlLifetime,
        Duration sessionLifetime,
        Duration completionLease,
        Duration resultLifetime,
        CreateMediaValidationUseCase validator,
        boolean singleWriteEnabled,
        boolean acceptingNewUploads,
        boolean memberProfileEnabled
    ) {
        this.sessions = sessions;
        this.signer = signer;
        this.objects = objects;
        this.storage = storage;
        this.media = media;
        this.clock = clock;
        this.keyPrefix = keyPrefix.getValue();
        this.urlLifetime = positiveSeconds(urlLifetime);
        this.sessionLifetime = positiveSeconds(sessionLifetime);
        this.completionLease = positiveSeconds(completionLease);
        this.resultLifetime = positiveSeconds(resultLifetime);
        this.validator = validator;
        this.singleWriteEnabled = singleWriteEnabled;
        this.acceptingNewUploads = acceptingNewUploads;
        this.memberProfileEnabled = memberProfileEnabled;
        if (urlLifetime.compareTo(sessionLifetime) > 0 || urlLifetime.compareTo(Duration.ofDays(7)) > 0) {
            throw new IllegalArgumentException("direct upload URL lifetime exceeds the supported limit");
        }
        UUID example = new UUID(0, 0);
        UploadJobValidator.validateObjectKey(candidateKey(example));
        UploadJobValidator.validateObjectKey(finalKey(example));
        UploadJobValidator.validateObjectKey(singleWriteKey(example));
    }

    @Override
    public boolean hasSession(UUID uploaderId, String idempotencyKey) {
        UploadJobValidator.validateIdempotencyKey(idempotencyKey);
        return sessions.findByRequest(uploaderId, idempotencyKey).isPresent();
    }

    @Override
    public DirectUploadStartResultDto start(DirectUploadStartRequestDto request) {
        MediaType type = validateStart(request);
        Instant now = now();
        UUID uploadId = UUID.randomUUID();
        boolean memberProfile = request.getUsage() == MediaUsage.MEMBER_PROFILE;
        var proposed = new DirectUploadSession(
            uploadId,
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
            null,
            memberProfile || singleWriteEnabled ? singleWriteKey(uploadId) : null,
            false,
            request.getUsage()
        );
        boolean acceptsUsage = !memberProfile || memberProfileEnabled;
        boolean created = acceptingNewUploads && acceptsUsage && sessions.insert(proposed);
        DirectUploadSession session = created
            ? proposed
            : sessions
                .findByRequest(request.getUploaderId(), request.getIdempotencyKey())
                .orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_UNAVAILABLE));
        if (!session.getFileName().equals(proposed.getFileName()) || session.getSizeBytes() != proposed.getSizeBytes()
            || !session.getContentType().equals(proposed.getContentType())
            || session.getUsage() != proposed.getUsage()) {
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
        String url = signer.presignPut(uploadKey(session), session.getSizeBytes(), Duration.ofSeconds(seconds));
        return startResult(session, url, signingAt.plusSeconds(seconds), created);
    }

    private static void requireUnexpired(DirectUploadSession session, Instant now) {
        if (session.isCleanupStarted() || !now.isBefore(session.getExpiresAt())) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_EXPIRED);
        }
    }

    @Override
    public Optional<UploadMediaResultDto> complete(UUID uploaderId, UUID uploadId) {
        DirectUploadSession session = ownedSession(uploaderId, uploadId);
        Instant now = now();
        if (publishedOrRejected(session, now)) {
            return Optional.of(completedResult(uploadId));
        }
        if (processing(session, now)) {
            return Optional.empty();
        }
        requireUnexpired(session, now);

        UUID token = UUID.randomUUID();
        if (!sessions.claim(uploadId, token, now, now.plus(completionLease))) {
            return afterLostClaim(uploaderId, uploadId);
        }
        try {
            CreateMediaStorageResultDto stored = storeCandidate(session, token);
            var published = media.completeDirectUpload(session, token, stored, now());
            return published.isPresent() ? published : afterLostClaim(uploaderId, uploadId);
        } catch (BusinessException error) {
            if (error.getErrorCode() == ErrorCode.DIRECT_UPLOAD_IN_PROGRESS) {
                return afterLostClaim(uploaderId, uploadId);
            }
            if (isFileRejection(error.getErrorCode())) {
                sessions.reject(uploadId, token, error.getErrorCode());
            }
            throw error;
        } finally {
            sessions.release(uploadId, token);
        }
    }

    private Optional<UploadMediaResultDto> afterLostClaim(UUID uploaderId, UUID uploadId) {
        DirectUploadSession current = ownedSession(uploaderId, uploadId);
        Instant now = now();
        if (publishedOrRejected(current, now)) {
            return Optional.of(completedResult(uploadId));
        }
        if (!processing(current, now)) {
            requireUnexpired(current, now);
        }
        return Optional.empty();
    }

    private UploadMediaResultDto completedResult(UUID uploadId) {
        return media.findDirectUpload(uploadId).orElseThrow(() -> new BusinessException(ErrorCode.STORAGE_UNAVAILABLE));
    }

    private CreateMediaStorageResultDto storeCandidate(DirectUploadSession session, UUID token) {
        try (InputStream input = candidate(session)) {
            if (session.getObjectKey() != null) {
                return inspectUploadedObject(session, input);
            }
            var request = CreateMediaStorageRequestDto
                .of(
                    session.getUsage(),
                    session.getFileName(),
                    session.getContentType(),
                    input,
                    finalKey(session.getId())
                );
            return storage
                .createMediaStorageForPublication(request, snapshot -> refreshForStorage(session, token, snapshot));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Missing required SHA-256 algorithm", failure);
        } catch (IOException failure) {
            throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
        } catch (BusinessException failure) {
            if (failure.getErrorCode() == ErrorCode.VALIDATION_READ_ERROR) {
                throw new BusinessException(ErrorCode.STORAGE_UNAVAILABLE, failure);
            }
            throw failure;
        }
    }

    private CreateMediaStorageResultDto inspectUploadedObject(DirectUploadSession session, InputStream input)
        throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        var output = new DigestOutputStream(OutputStream.nullOutputStream(), digest);
        var request = CreateMediaValidationRequestDto
            .of(session.getUsage(), session.getFileName(), session.getContentType(), input, output);
        var validated = validator.createMediaValidation(request);
        if (validated.getSizeBytes() != session.getSizeBytes()) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_SIZE_MISMATCH);
        }
        return CreateMediaStorageResultDto
            .of(
                session.getObjectKey(),
                validated.getType(),
                validated.getSizeBytes(),
                Base64.getEncoder().encodeToString(digest.digest())
            );
    }

    private void refreshForStorage(DirectUploadSession session, UUID token, CreateMediaStorageResultDto snapshot) {
        if (snapshot.getSizeBytes() != session.getSizeBytes()) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_SIZE_MISMATCH);
        }
        Instant now = now();
        if (!sessions.refresh(session.getId(), token, now, now.plus(completionLease))) {
            throw new BusinessException(ErrorCode.DIRECT_UPLOAD_IN_PROGRESS);
        }
    }

    private DirectUploadSession ownedSession(UUID uploaderId, UUID uploadId) {
        return sessions
            .findById(uploadId)
            .filter(session -> session.getUploaderId().equals(uploaderId))
            .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private InputStream candidate(DirectUploadSession session) {
        try {
            return objects.getMediaObject(uploadKey(session));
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

    private static boolean processing(DirectUploadSession session, Instant now) {
        return session.getLeaseUntil() != null && now.isBefore(session.getLeaseUntil());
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
        if (request.getUsage() != MediaUsage.POST_ATTACHMENT && request.getUsage() != MediaUsage.MEMBER_PROFILE) {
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

    private String singleWriteKey(UUID id) {
        return keyPrefix + SINGLE_WRITE_OBJECTS + id;
    }

    private String uploadKey(DirectUploadSession session) {
        return session.getObjectKey() == null ? candidateKey(session.getId()) : session.getObjectKey();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
