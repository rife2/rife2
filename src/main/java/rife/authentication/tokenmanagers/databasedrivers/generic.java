/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers.databasedrivers;

import rife.authentication.AuthToken;
import rife.authentication.ListTokens;
import rife.authentication.TokenManager;
import rife.authentication.credentialsmanagers.RoleUserIdentity;
import rife.authentication.exceptions.TokenManagerException;
import rife.authentication.tokenmanagers.DatabaseTokens;
import rife.config.RifeConfig;
import rife.database.Datasource;
import rife.database.queries.CreateTable;
import rife.database.queries.Delete;
import rife.database.queries.DropTable;
import rife.database.queries.Insert;
import rife.database.queries.Select;
import rife.database.queries.Update;

import java.time.Duration;

public class generic extends DatabaseTokens {
    protected CreateTable createTokenTable_;
    protected String createTokenHashIndex_;
    protected DropTable removeTokenTable_;
    protected String removeTokenHashIndex_;
    protected Insert createToken_;
    protected Select getToken_;
    protected Update useToken_;
    protected Delete eraseToken_;
    protected Delete eraseUserTokens_;
    protected Select listTokens_;
    protected Delete eraseAllTokens_;
    protected Delete purgeTokens_;

    public generic(Datasource datasource) {
        super(datasource);

        var table = RifeConfig.authentication().getTableToken();
        createTokenTable_ = new CreateTable(getDatasource())
            .table(table)
            .column("tokenId", String.class, 40, CreateTable.NOTNULL)
            .column("tokenHash", String.class, 64, CreateTable.NOTNULL)
            .column("userId", long.class, CreateTable.NOTNULL)
            .column("login", String.class, RifeConfig.authentication().getLoginMaximumLength(), CreateTable.NOTNULL)
            .column("name", String.class, TokenManager.MAX_NAME_LENGTH, CreateTable.NOTNULL)
            .column("created", long.class, CreateTable.NOTNULL)
            .column("expires", long.class)
            .column("lastUsed", long.class)
            .primaryKey(table.toUpperCase() + "_PK", "tokenId");

        createTokenHashIndex_ = "CREATE UNIQUE INDEX " + table + "_hash_IDX ON " + table + " (tokenHash)";

        removeTokenTable_ = new DropTable(getDatasource())
            .table(table);

        removeTokenHashIndex_ = "DROP INDEX " + table + "_hash_IDX";

        createToken_ = new Insert(getDatasource())
            .into(table)
            .fieldParameter("tokenId")
            .fieldParameter("tokenHash")
            .fieldParameter("userId")
            .fieldParameter("login")
            .fieldParameter("name")
            .fieldParameter("created")
            .fieldParameter("expires");

        getToken_ = selectToken(table)
            .whereParameter("tokenHash", "=");

        useToken_ = new Update(getDatasource())
            .table(table)
            .fieldParameter("lastUsed")
            .whereParameter("tokenId", "=");

        eraseToken_ = new Delete(getDatasource())
            .from(table)
            .whereParameter("userId", "=")
            .whereParameterAnd("tokenId", "=");

        eraseUserTokens_ = new Delete(getDatasource())
            .from(table)
            .whereParameter("userId", "=");

        listTokens_ = selectToken(table)
            .whereParameter("userId", "=")
            .orderBy("created")
            .orderBy("tokenId");

        eraseAllTokens_ = new Delete(getDatasource())
            .from(table);

        // a token that never expires has no value, which isn't less than anything
        purgeTokens_ = new Delete(getDatasource())
            .from(table)
            .whereParameter("expires", "<=");
    }

    private Select selectToken(String table) {
        return new Select(getDatasource())
            .field("tokenId")
            .field("userId")
            .field("login")
            .field("name")
            .field("created")
            .field("expires")
            .field("lastUsed")
            .from(table);
    }

    public boolean install()
    throws TokenManagerException {
        return _install(createTokenTable_, createTokenHashIndex_);
    }

    public boolean remove()
    throws TokenManagerException {
        return _remove(removeTokenTable_, removeTokenHashIndex_);
    }

    public String createToken(RoleUserIdentity user, String name, Duration validity)
    throws TokenManagerException {
        return _createToken(createToken_, user, name, validity);
    }

    public AuthToken getToken(String token)
    throws TokenManagerException {
        return _getToken(getToken_, useToken_, token);
    }

    public boolean eraseToken(long userId, String tokenId)
    throws TokenManagerException {
        return _eraseToken(eraseToken_, userId, tokenId);
    }

    public boolean eraseUserTokens(long userId)
    throws TokenManagerException {
        return _eraseUserTokens(eraseUserTokens_, userId);
    }

    public boolean listTokens(long userId, ListTokens processor)
    throws TokenManagerException {
        return _listTokens(listTokens_, userId, processor);
    }

    public void eraseAllTokens()
    throws TokenManagerException {
        _eraseAllTokens(eraseAllTokens_);
    }

    public void purgeTokens()
    throws TokenManagerException {
        _purgeTokens(purgeTokens_);
    }
}
