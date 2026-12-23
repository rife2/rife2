/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication;

import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.exceptions.TokenManagerException;

import java.time.Duration;

/**
 * This interface defines the methods that classes with
 * {@code TokenManager} functionalities have to implement.
 * <p>A token lets a program do what its user may do, without a login form or
 * a cookie. The program sends it with every request, in an
 * {@code Authorization: Bearer} header, and
 * {@link rife.authentication.elements.TokenAuthenticated} checks it.
 * <p>A token has a name, so that a user who made several can tell them apart
 * and erase one of them.
 * <p>RIFE2 can give the ID of a removed user to the next one that's added,
 * and doesn't erase the tokens of a user that's removed. A token only works
 * while both the ID and the login still belong to the same user, but call
 * {@link #eraseUserTokens} when you remove a user, in case that login is added
 * again later. Also call it when a password is changed because somebody else
 * may know it.
 *
 * @see rife.authentication.elements.TokenAuthenticated
 * @see rife.authentication.tokenmanagers.DatabaseTokens
 * @see rife.authentication.tokenmanagers.MemoryTokens
 * @since 1.11.0
 */
public interface TokenManager {
    /**
     * What every token starts with, so that tools that look for secrets in
     * code and logs can recognize one.
     *
     * @since 1.11.0
     */
    String TOKEN_PREFIX = "rife2_";

    /**
     * The longest name that a token can have.
     *
     * @since 1.11.0
     */
    int MAX_NAME_LENGTH = 100;

    /**
     * Creates a new token for a user.
     * <p>This is the only moment that the token is known. Show it to the user
     * once, since it can't be retrieved again.
     *
     * @param user     the user that the token belongs to, as
     *                 {@link rife.authentication.elements.AuthConfig#identityAttribute}
     *                 returns it for the one who's logged in
     * @param name     the name that tells the user what the token is for
     * @param validity how long the token can be used, or {@code null} when it
     *                 never expires
     * @return the new token
     * @throws IllegalArgumentException when the user has no ID, when the name
     *                                  is empty or too long, or when the
     *                                  validity isn't positive
     * @throws TokenManagerException    when an unexpected error occurred
     * @since 1.11.0
     */
    String createToken(RoleUserIdentity user, String name, Duration validity)
    throws TokenManagerException;

    /**
     * Retrieves what's known about a token that's being used.
     * <p>This also remembers when that was. It's only stored again after an
     * hour, so that most requests just read.
     *
     * @param token the token as it was created
     * @return the description of the token; or
     * <p>{@code null} when it doesn't exist or has expired
     * @throws TokenManagerException when an unexpected error occurred
     * @since 1.11.0
     */
    AuthToken getToken(String token)
    throws TokenManagerException;

    /**
     * Erases one token of a user, which can't be used anymore afterwards.
     *
     * @param userId  the ID of the user that the token has to belong to
     * @param tokenId the ID of the token, from {@link AuthToken#id}
     * @return {@code true} when the token was erased; or
     * <p>{@code false} when it doesn't exist or belongs to another user
     * @throws TokenManagerException when an unexpected error occurred
     * @since 1.11.0
     */
    boolean eraseToken(long userId, String tokenId)
    throws TokenManagerException;

    /**
     * Erases all the tokens of a user.
     *
     * @param userId the ID of the user
     * @return {@code true} when there were any; or
     * <p>{@code false} otherwise
     * @throws TokenManagerException when an unexpected error occurred
     * @since 1.11.0
     */
    boolean eraseUserTokens(long userId)
    throws TokenManagerException;

    /**
     * Lists the tokens of a user, the oldest first. The ones that have
     * expired are listed too, until they're purged.
     *
     * @param userId    the ID of the user
     * @param processor called for each token
     * @return {@code true} when there were any; or
     * <p>{@code false} otherwise
     * @throws TokenManagerException when an unexpected error occurred
     * @since 1.11.0
     */
    boolean listTokens(long userId, ListTokens processor)
    throws TokenManagerException;

    /**
     * Erases the tokens of all the users.
     *
     * @throws TokenManagerException when an unexpected error occurred
     * @since 1.11.0
     */
    void eraseAllTokens()
    throws TokenManagerException;

    /**
     * Erases the tokens that have expired, which also happens now and then
     * when one is created.
     *
     * @throws TokenManagerException when an unexpected error occurred
     * @since 1.11.0
     */
    void purgeTokens()
    throws TokenManagerException;
}
