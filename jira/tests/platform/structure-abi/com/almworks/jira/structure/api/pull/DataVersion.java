package com.almworks.jira.structure.api.pull;

public final class DataVersion {
    private final int signature;
    private final int version;
    public DataVersion(int signature, int version) { this.signature = signature; this.version = version; }
    public int getSignature() { return signature; }
    public int getVersion() { return version; }
}
