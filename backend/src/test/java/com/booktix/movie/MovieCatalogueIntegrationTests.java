package com.booktix.movie;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.booktix.movie.MovieDtos.MovieDetails;
import com.booktix.movie.MovieDtos.MovieWriteRequest;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MovieCatalogueIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private MovieService movieService;

    @Test
    void flywayV3AddsMovieMetadataAndPosterPersistence() {
        assertEquals("text", jdbcTemplate.queryForObject("""
            SELECT data_type
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = 'movie'
              AND column_name = 'description'
            """, String.class));
        assertEquals("bytea", jdbcTemplate.queryForObject("""
            SELECT data_type
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = 'movie'
              AND column_name = 'poster_data'
            """, String.class));
        assertEquals(1, jdbcTemplate.queryForObject("""
            SELECT COUNT(*)
            FROM flyway_schema_history
            WHERE version = '3'
              AND success = true
            """, Integer.class));
    }

    @Test
    void superAdminCanCreateReadUpdateDeactivateAndReactivateMovie() throws Exception {
        String title = uniqueTitle();
        String request = movieJson(title, "Action", "English", 118, null);
        MvcResult created = mockMvc.perform(post("/api/v1/admin/movies")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.title").value(title))
            .andExpect(jsonPath("$.data.posterAvailable").value(false))
            .andReturn();
        long movieId = movieIdFrom(created);

        mockMvc.perform(get("/api/v1/movies/" + movieId))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.description").value("A movie description"))
            .andExpect(jsonPath("$.data.durationMin").value(118));

        mockMvc.perform(put("/api/v1/admin/movies/" + movieId)
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(movieJson(title, "Drama", "Hindi Dubbed", 125, "https://trailers.example/movie")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.genre").value("Drama"))
            .andExpect(jsonPath("$.data.language").value("Hindi Dubbed"))
            .andExpect(jsonPath("$.data.trailerUrl").value("https://trailers.example/movie"));

        mockMvc.perform(delete("/api/v1/admin/movies/" + movieId)
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("INACTIVE"));
        mockMvc.perform(get("/api/v1/movies/" + movieId))
            .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/admin/movies/" + movieId)
                .with(user("super-admin").roles("SUPER_ADMIN")))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("INACTIVE"));

        mockMvc.perform(patch("/api/v1/admin/movies/" + movieId + "/status")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"status":"ACTIVE"}
                    """))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("ACTIVE"));
    }

    @Test
    void validatesRequiredMovieFieldsTrailerAndDuplicateActiveRecords() throws Exception {
        mockMvc.perform(post("/api/v1/admin/movies")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {"title":" ","description":"","durationMin":0,"language":"","genre":"","trailerUrl":null}
                    """))
            .andExpect(status().isBadRequest());

        String title = uniqueTitle();
        mockMvc.perform(post("/api/v1/admin/movies")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(movieJson(title, "Drama", "English", 100, "http://insecure.example/trailer")))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/admin/movies")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(movieJson(title, "Drama", "English", 100, null)))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/admin/movies")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(movieJson(title.toUpperCase(java.util.Locale.ROOT), "Drama", "ENGLISH", 100, null)))
            .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/admin/movies")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(movieJson(title, "Drama", "Urdu Dubbed", 100, null)))
            .andExpect(status().isCreated());
    }

    @Test
    void publicCatalogueSearchFiltersSortsAndClearsByReturningActiveMovies() throws Exception {
        String firstTitle = uniqueTitle() + " Alpha";
        String secondTitle = uniqueTitle() + " Beta";
        createMovie(firstTitle, "Comedy", "Hindi Dubbed", 140);
        createMovie(secondTitle, "Comedy", "Hindi Dubbed", 90);
        createMovie(uniqueTitle() + " Other", "Thriller", "Urdu Dubbed", 110);

        mockMvc.perform(get("/api/v1/movies")
                .param("search", "Alpha")
                .param("genre", "Comedy")
                .param("language", "Hindi Dubbed")
                .param("sort", "DURATION_ASC"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].title").value(firstTitle));

        mockMvc.perform(get("/api/v1/movies")
                .param("genre", "Comedy")
                .param("sort", "DURATION_ASC"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(2))
            .andExpect(jsonPath("$.data[0].title").value(secondTitle));

        mockMvc.perform(get("/api/v1/movies").param("sort", "DROP_TABLE"))
            .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/movies/genres"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isArray());
        mockMvc.perform(get("/api/v1/movies/languages"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    void onlySuperAdminsCanManageMoviesWhileCustomersCanBrowse() throws Exception {
        createMovie(uniqueTitle(), "Comedy", "English", 95);
        mockMvc.perform(get("/api/v1/movies"))
            .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/admin/movies")
                .with(user("customer").roles("CUSTOMER")))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/movies")
                .with(user("branch-admin").roles("BRANCH_ADMIN")))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/movies")
                .with(user("customer").roles("CUSTOMER"))
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(movieJson(uniqueTitle(), "Drama", "English", 95, null)))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/movies")
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(movieJson(uniqueTitle(), "Drama", "English", 95, null)))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void posterUploadValidatesImagePersistsBytesAndServesSafeContentType() throws Exception {
        MovieDetails movie = createMovie(uniqueTitle(), "Adventure", "English", 115);
        byte[] png = pngImage();
        MockMultipartFile upload = new MockMultipartFile(
            "file", "poster.jpg", "image/jpeg", png);

        mockMvc.perform(multipart("/api/v1/admin/movies/" + movie.movieId() + "/poster")
                .file(upload)
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.posterAvailable").value(true));

        mockMvc.perform(get("/api/v1/movies/" + movie.movieId() + "/poster"))
            .andExpect(status().isOk())
            .andExpect(content().contentType(MediaType.IMAGE_PNG))
            .andExpect(content().bytes(png));
        mockMvc.perform(delete("/api/v1/admin/movies/" + movie.movieId() + "/poster")
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.posterAvailable").value(false));

        MockMultipartFile invalid = new MockMultipartFile(
            "file", "vector.svg", "image/png", "<svg/>".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/admin/movies/" + movie.movieId() + "/poster")
                .file(invalid)
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf()))
            .andExpect(status().isBadRequest());
    }

    @Test
    void scheduledMovieCannotBeDeactivatedButRemainsPersisted() throws Exception {
        MovieDetails movie = createMovie(uniqueTitle(), "Drama", "English", 120);
        long cityId = jdbcTemplate.queryForObject(
            "INSERT INTO city(name) VALUES (?) RETURNING city_id",
            Long.class,
            "Catalogue city " + UUID.randomUUID());
        long branchId = jdbcTemplate.queryForObject("""
            INSERT INTO cinema_branch(city_id, name, address)
            VALUES (?, ?, 'Test address')
            RETURNING branch_id
            """, Long.class, cityId, "Catalogue branch " + UUID.randomUUID());
        long screenId = jdbcTemplate.queryForObject("""
            INSERT INTO screen(branch_id, name)
            VALUES (?, 'Catalogue test screen')
            RETURNING screen_id
            """, Long.class, branchId);
        OffsetDateTime start = OffsetDateTime.now(ZoneOffset.UTC).plusDays(2).withNano(0);
        jdbcTemplate.update("""
            INSERT INTO screening(movie_id, screen_id, starts_at, ends_at, price)
            VALUES (?, ?, ?, ?, 500.00)
            """, movie.movieId(), screenId, start, start.plusHours(2));

        mockMvc.perform(delete("/api/v1/admin/movies/" + movie.movieId())
                .with(user("super-admin").roles("SUPER_ADMIN"))
                .with(csrf()))
            .andExpect(status().isConflict());
        assertEquals("ACTIVE", jdbcTemplate.queryForObject(
            "SELECT status FROM movie WHERE movie_id = ?", String.class, movie.movieId()));
    }

    private MovieDetails createMovie(String title, String genre, String language, int durationMin) {
        return movieService.create(new MovieWriteRequest(
            title,
            "Description for " + title,
            durationMin,
            language,
            genre,
            null));
    }

    private static String uniqueTitle() {
        return "Catalogue " + UUID.randomUUID();
    }

    private static String movieJson(
        String title,
        String genre,
        String language,
        int durationMin,
        String trailerUrl
    ) {
        String trailer = trailerUrl == null ? "null" : "\"" + trailerUrl + "\"";
        return """
            {"title":"%s","description":"A movie description","durationMin":%d,"language":"%s","genre":"%s","trailerUrl":%s}
            """.formatted(title, durationMin, language, genre, trailer);
    }

    private static long movieIdFrom(MvcResult result) throws Exception {
        String response = result.getResponse().getContentAsString();
        return Long.parseLong(response.replaceAll(".*\"movieId\":(\\d+).*", "$1"));
    }

    private static byte[] pngImage() throws Exception {
        BufferedImage image = new BufferedImage(4, 3, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }
}
