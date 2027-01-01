package com.tty.api.dto.gui;

import com.google.gson.annotations.Expose;
import lombok.Data;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

@Data
public class BaseItem implements Serializable, DeepCopyable<BaseItem> {
    @Expose
    private String name;
    @Expose
    @Nullable
    /* 直接设置 item，不会被 yml 解析 */
    private ItemStack itemStack;
    @Expose
    private String material;
    @Expose
    private List<Integer> slot;
    @Expose
    private List<String> lore = new ArrayList<>();

    @Override
    public BaseItem copy() {
        BaseItem copy = new BaseItem();
        this.copyFieldsTo(copy);
        return copy;
    }

    /** 子类 copy() 共用：标量复用引用，itemStack 克隆，slot/lore 包新列表 */
    protected void copyFieldsTo(BaseItem target) {
        target.name = this.name;
        target.itemStack = this.itemStack == null ? null : this.itemStack.clone();
        target.material = this.material;
        target.slot = this.slot == null ? null : new ArrayList<>(this.slot);
        target.lore = this.lore == null ? null : new ArrayList<>(this.lore);
    }
}
