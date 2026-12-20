package com.almworks.jira.structure.api.forest;

public final class ForestSpec {
    private final long id;
    private ForestSpec(long id) { this.id = id; }
    public static ForestSpec structure(long id) { return new ForestSpec(id); }
    public Long getStructureId() { return id; }
    @Override public boolean equals(Object other) {
        return other instanceof ForestSpec spec && id == spec.id;
    }
    @Override public int hashCode() { return Long.hashCode(id); }
}
