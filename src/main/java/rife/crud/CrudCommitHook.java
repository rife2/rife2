/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * The method of a {@code CrudCommitHook} will be executed once the
 * transaction of an addition, an update or a deletion has committed.
 * <p>This is where work outside the database belongs that must only happen
 * when the operation is certain, like telling another system about an
 * instance that was deleted. Nothing can be taken back anymore at that
 * point, so a hook that throws is logged, the hooks after it still run, and
 * the user is told that the operation succeeded but that the work after it
 * failed.
 * <p>The hooks run once the transaction of the operation has ended, which
 * is its commit, unless your own code already opened a transaction on the
 * same datasource around the request, which then commits later.
 * <p>A deletion hands its hooks the row as it was deleted, which includes a
 * change that finished while the deletion waited for it.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#afterAddCommit(CrudCommitHook)
 * @see CrudEntityOptions#afterUpdateCommit(CrudCommitHook)
 * @see CrudEntityOptions#afterDeleteCommit(CrudCommitHook)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudCommitHook<T> {
    /**
     * Executed once an operation has committed.
     *
     * @param context  the context of the request that performed the
     *                 operation
     * @param instance the instance that was added, updated or deleted
     * @since 1.11.0
     */
    void committed(Context context, T instance);
}
