/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.database;

import rife.database.queries.ReadQueryString;

import java.io.PrintWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * A data source over a JDBC url that has another thread query the same
 * datasource while a JDBC method of a given name runs, so that a test can
 * tell whether that thread was lent the connection the method runs on.
 */
public class WatchedDataSource implements javax.sql.DataSource {
    private final String url_;
    private final String user_;
    private final String password_;
    private final String method_;
    private final AtomicBoolean armed_ = new AtomicBoolean();
    private volatile Thread watched_;
    private volatile Datasource datasource_;
    private volatile boolean checked_ = false;
    private volatile Throwable otherQuery_;

    public WatchedDataSource(Datasource real, String method) {
        url_ = real.getUrl();
        user_ = real.getUser();
        password_ = real.getPassword();
        method_ = method;
    }

    // a pool of one connection, so that the other thread can only be lent
    // the one that the watched method runs on
    public Datasource datasource(String driver) {
        datasource_ = new Datasource(this, driver, user_, password_, 1);
        datasource_.setPoolWaitTimeout(300);
        return datasource_;
    }

    // runs the work while another thread holds the only connection of the
    // pool, with the work's thread interrupted, so that its wait for the pool
    // ends at once; the interrupt is cleared afterwards
    public static void interruptedWhileTheOnlyConnectionIsHeld(Datasource single, Runnable work) {
        var holding = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var holder = new Thread(() -> new DbQueryManager(single).reserveConnection(new DbConnectionUser<Object, Object>() {
            public Object useConnection(DbConnection connection) {
                holding.countDown();
                try {
                    release.await(10, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
                return null;
            }
        }));
        holder.setDaemon(true);
        holder.start();
        try {
            if (!holding.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("the connection wasn't held");
            }
            Thread.currentThread().interrupt();
            work.run();
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            Thread.interrupted();
            release.countDown();
            try {
                holder.join(5_000);
            } catch (InterruptedException ignored) {
            }
        }
    }

    public void arm() {
        checked_ = false;
        otherQuery_ = null;
        watched_ = Thread.currentThread();
        armed_.set(true);
    }

    public boolean isChecked() {
        return checked_;
    }

    public Throwable getOtherQuery() {
        return otherQuery_;
    }

    private void check() {
        var other = new Thread(() -> {
            try {
                new DbQueryManager(datasource_).executeHasResultRows(new ReadQueryString("SELECT 1"));
            } catch (Throwable e) {
                otherQuery_ = e;
            }
        });
        other.start();
        try {
            other.join(5_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        checked_ = true;
    }

    private Object wrap(Object target, Class<?> type) {
        return Proxy.newProxyInstance(WatchedDataSource.class.getClassLoader(), new Class<?>[]{type}, (proxy, method, arguments) -> {
            if (method.getName().equals(method_) &&
                Thread.currentThread() == watched_ &&
                armed_.compareAndSet(true, false)) {
                check();
            }
            try {
                var result = method.invoke(target, arguments);
                var returned = method.getReturnType();
                if (result != null &&
                    (returned == Connection.class || returned == Statement.class ||
                     returned == PreparedStatement.class || returned == DatabaseMetaData.class)) {
                    return wrap(result, returned);
                }
                return result;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    public Connection getConnection()
    throws SQLException {
        return (Connection) wrap(DriverManager.getConnection(url_, user_, password_), Connection.class);
    }

    public Connection getConnection(String user, String password)
    throws SQLException {
        return getConnection();
    }

    public PrintWriter getLogWriter() {
        return null;
    }

    public void setLogWriter(PrintWriter out) {
    }

    public void setLoginTimeout(int seconds) {
    }

    public int getLoginTimeout() {
        return 0;
    }

    public Logger getParentLogger() {
        return Logger.getGlobal();
    }

    public <T> T unwrap(Class<T> type) {
        return null;
    }

    public boolean isWrapperFor(Class<?> type) {
        return false;
    }
}
