/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

/**
 * Thrown when a page of your own is given a name that can't be part of a
 * URL.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class InvalidPageNameException extends CrudException {
    @Serial private static final long serialVersionUID = 6017532781594403170L;

    private final String name_;

    public InvalidPageNameException(String name) {
        super("The page name '" + name + "' isn't usable in a URL, use letters, digits, underscores and dashes.");

        name_ = name;
    }

    public String getName() {
        return name_;
    }
}
