package com.tty.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import com.tty.api.configuration.AllowDownloadConfiguration;
import com.tty.api.configuration.BaseConfiguration;
import com.tty.api.dto.gui.DeepCopyable;
import com.tty.api.event.WhenPluginConfigReloadCompleteEvent;
import com.tty.api.service.placeholder.PlaceholderEngine;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import okhttp3.*;
import org.apache.maven.artifact.versioning.ComparableVersion;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.*;
import java.lang.reflect.Constructor;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class ConfigurationManager {

    private final AbstractJavaPlugin plugin;
    private final OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    private final Gson gson;
    private final LoaderOptions loaderOptions;

    private final Map<Class<? extends BaseConfiguration>, BaseConfiguration> configurationMap = new ConcurrentHashMap<>();

    public ConfigurationManager(AbstractJavaPlugin plugin) {
        this.plugin = plugin;
        this.gson = new GsonBuilder()
                .setPrettyPrinting()
                .excludeFieldsWithoutExposeAnnotation()
                .registerTypeAdapter(ItemStack.class, new ItemStackAdapter(plugin))
                .create();
        LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowRecursiveKeys(true);
        loaderOptions.setAllowDuplicateKeys(false);
        this.loaderOptions = loaderOptions;
    }

    @SuppressWarnings("unchecked")
    public <T extends BaseConfiguration> T get(Class<T> tClass) {
        BaseConfiguration configuration = this.configurationMap.get(tClass);
        if (configuration == null) {
            try {
                Constructor<T> matched = null;
                for (Constructor<?> ctor : tClass.getDeclaredConstructors()) {
                    if (ctor.getParameterCount() == 1) {
                        Class<?> paramType = ctor.getParameterTypes()[0];
                        if (this.plugin == null || paramType.isAssignableFrom(this.plugin.getClass())) {
                            matched = (Constructor<T>) ctor;
                            break;
                        }
                    }
                }
                if (matched == null) {
                    throw new NoSuchMethodException("No constructor compatible with " + this.plugin);
                }
                configuration = matched.newInstance(this.plugin);
                this.configurationMap.put(tClass, configuration);
            } catch (Exception e) {
                throw new RuntimeException("Failed to instantiate " + tClass.getName(), e);
            }
        }
        return (T) configuration;
    }

    public @Nullable <T> T deepCopy(T obj, Type typeOfT) {
        if (obj == null) {
            return null;
        }
        if (obj instanceof DeepCopyable<?> copyable) {
            return (T) copyable.copy();
        }
        if (obj instanceof Map<?, ?> map && !map.isEmpty()
                && map.values().stream().allMatch(value -> value instanceof DeepCopyable)) {
            Map<Object, Object> copy = new LinkedHashMap<>(map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                copy.put(entry.getKey(), ((DeepCopyable<?>) entry.getValue()).copy());
            }
            return (T) copy;
        }
        try {
            return this.gson.fromJson(this.gson.toJson(obj), typeOfT);
        } catch (JsonSyntaxException e) {
            this.plugin.getLog().debug(e);
            return null;
        }

    }

    public @Nullable <T> T yamlConvertToObj(String rawYamlString, Type type) {
        Object intermediateObj = new Yaml(this.loaderOptions).load(rawYamlString);
        if (intermediateObj instanceof Map || intermediateObj instanceof List) {
            try {
                return this.gson.fromJson(this.gson.toJson(intermediateObj), type);
            } catch (Exception e) {
                this.plugin.getLog().error(e, "could not convent type {}", type.getTypeName());
                return null;
            }
        } else {
            return this.gson.fromJson(this.gson.toJsonTree(intermediateObj), type);
        }

    }
    
    public @Nullable String jsonToString(Object raw) {
        try {
            return this.gson.toJson(raw);
        } catch (Exception e) {
            return null;
        }
    }

    protected void reload(@Nullable List<BaseConfiguration> list, @Nullable CommandSender sender) {
        boolean overwrite = this.plugin.getConfig().getBoolean("debug.overwrite-file");
        if (list == null) return;
        AtomicInteger count = new AtomicInteger(0);
        Runnable onAllAsyncDone = () -> {
            if (count.decrementAndGet() == 0) {
                this.plugin.getScheduler().run(i -> Bukkit.getServer().getPluginManager().callEvent(new WhenPluginConfigReloadCompleteEvent(this.plugin, sender)));
            }
        };
        for (BaseConfiguration configuration : list) {
            configuration.clearCache();
            if (overwrite) {
                try {
                    this.plugin.saveResource(configuration.getRelativePath(), true);
                } catch (Exception e) {
                    if (!(configuration instanceof AllowDownloadConfiguration download)) {
                        this.plugin.getLog().error(e, "could not overwrite file {}. because not found in jar.", configuration.getRelativePath());
                        continue;
                    }
                    if (sender == null) {
                        this.downloadSync(download);
                    } else {
                        count.incrementAndGet();
                        this.downloadAsync(download, onAllAsyncDone);
                    }
                }
            } else {
                if (!configuration.isEmpty()) {
                    this.configurationMap.put(configuration.getClass(), configuration);
                    if (configuration instanceof AllowDownloadConfiguration download) {
                        this.checkRemoteVersionAsync(download);
                    }
                } else if (configuration instanceof AllowDownloadConfiguration download) {
                    if (sender == null) {
                        this.downloadSync(download);
                    } else {
                        count.incrementAndGet();
                        this.downloadAsync(download, onAllAsyncDone);
                    }
                }
            }
        }
        if (count.get() == 0) {
            this.plugin.getScheduler().run(i -> Bukkit.getServer().getPluginManager().callEvent(new WhenPluginConfigReloadCompleteEvent(this.plugin, sender)));
        }
    }

    private void downloadSync(AllowDownloadConfiguration download) {
        File targetFile = new File(this.plugin.getDataFolder(), download.getRelativePath());
        Request request = new Request.Builder().url(download.getDownloadUrl()).build();
        try (Response response = this.client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                this.plugin.getLog().warn("download file error. code: {}", response.code());
                return;
            }
            targetFile.getParentFile().mkdirs();
            try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                fos.write(response.body().bytes());
            }
            download.setConfiguration(YamlConfiguration.loadConfiguration(targetFile));
            this.configurationMap.put(download.getClass(), download);
            this.plugin.getLog().debug("file save to {}", targetFile);
        } catch (IOException e) {
            this.plugin.getLog().warn(e, "file download/save error, url: {}", download.getDownloadUrl());
        }
    }

    private void downloadAsync(AllowDownloadConfiguration download, Runnable onComplete) {
        File targetFile = new File(this.plugin.getDataFolder(), download.getRelativePath());
        Request request = new Request.Builder().header("User-Agent", "PaperMC-Plugin").url(download.getDownloadUrl()).build();
        this.client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NotNull Call call, @NotNull IOException e) {
                plugin.getLog().warn("download file error, url: {}", download.getDownloadUrl());
                onComplete.run();
            }

            @Override
            public void onResponse(@NotNull Call call, @NotNull Response response) {
                try (response) {
                    if (!response.isSuccessful()) {
                        plugin.getLog().warn("download file error, code: {}", response.code());
                        return;
                    }
                    targetFile.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                        fos.write(response.body().bytes());
                    }
                    download.setConfiguration(YamlConfiguration.loadConfiguration(targetFile));
                    configurationMap.put(download.getClass(), download);
                    plugin.getLog().debug("file save to {}", targetFile);
                } catch (IOException e) {
                    plugin.getLog().warn(e, "file save error. path: {}", targetFile);
                } finally {
                    onComplete.run();
                }
            }
        });
    }

    private void checkRemoteVersionAsync(AllowDownloadConfiguration download) {
        Request request = new Request.Builder()
                .url(download.getDownloadUrl())
                .header("User-Agent", "PaperMC-Plugin")
                .build();

        this.client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NotNull Call call, @NotNull IOException e) {
                plugin.getLog().warn("Request failed for {}: {} (cause: {})", call.request().url(), e.getClass().getSimpleName(), e.getMessage());
            }

            @Override
            public void onResponse(@NotNull Call call, @NotNull Response response) {
                try (response) {
                    if (!response.isSuccessful()) {
                        plugin.getLog().warn("check update error, HTTP {} : {}", response.code(), download.getDownloadUrl());
                        return;
                    }

                    long contentLength = response.body().contentLength();
                    if (contentLength > 1024 * 1024) {
                        plugin.getLog().warn("check file error, file is too large: {}", contentLength, download.getDownloadUrl());
                        return;
                    }

                    String remote = "";
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body().byteStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            String trimmed = line.trim();
                            if (trimmed.startsWith("version:")) {
                                String value = trimmed.substring("version:".length()).trim();
                                if (value.startsWith("\"") && value.endsWith("\"")) {
                                    value = value.substring(1, value.length() - 1);
                                }
                                remote = value;
                                break;
                            }
                        }
                    } catch (IOException e) {
                        plugin.getLog().warn("could not found version key in reader. {}", e.getMessage());
                    }

                    String local = download.getVersion();
                    if (new ComparableVersion(local).compareTo(new ComparableVersion(remote)) < 0) {
                        plugin.getLog().info("update available - file: {} local: {} remote: {}", download.getRelativePath(), local, remote);
                    }
                }
            }
        });
    }

    public synchronized void saveAllFiles() {
        this.configurationMap.forEach((k, v) -> {
            try {
                v.save();
            } catch (IOException e) {
                this.plugin.getLog().error(e);
            }
        });
    }

    private static class ItemStackAdapter extends TypeAdapter<ItemStack> {

        private final AbstractJavaPlugin plugin;

        ItemStackAdapter(AbstractJavaPlugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public void write(JsonWriter out, ItemStack value) throws IOException {
            if (value == null) {
                out.nullValue();
                return;
            }
            out.beginObject();
            out.name("material").value(value.getType().name());
            out.name("amount").value(value.getAmount());
            MiniMessage miniMessage = MiniMessage.miniMessage();
            ItemMeta meta = value.getItemMeta();
            if (meta != null) {
                Component displayName = meta.displayName();
                if (displayName != null) {
                    out.name("displayName").value(miniMessage.serialize(displayName));
                }
                if (meta.hasLore()) {
                    List<Component> lore = meta.lore();
                    if (lore != null && !lore.isEmpty()) {
                        out.name("lore");
                        out.beginArray();
                        for (Component line : lore) {
                            out.value(miniMessage.serialize(line));
                        }
                        out.endArray();
                    }
                }
            }
            out.endObject();
        }

        @Override
        public ItemStack read(JsonReader in) throws IOException {
            if (in.peek() == JsonToken.NULL) {
                in.nextNull();
                return null;
            }
            String material = null;
            int amount = 1;
            String displayName = null;
            List<String> lore = null;

            in.beginObject();
            while (in.hasNext()) {
                switch (in.nextName()) {
                    case "material" -> material = in.nextString();
                    case "amount" -> amount = in.nextInt();
                    case "displayName" -> displayName = in.nextString();
                    case "lore" -> {
                        lore = new ArrayList<>();
                        in.beginArray();
                        while (in.hasNext()) {
                            lore.add(in.nextString());
                        }
                        in.endArray();
                    }
                    default -> in.skipValue();
                }
            }
            in.endObject();

            if (material == null) {
                return null;
            }
            PlaceholderEngine engine = plugin.getEngine();
            ItemStack item = ItemStack.of(Material.valueOf(material));
            item.setAmount(amount);
            ItemMeta meta = item.getItemMeta();
            if (meta != null) {
                if (displayName != null) {
                    meta.displayName(engine.build(displayName, null));
                }
                if (lore != null) {
                    List<Component> loreComponents = new ArrayList<>();
                    for (String line : lore) {
                        loreComponents.add(engine.build(line, null));
                    }
                    meta.lore(loreComponents);
                }
                item.setItemMeta(meta);
            }
            return item;
        }
    }

}
