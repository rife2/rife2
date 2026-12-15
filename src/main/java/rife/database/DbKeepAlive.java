/*
 * Copyright 2001-2023 Steven Grimm (koreth[remove] at midwinter dot com)
 * Erik C. Thauvin (https://erik.thauvin.net/)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.database;

import rife.database.exceptions.ConnectionOpenErrorException;
import rife.database.exceptions.ConnectionWaitTimeoutException;
import rife.database.exceptions.DbQueryException;
import rife.database.queries.ReadQueryString;
import rife.scheduler.Executor;
import rife.scheduler.Task;

/**
 * Periodic probe job to keep connections non-idle and probe for dead ones.
 * This is useful for MySQL/MariaDB, which close connections after a
 * period of inactivity.
 *
 * <p>This should be run using a scheduler. For example, to
 * probe a datasource once an hour:
 *
 * <pre>
 * var keepAlive = new DbKeepAlive(datasource);
 * scheduler.addExecutor(keepAlive);
 * scheduler.addTask(keepAlive.createTask().frequency(Frequency.HOURLY));
 * </pre>
 *
 * <p>There is one optional parameter.
 * <dl>
 * <dt><code>query</code></td>
 * <dd>The dummy query to send. If not specified, the default is
 * "select 1".</dd>
 * </dl>
 *
 * @author Steven Grimm (koreth[remove] at midwinter dot com)
 * @author <a href="https://erik.thauvin.net/">Erik C. Thauvin</a>
 * @since 1.6.2
 */
public class DbKeepAlive extends Executor {
    private final Datasource datasource_;

    public DbKeepAlive(Datasource datasource) {
        super();
        datasource_ = datasource;
    }

    @Override
    public boolean executeTask(Task task) {
        var query = task.getTaskOptionValue("query");
        if (null == query) {
            query = "select 1";
        }

        /*
         * Runs a dummy statement on each connection that's open in the pool,
         * to keep it from going idle.
         *
         * This relies on the fact that ConnectionPool hands out the free
         * connection that was used longest ago, so fetching one as many
         * times as the pool is large reaches all of them.
         *
         * A connection that another thread is using isn't idle and doesn't
         * need to be probed, so when they're all in use the probing ends. It
         * also ends when the database refuses a new connection, since the
         * other probes would only try again.
         * A connection that turns out dead is cleaned up and the probing
         * goes on with the others, the first error is reported afterwards.
         *
         * The probe goes through a DbQueryManager, so that the
         * connection is kept from the other threads while it runs.
         */
        var manager = new DbQueryManager(datasource_);
        var probe = new ReadQueryString(query);
        Exception first_error = null;
        for (int i = 0; i < datasource_.getPoolSize(); i++) {
            try {
                manager.executeHasResultRows(probe);
            } catch (Exception e) {
                if (isCause(e, ConnectionWaitTimeoutException.class)) {
                    break;
                }
                if (null == first_error) {
                    first_error = e;
                }
                if (isCause(e, ConnectionOpenErrorException.class)) {
                    break;
                }
            }
        }
        if (first_error != null) {
            throw new DbQueryException("Can't probe Database connection", first_error);
        }
        return true;
    }

    private static boolean isCause(Throwable e, Class<? extends Throwable> type) {
        for (var cause = e; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }
}
