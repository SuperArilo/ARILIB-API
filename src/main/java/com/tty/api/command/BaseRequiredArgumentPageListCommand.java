package com.tty.api.command;

import com.tty.api.AbstractJavaPlugin;
import com.tty.api.annotations.command.InfoMessages;
import com.tty.api.dto.ComponentListPage;
import com.tty.api.dto.PageResult;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public abstract class BaseRequiredArgumentPageListCommand<E> extends BaseRequiredArgumentCommand<Integer> {

    protected BaseRequiredArgumentPageListCommand(AbstractJavaPlugin plugin) {
        super(plugin);
    }

    private static final Map<Class<?>, InfoPageMessageListener> INFO_PAGE_MESSAGE_CACHE = new ConcurrentHashMap<>();

    protected InfoPageMessageListener pageTextListener() {
        return INFO_PAGE_MESSAGE_CACHE.computeIfAbsent(this.getClass(), BaseRequiredArgumentPageListCommand::resolvePageInfoMessages);
    }

    private static InfoPageMessageListener resolvePageInfoMessages(Class<?> commandClass) {
        for (Class<?> c = commandClass; c != null && c != Object.class; c = c.getSuperclass()) {
            InfoMessages meta = c.getAnnotation(InfoMessages.class);
            if (meta != null && meta.page() != InfoPageMessageListener.class) {
                try {
                    return meta.page().getDeclaredConstructor().newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Cannot instantiate InfoPageMessageListener: " + meta.page().getName(), e);
                }
            }
        }
        throw new IllegalStateException("No @InfoMessages(page = ...) in hierarchy of " + commandClass.getName());
    }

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

        plugin.getScheduler().run(i -> sender.sendMessage(this.pageTextListener().onRequestingText().join()));

        this.getData(page, this.pageSize())
                .thenCompose(result -> this.renderPage(sender, result))
                .exceptionally(ex -> {
                    plugin.getLog().error(ex, "query data list error.");
                    Component errorMsg = this.pageTextListener().onRequestErrorText(sender).join();
                    plugin.getScheduler().run(i -> sender.sendMessage(errorMsg));
                    return null;
                });
    }

    private int resolvePage(CommandSender sender, String[] args) {
        try {
            return Integer.parseInt(args[args.length - 1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(this.pageTextListener().onInputFormatErrorText().join());
            return 1;
        }
    }

    private CompletableFuture<Void> renderPage(CommandSender sender, PageResult<E> result) {
        AbstractJavaPlugin plugin = this.getPlugin();
        List<E> records = result.records();

        if (records.isEmpty()) {
            plugin.getScheduler().run(i -> sender.sendMessage(this.pageTextListener().onNoDataNextText().join()));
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
