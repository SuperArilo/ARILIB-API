package com.tty.api;

import com.tty.api.dto.TempRegisterService;
import com.tty.api.dto.UpdateInfo;
import com.tty.api.configuration.BaseConfiguration;
import com.tty.api.scheduler.RunTask;
import com.tty.api.scheduler.Scheduler;
import com.tty.api.service.impl.PlaceholderEngineImpl;
import com.tty.api.service.placeholder.PlaceholderRegistry;
import com.tty.api.state.State;
import com.tty.api.state.StateService;
import com.tty.api.update.GithubUpdateSource;
import com.tty.api.update.ModrinthUpdateSource;
import com.tty.api.update.UpdateSource;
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
import java.util.ArrayList;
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

    private List<String> getGithubAuthors() {
        List<String> authors;
        if (Scheduler.isFolia()) {
            authors = this.getPluginMeta().getAuthors();
        } else {
            authors = this.getDescription().getAuthors();
        }
        return authors != null ? authors : List.of();
    }

    /**
     * Modrinth 项目 ID，返回 null 则禁用 Modrinth 更新渠道
     * @return Modrinth 项目 ID
     */
    @Nullable
    protected String getModrinthProjectId() {
        return null;
    }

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

    private List<UpdateSource> createUpdateSources() {
        List<UpdateSource> sources = new ArrayList<>();
        List<String> candidateUrls = new ArrayList<>();
        for (String author : this.getGithubAuthors()) {
            if (author != null && !author.isEmpty()) {
                candidateUrls.add("https://api.github.com/repos/" + author + "/" + this.getName().toUpperCase() + "/releases/latest");
            }
        }
        if (!candidateUrls.isEmpty()) {
            sources.add(new GithubUpdateSource(candidateUrls, this.httpClient, this.log));
        }
        String modrinthId = this.getModrinthProjectId();
        if (modrinthId != null && !modrinthId.isEmpty()) {
            sources.add(new ModrinthUpdateSource(modrinthId, this.httpClient, this.log));
        }
        return sources;
    }

    private RunTask createCheckVersionTask() {
        if (this.isDebug()) return null;
        String current = this.getCurrentVersion();
        if (current == null || !current.matches("^\\d+(\\.\\d+)*$")) return null;
        if (this.createUpdateSources().isEmpty()) return null;
        return this.getScheduler().runAsyncAtFixedRate(i -> {
            if (i.isCancelled()) return;
            this.checkUpdate();
        }, 0L, 20 * 60 * 60);
    }

    public void checkUpdate() {
        List<UpdateSource> sources = this.createUpdateSources();
        if (sources.isEmpty()) return;
        String current = this.getCurrentVersion();
        ComparableVersion pCurrent = new ComparableVersion(current);

        List<CompletableFuture<UpdateInfo>> futures = new ArrayList<>();
        for (UpdateSource source : sources) {
            futures.add(source.requestLatest());
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenAcceptAsync(ignored -> {
                    boolean anyNew = false;
                    List<String> lines = new ArrayList<>();
                    for (int i = 0; i < sources.size(); i++) {
                        UpdateInfo info = futures.get(i).join();
                        if (info == null) continue;
                        if (pCurrent.compareTo(new ComparableVersion(info.getVersion())) < 0) {
                            anyNew = true;
                        }
                        lines.add(String.format("%s %s → %s", sources.get(i).name(), info.getVersion(), info.getDownloadUrl()));
                    }
                    if (anyNew) {
                        this.log.info("=========================================");
                        this.log.info("Update available! Current version: {}", current);
                        for (String line : lines) {
                            this.log.info(line);
                        }
                        this.log.info("=========================================");
                    }
                }).exceptionallyAsync(i -> {
                    this.getLog().error(i);
                    return null;
                });
    }

}
