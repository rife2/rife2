/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.authentication.tokenmanagers.databasedrivers;

import rife.config.RifeConfig;
import rife.database.Datasource;

public class com_mysql_cj_jdbc_Driver extends generic {
    public com_mysql_cj_jdbc_Driver(Datasource datasource) {
        super(datasource);

        removeTokenHashIndex_ = "DROP INDEX " + RifeConfig.authentication().getTableToken() + "_hash_IDX ON " + RifeConfig.authentication().getTableToken();
    }
}
