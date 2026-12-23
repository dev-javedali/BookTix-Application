ALTER TABLE account ADD COLUMN failed_logins integer NOT NULL DEFAULT 0,
    ADD COLUMN failure_window timestamptz;
ALTER TABLE admin ADD COLUMN display_name varchar(150),
    ADD COLUMN demo_identity boolean NOT NULL DEFAULT false;
