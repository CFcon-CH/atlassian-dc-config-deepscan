package com.almworks.jira.structure.api.item;

public final class CoreIdentities {
    private CoreIdentities() { }
    private static final class FixtureIdentity extends ItemIdentity {
        private final long id;
        private final boolean generator;
        FixtureIdentity(long id, boolean generator) { this.id = id; this.generator = generator; }
        @Override public long getLongId() { return id; }
    }
    public static ItemIdentity issue(long id) { return new FixtureIdentity(id, false); }
    public static ItemIdentity generator(long id) { return new FixtureIdentity(id, true); }
    public static boolean isIssue(ItemIdentity id) { return id instanceof FixtureIdentity x && !x.generator; }
    public static boolean isGenerator(ItemIdentity id) { return id instanceof FixtureIdentity x && x.generator; }
}
