/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers;

import rife.authentication.AuthToken;
import rife.authentication.ListTokens;
import rife.authentication.TokenManager;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.exceptions.TokenManagerException;
import rife.authentication.tokenmanagers.exceptions.*;
import rife.config.RifeConfig;
import rife.database.Datasource;
import rife.database.DbPreparedStatement;
import rife.database.DbQueryManager;
import rife.database.DbRowProcessor;
import rife.database.exceptions.DatabaseException;
import rife.database.queries.CreateTable;
import rife.database.queries.Delete;
import rife.database.queries.DropTable;
import rife.database.queries.Insert;
import rife.database.queries.Select;
import rife.database.queries.Update;
import rife.tools.ExceptionUtils;
import rife.tools.UniqueIDGenerator;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps tokens in a database.
 * <p>Only a hash of each token is stored, so tokens can't be read from a copy
 * of the database.
 * <p>Use {@link DatabaseTokensFactory} to obtain an instance, and call
 * {@link #install} once to create the table.
 *
 * @see DatabaseTokensFactory
 * @since 1.11.0
 */
public abstract class DatabaseTokens extends DbQueryManager implements TokenManager {
    private volatile int tokenPurgeFrequency_ = RifeConfig.authentication().getTokenPurgeFrequency();
    private volatile int tokenPurgeScale_ = RifeConfig.authentication().getTokenPurgeScale();

    protected DatabaseTokens(Datasource datasource) {
        super(datasource);
    }

    /**
     * Retrieves how often the expired tokens are purged when one is created.
     *
     * @return the number of times out of the purge scale
     * @see #getTokenPurgeScale()
     * @since 1.11.0
     */
    public int getTokenPurgeFrequency() {
        return tokenPurgeFrequency_;
    }

    /**
     * Sets how often the expired tokens are purged when one is created.
     *
     * @param frequency the number of times out of the purge scale, 0 to never
     *                  purge
     * @see #setTokenPurgeScale(int)
     * @since 1.11.0
     */
    public void setTokenPurgeFrequency(int frequency) {
        tokenPurgeFrequency_ = frequency;
    }

    /**
     * Retrieves the scale of the purge frequency.
     *
     * @return the scale
     * @since 1.11.0
     */
    public int getTokenPurgeScale() {
        return tokenPurgeScale_;
    }

    /**
     * Sets the scale of the purge frequency.
     *
     * @param scale the scale
     * @since 1.11.0
     */
    public void setTokenPurgeScale(int scale) {
        if (scale <= 0) throw new IllegalArgumentException("scale has to be bigger than 0.");

        tokenPurgeScale_ = scale;
    }

    private void purgeSometimes() {
        if (ThreadLocalRandom.current().nextInt(tokenPurgeScale_) < tokenPurgeFrequency_) {
            purgeTokens();
        }
    }

    /**
     * Creates the table that stores the tokens.
     *
     * @return {@code true} when the table was created or already exists
     * @throws TokenManagerException when an unexpected error occurred
     * @since 1.11.0
     */
    public abstract boolean install()
    throws TokenManagerException;

    /**
     * Removes the table that stores the tokens, together with all the tokens.
     *
     * @return {@code true} when the table was removed
     * @throws TokenManagerException when an error occurred, also when the
     *                               table doesn't exist
     * @since 1.11.0
     */
    public abstract boolean remove()
    throws TokenManagerException;

    protected boolean _install(CreateTable createToken, String createTokenHashIndex) {
        assert createToken != null;
        assert createTokenHashIndex != null;

        try {
            executeUpdate(createToken);
            executeUpdate(createTokenHashIndex);
        } catch (DatabaseException e) {
            var trace = ExceptionUtils.getExceptionStackTrace(e);
            // the second one is Oracle's
            if (!trace.contains("already exists") && !trace.contains("ORA-00955")) {
                throw new InstallTokensErrorException(e);
            }
        }

        return true;
    }

    protected boolean _remove(DropTable removeToken, String removeTokenHashIndex) {
        assert removeToken != null;
        assert removeTokenHashIndex != null;

        try {
            executeUpdate(removeTokenHashIndex);
            executeUpdate(removeToken);
        } catch (DatabaseException e) {
            throw new RemoveTokensErrorException(e);
        }

        return true;
    }

    protected String _createToken(Insert createToken, RoleUserIdentity user, String name, Duration validity)
    throws TokenManagerException {
        assert createToken != null;

        TokenSupport.validate(user, name, validity);
        purgeSometimes();

        var token = TokenSupport.generate();
        var created = TokenSupport.now();
        var user_id = user.getAttributes().getUserId();
        try {
            executeUpdate(createToken, s -> {
                s.setString("tokenId", UniqueIDGenerator.generate().toString())
                    .setString("tokenHash", TokenSupport.hash(token))
                    .setLong("userId", user_id)
                    .setString("login", user.getLogin())
                    .setString("name", name)
                    .setLong("created", created.toEpochMilli());
                if (validity == null) {
                    s.setNull("expires", Types.BIGINT);
                } else {
                    s.setLong("expires", created.plus(validity).toEpochMilli());
                }
            });
        } catch (DatabaseException e) {
            throw new CreateTokenErrorException(user_id, e);
        }
        return token;
    }

    protected AuthToken _getToken(Select getToken, Update useToken, String token)
    throws TokenManagerException {
        assert getToken != null;
        assert useToken != null;

        if (null == token) {
            return null;
        }

        var processor = new ProcessToken();
        try {
            executeFetchFirst(getToken, processor, s -> s.setString("tokenHash", TokenSupport.hash(token)));
        } catch (DatabaseException e) {
            throw new GetTokenErrorException(e);
        }
        var found = processor.token_;
        if (found == null || TokenSupport.isExpired(found.expires())) {
            return null;
        }
        var now = TokenSupport.now();
        if (TokenSupport.isUseStored(found, now)) {
            return found;
        }
        try {
            executeUpdate(useToken, s -> s
                .setLong("lastUsed", now.toEpochMilli())
                .setString("tokenId", found.id()));
        } catch (DatabaseException e) {
            throw new GetTokenErrorException(e);
        }
        return TokenSupport.used(found, now);
    }

    protected boolean _eraseToken(Delete eraseToken, long userId, String tokenId)
    throws TokenManagerException {
        assert eraseToken != null;

        if (null == tokenId) {
            return false;
        }

        try {
            return 0 != executeUpdate(eraseToken, s -> s
                .setLong("userId", userId)
                .setString("tokenId", tokenId));
        } catch (DatabaseException e) {
            throw new EraseTokensErrorException(e);
        }
    }

    protected boolean _eraseUserTokens(Delete eraseUserTokens, long userId)
    throws TokenManagerException {
        assert eraseUserTokens != null;

        try {
            return 0 != executeUpdate(eraseUserTokens, s -> s.setLong("userId", userId));
        } catch (DatabaseException e) {
            throw new EraseTokensErrorException(e);
        }
    }

    protected boolean _listTokens(Select listTokens, long userId, ListTokens processor)
    throws TokenManagerException {
        assert listTokens != null;

        if (null == processor) throw new IllegalArgumentException("processor can't be null");

        // the processor runs after the connection is released, so that it can
        // use the database itself
        var found = new ArrayList<AuthToken>();
        try {
            executeFetchAll(listTokens, new DbRowProcessor() {
                public boolean processRow(ResultSet resultSet)
                throws SQLException {
                    found.add(readToken(resultSet));
                    return true;
                }
            }, s -> s.setLong("userId", userId));
        } catch (DatabaseException e) {
            throw new ListTokensErrorException(userId, e);
        }
        for (var token : found) {
            if (!processor.foundToken(token)) {
                break;
            }
        }
        return !found.isEmpty();
    }

    protected void _eraseAllTokens(Delete eraseAllTokens)
    throws TokenManagerException {
        assert eraseAllTokens != null;

        try {
            executeUpdate(eraseAllTokens);
        } catch (DatabaseException e) {
            throw new EraseTokensErrorException(e);
        }
    }

    protected void _purgeTokens(Delete purgeTokens)
    throws TokenManagerException {
        assert purgeTokens != null;

        try {
            executeUpdate(purgeTokens, s -> s.setLong("expires", System.currentTimeMillis()));
        } catch (DatabaseException e) {
            throw new PurgeTokensErrorException(e);
        }
    }

    private static AuthToken readToken(ResultSet resultSet)
    throws SQLException {
        var expires = resultSet.getLong("expires");
        var never = resultSet.wasNull();
        var last_used = resultSet.getLong("lastUsed");
        var unused = resultSet.wasNull();
        return new AuthToken(
            resultSet.getString("tokenId"),
            resultSet.getLong("userId"),
            resultSet.getString("login"),
            resultSet.getString("name"),
            Instant.ofEpochMilli(resultSet.getLong("created")),
            never ? null : Instant.ofEpochMilli(expires),
            unused ? null : Instant.ofEpochMilli(last_used));
    }

    private static class ProcessToken extends DbRowProcessor {
        private AuthToken token_ = null;

        public boolean processRow(ResultSet resultSet)
        throws SQLException {
            token_ = readToken(resultSet);
            return true;
        }
    }
}
