-- Identify the single explicitly provisioned portfolio customer without trusting an email suffix.
ALTER TABLE customer ADD COLUMN demo_identity boolean NOT NULL DEFAULT false;
