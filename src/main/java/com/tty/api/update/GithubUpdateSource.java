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
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;

public class GithubUpdateSource implements UpdateSource {

    private final String latestReleaseUrl;
    private final OkHttpClient httpClient;
    private final Log log;

    public GithubUpdateSource(String latestReleaseUrl, OkHttpClient httpClient, Log log) {
        this.latestReleaseUrl = latestReleaseUrl;
        this.httpClient = httpClient;
        this.log = log;
    }

    @Override
    public String name() {
        return "GitHub";
    }

    @Override
    public CompletableFuture<@Nullable UpdateInfo> requestLatest() {
        CompletableFuture<UpdateInfo> future = new CompletableFuture<>();
        Request request = new Request.Builder()
                .url(latestReleaseUrl)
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
