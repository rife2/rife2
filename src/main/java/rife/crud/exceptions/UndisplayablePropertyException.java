/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

public class UndisplayablePropertyException extends CrudException {
    @Serial private static final long serialVersionUID = 4473095518127743226L;

    private final Class beanClass_;
    private final String property_;
    private final String role_;
    private final String reason_;

    public UndisplayablePropertyException(Class beanClass, String property, String role, String reason) {
        super("The " + role + " of bean '" + beanClass.getName() + "' is the property '" + property + "', which the administration leaves out, since " + reason + ".");

        beanClass_ = beanClass;
        property_ = property;
        role_ = role;
        reason_ = reason;
    }

    public Class getBeanClass() {
        return beanClass_;
    }

    public String getProperty() {
        return property_;
    }

    public String getRole() {
        return role_;
    }

    public String getReason() {
        return reason_;
    }
}
