package com.adaptavist.hapi.jira.users;

import com.atlassian.jira.user.ApplicationUser;

/** HAPI boundary for read-path fixtures that do not resolve users by name or key. */
public final class Users {
    private Users() {}

    public static ApplicationUser getByKey(String key) {
        throw new AssertionError("Unexpected HAPI user lookup by key: " + key);
    }

    public static ApplicationUser getByName(String name) {
        throw new AssertionError("Unexpected HAPI user lookup by name: " + name);
    }
}
