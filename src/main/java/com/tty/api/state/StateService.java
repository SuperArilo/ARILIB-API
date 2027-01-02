package com.tty.api.state;

import com.tty.api.AbstractJavaPlugin;
import com.tty.api.scheduler.RunTask;
import lombok.Getter;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

public abstract class StateService<T extends State> implements Listener {

    private final AbstractJavaPlugin plugin;
    /**
     * 每一次的执行周期 单位tick
     */
    @Getter
    private final long rate;
    /**
     * 延迟多久后开始执行
     */
    @Getter
    private final long c;
    /**
     * 是异步还是同步
     */
    @Getter
    private final boolean isAsync;

    private volatile RunTask runTask;

    private final List<T> stateList = Collections.synchronizedList(new ArrayList<>());

    public StateService(long rate, long c, boolean isAsync, AbstractJavaPlugin javaPlugin) {
        this.rate = rate;
        this.c = c;
        this.isAsync = isAsync;
        this.plugin = javaPlugin;
        Bukkit.getPluginManager().registerEvents(this, javaPlugin);
    }

    public List<T> getAllStates() {
        synchronized (this.stateList) {
            return new ArrayList<>(this.stateList);
        }
    }

    private RunTask createTask(long rate, long c, boolean isAsync) {
        if (isAsync) {
            return this.plugin.getScheduler().runAsyncAtFixedRate(i -> this.execute(), c, rate);
        } else {
            return this.plugin.getScheduler().runAtFixedRate(i -> this.execute(), c, rate);
        }
    }

    private void execute() {
        RunTask taskToCancel = null;
        synchronized (this.stateList) {
            if (this.stateList.isEmpty()) {
                if (this.runTask != null) {
                    taskToCancel = this.runTask;
                    this.runTask = null;
                }
            }
        }
        if (taskToCancel != null) {
            taskToCancel.cancel();
            return;
        }

        List<T> finished = new ArrayList<>();
        List<T> earlyExits = new ArrayList<>();

        synchronized (this.stateList) {
            Iterator<T> iterator = this.stateList.iterator();
            while (iterator.hasNext()) {
                T state = iterator.next();
                if (state.isOver()) {
                    iterator.remove();
                    earlyExits.add(state);
                    continue;
                }

                if (state.isDone()) {
                    iterator.remove();
                    finished.add(state);
                    continue;
                }

                if (state instanceof AsyncState && ((AsyncState) state).isRunning()) continue;

                if (!state.isPending()) {
                    state.setPending(true);
                }
            }
        }

        List<T> toExecute;
        synchronized (this.stateList) {
            toExecute = new ArrayList<>();
            for (T state : this.stateList) {
                if (!state.isOver() && !state.isDone() && !(state instanceof AsyncState && ((AsyncState) state).isRunning()) && state.isPending()) {
                    state.setPending(false);
                    toExecute.add(state);
                }
            }
        }

        for (T state : toExecute) {
            try {
                state.increment();
                this.loopExecution(state);
            } catch (Exception e) {
                this.plugin.getLog().error(e);
                state.setOver(true);
            } finally {
                state.setPending(false);
            }
        }

        synchronized (this.stateList) {
            Iterator<T> iterator = this.stateList.iterator();
            while (iterator.hasNext()) {
                T state = iterator.next();
                boolean inToExecute = false;
                for (T candidate : toExecute) {
                    if (candidate == state) {
                        inToExecute = true;
                        break;
                    }
                }
                if (!inToExecute) continue;

                if (state.isOver()) {
                    iterator.remove();
                    earlyExits.add(state);
                    continue;
                }

                if (state.isDone()) {
                    if (state instanceof AsyncState && ((AsyncState) state).isRunning()) continue;
                    iterator.remove();
                    finished.add(state);
                }
            }
        }

        for (T state : finished) {
            this.onFinished(state);
        }
        for (T state : earlyExits) {
            this.onEarlyExit(state);
        }
    }

    public void abort() {
        RunTask taskToCancel;
        List<T> remaining;
        synchronized (this.stateList) {
            taskToCancel = this.runTask;
            this.runTask = null;
            remaining = new ArrayList<>(this.stateList);
            this.stateList.clear();
        }
        if (taskToCancel != null) {
            taskToCancel.cancel();
        }
        for (T state : remaining) {
            this.onServiceAbort(state);
        }
    }

    public boolean addState(T state) {
        synchronized (this.stateList) {
            if (!this.canAddState(state)) {
                this.abortAddState(state);
                return false;
            }
            this.stateList.add(state);
            this.passAddState(state);

            if (this.runTask == null) {
                this.runTask = this.createTask(this.rate, this.c, this.isAsync);
            }
            return true;
        }
    }

    public boolean isNotHaveState(Entity owner) {
        synchronized (this.stateList) {
            return this.getStates(owner).isEmpty();
        }
    }

    public List<T> getStates(Entity owner) {
        synchronized (this.stateList) {
            return this.stateList.stream()
                    .filter(i -> i.getOwner().equals(owner))
                    .toList();
        }
    }

    public void stopState(T state) {
        synchronized (this.stateList) {
            state.setOver(true);
        }
    }

    public void stopStateByOwner(Entity owner) {
        synchronized (this.stateList) {
            this.stateList.stream().filter(i -> i.getOwner().equals(owner)).forEach(i -> i.setOver(true));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        this.stopStateByOwner(event.getPlayer());
    }

    /**
     * 当前状态列表是否为空
     * @return 空 true
     */
    public boolean stateIsEmpty() {
        synchronized (this.stateList) {
            return this.stateList.isEmpty();
        }
    }
    /**
     * 检查是否允许添加状态
     * @param state 要添加的状态
     * @return true 表示允许添加，false 表示不允许
     */
    protected abstract boolean canAddState(T state);

    /**
     * 在当前计数下的执行内容
     *
     * @param state 当前检查的状态
     */
    protected abstract void loopExecution(T state);

    /**
     * 终止当前的状态添加
     * @param state 添加的状态
     */
    protected abstract void abortAddState(T state);

    /**
     * 当前的状态可添加
     * @param state 添加成功的状态
     */
    protected abstract void passAddState(T state);

    /**
     * 提前结束检查的回调方法
     * @param state 检查失败的状态
     */
    protected abstract void onEarlyExit(T state);

    /**
     * 计数完成后正常结束
     * @param state 检查通过的状态
     */
    protected abstract void onFinished(T state);

    /**
     * 当状态服务器被终止运行时候的回调
     * @param state 被通知的每个状态
     */
    protected abstract void onServiceAbort(T state);

    /**
     * 当插件重载的时候运行
     */
    public abstract void onReload();

}
