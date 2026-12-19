/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.scheduler.schedulermanagers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ArgumentsSource;
import rife.config.RifeConfig;
import rife.database.Datasource;
import rife.database.DbQueryManager;
import rife.database.DbRowProcessor;
import rife.database.queries.ReadQueryString;
import rife.database.TestDatasources;
import rife.scheduler.Executor;
import rife.scheduler.Frequency;
import rife.scheduler.Scheduler;
import rife.scheduler.Task;
import rife.scheduler.TaskManager;
import rife.scheduler.TestRetryExecutor;
import rife.scheduler.TestTasktypes;
import rife.scheduler.exceptions.SchedulerManagerException;
import rife.scheduler.exceptions.TaskManagerException;
import rife.tools.ExceptionUtils;
import rife.tools.Localization;

import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static rife.scheduler.SchedulerTesting.stopAndAwait;

public class TestDatabaseScheduler {
    // the logging keeps its loggers only weakly, so a handler added to one
    // that nothing else holds is lost with it at the next collection
    private static final java.util.logging.Logger SCHEDULER_LOGGER = java.util.logging.Logger.getLogger("rife.scheduler");

    public void setup(Datasource datasource) {
        var scheduler_manager = DatabaseSchedulingFactory.instance(datasource);
        try {
            scheduler_manager.install();
        } catch (SchedulerManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        }
    }

