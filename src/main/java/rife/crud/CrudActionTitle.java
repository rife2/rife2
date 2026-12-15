/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * The method of a {@code CrudActionTitle} is executed when an action's page
 * is shown, to give it a heading that says what the action does to the
 * instance.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudAction#title(CrudActionTitle)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudActionTitle<T> {
    /**
     * Provides the heading of an action's page.
     *
     * @param context  the context of the current request
     * @param instance the instance that the action is performed on
     * @return the heading of the page; or
     * <p>{@code null} or a blank text to keep the heading that the
     * administration gives it
     * @since 1.11.0
     */
    String title(Context context, T instance);
}
