package com.almworks.jira.structure.api.structure;

import com.almworks.jira.structure.api.permissions.PermissionLevel;
import java.util.List;

public interface StructureManager {
    Structure getStructure(Long id, PermissionLevel level);
    List<Structure> getAllStructures(PermissionLevel level);
}