    public void tearDown(Datasource datasource) {
        var scheduler_manager = DatabaseSchedulingFactory.instance(datasource);
        try {
            scheduler_manager.remove();
        } catch (SchedulerManagerException e) {
            fail(ExceptionUtils.getExceptionStackTrace(e));
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testInstantiateScheduler(Datasource datasource) {
        setup(datasource);

        try {
            var scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
            assertNotNull(scheduler);
        } finally {
            tearDown(datasource);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testStartStopScheduler(Datasource datasource)
    throws Exception {
        setup(datasource);

        var scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
        try {
            scheduler.start();
            stopAndAwait(scheduler);
        } finally {
            tearDown(datasource);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testAddExecutor(Datasource datasource) {
        setup(datasource);
        try {
            var scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
            Executor executor = new TestExecutor();

            assertNull(scheduler.getExecutor(executor.getHandledTaskType()));
            scheduler.addExecutor(executor);
            assertEquals(executor, scheduler.getExecutor(executor.getHandledTaskType()));
            assertTrue(scheduler.removeExecutor(executor));
        } finally {
            tearDown(datasource);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testOneshotTaskExecution(Datasource datasource)
    throws Exception {
        setup(datasource);

        var sleep_time = 2 * 1000;
        var scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
        var executor = new TestExecutor();
        var taskmanager = scheduler.getTaskManager();
        var task = executor.createTask();

        task.setPlanned(System.currentTimeMillis());
        task.setFrequency(null);
        task.setBusy(false);

        scheduler.addExecutor(executor);
        scheduler.setSleepTime(sleep_time);
        task.setId(taskmanager.addTask(task));
        task = taskmanager.getTask(task.getId());

        try {
            scheduler.start();
            Thread.sleep(sleep_time * 2);
            stopAndAwait(scheduler);

            var executed_tasks = executor.getExecutedTasks();
            assertEquals(1, executed_tasks.size());
            var executed_task = executed_tasks.iterator().next();
            assertEquals(task, executed_task);
            assertSame(executed_task.getTaskManager(), taskmanager);
        } finally {
            tearDown(datasource);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testRepeatingTaskExecution(Datasource datasource)
    throws Exception {
        setup(datasource);

        var scheduler_sleep_time = 10 * 1000;                // 10 seconds
        var task_frequency = 20 * 1000;                      // 20 seconds
        var thread_sleep_time = scheduler_sleep_time * 3;    // 30 seconds
        var scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
        var executor = new TestExecutor();
        var taskmanager = scheduler.getTaskManager();
        var task = executor.createTask();

        // set back a while in the past to test the catch-up rescheduling
        task.setPlanned(System.currentTimeMillis() - (scheduler_sleep_time * 10));
        task.setFrequency(Frequency.MINUTELY);
        task.setBusy(false);

        scheduler.setSleepTime(scheduler_sleep_time);

        scheduler.addExecutor(executor);

        task.setId(taskmanager.addTask(task));
        task = taskmanager.getTask(task.getId());

        try {
            scheduler.start();
            Thread.sleep(thread_sleep_time);

            var executed_tasks = executor.getExecutedTasks();
            var executed_tasks_size = executed_tasks.size();

            stopAndAwait(scheduler);

            // task frequency fits in the thread sleep time
            long number_of_executions = (thread_sleep_time / task_frequency) + 1;

//			System.out.println("\n"+mDatasource.getDriver()+"\n"+executor.getFirstExecution().getTime().getTime()+" : "+executor.getFirstExecution().getTime().toGMTString()+"\n"+now.getTime()+" : "+now.toGMTString()+"\ntask_frequency = "+task_frequency+"\nnumber_of_executions = "+number_of_executions+"\nexecuted_tasks_size = "+executed_tasks_size);
            var now = new Date();
            assertTrue(number_of_executions == executed_tasks_size || number_of_executions == executed_tasks_size + 1, "\nFAILED " + datasource.getDriver() + " \n" + executor.getFirstExecution().getTime().getTime() + " : " + executor.getFirstExecution().getTime().toGMTString() + "\n" + now.getTime() + " : " + now.toGMTString() + "\ntask_frequency = " + task_frequency + "\nnumber_of_executions = " + number_of_executions + "\nexecuted_tasks_size = " + executed_tasks_size);
            for (var executed_task : executed_tasks) {
                assertEquals(task.getId(), executed_task.getId());
                assertEquals(task.getType(), executed_task.getType());
                assertEquals(task.getFrequency(), executed_task.getFrequency());
                assertTrue(task.getPlanned() <= executed_task.getPlanned());
                assertSame(executed_task.getTaskManager(), taskmanager);
            }

            taskmanager.removeTask(task.getId());
        } finally {
            tearDown(datasource);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testRetriedTaskStartedOnceWhileDeactivating(Datasource datasource)
    throws Exception {
        setup(datasource);

        try {
            var database_scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
            var taskmanager = new SlowDeactivationTasks(database_scheduler.getTaskManager());
            var scheduler = new Scheduler(taskmanager, database_scheduler.getTaskOptionManager());
            var executions = new AtomicInteger();
            var executor = new Executor() {
                public boolean executeTask(Task task) {
                    if (executions.incrementAndGet() == 1) {
                        return false;
                    }
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return true;
                }

                protected long getRescheduleDelay() {
                    return 100;
                }
            };
            scheduler.addExecutor(executor);
            scheduler.setSleepTime(50);
            var id = taskmanager.addTask(executor.createTask().planned(System.currentTimeMillis()));

            scheduler.start();
            try {
                var deadline = System.currentTimeMillis() + 3000;
                while (taskmanager.getTask(id) != null &&
                       System.currentTimeMillis() < deadline) {
                    Thread.sleep(10);
                }
                assertNull(taskmanager.getTask(id));
                assertEquals(2, executions.get());
            } finally {
                stopAndAwait(scheduler);
            }
        } finally {
            tearDown(datasource);
        }
    }

    // widens the window between a failed execution's reschedule and its deactivation
    private record SlowDeactivationTasks(TaskManager delegate) implements TaskManager {
        public void setScheduler(Scheduler scheduler) { delegate.setScheduler(scheduler); }
        public Scheduler getScheduler() { return delegate.getScheduler(); }
        public int addTask(Task task) throws TaskManagerException { return delegate.addTask(task); }
        public boolean updateTask(Task task) throws TaskManagerException { return delegate.updateTask(task); }
        public Task getTask(int id) throws TaskManagerException { return delegate.getTask(id); }
        public boolean removeTask(int id) throws TaskManagerException { return delegate.removeTask(id); }
        public Collection<Task> getAllTasks() throws TaskManagerException { return delegate.getAllTasks(); }
        public Collection<Task> getTasksToProcess() throws TaskManagerException { return delegate.getTasksToProcess(); }
        public Collection<Task> getScheduledTasks() throws TaskManagerException { return delegate.getScheduledTasks(); }
        public boolean rescheduleTask(Task task, long planned, Frequency frequency) throws TaskManagerException { return delegate.rescheduleTask(task, planned, frequency); }
        public boolean activateTask(int id) throws TaskManagerException { return delegate.activateTask(id); }
        public boolean concludeTask(Task task) throws TaskManagerException { return delegate.concludeTask(task); }

        public boolean deactivateTask(int id)
        throws TaskManagerException {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return delegate.deactivateTask(id);
        }
    }

    // a database of its own for each test, since the schedulers are cached
    // by datasource
    private static Datasource singleConnection(String name) {
        var single = new Datasource("org.h2.Driver", "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1", "sa", "", 1);
        single.setPoolWaitTimeout(300);
        return single;
    }

    // keeps the only connection longer than a thread waits for it
    private static void holdTheOnlyConnection(Datasource single) {
        new DbQueryManager(single).executeFetchFirst(new ReadQueryString("SELECT 1"), new DbRowProcessor() {
            public boolean processRow(ResultSet resultSet) {
                try {
                    Thread.sleep(800);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
                return false;
            }
        });
    }

    @Test
    void testTheSchedulerGoesOnAfterThePoolStayedBusy()
    throws Exception {
        var single = singleConnection("schedulerpoolbusy");
        setup(single);
        try {
            var scheduler = DatabaseSchedulingFactory.instance(single).createScheduler();
            var executor = new TestRetryExecutor();
            scheduler.addExecutor(executor);
            scheduler.setSleepTime(50);
            scheduler.start();
            try {
                holdTheOnlyConnection(single);
                assertTrue(scheduler.isRunning());

                var task = executor.createTask();
                task.setPlanned(System.currentTimeMillis());
                scheduler.getTaskManager().addTask(task);
                executor.waitForExecutions(1);
                assertEquals(1, executor.getExecutions());
            } finally {
                if (scheduler.isRunning()) {
                    stopAndAwait(scheduler);
                }
            }
        } finally {
            tearDown(single);
            single.cleanup();
        }
    }

    @Test
    void testATaskIsConcludedAfterThePoolStayedBusyAtItsEnd()
    throws Exception {
        var single = singleConnection("taskpoolbusy");
        setup(single);
        try {
            var scheduler = DatabaseSchedulingFactory.instance(single).createScheduler();
            var executed = new java.util.concurrent.CountDownLatch(1);
            var holders = new java.util.concurrent.CopyOnWriteArrayList<Thread>();
            var executor = new Executor() {
                public boolean executeTask(Task task) {
                    var holding = new java.util.concurrent.CountDownLatch(1);
                    var holder = new Thread(() -> new DbQueryManager(single).executeFetchFirst(new ReadQueryString("SELECT 1"), new DbRowProcessor() {
                        public boolean processRow(ResultSet resultSet) {
                            holding.countDown();
                            try {
                                Thread.sleep(800);
                            } catch (InterruptedException e) {
                                throw new RuntimeException(e);
                            }
                            return false;
                        }
                    }));
                    holder.setDaemon(true);
                    holders.add(holder);
                    holder.start();
                    try {
                        assertTrue(holding.await(5, java.util.concurrent.TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        throw new RuntimeException(e);
                    }
                    executed.countDown();
                    return true;
                }

                public String getHandledTaskType() {
                    return "pool_busy_executor";
                }
            };
            scheduler.addExecutor(executor);
            scheduler.setSleepTime(50);
            var task = executor.createTask();
            task.setPlanned(System.currentTimeMillis());
            var id = scheduler.getTaskManager().addTask(task);
            scheduler.start();
            try {
                assertTrue(executed.await(5, java.util.concurrent.TimeUnit.SECONDS));
                for (var holder : holders) {
                    holder.join(5_000);
                }
                assertNull(TestRetryExecutor.waitForConclusion(scheduler.getTaskManager(), id));
            } finally {
                stopAndAwait(scheduler);
            }
        } finally {
            tearDown(single);
            single.cleanup();
        }
    }

    // a database error until the task table is moved back
    private static void moveTheTaskTable(Datasource datasource, boolean away) {
        var table = RifeConfig.scheduler().getTableTask();
        new DbQueryManager(datasource).executeUpdate(away ?
            "ALTER TABLE " + table + " RENAME TO " + table + "_away" :
            "ALTER TABLE " + table + "_away RENAME TO " + table);
    }

    private static Thread awaitThreadIn(String method, String waitingIn)
    throws InterruptedException {
        for (var i = 0; i < 500; i++) {
            for (var entry : Thread.getAllStackTraces().entrySet()) {
                var frames = java.util.Arrays.toString(entry.getValue());
                if (frames.contains(method) && frames.contains(waitingIn)) {
                    return entry.getKey();
                }
            }
            Thread.sleep(5);
        }
        fail("no thread waited in " + waitingIn + " from " + method);
        return null;
    }

    // the scheduler's log records of a level of warning or above
    private static java.util.logging.Handler captureWarnings(java.util.List<java.util.logging.LogRecord> records) {
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord record) {
                if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()) {
                    records.add(record);
                }
            }

            public void flush() {
            }

            public void close() {
            }
        };
        SCHEDULER_LOGGER.addHandler(handler);
        // a logger that isn't held would be collected here
        System.gc();
        return handler;
    }

    private static long withStackTrace(java.util.List<java.util.logging.LogRecord> records) {
        return records.stream().filter(record -> record.getMessage().contains("\tat ")).count();
    }

    @Test
    void testTheSchedulerGoesOnAfterADatabaseError()
    throws Exception {
        var single = singleConnection("schedulerdatabaseerror");
        setup(single);
        var moved = false;
        var warnings = new java.util.concurrent.CopyOnWriteArrayList<java.util.logging.LogRecord>();
        var handler = captureWarnings(warnings);
        try {
            var scheduler = DatabaseSchedulingFactory.instance(single).createScheduler();
            var executor = new TestRetryExecutor();
            scheduler.addExecutor(executor);
            scheduler.setSleepTime(50);
            scheduler.start();
            try {
                moveTheTaskTable(single, true);
                moved = true;
                // a slow machine can take longer than a few sleeps for the
                // second failed read
                var deadline = System.currentTimeMillis() + 10_000;
                while (warnings.size() < 2 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(20);
                }
                assertTrue(scheduler.isRunning());
                moveTheTaskTable(single, false);
                moved = false;
                assertTrue(warnings.size() > 1, warnings.size() + " warnings");
                assertEquals(1, withStackTrace(warnings));
                // the short lines say what the database reported
                assertTrue(warnings.stream().noneMatch(record -> record.getMessage().endsWith(new rife.scheduler.exceptions.UnableToRetrieveTasksToProcessException(null).getMessage())));

                var task = executor.createTask();
                task.setPlanned(System.currentTimeMillis());
                scheduler.getTaskManager().addTask(task);
                executor.waitForExecutions(1);
                assertEquals(1, executor.getExecutions());
            } finally {
                if (scheduler.isRunning()) {
                    stopAndAwait(scheduler);
                }
            }
        } finally {
            SCHEDULER_LOGGER.removeHandler(handler);
            if (moved) {
                moveTheTaskTable(single, false);
            }
            tearDown(single);
            single.cleanup();
        }
    }

    @Test
    void testStoppingTheSchedulerWhileItWaitsForThePoolIsntAnError()
    throws Exception {
        var single = singleConnection("schedulerstopwhilewaiting");
        single.setPoolWaitTimeout(5_000);
        setup(single);
        var errors = new java.util.concurrent.CopyOnWriteArrayList<java.util.logging.LogRecord>();
        var logger = SCHEDULER_LOGGER;
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord record) {
                if (record.getLevel().intValue() >= java.util.logging.Level.WARNING.intValue()) {
                    errors.add(record);
                }
            }

            public void flush() {
            }

            public void close() {
            }
        };
        logger.addHandler(handler);
        try {
            var scheduler = DatabaseSchedulingFactory.instance(single).createScheduler();
            scheduler.addExecutor(new TestRetryExecutor());
            scheduler.setSleepTime(50);
            var holder = new Thread(() -> holdTheOnlyConnection(single));
            holder.setDaemon(true);
            scheduler.start();
            try {
                holder.start();
                awaitThreadIn("rife.scheduler.Scheduler.run", "awaitFreed");
                scheduler.stop();
                for (var i = 0; i < 200 && scheduler.isRunning(); i++) {
                    Thread.sleep(5);
                }
                assertFalse(scheduler.isRunning());
                assertEquals(java.util.List.of(), errors.stream().map(java.util.logging.LogRecord::getMessage).toList());
            } finally {
                if (scheduler.isRunning()) {
                    stopAndAwait(scheduler);
                }
                holder.join(5_000);
            }
        } finally {
            logger.removeHandler(handler);
            tearDown(single);
            single.cleanup();
        }
    }

    // its task table is moved away once it has run
    private static Executor movingExecutor(Datasource datasource, java.util.concurrent.CountDownLatch executed, Thread[] thread) {
        return new Executor() {
            public boolean executeTask(Task task) {
                thread[0] = Thread.currentThread();
                moveTheTaskTable(datasource, true);
                executed.countDown();
                return true;
            }

            public String getHandledTaskType() {
                return "moving_executor";
            }
        };
    }

    @Test
    void testATaskIsConcludedAfterADatabaseErrorAtItsEnd()
    throws Exception {
        var single = singleConnection("taskdatabaseerror");
        setup(single);
        var executed = new java.util.concurrent.CountDownLatch(1);
        var warnings = new java.util.concurrent.CopyOnWriteArrayList<java.util.logging.LogRecord>();
        var handler = captureWarnings(warnings);
        try {
            var scheduler = DatabaseSchedulingFactory.instance(single).createScheduler();
            var executor = movingExecutor(single, executed, new Thread[1]);
            scheduler.addExecutor(executor);
            scheduler.setSleepTime(50);
            var task = executor.createTask();
            task.setPlanned(System.currentTimeMillis());
            var id = scheduler.getTaskManager().addTask(task);
            scheduler.start();
            try {
                assertTrue(executed.await(5, java.util.concurrent.TimeUnit.SECONDS));
                Thread.sleep(300);
                moveTheTaskTable(single, false);
                assertNull(TestRetryExecutor.waitForConclusion(scheduler.getTaskManager(), id));
                assertEquals(1, warnings.stream().filter(record -> record.getMessage().startsWith("The task " + id + " couldn't be concluded")).count());
            } finally {
                stopAndAwait(scheduler);
            }
        } finally {
            SCHEDULER_LOGGER.removeHandler(handler);
            tearDown(single);
            single.cleanup();
        }
    }

    @Test
    void testTheExecutorThreadEndsAfterADatabaseErrorAtItsEnd()
    throws Exception {
        var single = singleConnection("executorthreadends");
        setup(single);
        var executed = new java.util.concurrent.CountDownLatch(1);
        var thread = new Thread[1];
        try {
            var scheduler = DatabaseSchedulingFactory.instance(single).createScheduler();
            var executor = movingExecutor(single, executed, thread);
            scheduler.addExecutor(executor);
            scheduler.setSleepTime(50);
            var task = executor.createTask();
            task.setPlanned(System.currentTimeMillis());
            scheduler.getTaskManager().addTask(task);
            scheduler.start();
            try {
                assertTrue(executed.await(5, java.util.concurrent.TimeUnit.SECONDS));
                // while the scheduler runs, since a thread that waits for the
                // database would keep the application from exiting
                thread[0].join(2_000);
                assertFalse(thread[0].isAlive(), "the executor thread waited for the database");
                assertTrue(scheduler.isRunning());
            } finally {
                stopAndAwait(scheduler);
            }
        } finally {
            moveTheTaskTable(single, false);
            tearDown(single);
            single.cleanup();
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testOneshotTaskRetry(Datasource datasource)
    throws Exception {
        setup(datasource);

        var scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
        var executor = new TestRetryExecutor();
        var taskmanager = scheduler.getTaskManager();
        var task = executor.createTask();

        task.setPlanned(System.currentTimeMillis());

        scheduler.addExecutor(executor);
        scheduler.setSleepTime(50);
        var id = taskmanager.addTask(task);

        try {
            scheduler.start();
            try {
                executor.waitForExecutions(2);
                assertEquals(2, executor.getExecutions());
                assertNull(TestRetryExecutor.waitForConclusion(taskmanager, id));
            } finally {
                stopAndAwait(scheduler);
            }
        } finally {
            tearDown(datasource);
        }
    }

    @ParameterizedTest
    @ArgumentsSource(TestDatasources.class)
    void testRepeatingTaskRetry(Datasource datasource)
    throws Exception {
        setup(datasource);

        var scheduler = DatabaseSchedulingFactory.instance(datasource).createScheduler();
        var executor = new TestRetryExecutor();
        var taskmanager = scheduler.getTaskManager();
        var task = executor.createTask();

        task.setPlanned(System.currentTimeMillis());
        task.setFrequency(Frequency.MINUTELY);

        scheduler.addExecutor(executor);
        scheduler.setSleepTime(50);
        var id = taskmanager.addTask(task);

        try {
            scheduler.start();
            try {
                executor.waitForExecutions(2);
                assertEquals(2, executor.getExecutions());
                var concluded = TestRetryExecutor.waitForConclusion(taskmanager, id);
                assertNotNull(concluded);
                assertFalse(concluded.isBusy());
                assertTrue(concluded.getPlanned() > System.currentTimeMillis());
                assertEquals(Frequency.MINUTELY, concluded.getFrequency());
            } finally {
                stopAndAwait(scheduler);
            }
        } finally {
            tearDown(datasource);
        }
    }

    static class TestExecutor extends Executor {
        private Calendar firstExecution_ = null;
        private ArrayList<Task> executedTasks_ = null;

        public TestExecutor() {
            executedTasks_ = new ArrayList<>();
        }

        public boolean executeTask(Task task) {
            synchronized (this) {
                if (null == firstExecution_) {
                    firstExecution_ = Calendar.getInstance(RifeConfig.tools().getDefaultTimeZone(), Localization.getLocale());
                    firstExecution_.setTimeInMillis(System.currentTimeMillis());
                }
                executedTasks_.add(task);
            }

            return true;
        }

        public Collection<Task> getExecutedTasks() {
            synchronized (this) {
                // a snapshot, tasks that are still in flight when the
                // scheduler is stopped can otherwise be added while the
                // collection is being iterated over
                return new ArrayList<>(executedTasks_);
            }
        }

        public Calendar getFirstExecution() {
            synchronized (this) {
                return firstExecution_;
            }
        }

        public String getHandledTaskType() {
            return TestTasktypes.UPLOAD_GROUPS;
        }

        protected long getRescheduleDelay() {
            return 100;
        }
    }
}
