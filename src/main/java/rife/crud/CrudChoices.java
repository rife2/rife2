/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.crud;

import rife.engine.Context;

import java.util.Map;

/**
 * The method of a {@code CrudChoices} will be executed to provide the values
 * that a property can be given, when they're only known while the
 * administration runs.
 *
 * @author Geert Bevin (gbevin[remove] at uwyn dot com)
 * @see CrudEntityOptions#choices(String, CrudChoices)
 * @since 1.11.0
 */
@FunctionalInterface
public interface CrudChoices {
    /**
     * Provides the values and their labels.
     * <p>This is called at most once for each request that needs them.
     *
     * @param context the context of the current request
     * @return the labels, by the value that each of them stands for, in the
     * order that they're offered
     * @since 1.11.0
     */
    Map<String, String> choices(Context context);
}
