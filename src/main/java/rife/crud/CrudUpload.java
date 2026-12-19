/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;
import rife.engine.UploadedFile;

/**
 * The method of a {@code CrudUpload} will be executed when a file was
 * chosen for a property with a {@code file} constraint, in the form of an
 * addition or an update, to store that file somewhere else than in a column
 * of the instance.
 * <p>It sets what the property keeps of the file, like where it was stored
 * or under which name. That's validated and stored with the rest of the
 * submission. An edit puts the properties that its form doesn't enter back
 * as they're stored, so a value that the upload sets on another property
 * isn't kept there.
 * <p>It runs while the form is read into the instance, before the
 * {@link CrudPrepareHook prepare hooks}, the validation and the
 * transaction, so the submission can still be refused after it ran, and
 * an instance that's added has no identifier yet. Store each file under a
 * new name, since a refused edit keeps pointing at the file that was
 * stored before, and remove the files that nothing points at anymore.
 * <p>The uploaded file is deleted when the request ends, so copy or move
 * it to keep it. Its name is the one that the browser sent, so don't use
 * it as a path.
 * <p>It isn't executed when no file was chosen, which keeps what the
 * instance holds, nor for a file that's larger than
 * {@link rife.config.RifeConfig.EngineConfig#getFileUploadSizeLimit}, which
 * the form reports as too large.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#upload(String, CrudUpload)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudUpload<T> {
    /**
     * Stores a file that was uploaded for an instance.
     *
     * @param context  the context of the request that submitted the form
     * @param instance the instance that the file was uploaded for
     * @param file     the file that was uploaded
     * @since 1.11.0
     */
    void store(Context context, T instance, UploadedFile file);
}
