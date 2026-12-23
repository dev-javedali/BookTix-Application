package com.booktix.admin;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Cipher;
import javax.crypto.CipherOutputStream;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class BackupService {
    private static final int NONCE_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final int RETENTION_DAYS = 30;

    private final JdbcTemplate jdbc;
    private final String storageDirectory;
    private final String pgDump;
    private final String pgRestore;
    private final String jdbcUrl;
    private final String databaseUser;
    private final String databasePassword;
    private final String encryptionKey;

    public BackupService(
            JdbcTemplate jdbc,
            @Value("${booktix.backup.storage-dir:./var/backups}") String storageDirectory,
            @Value("${booktix.backup.pg-dump:pg_dump}") String pgDump,
            @Value("${booktix.backup.pg-restore:pg_restore}") String pgRestore,
            @Value("${spring.datasource.url}") String jdbcUrl,
            @Value("${spring.datasource.username}") String databaseUser,
            @Value("${spring.datasource.password}") String databasePassword,
            @Value("${booktix.backup.encryption-key:}") String encryptionKey) {
        this.jdbc = jdbc;
        this.storageDirectory = storageDirectory;
        this.pgDump = pgDump;
        this.pgRestore = pgRestore;
        this.jdbcUrl = jdbcUrl;
        this.databaseUser = databaseUser;
        this.databasePassword = databasePassword;
        this.encryptionKey = encryptionKey;
    }

    @Scheduled(cron = "0 0 2 * * *", zone = "UTC")
    public void dailyBackup() {
        createBackup("DAILY");
    }

    public long createBackup(String jobType) {
        Long id = jdbc.queryForObject("""
            INSERT INTO backup(job_type,result,created_at)
            VALUES (?,'PENDING',now()) RETURNING backup_id
            """, Long.class, jobType);
        Path temporary = null;
        try {
            byte[] key = decodeKey();
            DatabaseLocation db = databaseLocation();
            Path directory = Path.of(storageDirectory).toAbsolutePath().normalize();
            Files.createDirectories(directory);
            restrictDirectory(directory);
            String filename = "booktix-" + jobType.toLowerCase() + "-" + id + ".btx";
            temporary = directory.resolve(filename + ".part");
            Path destination = directory.resolve(filename);
            byte[] nonce = new byte[NONCE_BYTES];
            new SecureRandom().nextBytes(nonce);

            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            ProcessBuilder builder = new ProcessBuilder(pgDump, "--format=custom", "--no-owner",
                "--no-acl", "--host", db.host(), "--port", db.port(), "--username",
                databaseUser, "--dbname", db.database());
            builder.environment().put("PGPASSWORD", databasePassword);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();

            try (OutputStream file = Files.newOutputStream(temporary);
                 DigestOutputStream hashed = new DigestOutputStream(file, digest);
                 OutputStream header = hashed) {
                header.write(nonce);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(GCM_TAG_BITS, nonce));
                try (CipherOutputStream encrypted = new CipherOutputStream(hashed, cipher)) {
                    process.getInputStream().transferTo(encrypted);
                }
            }
            int exit = process.waitFor();
            if (exit != 0) throw new IllegalStateException("Database backup command failed.");
            verifyArchive(temporary, key);
            restrictFile(temporary);
            Files.move(temporary, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            long size = Files.size(destination);
            String checksum = HexFormat.of().formatHex(digest.digest());
            if (hasExtendedMetadata()) {
                jdbc.update("""
                    UPDATE backup SET storage_ref=?,result='SUCCESS',verified_at=now(),
                        sha256=?,size_bytes=?,retention_until=now()+interval '30 days',failure_reason=NULL
                    WHERE backup_id=?
                    """, destination.toString(), checksum, size, id);
                expireOldBackups(directory);
            } else {
                jdbc.update("""
                    UPDATE backup SET storage_ref=?,result='SUCCESS',verified_at=now()
                    WHERE backup_id=?
                    """, destination.toString(), id);
            }
            return id;
        } catch (Exception failure) {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary); } catch (IOException ignored) {}
            }
            jdbc.update("""
                UPDATE backup SET result='FAILED',failure_reason=?,verified_at=NULL
                WHERE backup_id=?
                """, "Backup failed; previous verified backups were retained.", id);
            throw new IllegalStateException("BookTix backup failed. Check backup host configuration.", failure);
        }
    }

    public void recordExtendedMetadata(long backupId) throws Exception {
        Map<String, Object> row = jdbc.queryForMap(
            "SELECT storage_ref FROM backup WHERE backup_id=? AND result='SUCCESS'", backupId);
        Path file = Path.of((String) row.get("storage_ref")).toAbsolutePath().normalize();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var input = Files.newInputStream(file);
             var checked = new java.security.DigestInputStream(input, digest)) {
            checked.transferTo(OutputStream.nullOutputStream());
        }
        jdbc.update("""
            UPDATE backup SET sha256=?,size_bytes=?,retention_until=now()+interval '30 days'
            WHERE backup_id=?
            """, HexFormat.of().formatHex(digest.digest()), Files.size(file), backupId);
    }

    private boolean hasExtendedMetadata() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM information_schema.columns
                WHERE table_schema='public' AND table_name='backup' AND column_name='sha256')
            """, Boolean.class));
    }

    private byte[] decodeKey() {
        byte[] key = Base64.getDecoder().decode(encryptionKey);
        if (key.length != 32) {
            throw new IllegalStateException("BOOKTIX_BACKUP_ENCRYPTION_KEY must be a base64-encoded 32-byte key.");
        }
        return key;
    }

    private DatabaseLocation databaseLocation() {
        URI uri = URI.create(jdbcUrl.substring("jdbc:".length()));
        String host = uri.getHost();
        String port = uri.getPort() < 0 ? "5432" : Integer.toString(uri.getPort());
        String database = uri.getPath().replaceFirst("^/", "");
        if (host == null || database.isBlank()) throw new IllegalStateException("Invalid PostgreSQL URL.");
        return new DatabaseLocation(host, port, database);
    }

    private void verifyArchive(Path encryptedFile, byte[] key) throws Exception {
        // Omit the archive filename so pg_restore reads the decrypted archive from stdin.
        Process verifier = new ProcessBuilder(pgRestore, "--list")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var input = Files.newInputStream(encryptedFile)) {
            byte[] nonce = input.readNBytes(NONCE_BYTES);
            if (nonce.length != NONCE_BYTES) throw new IllegalStateException("Backup archive header is incomplete.");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(GCM_TAG_BITS, nonce));
            try (var decrypted = new javax.crypto.CipherInputStream(input, cipher);
                 var target = verifier.getOutputStream()) {
                decrypted.transferTo(target);
            }
        }
        int exitCode = verifier.waitFor();
        if (exitCode != 0) throw new IllegalStateException("Backup archive verification failed (pg_restore exit code " + exitCode + ").");
    }

    private void expireOldBackups(Path directory) throws IOException {
        var expired = jdbc.query("""
            SELECT backup_id,storage_ref FROM backup
            WHERE result='SUCCESS' AND retention_until < now() AND storage_ref IS NOT NULL
            """, (rs, row) -> new StoredBackup(rs.getLong("backup_id"), rs.getString("storage_ref")));
        for (StoredBackup backup : expired) {
            Path file = Path.of(backup.storageRef()).toAbsolutePath().normalize();
            if (file.startsWith(directory)) Files.deleteIfExists(file);
            jdbc.update("UPDATE backup SET storage_ref=NULL WHERE backup_id=?", backup.id());
        }
    }

    private void restrictDirectory(Path directory) throws IOException {
        try { Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------")); }
        catch (UnsupportedOperationException ignored) {}
    }

    private void restrictFile(Path file) throws IOException {
        try { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")); }
        catch (UnsupportedOperationException ignored) {}
    }

    private record DatabaseLocation(String host, String port, String database) {}
    private record StoredBackup(long id, String storageRef) {}

    private static final class DigestOutputStream extends java.security.DigestOutputStream {
        DigestOutputStream(OutputStream out, MessageDigest digest) { super(out, digest); }
    }
}
