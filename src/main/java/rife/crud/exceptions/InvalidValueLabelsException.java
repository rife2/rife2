/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

public class InvalidValueLabelsException extends CrudException {
    @Serial private static final long serialVersionUID = 4268163032217830135L;

    private final Class beanClass_;
    private final String property_;
    private final String value_;

    public InvalidValueLabelsException(Class beanClass, String property, String value) {
        super(null == value ?
              "The property '" + property + "' of bean '" + beanClass.getName() + "' isn't constrained to a list and doesn't hold an enum, so its values have no fixed set to label." :
              "The property '" + property + "' of bean '" + beanClass.getName() + "' can't hold the value '" + value + "' that a label is given for.");

        beanClass_ = beanClass;
        property_ = property;
        value_ = value;
    }

    public Class getBeanClass() {
        return beanClass_;
    }

    public String getProperty() {
        return property_;
    }

    public String getValue() {
        return value_;
    }
}
