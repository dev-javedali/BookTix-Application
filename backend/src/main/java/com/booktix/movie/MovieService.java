package com.booktix.movie;

import com.booktix.movie.MovieDtos.MovieDetails;
import com.booktix.movie.MovieDtos.MoviePoster;
import com.booktix.movie.MovieDtos.MovieSort;
import com.booktix.movie.MovieDtos.MovieStatus;
import com.booktix.movie.MovieDtos.MovieWriteRequest;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class MovieService {

    private final MovieRepository movieRepository;
    private final MoviePosterService posterService;

    public MovieService(MovieRepository movieRepository, MoviePosterService posterService) {
        this.movieRepository = movieRepository;
        this.posterService = posterService;
    }

    public List<MovieDetails> browse(
        String search,
        String genre,
        String language,
        String sort
    ) {
        return movieRepository.findMovies(
            normalizeFilter(search),
            normalizeFilter(genre),
            normalizeFilter(language),
            MovieSort.parse(sort),
            false);
    }

    public List<MovieDetails> manage(
        String search,
        String genre,
        String language,
        String sort
    ) {
        return movieRepository.findMovies(
            normalizeFilter(search),
            normalizeFilter(genre),
            normalizeFilter(language),
            MovieSort.parse(sort),
            true);
    }

    public List<String> genres() {
        return movieRepository.findActiveGenres();
    }

    public List<String> languages() {
        return movieRepository.findActiveLanguages();
    }

    public MovieDetails getActiveMovie(long movieId) {
        return movieRepository.findMovie(movieId, false)
            .orElseThrow(() -> new MovieNotFoundException(movieId));
    }

    public MovieDetails getManagedMovie(long movieId) {
        return movieRepository.findMovie(movieId, true)
            .orElseThrow(() -> new MovieNotFoundException(movieId));
    }

    @Transactional
    public MovieDetails create(MovieWriteRequest request) {
        MovieDetails normalized = normalize(request);
        validateTrailerUrl(normalized.trailerUrl());
        ensureNotDuplicate(normalized, 0);
        long movieId = movieRepository.create(normalized);
        return getManagedMovie(movieId);
    }

    @Transactional
    public MovieDetails update(long movieId, MovieWriteRequest request) {
        MovieDetails normalized = normalize(request);
        validateTrailerUrl(normalized.trailerUrl());
        movieRepository.lockMovie(movieId);
        if (getManagedMovie(movieId).durationMin() != normalized.durationMin()
                && movieRepository.hasScheduledScreenings(movieId)) {
            throw new InvalidMovieException("Duration cannot change while shows are scheduled");
        }
        ensureNotDuplicate(normalized, movieId);
        if (!movieRepository.update(movieId, normalized)) {
            throw new MovieNotFoundException(movieId);
        }
        return getManagedMovie(movieId);
    }

    @Transactional
    public void setStatus(long movieId, MovieStatus status) {
        movieRepository.lockMovie(movieId);
        MovieDetails movie = getManagedMovie(movieId);
        if (MovieStatus.INACTIVE.name().equals(status.name())
            && "ACTIVE".equals(movie.status())
            && movieRepository.hasScheduledScreenings(movieId)) {
            throw new MovieHasScheduledScreeningsException(movieId);
        }
        movieRepository.updateStatus(movieId, status.name());
    }

    @Transactional
    public MovieDetails uploadPoster(long movieId, MultipartFile upload) {
        getManagedMovie(movieId);
        MoviePoster poster = posterService.validateAndRead(upload);
        movieRepository.updatePoster(movieId, poster);
        return getManagedMovie(movieId);
    }

    @Transactional
    public MovieDetails removePoster(long movieId) {
        getManagedMovie(movieId);
        movieRepository.removePoster(movieId);
        return getManagedMovie(movieId);
    }

    public MoviePoster getPoster(long movieId, boolean includeInactive) {
        if (includeInactive) {
            getManagedMovie(movieId);
        } else {
            getActiveMovie(movieId);
        }
        return movieRepository.findPoster(movieId, includeInactive)
            .orElseThrow(() -> new MovieNotFoundException(movieId));
    }

    private static MovieDetails normalize(MovieWriteRequest request) {
        String trailerUrl = request.trailerUrl() == null || request.trailerUrl().isBlank()
            ? null
            : request.trailerUrl().trim();
        return new MovieDetails(
            0,
            request.title().trim(),
            request.description().trim(),
            request.durationMin(),
            request.language().trim(),
            request.genre().trim(),
            trailerUrl,
            "ACTIVE",
            false,null,null,0L,0L);
    }

    private static String normalizeFilter(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static void validateTrailerUrl(String trailerUrl) {
        if (trailerUrl == null) {
            return;
        }
        try {
            URI uri = URI.create(trailerUrl);
            if (uri.getScheme() == null
                || !"https".equals(uri.getScheme().toLowerCase(Locale.ROOT))
                || uri.getHost() == null
                || uri.getUserInfo() != null) {
                throw new InvalidMovieException("Trailer URL must be a valid HTTPS URL");
            }
        } catch (IllegalArgumentException exception) {
            throw new InvalidMovieException("Trailer URL must be a valid HTTPS URL", exception);
        }
    }

    private void ensureNotDuplicate(MovieDetails movie, long excludedMovieId) {
        if (movieRepository.existsActiveDuplicate(
            movie.title(), movie.language(), movie.durationMin(), excludedMovieId)) {
            throw new DuplicateMovieException();
        }
    }
}
