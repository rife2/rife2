/*
 * Copyright 2001-2008 Geert Bevin (gbevin[remove] at uwyn dot com) and
 * Steven Grimm (koreth[remove] at midwinter dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 * $Id$
 */
package rife.authentication.credentialsmanagers;

import rife.config.RifeConfig;
import rife.authentication.Credentials;
import rife.authentication.CredentialsManager;
import rife.authentication.PasswordEncrypting;
import rife.authentication.credentials.RoleUserCredentials;
import rife.authentication.credentialsmanagers.exceptions.*;
import rife.authentication.exceptions.CredentialsManagerException;
import rife.database.*;
import rife.database.exceptions.DatabaseException;
import rife.database.queries.*;
import rife.tools.InnerClassException;
import rife.tools.StringEncryptor;

import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;

public abstract class DatabaseUsers extends DbQueryManager implements CredentialsManager, RoleUsersManager, PasswordEncrypting {
    protected StringEncryptor passwordEncryptor_ = null;

    protected DatabaseUsers(Datasource datasource) {
        super(datasource);
    }

    public abstract boolean install()
    throws CredentialsManagerException;

    public abstract boolean remove()
    throws CredentialsManagerException;

    public StringEncryptor getPasswordEncryptor() {
        return passwordEncryptor_;
    }

    public void setPasswordEncryptor(StringEncryptor passwordEncryptor) {
        passwordEncryptor_ = passwordEncryptor;
    }

    protected boolean _install(final CreateSequence createSequenceRole, final CreateTable createTableRole, final CreateTable createTableUser, final CreateTable createTableRoleLink)
    throws CredentialsManagerException {
        assert createSequenceRole != null;
        assert createTableRole != null;
        assert createTableUser != null;
        assert createTableRoleLink != null;

        try {
            executeUpdate(createSequenceRole);
            executeUpdate(createTableRole);
            executeUpdate(createTableUser);
            executeUpdate(createTableRoleLink);
        } catch (DatabaseException e) {
            throw new InstallCredentialsErrorException(e);
        }

        return true;
    }

    protected boolean _remove(final DropSequence dropSequenceRole, final DropTable dropTableRole, final DropTable dropTableUser, final DropTable dropTableRoleLink)
    throws CredentialsManagerException {
        assert dropSequenceRole != null;
        assert dropTableRole != null;
        assert dropTableUser != null;
        assert dropTableRoleLink != null;

        forgetStoredAdaptive();

        try {
            executeUpdate(dropTableRoleLink);
            executeUpdate(dropTableUser);
            executeUpdate(dropTableRole);
            executeUpdate(dropSequenceRole);
        } catch (DatabaseException e) {
            throw new RemoveCredentialsErrorException(e);
        }

        return true;
    }

    protected long _verifyCredentials(Select verifyCredentialsNoRole, Select verifyCredentialsRole, Credentials credentials)
    throws CredentialsManagerException {
        assert verifyCredentialsNoRole != null;
        assert verifyCredentialsRole != null;

        if (null == credentials) {
            return -1;
        }

        long result = -1;

        RoleUserCredentials role_user = null;
        if (credentials instanceof RoleUserCredentials) {
            role_user = (RoleUserCredentials) credentials;
        } else {
            throw new UnsupportedCredentialsTypeException(credentials);
        }

        try {
            Select query = null;
            // check if the role should be verified too and get the appropriate query
            if (null == role_user.getRole()) {
                query = verifyCredentialsNoRole;
            } else {
                query = verifyCredentialsRole;
            }

            var process_verify_credentials = new ProcessVerifyCredentials();
            var checked_password = new String[1];

            if (executeFetchFirst(query, process_verify_credentials, new DbPreparedStatementHandler<>(role_user) {
                public void setParameters(DbPreparedStatement statement) {
                    statement.setString("login", data_.getLogin());

                    // handle automatic password encoding
                    if (null == passwordEncryptor_ || passwordEncryptor_.requiresAdaptiveVerification()) {
                        // correctly handle encoded passwords
                        String password = data_.getPassword();

                        // get the existing user password
                        String user_password = getPassword(data_.getLogin());
                        if (user_password != null) {
                            checked_password[0] = user_password;
                            try {
                                password = StringEncryptor.adaptiveEncrypt(data_.getPassword(), user_password);
                            } catch (NoSuchAlgorithmException e) {
                                throw new VerifyCredentialsErrorException(credentials, e);
                            }
                        } else {
                            hashInVain(data_.getPassword());
                        }

                        statement.setString("passwd", password);
                    } else {
                        try {
                            statement.setString("passwd", passwordEncryptor_.encrypt(data_.getPassword()));
                        } catch (NoSuchAlgorithmException e) {
                            throw new DatabaseException(e);
                        }
                    }

                    // set the role if that's required
                    if (data_.getRole() != null) {
                        statement.setString("role", data_.getRole());
                    }
                }
            })) {
                result = process_verify_credentials.getUserId();
                // only a password that let somebody in is a template for
                // unknown logins, not one that an account was disabled with
                if (UnknownLogin.isAdaptive(checked_password[0])) {
                    storedAdaptive_ = checked_password[0];
                }
            }
        } catch (DatabaseException e) {
            throw new VerifyCredentialsErrorException(credentials, e);
        }

        return result;
    }

