package com.tty.api.command;

import net.kyori.adventure.text.Component;

import java.util.concurrent.CompletableFuture;

/**
 * 命令基础信息文本监听器
 */
public interface InfoMessageListener {

    CompletableFuture<Component> tokenNotAllow();

    CompletableFuture<Component> onlyUseInGame();

    CompletableFuture<Component> disableInGame();

    CompletableFuture<Component> taskAlreadyExits();

}
