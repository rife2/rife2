/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * The method of a {@code CrudLink} will be executed for every row of the
 * browse table, and on the edit page of an instance, to decide where the
 * link of that instance leads. It's always given the instance as it's
 * stored, also while the edit page shows a submission that was refused.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#rowLink(String, CrudLink)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudLink<T> {
    /**
     * Decides where the link of a row leads.
     *
     * @param context  the context of the current request
     * @param instance the instance of the row
     * @return the URL that the link leads to, starting with {@code /} or a
     * scheme, since it's shown on more than one page; or
     * <p>{@code null} when the row doesn't get the link
     * @since 1.11.0
     */
    String url(Context context, T instance);
}
