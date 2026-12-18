package com.booktix.movie;

import com.booktix.movie.MovieDtos.MovieDetails;
import com.booktix.movie.MovieDtos.MoviePoster;
import com.booktix.movie.MovieDtos.MovieSort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class MovieRepository {

    private static final RowMapper<MovieDetails> MOVIE_ROW_MAPPER = MovieRepository::mapMovie;

    private final JdbcTemplate jdbcTemplate;

    public MovieRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<MovieDetails> findMovies(
        String search,
        String genre,
        String language,
        MovieSort sort,
        boolean includeInactive
    ) {
        StringBuilder sql = new StringBuilder("""
            SELECT movie_id, title, description, duration_min, language, genre,
                   trailer_url, status, poster_data IS NOT NULL AS poster_available, release_date, age_rating,
              (SELECT count(*) FROM booking b JOIN screening s USING(screening_id)
                WHERE s.movie_id=movie.movie_id AND b.status IN ('CONFIRMED','COMPLETED')) AS bookings,
              (SELECT count(*) FROM booking b JOIN screening s USING(screening_id)
                WHERE s.movie_id=movie.movie_id AND b.status IN ('CONFIRMED','COMPLETED')
                  AND b.created_at>=now()-interval '7 days') AS recent_bookings
            FROM movie
            WHERE 1 = 1
            """);
        List<Object> parameters = new ArrayList<>();

        if (!includeInactive) {
            sql.append(" AND status = 'ACTIVE'");
        }
        if (search != null && !search.isBlank()) {
            sql.append(" AND title ILIKE ? ESCAPE '!'");
            parameters.add("%" + escapeLike(search.trim()) + "%");
        }
        if (genre != null && !genre.isBlank()) {
            sql.append(" AND lower(genre) = lower(?)");
            parameters.add(genre.trim());
        }
        if (language != null && !language.isBlank()) {
            sql.append(" AND lower(language) = lower(?)");
            parameters.add(language.trim());
        }
        sql.append(" ORDER BY ").append(sort.orderBy());

        return jdbcTemplate.query(sql.toString(), MOVIE_ROW_MAPPER, parameters.toArray());
    }

    public Optional<MovieDetails> findMovie(long movieId, boolean includeInactive) {
        List<MovieDetails> movies = jdbcTemplate.query("""
            SELECT movie_id, title, description, duration_min, language, genre,
                   trailer_url, status, poster_data IS NOT NULL AS poster_available, release_date, age_rating,
              (SELECT count(*) FROM booking b JOIN screening s USING(screening_id)
                WHERE s.movie_id=movie.movie_id AND b.status IN ('CONFIRMED','COMPLETED')) AS bookings,
              (SELECT count(*) FROM booking b JOIN screening s USING(screening_id)
                WHERE s.movie_id=movie.movie_id AND b.status IN ('CONFIRMED','COMPLETED')
                  AND b.created_at>=now()-interval '7 days') AS recent_bookings
            FROM movie
            WHERE movie_id = ?
              AND (? OR status = 'ACTIVE')
            """, MOVIE_ROW_MAPPER, movieId, includeInactive);
        return movies.stream().findFirst();
    }

    public List<String> findActiveGenres() {
        return jdbcTemplate.queryForList("""
            SELECT min(genre) AS genre
            FROM movie
            WHERE status = 'ACTIVE'
              AND genre IS NOT NULL
              AND btrim(genre) <> ''
            GROUP BY lower(genre)
            ORDER BY lower(min(genre)), min(genre)
            """, String.class);
    }

    public List<String> findActiveLanguages() {
        return jdbcTemplate.queryForList("""
            SELECT min(language) AS language
            FROM movie
            WHERE status = 'ACTIVE'
              AND language IS NOT NULL
              AND btrim(language) <> ''
            GROUP BY lower(language)
            ORDER BY lower(min(language)), min(language)
            """, String.class);
    }

    public long create(MovieDetails request) {
        Long movieId = jdbcTemplate.queryForObject("""
            INSERT INTO movie (title, description, duration_min, language, genre, trailer_url)
            VALUES (?, ?, ?, ?, ?, ?)
            RETURNING movie_id
            """, Long.class,
            request.title(),
            request.description(),
            request.durationMin(),
            request.language(),
            request.genre(),
            request.trailerUrl());
        if (movieId == null) {
            throw new IllegalStateException("Movie insert returned no identifier");
        }
        return movieId;
    }

    public boolean existsActiveDuplicate(String title, String language, int durationMin, long excludedMovieId) {
        Boolean exists = jdbcTemplate.queryForObject("""
            SELECT EXISTS (
                SELECT 1
                FROM movie
                WHERE status = 'ACTIVE'
                  AND lower(title) = lower(?)
                  AND lower(language) = lower(?)
                  AND duration_min = ?
                  AND movie_id <> ?
            )
            """, Boolean.class, title, language, durationMin, excludedMovieId);
        return Boolean.TRUE.equals(exists);
    }

    public boolean update(long movieId, MovieDetails request) {
        return jdbcTemplate.update("""
            UPDATE movie
            SET title = ?,
                description = ?,
                duration_min = ?,
                language = ?,
                genre = ?,
                trailer_url = ?
            WHERE movie_id = ?
            """, request.title(), request.description(), request.durationMin(),
            request.language(), request.genre(), request.trailerUrl(), movieId) == 1;
    }

    public void lockMovie(long id) {
        jdbcTemplate.queryForList("SELECT movie_id FROM movie WHERE movie_id=? FOR UPDATE", id);
    }

    public boolean hasScheduledScreenings(long movieId) {
        Boolean exists = jdbcTemplate.queryForObject("""
            SELECT EXISTS (
                SELECT 1
                FROM screening
                WHERE movie_id = ?
                  AND status IN ('SCHEDULED','ACTIVE')
                  AND ends_at > CURRENT_TIMESTAMP
            )
            """, Boolean.class, movieId);
        return Boolean.TRUE.equals(exists);
    }

    public void updateStatus(long movieId, String status) {
        jdbcTemplate.update("UPDATE movie SET status = ? WHERE movie_id = ?", status, movieId);
    }

    public void updatePoster(long movieId, MoviePoster poster) {
        jdbcTemplate.update("""
            UPDATE movie
            SET poster_data = ?, poster_content_type = ?
            WHERE movie_id = ?
            """, poster.data(), poster.contentType(), movieId);
    }

    public void removePoster(long movieId) {
        jdbcTemplate.update("""
            UPDATE movie
            SET poster_data = NULL, poster_content_type = NULL
            WHERE movie_id = ?
            """, movieId);
    }

    public Optional<MoviePoster> findPoster(long movieId, boolean includeInactive) {
        List<MoviePoster> posters = jdbcTemplate.query("""
            SELECT poster_data, poster_content_type
            FROM movie
            WHERE movie_id = ?
              AND (? OR status = 'ACTIVE')
              AND poster_data IS NOT NULL
            """, (rs, rowNum) -> new MoviePoster(
            rs.getBytes("poster_data"),
            rs.getString("poster_content_type")
        ), movieId, includeInactive);
        return posters.stream().findFirst();
    }

    private static MovieDetails mapMovie(ResultSet rs, int rowNumber) throws SQLException {
        return new MovieDetails(
            rs.getLong("movie_id"),
            rs.getString("title"),
            rs.getString("description"),
            rs.getInt("duration_min"),
            rs.getString("language"),
            rs.getString("genre"),
            rs.getString("trailer_url"),
            rs.getString("status"),
            rs.getBoolean("poster_available"), rs.getObject("release_date",java.time.LocalDate.class),
            rs.getString("age_rating"),rs.getLong("bookings"),rs.getLong("recent_bookings")
        );
    }

    private static String escapeLike(String value) {
        return value.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
