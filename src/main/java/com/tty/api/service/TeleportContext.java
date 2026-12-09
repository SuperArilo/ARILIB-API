package com.tty.api.service;

import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.UUID;

/**
 * 单次传送的上下文
 *
 */
public interface TeleportContext {

    /**
     * 标识
     *
     * @return 传送 UUID
     */
    UUID getId();

    /**
     * 传送目标实体
     *
     * @return 目标实体
     */
    Entity getEntity();

    /**
     * 传送目标位置
     *
     * @return 目标位置
     */
    Location getTargetLocation();

    /**
     * 本次传送是否已被取消
     *
     * @return 已取消返回 {@code true}
     */
    boolean isCancelled();

}