package com.tty.api.configuration;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;
import com.tty.api.AbstractJavaPlugin;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemorySection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@SuppressWarnings("unchecked")
public abstract class BaseConfiguration {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .excludeFieldsWithoutExposeAnnotation()
            .create();

    private final AbstractJavaPlugin plugin;

    @Setter
    @Getter
    private YamlConfiguration configuration = new YamlConfiguration();

    private final Cache<@NotNull String, Object> cache = Caffeine.newBuilder()
            .maximumSize(2000)
            .expireAfterWrite(300, TimeUnit.MINUTES)
            .build();

    @Getter
    private String relativePath = "";

    private final Object configLock = new Object();

    public BaseConfiguration(AbstractJavaPlugin plugin, String relativePath) {
        this.plugin = plugin;
        this.relativePath = relativePath;
        File file = new File(plugin.getDataFolder(), relativePath);
        if (file.exists()) {
            this.configuration = YamlConfiguration.loadConfiguration(file);
        }
    }

    /**
     * 默认空构造，防止插件无法启动
     * @param plugin 插件实例
     */
    public BaseConfiguration(AbstractJavaPlugin plugin) {
        this.plugin = plugin;
    }

    public String getString(String keyPath, String defaultValue) {
        if (keyPath.isEmpty()) return defaultValue;
        return (String) this.cache.get(keyPath, k -> this.configuration.getString(k, defaultValue));
    }

    public String getString(String keyPath) {
        return (String) this.cache.get(keyPath, k -> this.configuration.getString(k, ""));
    }

    public boolean getBool(String keyPath, boolean defaultValue) {
        if (this.isEmpty()) return defaultValue;
        return (Boolean) this.cache.get(keyPath, k -> this.configuration.getBoolean(k, defaultValue));
    }

    public int getInt(String keyPath, int defaultValue) {
        if (this.isEmpty()) return defaultValue;
        return (Integer) this.cache.get(keyPath, k -> this.configuration.getInt(k, defaultValue));
    }

    public List<String> getStringList(String keyPath) {
        if (this.isEmpty()) return List.of();
        return (List<String>) this.cache.get(keyPath, k -> this.configuration.getStringList(k));
    }

    public double getDouble(String keyPath, double defaultValue) {
        if (this.isEmpty()) return defaultValue;
        return (double) this.cache.get(keyPath, k -> this.configuration.getDouble(k, defaultValue));
    }

    public <T> T getValue(String keyPath, Type type, T defaultValue) {
        if (keyPath == null || keyPath.isEmpty()) return defaultValue;
        if (this.isEmpty()) return defaultValue;
        String cacheKey = keyPath + "::" + type.getTypeName();
        return (T) cache.get(cacheKey, k -> {
            Object value = this.configuration.get(keyPath);
            if (value == null) return defaultValue;
            try {
                if (value instanceof MemorySection section) {
                    return GSON.fromJson(GSON.toJson(sectionToMap(section)), type);
                } else {
                    return GSON.fromJson(GSON.toJsonTree(value), type);
                }
            } catch (Exception e) {
                this.plugin.getLog().warn(e,
                        "config conversion failed at path {}. Value type: {}, Value: {}, target type: {}",
                        keyPath,
                        value.getClass().getName(),
                        value,
                        type.getTypeName());
                return defaultValue;
            }
        });
    }

    public <S> void setValue(String path, Map<String, S> values) {
        if (this.isEmpty()) {
            this.plugin.getLog().warn("configuration file not found. skip set value to save.");
            return;
        }
        synchronized (this.configLock) {
            values.forEach((k, v) -> {
                Object valueToSave = v;
                if (!(v instanceof Map) && !(v instanceof String) && !(v instanceof Number) && !(v instanceof Boolean)) {
                    try {
                        valueToSave = GSON.fromJson(GSON.toJson(v), new TypeToken<Map<String, Object>>(){}.getType());
                    } catch (JsonSyntaxException e) {
                        this.plugin.getLog().warn(e, "gson json syntax error for key {}", k);
                    } catch (Exception e) {
                        this.plugin.getLog().warn(e, "unexpected error converting key {}", k);
                    }
                }
                this.configuration.set(path + "." + k, valueToSave);
            });
            this.cache.invalidateAll();
        }
        this.plugin.getScheduler().runAsync(i -> {
            synchronized (this.configLock) {
                try {
                    this.configuration.save(new File(this.plugin.getDataFolder(), this.relativePath));
                } catch (IOException e) {
                    this.plugin.getLog().error(e, "save file {} error, key path {}.", this.relativePath, path);
                }
            }
        });
    }

    public boolean isEmpty() {
        return this.configuration.getKeys(false).isEmpty();
    }

    private static Map<String, Object> sectionToMap(ConfigurationSection section) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : section.getKeys(false)) {
            Object value = section.get(key);
            if (value instanceof ConfigurationSection) {
                result.put(key, sectionToMap((ConfigurationSection) value));
            } else {
                result.put(key, value);
            }
        }
        return result;
    }

    public void save() throws IOException {
        if (this.isEmpty()) return;
        this.configuration.save(new File(this.plugin.getDataFolder(), this.relativePath));
    }

    public void clearCache() {
        this.cache.invalidateAll();
    }

}