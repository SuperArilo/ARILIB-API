package com.tty.api.command;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;

import java.util.concurrent.CompletableFuture;

/**
 * 分页列表信息文本监听器
 */
public interface InfoPageMessageListener {

    CompletableFuture<Component> onRequestingText();

    CompletableFuture<Component> onRequestErrorText(CommandSender sender);

    CompletableFuture<Component> onNoDataNextText();

    CompletableFuture<Component> onInputFormatErrorText();

}
