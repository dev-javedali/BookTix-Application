package com.booktix.admin;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.CipherOutputStream;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;

@Component
@Profile("!test")
public class BackupMigrationConfiguration implements Callback {
    private static final int NONCE_BYTES = 12;
    private final String storageDirectory;
    private final String pgDump;
    private final String pgRestore;
    private final String jdbcUrl;
    private final String user;
    private final String password;
    private final String encryptionKey;

    public BackupMigrationConfiguration(
            @Value("${booktix.backup.storage-dir:./var/backups}") String storageDirectory,
            @Value("${booktix.backup.pg-dump:pg_dump}") String pgDump,
            @Value("${booktix.backup.pg-restore:pg_restore}") String pgRestore,
            @Value("${spring.datasource.url}") String jdbcUrl,
            @Value("${spring.datasource.username}") String user,
            @Value("${spring.datasource.password}") String password,
            @Value("${booktix.backup.encryption-key:}") String encryptionKey) {
        this.storageDirectory = storageDirectory;
        this.pgDump = pgDump;
        this.pgRestore = pgRestore;
        this.jdbcUrl = jdbcUrl;
        this.user = user;
        this.password = password;
        this.encryptionKey = encryptionKey;
    }

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_MIGRATE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return false;
    }

    @Override
    public void handle(Event event, Context context) {
        Connection connection = context.getConnection();
        try {
            boolean backupTableExists;
            try (var statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT to_regclass('public.backup') IS NOT NULL")) {
                rs.next();
                backupTableExists = rs.getBoolean(1);
            }
            if (!backupTableExists) return;

            long backupId;
            try (PreparedStatement insert = connection.prepareStatement("""
                    INSERT INTO backup(job_type,result,created_at)
                    VALUES ('PRE_MIGRATION','PENDING',now()) RETURNING backup_id
                    """);
                 ResultSet rs = insert.executeQuery()) {
                rs.next();
                backupId = rs.getLong(1);
            }

            Path temporary = null;
            try {
                byte[] key = Base64.getDecoder().decode(encryptionKey);
                if (key.length != 32) throw new IllegalStateException("Backup encryption key must be a base64 32-byte key.");
                var uri = java.net.URI.create(jdbcUrl.substring("jdbc:".length()));
                String host = uri.getHost();
                String port = uri.getPort() < 0 ? "5432" : Integer.toString(uri.getPort());
                String database = uri.getPath().replaceFirst("^/", "");
                if (host == null || database.isBlank()) throw new IllegalStateException("Invalid PostgreSQL URL.");

                Path directory = Path.of(storageDirectory).toAbsolutePath().normalize();
                Files.createDirectories(directory);
                String filename = "booktix-pre-migration-" + backupId + ".btx";
                temporary = directory.resolve(filename + ".part");
                Path destination = directory.resolve(filename);
                byte[] nonce = new byte[NONCE_BYTES];
                new SecureRandom().nextBytes(nonce);
                MessageDigest digest = MessageDigest.getInstance("SHA-256");

                ProcessBuilder dumpBuilder = new ProcessBuilder(pgDump, "--format=custom", "--no-owner",
                    "--no-acl", "--host", host, "--port", port, "--username", user, "--dbname", database);
                dumpBuilder.environment().put("PGPASSWORD", password);
                dumpBuilder.redirectError(ProcessBuilder.Redirect.DISCARD);
                Process dump = dumpBuilder.start();
                try (OutputStream file = Files.newOutputStream(temporary);
                     var hashed = new java.security.DigestOutputStream(file, digest)) {
                    hashed.write(nonce);
                    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                    cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                        new GCMParameterSpec(128, nonce));
                    try (var encrypted = new CipherOutputStream(hashed, cipher)) {
                        dump.getInputStream().transferTo(encrypted);
                    }
                }
                if (dump.waitFor() != 0) throw new IllegalStateException("pg_dump failed.");
                restrictFile(temporary);
                verifyArchive(temporary, key);
                Files.move(temporary, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                try (PreparedStatement update = connection.prepareStatement("""
                    UPDATE backup SET storage_ref=?,result='SUCCESS',verified_at=now(),
                        sha256=?,size_bytes=?,retention_until=now()+interval '30 days'
                    WHERE backup_id=?
                    """)) {
                    update.setString(1, destination.toString());
                    update.setString(2, HexFormat.of().formatHex(digest.digest()));
                    update.setLong(3, Files.size(destination));
                    update.setLong(4, backupId);
                    update.executeUpdate();
                }
            } catch (Exception failure) {
                if (temporary != null) Files.deleteIfExists(temporary);
                try (PreparedStatement update = connection.prepareStatement("""
                    UPDATE backup SET result='FAILED',
                        failure_reason='Pre-migration backup failed; migration was blocked.'
                    WHERE backup_id=?
                    """)) {
                    update.setLong(1, backupId);
                    update.executeUpdate();
                }
                throw new IllegalStateException("Pre-migration backup failed.", failure);
            }
        } catch (Exception failure) {
            throw new IllegalStateException("Verified pre-migration backup failed; database migration was stopped.", failure);
        }
    }

    private void verifyArchive(Path file, byte[] key) throws Exception {
        // With no archive filename, pg_restore reads the archive from standard input.
        // A literal "-" is not the documented stdin form for the input archive.
        ProcessBuilder builder = new ProcessBuilder(pgRestore, "--list");
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process verifier = builder.start();
        try (var input = Files.newInputStream(file)) {
            byte[] nonce = input.readNBytes(NONCE_BYTES);
            if (nonce.length != NONCE_BYTES) throw new IllegalStateException("Backup header is incomplete.");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            try (var decrypted = new javax.crypto.CipherInputStream(input, cipher);
                 var target = verifier.getOutputStream()) {
                decrypted.transferTo(target);
            }
        }
        int exitCode = verifier.waitFor();
        if (exitCode != 0) throw new IllegalStateException("Backup archive verification failed (pg_restore exit code " + exitCode + ").");
    }

    private void restrictFile(Path file) throws Exception {
        try {
            Files.setPosixFilePermissions(file, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {}
    }

    @Override
    public String getCallbackName() {
        return "BookTix verified pre-migration backup";
    }
}
