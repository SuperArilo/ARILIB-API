package com.tty.api.update;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tty.api.Log;
import com.tty.api.dto.UpdateInfo;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.apache.maven.artifact.versioning.ComparableVersion;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public class ModrinthUpdateSource implements UpdateSource {

    private static final String API = "https://api.modrinth.com/v2/project/";

    private final String projectId;
    private final OkHttpClient httpClient;
    private final Log log;

    public ModrinthUpdateSource(String projectId, OkHttpClient httpClient, Log log) {
        this.projectId = projectId;
        this.httpClient = httpClient;
        this.log = log;
    }

    @Override
    public String name() {
        return "Modrinth";
    }

    @Override
    public CompletableFuture<@Nullable UpdateInfo> requestLatest() {
        CompletableFuture<UpdateInfo> future = new CompletableFuture<>();
        Request request = new Request.Builder()
                .url(API + projectId + "/version")
                .build();
        httpClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NotNull Call call, @NotNull IOException e) {
                log.error("Modrinth update check failed (network/timeout). {}", e.getMessage());
                future.complete(null);
            }

            @Override
            public void onResponse(@NotNull Call call, @NotNull Response response) {
                try (response) {
                    if (!response.isSuccessful()) {
                        log.warn("Modrinth update check failed, http status code: {}", response.code());
                        future.complete(null);
                        return;
                    }
                    String body = response.body().string();
                    if (body.isEmpty()) {
                        log.warn("Modrinth api returned empty response");
                        future.complete(null);
                        return;
                    }
                    JsonArray versions = JsonParser.parseString(body).getAsJsonArray();
                    String bestVersion = null;
                    String bestUrl = null;
                    ComparableVersion best = null;
                    for (JsonElement element : versions) {
                        JsonObject version = element.getAsJsonObject();
                        if (!"release".equals(version.get("version_type").getAsString())) continue;
                        String versionNumber = version.get("version_number").getAsString();
                        ComparableVersion comparable = new ComparableVersion(versionNumber);
                        if (best == null || comparable.compareTo(best) > 0) {
                            best = comparable;
                            bestVersion = versionNumber;
                            JsonArray files = version.getAsJsonArray("files");
                            bestUrl = (files != null && files.size() > 0)
                                    ? files.get(0).getAsJsonObject().get("url").getAsString()
                                    : null;
                        }
                    }
                    if (bestVersion == null) {
                        future.complete(null);
                    } else {
                        future.complete(new UpdateInfo(bestVersion, bestUrl));
                    }
                } catch (Exception e) {
                    log.error("error parsing Modrinth update response {}", e.getMessage());
                    future.complete(null);
                }
            }
        });
        return future;
    }

}
