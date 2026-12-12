/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.database.exceptions.DatabaseException;
import rife.database.querymanagers.generic.Callbacks;
import rife.validation.ConstrainedProperty;
import rife.validation.MetaData;

import java.sql.SQLException;

/**
 * A bean whose callbacks fail the way a database does when it breaks a
 * deadlock, which the administration reports as something to try again.
 */
public class CrudConflicting extends MetaData implements Callbacks<CrudConflicting> {
    public static boolean conflictOnInsert = false;
    public static boolean conflictOnUpdate = false;
    public static boolean conflictOnDelete = false;

    private int id_ = -1;
    private String title_ = null;
    private int ordinal_ = -1;

    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("title").notNull(true).notEmpty(true).maxLength(60).listed(true));
        addConstraint(new ConstrainedProperty("ordinal").ordinal(true));
    }

    public static void reset() {
        conflictOnInsert = false;
        conflictOnUpdate = false;
        conflictOnDelete = false;
    }

    private static DatabaseException deadlock() {
        return new DatabaseException(new SQLException("Deadlock detected, the transaction was rolled back.", "40001"));
    }

    public void setId(int id) { id_ = id; }
    public int getId() { return id_; }
    public void setTitle(String title) { title_ = title; }
    public String getTitle() { return title_; }
    public void setOrdinal(int ordinal) { ordinal_ = ordinal; }
    public int getOrdinal() { return ordinal_; }

    public boolean beforeValidate(CrudConflicting object) { return true; }
    public boolean beforeInsert(CrudConflicting object) {
        if (conflictOnInsert) {
            throw deadlock();
        }
        return true;
    }
    public boolean beforeDelete(int objectId) {
        if (conflictOnDelete) {
            throw deadlock();
        }
        return true;
    }
    public boolean beforeSave(CrudConflicting object) { return true; }
    public boolean beforeUpdate(CrudConflicting object) {
        if (conflictOnUpdate) {
            throw deadlock();
        }
        return true;
    }
    public boolean afterValidate(CrudConflicting object) { return true; }
    public boolean afterInsert(CrudConflicting object, boolean success) { return true; }
    public boolean afterDelete(int objectId, boolean success) { return true; }
    public boolean afterSave(CrudConflicting object, boolean success) { return true; }
    public boolean afterUpdate(CrudConflicting object, boolean success) { return true; }
    public boolean afterRestore(CrudConflicting object) { return true; }
}
