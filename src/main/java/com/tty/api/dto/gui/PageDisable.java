package com.tty.api.dto.gui;

import com.google.gson.annotations.Expose;
import com.tty.api.enumType.FunctionType;
import lombok.Data;

@Data
public class PageDisable implements DeepCopyable<PageDisable> {
    @Expose
    private String name;
    @Expose
    private String material;
    @Expose
    private FunctionType type;

    @Override
    public PageDisable copy() {
        PageDisable copy = new PageDisable();
        copy.name = this.name;
        copy.material = this.material;
        copy.type = this.type;
        return copy;
    }
}
