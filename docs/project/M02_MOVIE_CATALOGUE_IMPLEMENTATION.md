# M02 Movie Catalogue Foundation

## Overview

M02 adds the global movie catalogue to BookTix using the existing PostgreSQL `movie` table and the M01 Spring Security session and role model. Customers and guests can browse active movie records. Super Admins can create, edit, deactivate, reactivate, and manage posters. Public reads and all catalogue writes are Spring Boot REST APIs used by the React/Vite application; the UI does not hold a local or demo movie catalogue.

The approved SRS v1.3 and SDD v1.0 remain unchanged. Cinema operations, screening schedules, seats, bookings, payments, ticketing, reviews, and moderation are not implemented in M02.

## API endpoints

Successful JSON operations use the existing `{ "success": true, "message": "...", "data": ... }` response envelope. Errors use the existing safe JSON error envelope.

| Method and path | Access | Purpose |
|---|---|---|
| `GET /api/v1/movies` | Public | List active movies; supports `search`, `genre`, `language`, and `sort` query parameters |
| `GET /api/v1/movies/genres` | Public | List distinct genres currently used by active movies |
| `GET /api/v1/movies/languages` | Public | List distinct languages currently used by active movies |
| `GET /api/v1/movies/{movieId}` | Public | Retrieve active movie details |
| `GET /api/v1/movies/{movieId}/poster` | Public | Retrieve an active movie's validated PNG/JPEG poster |
| `GET /api/v1/admin/movies` | Super Admin | List active and inactive catalogue entries; supports the same filters and sort values |
| `GET /api/v1/admin/movies/{movieId}` | Super Admin | Retrieve managed movie details, including inactive entries |
| `POST /api/v1/admin/movies` | Super Admin + CSRF | Create a movie; multipart poster upload is a separate request |
| `PUT /api/v1/admin/movies/{movieId}` | Super Admin + CSRF | Update movie metadata |
| `PATCH /api/v1/admin/movies/{movieId}/status` | Super Admin + CSRF | Activate or deactivate a movie |
| `DELETE /api/v1/admin/movies/{movieId}` | Super Admin + CSRF | Soft-deactivate a movie without deleting linked data |
| `POST /api/v1/admin/movies/{movieId}/poster` | Super Admin + CSRF | Upload or replace a poster using multipart field `file` |
| `GET /api/v1/admin/movies/{movieId}/poster` | Super Admin | Retrieve a managed poster, including for an inactive movie |
| `DELETE /api/v1/admin/movies/{movieId}/poster` | Super Admin + CSRF | Remove poster data and metadata |

Supported `sort` values are `TITLE_ASC` (default), `TITLE_DESC`, `DURATION_ASC`, and `DURATION_DESC`. Search is a case-insensitive title substring search; genre and language filters match case-insensitively. Clearing filters requests the unfiltered applicable list.

The app's `/` page is the customer catalogue, with movie details, search, filters, sorting, optional trailer links, and the M01 account interface. The management form and controls are shown to a Super Admin, while Spring Security independently enforces Super Admin access on every mutation and admin read.

## Movie rules and image handling

- New records require a non-blank title, description, genre, and language, plus a duration of 1–1,440 minutes. Trailer URLs are optional and must be valid HTTPS URLs without embedded user credentials.
- Active movies are checked for a case-insensitive duplicate title + language + duration tuple. Different language or duration variants remain valid; inactive entries do not prevent a new active catalogue entry.
- Deletion is a soft status change. Movie rows, screening references, review references, and associated history are retained. Deactivation is rejected with HTTP 409 while a scheduled screening is in progress or still upcoming. Reactivation uses the status endpoint.
- Genres are stored as the existing movie genre text field; the genre list is derived from active catalogue records. This avoids an unnecessary parallel genre table while allowing the Super Admin form to add new genre values.
- Poster uploads accept real PNG and JPEG image data, not SVG or client-supplied MIME declarations. The backend checks the decoded format, file size (maximum 5 MiB), image dimensions (maximum 6,000 per side and 12 megapixels), and successful image decoding before storing the bytes in PostgreSQL. Responses use the detected image type and `X-Content-Type-Options: nosniff`.

## Database migration

Flyway V3 (`V3__extend_movie_catalogue.sql`) makes additive changes to the existing `movie` table:

- Adds a required `description` with an empty default for existing rows; new API writes require a description.
- Adds optional `trailer_url`, `poster_data` (`bytea`), and `poster_content_type` fields with a consistency constraint.
- Adds active-catalogue indexes for title ordering, genre/language filtering, and duplicate checking.

V1 and V2 are unchanged. Existing movie rows and their screening/review foreign keys are preserved. Hibernate schema management remains `validate`; Flyway applies the migration automatically on application startup.

## Requirement traceability

| Approved SRS v1.3 ID | M02 coverage | Status |
|---|---|---|
| FR-02.02 | Case-insensitive title search, genre and language filters, validated sorting, and clear-filter behaviour | Implemented |
| FR-02.03 | Movie title, description, duration, genre, language, Hindi Dubbed/Urdu Dubbed choices, and optional HTTPS trailer | Implemented |
| Movie catalogue table in the SRS data model | Reuses the existing movie ID/title/duration/language/genre fields and adds description, optional trailer, and poster metadata/data | Implemented additively |
| FR-02.01 | City/branch discovery and movies scheduled at each branch require the cinema and screening modules | Deferred |
| FR-02.04–FR-02.06 | Branch/date/screen/price selection, seat availability, and no-screening results require scheduling and seat inventory | Deferred |
| FR-02.07 | Customer reviews, reports, moderation permissions, and moderation audit trail are outside the catalogue foundation | Deferred |
| FR-07.02 | M02 provides Super Admin global catalogue management. Branch Admin movie/screen/price management scoped to assigned branches requires branch-specific catalogue and cinema operations | Deferred |

## Setup and verification

Use the existing PostgreSQL environment variables described in the project setup. Flyway applies V3 during normal application startup. The existing Vite `/api` proxy forwards to the configured backend; set `BOOKTIX_API_URL` if the backend is not on its default local port.

Run backend verification from `backend`:

```powershell
.\mvnw.cmd -B clean verify
```

Tests use the configured isolated `booktix_b06_test` database and do not reset the developer database.

Run frontend checks from `frontend`:

```powershell
npm run lint
npm run build
```

## Known limitations

- Catalogue results are not paginated; a future catalogue scale requirement should introduce bounded paging.
- Posters are stored in the movie row as PostgreSQL `bytea`, limited to 5 MiB each; there is no CDN, image resizing, or separate media service.
- The movie schema is global and has no branch ownership. Branch-scoped movie visibility and maintenance remain deferred.
- Scheduled-screening and seat-selection pages are not implemented. The current deactivation guard preserves scheduled entries but does not implement any scheduling workflows.
- No release date, cast, ratings, reviews, or moderation fields are added because they are not required for this M02 catalogue scope.
