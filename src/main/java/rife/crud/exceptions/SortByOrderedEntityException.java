/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud.exceptions;

import java.io.Serial;

public class SortByOrderedEntityException extends CrudException {
    @Serial private static final long serialVersionUID = 6203853912744830125L;

    private final Class beanClass_;
    private final String property_;

    public SortByOrderedEntityException(Class beanClass, String property) {
        super("The instances of bean '" + beanClass.getName() + "' are ordered manually, so their browse table always opens in that order and can't open sorted by the property '" + property + "'.");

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
