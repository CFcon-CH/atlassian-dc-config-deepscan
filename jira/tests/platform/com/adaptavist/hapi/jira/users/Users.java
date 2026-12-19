package com.adaptavist.hapi.jira.users;

import com.atlassian.jira.user.ApplicationUser;
import java.util.function.BiFunction;

/** HAPI boundary: user lookups are rejected outside an explicit fixture scope. */
public final class Users {
    private static final ThreadLocal<BiFunction<String, String, ApplicationUser>> LOOKUP = new ThreadLocal<>();

    private Users() {}

    public static AutoCloseable install(BiFunction<String, String, ApplicationUser> lookup) {
        if (LOOKUP.get() != null || lookup == null) throw new IllegalStateException("Invalid HAPI fixture scope");
        LOOKUP.set(lookup);
        return LOOKUP::remove;
    }

    public static ApplicationUser getByKey(String key) {
        return lookup("key", key);
    }

    public static ApplicationUser getByName(String name) {
        return lookup("name", name);
    }

    private static ApplicationUser lookup(String kind, String identifier) {
        BiFunction<String, String, ApplicationUser> lookup = LOOKUP.get();
        if (lookup == null) throw new AssertionError("Unexpected HAPI user lookup by " + kind + ": " + identifier);
        return lookup.apply(kind, identifier);
    }
}
