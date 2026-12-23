/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.credentialsmanagers;

import rife.authentication.exceptions.CredentialsManagerException;

public interface RoleUsersManager extends IdentifiableUsersManager {
    RoleUsersManager addRole(String role)
    throws CredentialsManagerException;

    boolean containsRole(String role)
    throws CredentialsManagerException;

    long countRoles()
    throws CredentialsManagerException;

    boolean listRoles(ListRoles processor)
    throws CredentialsManagerException;

    RoleUsersManager addUser(String login, RoleUserAttributes attributes)
    throws CredentialsManagerException;

    boolean containsUser(String login)
    throws CredentialsManagerException;

    long countUsers()
    throws CredentialsManagerException;

    long getUserId(String login)
    throws CredentialsManagerException;

    boolean listUsers(ListUsers processor)
    throws CredentialsManagerException;

    boolean listUsers(ListUsers processor, int limit, int offset)
    throws CredentialsManagerException;

    boolean isUserInRole(long userId, String role)
    throws CredentialsManagerException;

    boolean listUsersInRole(ListUsers processor, String role)
    throws CredentialsManagerException;

    boolean updateUser(String login, RoleUserAttributes attributes)
    throws CredentialsManagerException;

    /**
     * Removes a user.
     * <p>The id of a removed user can be given to the next one that's added,
     * so erase the stored logins of the user too, with
     * {@link rife.authentication.SessionManager#eraseUserSessions},
     * {@link rife.authentication.RememberManager#eraseUserRememberIds} and
     * {@link rife.authentication.TokenManager#eraseUserTokens}.
     */
    boolean removeUser(String login)
    throws CredentialsManagerException;

    /**
     * Removes a user.
     * <p>The id of a removed user can be given to the next one that's added,
     * so erase the stored logins of the user too, with
     * {@link rife.authentication.SessionManager#eraseUserSessions},
     * {@link rife.authentication.RememberManager#eraseUserRememberIds} and
     * {@link rife.authentication.TokenManager#eraseUserTokens}.
     */
    boolean removeUser(long userId)
    throws CredentialsManagerException;

    boolean removeRole(String name)
    throws CredentialsManagerException;

    /**
     * Removes all the users.
     * <p>Their ids are given to other users afterwards, so erase all the
     * stored logins too, with
     * {@link rife.authentication.SessionManager#eraseAllSessions},
     * {@link rife.authentication.RememberManager#eraseAllRememberIds} and
     * {@link rife.authentication.TokenManager#eraseAllTokens}.
     */
    void clearUsers()
    throws CredentialsManagerException;

    boolean listUserRoles(String login, ListRoles processor)
    throws CredentialsManagerException;
}
