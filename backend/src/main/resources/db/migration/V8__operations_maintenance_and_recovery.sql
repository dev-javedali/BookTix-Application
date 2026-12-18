CREATE TABLE maintenance_state (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    enabled boolean NOT NULL DEFAULT false,
    message varchar(500) NOT NULL DEFAULT 'BookTix is temporarily under maintenance.',
    updated_by bigint REFERENCES account(account_id),
    updated_at timestamptz NOT NULL DEFAULT now()
);

INSERT INTO maintenance_state(singleton, enabled)
VALUES (true, false);

ALTER TABLE backup
    ADD COLUMN sha256 char(64),
    ADD COLUMN size_bytes bigint,
    ADD COLUMN failure_reason text,
    ADD COLUMN retention_until timestamptz;

ALTER TABLE backup
    ADD CONSTRAINT backup_size_nonnegative CHECK (size_bytes IS NULL OR size_bytes >= 0),
    ADD CONSTRAINT backup_result_valid CHECK (result IN ('PENDING', 'SUCCESS', 'FAILED'));

CREATE INDEX idx_backup_created_result
    ON backup(created_at DESC, result);

ALTER TABLE restore_test
    ADD COLUMN duration_ms bigint,
    ADD COLUMN verified_at timestamptz,
    ADD CONSTRAINT restore_test_duration_nonnegative
        CHECK (duration_ms IS NULL OR duration_ms >= 0);

CREATE INDEX idx_restore_test_backup_time
    ON restore_test(backup_id, tested_at DESC);
