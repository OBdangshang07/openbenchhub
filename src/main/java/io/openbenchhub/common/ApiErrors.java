package io.openbenchhub.common;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice
public class ApiErrors {
    private static final Logger log = LoggerFactory.getLogger(ApiErrors.class);
    public record ErrorBody(String code, String message, String requestId, Instant timestamp, Map<String, String> fields) {}
    @ExceptionHandler(ApiException.class)
    ResponseEntity<ErrorBody> api(ApiException ex) {
        var result=response(ex.status.value(), ex.code, ex.getMessage(), Map.of());
        if(ex.retryAfterSeconds==null)return result;
        return ResponseEntity.status(result.getStatusCode()).header("Retry-After",Long.toString(ex.retryAfterSeconds)).body(result.getBody());
    }
    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ErrorBody> parameterValidation(HandlerMethodValidationException ex) {
        if(ex.isForReturnValue())return unexpected(ex);
        return response(400,"VALIDATION_ERROR","Request parameter validation failed",Map.of());
    }
    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorBody> validation(MethodArgumentNotValidException ex) {
        var fields = new java.util.TreeMap<String, String>();
        ex.getBindingResult().getFieldErrors().forEach(e -> fields.put(e.getField(), e.getDefaultMessage()));
        return response(400, "VALIDATION_ERROR", "Request validation failed", fields);
    }
    @ExceptionHandler({HttpMessageNotReadableException.class, org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
        org.springframework.web.bind.MissingServletRequestParameterException.class, org.springframework.web.bind.MissingRequestHeaderException.class,
        org.springframework.web.multipart.support.MissingServletRequestPartException.class})
    ResponseEntity<ErrorBody> malformed(Exception ex) { return response(400, "INVALID_REQUEST", "Malformed request or unsupported field", Map.of()); }
    @ExceptionHandler({DataIntegrityViolationException.class, ObjectOptimisticLockingFailureException.class})
    ResponseEntity<ErrorBody> conflict(Exception ex) { return response(409, "CONFLICT", "Resource already exists or changed concurrently; reload before retrying", Map.of()); }
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ErrorBody> tooLarge(Exception ex) { return response(413, "UPLOAD_TOO_LARGE", "Upload exceeds 50 MiB", Map.of()); }
    @ExceptionHandler({org.springframework.web.servlet.resource.NoResourceFoundException.class,
        org.springframework.web.HttpRequestMethodNotSupportedException.class,
        org.springframework.web.HttpMediaTypeNotSupportedException.class,
        org.springframework.web.HttpMediaTypeNotAcceptableException.class})
    ResponseEntity<ErrorBody> http(Exception ex) {
        int status = ((org.springframework.web.ErrorResponse)ex).getStatusCode().value();
        return response(status, "HTTP_" + status, "Requested resource, method or representation is not available", Map.of());
    }
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorBody> unexpected(Exception ex) {
        String id = UUID.randomUUID().toString(); log.error("Request failed, reference {}", id, ex);
        return ResponseEntity.internalServerError().body(new ErrorBody("INTERNAL_ERROR", "Unexpected server error", id, Instant.now(), Map.of()));
    }
    private ResponseEntity<ErrorBody> response(int status, String code, String message, Map<String, String> fields) {
        return ResponseEntity.status(status).body(new ErrorBody(code, message, UUID.randomUUID().toString(), Instant.now(), fields));
    }
}
