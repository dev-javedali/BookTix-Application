package com.booktix.admin;

import org.flywaydb.core.api.callback.Callback;
import org.flywaydb.core.api.callback.Context;
import org.flywaydb.core.api.callback.Event;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class BackupMigrationConfiguration implements Callback {
    private final ObjectProvider<JdbcTemplate> jdbc;
    private final ObjectProvider<BackupService> backups;
    private volatile Long backupId;

    public BackupMigrationConfiguration(ObjectProvider<JdbcTemplate> jdbc, ObjectProvider<BackupService> backups) {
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
    public void handle(Event event, Context context) {
        if (event == Event.BEFORE_MIGRATE) {
            Boolean exists = jdbc.getObject().queryForObject(
                "SELECT to_regclass('public.backup') IS NOT NULL", Boolean.class);
            if (Boolean.TRUE.equals(exists)) {
                backupId = backups.getObject().createBackup("PRE_MIGRATION");
            }
        } else if (event == Event.AFTER_MIGRATE && backupId != null) {
            try {
                backups.getObject().recordExtendedMetadata(backupId);
                backupId = null;
            } catch (Exception failure) {
                throw new IllegalStateException("Pre-migration backup metadata could not be finalized.", failure);
            }
        }
    }

    @Override
    public String getCallbackName() {
        return "BookTix verified pre-migration backup";
    }
}
