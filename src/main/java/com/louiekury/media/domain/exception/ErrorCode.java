package com.louiekury.media.domain.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    INVALID_UPLOAD_INPUT("Invalid upload input"),
    INVALID_UPLOAD_QUERY("Invalid upload query"),
    UNSUPPORTED_USAGE("Unsupported media usage"),
    UNSUPPORTED_TYPE("Unsupported media type"),
    EMPTY_FILE("The file is empty"),
    UNKNOWN_CONTENT("Unknown media content"),
    TYPE_MISMATCH("Media types do not match"),
    FILE_TOO_LARGE("The file is too large"),
    VALIDATION_READ_ERROR("Could not read the input"),
    VALIDATION_WRITE_ERROR("Could not stage the validated data"),
    UPLOAD_JOB_ID_CONFLICT("Upload job ID already exists"),
    UPLOAD_REQUEST_KEY_EXISTS("An upload request already uses this key"),
    IDEMPOTENCY_CONFLICT("The idempotency key was used for a different request"),
    DIRECT_UPLOAD_NOT_READY("The upload candidate does not exist yet"),
    DIRECT_UPLOAD_EXPIRED("The direct upload session has expired"),
    DIRECT_UPLOAD_IN_PROGRESS("Another request holds the direct upload lease"),
    DIRECT_UPLOAD_SIZE_MISMATCH("The received file differs from the declared length"),
    UPLOAD_OBJECT_KEY_CONFLICT("Upload job object key already exists"),
    UPLOAD_JOB_WRITE_FAILED("Could not save the upload job"),
    UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN("Upload job commit outcome is unknown"),
    UPLOAD_JOB_COMPLETION_CONFLICT("Upload job preparation changed before completion"),
    TEMPORARY_FILE_ERROR("Temporary file operation failed"),
    OBJECT_NOT_FOUND("Object not found"),
    NOT_FOUND("Media not found"),
    MEDIA_IN_USE("Media is attached"),
    MEDIA_ACCESS_UNAVAILABLE("Media access decision is unavailable"),
    STORAGE_READ_ERROR("Could not read the object"),
    STORAGE_KEY_CONFLICT("Object already exists"),
    STORAGE_CONCURRENT_CONFLICT("Concurrent object write conflict"),
    STORAGE_REJECTED("Object storage rejected the request"),
    STORAGE_UNAVAILABLE("Upload storage or completion is temporarily unavailable"),
    STORAGE_OUTCOME_UNKNOWN("Object storage outcome is unknown"),
    STORED_CLEANUP_FAILED("Object stored but temporary file cleanup failed"),
    PREPARED_UPLOAD_FAILED("Prepared upload failed");

    private final String message;
}
