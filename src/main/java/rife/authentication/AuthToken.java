/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication;

import java.time.Instant;

/**
 * Describes a token that lets a program log in as a user.
 * <p>It never contains the token itself, which is only known when it's
 * created.
 *
 * @param id       identifies the token in a list, to erase it with
 * @param userId   the ID of the user that the token belongs to
 * @param login    the login of that user
 * @param name     the name that tells the user what the token is for
 * @param created  the moment the token was created
 * @param expires  the moment from which the token can't be used anymore, or
 *                 {@code null} when it never expires
 * @param lastUsed the moment the token was last used, also when its user wasn't
 *                 authorized, which can be up to an hour too early, or {@code null} when it never was
 * @see TokenManager
 * @since 1.11.0
 */
public record AuthToken(String id, long userId, String login, String name, Instant created, Instant expires, Instant lastUsed) {
}
