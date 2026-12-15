/*
 * Copyright 2001-2026 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.scheduler;

import org.junit.jupiter.api.Test;
import rife.database.exceptions.DatabaseException;
import rife.scheduler.taskmanagers.MemoryTasks;
import rife.scheduler.taskmanagers.exceptions.ActivateTaskErrorException;
import rife.scheduler.taskoptionmanagers.MemoryTaskOptions;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static rife.scheduler.SchedulerTesting.stopAndAwait;

public class TestExecutorThread {
    @Test
    void testATaskWhoseActivationFailedIsFreedBeforeItRuns()
    throws Exception {
        var memory = new MemoryTasks();
        var activation_failed = new AtomicBoolean();
        var reschedules = new AtomicInteger();
        // the first activation reaches the database, but fails like one
        // whose reply was lost
        var tasks = (TaskManager) Proxy.newProxyInstance(TaskManager.class.getClassLoader(), new Class<?>[]{TaskManager.class}, (proxy, method, arguments) -> {
            if (method.getName().equals("activateTask") && activation_failed.compareAndSet(false, true)) {
                memory.activateTask((Integer) arguments[0]);
                throw new ActivateTaskErrorException((Integer) arguments[0], new DatabaseException("The database is unavailable."));
            }
            if (method.getName().equals("rescheduleTask")) {
                reschedules.incrementAndGet();
            }
            try {
                return method.invoke(memory, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
        var scheduler = new Scheduler(tasks, new MemoryTaskOptions());
        var executions = new AtomicInteger();
        var executor = new Executor() {
            public boolean executeTask(Task task) {
                executions.incrementAndGet();
                return true;
            }

            public String getHandledTaskType() {
                return "succeeding_executor";
            }
        };
        scheduler.addExecutor(executor);
        scheduler.setSleepTime(50);
        var task = executor.createTask();
        task.setPlanned(System.currentTimeMillis());
        var id = tasks.addTask(task);
        var warnings = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var logger = java.util.logging.Logger.getLogger("rife.scheduler");
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord record) {
                warnings.add(record.getMessage());
            }

            public void flush() {
            }

            public void close() {
            }
        };
        logger.addHandler(handler);
        scheduler.start();
        try {
            for (var i = 0; i < 400 && tasks.getTask(id) != null; i++) {
                Thread.sleep(5);
            }
            assertNull(tasks.getTask(id), "the task was never run");
            assertEquals(1, executions.get());
            assertEquals(0, reschedules.get(), "a thread was started for the task that wasn't activated");
            assertEquals(1, warnings.stream().filter(message -> message.startsWith("The task " + id + " couldn't be started")).count());
        } finally {
            logger.removeHandler(handler);
            stopAndAwait(scheduler);
        }
    }

    @Test
    void testAStoppedSchedulerThreadLeavesTheConclusionsToTheRestartedOne()
    throws Exception {
        var scheduler = new Scheduler(new MemoryTasks(), new MemoryTaskOptions());
        scheduler.setSleepTime(50);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var hanging = new AtomicInteger();
        var failing = new AtomicInteger();
        var last = new AtomicInteger();
        // the first conclusion hangs in a call that ignores the interrupt of stop()
        scheduler.completeAtNextStep(() -> {
            if (hanging.incrementAndGet() == 1) {
                entered.countDown();
                while (true) {
                    try {
                        release.await();
                        break;
                    } catch (InterruptedException ignored) {
                    }
                }
            }
        });
        scheduler.completeAtNextStep(() -> {
            failing.incrementAndGet();
            throw new DatabaseException("The database is unavailable.");
        });
        scheduler.completeAtNextStep(last::incrementAndGet);
        scheduler.start();
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
        scheduler.stop();
        scheduler.start();
        try {
            Thread.sleep(100);
            release.countDown();
            Thread.sleep(300);
            var failures = failing.get();
            Thread.sleep(300);
            assertTrue(scheduler.isRunning());
            assertTrue(failing.get() > failures, "the conclusion that failed was dropped");
            assertEquals(0, last.get());
            assertEquals(1, hanging.get(), "the restarted thread ran the conclusion that the stopped one was running");
        } finally {
            release.countDown();
            stopAndAwait(scheduler);
        }
    }

    @Test
    void testAConclusionThatFailsWithoutADatabaseErrorIsntTriedAgain()
    throws Exception {
        var scheduler = new Scheduler(new MemoryTasks(), new MemoryTaskOptions());
        scheduler.setSleepTime(50);
        var failing = new AtomicInteger();
        scheduler.completeAtNextStep(() -> {
            failing.incrementAndGet();
            throw new IllegalStateException("A task manager that fails.");
        });
        var logger = java.util.logging.Logger.getLogger("rife.scheduler");
        var use_parent = logger.getUseParentHandlers();
        logger.setUseParentHandlers(false);
        try {
            scheduler.start();
            for (var i = 0; i < 400 && scheduler.isRunning(); i++) {
                Thread.sleep(5);
            }
            assertFalse(scheduler.isRunning());

            var concluded = new java.util.concurrent.CountDownLatch(1);
            scheduler.completeAtNextStep(concluded::countDown);
            scheduler.start();
            try {
                assertTrue(concluded.await(5, java.util.concurrent.TimeUnit.SECONDS));
                assertTrue(scheduler.isRunning());
                assertEquals(1, failing.get());
            } finally {
                stopAndAwait(scheduler);
            }
        } finally {
            logger.setUseParentHandlers(use_parent);
        }
    }

    @Test
    void testARestartedSchedulerWaitsForTheStepOfTheStoppedOne()
    throws Exception {
        var tasks = new MemoryTasks();
        var scheduler = new Scheduler(tasks, new MemoryTaskOptions());
        scheduler.setSleepTime(50);
        var executions = new AtomicInteger();
        var executor = new Executor() {
            public boolean executeTask(Task task) {
                executions.incrementAndGet();
                return true;
            }

            public String getHandledTaskType() {
                return "counting_executor";
            }
        };
        scheduler.addExecutor(executor);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        // like a deactivation in a database call that ignores the interrupt of stop()
        scheduler.completeAtNextStep(() -> {
            entered.countDown();
            while (true) {
                try {
                    release.await();
                    break;
                } catch (InterruptedException ignored) {
                }
            }
        });
        var task = executor.createTask();
        task.setPlanned(System.currentTimeMillis());
        var id = tasks.addTask(task);
        scheduler.start();
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            scheduler.stop();
            scheduler.start();
            Thread.sleep(300);
            assertEquals(0, executions.get(), "a task was started while the stopped step still ran");
            release.countDown();
            for (var i = 0; i < 400 && tasks.getTask(id) != null; i++) {
                Thread.sleep(5);
            }
            assertEquals(1, executions.get());
        } finally {
            release.countDown();
            stopAndAwait(scheduler);
        }
    }

    @Test
    void testAStoppedSchedulerStartsNoMoreTasks()
    throws Exception {
        var memory = new MemoryTasks();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var activations = new AtomicInteger();
        // the first activation is a database call that ignores the interrupt of stop()
        var tasks = (TaskManager) Proxy.newProxyInstance(TaskManager.class.getClassLoader(), new Class<?>[]{TaskManager.class}, (proxy, method, arguments) -> {
            if (method.getName().equals("activateTask") && activations.incrementAndGet() == 1) {
                entered.countDown();
                while (true) {
                    try {
                        release.await();
                        break;
                    } catch (InterruptedException ignored) {
                    }
                }
            }
            try {
                return method.invoke(memory, arguments);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
        var scheduler = new Scheduler(tasks, new MemoryTaskOptions());
        scheduler.setSleepTime(50);
        var executor = new Executor() {
            public boolean executeTask(Task task) {
                return true;
            }

            public String getHandledTaskType() {
                return "counting_executor";
            }
        };
        scheduler.addExecutor(executor);
        for (var i = 0; i < 3; i++) {
            var task = executor.createTask();
            task.setPlanned(System.currentTimeMillis());
            tasks.addTask(task);
        }
        scheduler.start();
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            scheduler.stop();
        } finally {
            release.countDown();
        }
        Thread.sleep(300);
        assertEquals(1, activations.get(), "tasks were started after the scheduler stopped");
    }
}
