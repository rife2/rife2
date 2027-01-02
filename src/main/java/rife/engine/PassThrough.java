/*
 * Copyright 2001-2027 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.engine;

import rife.config.RifeConfig;

/**
 * When a request whose address ends in one of the
 * {@linkplain RifeConfig.EngineConfig#getPassThroughSuffixes() pass-through
 * suffixes} is handed to the static files.
 *
 * @see Router#passThrough(PassThrough)
 * @since 1.11.1
 */
public enum PassThrough {
    /**
     * The request is passed through before any route is looked at, this is the
     * default.
     *
     * @since 1.11.1
     */
    BEFORE_ROUTES,
    /**
     * The request goes to the route that matches it, and is only passed
     * through when there's none. A {@code fallback} route doesn't count as a
     * match.
     *
     * @since 1.11.1
     */
    AFTER_ROUTES
}
