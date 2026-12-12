/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rifetestmodels;

import rife.validation.ConstrainedProperty;

/**
 * The same bean as {@link CrudConflicting}, without an order, so that the
 * operations take the paths that hold no list.
 */
public class CrudConflictingUnordered extends CrudConflicting {
    public void activateMetaData() {
        addConstraint(new ConstrainedProperty("id").identifier(true).editable(false));
        addConstraint(new ConstrainedProperty("title").notNull(true).notEmpty(true).maxLength(60).listed(true));
    }
}
