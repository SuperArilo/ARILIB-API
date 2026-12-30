package com.tty.api.update;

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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class GithubUpdateSource implements UpdateSource {

    private final List<String> candidateUrls;
    private final OkHttpClient httpClient;
    private final Log log;

    public GithubUpdateSource(List<String> candidateUrls, OkHttpClient httpClient, Log log) {
        this.candidateUrls = candidateUrls;
        this.httpClient = httpClient;
        this.log = log;
    }

    @Override
    public String name() {
        return "GitHub";
    }

    @Override
    public CompletableFuture<@Nullable UpdateInfo> requestLatest() {
        List<CompletableFuture<UpdateInfo>> futures = new ArrayList<>();
        for (String url : candidateUrls) {
            futures.add(requestOne(url));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(ignored -> pickLatest(futures));
    }

    private @Nullable UpdateInfo pickLatest(List<CompletableFuture<UpdateInfo>> futures) {
        UpdateInfo latest = null;
        ComparableVersion latestVersion = null;
        for (CompletableFuture<UpdateInfo> future : futures) {
            UpdateInfo info = future.join();
            if (info == null) continue;
            ComparableVersion version = new ComparableVersion(info.getVersion());
            if (latestVersion == null || version.compareTo(latestVersion) > 0) {
                latestVersion = version;
                latest = info;
            }
        }
        return latest;
    }

    private CompletableFuture<UpdateInfo> requestOne(String url) {
        CompletableFuture<UpdateInfo> future = new CompletableFuture<>();
        Request request = new Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github.v3+json")
                .build();
        httpClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NotNull Call call, @NotNull IOException e) {
                log.error("GitHub update check failed (network/timeout). {}", e.getMessage());
                future.complete(null);
            }

            @Override
            public void onResponse(@NotNull Call call, @NotNull Response response) {
                try (response) {
                    if (!response.isSuccessful()) {
                        if (response.code() == 429) {
                            log.warn("GitHub api rate limit exceeded, please try again later.");
                        } else {
                            log.warn("GitHub update check failed, http status code: {}", response.code());
                        }
                        future.complete(null);
                        return;
                    }
                    String body = response.body().string();
                    if (body.isEmpty()) {
                        log.warn("GitHub api returned empty response");
                        future.complete(null);
                        return;
                    }
                    JsonObject object = JsonParser.parseString(body).getAsJsonObject();
                    String tag = object.get("tag_name").getAsString();
                    String htmlUrl = object.get("html_url").getAsString();
                    String version = tag.startsWith("v") ? tag.substring(1) : tag;
                    future.complete(new UpdateInfo(version, htmlUrl));
                } catch (Exception e) {
                    log.error("error parsing GitHub update response {}", e.getMessage());
                    future.complete(null);
                }
            }
        });
        return future;
    }

}