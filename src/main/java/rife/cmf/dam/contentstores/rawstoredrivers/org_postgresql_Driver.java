/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.cmf.dam.contentstores.rawstoredrivers;

import rife.cmf.dam.ContentDataUser;
import rife.cmf.dam.ContentDataUserWithoutResult;
import rife.cmf.dam.contentstores.exceptions.UseContentDataErrorException;
import rife.cmf.dam.exceptions.ContentManagerException;
import rife.database.Datasource;
import rife.database.exceptions.DatabaseException;
import rife.database.queries.Select;
import rife.engine.Context;

public class org_postgresql_Driver extends generic {
    public org_postgresql_Driver(Datasource datasource) {
        super(datasource);
    }

    protected void _useContentData(final Select retrieveContentChunks, final int id, final ContentDataUserWithoutResult user)
    throws ContentManagerException {
        try {
            inTransaction(() -> super._useContentData(retrieveContentChunks, id, user));
        } catch (DatabaseException e) {
            throw new UseContentDataErrorException(id, e);
        }
    }

    protected <ResultType> ResultType _useContentDataResult(final Select retrieveContentChunks, final int id, final ContentDataUser<ResultType> user)
    throws ContentManagerException {
        try {
            return inTransaction(() -> super._useContentDataResult(retrieveContentChunks, id, user));
        } catch (DatabaseException e) {
            throw new UseContentDataErrorException(id, e);
        }
    }

    protected void _serveContentData(final Select retrieveContentChunks, final Context context, final int id, final long start, final long end)
    throws ContentManagerException {
        inTransaction(() -> super._serveContentData(retrieveContentChunks, context, id, start, end));
    }
}
