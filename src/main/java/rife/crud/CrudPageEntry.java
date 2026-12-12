/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

// a page of your own as it was registered
record CrudPageEntry<T>(String name, String label, CrudPageHandler<T> handler, CrudCondition<T> visibleWhen, boolean row) {
    CrudPageEntry {
        if (null == name) throw new IllegalArgumentException("name can't be null.");
        if (null == label) throw new IllegalArgumentException("label can't be null.");
        if (label.isBlank()) throw new IllegalArgumentException("label can't be blank.");
        if (null == handler) throw new IllegalArgumentException("handler can't be null.");
        // the name ends up in the URL of the page
        if (!CrudEntity.isValidUrlPart(name)) {
            throw new rife.crud.exceptions.InvalidPageNameException(name);
        }
    }

    boolean isVisible(rife.engine.Context c, T instance) {
        return null == visibleWhen || visibleWhen.accepts(c, instance);
    }
}
