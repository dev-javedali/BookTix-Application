ALTER TABLE account ADD COLUMN email_verified_at timestamptz,
  ADD COLUMN verification_hash bytea, ADD COLUMN verification_sent timestamptz,
  ADD COLUMN reset_hash bytea, ADD COLUMN reset_sent timestamptz;
CREATE UNIQUE INDEX uq_verify_link ON account(verification_hash) WHERE verification_hash IS NOT NULL;
CREATE UNIQUE INDEX uq_reset_link ON account(reset_hash) WHERE reset_hash IS NOT NULL;
