/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers;

import rife.database.Datasource;
import rife.database.DbQueryManagerCache;
import rife.database.DbQueryManagerFactory;

/**
 * Factory for {@code DatabaseTokens} instances.
 *
 * @since 1.11.0
 */
public class DatabaseTokensFactory extends DbQueryManagerFactory {
    /**
     * The package name where the token managers will be looked for.
     *
     * @since 1.11.0
     */
    public static final String MANAGER_PACKAGE_NAME = DatabaseTokensFactory.class.getPackage().getName() + ".databasedrivers.";

    private static final DbQueryManagerCache cache_ = new DbQueryManagerCache();

    /**
     * Return an instance of {@code DatabaseTokens} for the provided datasource.
     *
     * @param datasource the datasource that will be used for token management
     * @return the requested {@code DatabaseTokens} instance
     * @since 1.11.0
     */
    public static DatabaseTokens instance(Datasource datasource) {
        return (DatabaseTokens) instance(MANAGER_PACKAGE_NAME, cache_, datasource);
    }
}
