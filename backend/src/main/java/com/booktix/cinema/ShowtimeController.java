package com.booktix.cinema;

import com.booktix.identity.ApiResponse;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

@RestController
public class ShowtimeController {
    private final JdbcTemplate db;

    ShowtimeController(JdbcTemplate db) {
        this.db = db;
    }

    @GetMapping("/api/v1/showtimes/{id}/seats")
    public ApiResponse<?> seats(@PathVariable long id) {
        return ApiResponse.ok(
                "Screening inventory",
                db.queryForList(
                        """
                        SELECT seat.label, seat.seat_type, i.state
                        FROM screening_seat i JOIN seat ON seat.seat_id=i.seat_id
                        JOIN screening s ON s.screening_id=i.screening_id
                        JOIN screen r ON r.screen_id=s.screen_id
                        JOIN cinema_branch b ON b.branch_id=r.branch_id
                        JOIN city c ON c.city_id=b.city_id JOIN movie m ON m.movie_id=s.movie_id
                        WHERE s.screening_id=? AND s.status IN ('SCHEDULED','ACTIVE') AND s.starts_at>now()
                          AND r.status='ACTIVE' AND b.status='ACTIVE' AND c.status='ACTIVE' AND m.status='ACTIVE'
                        ORDER BY seat.label
                        """,
                        id));
    }

    @GetMapping("/api/v1/showtimes")
    public ApiResponse<?> find(
            @RequestParam LocalDate date,
            @RequestParam(required = false) Long movie,
            @RequestParam(required = false) Long branch) {
        var zone = ZoneId.of("Asia/Karachi");
        var locations =
                db.queryForList(
                        """
                        SELECT c.name AS city,b.branch_id,b.name,b.address
                        FROM cinema_branch b JOIN city c USING(city_id)
                        WHERE c.status='ACTIVE' AND b.status='ACTIVE' ORDER BY c.name,b.name
                        """);
        var shows =
                db.queryForList(
                        """
                        SELECT s.screening_id,b.branch_id,b.name AS branch,c.name AS city,r.name AS screen,
                               m.movie_id,m.title,coalesce(bm.description,m.description) AS description,
                               to_char(s.starts_at AT TIME ZONE 'Asia/Karachi','HH24:MI') AS time,s.price,
                               (SELECT count(*) FROM screening_seat i WHERE i.screening_id=s.screening_id
                                AND i.state='AVAILABLE') AS available
                        FROM screening s JOIN screen r USING(screen_id)
                        JOIN cinema_branch b USING(branch_id) JOIN city c USING(city_id)
                        JOIN movie m USING(movie_id) LEFT JOIN branch_movie bm USING(branch_id,movie_id)
                        WHERE c.status='ACTIVE' AND b.status='ACTIVE' AND r.status='ACTIVE' AND m.status='ACTIVE'
                          AND s.status IN ('SCHEDULED','ACTIVE') AND s.starts_at>now()
                          AND s.starts_at>=? AND s.starts_at<? AND (?::bigint IS NULL OR b.branch_id=?)
                          AND (?::bigint IS NULL OR m.movie_id=?) ORDER BY s.starts_at,s.screening_id
                        """,
                        date.atStartOfDay(zone).toOffsetDateTime(),
                        date.plusDays(1).atStartOfDay(zone).toOffsetDateTime(),
                        branch,
                        branch,
                        movie,
                        movie);
        return ApiResponse.ok("Cinema schedule", Map.of("locations", locations, "shows", shows));
    }
}
