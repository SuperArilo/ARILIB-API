package com.tty.api.update;

import com.tty.api.dto.UpdateInfo;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

public interface UpdateSource {

    String name();

    CompletableFuture<@Nullable UpdateInfo> requestLatest();

}