    protected void _addRole(final SequenceValue getRoleId, final Insert addRole, final String role)
    throws CredentialsManagerException {
        assert getRoleId != null;
        assert addRole != null;

        if (null == role ||
            role.isEmpty()) {
            throw new AddRoleErrorException(role);
        }

        try {
            try {
                inTransaction(new DbTransactionUserWithoutResult<>() {
                    public void useTransactionWithoutResult()
                    throws InnerClassException {
                        // get the id of the new role
                        final var role_id = executeGetFirstInt(getRoleId);
                        if (-1 == role_id) {
                            throwException(new AddRoleErrorException(role));
                        }

                        // store the new role with the obtained id
                        if (0 == executeUpdate(addRole, new DbPreparedStatementHandler<>() {
                            public void setParameters(DbPreparedStatement statement) {
                                statement
                                    .setInt("roleId", role_id)
                                    .setString("name", role);
                            }
                        })) {
                            throwException(new AddRoleErrorException(role));
                        }
                    }
                });
            } catch (InnerClassException e) {
                throw (CredentialsManagerException) e.getCause();
            }
        } catch (DatabaseException e) {
            throw new AddRoleErrorException(role, e);
        }
    }

    protected boolean _containsRole(Select containsRole, final String role)
    throws CredentialsManagerException {
        assert containsRole != null;

        if (null == role ||
            role.isEmpty()) {
            return false;
        }

        var result = false;

        try {
            result = executeHasResultRows(containsRole, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("name", role);
                }
            });
        } catch (DatabaseException e) {
            throw new ContainsRoleErrorException(role, e);
        }

        return result;
    }

    protected long _countRoles(Select countRoles)
    throws CredentialsManagerException {
        assert countRoles != null;

        try {
            return executeGetFirstLong(countRoles);
        } catch (DatabaseException e) {
            throw new CountRolesErrorException(e);
        }
    }

    protected boolean _listRoles(Select listRolesQuery, ListRoles processor)
    throws CredentialsManagerException {
        assert listRolesQuery != null;

        if (null == processor) {
            return false;
        }

        var result = false;

        try {
            result = executeFetchAll(listRolesQuery, new ListDatabaseRoles(processor));
        } catch (DatabaseException e) {
            throw new ListRolesErrorException(e);
        }

        return result;
    }

    // RoleUser validates the login length, so the user couldn't log in
    protected static void checkNewUser(String login, RoleUserAttributes attributes)
    throws AddUserErrorException {
        String reason = null;
        var minimum = RifeConfig.authentication().getLoginMinimumLength();
        var maximum = RifeConfig.authentication().getLoginMaximumLength();
        if (null == login || login.isEmpty()) {
            reason = "the login is missing";
        } else if (login.length() < minimum) {
            reason = "the login is shorter than " + minimum + " characters";
        } else if (login.length() > maximum) {
            reason = "the login is longer than " + maximum + " characters";
        } else if (null == attributes) {
            reason = "the attributes are missing";
        }
        if (reason != null) {
            throw new AddUserErrorException(login, attributes, reason, null);
        }
    }

    protected void _addUser(final Insert addUserWithId, final Select getFreeUserId, final Select getRoleId, final Insert addRoleLink, final String login, final RoleUserAttributes attributes)
    throws CredentialsManagerException {
        assert addUserWithId != null;
        assert getFreeUserId != null;
        assert getRoleId != null;
        assert addRoleLink != null;

        checkNewUser(login, attributes);

        try {
            try {
                inTransaction(new DbTransactionUserWithoutResult<>() {
                    public void useTransactionWithoutResult()
                    throws InnerClassException {
                        // ensure that the password is encoded if an encoder has been set
                        String password = null;
                        if (null == passwordEncryptor_ ||
                            attributes.getPassword().startsWith(passwordEncryptor_.prefix())) {
                            password = attributes.getPassword();
                        } else {
                            try {
                                password = passwordEncryptor_.encrypt(attributes.getPassword());
                            } catch (NoSuchAlgorithmException e) {
                                throwException(new AddUserErrorException(login, attributes, e));
                            }
                        }

                        synchronized (getFreeUserId) {
                            final var adapted_password = password;

                            // get a new user id if it has not been provided
                            if (attributes.getUserId() < 0) {
                                attributes.setUserId(executeGetFirstLong(getFreeUserId));
                            }

                            if (0 == executeUpdate(addUserWithId, new DbPreparedStatementHandler<>() {
                                public void setParameters(DbPreparedStatement statement) {
                                    statement
                                        .setLong("userId", attributes.getUserId())
                                        .setString("login", login)
                                        .setString("passwd", adapted_password);
                                }
                            })) {
                                throwException(new AddUserErrorException(login, attributes));
                            }
                        }

                        // assign the correct roles to the user
                        if (attributes.getRoles() != null) {

                            // insert the role link
                            if (0 == executeUpdate(addRoleLink, new DbPreparedStatementHandler<>() {
                                public int performUpdate(DbPreparedStatement statement) {
                                    for (var role : attributes.getRoles()) {
                                        // obtain the role id
                                        var roleid = executeGetFirstInt(getRoleId, new DbPreparedStatementHandler<>(role) {
                                            public void setParameters(DbPreparedStatement statement) {
                                                statement.setString("name", data_);
                                            }
                                        });

                                        if (-1 == roleid) {
                                            throw new UnknownRoleErrorException(role, login, attributes);
                                        }

                                        statement
                                            .setLong("userId", attributes.getUserId())
                                            .setInt("roleId", roleid);

                                        if (0 == statement.executeUpdate()) {
                                            return 0;
                                        }

                                        statement.clearParameters();
                                    }

                                    return 1;
                                }
                            })) {
                                throwException(new AddUserErrorException(login, attributes));
                            }
                        }
                    }
                });
            } catch (InnerClassException e) {
                throw (CredentialsManagerException) e.getCause();
            }
        } catch (DatabaseException e) {
            throw new AddUserErrorException(login, attributes, e);
        }
    }

    protected RoleUserAttributes _getAttributes(Select getAttributes, Select getUserRoles, final String login)
    throws CredentialsManagerException {
        assert getAttributes != null;
        assert getUserRoles != null;

        if (null == login ||
            login.isEmpty()) {
            return null;
        }

        RoleUserAttributes attributes = null;

        try {
            attributes = executeFetchFirstBean(getAttributes, RoleUserAttributes.class, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("login", login);
                }
            });

            if (attributes != null) {
                final var userid = attributes.getUserId();

                var fetcher = new RoleFetcher(attributes);
                executeFetchAll(getUserRoles, fetcher, new DbPreparedStatementHandler<>() {
                    public void setParameters(DbPreparedStatement statement) {
                        statement
                            .setLong("userId", userid);
                    }
                });
            }
        } catch (DatabaseException e) {
            throw new GetAttributesErrorException(login, e);
        }

        return attributes;
    }

    protected static class RoleFetcher extends DbRowProcessor {
        private final RoleUserAttributes attributes_;

        public RoleFetcher(RoleUserAttributes attributes) {
            attributes_ = attributes;
        }

        public boolean processRow(ResultSet resultSet)
        throws SQLException {
            attributes_.addRole(resultSet.getString("name"));

            return true;
        }
    }

    protected boolean _containsUser(Select containsUser, final String login)
    throws CredentialsManagerException {
        assert containsUser != null;

        if (null == login ||
            login.isEmpty()) {
            return false;
        }

        var result = false;

        try {
            result = executeHasResultRows(containsUser, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("login", login);
                }
            });
        } catch (DatabaseException e) {
            throw new ContainsUserErrorException(login, e);
        }

        return result;
    }

    protected long _countUsers(Select countUsers)
    throws CredentialsManagerException {
        assert countUsers != null;

        long result = -1;

        try {
            result = executeGetFirstLong(countUsers);
        } catch (DatabaseException e) {
            throw new CountUsersErrorException(e);
        }

        return result;
    }

    protected String _getLogin(Select getLogin, final long userId)
    throws CredentialsManagerException {
        assert getLogin != null;

        if (userId < 0) {
            return null;
        }

        String result = null;

        try {
            result = executeGetFirstString(getLogin, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setLong("userId", userId);
                }
            });
        } catch (DatabaseException e) {
            throw new GetLoginErrorException(e, userId);
        }

        return result;
    }

    protected long _getUserId(Select getUserId, final String login)
    throws CredentialsManagerException {
        assert getUserId != null;

        if (null == login ||
            login.isEmpty()) {
            return -1;
        }

        long result = -1;

        try {
            result = executeGetFirstLong(getUserId, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("login", login);
                }
            });
        } catch (DatabaseException e) {
            throw new GetUserIdErrorException(e, login);
        }

        return result;
    }

    public abstract String getPassword(String login)
    throws CredentialsManagerException;

    protected String _getPassword(Select getPassword, final String login)
    throws CredentialsManagerException {
        assert getPassword != null;

        if (null == login ||
            login.isEmpty()) {
            return null;
        }

        String result;

        try {
            result = executeGetFirstString(getPassword, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("login", login);
                }
            });
        } catch (DatabaseException e) {
            throw new GetUserIdErrorException(e, login);
        }

        return result;
    }

    protected boolean _listUsers(Select listUsersQuery, ListUsers processor)
    throws CredentialsManagerException {
        assert listUsersQuery != null;

        if (null == processor) {
            return false;
        }

        var result = false;

        try {
            var row_processor = new ListDatabaseUsers(processor);
            result = executeFetchAll(listUsersQuery, row_processor);
        } catch (DatabaseException e) {
            throw new ListUsersErrorException(e);
        }

        return result;
    }

    protected boolean _listUsers(Select listUsersRangedQuery, ListUsers processor, final int limit, final int offset)
    throws CredentialsManagerException {
        assert listUsersRangedQuery != null;

        if (null == processor ||
            limit <= 0) {
            return false;
        }

        var result = false;

        try {
            var row_processor = new ListDatabaseUsers(processor);
            result = executeFetchAll(listUsersRangedQuery, row_processor, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setInt("limit", limit)
                        .setInt("offset", offset);
                }
            });
        } catch (DatabaseException e) {
            throw new ListUsersErrorException(e);
        }

        return result;
    }

    protected boolean _isUserInRole(Select isUserInRole, final long userId, final String role)
    throws CredentialsManagerException {
        assert isUserInRole != null;

        if (userId < 0 ||
            null == role ||
            role.isEmpty()) {
            return false;
        }

        var result = false;

        try {
            result = executeHasResultRows(isUserInRole, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setLong("userId", userId)
                        .setString("role", role);
                }
            });
        } catch (DatabaseException e) {
            throw new IsUserInRoleErrorException(userId, role, e);
        }

        return result;
    }

    protected boolean _listUsersInRole(Select listUsersInRole, ListUsers processor, final String role)
    throws CredentialsManagerException {
        assert listUsersInRole != null;

        if (null == processor) {
            return false;
        }

        if (null == role ||
            role.isEmpty()) {
            return false;
        }

        var result = false;

        try {
            var row_processor = new ListDatabaseUsers(processor);
            result = executeFetchAll(listUsersInRole, row_processor, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("role", role);
                }
            });
        } catch (DatabaseException e) {
            throw new ListUsersErrorException(e);
        }

        return result;
    }

    protected boolean _updateUser(final Update updateUser, final Delete removeRoleLinksByUser, final Select getRoleId, final Insert addRoleLink, final String login, final RoleUserAttributes attributes)
    throws CredentialsManagerException {
        assert updateUser != null;
        assert removeRoleLinksByUser != null;
        assert getRoleId != null;
        assert addRoleLink != null;

        if (null == login ||
            login.isEmpty() ||
            null == attributes) {
            throw new UpdateUserErrorException(login, attributes);
        }

        var result = false;
        try {
            try {
                result = inTransaction(new DbTransactionUser<>() {
                    public Boolean useTransaction()
                    throws InnerClassException {
                        // obtain the user id
                        try {
                            final var userid = getUserId(login);

                            if (userid < 0) {
                                throwException(new UpdateUserErrorException(login, attributes));
                            }

                            // only handle the password if it has been provided
                            if (attributes.getPassword() != null) {
                                // ensure that the password is encoded if an encoder has been set
                                String password = null;
                                if (null == passwordEncryptor_ ||
                                    attributes.getPassword().startsWith(passwordEncryptor_.prefix()) ||
                                    isStoredHash(login, attributes.getPassword())) {
                                    password = attributes.getPassword();
                                } else {
                                    try {
                                        password = passwordEncryptor_.encrypt(attributes.getPassword());
                                    } catch (NoSuchAlgorithmException e) {
                                        throwException(new UpdateUserErrorException(login, attributes, e));
                                    }
                                }

                                // update the user password
                                final var adapted_password = password;
                                if (0 == executeUpdate(updateUser, new DbPreparedStatementHandler<>() {
                                    public void setParameters(DbPreparedStatement statement) {
                                        statement
                                            .setString("passwd", adapted_password)
                                            .setString("login", login);
                                    }
                                })) {
                                    // no update was performed
                                    return false;
                                }
                            }

                            // remove the previous roles
                            executeUpdate(removeRoleLinksByUser, new DbPreparedStatementHandler<>() {
                                public void setParameters(DbPreparedStatement statement) {
                                    statement
                                        .setLong("userId", userid);
                                }
                            });

                            // assign the correct roles to the user
                            if (attributes.getRoles() != null) {
                                if (0 == executeUpdate(addRoleLink, new DbPreparedStatementHandler<>() {
                                    public int performUpdate(DbPreparedStatement statement) {
                                        for (var role : attributes.getRoles()) {
                                            // obtain the role id
                                            var roleid = executeGetFirstInt(getRoleId, new DbPreparedStatementHandler<>(role) {
                                                public void setParameters(DbPreparedStatement statement) {
                                                    statement.setString("name", data_);
                                                }
                                            });

                                            if (-1 == roleid) {
                                                throwException(new UnknownRoleErrorException(role, login, attributes));
                                            }

                                            statement
                                                .setLong("userId", userid)
                                                .setInt("roleId", roleid);

                                            if (0 == statement.executeUpdate()) {
                                                return 0;
                                            }

                                            statement.clearParameters();
                                        }

                                        return 1;
                                    }
                                })) {
                                    throwException(new UpdateUserErrorException(login, attributes));
                                }
                            }
                        } catch (CredentialsManagerException e) {
                            throwException(new UpdateUserErrorException(login, attributes, e));
                        }

                        // update was successful
                        return true;
                    }
                });
            } catch (InnerClassException e) {
                throw (CredentialsManagerException) e.getCause();
            }
        } catch (DatabaseException e) {
            throw new UpdateUserErrorException(login, attributes, e);
        }

        return result;
    }

    protected boolean _removeUser(Delete removeUserByLogin, final String login)
    throws CredentialsManagerException {
        assert removeUserByLogin != null;

        if (null == login ||
            login.isEmpty()) {
            return false;
        }

        var result = false;

        try {
            if (0 != executeUpdate(removeUserByLogin, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("login", login);
                }
            })) {
                result = true;
            }
        } catch (DatabaseException e) {
            throw new RemoveUserErrorException(login, e);
        }

        return result;
    }

    protected boolean _removeUser(Delete removeUserByUserId, final long userId)
    throws CredentialsManagerException {
        assert removeUserByUserId != null;

        if (userId < 0) {
            return false;
        }

        var result = false;

        try {
            if (0 != executeUpdate(removeUserByUserId, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setLong("userId", userId);
                }
            })) {
                result = true;
            }
        } catch (DatabaseException e) {
            throw new RemoveUserErrorException(userId, e);
        }

        return result;
    }

    protected boolean _removeRole(Delete removeRole, final String name)
    throws CredentialsManagerException {
        assert removeRole != null;

        if (null == name ||
            name.isEmpty()) {
            return false;
        }

        var result = false;

        try {
            if (0 != executeUpdate(removeRole, new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("role", name);
                }
            })) {
                result = true;
            }
        } catch (DatabaseException e) {
            throw new RemoveRoleErrorException(name, e);
        }

        return result;
    }

    protected void _clearUsers(Delete clearUsers)
    throws CredentialsManagerException {
        assert clearUsers != null;

        try {
            executeUpdate(clearUsers);
        } catch (DatabaseException e) {
            throw new ClearUsersErrorException(e);
        }
    }

    protected boolean _listUserRoles(Select listUserRolesQuery, final String login, final ListRoles processor)
    throws CredentialsManagerException {
        assert listUserRolesQuery != null;

        if (null == processor) {
            return false;
        }

        var result = false;

        try {
            result = executeFetchAll(listUserRolesQuery, new ListDatabaseRoles(processor), new DbPreparedStatementHandler<>() {
                public void setParameters(DbPreparedStatement statement) {
                    statement
                        .setString("login", login);
                }
            });
        } catch (DatabaseException e) {
            throw new ListRolesErrorException(e);
        }

        return result;
    }

    protected static class ProcessVerifyCredentials extends DbRowProcessor {
        private long userId_ = -1;

        public boolean processRow(ResultSet resultSet)
        throws SQLException {
            assert resultSet != null;

            userId_ = resultSet.getLong(1);

            return true;
        }

        public long getUserId() {
            return userId_;
        }
    }

    protected static class ListDatabaseRoles extends DbRowProcessor {
        private final ListRoles listRoles_;

        public ListDatabaseRoles(ListRoles listRoles) {
            listRoles_ = listRoles;
        }

        public boolean processRow(ResultSet resultSet)
        throws SQLException {
            return listRoles_.foundRole(resultSet.getString("name"));
        }
    }

    protected static class ListDatabaseUsers extends DbRowProcessor {
        private final ListUsers listUsers_;

        public ListDatabaseUsers(ListUsers listUsers) {
            listUsers_ = listUsers;
        }

        public boolean processRow(ResultSet resultSet)
        throws SQLException {
            return listUsers_.foundUser(resultSet.getLong("userId"), resultSet.getString("login"), resultSet.getString("passwd"));
        }
    }

    // without an encryptor, a stored adaptive password that let somebody
    // in, which an unknown login is hashed against
    private volatile String storedAdaptive_ = null;

    /**
     * Forgets the stored password that a login which doesn't exist is
     * hashed against when no encryptor is set, for when the users are
     * removed.
     *
     * @since 1.11.0
     */
    protected void forgetStoredAdaptive() {
        storedAdaptive_ = null;
    }

    /**
     * Indicates whether a password is the hash that's already stored for a
     * user. It isn't hashed again then, also when it was made by another
     * encryptor than the current one.
     *
     * @param login    the login of the user
     * @param password the password to check
     * @return {@code true} when it's the hash that's stored; or
     * <p>{@code false} otherwise
     * @throws CredentialsManagerException when an error occurred
     * @since 1.11.0
     */
    protected boolean isStoredHash(String login, String password)
    throws CredentialsManagerException {
        if (null == UnknownLogin.encryptorOf(password)) {
            return false;
        }
        var stored = getAttributes(login);
        return stored != null && UnknownLogin.isStoredHash(password, stored.getPassword());
    }

    private void hashInVain(String password) {
        var encryptor = passwordEncryptor_;
        if (UnknownLogin.isAdaptive(encryptor)) {
            UnknownLogin.hashWith(encryptor, password);
        } else {
            UnknownLogin.hashAgainst(storedAdaptive_, password);
        }
    }
}
