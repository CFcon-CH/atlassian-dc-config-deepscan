/*
 * ExportOutcome: kept once for jira/jiraDCprojectConfig.groovy and
 * confluence/confluenceDCspaceConfig.groovy.
 *
 * tools/build-config-endpoints.mjs inlines everything below this comment into
 * both endpoints, at their `// @include` line, and writes the deployable
 * result under dist/. Edit the code here, never in dist/, and regenerate.
 */

/* Rendered storage format plus what happened to the carried-over remarks. */
class ExportOutcome {
    List<Map<String, String>> sections
    String storage
    int remarksRead
    int remarksCarried
    List<String> orphanKeys
    List<String> warnings

    ExportOutcome() {
        sections = []
        orphanKeys = new ArrayList<String>()
        warnings = new ArrayList<String>()
    }
}
