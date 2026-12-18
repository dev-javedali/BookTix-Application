package com.booktix.admin;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class BackupMigrationTests {
    @Autowired JdbcTemplate db;
    @Autowired Environment env;
    @TempDir Path directory;

    // GitHub's database service includes the matching major version of the client tools.
    private String tool(String name) throws Exception {
        if (!"true".equals(System.getenv("GITHUB_ACTIONS"))) return name;
        Path command = directory.resolve(name);
        Files.writeString(command, """
            #!/bin/sh
            set -eu
            service=$(docker ps --filter ancestor=postgres:17-alpine --format '{{.ID}}')
            test -n "$service"
            exec docker exec -i -e PGPASSWORD "$service" %s "$@"
            """.formatted(name));
        assertTrue(command.toFile().setExecutable(true,true));
        return command.toString();
    }

    private BackupMigrationConfiguration callback(String dump,String restore) {
        String url=env.getRequiredProperty("spring.datasource.url");
        assertTrue(url.endsWith("/booktix_b06_test"));
        byte[] key=new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        return new BackupMigrationConfiguration(directory.toString(),dump,restore,url,
            env.getRequiredProperty("spring.datasource.username"),env.getRequiredProperty("spring.datasource.password"),
            Base64.getEncoder().encodeToString(key));
    }

    private Context context() {
        Context context=mock(Context.class);
        when(context.getConnection()).thenReturn(DataSourceUtils.getConnection(db.getDataSource()));
        return context;
    }

    @Test
    void encryptedArchivePassesRealRestoreListAndMatchesChecksum() throws Exception {
        var cb=callback(tool("pg_dump"),tool("pg_restore"));
        cb.handle(Event.BEFORE_MIGRATE,context());
        var row=db.queryForMap("""
            SELECT * FROM backup WHERE job_type='PRE_MIGRATION' AND storage_ref LIKE ?
            ORDER BY backup_id DESC LIMIT 1
            """,directory.toString()+"%");
        assertEquals("SUCCESS",row.get("result"));
        assertNotNull(row.get("verified_at"));
        byte[] file=Files.readAllBytes(Path.of(row.get("storage_ref").toString()));
        assertEquals((long)file.length,row.get("size_bytes"));
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)),row.get("sha256"));
    }

    @Test
    void dumpFailureBlocksMigration() {
        var cb=callback(directory.resolve(UUID.randomUUID().toString()).toString(),"pg_restore");
        var ctx=context();
        assertThrows(IllegalStateException.class,()->cb.handle(Event.BEFORE_MIGRATE,ctx));
        assertEquals("FAILED",db.queryForObject("SELECT result FROM backup WHERE job_type='PRE_MIGRATION' ORDER BY backup_id DESC LIMIT 1",String.class));
    }
}
