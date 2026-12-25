package com.tty.api.service;

import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.UUID;
import java.util.function.Consumer;

public interface TeleportingService {

    /**
     * 本次传送的唯一标识
     *
     * @param entity         传送目标实体
     * @param targetLocation 目标位置
     * @return 本次传送的 UUID，用于后续阶段操作
     */
    UUID teleport(Entity entity, Location targetLocation);

    /**
     * 根据 UUID 获取本次传送的上下文
     *
     * @param uuid 传送 UUID
     * @return 传送上下文；若该 UUID 不存在或传送已结束则返回 {@code null}
     */
    TeleportContext getContext(UUID uuid);

    /**
     * 设置本次传送的前置回调
     *
     * @param uuid     传送 UUID
     * @param consumer 前置回调，入参为本次传送上下文
     */
    void before(UUID uuid, Consumer<TeleportContext> consumer);

    /**
     * 设置本次传送的结束回调
     *
     * @param uuid     传送 UUID
     * @param consumer 结束回调，入参为本次传送是否成功
     */
    void after(UUID uuid, Consumer<Boolean> consumer);

    /**
     * 设置本次传送的中止回调
     *
     * @param uuid     传送 UUID
     * @param runnable 中止回调
     */
    void aborted(UUID uuid, Runnable runnable);

    /**
     * 取消指定 UUID 的传送
     *
     * @param uuid 传送 UUID
     */
    void cancel(UUID uuid);

    /**
     * 重置所有传送状态
     */
    void reset();

}
