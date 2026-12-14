/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

/**
 * Thrown when a group of the menu names an entry that is neither the slug of
 * an entity nor the name of a page of the administration.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class UnknownMenuEntryException extends CrudException {
    @Serial private static final long serialVersionUID = 4127794310853219646L;

    private final String group_;
    private final String entry_;

    public UnknownMenuEntryException(String group, String entry) {
        super("The menu group '" + group + "' names '" + entry + "', which is neither the slug of an entity nor the name of a page.");

        group_ = group;
        entry_ = entry;
    }

    public String getGroup() {
        return group_;
    }

    public String getEntry() {
        return entry_;
    }
}
