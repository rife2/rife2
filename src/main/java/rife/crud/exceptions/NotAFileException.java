/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

public class NotAFileException extends CrudException {
    @Serial private static final long serialVersionUID = 4418270353152290871L;

    private final Class beanClass_;
    private final String property_;

    public NotAFileException(Class beanClass, String property, String role) {
        super("The property '" + property + "' of bean '" + beanClass.getName() + "' has a " + role + ", while it has no file constraint that makes the form upload a file for it.");

        beanClass_ = beanClass;
        property_ = property;
    }

    public Class getBeanClass() {
        return beanClass_;
    }

    public String getProperty() {
        return property_;
    }
}
