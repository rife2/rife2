/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * The method of a {@code CrudColumnRenderer} will be executed for every cell
 * of its column, to decide what the browse table shows there. The same
 * value shows the same way in the details on the pages that ask before a
 * deletion or an action, and above the edit form.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#column(String, CrudColumnRenderer)
 * @see CrudCell
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudColumnRenderer<T> {
    /**
     * Renders the cell of one instance.
     *
     * @param context  the context of the current request, to build a URL
     *                 that follows the context path or to look at who asks
     * @param instance the instance whose row the cell belongs to
     * @param value    the value as the cell would have shown it, which is
     *                 the label of the value when it has one, Yes or No for
     *                 a boolean, and the name of the instance that it refers
     *                 to for a reference to an entity of the administration
     * @return the cell to show; or
     * <p>{@code null} to show that value after all, which lets a
     * renderer only handle the rows that it cares about
     * @since 1.11.0
     */
    CrudCell render(Context context, T instance, String value);
}
