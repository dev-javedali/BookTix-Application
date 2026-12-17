package com.booktix.movie;

import com.booktix.identity.ApiResponse;
import com.booktix.movie.MovieDtos.MovieDetails;
import com.booktix.movie.MovieDtos.MoviePoster;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/movies")
public class MovieController {

    private final MovieService movieService;

    public MovieController(MovieService movieService) {
        this.movieService = movieService;
    }

    @GetMapping
    public ApiResponse<List<MovieDetails>> browse(
        @RequestParam(required = false) String search,
        @RequestParam(required = false) String genre,
        @RequestParam(required = false) String language,
        @RequestParam(defaultValue = "TITLE_ASC") String sort
    ) {
        return ApiResponse.ok("Movie catalogue", movieService.browse(search, genre, language, sort));
    }

    @GetMapping("/genres")
    public ApiResponse<List<String>> genres() {
        return ApiResponse.ok("Available movie genres", movieService.genres());
    }

    @GetMapping("/languages")
    public ApiResponse<List<String>> languages() {
        return ApiResponse.ok("Available movie languages", movieService.languages());
    }

    @GetMapping("/{movieId}")
    public ApiResponse<MovieDetails> details(@PathVariable long movieId) {
        return ApiResponse.ok("Movie details", movieService.getActiveMovie(movieId));
    }

    @GetMapping("/{movieId}/poster")
    public ResponseEntity<byte[]> poster(@PathVariable long movieId) {
        return posterResponse(movieService.getPoster(movieId, false));
    }

    static ResponseEntity<byte[]> posterResponse(MoviePoster poster) {
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(poster.contentType()))
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline")
            .header("X-Content-Type-Options", "nosniff")
            .cacheControl(CacheControl.noCache())
            .body(poster.data());
    }
}
