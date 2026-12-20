package com.almworks.jira.structure.api.generator;

import java.util.Map;

public final class GeneratorSpec {
    private final String moduleKey;
    private final Map<String, Object> parameters;
    private final Long structure;
    public GeneratorSpec(String moduleKey, Map<String, Object> parameters, Long structure) {
        this.moduleKey = moduleKey;
        this.parameters = Map.copyOf(parameters);
        this.structure = structure;
    }
    public String getModuleKey() { return moduleKey; }
    public Map<String, Object> getParameters() { return parameters; }
    public Long getOwningStructure() { return structure; }
}
