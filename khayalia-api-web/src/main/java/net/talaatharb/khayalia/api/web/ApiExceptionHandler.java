package net.talaatharb.khayalia.api.web;

import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import net.talaatharb.khayalia.domain.StudioDomainException;
import net.talaatharb.khayalia.dto.ApiDtos.ApiError;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(StudioDomainException.class)
    public ResponseEntity<ApiError> domain(StudioDomainException ex) {
        return ResponseEntity.status(ex.httpStatus())
                .body(new ApiError(ex.code(), ex.getMessage(), ex.details()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiError> illegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest()
                .body(new ApiError("INVALID_ARGUMENT", ex.getMessage(), null));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> validation(MethodArgumentNotValidException ex) {
        String msg = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + " " + fe.getDefaultMessage())
                .findFirst()
                .orElse("Validation failed");
        return ResponseEntity.badRequest()
                .body(new ApiError("VALIDATION_FAILED", msg, Map.of()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> fallback(Exception ex) {
        log.error("Unhandled API exception", ex);
        return ResponseEntity.internalServerError()
                .body(new ApiError("INTERNAL_ERROR",
                        ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(), null));
    }
}
