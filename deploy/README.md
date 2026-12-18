# BookTix single-host release

The frontend uses hash navigation and the same origin as the Spring API.
Checkout and refunds are simulated. This configuration is intended for a hosted demo.

1. Use PostgreSQL 17. Back up existing data and test restoration before upgrading.
   The migration role needs permission to install btree_gist. V9 skips any matching
   title including deactivated rows. It creates no locations or showtimes.
2. Build on a clean worker with Java 21 and Node 24. Run backend verification against
   an isolated booktix_b06_test database as in the CI workflow. Never use the
   production database for tests.

   ```sh
   (cd backend && bash mvnw -B clean verify)
   (cd frontend && npm ci && npm run lint && npm run build && npm test)
   ```

3. Copy the executable JAR from backend/target to /opt/booktix/app.jar. Run
   `java -jar /opt/booktix/app.jar` as an unprivileged service with the following
   environment supplied by the host secret manager. Spring does not read the root
   .env automatically.

   - Set POSTGRES_HOST, POSTGRES_PORT, POSTGRES_DB, POSTGRES_USER and POSTGRES_PASSWORD.
   - Set PORT=8080, SERVER_ADDRESS=127.0.0.1, SESSION_COOKIE_SECURE=true and
     BOOKTIX_DEMO_ADMIN_SETUP=false.
   - Set BOOKTIX_TOTP_ENCRYPTION_KEY and BOOKTIX_BACKUP_ENCRYPTION_KEY to separate
     base64 encodings of 32 random bytes each. Supply independent, stable random
     BOOKTIX_TICKET_KEY and BOOKTIX_RECOVERY_CODE_PEPPER values of at least 32 bytes.
     Keep these keys across releases. Changing ticket keys invalidates existing passes.
   - Set BOOKTIX_BACKUP_DIR to a private writable persistent directory outside the
     web root. Install PostgreSQL 17 command line utilities for backup and restore.

4. Serve only the contents of frontend/dist from /srv/booktix. Configure the Caddy
   service with BOOKTIX_DOMAIN set to the public hostname, DNS pointing to this
   server and ports 80 and 443 available. Validate deploy/Caddyfile with
   `caddy validate --config deploy/Caddyfile --adapter caddyfile` and load it.
   Keep PostgreSQL and the backend port private.
5. Check /api/v1/service-status and /api/v1/movies over HTTPS. Verify the poster
   display, branch permissions, movie languages and runtimes before scheduling.
   Hexed and Jumanji use provisional durations. Use the admin editor to confirm
   metadata. An uploaded poster takes priority over the bundled title artwork.
6. Create a staging screening, test a seat hold, simulated checkout, QR ticket,
   cancellation and branch support ticket. Verify maintenance mode and backups.
   If a release fails, stop traffic and redeploy the previous compatible JAR and
   frontend together. Preserve booking data and migration history.
