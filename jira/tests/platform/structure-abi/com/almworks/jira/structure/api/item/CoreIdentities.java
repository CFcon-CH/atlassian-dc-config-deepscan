package com.almworks.jira.structure.api.item;

public final class CoreIdentities {
    private CoreIdentities() { }
    private enum Kind { ISSUE, GENERATOR, FOLDER }
    private static final class FixtureIdentity extends ItemIdentity {
        private final long id;
        private final Kind kind;
        FixtureIdentity(long id, Kind kind) { this.id = id; this.kind = kind; }
        @Override public long getLongId() { return id; }
        @Override public String toString() { return kind + "/" + id; }
    }
    public static ItemIdentity issue(long id) { return new FixtureIdentity(id, Kind.ISSUE); }
    public static ItemIdentity generator(long id) { return new FixtureIdentity(id, Kind.GENERATOR); }
    public static ItemIdentity folder(long id) { return new FixtureIdentity(id, Kind.FOLDER); }
    public static boolean isIssue(ItemIdentity id) { return id instanceof FixtureIdentity x && x.kind == Kind.ISSUE; }
    public static boolean isGenerator(ItemIdentity id) { return id instanceof FixtureIdentity x && x.kind == Kind.GENERATOR; }
}
