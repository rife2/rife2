/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

/**
 * Thrown when a page of your own is given a name that another page uses,
 * or that the slug of an entity uses, since both would be mounted on the
 * same URL.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @since 1.11.0
 */
public class DuplicatePageNameException extends CrudException {
    @Serial private static final long serialVersionUID = -2378914461730598742L;

    private final String name_;

    public DuplicatePageNameException(String name) {
        super("The page name '" + name + "' is already used by another page or entity, provide another one.");

        name_ = name;
    }

    public String getName() {
        return name_;
    }
}
