/*
 * Copyright 2001-2023 Geert Bevin (gbevin[remove] at uwyn dot com)
 * Licensed under the Apache License, Version 2.0 (the "License")
 */
package rife.scheduler;

import rife.scheduler.exceptions.FatalTaskExecutionException;
import rife.scheduler.exceptions.TaskManagerException;
import rife.tools.ExceptionUtils;

import java.util.logging.Logger;

class ExecutorThread implements Runnable {
    private final Executor executor_;
    private final Scheduler scheduler_;
    private final Task task_;

    public ExecutorThread(Executor executor, Task task) {
        executor_ = executor;
        scheduler_ = executor.getScheduler();
        task_ = task;
    }

    // called on the scheduler thread, so that its next step can't start the task again
    boolean activate() {
        var manager = scheduler_.getTaskManager();
        try {
            manager.activateTask(task_.getId());
            // rescheduling stores this copy, it has to stay busy until deactivateTask
            task_.setBusy(true);
            return true;
        } catch (TaskManagerException e) {
            Logger.getLogger("rife.scheduler").warning("The task " + task_.getId() + " couldn't be started, it's tried again at the next step: " + e.getMessage());
            // the activation can have reached the database, the next step
            // frees the task before it looks for tasks to start
            var id = task_.getId();
            scheduler_.completeAtNextStep(() -> manager.deactivateTask(id));
            return false;
        }
    }

    public void run() {
        assert task_ != null;

        var successful_execution = false;
        try {
            successful_execution = executor_.executeTask(task_);
        } catch (TaskManagerException ignored) {
        } finally {
            var successful = successful_execution;
            Runnable conclusion = () -> conclude(successful);
            try {
                conclusion.run();
            } catch (TaskManagerException e) {
                if (!Scheduler.isDatabaseError(e)) {
                    throw new FatalTaskExecutionException(task_, e);
                }
                // the task stays busy until the scheduler concludes it on its
                // own thread, which is the only one that starts tasks
                Logger.getLogger("rife.scheduler").warning("The task " + task_.getId() + " couldn't be concluded after a database error, the scheduler tries again at its next steps while it runs:\n" + ExceptionUtils.getExceptionStackTrace(e));
                scheduler_.completeAtNextStep(conclusion);
            }
        }
    }

    private void conclude(boolean successful) {
        var manager = scheduler_.getTaskManager();
        if (successful) {
            manager.concludeTask(task_);
        } else {
            manager.rescheduleTask(task_, System.currentTimeMillis() + executor_.getRescheduleDelay(), task_.getFrequency());
            manager.deactivateTask(task_.getId());
        }
    }
}
