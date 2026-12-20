package com.almworks.jira.structure.api.forest.raw;

import com.almworks.integers.IntList;
import com.almworks.integers.LongList;

public class ArrayForest implements Forest {
    private final long[] ids;
    private final int[] depths;
    private final int[] parents;
    public ArrayForest(LongList rows, IntList levels) {
        if (rows.size() != levels.size()) throw new IllegalArgumentException("mismatched fixture arrays");
        int size = rows.size();
        ids = new long[size];
        depths = new int[size];
        parents = new int[size];
        int[] ancestors = new int[size];
        for (int i = 0; i < size; i++) {
            int depth = levels.get(i);
            if (depth < 0 || depth > (i == 0 ? 0 : depths[i - 1] + 1)) {
                throw new IllegalArgumentException("invalid fixture depth");
            }
            ids[i] = rows.get(i);
            depths[i] = depth;
            parents[i] = depth == 0 ? -1 : ancestors[depth - 1];
            ancestors[depth] = i;
        }
    }
    public int size() { return ids.length; }
    public long getRow(int index) { return ids[index]; }
    public int getDepth(int index) { return depths[index]; }
    public int getParentIndex(int index) { return parents[index]; }
    public ArrayForest makeImmutable() { return this; }
}
