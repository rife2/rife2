/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

/**
 * Thrown when a group of the menu is declared twice, or when an entry is
 * put in more than one group, since the menu shows each of them once.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class DuplicateMenuEntryException extends CrudException {
    @Serial private static final long serialVersionUID = -6631975209817254630L;

    private final String name_;

    public DuplicateMenuEntryException(String name) {
        super("'" + name + "' is already in the menu groups, each group and each entry can only be in them once.");

        name_ = name;
    }

    public String getName() {
        return name_;
    }
}
