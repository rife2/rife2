/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication;

/**
 * Processes the tokens that a {@link TokenManager} finds.
 *
 * @since 1.11.0
 */
@FunctionalInterface
public interface ListTokens {
    /**
     * Called for each token.
     *
     * @param token the token that was found
     * @return {@code true} to continue with the next one; or
     * <p>{@code false} to stop
     * @since 1.11.0
     */
    boolean foundToken(AuthToken token);
}
