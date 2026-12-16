package com.tty.api.command;

import com.tty.api.AbstractJavaPlugin;
import com.tty.api.dto.ComponentListPage;
import com.tty.api.dto.PageResult;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public abstract class BaseRequiredArgumentPageListCommand<E> extends BaseRequiredArgumentCommand<Integer> {

    protected BaseRequiredArgumentPageListCommand(AbstractJavaPlugin plugin) {
        super(plugin);
    }

    //正在请求文本
    @NotNull
    protected abstract Component onRequestingText();

    //无数据时候的文本
    @NotNull
    protected abstract Component onNoDataNextText();

    //页码输入格式错误时候的文本
    @NotNull
    protected abstract Component onInputFormatErrorText();

    //请求失败时候的文本
    @NotNull
    protected abstract Component onRequestErrorText(CommandSender sender);

    //需要渲染的实体类数据
    @NotNull
    protected abstract CompletableFuture<PageResult<E>> getData(int pageNum, int pageSize);

    //分页页脚
    @NotNull
    protected abstract ComponentListPage dataPage(long current, long total, long totalPages);

    //渲染单行
    @NotNull
    protected abstract CompletableFuture<Component> renderPageItem(E entity);

    //每页条目数，子类可覆盖
    protected int pageSize() {
        return 10;
    }

    @Override
    public void execute(CommandSender sender, String[] args) {
        AbstractJavaPlugin plugin = this.getPlugin();
        int page = resolvePage(sender, args);

        plugin.getScheduler().run(i -> sender.sendMessage(this.onRequestingText()));

        this.getData(page, this.pageSize())
                .thenCompose(result -> this.renderPage(sender, result))
                .exceptionally(ex -> {
                    plugin.getLog().error(ex, "query data list error.");
                    Component errorMsg = this.onRequestErrorText(sender);
                    plugin.getScheduler().run(i -> sender.sendMessage(errorMsg));
                    return null;
                });
    }

    private int resolvePage(CommandSender sender, String[] args) {
        try {
            return Integer.parseInt(args[args.length - 1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(this.onInputFormatErrorText());
            return 1;
        }
    }

    private CompletableFuture<Void> renderPage(CommandSender sender, PageResult<E> result) {
        AbstractJavaPlugin plugin = this.getPlugin();
        List<E> records = result.records();

        if (records.isEmpty()) {
            plugin.getScheduler().run(i -> sender.sendMessage(this.onNoDataNextText()));
            return CompletableFuture.completedFuture(null);
        }

        ComponentListPage dataPage = this.dataPage(result.currentPage(), result.total(), result.totalPages());
        List<CompletableFuture<Component>> lineFutures = new ArrayList<>();

        for (E instance : records) {
            lineFutures.add(this.renderPageItem(instance));
        }

        return CompletableFuture.allOf(lineFutures.toArray(new CompletableFuture[0]))
                .thenAccept(v -> {
                    lineFutures.stream().map(CompletableFuture::join).forEach(dataPage::addLine);
                    plugin.getScheduler().run(i -> sender.sendMessage(dataPage.build()));
                });
    }

}