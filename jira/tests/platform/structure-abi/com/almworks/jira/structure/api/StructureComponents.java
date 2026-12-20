package com.almworks.jira.structure.api;

import com.almworks.jira.structure.api.forest.ForestService;
import com.almworks.jira.structure.api.generator.GeneratorManager;
import com.almworks.jira.structure.api.row.RowManager;
import com.almworks.jira.structure.api.structure.StructureManager;

public interface StructureComponents {
    StructureManager getStructureManager();
    ForestService getForestService();
    RowManager getRowManager();
    GeneratorManager getGeneratorManager();
}
