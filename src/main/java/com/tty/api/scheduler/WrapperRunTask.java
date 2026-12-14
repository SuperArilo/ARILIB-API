package com.tty.api.scheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import lombok.Getter;
import org.bukkit.scheduler.BukkitTask;

public class WrapperRunTask<T> implements RunTask {

    @Getter
    private T task;

    private boolean cancelRequested = false;

    public WrapperRunTask(T task) {
        this.task = task;
    }

    public WrapperRunTask() {}

    public void setTask(T task) {
        synchronized (this) {
            this.task = task;
            if (this.cancelRequested) {
                this.cancelRequested = false;
                this.doCancel();
            }
        }
    }

    @Override
    public void cancel() {
        synchronized (this) {
            if (this.task != null) {
                this.doCancel();
            } else {
                this.cancelRequested = true;
            }
        }
    }

    private void doCancel() {
        if (this.task == null) return;
        switch (this.task) {
            case BukkitTask bukkitTask -> bukkitTask.cancel();
            case ScheduledTask scheduledTask -> scheduledTask.cancel();
            default -> throw new IllegalStateException("unknown task type.");
        }
    }

    @Override
    public boolean isCancelled() {
        synchronized (this) {
            if (this.cancelRequested) return true;
            if (this.task instanceof BukkitTask bukkitTask) {
                return bukkitTask.isCancelled();
            } else if (this.task instanceof ScheduledTask scheduledTask) {
                return scheduledTask.isCancelled();
            }
            return false;
        }
    }

}