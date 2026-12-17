package com.booktix.movie;

class MovieNotFoundException extends RuntimeException {
    MovieNotFoundException(long movieId) {
        super("Movie " + movieId + " was not found");
    }
}

class DuplicateMovieException extends RuntimeException {
    DuplicateMovieException() {
        super("An active movie already exists with this title, language, and duration");
    }
}

class InvalidMovieException extends RuntimeException {
    InvalidMovieException(String message) {
        super(message);
    }

    InvalidMovieException(String message, Throwable cause) {
        super(message, cause);
    }
}

class MovieHasScheduledScreeningsException extends RuntimeException {
    MovieHasScheduledScreeningsException(long movieId) {
        super("Movie " + movieId + " cannot be deactivated while it has scheduled screenings");
    }
}

class MoviePosterException extends RuntimeException {
    MoviePosterException(String message) {
        super(message);
    }

    MoviePosterException(String message, Throwable cause) {
        super(message, cause);
    }
}
