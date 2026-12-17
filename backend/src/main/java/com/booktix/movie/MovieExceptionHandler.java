package com.booktix.movie;

import com.booktix.identity.ApiError;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

@RestControllerAdvice
public class MovieExceptionHandler {

    @ExceptionHandler(MovieNotFoundException.class)
    public ResponseEntity<ApiError> notFound(MovieNotFoundException exception) {
        return error(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(MovieHasScheduledScreeningsException.class)
    public ResponseEntity<ApiError> scheduledScreenings(MovieHasScheduledScreeningsException exception) {
        return error(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler(DuplicateMovieException.class)
    public ResponseEntity<ApiError> duplicate(DuplicateMovieException exception) {
        return error(HttpStatus.CONFLICT, exception.getMessage());
    }

    @ExceptionHandler({InvalidMovieException.class, MoviePosterException.class})
    public ResponseEntity<ApiError> invalidMovie(RuntimeException exception) {
        return error(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> uploadTooLarge() {
        return error(HttpStatus.CONTENT_TOO_LARGE, "Poster image must be no larger than 5 MB");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> unreadableRequest() {
        return error(HttpStatus.BAD_REQUEST, "Request body is invalid");
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new ApiError(false, message, List.of()));
    }
}
