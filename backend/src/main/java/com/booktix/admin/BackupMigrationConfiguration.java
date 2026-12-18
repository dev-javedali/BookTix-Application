package com.booktix.admin;

import java.sql.SQLException;
import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class BackupMigrationConfiguration implements Callback {
    private final JdbcTemplate jdbc;
    private final BackupService backups;
    private volatile Long backupId;

    public BackupMigrationConfiguration(JdbcTemplate jdbc, BackupService backups) {
        this.jdbc = jdbc;
        this.backups = backups;
    }

    @Override
    public boolean supports(Event event, Context context) {
        return event == Event.BEFORE_MIGRATE || event == Event.AFTER_MIGRATE;
    }

    @Override
    public boolean canHandleInTransaction(Event event, Context context) {
        return false;
    }

    @Override
    public void handle(Event event, Context context) throws SQLException {
        if (event == Event.BEFORE_MIGRATE) {
            Boolean exists = jdbc.queryForObject(
                "SELECT to_regclass('public.backup') IS NOT NULL", Boolean.class);
            if (Boolean.TRUE.equals(exists)) {
                backupId = backups.createBackup("PRE_MIGRATION");
            }
        } else if (event == Event.AFTER_MIGRATE && backupId != null) {
            try {
                backups.recordExtendedMetadata(backupId);
                backupId = null;
            } catch (Exception failure) {
                throw new SQLException("Pre-migration backup metadata could not be finalized.", failure);
            }
        }
    }

    @Override
    public String getCallbackName() {
        return "BookTix verified pre-migration backup";
    }
}
