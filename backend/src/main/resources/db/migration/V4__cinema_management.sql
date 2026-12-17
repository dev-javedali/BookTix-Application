ALTER TABLE cinema_branch ADD COLUMN revision bigint NOT NULL DEFAULT 0;

CREATE TABLE branch_movie (
    branch_id bigint REFERENCES cinema_branch(branch_id),
    movie_id bigint REFERENCES movie(movie_id),
    description text NOT NULL,
    PRIMARY KEY (branch_id, movie_id)
);

ALTER TABLE admin
    ADD COLUMN invite_digest bytea,
    ADD COLUMN invite_expires_at timestamptz;

CREATE UNIQUE INDEX uq_admin_invite_digest ON admin(invite_digest) WHERE invite_digest IS NOT NULL;
