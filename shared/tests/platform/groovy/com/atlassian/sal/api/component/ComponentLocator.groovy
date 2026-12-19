package com.atlassian.sal.api.component

import groovy.transform.TypeChecked

@TypeChecked
abstract class ComponentLocator {
    private static ComponentLocator locator

    static void setComponentLocator(ComponentLocator value) { locator = value }

    static <T> T getComponent(Class<T> type) {
        return locator.getComponentInternal(type)
    }

    protected abstract <T> T getComponentInternal(Class<T> type)
}