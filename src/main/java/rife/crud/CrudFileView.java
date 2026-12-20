/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * The method of a {@code CrudFileView} will be executed when the edit form
 * shows a file that's stored for an instance, to decide what it shows of
 * it, like an image, or a player for a recording.
 * <p>What it returns takes the place of the text that says which file is
 * stored, and the form still adds the Download link and the Remove
 * checkbox. A file in a {@code byte[]} is downloaded as an attachment of
 * the type {@code application/octet-stream}, which a browser may not show
 * or play, so a view like an image or a player needs a
 * {@link CrudFileStore file store} that sends the file with its own type.
 *
 * @param <T> the type of the bean whose file is shown
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#showFile(String, CrudFileView)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudFileView<T> {
    /**
     * Shows the file that's stored for an instance.
     *
     * @param context     the context of the current request
     * @param instance    the instance as it's stored
     * @param downloadUrl the URL that downloads the file, which an element
     *                    like an image or an audio player can use
     * @return what to show; or
     * <p>{@code null} to show the text that says which file is stored
     * @since 1.11.0
     */
    CrudCell show(Context context, T instance, String downloadUrl);
}
