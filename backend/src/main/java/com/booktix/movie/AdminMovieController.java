package com.booktix.movie;

import com.booktix.identity.ApiResponse;
import com.booktix.movie.MovieDtos.MovieDetails;
import com.booktix.movie.MovieDtos.MoviePoster;
import com.booktix.movie.MovieDtos.MovieStatusRequest;
import com.booktix.movie.MovieDtos.MovieWriteRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/admin/movies")
public class AdminMovieController {

    private final MovieService movieService;

    public AdminMovieController(MovieService movieService) {
        this.movieService = movieService;
    }

    @GetMapping
    public ApiResponse<List<MovieDetails>> list(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) String genre,
        @RequestParam(required = false) String language,
        @RequestParam(defaultValue = "TITLE_ASC") String sort
    ) {
        return ApiResponse.ok("Managed movie catalogue",
            movieService.manage(search, genre, language, sort));
    }

    @GetMapping("/{movieId}")
    public ApiResponse<MovieDetails> details(@PathVariable long movieId) {
        return ApiResponse.ok("Managed movie details", movieService.getManagedMovie(movieId));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<MovieDetails>> create(
        @Valid @RequestBody MovieWriteRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.ok("Movie created", movieService.create(request)));
    }

    @PutMapping("/{movieId}")
    public ApiResponse<MovieDetails> update(
        @PathVariable long movieId,
        @Valid @RequestBody MovieWriteRequest request
    ) {
        return ApiResponse.ok("Movie updated", movieService.update(movieId, request));
    }

    @PatchMapping("/{movieId}/status")
    public ApiResponse<MovieDetails> updateStatus(
        @PathVariable long movieId,
        @Valid @RequestBody MovieStatusRequest request
    ) {
        movieService.setStatus(movieId, request.status());
        return ApiResponse.ok("Movie status updated", movieService.getManagedMovie(movieId));
    }

    @DeleteMapping("/{movieId}")
    public ApiResponse<MovieDetails> deactivate(@PathVariable long movieId) {
        movieService.setStatus(movieId, MovieDtos.MovieStatus.INACTIVE);
        return ApiResponse.ok("Movie deactivated", movieService.getManagedMovie(movieId));
    }

    @PostMapping(path = "/{movieId}/poster", consumes = "multipart/form-data")
    public ApiResponse<MovieDetails> uploadPoster(
        @PathVariable long movieId,
        @RequestPart("file") MultipartFile file
    ) {
        return ApiResponse.ok("Movie poster uploaded", movieService.uploadPoster(movieId, file));
    }

    @DeleteMapping("/{movieId}/poster")
    public ApiResponse<MovieDetails> removePoster(@PathVariable long movieId) {
        return ApiResponse.ok("Movie poster removed", movieService.removePoster(movieId));
    }

    @GetMapping("/{movieId}/poster")
    public ResponseEntity<byte[]> poster(@PathVariable long movieId) {
        MoviePoster poster = movieService.getPoster(movieId, true);
        return MovieController.posterResponse(poster);
    }
}
