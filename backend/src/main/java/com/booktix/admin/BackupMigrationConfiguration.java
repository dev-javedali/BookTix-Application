package com.booktix.admin;

import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration
public class BackupMigrationConfiguration {
    @Bean
    FlywayMigrationStrategy backupBeforeMigrations(JdbcTemplate jdbc, BackupService backups) {
        return flyway -> {
            boolean pending = flyway.info().pending().length > 0;
            Boolean backupTableExists = jdbc.queryForObject(
                "SELECT to_regclass('public.backup') IS NOT NULL", Boolean.class);
            Long backupId = null;
            if (pending && Boolean.TRUE.equals(backupTableExists)) {
                backupId = backups.createBackup("PRE_MIGRATION");
            }
            flyway.migrate();
            if (backupId != null) {
                try {
                    backups.recordExtendedMetadata(backupId);
                } catch (Exception failure) {
                    throw new IllegalStateException(
                        "Migration completed but pre-migration backup metadata could not be finalized.", failure);
                }
            }
        };
    }
}
