ALTER TABLE public.movie
    ADD COLUMN description text NOT NULL DEFAULT '',
    ADD COLUMN trailer_url text,
    ADD COLUMN poster_data bytea,
    ADD COLUMN poster_content_type character varying(32),
    ADD CONSTRAINT movie_poster_content_type_check CHECK (
        (poster_data IS NULL AND poster_content_type IS NULL)
        OR (
            poster_data IS NOT NULL
            AND poster_content_type IN ('image/png', 'image/jpeg')
        )
    );

CREATE INDEX idx_movie_active_title
    ON public.movie (lower(title), movie_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_movie_active_genre_language
    ON public.movie (lower(genre), lower(language), movie_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_movie_active_duplicate_check
    ON public.movie (lower(title), lower(language), duration_min)
    WHERE status = 'ACTIVE';
