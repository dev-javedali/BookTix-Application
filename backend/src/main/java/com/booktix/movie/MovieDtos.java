package com.booktix.movie;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class MovieDtos {

    private MovieDtos() {
    }

    public record MovieWriteRequest(
        @NotBlank @Size(max = 255) String title,
        @NotBlank @Size(max = 5000) String description,
        @Positive @Max(1440) int durationMin,
        @NotBlank @Size(max = 80) String language,
        @NotBlank @Size(max = 120) String genre,
        @Size(max = 2048) String trailerUrl
    ) {
    }

    public record MovieStatusRequest(@NotNull MovieStatus status) {
    }

    public enum MovieStatus {
        ACTIVE,
        INACTIVE
    }

    public record MovieDetails(
        long movieId,
        String title,
        String description,
        int durationMin,
        String language,
        String genre,
        String trailerUrl,
        String status,
        boolean posterAvailable, java.time.LocalDate releaseDate, String ageRating, long bookings, long recentBookings
    ) {
    }

    public record MoviePoster(byte[] data, String contentType) {
    }

    public enum MovieSort {
        TITLE_ASC("lower(title) ASC, movie_id ASC"),
        TITLE_DESC("lower(title) DESC, movie_id ASC"),
        DURATION_ASC("duration_min ASC, lower(title) ASC, movie_id ASC"),
        DURATION_DESC("duration_min DESC, lower(title) ASC, movie_id ASC");

        private final String orderBy;

        MovieSort(String orderBy) {
            this.orderBy = orderBy;
        }

        public String orderBy() {
            return orderBy;
        }

        public static MovieSort parse(String value) {
            try {
                return value == null || value.isBlank()
                    ? TITLE_ASC
                    : valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException exception) {
                throw new InvalidMovieException(
                    "Sort must be TITLE_ASC, TITLE_DESC, DURATION_ASC, or DURATION_DESC");
            }
        }
    }
}
