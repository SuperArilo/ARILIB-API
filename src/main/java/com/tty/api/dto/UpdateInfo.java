package com.tty.api.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class UpdateInfo {

    private final String version;

    private final String downloadUrl;

}
