package com.tty.api.dto.gui;

import com.google.gson.annotations.Expose;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class DataItems implements DeepCopyable<DataItems> {
    @Expose
    private List<Integer> slot;
    @Expose
    private List<String> lore;

    @Override
    public DataItems copy() {
        DataItems copy = new DataItems();
        copy.slot = this.slot == null ? null : new ArrayList<>(this.slot);
        copy.lore = this.lore == null ? null : new ArrayList<>(this.lore);
        return copy;
    }
}
