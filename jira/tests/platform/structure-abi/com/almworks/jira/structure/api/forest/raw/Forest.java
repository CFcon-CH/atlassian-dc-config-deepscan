package com.almworks.jira.structure.api.forest.raw;

public interface Forest {
    int size();
    long getRow(int index);
    int getDepth(int index);
    int getParentIndex(int index);
}
