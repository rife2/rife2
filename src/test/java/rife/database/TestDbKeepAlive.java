/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.database;

import org.junit.jupiter.api.Test;
import rife.scheduler.Frequency;
import rife.scheduler.Scheduler;
import rife.scheduler.Task;
import rife.scheduler.TaskOption;
import rife.scheduler.taskmanagers.MemoryTasks;
import rife.scheduler.taskoptionmanagers.MemoryTaskOptions;

import rife.database.exceptions.DbQueryException;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

public class TestDbKeepAlive {
    private static Datasource probed_;
    private static final AtomicBoolean HANDED_OUT = new AtomicBoolean();
    private static final AtomicInteger PROBES = new AtomicInteger();

    // runs inside the probe's query, while its connection is in use
    public static int pause()
    throws InterruptedException {
        PROBES.incrementAndGet();
        var other = new Thread(() -> probed_.getConnection());
        other.setDaemon(true);
        other.start();
        other.join(200);
        HANDED_OUT.set(!other.isAlive());
        return 1;
    }

    @Test
    void testTheProbedConnectionIsntHandedToAnotherThread() {
        var datasource = new Datasource(TestDatasources.H2.getDriver(), TestDatasources.H2.getUrl(),
            TestDatasources.H2.getUser(), TestDatasources.H2.getPassword(), 1);
        probed_ = datasource;
        HANDED_OUT.set(false);
        PROBES.set(0);
        var manager = new DbQueryManager(datasource);
        manager.executeUpdate("CREATE ALIAS IF NOT EXISTS KEEPALIVE_PAUSE FOR \"rife.database.TestDbKeepAlive.pause\"");
        try {
            var scheduler = new Scheduler(new MemoryTasks(), new MemoryTaskOptions());
            var task = new Task().type("keepalive").frequency(Frequency.MINUTELY);
            var id = scheduler.getTaskManager().addTask(task);
            var option = new TaskOption();
            option.setTaskId(id);
            option.setName("query");
            option.setValue("SELECT KEEPALIVE_PAUSE()");
            scheduler.getTaskOptionManager().addTaskOption(option);

            assertTrue(new DbKeepAlive(datasource).executeTask(scheduler.getTaskManager().getTask(id)));
            assertEquals(datasource.getPoolSize(), PROBES.get());
            assertFalse(HANDED_OUT.get(), "another thread was given the connection that was being probed");
        } finally {
            manager.executeUpdate("DROP ALIAS IF EXISTS KEEPALIVE_PAUSE");
            datasource.getPool().cleanup();
        }
    }

    // an H2 data source that keeps the JDBC connections it opened, so that a
    // test can close them like a database that drops idle connections
    private static class Tracking implements javax.sql.DataSource {
        private final String url_;
        final java.util.List<java.sql.Connection> opened_ = new java.util.concurrent.CopyOnWriteArrayList<>();
        final AtomicInteger attempts_ = new AtomicInteger();
        volatile boolean refuse_ = false;

        Tracking(String name) {
            url_ = "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1";
        }

        public java.sql.Connection getConnection() throws java.sql.SQLException {
            attempts_.incrementAndGet();
            if (refuse_) {
                throw new java.sql.SQLException("The database refuses new connections.", "08004");
            }
            var connection = new org.h2.Driver().connect(url_, new java.util.Properties());
            opened_.add(connection);
            return connection;
        }

        public java.sql.Connection getConnection(String user, String password) throws java.sql.SQLException {
            return getConnection();
        }

        public java.io.PrintWriter getLogWriter() {
            return null;
        }

        public void setLogWriter(java.io.PrintWriter out) {
        }

        public void setLoginTimeout(int seconds) {
        }

        public int getLoginTimeout() {
            return 0;
        }

        public java.util.logging.Logger getParentLogger() {
            return java.util.logging.Logger.getGlobal();
        }

        public <T> T unwrap(Class<T> type) {
            return null;
        }

        public boolean isWrapperFor(Class<?> type) {
            return false;
        }
    }

    private static Task keepAliveTask() {
        var scheduler = new Scheduler(new MemoryTasks(), new MemoryTaskOptions());
        var id = scheduler.getTaskManager().addTask(new Task().type("keepalive").frequency(Frequency.MINUTELY));
        return scheduler.getTaskManager().getTask(id);
    }

    // every thread is lent a connection of its own at the same moment
    private static java.util.List<Throwable> queryOnEveryConnectionAtOnce(Datasource datasource)
    throws InterruptedException {
        var size = datasource.getPoolSize();
        var all_holding = new java.util.concurrent.CountDownLatch(size);
        var errors = new java.util.concurrent.CopyOnWriteArrayList<Throwable>();
        var threads = new java.util.ArrayList<Thread>();
        for (var i = 0; i < size; i++) {
            var thread = new Thread(() -> {
                try {
                    new DbQueryManager(datasource).reserveConnection(new DbConnectionUser<Object, Object>() {
                        public Object useConnection(DbConnection connection) {
                            all_holding.countDown();
                            try {
                                all_holding.await(5, java.util.concurrent.TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                throw new RuntimeException(e);
                            }
                            return new DbQueryManager(datasource).executeHasResultRows(new rife.database.queries.ReadQueryString("select 1"));
                        }
                    });
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
            thread.setDaemon(true);
            threads.add(thread);
            thread.start();
        }
        for (var thread : threads) {
            thread.join(10_000);
        }
        return errors;
    }

    @Test
    void testTheProbeGoesOnPastADeadConnection()
    throws Exception {
        var tracking = new Tracking("keepalivedead");
        var datasource = new Datasource(tracking, "org.h2.Driver", "sa", "", 3);
        try {
            assertEquals(java.util.List.of(), queryOnEveryConnectionAtOnce(datasource));
            assertEquals(3, tracking.opened_.size());

            // the database dropped two of the idle connections
            tracking.opened_.get(0).close();
            tracking.opened_.get(1).close();

            assertThrows(DbQueryException.class, () -> new DbKeepAlive(datasource).executeTask(keepAliveTask()));
            assertEquals(java.util.List.of(), queryOnEveryConnectionAtOnce(datasource));
        } finally {
            datasource.getPool().cleanup();
        }
    }

    @Test
    void testTheProbeEndsWhenEveryConnectionIsInUse()
    throws Exception {
        var tracking = new Tracking("keepalivebusy");
        var datasource = new Datasource(tracking, "org.h2.Driver", "sa", "", 1);
        datasource.setPoolWaitTimeout(300);
        var holding = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var holder = new Thread(() -> new DbQueryManager(datasource).reserveConnection(new DbConnectionUser<Object, Object>() {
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
            assertTrue(holding.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(new DbKeepAlive(datasource).executeTask(keepAliveTask()));
        } finally {
            release.countDown();
            holder.join(5_000);
            datasource.getPool().cleanup();
        }
    }

    @Test
    void testTheProbeEndsWhenTheDatabaseRefusesConnections() {
        var tracking = new Tracking("keepaliverefused");
        var datasource = new Datasource(tracking, "org.h2.Driver", "sa", "", 3);
        tracking.refuse_ = true;
        try {
            assertThrows(DbQueryException.class, () -> new DbKeepAlive(datasource).executeTask(keepAliveTask()));
            assertEquals(1, tracking.attempts_.get());
        } finally {
            tracking.refuse_ = false;
            datasource.getPool().cleanup();
        }
    }
}
