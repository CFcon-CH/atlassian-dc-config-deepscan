#!/usr/bin/env bash
# Compile the shipped Doctor with actual product types. The two ScriptRunner
# annotations are inert fixtures: this suite calls the read boundary directly.
set -euo pipefail
out=${1:?specify a new output directory}
: "${GROOVY_CP:?set GROOVY_CP to the Groovy 3 classpath}"
: "${JIRA_LIB_DIR:?set JIRA_LIB_DIR to the matching ABI directory}"
: "${JIRA_CORE_JAR:?set JIRA_CORE_JAR to the matching Jira core jar}"
: "${STRUCTURE_API_JAR:?set STRUCTURE_API_JAR to the Structure API jar}"
: "${STRUCTURE_INTEGERS_JAR:?set STRUCTURE_INTEGERS_JAR to the Structure integers dependency}"
test -d "$JIRA_LIB_DIR"
for jar in "$JIRA_CORE_JAR" "$STRUCTURE_API_JAR" "$STRUCTURE_INTEGERS_JAR"; do test -f "$jar"; done
mkdir -- "$out"
cp="$GROOVY_CP:$JIRA_CORE_JAR:$STRUCTURE_API_JAR:$STRUCTURE_INTEGERS_JAR"
for jar in "$JIRA_LIB_DIR"/*.jar; do
    case "${jar##*/}" in
        *groovy*.jar|*ws.rs-api*.jar|jsr311-api*.jar) ;;
        *) cp="$cp:$jar" ;;
    esac
done
annotations=jira/tests/platform/com/onresolve/scriptrunner/runner/customisers
delegate=shared/tests/platform/groovy/com/onresolve/scriptrunner/runner/rest/common/CustomEndpointDelegate.groovy
javac -d "$out/fixtures" "$annotations/PluginModule.java" "$annotations/WithPlugin.java"
java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$out/fixtures" "$delegate"
cp="$out/fixtures:$cp"
java -cp "$cp" org.codehaus.groovy.tools.FileSystemCompiler -d "$out/endpoint" \
    dist/structuredoctor/structureIssueDoctor.groovy
agent=()
if [[ -n ${JACOCO_AGENT:-} ]]; then
    agent=("-javaagent:$JACOCO_AGENT=destfile=$out/doctor.exec,append=false,excludes=java*:jdk.*:sun.*:com.*:org.*:net.*:io.*:groovy.*:groovyjarjar*:platform.*")
fi
java "${agent[@]}" -cp "$out/endpoint:$cp" groovy.ui.GroovyMain \
    jira/tests/structureIssueDoctor.platform.tests.groovy