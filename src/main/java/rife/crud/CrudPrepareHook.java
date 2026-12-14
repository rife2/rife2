/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

/**
 * The method of a {@code CrudPrepareHook} will be executed after the form
 * of an addition or an update was read into an instance and before that
 * instance is validated.
 * <p>This is where values that are worked out from what was entered belong,
 * like tidied tags or the text that a search looks through. What the hook
 * puts on the instance is validated with the rest and stored in the same
 * save. When the validation refuses the instance, the form shows what was
 * entered again, with the errors.
 * <p>The hook runs before the validation, so a value can still be missing,
 * or hold what couldn't be converted. It can redirect, like a
 * {@link CrudBeforeHook before hook}.
 * <p>On an addition, the hook runs before the transaction, and the
 * identifier of the instance is {@code -1}, so the hook can tell an
 * addition from an update.
 * <p>For an update, the hook runs inside the transaction, while the row or
 * the list of the instance is held, and the instance holds what was
 * submitted for the fields of the form and what is stored for the other
 * properties. The hook can't change its identifier, and changing its
 * ordinal or the property that the ordinal is restricted to makes the
 * update fail with a
 * {@link rife.crud.exceptions.PlacementChangedException}.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#prepare(CrudPrepareHook)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudPrepareHook<T> {
    /**
     * Executed before an instance that is added or updated is validated.
     *
     * @param context  the context of the request that submitted the form
     * @param instance the instance that is about to be validated and stored
     * @since 1.11.0
     */
    void prepare(Context context, T instance);
}
