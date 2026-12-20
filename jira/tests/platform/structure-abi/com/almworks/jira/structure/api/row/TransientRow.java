package com.almworks.jira.structure.api.row;

import com.almworks.jira.structure.api.item.ItemIdentity;

public class TransientRow implements StructureRow {
    private final StructureRow row;
    private final long creator;
    private final long original;
    public TransientRow(StructureRow row, long creator, long original) {
        this.row = row;
        this.creator = creator;
        this.original = original;
    }
    public ItemIdentity getItemId() { return row.getItemId(); }
    public static long getCreatorId(StructureRow row) { return row instanceof TransientRow x ? x.creator : 0L; }
    public static long getOriginalId(StructureRow row) { return row instanceof TransientRow x ? x.original : 0L; }
}
