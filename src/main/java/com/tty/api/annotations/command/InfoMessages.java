package com.tty.api.annotations.command;

import com.tty.api.command.InfoMessageListener;
import com.tty.api.command.InfoPageMessageListener;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface InfoMessages {

    Class<? extends InfoMessageListener> base() default InfoMessageListener.class;

    Class<? extends InfoPageMessageListener> page() default InfoPageMessageListener.class;

}
