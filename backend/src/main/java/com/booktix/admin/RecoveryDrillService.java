package com.booktix.admin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class RecoveryDrillService {
    private static final int NONCE_BYTES = 12;
    private final JdbcTemplate jdbc;
    private final String jdbcUrl;
    private final String user;
    private final String password;
    private final String encryptionKey;
    private final String pgRestore;
    private final String createdb;
    private final String dropdb;

    public RecoveryDrillService(
            JdbcTemplate jdbc,
            @Value("${spring.datasource.url}") String jdbcUrl,
            @Value("${spring.datasource.username}") String user,
            @Value("${spring.datasource.password}") String password,
            @Value("${booktix.backup.encryption-key:}") String encryptionKey,
            @Value("${booktix.backup.pg-restore:pg_restore}") String pgRestore,
            @Value("${booktix.backup.createdb:createdb}") String createdb,
            @Value("${booktix.backup.dropdb:dropdb}") String dropdb) {
        this.jdbc = jdbc;
        this.jdbcUrl = jdbcUrl;
        this.user = user;
        this.password = password;
        this.encryptionKey = encryptionKey;
        this.pgRestore = pgRestore;
        this.createdb = createdb;
        this.dropdb = dropdb;
    }

    @Scheduled(cron = "0 0 3 1 * *", zone = "UTC")
    public void monthlyIsolatedRestoreTest() {
        runRestoreTest();
    }

    public long runRestoreTest() {
        Map<String, Object> backup = jdbc.queryForMap("""
            SELECT backup_id,storage_ref FROM backup
            WHERE result='SUCCESS' AND storage_ref IS NOT NULL
            ORDER BY verified_at DESC NULLS LAST,created_at DESC LIMIT 1
            """);
        long backupId = ((Number) backup.get("backup_id")).longValue();
        Path archive = Path.of((String) backup.get("storage_ref")).toAbsolutePath().normalize();
        String isolatedDatabase = "booktix_restore_" + UUID.randomUUID().toString().replace("-", "");
        Instant started = Instant.now();
        String result = "FAILED";
        String notes = "Isolated restore did not complete.";
        boolean databaseCreated = false;
        try {
            if (!Files.isRegularFile(archive)) throw new IllegalStateException("Verified backup file is missing.");
            byte[] key = Base64.getDecoder().decode(encryptionKey);
            if (key.length != 32) throw new IllegalStateException("Backup encryption key is not configured.");
            DatabaseLocation location = databaseLocation();
            Process create = command(createdb, location, isolatedDatabase).start();
            create.getOutputStream().close();
            if (create.waitFor() != 0) throw new IllegalStateException("Could not create isolated restore database.");
            databaseCreated = true;

            ProcessBuilder restoreBuilder = new ProcessBuilder(pgRestore, "--exit-on-error", "--no-owner",
                "--no-acl", "--host", location.host(), "--port", location.port(),
                "--username", user, "--dbname", isolatedDatabase, "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD);
            restoreBuilder.environment().put("PGPASSWORD", password);
            Process restore = restoreBuilder.start();
            try (var input = Files.newInputStream(archive)) {
                byte[] nonce = input.readNBytes(NONCE_BYTES);
                if (nonce.length != NONCE_BYTES) throw new IllegalStateException("Backup archive header is incomplete.");
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
                try (var decrypted = new javax.crypto.CipherInputStream(input, cipher);
                     var target = restore.getOutputStream()) {
                    decrypted.transferTo(target);
                }
            }
            if (restore.waitFor() != 0) throw new IllegalStateException("Isolated restore command failed.");
            verifyRestoredDatabase(location, isolatedDatabase);
            result = "SUCCESS";
            notes = "Encrypted backup restored in an isolated database; booking, payment and ticket tables and referential constraints verified.";
        } catch (Exception failure) {
            notes = "Isolated recovery drill failed. The live database was not modified.";
        } finally {
            if (databaseCreated) {
                try {
                    Process drop = command(dropdb, databaseLocation(), isolatedDatabase).start();
                    drop.getOutputStream().close();
                    if (drop.waitFor() != 0) notes += " Temporary database cleanup requires operator attention.";
                } catch (Exception cleanupFailure) {
                    notes += " Temporary database cleanup requires operator attention.";
                }
            }
        }
        long duration = Duration.between(started, Instant.now()).toMillis();
        Long testId = jdbc.queryForObject("""
            INSERT INTO restore_test(backup_id,result,notes,duration_ms,verified_at,tested_at)
            VALUES (?,?,?,?,?,now()) RETURNING test_id
            """, Long.class, backupId, result, notes, duration,
            "SUCCESS".equals(result) ? java.sql.Timestamp.from(Instant.now()) : null);
        return testId;
    }

    private void verifyRestoredDatabase(DatabaseLocation location, String database) throws Exception {
        String url = jdbcUrl.replaceFirst("/[^/?]+(?=\\?|$)", "/" + database);
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("""
                SELECT
                  (SELECT count(*) FROM booking) AS bookings,
                  (SELECT count(*) FROM payment) AS payments,
                  (SELECT count(*) FROM ticket) AS tickets,
                  (SELECT count(*) FROM pg_constraint WHERE contype='f' AND convalidated) AS valid_foreign_keys,
                  (SELECT count(*) FROM booking b LEFT JOIN customer c ON c.account_id=b.customer_id
                    WHERE c.account_id IS NULL) AS orphan_bookings
                """)) {
            if (!rs.next() || rs.getLong("valid_foreign_keys") == 0 || rs.getLong("orphan_bookings") != 0) {
                throw new IllegalStateException("Restored database integrity checks failed.");
            }
        }
    }

    private ProcessBuilder command(String executable, DatabaseLocation location, String database) {
        ProcessBuilder builder = new ProcessBuilder(executable, "--host", location.host(),
            "--port", location.port(), "--username", user, database);
        builder.environment().put("PGPASSWORD", password);
        builder.redirectError(ProcessBuilder.Redirect.DISCARD);
        return builder;
    }

    private DatabaseLocation databaseLocation() {
        var uri = java.net.URI.create(jdbcUrl.substring("jdbc:".length()));
        return new DatabaseLocation(uri.getHost(), uri.getPort() < 0 ? "5432" : Integer.toString(uri.getPort()));
    }

    private record DatabaseLocation(String host, String port) {}
}
