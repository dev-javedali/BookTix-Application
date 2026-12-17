package com.booktix.identity;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class IdentityExceptionHandler {

    @ExceptionHandler(DuplicateEmailException.class)
    public ResponseEntity<ApiError> duplicateEmail() {
        return error(HttpStatus.CONFLICT, "An account already uses this email address");
    }

    @ExceptionHandler(InvalidPasswordException.class)
    public ResponseEntity<ApiError> invalidPassword() {
        return error(HttpStatus.BAD_REQUEST,
            "Password must be at least 12 characters and no more than 72 UTF-8 bytes");
    }

    @ExceptionHandler(IncorrectCurrentPasswordException.class)
    public ResponseEntity<ApiError> incorrectCurrentPassword() {
        return error(HttpStatus.BAD_REQUEST, "Current password is incorrect");
    }

    @ExceptionHandler({InvalidCredentialsException.class, InvalidSecondFactorException.class})
    public ResponseEntity<ApiError> invalidCredentials() {
        return error(HttpStatus.UNAUTHORIZED, "Credentials could not be verified");
    }

    @ExceptionHandler(PendingAdminLoginException.class)
    public ResponseEntity<ApiError> pendingAdminLoginExpired() {
        return error(HttpStatus.UNAUTHORIZED, "Administrator verification is required; sign in again");
    }

    @ExceptionHandler(AdminAuthenticatorNotConfiguredException.class)
    public ResponseEntity<ApiError> missingAdminAuthenticator() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "Administrator authenticator is not configured");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> invalidRequest(MethodArgumentNotValidException exception) {
        List<String> errors = exception.getBindingResult().getFieldErrors().stream()
            .map(field -> field.getField() + ": " + field.getDefaultMessage())
            .distinct()
            .toList();
        return ResponseEntity.badRequest().body(new ApiError(false, "Request validation failed", errors));
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiError(false, message, List.of()));
    }
}
