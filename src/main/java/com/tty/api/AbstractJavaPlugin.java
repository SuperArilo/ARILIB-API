package com.tty.api;

import com.google.gson.JsonParser;
import com.tty.api.dto.PluginVersion;
import com.tty.api.dto.TempRegisterService;
import com.tty.api.configuration.BaseConfiguration;
import com.tty.api.scheduler.RunTask;
import com.tty.api.scheduler.Scheduler;
import com.tty.api.service.impl.PlaceholderEngineImpl;
import com.tty.api.service.placeholder.PlaceholderRegistry;
import com.tty.api.state.State;
import com.tty.api.state.StateService;
import com.tty.api.utils.VersionUtil;
import lombok.Getter;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import okhttp3.*;
import org.apache.maven.artifact.versioning.ComparableVersion;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.Listener;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public abstract class AbstractJavaPlugin extends JavaPlugin {

    @Getter
    private boolean debug = false;

    public void setDebug(boolean debug) {
        this.debug = debug;
        this.log.setDebug(debug);
    }

    private final OkHttpClient httpClient = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    private RunTask checkVersionTask;

    @Getter
    private ConfigurationManager configurationManager;

    @Getter
    private final Log log = new Log(this);

    @Getter
    private Scheduler scheduler;

    @Getter
    private Executor executorSync;

    @Getter
    private Executor executorAsync;

    @Getter
    private NbtManager nbtManager;

    @Getter
    private StatusManager statusManager;

    @Getter
    private PlaceholderEngineImpl engine;

    @Override
    public void onLoad() {
        this.scheduler = Scheduler.create(this);
        this.loading();
    }

    @Override
    public void onEnable() {
        if(VersionUtil.isServerVersionLowerThan("1.21")) {
            log.error("server version is too low. This plugin requires at least 1.21. disabling plugin...");
            this.getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.reload(null);
        this.executorSync = task -> this.scheduler.run(i -> task.run());
        this.executorAsync = task -> this.scheduler.runAsync(i -> task.run());

        for (Listener event : this.registerEvents()) {
            Bukkit.getPluginManager().registerEvents(event, this);
        }
        for (TempRegisterService<?> temp : this.loadOtherPlugin()) {
            @SuppressWarnings("unchecked") Consumer<Object> consumer = (Consumer<Object>) temp.consumer();
            if (Bukkit.getPluginManager().isPluginEnabled(temp.pluginName())) {
                RegisteredServiceProvider<?> registration = Bukkit.getServer().getServicesManager().getRegistration(temp.tClass());
                if (registration != null) {
                    consumer.accept(registration.getProvider());
                } else {
                    this.log.warn("failed to load class {}.", temp.pluginName());
                    consumer.accept(null);
                }
            } else {
                this.log.warn("failed to load class {}. because {} not found.", temp.pluginName());
                consumer.accept(null);
            }
        }

        this.enabling();

        this.nbtManager = new NbtManager(this);
        this.statusManager = new StatusManager();
        this.statusManager.registerStateMachine(this.services());

        if (Bukkit.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            List<PlaceholderExpansion> expansions = this.expansions();
            if (expansions != null) {
                for (PlaceholderExpansion expansion : expansions) {
                    expansion.register();
                    this.getLog().debug("register expansion {}", expansion.getClass().getName());
                }
            }
        }
        this.engine = new PlaceholderEngineImpl(this.placeholders());
        this.checkVersionTask = this.createCheckVersionTask();
    }

    @Override
    public void onDisable() {
        if (this.configurationManager != null) {
            this.configurationManager.saveAllFiles();
        }
        if (this.checkVersionTask != null) {
            this.checkVersionTask.cancel();
            this.checkVersionTask = null;
        }
        if (this.engine != null) {
            this.engine.shutdown();
        }
        this.disabling();
    }

    /**
     * 用于插件更新的基础地址
     * @return 插件更新的基础地址
     */
    @Nullable
    protected abstract String getGithubAuthorLink();

    /**
     * 插件 load 阶段
     */
    protected abstract void loading();

    /**
     * 插件 enable 阶段
     */
    protected abstract void enabling();

    /**
     * 插件 disable 阶段
     */
    protected abstract void disabling();

    /**
     * 批量加载其它插件
     * @return 插件列表类
     */
    protected abstract List<TempRegisterService<?>> loadOtherPlugin();

    /**
     * 批量注册事件
     * @return 事件集合
     */
    @NotNull protected abstract List<Listener> registerEvents();

    @Nullable protected abstract List<BaseConfiguration> configurations();

    @Nullable protected abstract List<StateService<? extends State>> services();

    @Nullable protected  abstract List<PlaceholderExpansion> expansions();

    @Nullable protected abstract PlaceholderRegistry placeholders();

    public void reload(@Nullable CommandSender sender) {
        this.saveDefaultConfig();
        this.reloadConfig();

        try (InputStream stream = this.getClass().getClassLoader().getResourceAsStream("config.yml")) {
            if (stream == null) return;
            try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                YamlConfiguration defaultConfig = YamlConfiguration.loadConfiguration(reader);
                String defaultVersion = defaultConfig.getString("version", "1.0");
                String currentVersion = this.getConfig().getString("version", "0");
                if (new ComparableVersion(currentVersion).compareTo(new ComparableVersion(defaultVersion)) < 0) {
                    this.getLog().info("config.yml is outdated (local v{}, latest v{}). Please back up your custom settings, then delete the file and restart the server to regenerate the latest version.", currentVersion, defaultVersion);
                }
            }
        } catch (IOException e) {
            this.getLog().error(e);
            return;
        }

        this.debug = this.getConfig().getBoolean("debug.enable", false);
        this.log.setDebug(this.debug);
        if (this.configurationManager == null) {
            this.configurationManager = new ConfigurationManager(this);
        }
        this.configurationManager.reload(this.configurations(), sender);

        if (this.checkVersionTask != null) {
            this.checkVersionTask.cancel();
            this.checkVersionTask = this.createCheckVersionTask();
        }
    }

    private String getCurrentVersion() {
        if (Scheduler.isFolia()) {
            return this.getPluginMeta().getVersion();
        }
        return this.getDescription().getVersion();
    }

    @SuppressWarnings({"deprecation", "UnstableApiUsage"})
    private CompletableFuture<@Nullable PluginVersion> requestVersion() {
        CompletableFuture<PluginVersion> future = new CompletableFuture<>();
        Log log = this.getLog();

        String current = this.getCurrentVersion();

        String apiUrl = this.getGithubAuthorLink() + this.getName().toUpperCase() + "/releases/latest";
        Request request = new Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github.v3+json")
                .build();

        this.httpClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NotNull Call call, @NotNull IOException e) {
                log.error("failed to check for updates (network/timeout). {}", e.getMessage());
                future.complete(null);
            }

            @Override
            public void onResponse(@NotNull Call call, @NotNull Response response) {
                String remote = "";
                try (response) {
                    if (!response.isSuccessful()) {
                        if (response.code() == 429) {
                            log.warn("github api rate limit exceeded, please try again later.");
                        } else {
                            log.warn("update check failed, http status code: {}", response.code());
                        }
                    } else {
                        String body = response.body().string();
                        if (body.isEmpty()) {
                            log.warn("github api returned empty response");
                        } else {
                            remote = JsonParser.parseString(body).getAsJsonObject().get("tag_name").getAsString();
                        }
                    }
                } catch (Exception e) {
                    log.error("error parsing update response {}", e.getMessage());
                } finally {
                    future.complete(new PluginVersion(current, remote.startsWith("v") ? remote.substring(1) : remote));
                }
            }
        });

        return future;
    }

    private RunTask createCheckVersionTask() {
        String link = this.getGithubAuthorLink();
        if (this.isDebug() || link == null || link.isEmpty()) return null;
        String current = this.getCurrentVersion();
        if (current == null || !current.matches("^\\d+(\\.\\d+)*$")) return null;
        return this.getScheduler().runAsyncAtFixedRate(i -> {
            if (i.isCancelled()) return;
            this.checkUpdate();
        }, 0L, 20 * 60 * 60);
    }

    public void checkUpdate() {
        this.requestVersion().thenAcceptAsync(value -> {
            if (value == null) {
                this.log.warn("无法检查可更新的版本，请检查网络后重试");
            } else if (value.hasNewVersion()) {
                this.log.info("=========================================");
                this.log.info("发现新版本: {}", value.getRemoteVersion());
                this.log.info("当前版本: {}", value.getCurrentVersion());
                this.log.info("=========================================");
            }
        }).exceptionallyAsync(i -> {
            this.getLog().error(i);
            return null;
        });
    }

}
