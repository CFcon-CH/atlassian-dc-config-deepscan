package com.almworks.jira.structure.api.forest;

import com.almworks.jira.structure.api.forest.raw.Forest;
import com.almworks.jira.structure.api.pull.DataVersion;

public final class VersionedForest {
    public static final VersionedForest EMPTY = new VersionedForest(null, new DataVersion(0, 0));
    private final Forest forest;
    private final DataVersion version;
    public VersionedForest(Forest forest, DataVersion version) {
        this.forest = forest;
        this.version = version;
    }
    public Forest getForest() { return forest; }
    public DataVersion getVersion() { return version; }
}
