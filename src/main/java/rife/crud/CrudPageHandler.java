/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * The method of a {@code CrudPageHandler} will be executed when a page of
 * your own is requested in an administration, to decide what it shows.
 * <p>The page is shown inside the administration, with its menu, its
 * messages and its styles, so the handler only provides the title and the
 * content. The full context is provided, so a page can read the parameters
 * of a form that it shows itself, which is submitted to the same URL.
 *
 * @param <T> the type of the bean whose pages these are, or {@link Void}
 *            for a page of the administration itself
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudAdmin#page(String, String, CrudPageHandler)
 * @see CrudEntityOptions#page(String, String, CrudPageHandler)
 * @see CrudEntityOptions#rowPage(String, String, CrudPageHandler)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudPageHandler<T> {
    /**
     * Decides what the page shows.
     *
     * @param c    the context of the current request
     * @param page the page, which the content and the title are given to
     * @throws Exception when the page couldn't be rendered
     * @since 1.11.0
     */
    void render(Context c, CrudPage<T> page)
    throws Exception;
}
