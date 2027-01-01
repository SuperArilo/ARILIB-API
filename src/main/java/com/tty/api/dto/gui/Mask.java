package com.tty.api.dto.gui;

import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serializable;

@EqualsAndHashCode(callSuper = true)
@Data
public class Mask extends BaseItem implements Serializable {

    @Override
    public Mask copy() {
        Mask copy = new Mask();
        this.copyFieldsTo(copy);
        return copy;
    }
}
