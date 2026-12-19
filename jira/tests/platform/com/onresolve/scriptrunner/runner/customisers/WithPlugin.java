package com.onresolve.scriptrunner.runner.customisers;

import java.lang.annotation.ElementType;
import java.lang.annotation.Target;

@Target({ElementType.FIELD, ElementType.LOCAL_VARIABLE})
public @interface WithPlugin {
    String[] value();
}