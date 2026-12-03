package com.louiekury.media.upload.adapter.in.web.exception;

import com.louiekury.media.domain.exception.BusinessException;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class UploadMediaExceptionHandler extends ResponseEntityExceptionHandler {
    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<Object> handlePersistenceFailure() {
        return respond(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE", "미디어 저장 정보를 확인할 수 없습니다.");
    }

    @ExceptionHandler(BusinessException.class)
    ResponseEntity<Object> handleBusinessException(BusinessException exception) {
        return switch (exception.getErrorCode()) {
            case NOT_FOUND -> respond(HttpStatus.NOT_FOUND, "NOT_FOUND", "미디어를 찾을 수 없습니다.");
            case MEDIA_IN_USE -> respond(HttpStatus.CONFLICT, "MEDIA_IN_USE", "이미 연결된 미디어입니다.");
            case MEDIA_ACCESS_UNAVAILABLE ->
                respond(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_ACCESS_UNAVAILABLE", "미디어 권한을 확인할 수 없습니다.");
            case INVALID_UPLOAD_INPUT, INVALID_UPLOAD_QUERY, UNSUPPORTED_USAGE, EMPTY_FILE, VALIDATION_READ_ERROR ->
                invalidInput();
            case UNKNOWN_CONTENT, TYPE_MISMATCH ->
                respond(HttpStatus.BAD_REQUEST, "INVALID_MEDIA_TYPE", "파일 형식을 확인할 수 없습니다.");
            case UNSUPPORTED_TYPE -> unsupportedMediaType();
            case FILE_TOO_LARGE -> fileTooLarge();
            case IDEMPOTENCY_CONFLICT ->
                respond(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "같은 요청 키가 다른 파일에 사용되었습니다.");
            case DIRECT_UPLOAD_NOT_READY ->
                respond(HttpStatus.CONFLICT, "DIRECT_UPLOAD_NOT_READY", "아직 업로드한 파일을 확인할 수 없습니다.");
            case DIRECT_UPLOAD_EXPIRED -> respond(HttpStatus.GONE, "DIRECT_UPLOAD_EXPIRED", "업로드 요청이 만료되었습니다.");
            case DIRECT_UPLOAD_SIZE_MISMATCH ->
                respond(HttpStatus.BAD_REQUEST, "DIRECT_UPLOAD_SIZE_MISMATCH", "신청한 파일 크기와 다릅니다.");
            case STORAGE_REJECTED ->
                respond(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_REJECTED", "저장소에서 파일 저장을 거절했습니다.");
            case STORAGE_UNAVAILABLE, VALIDATION_WRITE_ERROR, UPLOAD_JOB_ID_CONFLICT, UPLOAD_OBJECT_KEY_CONFLICT,
                UPLOAD_JOB_WRITE_FAILED, UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN, UPLOAD_JOB_COMPLETION_CONFLICT,
                TEMPORARY_FILE_ERROR, OBJECT_NOT_FOUND, STORAGE_READ_ERROR, STORAGE_KEY_CONFLICT,
                STORAGE_CONCURRENT_CONFLICT, STORAGE_OUTCOME_UNKNOWN, STORED_CLEANUP_FAILED, PREPARED_UPLOAD_FAILED ->
                respond(HttpStatus.SERVICE_UNAVAILABLE, "STORAGE_UNAVAILABLE", "지금은 파일 저장을 완료할 수 없습니다.");
            default -> respond(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "요청을 처리할 수 없습니다.");
        };
    }

    @ExceptionHandler(MultipartException.class)
    ResponseEntity<Object> handleMalformedMultipart() {
        return invalidInput();
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
        Exception exception,
        Object body,
        HttpHeaders headers,
        HttpStatusCode status,
        WebRequest request
    ) {
        ResponseEntity<Object> mapped = switch (status.value()) {
            case 400 -> invalidInput();
            case 401 -> respond(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다.");
            case 413 -> fileTooLarge();
            case 415 -> unsupportedMediaType();
            default -> respond(status, "HTTP_ERROR", "요청을 처리할 수 없습니다.");
        };
        return super.handleExceptionInternal(exception, mapped.getBody(), headers, status, request);
    }

    private static ResponseEntity<Object> invalidInput() {
        return respond(HttpStatus.BAD_REQUEST, "INVALID_UPLOAD_INPUT", "업로드 입력값이 올바르지 않습니다.");
    }

    private static ResponseEntity<Object> fileTooLarge() {
        return respond(HttpStatus.valueOf(413), "FILE_TOO_LARGE", "파일이 허용 크기를 초과했습니다.");
    }

    private static ResponseEntity<Object> unsupportedMediaType() {
        return respond(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "지원하는 파일 형식이 아닙니다.");
    }

    private static ResponseEntity<Object> respond(HttpStatusCode status, String code, String message) {
        return ResponseEntity
            .status(status)
            .cacheControl(CacheControl.noStore())
            .body(Map.of("code", code, "message", message));
    }
}
